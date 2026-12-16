package io.github.community.gtp.runtime;

import android.util.Log;
import io.github.community.gtp.community.TranslationPack;
import io.github.community.gtp.community.CommunityProtocol;
import io.github.community.gtp.translation.TranslationRule;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/** Ordered, verified pack data; installation-bound assets never gate exact display text. */
final class TranslationPackRules {
  private final List<TranslationRule> rules;
  private final List<TextAssetRule> textAssets;
  private final List<TranslationRule> textAssetEntries;
  private final List<TextAssetTerm> textAssetTerms;
  private final List<TranslationRule> webRules;
  private final String webImages;
  private final Map<String, WebImageAssets.Artwork> webArtwork;
  private final String webOrigins;
  private final String webTemplates;
  private final String license;
  private final UnityImageRulePack imageOverlays;
  private final List<ContextRule> contextRules;
  private final DeclarativeEngineHooks engineHooks;

  private TranslationPackRules(List<TranslationRule> rules, List<TextAssetRule> textAssets,
      List<TextAssetTerm> textAssetTerms,
      List<TranslationRule> webRules, Map<String, WebImageAssets.Artwork> webArtwork,
      String webOrigins, String webTemplates, String license,
      UnityImageRulePack imageOverlays, List<ContextRule> contextRules,
      DeclarativeEngineHooks engineHooks) throws Exception {
    this.rules = Collections.unmodifiableList(CommunityProtocol.deterministic(rules));
    this.textAssets = Collections.unmodifiableList(textAssets);
    this.textAssetEntries = this.rules;
    this.textAssetTerms = Collections.unmodifiableList(textAssetTerms);
    this.webRules = Collections.unmodifiableList(CommunityProtocol.deterministic(webRules));
    this.webArtwork = webArtwork;
    this.webImages = WebImageAssets.json(webArtwork);
    this.webOrigins = webOrigins;
    this.webTemplates = webTemplates;
    this.license = license;
    this.imageOverlays = imageOverlays;
    this.contextRules = Collections.unmodifiableList(contextRules);
    this.engineHooks = engineHooks;
  }

  static TranslationPackRules load(TargetInstallationInfo installation,
      List<TranslationPackData> selected) throws Exception {
    if (installation == null || installation.packageName == null || installation.packageName.isEmpty()) {
      throw new IllegalArgumentException("缺少当前游戏的安装记录");
    }
    int user = installation.userId;
    String packageName = installation.packageName;
    InstallationSource sourceInstallation = new InstallationSource(installation);
    List<TranslationRule> decodedRules = new ArrayList<>();
    Map<String, TextAssetRule> assets = new LinkedHashMap<>();
    Set<String> assetConflicts = new HashSet<>();
    List<TextAssetTerm> assetTerms = new ArrayList<>();
    Map<List<String>, ContextRule> contexts = new LinkedHashMap<>();
    Set<List<String>> contextConflicts = new HashSet<>();
    List<TranslationRule> webRules = new ArrayList<>();
    List<WebImageAssets.Artwork> images = new ArrayList<>();
    JSONArray origins = new JSONArray(), templates = new JSONArray();
    Set<String> originKeys = new HashSet<>(), licenses = new LinkedHashSet<>();
    for (int packIndex = 0; packIndex < selected.size(); packIndex++) {
      TranslationPack pack = selected.get(packIndex).pack;
      JSONObject manifest = pack.manifest();
      licenses.add(manifest.getString("license"));
      JSONObject web = manifest.optJSONObject("web");
      if (web != null) {
        JSONArray rows = web.optJSONArray("origins");
        if (rows != null) for (int i = 0; i < rows.length(); i++) {
          JSONObject row = rows.getJSONObject(i);
          String key = row.getString("origin") + "\n" + row.getString("pathPrefix");
          if (originKeys.add(key)) origins.put(row);
        }
      }
      boolean webImagesApplicable = true;
      List<JSONObject> files = pack.ruleFiles();
      for (int fileIndex = 0; fileIndex < files.size(); fileIndex++) {
        JSONObject payload = files.get(fileIndex);
        String namespace = "p" + packIndex + ":r" + fileIndex;
        List<TranslationRule> exact = compactRules(CommunityProtocol.rules(payload, namespace));
        decodedRules.addAll(exact);
        webRules.addAll(sectionRules(payload, "webRules", namespace));
        JSONArray rows = payload.optJSONArray("templates");
        if (rows != null) for (int i = 0; i < rows.length(); i++) {
          templates.put(rows.getJSONObject(i));
        }
        rows = payload.optJSONArray("contextRules");
        if (rows != null) for (int i = 0; i < rows.length(); i++) {
          ContextRule rule = new ContextRule(namespace, rows.getJSONObject(i));
          List<String> key = Arrays.asList(
              rule.source, rule.ancestor[0], rule.ancestor[1], rule.ancestor[2]);
          ContextRule previous = contexts.get(key);
          if (previous == null) contexts.put(key, rule);
          else if (!previous.target.equals(rule.target)) contextConflicts.add(key);
        }
        rows = payload.optJSONArray("terms");
        if (rows != null) {
          if (rows.length() > 50000 - assetTerms.size()) {
            throw new IllegalArgumentException("资源表回退词条数量超限");
          }
          // Native table matching retains tier/length ordering and suppresses ambiguous terms.
          for (int i = 0; i < rows.length(); i++) {
            assetTerms.add(new TextAssetTerm(rows.getJSONObject(i)));
          }
        }
        boolean applicable = sourceInstallation.matches(payload, "textAssetVersionCode");
        webImagesApplicable &= applicable;
        rows = payload.optJSONArray("textAssets");
        if (!applicable || rows == null) continue;
        for (int i = 0; i < rows.length(); i++) {
          JSONObject row = rows.getJSONObject(i);
          TextAssetRule rule = new TextAssetRule(
              runtimeId(namespace + ":asset:" + row.getString("id")),
              row.getString("source"), row.getString("target"), row.optBoolean("cellFallback", false));
          TextAssetRule previous = assets.get(rule.source);
          if (previous == null) assets.put(rule.source, rule);
          else if (!previous.target.equals(rule.target)) assetConflicts.add(rule.source);
          else if (previous.cellFallback && !rule.cellFallback) {
            assets.put(rule.source, new TextAssetRule(previous.id, previous.source, previous.target, false));
          }
        }
      }
      String imageManifest = manifest.optString("webImages");
      if (!imageManifest.isEmpty()) {
        JSONObject imageData = pack.readJson(imageManifest);
        if (webImagesApplicable && sourceInstallation.matches(imageData, "versionCode")) {
          images.addAll(WebImageAssets.load(pack, imageManifest, imageData));
        } else {
          Log.i(GtpTranslationRuntime.TAG, "event=WEB_IMAGE_RULES_NOT_APPLICABLE user=" + user
              + " package=" + packageName + " installedVersionCode=" + installation.versionCode
              + " reason=source-installation-mismatch action=keep-original");
        }
      }
    }
    for (String key : assetConflicts) assets.remove(key);
    for (List<String> key : contextConflicts) contexts.remove(key);
    if (contexts.size() > 512) throw new IllegalArgumentException("界面上下文规则数量超限");
    return new TranslationPackRules(decodedRules, new ArrayList<>(assets.values()),
        assetTerms, webRules, WebImageAssets.definitions(images),
        origins.toString(), templates.toString(), String.join("; ", licenses),
        UnityImageRulePack.load(selected, sourceInstallation), new ArrayList<>(contexts.values()),
        DeclarativeEngineHooks.load(selected));
  }

  List<TranslationRule> rules() { return rules; }
  List<TextAssetRule> textAssets() { return textAssets; }
  List<TranslationRule> textAssetEntries() { return textAssetEntries; }
  List<TextAssetTerm> textAssetTerms() { return textAssetTerms; }
  List<TranslationRule> webRules() { return webRules; }
  String webImages() { return webImages; }
  Map<String, WebImageAssets.Artwork> webArtwork() { return webArtwork; }
  String webOrigins() { return webOrigins; }
  String webTemplates() { return webTemplates; }
  String license() { return license; }
  UnityImageRulePack imageOverlays() { return imageOverlays; }
  List<ContextRule> contextRules() { return contextRules; }
  DeclarativeEngineHooks engineHooks() { return engineHooks; }

  private static List<TranslationRule> sectionRules(JSONObject payload, String field,
      String namespace) throws Exception {
    JSONArray rows = payload.optJSONArray(field);
    if (rows == null || rows.length() == 0) return Collections.emptyList();
    List<TranslationRule> rules = new ArrayList<>(rows.length());
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      rules.add(new TranslationRule(runtimeId(namespace + ":" + field + ":" + row.getString("id")),
          TranslationRule.MatchMode.EXACT, row.getString("source"), row.getString("target"),
          row.optInt("priority", 0)));
    }
    return rules;
  }

  private static List<TranslationRule> compactRules(List<TranslationRule> rules) throws Exception {
    for (int i = 0; i < rules.size(); i++) {
      TranslationRule rule = rules.get(i);
      String id = runtimeId(rule.id());
      if (!id.equals(rule.id())) rules.set(i, new TranslationRule(
          id, rule.mode(), rule.source(), rule.target(), rule.priority()));
    }
    return rules;
  }

  private static String runtimeId(String id) throws Exception {
    boolean ascii = id.length() < 96;
    for (int i = 0; ascii && i < id.length(); i++) {
      char ch = id.charAt(i);
      ascii = ch >= 32 && ch <= 126;
    }
    // JNI uses modified UTF-8; keep native IDs ASCII rather than undercounting surrogate pairs.
    return ascii ? id : CommunityProtocol.sha256(id.getBytes(StandardCharsets.UTF_8));
  }

  static String imagePath(String manifest, String relative) {
    if (relative.isEmpty() || relative.startsWith("/") || relative.contains("\\")
        || relative.indexOf(':') >= 0 || relative.indexOf('\0') >= 0) {
      throw new IllegalArgumentException("图片资产路径无效");
    }
    for (String part : relative.split("/", -1)) {
      if (part.isEmpty() || part.equals(".") || part.equals("..")) {
        throw new IllegalArgumentException("图片资产路径不能穿越目录");
      }
    }
    return manifest.substring(0, manifest.lastIndexOf('/') + 1) + relative;
  }

  static byte[] imageBytes(TranslationPack pack, String path, int maximum) throws Exception {
    File directory = pack.directory().getCanonicalFile();
    File file = new File(directory, path).getCanonicalFile();
    if (!file.getPath().startsWith(directory.getPath() + File.separator)) {
      throw new IllegalArgumentException("图片资产不在翻译包目录内");
    }
    long length = file.length();
    if (length < 24 || length > maximum) throw new IllegalArgumentException("图片资产大小无效");
    // Pack validation ties the image-manifest SHA to files; readFile rechecks that digest.
    byte[] bytes = pack.readFile(path);
    if (bytes.length != length) throw new IllegalArgumentException("图片资产大小发生变化");
    return bytes;
  }

  /** One lazy digest per load, always from the verified current base APK path. */
  static final class InstallationSource {
    final TargetInstallationInfo installation;
    private String apkSha256;

    InstallationSource(TargetInstallationInfo installation) { this.installation = installation; }

    boolean matches(JSONObject data, String versionField) throws Exception {
      if (data.has(versionField) && data.getLong(versionField) != installation.versionCode) return false;
      if (!data.has("sourceApkSha256")) return true;
      if (apkSha256 == null) {
        if (installation.baseCodePath == null || installation.baseCodePath.isEmpty()) {
          throw new IllegalArgumentException("来源校验缺少当前安装 APK 路径");
        }
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(installation.baseCodePath)) {
          byte[] buffer = new byte[64 * 1024];
          int count;
          while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte value : digest.digest()) {
          hex.append(Character.forDigit((value & 255) >> 4, 16));
          hex.append(Character.forDigit(value & 15, 16));
        }
        apkSha256 = hex.toString();
      }
      return apkSha256.equals(data.getString("sourceApkSha256"));
    }
  }

  static final class ContextRule {
    final String id, source, target;
    final String[] ancestor;

    ContextRule(String namespace, JSONObject row) throws Exception {
      id = runtimeId(namespace + ":context:" + row.getString("id"));
      source = row.getString("source");
      target = row.getString("target");
      JSONObject type = row.getJSONObject("ancestor");
      ancestor = new String[] {type.getString("assembly"), type.getString("namespace"),
          type.getString("class")};
      if (id.length() > 95 || source.isEmpty() || target.isEmpty()
          || source.length() > 8192 || target.length() > 8192) {
        throw new IllegalArgumentException("界面上下文规则内容无效");
      }
      for (int i = 0; i < ancestor.length; i++) {
        if (ancestor[i].length() > 256 || !(i == 1 && ancestor[i].isEmpty())
            && !ancestor[i].matches("[A-Za-z0-9_.+-]+")) {
          throw new IllegalArgumentException("界面组件选择器无效");
        }
      }
    }
  }

  static final class TextAssetRule {
    final String id;
    final String source;
    final String target;
    final boolean cellFallback;

    TextAssetRule(String id, String source, String target, boolean cellFallback) {
      if (id.isEmpty() || source.isEmpty() || target.isEmpty()) {
        throw new IllegalArgumentException("TextAsset 规则不能为空");
      }
      this.id = id;
      this.source = source;
      this.target = target;
      this.cellFallback = cellFallback;
    }
  }

  static final class TextAssetTerm {
    final String source;
    final String target;
    final int tier;
    final boolean whole;

    TextAssetTerm(JSONObject row) throws Exception {
      source = row.getString("source");
      target = row.getString("target");
      tier = row.getInt("tier");
      whole = row.optBoolean("whole", false);
      if (source.isEmpty() || target.isEmpty() || tier < 1 || tier > 9
          || source.length() > 256 || target.length() > 256) {
        throw new IllegalArgumentException("资源表回退词条无效");
      }
    }
  }
}
