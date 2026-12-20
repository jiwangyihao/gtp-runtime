package io.github.community.gtp.community;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 摘要寻址的纯数据翻译包；同级原 ZIP 认证清单，成员每次读取都重新核对摘要。 */
public final class TranslationPack {
  public static final long MAX_PACK_BYTES = 256L * 1024 * 1024;
  public static final int MAX_PNG_BYTES = 8 * 1024 * 1024;
  private static final Charset ZIP_CHARSET = Charset.forName("Cp437");
  private File directory;
  private final JSONObject manifest;
  private final String manifestText;
  private final String manifestSha256;
  private final Map<String, String> files = new LinkedHashMap<>();
  private final List<String> rulePaths = new ArrayList<>();

  private TranslationPack(File directory, byte[] manifestBytes) throws Exception {
    this.directory = directory;
    manifest = CommunityProtocol.json(manifestBytes);
    manifestText = manifest.toString();
    manifestSha256 = CommunityProtocol.sha256(manifestBytes);
    validateManifest();
  }

  /** 先完整验证再发布；ZIP 保存在 packsRoot/<sha>.zip，目录为 packsRoot/<sha>。 */
  public static synchronized TranslationPack extract(File zip, File packsRoot, String expectedSha256) throws Exception {
    String sha = RuleFileValidator.hash(expectedSha256);
    if (!zip.isFile() || zip.length() > MAX_PACK_BYTES) throw new IllegalArgumentException("ZIP不存在或超过256 MiB");
    File root = packsRoot.getCanonicalFile();
    if (!root.isDirectory() && !root.mkdirs()) throw new IllegalArgumentException("无法创建翻译包目录");
    File savedZip = new File(root, sha + ".zip"), destination = new File(root, sha);
    File temporaryZip = File.createTempFile("." + sha + "-", ".zip.partial", root);
    File staging = null;
    boolean publishedZip = false;
    try {
      try (InputStream input = new FileInputStream(zip); FileOutputStream output = new FileOutputStream(temporaryZip)) {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[8192]; long total = 0; int count;
        while ((count = input.read(buffer)) != -1) {
          total += count;
          if (total > MAX_PACK_BYTES) throw new IllegalArgumentException("ZIP超过256 MiB");
          digest.update(buffer, 0, count); output.write(buffer, 0, count);
        }
        if (!sha.equals(CommunityProtocol.hex(digest.digest()))) throw new IllegalArgumentException("ZIP摘要不匹配");
      }
      if (destination.exists()) return open(destination, sha);
      staging = Files.createTempDirectory(root.toPath(), "." + sha + "-").toFile();
      TranslationPack pack;
      try (ZipFile archive = archive(temporaryZip)) {
        ZipEntry rootEntry = archive.getEntry("pack.json");
        if (rootEntry == null) throw new IllegalArgumentException("ZIP缺少pack.json");
        pack = new TranslationPack(staging, zipBytes(archive, rootEntry));
        Set<String> names = new HashSet<>(); long total = 0;
        for (Enumeration<? extends ZipEntry> entries = archive.entries(); entries.hasMoreElements();) {
          ZipEntry entry = entries.nextElement(); String name = memberPath(entry.getName());
          if (!names.add(name) || !name.equals("pack.json") && !pack.files.containsKey(name))
            throw new IllegalArgumentException("重复或未列出的ZIP成员: " + name);
          byte[] bytes = zipBytes(archive, entry);
          total += bytes.length;
          if (total > MAX_PACK_BYTES) throw new IllegalArgumentException("解压总量超过256 MiB");
          CommunityProtocol.verify(bytes, name.equals("pack.json") ? pack.manifestSha256 : pack.files.get(name));
          File outputFile = pack.member(name);
          File parent = outputFile.getParentFile();
          if (!parent.isDirectory() && !parent.mkdirs()) throw new IllegalArgumentException("无法创建成员目录");
          try (FileOutputStream output = new FileOutputStream(outputFile)) { output.write(bytes); }
        }
        if (names.size() != pack.files.size() + 1) throw new IllegalArgumentException("ZIP缺少声明成员");
      }
      pack.verifyDirectory();
      if (savedZip.exists()) verifyZipDigest(savedZip, sha);
      else {
        if (!temporaryZip.renameTo(savedZip)) throw new IllegalArgumentException("无法保存已验证ZIP");
        publishedZip = true;
        if (!savedZip.setReadOnly()) throw new IllegalArgumentException("无法只读保存ZIP");
      }
      makeReadOnly(staging);
      if (!staging.renameTo(destination)) throw new IllegalArgumentException("无法发布翻译包目录");
      staging = null;
      pack.directory = destination;
      return pack;
    } catch (Exception error) {
      if (publishedZip && !destination.exists()) {
        savedZip.setWritable(true, true);
        if (!savedZip.delete()) error.addSuppressed(new IllegalStateException("无法清理ZIP"));
      }
      throw error;
    } finally {
      if (temporaryZip.exists()) temporaryZip.delete();
      if (staging != null) deleteStaging(staging);
    }
  }

  /** 清单也必须与整包摘要绑定，不能只相信可被一起替换的 files 字段和成员。 */
  public static TranslationPack open(File directory, String expectedZipSha256) throws Exception {
    String sha = RuleFileValidator.hash(expectedZipSha256);
    if (!directory.getName().equals(sha) || Files.isSymbolicLink(directory.toPath()))
      throw new IllegalArgumentException("翻译包目录与摘要不一致");
    File root = directory.getCanonicalFile();
    if (!root.isDirectory()) throw new IllegalArgumentException("翻译包目录不存在");
    File originalZip = new File(root.getParentFile(), sha + ".zip");
    verifyZipDigest(originalZip, sha);
    TranslationPack pack;
    try (ZipFile archive = archive(originalZip)) {
      ZipEntry entry = archive.getEntry("pack.json");
      if (entry == null) throw new IllegalArgumentException("ZIP缺少pack.json");
      pack = new TranslationPack(root, zipBytes(archive, entry));
      Set<String> names = new HashSet<>();
      for (Enumeration<? extends ZipEntry> entries = archive.entries(); entries.hasMoreElements();) {
        String name = entries.nextElement().getName();
        if (!names.add(name) || !name.equals("pack.json") && !pack.files.containsKey(name))
          throw new IllegalArgumentException("ZIP包含重复或未列出的成员");
      }
      if (names.size() != pack.files.size() + 1) throw new IllegalArgumentException("ZIP缺少声明成员");
    }
    pack.verifyDirectory();
    return pack;
  }

  public JSONObject manifest() {
    try { return new JSONObject(manifestText); }
    catch (JSONException impossible) { throw new IllegalStateException(impossible); }
  }

  public File directory() { return directory; }

  public JSONObject readJson(String relativePath) throws Exception {
    if (!relativePath.endsWith(".json")) throw new IllegalArgumentException("不是JSON成员");
    return CommunityProtocol.json(readFile(relativePath));
  }

  public byte[] readFile(String relativePath) throws Exception {
    String name = memberPath(relativePath);
    String expected = name.equals("pack.json") ? manifestSha256 : files.get(name);
    if (expected == null) throw new IllegalArgumentException("成员未列入files: " + name);
    File file = member(name);
    if (!file.isFile()) throw new IllegalArgumentException("成员不是普通文件: " + name);
    byte[] bytes;
    try (InputStream input = new FileInputStream(file)) { bytes = bounded(input, file.length(), memberLimit(name)); }
    CommunityProtocol.verify(bytes, expected);
    return bytes;
  }

  public List<JSONObject> ruleFiles() throws Exception {
    List<JSONObject> result = new ArrayList<>(rulePaths.size());
    for (String path : rulePaths) {
      JSONObject rules = readJson(path);
      CommunityProtocol.validateRuleFile(rules, manifest);
      result.add(rules);
    }
    return result;
  }

  private byte[] readManifestBytes() throws Exception { return readFile("pack.json"); }

  private void validateManifest() throws Exception {
    RuleFileValidator.fields(manifest, "schema", "schemaVersion", "id", "version", "displayName", "description",
        "license", "authors", "homepage", "target", "languages", "rules", "unityImages", "webImages", "web",
        "modules", "engineHooks", "files");
    CommunityProtocol.schema(manifest, "gtp.translation-pack/v1");
    for (String field : new String[]{"id", "version", "displayName", "license"}) CommunityProtocol.text(manifest, field);
    RuleFileValidator.optionalString(manifest, "description");
    validateDeclarations(manifest, manifest.getJSONObject("target"));
    RuleFileValidator.languages(manifest.getJSONObject("languages"));
    JSONObject listed = manifest.getJSONObject("files");
    for (Iterator<String> it = listed.keys(); it.hasNext();) {
      String path = memberPath(it.next());
      if (path.equals("pack.json")) throw new IllegalArgumentException("files不得列出pack.json");
      memberLimit(path);
      files.put(path, RuleFileValidator.hash(CommunityProtocol.text(listed, path)));
    }
    Set<String> paths = new HashSet<>();
    JSONArray rules = manifest.getJSONArray("rules");
    if (rules.length() == 0) throw new IllegalArgumentException("翻译包必须列出规则文件");
    for (int i = 0; i < rules.length(); i++) {
      String path = jsonReference(rules.getString(i));
      if (!paths.add(path)) throw new IllegalArgumentException("重复规则文件");
      rulePaths.add(path);
    }
    for (String field : new String[]{"unityImages", "webImages"}) {
      if (manifest.has(field) && !paths.add(jsonReference(manifest.getString(field))))
        throw new IllegalArgumentException("重复数据清单引用");
    }
  }

  // Index entries advertise these declarations before the ZIP is available.
  static void validateDeclarations(JSONObject manifest, JSONObject target) throws Exception {
    String homepage = RuleFileValidator.optionalString(manifest, "homepage");
    if (!homepage.isEmpty()) secureUrl(homepage, false);
    RuleFileValidator.strings(manifest.getJSONArray("authors"), true);
    RuleFileValidator.fields(target, "packageName", "signatureSha256", "engine", "versionCode", "versionName", "buildId");
    CommunityProtocol.validatePackage(CommunityProtocol.text(target, "packageName"));
    if (!"unity-il2cpp-tmp".equals(target.getString("engine"))) throw new IllegalArgumentException("未实现的引擎");
    JSONArray signers = target.getJSONArray("signatureSha256");
    RuleFileValidator.strings(signers, true);
    for (int i = 0; i < signers.length(); i++) RuleFileValidator.hash(signers.getString(i));
    if (target.has("versionCode")) RuleFileValidator.integer(target.get("versionCode"), 1, Integer.MAX_VALUE);
    for (String field : new String[]{"versionName", "buildId"}) if (target.has(field)) CommunityProtocol.text(target, field);
    if (manifest.has("web")) {
      JSONObject web = manifest.getJSONObject("web");
      RuleFileValidator.fields(web, "origins");
      JSONArray origins = web.getJSONArray("origins"); Set<String> seen = new HashSet<>();
      for (int i = 0; i < origins.length(); i++) {
        JSONObject origin = origins.getJSONObject(i);
        RuleFileValidator.fields(origin, "origin", "pathPrefix");
        String url = CommunityProtocol.text(origin, "origin"); secureUrl(url, true);
        String path = CommunityProtocol.text(origin, "pathPrefix");
        URI parsed = new URI(path); String decoded = parsed.getPath();
        if (!path.startsWith("/") || path.startsWith("//") || parsed.getRawQuery() != null
            || parsed.getRawFragment() != null || parsed.getRawAuthority() != null || decoded == null
            || decoded.contains("\\") || decoded.contains("*") || decoded.contains("?") || decoded.contains("#"))
          throw new IllegalArgumentException("网页路径前缀无效");
        for (String part : decoded.split("/", -1)) if (part.equals(".") || part.equals(".."))
          throw new IllegalArgumentException("网页路径前缀包含穿越");
        for (int j = 0; j < decoded.length(); j++) if (Character.isWhitespace(decoded.charAt(j)) || Character.isISOControl(decoded.charAt(j)))
          throw new IllegalArgumentException("网页路径前缀包含空白");
        if (!seen.add(url + "\n" + path)) throw new IllegalArgumentException("重复网页origin/路径");
      }
    }
    if (manifest.has("modules")) {
      JSONArray modules = manifest.getJSONArray("modules"); Set<String> seen = new HashSet<>();
      for (int i = 0; i < modules.length(); i++) {
        JSONObject module = modules.getJSONObject(i);
        RuleFileValidator.fields(module, "package", "provides");
        String name = CommunityProtocol.text(module, "package"); CommunityProtocol.validatePackage(name);
        if (!seen.add(name)) throw new IllegalArgumentException("重复推荐模块");
        RuleFileValidator.strings(module.getJSONArray("provides"), false);
      }
    }
    if (manifest.has("engineHooks")) {
      EngineHooksValidator.validate(manifest.getJSONObject("engineHooks"));
    }
  }

  private String jsonReference(String path) throws Exception {
    memberPath(path);
    if (!path.endsWith(".json") || !files.containsKey(path)) throw new IllegalArgumentException("未列出的JSON清单: " + path);
    return path;
  }

  private void verifyDirectory() throws Exception {
    Set<String> expected = new HashSet<>(files.keySet()); expected.add("pack.json");
    Set<String> directories = new HashSet<>();
    for (String path : expected) {
      for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1))
        directories.add(path.substring(0, slash));
    }
    scanDirectory(directory, "", expected, directories);
    if (!expected.isEmpty()) throw new IllegalArgumentException("翻译包缺少成员: " + expected.iterator().next());
    Map<String, int[]> pngs = new LinkedHashMap<>();
    Map<String, JSONObject> images = new LinkedHashMap<>();
    Set<String> rules = new HashSet<>(rulePaths);
    long total = readManifestBytes().length;
    for (String path : files.keySet()) {
      byte[] bytes = readFile(path); total += bytes.length;
      if (total > MAX_PACK_BYTES) throw new IllegalArgumentException("解压总量超过256 MiB");
      if (path.endsWith(".json")) {
        JSONObject document = CommunityProtocol.json(bytes);
        if (rules.contains(path)) CommunityProtocol.validateRuleFile(document, manifest);
        if (path.equals(manifest.optString("unityImages")) || path.equals(manifest.optString("webImages"))) images.put(path, document);
      } else if (path.endsWith(".png")) pngs.put(path, pngSize(bytes));
      else {
        String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        if (text.indexOf('\0') >= 0 || text.startsWith("#!")) throw new IllegalArgumentException("许可文本包含可执行数据");
      }
    }
    for (String field : new String[]{"unityImages", "webImages"})
      if (manifest.has(field)) validateImages(field, images.get(manifest.getString(field)), pngs);
  }

  private static void scanDirectory(File root, String prefix, Set<String> files, Set<String> directories) throws Exception {
    File[] children = root.listFiles();
    if (children == null) throw new IllegalArgumentException("无法读取翻译包目录");
    for (File child : children) {
      String name = prefix + child.getName(); memberPath(name);
      if (Files.isSymbolicLink(child.toPath())) throw new IllegalArgumentException("翻译包不允许符号链接");
      if (child.isDirectory()) {
        if (!directories.contains(name)) throw new IllegalArgumentException("未列出的目录: " + name);
        scanDirectory(child, name + "/", files, directories);
      } else if (!child.isFile() || !files.remove(name)) throw new IllegalArgumentException("未列出或非普通成员: " + name);
    }
  }

  private void validateImages(String section, JSONObject imageManifest, Map<String, int[]> pngs) throws Exception {
    RuleFileValidator.fields(imageManifest, "schema", "packageName", "versionCode", "sourceApkSha256", "images");
    boolean unity = section.equals("unityImages");
    String schema = unity ? "gtp.unity-image-overlays/v3" : "gtp.web-image-assets/v1";
    if (!schema.equals(imageManifest.getString("schema"))) throw new IllegalArgumentException("图片清单协议无效");
    if ((unity || imageManifest.has("packageName")) && !manifest.getJSONObject("target").getString("packageName").equals(imageManifest.getString("packageName")))
      throw new IllegalArgumentException("图片清单目标不一致");
    RuleFileValidator.integer(imageManifest.get("versionCode"), 1, Integer.MAX_VALUE);
    RuleFileValidator.hash(CommunityProtocol.text(imageManifest, "sourceApkSha256"));
    JSONArray images = imageManifest.getJSONArray("images");
    Set<String> selectors = new HashSet<>(), ids = new HashSet<>();
    int regionsCount = 0;
    if (unity && images.length() > 256) throw new IllegalArgumentException("Unity图片数量超限");
    for (int i = 0; i < images.length(); i++) {
      JSONObject image = images.getJSONObject(i); String selectorKey;
      if (!unity) {
        RuleFileValidator.fields(image, "imgUrl", "width", "height", "asset", "sha256", "byteLength", "sourceSha256");
        String url = CommunityProtocol.text(image, "imgUrl"); secureUrl(url, false); selectorKey = url;
        int width = RuleFileValidator.integer(image.get("width"), 1, Integer.MAX_VALUE);
        int height = RuleFileValidator.integer(image.get("height"), 1, Integer.MAX_VALUE);
        int[] png = imageAsset(manifest.getString(section), image, width, height, pngs);
        if (RuleFileValidator.integer(image.get("byteLength"), 1, MAX_PNG_BYTES) != png[2])
          throw new IllegalArgumentException("网页图片字节数不匹配");
        RuleFileValidator.hash(CommunityProtocol.text(image, "sourceSha256"));
        if (!manifest.has("web") || manifest.getJSONObject("web").getJSONArray("origins").length() == 0)
          throw new IllegalArgumentException("网页图片必须声明web.origins");
      } else {
        RuleFileValidator.fields(image, "id", "selector", "mode", "sourceWidth", "sourceHeight", "regions");
        if (!ids.add(CommunityProtocol.text(image, "id"))) throw new IllegalArgumentException("重复图片ID");
        JSONObject selector = image.getJSONObject("selector");
        String kind = selector.getString("kind"); JSONArray key = new JSONArray().put(kind);
        if (kind.equals("sprite")) {
          RuleFileValidator.fields(selector, "kind", "name", "texture");
          key.put(selectorText(selector, "name")).put(selectorText(selector, "texture"));
        } else if (kind.equals("resource")) {
          RuleFileValidator.fields(selector, "kind", "address"); key.put(selectorText(selector, "address"));
        } else throw new IllegalArgumentException("未知图片选择器");
        int width = RuleFileValidator.integer(image.get("sourceWidth"), 1, 8192);
        int height = RuleFileValidator.integer(image.get("sourceHeight"), 1, 8192);
        selectorKey = key.put(width).put(height).toString();
        String mode = image.getString("mode");
        if (!mode.equals("replace") && !mode.equals("overlay")) throw new IllegalArgumentException("未知图片模式");
        JSONArray regions = image.getJSONArray("regions"); regionsCount += regions.length();
        if (regionsCount > 2048 || mode.equals("replace") && regions.length() != 1)
          throw new IllegalArgumentException("图片区域数量无效");
        for (int j = 0; j < regions.length(); j++) {
          JSONObject region = regions.getJSONObject(j); RuleFileValidator.fields(region, "box", "asset", "sha256");
          JSONArray box = region.getJSONArray("box");
          if (box.length() != 4) throw new IllegalArgumentException("图片区域必须包含四个坐标");
          int x = RuleFileValidator.integer(box.get(0), 0, width), y = RuleFileValidator.integer(box.get(1), 0, height);
          int w = RuleFileValidator.integer(box.get(2), 1, width), h = RuleFileValidator.integer(box.get(3), 1, height);
          if ((long) x + w > width || (long) y + h > height || (long) w * h > 8_388_608L
              || mode.equals("replace") && (x != 0 || y != 0 || w != width || h != height))
            throw new IllegalArgumentException("图片区域超出原图或替换尺寸不匹配");
          imageAsset(manifest.getString(section), region, w, h, pngs);
        }
      }
      if (!selectors.add(selectorKey)) throw new IllegalArgumentException("重复图片选择器或URL");
    }
  }

  private int[] imageAsset(String manifestPath, JSONObject row, int width, int height, Map<String, int[]> pngs) throws Exception {
    String asset = memberPath(row.getString("asset")); int slash = manifestPath.lastIndexOf('/');
    String path = (slash < 0 ? "" : manifestPath.substring(0, slash + 1)) + asset;
    int[] png = pngs.get(path);
    if (png == null || !RuleFileValidator.hash(CommunityProtocol.text(row, "sha256")).equals(files.get(path))
        || png[0] != width || png[1] != height) throw new IllegalArgumentException("图片路径、摘要或尺寸不匹配: " + path);
    return png;
  }

  private static String selectorText(JSONObject selector, String field) throws Exception {
    String value = RuleFileValidator.boundedText(selector, field, 512);
    for (int i = 0; i < value.length(); i++) if (Character.isISOControl(value.charAt(i))) throw new IllegalArgumentException("图片选择器包含控制字符");
    return value;
  }

  private static void secureUrl(String value, boolean origin) throws Exception {
    URI uri = new URI(value);
    if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
        || uri.getPort() == 0 || uri.getPort() > 65535 || value.contains("*") || value.contains("\\")
        || uri.getRawAuthority().contains("%") || uri.getRawFragment() != null
        || origin && (!uri.getRawPath().isEmpty() || uri.getRawQuery() != null))
      throw new IllegalArgumentException("要求无凭据的HTTPS" + (origin ? " origin" : " URL"));
  }

  private File member(String path) throws Exception {
    if (!directory.isDirectory() || Files.isSymbolicLink(directory.toPath()))
      throw new IllegalArgumentException("翻译包根目录被替换");
    File file = directory;
    for (String part : memberPath(path).split("/")) {
      file = new File(file, part);
      if (Files.isSymbolicLink(file.toPath())) throw new IllegalArgumentException("成员路径包含符号链接");
    }
    if (!file.getCanonicalPath().startsWith(directory.getCanonicalPath() + File.separator))
      throw new IllegalArgumentException("成员逃离翻译包目录");
    return file;
  }

  static String memberPath(String name) {
    if (name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains(":"))
      throw new IllegalArgumentException("不安全成员路径: " + name);
    for (int i = 0; i < name.length(); i++) if (Character.isISOControl(name.charAt(i))) throw new IllegalArgumentException("成员路径包含控制字符");
    for (String part : name.split("/", -1)) if (part.isEmpty() || part.equals(".") || part.equals(".."))
      throw new IllegalArgumentException("成员路径包含穿越或空段: " + name);
    return name;
  }

  private static int memberLimit(String name) {
    memberPath(name);
    if (name.endsWith(".png")) return MAX_PNG_BYTES;
    String basename = name.substring(name.lastIndexOf('/') + 1);
    if (name.endsWith(".json") || basename.matches("(?:LICENSE|NOTICE)(?:\\.txt|\\.md)?")) return CommunityProtocol.MAX_JSON_BYTES;
    throw new IllegalArgumentException("包内不允许可执行代码或未知成员类型: " + name);
  }

  private static byte[] bounded(InputStream input, long length, int maximum) throws Exception {
    if (length < 0 || length > maximum) throw new IllegalArgumentException("成员超过大小限制");
    byte[] bytes = new byte[(int) length]; int offset = 0;
    while (offset < bytes.length) {
      int count = input.read(bytes, offset, bytes.length - offset);
      if (count == -1) throw new IllegalArgumentException("成员短于声明长度");
      offset += count;
    }
    if (input.read() != -1) throw new IllegalArgumentException("成员长于声明长度");
    return bytes;
  }

  private static byte[] zipBytes(ZipFile zip, ZipEntry entry) throws Exception {
    byte[] bytes;
    try (InputStream input = zip.getInputStream(entry)) { bytes = bounded(input, entry.getSize(), memberLimit(entry.getName())); }
    CRC32 crc = new CRC32(); crc.update(bytes);
    if (bytes.length != entry.getSize() || crc.getValue() != entry.getCrc()) throw new IllegalArgumentException("ZIP成员长度或CRC不匹配");
    return bytes;
  }

  private static void verifyZipDigest(File file, String expected) throws Exception {
    if (!file.isFile() || Files.isSymbolicLink(file.toPath()) || file.length() > MAX_PACK_BYTES) throw new IllegalArgumentException("原ZIP不存在或超限");
    MessageDigest digest = MessageDigest.getInstance("SHA-256"); long total = 0; byte[] buffer = new byte[8192]; int count;
    try (InputStream input = new FileInputStream(file)) {
      while ((count = input.read(buffer)) != -1) {
        total += count;
        if (total > MAX_PACK_BYTES) throw new IllegalArgumentException("ZIP超过256 MiB");
        digest.update(buffer, 0, count);
      }
    }
    if (!expected.equals(CommunityProtocol.hex(digest.digest()))) throw new IllegalArgumentException("原ZIP摘要不匹配");
  }

  /** java.util.zip不公开UNIX属性；直接核对中央目录，拒绝链接、执行位、加密和多卷。 */
  private static ZipFile archive(File file) throws Exception {
    ZipFile zip = new ZipFile(file, ZIP_CHARSET);
    try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
      long length = input.length();
      if (length > MAX_PACK_BYTES || length < 22) throw new IllegalArgumentException("ZIP长度无效");
      int tailSize = (int) Math.min(length, 65557); byte[] tail = new byte[tailSize];
      input.seek(length - tailSize); input.readFully(tail); int end = -1;
      for (int i = tail.length - 22; i >= 0; i--) if (le32(tail, i) == 0x06054b50L && i + 22 + le16(tail, i + 20) == tail.length) { end = i; break; }
      if (end < 0 || le16(tail, end + 4) != 0 || le16(tail, end + 6) != 0 || le16(tail, end + 8) != le16(tail, end + 10))
        throw new IllegalArgumentException("ZIP目录尾或卷号无效");
      long count = le16(tail, end + 10), size = le32(tail, end + 12), offset = le32(tail, end + 16);
      long directoryEnd = length - tailSize + end;
      if (count == 65535 || size == 0xffffffffL || offset == 0xffffffffL) {
        byte[] locator = new byte[20]; input.seek(directoryEnd - 20); input.readFully(locator);
        if (le32(locator, 0) != 0x07064b50L || le32(locator, 4) != 0 || le32(locator, 16) != 1) throw new IllegalArgumentException("ZIP64卷号无效");
        long zip64Offset = le64(locator, 8); byte[] record = new byte[56]; input.seek(zip64Offset); input.readFully(record);
        if (le32(record, 0) != 0x06064b50L || le64(record, 4) < 44 || zip64Offset + 12 + le64(record, 4) != directoryEnd - 20
            || le32(record, 16) != 0 || le32(record, 20) != 0 || le64(record, 24) != le64(record, 32)) throw new IllegalArgumentException("ZIP64目录无效");
        count = le64(record, 32); size = le64(record, 40); offset = le64(record, 48); directoryEnd = zip64Offset;
      }
      if (offset < 0 || size < 0 || offset > directoryEnd || size != directoryEnd - offset || count != zip.size())
        throw new IllegalArgumentException("ZIP目录范围无效");
      input.seek(offset); Enumeration<? extends ZipEntry> entries = zip.entries(); Set<String> names = new HashSet<>();
      long expanded = 0; byte[] header = new byte[46];
      List<long[]> localRanges = new ArrayList<>();
      for (long i = 0; i < count; i++) {
        input.readFully(header);
        if (le32(header, 0) != 0x02014b50L) throw new IllegalArgumentException("ZIP目录头无效");
        int flags = le16(header, 8), method = le16(header, 10), nameSize = le16(header, 28), extraSize = le16(header, 30), commentSize = le16(header, 32);
        long attributes = le32(header, 38); int mode = (int) (attributes >>> 16), type = mode & 0170000;
        if ((flags & (1 | 64 | 8192)) != 0 || method != ZipEntry.STORED && method != ZipEntry.DEFLATED
            || le16(header, 34) != 0 || type != 0 && type != 0100000 || (mode & 0111) != 0 || (attributes & 16) != 0)
          throw new IllegalArgumentException("ZIP成员不是普通无执行权限的数据文件");
        byte[] encodedName = new byte[nameSize]; input.readFully(encodedName);
        Charset charset = (flags & 2048) == 0 ? ZIP_CHARSET : StandardCharsets.UTF_8;
        String name = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(encodedName)).toString();
        ZipEntry entry = entries.nextElement(); memberPath(name);
        if (!name.equals(entry.getName()) || !names.add(name) || entry.isDirectory() || entry.getSize() < 0 || entry.getSize() > memberLimit(name))
          throw new IllegalArgumentException("ZIP成员重复、长度无效或名称被截断");
        expanded += entry.getSize();
        if (expanded > MAX_PACK_BYTES) throw new IllegalArgumentException("解压总量超过256 MiB");
        long next = input.getFilePointer() + extraSize + commentSize;
        if (next > directoryEnd) throw new IllegalArgumentException("ZIP目录成员越界");
        long localOffset = le32(header, 42);
        if (localOffset == 0xffffffffL) {
          byte[] extra = new byte[extraSize]; input.readFully(extra);
          localOffset = zip64LocalOffset(header, extra);
        }
        long localEnd = localEnd(input, localOffset, offset, encodedName, flags, method, entry);
        localRanges.add(new long[]{localOffset, localEnd});
        input.seek(next);
      }
      if (input.getFilePointer() != directoryEnd) throw new IllegalArgumentException("ZIP目录含额外数据");
      localRanges.sort((left, right) -> Long.compare(left[0], right[0]));
      long nextLocal = 0;
      for (long[] range : localRanges) {
        if (range[0] != nextLocal) throw new IllegalArgumentException("ZIP包含未列出的数据或重叠成员");
        nextLocal = range[1];
      }
      if (nextLocal != offset) throw new IllegalArgumentException("ZIP含未列出的本地成员");
      return zip;
    } catch (Exception error) { zip.close(); throw error; }
  }

  private static long zip64LocalOffset(byte[] header, byte[] extra) {
    for (int position = 0; position + 4 <= extra.length;) {
      int size = le16(extra, position + 2), end = position + 4 + size;
      if (end > extra.length) throw new IllegalArgumentException("ZIP64扩展字段越界");
      if (le16(extra, position) == 1) {
        int field = position + 4;
        if (le32(header, 24) == 0xffffffffL) field += 8;
        if (le32(header, 20) == 0xffffffffL) field += 8;
        if (field + 8 > end) throw new IllegalArgumentException("ZIP64缺少本地偏移");
        return le64(extra, field);
      }
      position = end;
    }
    throw new IllegalArgumentException("ZIP64缺少扩展字段");
  }

  private static long localEnd(RandomAccessFile input, long offset, long centralOffset,
      byte[] name, int flags, int method, ZipEntry entry) throws Exception {
    if (offset < 0 || offset > centralOffset - 30) throw new IllegalArgumentException("ZIP本地偏移无效");
    byte[] header = new byte[30]; input.seek(offset); input.readFully(header);
    int nameLength = le16(header, 26), extraLength = le16(header, 28);
    if (le32(header, 0) != 0x04034b50L || le16(header, 6) != flags || le16(header, 8) != method || nameLength != name.length)
      throw new IllegalArgumentException("ZIP本地头与中央目录不一致");
    for (byte value : name) if (input.readByte() != value) throw new IllegalArgumentException("ZIP本地名称与中央目录不一致");
    long end = offset + 30 + nameLength + extraLength + entry.getCompressedSize();
    if (entry.getCompressedSize() < 0 || end > centralOffset) throw new IllegalArgumentException("ZIP本地成员越界");
    if ((flags & 8) == 0) {
      long localCompressed = le32(header, 18), localExpanded = le32(header, 22);
      if (localCompressed == 0xffffffffL || localExpanded == 0xffffffffL) {
        byte[] extra = new byte[extraLength]; input.readFully(extra); boolean found = false;
        for (int position = 0; position + 4 <= extra.length;) {
          int extraEnd = position + 4 + le16(extra, position + 2);
          if (extraEnd > extra.length) throw new IllegalArgumentException("ZIP64本地扩展字段越界");
          if (le16(extra, position) == 1) {
            int field = position + 4;
            if (localExpanded == 0xffffffffL) {
              if (field + 8 > extraEnd) throw new IllegalArgumentException("ZIP64缺少本地展开长度");
              localExpanded = le64(extra, field); field += 8;
            }
            if (localCompressed == 0xffffffffL) {
              if (field + 8 > extraEnd) throw new IllegalArgumentException("ZIP64缺少本地压缩长度");
              localCompressed = le64(extra, field);
            }
            found = true; break;
          }
          position = extraEnd;
        }
        if (!found) throw new IllegalArgumentException("ZIP64缺少本地尺寸字段");
      }
      if (le32(header, 14) != entry.getCrc()
          || localCompressed != entry.getCompressedSize() || localExpanded != entry.getSize())
        throw new IllegalArgumentException("ZIP本地长度或CRC不一致");
      return end;
    }
    input.seek(end); byte[] word = new byte[4]; input.readFully(word);
    long crc = le32(word, 0);
    if (crc == 0x08074b50L) {
      input.readFully(word);
      if (le32(word, 0) == entry.getCrc()) crc = le32(word, 0);
      else if (crc == entry.getCrc()) input.seek(end + 4);
      else throw new IllegalArgumentException("ZIP数据描述符CRC无效");
    }
    if (crc != entry.getCrc()) throw new IllegalArgumentException("ZIP数据描述符CRC无效");
    boolean zip64 = le32(header, 18) == 0xffffffffL || le32(header, 22) == 0xffffffffL;
    byte[] sizes = new byte[zip64 ? 16 : 8]; input.readFully(sizes);
    long compressed = zip64 ? le64(sizes, 0) : le32(sizes, 0);
    long expanded = zip64 ? le64(sizes, 8) : le32(sizes, 4);
    if (compressed != entry.getCompressedSize() || expanded != entry.getSize() || input.getFilePointer() > centralOffset)
      throw new IllegalArgumentException("ZIP数据描述符长度无效");
    return input.getFilePointer();
  }

  private static int[] pngSize(byte[] bytes) {
    if (bytes.length < 8 || be32(bytes, 0) != 0x89504e47L || be32(bytes, 4) != 0x0d0a1a0aL) throw new IllegalArgumentException("不是PNG");
    int offset = 8, width = 0, height = 0; boolean idat = false, ended = false;
    while (offset <= bytes.length - 12) {
      long count = be32(bytes, offset); long end = (long) offset + 12 + count;
      if (end > bytes.length) throw new IllegalArgumentException("PNG块越界");
      int next = (int) end, kind = (int) be32(bytes, offset + 4);
      CRC32 crc = new CRC32(); crc.update(bytes, offset + 4, (int) count + 4);
      if (crc.getValue() != be32(bytes, next - 4)) throw new IllegalArgumentException("PNG CRC不符");
      if (offset == 8) {
        if (kind != 0x49484452 || count != 13) throw new IllegalArgumentException("PNG缺少IHDR");
        long w = be32(bytes, offset + 8), h = be32(bytes, offset + 12);
        int depth = bytes[offset + 16] & 255, color = bytes[offset + 17] & 255;
        boolean depthValid = color == 0 && (depth == 1 || depth == 2 || depth == 4 || depth == 8 || depth == 16)
            || color == 3 && (depth == 1 || depth == 2 || depth == 4 || depth == 8)
            || (color == 2 || color == 4 || color == 6) && (depth == 8 || depth == 16);
        if (w == 0 || h == 0 || w > Integer.MAX_VALUE || h > Integer.MAX_VALUE || !depthValid || bytes[offset + 18] != 0 || bytes[offset + 19] != 0
            || bytes[offset + 20] != 0 && bytes[offset + 20] != 1) throw new IllegalArgumentException("PNG IHDR无效");
        width = (int) w; height = (int) h;
      } else if (kind == 0x49484452) throw new IllegalArgumentException("PNG重复IHDR");
      idat |= kind == 0x49444154;
      if (kind == 0x49454e44) {
        if (count != 0 || next != bytes.length) throw new IllegalArgumentException("PNG尾随数据无效");
        ended = true; break;
      }
      offset = next;
    }
    if (!idat || !ended) throw new IllegalArgumentException("PNG不完整");
    return new int[]{width, height, bytes.length};
  }

  private static int le16(byte[] bytes, int offset) { return (bytes[offset] & 255) | (bytes[offset + 1] & 255) << 8; }
  private static long le32(byte[] bytes, int offset) { return (long) le16(bytes, offset) | (long) le16(bytes, offset + 2) << 16; }
  private static long le64(byte[] bytes, int offset) {
    long high = le32(bytes, offset + 4);
    if (high > 0x7fffffffL) throw new IllegalArgumentException("ZIP64整数越界");
    return le32(bytes, offset) | high << 32;
  }
  private static long be32(byte[] bytes, int offset) {
    return (long) (bytes[offset] & 255) << 24 | (long) (bytes[offset + 1] & 255) << 16 | (long) (bytes[offset + 2] & 255) << 8 | bytes[offset + 3] & 255;
  }

  private static void makeReadOnly(File file) throws Exception {
    if (file.isDirectory()) {
      File[] children = file.listFiles();
      if (children == null) throw new IllegalArgumentException("无法读取临时目录");
      for (File child : children) makeReadOnly(child);
    }
    if (!file.setReadOnly()) throw new IllegalArgumentException("无法将翻译包设为只读");
  }

  private static void deleteStaging(File file) {
    file.setWritable(true, true);
    if (file.isDirectory()) {
      File[] children = file.listFiles();
      if (children != null) for (File child : children) deleteStaging(child);
    }
    file.delete();
  }
}
