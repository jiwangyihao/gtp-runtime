package io.github.community.gtp.community;

import io.github.community.gtp.translation.TranslationRule;
import java.io.File;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Wire validation and deterministic data operations; no Android, network or executable loader. */
public final class CommunityProtocol {
  public static final int MAX_JSON_BYTES = 16 * 1024 * 1024;
  private CommunityProtocol() {}

  public static JSONObject json(byte[] bytes) throws Exception {
    if (bytes.length > MAX_JSON_BYTES) throw new JSONException("JSON超过16 MiB");
    String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    return StrictJson.parse(text);
  }

  public static void schema(JSONObject object, String name) throws JSONException {
    int version = "gtp.community-configuration/v2".equals(name) ? 2 : 1;
    if (!name.equals(object.getString("schema"))
        || RuleFileValidator.integer(object.get("schemaVersion"), version, version) != version)
      throw new JSONException("不支持的协议或版本，要求 " + name + " / schemaVersion=" + version);
  }

  public static String text(JSONObject object, String field) throws JSONException {
    Object raw = object.get(field);
    if (!(raw instanceof String)) throw new JSONException(field + "必须是字符串");
    String value = (String) raw;
    StrictJson.unicode(value);
    if (value.trim().isEmpty()) throw new JSONException(field + "不能为空");
    return value;
  }

  public static String https(String value) throws Exception {
    URI uri = new URI(value.trim()).normalize();
    if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
        || uri.getRawFragment() != null || uri.getRawPath().contains("\\"))
      throw new IllegalArgumentException("来源和制品地址必须是完整HTTPS URL（不允许文件路径或fragment）");
    String authority = (uri.getRawUserInfo() == null ? "" : uri.getRawUserInfo() + "@")
        + uri.getHost().toLowerCase(Locale.ROOT) + (uri.getPort() == -1 || uri.getPort() == 443 ? "" : ":" + uri.getPort());
    return "https://" + authority + (uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
        + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
  }

  public static boolean exportableUrl(String value) throws Exception {
    URI uri = new URI(https(value));
    return uri.getRawUserInfo() == null && uri.getRawQuery() == null;
  }

  public static String sha256(byte[] bytes) throws Exception {
    return hex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  static String hex(byte[] bytes) {
    char[] digits = "0123456789abcdef".toCharArray(), output = new char[bytes.length * 2];
    for (int i = 0; i < bytes.length; i++) {
      output[i * 2] = digits[(bytes[i] & 255) >>> 4];
      output[i * 2 + 1] = digits[bytes[i] & 15];
    }
    return new String(output);
  }

  public static void verify(byte[] bytes, String expected) throws Exception {
    if (!expected.matches("[0-9a-fA-F]{64}")) throw new IllegalArgumentException("SHA256格式错误");
    if (!sha256(bytes).equalsIgnoreCase(expected)) throw new IllegalArgumentException("SHA256摘要不匹配，未安装制品");
  }

  public static String key(String source, String type, String id, String version, String sha) throws Exception {
    return source + ":" + type + ":" + sha256((id + "\n" + version + "\n" + sha).getBytes(StandardCharsets.UTF_8));
  }

  public static JSONArray index(byte[] bytes, String indexUrl, String source, String sourceName) throws Exception {
    JSONObject root = json(bytes);
    schema(root, "gtp.community-index/v1");
    text(root, "id"); text(root, "name");
    JSONArray artifacts = root.getJSONArray("artifacts"), entries = new JSONArray();
    URI base = new URI(https(indexUrl));
    Set<String> keys = new HashSet<>();
    for (int i = 0; i < artifacts.length(); i++) {
      JSONObject manifest = artifacts.getJSONObject(i);
      if (manifest.has("manifest")) manifest = manifest.getJSONObject("manifest");
      schema(manifest, "gtp.community-artifact/v1");
      JSONObject artifact = manifest.getJSONObject("artifact");
      String sha = text(artifact, "sha256").toLowerCase(Locale.ROOT);
      if (!sha.matches("[0-9a-f]{64}")) throw new JSONException("制品SHA256格式错误");
      JSONObject entry = entry(manifest, source, sourceName, sha, false);
      URI url = base.resolve(text(artifact, "url"));
      // Check before normalization: an explicit empty port would otherwise disappear.
      String authority = url.getRawAuthority();
      if (url.getPort() == 0 || url.getPort() > 65535 || authority != null && authority.endsWith(":"))
        throw new JSONException("制品地址端口无效");
      entry.put("url", https(url.toString()));
      entry.put("manifest", manifest);
      if (!keys.add(entry.getString("key"))) throw new JSONException("索引包含重复制品pin");
      entries.put(entry);
    }
    return entries;
  }

  public static JSONObject entry(JSONObject manifest, String source, String sourceName, String sha, boolean builtIn) throws Exception {
    String type = text(manifest, "type");
    if (!type.equals("translation-pack") && !type.equals("module"))
      throw new JSONException("未知制品类型: " + type);
    String id = text(manifest, "id"), version = text(manifest, "version");
    JSONArray packages = new JSONArray(), targets = manifest.getJSONArray("targets");
    JSONObject entry = new JSONObject().put("key", key(source, type, id, version, sha)).put("id", id).put("type", type)
        .put("name", text(manifest, "name")).put("version", version).put("sourceId", source)
        .put("sourceName", sourceName).put("description", RuleFileValidator.optionalString(manifest, "description"))
        .put("license", text(manifest, "license")).put("authors", manifest.getJSONArray("authors"))
        .put("homepage", RuleFileValidator.optionalString(manifest, "homepage"))
        .put("sha256", sha).put("installed", false).put("updateAvailable", false);
    if (type.equals("translation-pack")) {
      if (targets.length() != 1) throw new JSONException("翻译包必须声明唯一目标");
      JSONObject target = targets.getJSONObject(0);
      TranslationPack.validateDeclarations(manifest, target);
      packages.put(target.getString("packageName"));
      entry.put("targetConstraints", new JSONObject(target.toString())).put("engine", target.getString("engine"))
          .put("webOrigins", manifest.has("web")
              ? new JSONArray(manifest.getJSONObject("web").getJSONArray("origins").toString()) : new JSONArray())
          .put("recommendedModules", manifest.has("modules")
              ? new JSONArray(manifest.getJSONArray("modules").toString()) : new JSONArray())
          .put("engineHooks", manifest.has("engineHooks")
              ? new JSONObject(manifest.getJSONObject("engineHooks").toString()) : new JSONObject());
    } else {
      for (int i = 0; i < targets.length(); i++) {
        Object target = targets.get(i);
        String pkg = target instanceof JSONObject ? text((JSONObject) target, "packageName") : targets.getString(i);
        validatePackage(pkg); packages.put(pkg);
      }
    }
    return entry.put("targetPackages", packages);
  }

  /** 宿主列表逐个核验制品；失败仍保留已安装元数据，让用户能够定位并移除坏包。 */
  public static void refreshPackSnapshot(JSONObject entry, File packsDirectory) throws JSONException {
    try {
      String sha = text(entry, "sha256");
      if (!sha.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("损坏的制品摘要");
      TranslationPack pack = TranslationPack.open(new File(packsDirectory, sha), sha);
      packMetadata(entry, pack.manifest());
      entry.remove("validationError");
    } catch (Exception error) {
      String message = error.getMessage();
      entry.put("validationError", message == null || message.trim().isEmpty()
          ? error.getClass().getSimpleName() : message);
    }
  }

  public static void packMetadata(JSONObject entry, JSONObject pack) throws JSONException {
    JSONObject target = pack.getJSONObject("target"), web = pack.optJSONObject("web");
    JSONObject hooks = pack.optJSONObject("engineHooks");
    entry.put("targetConstraints", target).put("engine", target.getString("engine"))
        .put("webOrigins", web == null ? new JSONArray() : web.getJSONArray("origins"))
        .put("recommendedModules", pack.optJSONArray("modules") == null ? new JSONArray() : pack.getJSONArray("modules"))
        .put("engineHooks", hooks == null ? new JSONObject() : new JSONObject(hooks.toString()))
        .put("license", pack.getString("license")).put("authors", pack.getJSONArray("authors"))
        .put("description", pack.optString("description")).put("homepage", pack.optString("homepage"));
  }

  public static List<TranslationRule> rules(JSONObject root, String namespace) throws Exception {
    RuleFileValidator.validate(root, null);
    List<TranslationRule> result = new ArrayList<>();
    for (String field : new String[]{"rules", "nonstoryRules"}) {
      JSONArray rows = root.optJSONArray(field);
      if (rows == null) continue;
      for (int i = 0; i < rows.length(); i++) {
        JSONObject row = rows.getJSONObject(i);
        String id = namespace + ":" + (field.equals("rules") ? "" : field + ":") + text(row, "id");
        result.add(new TranslationRule(id, TranslationRule.MatchMode.EXACT,
            text(row, "source"), text(row, "target"), row.optInt("priority", 0)));
      }
    }
    return result;
  }

  /** 校验所有数据段；其他消费者只能使用通过该入口验证的原始 JSON。 */
  public static void validateRuleFile(JSONObject root, JSONObject packManifest) throws Exception {
    if (packManifest == null) throw new IllegalArgumentException("缺少翻译包清单");
    RuleFileValidator.validate(root, packManifest);
  }

  /** Resolve the maximum priority first; ties with differing targets produce no output. */
  public static List<TranslationRule> deterministic(List<TranslationRule> rules) {
    Map<String, TranslationRule> best = new LinkedHashMap<>(); Set<String> conflicts = new HashSet<>();
    for (TranslationRule rule : rules) {
      TranslationRule prior = best.get(rule.source());
      if (prior == null || rule.priority() > prior.priority()) {
        best.put(rule.source(), rule); conflicts.remove(rule.source());
      } else if (rule.priority() == prior.priority() && !rule.target().equals(prior.target())) conflicts.add(rule.source());
    }
    List<TranslationRule> result = new ArrayList<>();
    for (TranslationRule rule : best.values()) if (!conflicts.contains(rule.source())) result.add(rule);
    return result;
  }

  public static void validatePackage(String pkg) {
    if (!pkg.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+"))
      throw new IllegalArgumentException("无效packageName");
  }

  public static String scope(String key) {
    int colon = key.indexOf(':');
    if (colon < 1 || !key.substring(0, colon).matches("0|[1-9][0-9]*")) throw new IllegalArgumentException("无效user:package作用域");
    int user = Integer.parseInt(key.substring(0, colon));
    if (user < 0) throw new IllegalArgumentException("user不能为负数");
    validatePackage(key.substring(colon + 1)); return key;
  }

  public static JSONObject emptyState() throws JSONException {
    return new JSONObject().put("schema", "gtp.community-configuration/v2").put("schemaVersion", 2)
        .put("sources", new JSONArray()).put("installed", new JSONArray()).put("assignments", new JSONArray())
        .put("pendingModuleScopes", new JSONObject());
  }

  /** 内部状态迁移保留来源、模块字节记录和作用域；旧数据选择没有默认替代物。 */
  public static JSONObject migrateState(JSONObject original) throws Exception {
    JSONObject state = new JSONObject(original.toString());
    String schema = state.getString("schema");
    int version = RuleFileValidator.integer(state.get("schemaVersion"), 1, 2);
    if ("gtp.community-configuration/v2".equals(schema) && version == 2) return state;
    if (!"gtp.community-configuration/v1".equals(schema) || version != 1)
      throw new JSONException("不支持的社区配置版本");
    state.put("schema", "gtp.community-configuration/v2").put("schemaVersion", 2);
    state.put("installed", modulePins(state.getJSONArray("installed")));
    if (state.has("restoredPins")) state.put("restoredPins", modulePins(state.getJSONArray("restoredPins")));
    state.put("assignments", new JSONArray());
    JSONArray sources = state.getJSONArray("sources");
    for (int i = 0; i < sources.length(); i++) {
      JSONObject source = sources.getJSONObject(i);
      if (source.has("cache")) source.put("cache", modulePins(source.getJSONArray("cache")));
    }
    return state;
  }

  private static JSONArray modulePins(JSONArray pins) throws Exception {
    JSONArray result = new JSONArray();
    for (int i = 0; i < pins.length(); i++) {
      JSONObject pin = pins.getJSONObject(i);
      if ("module".equals(pin.getString("type"))) {
        pin.remove("builtIn");
        result.put(pin);
      }
    }
    return result;
  }

  /** Merge exact pins without treating missing bytes as an installed artifact. */
  public static JSONArray mergePins(JSONArray previous, JSONArray incoming) throws Exception {
    Map<String, JSONObject> merged = new LinkedHashMap<>();
    for (JSONArray rows : new JSONArray[]{previous, incoming}) {
      if (rows == null) continue;
      for (int i = 0; i < rows.length(); i++) {
        JSONObject pin = rows.getJSONObject(i), copy = new JSONObject();
        for (String field : new String[]{"key", "sourceId", "type", "id", "version", "sha256"}) copy.put(field, pin.getString(field));
        merged.put(copy.getString("key"), copy);
      }
    }
    JSONArray result = new JSONArray();
    for (JSONObject pin : merged.values()) result.put(pin);
    return result;
  }

  /** Preserve restore intentions while exporting no executable state or payload bytes. */
  public static JSONObject backup(JSONObject state, JSONArray actualPins, JSONObject activeScopes) throws Exception {
    JSONObject result = emptyState(); JSONArray sources = state.getJSONArray("sources");
    for (int i = 0; i < sources.length(); i++) {
      JSONObject source = sources.getJSONObject(i), out = new JSONObject()
          .put("id", source.getString("id")).put("name", source.getString("name")).put("enabled", source.optBoolean("enabled"));
      String url = source.optString("url");
      if (!source.optBoolean("requiresUrl") && !url.isEmpty() && exportableUrl(url)) out.put("url", url);
      else out.put("requiresUrl", true).put("enabled", false);
      result.getJSONArray("sources").put(out);
    }
    result.put("installed", mergePins(state.optJSONArray("restoredPins"), actualPins));
    result.put("assignments", state.getJSONArray("assignments"));
    JSONArray directAssignments = state.optJSONArray("directAssignments");
    if (directAssignments != null && directAssignments.length() > 0) {
      result.put("directAssignments", directAssignments);
    }
    result.put("moduleScopes", pendingScopes(activeScopes, state.optJSONObject("pendingModuleScopes")));
    // The existing parser applies the whitelist and detaches every nested value.
    JSONObject clean = configuration(result.toString());
    clean.remove("pendingModuleScopes");
    return clean;
  }

  public static JSONObject configuration(String json) throws Exception {
    JSONObject state = migrateState(json(json.getBytes(StandardCharsets.UTF_8)));
    JSONArray sources = state.getJSONArray("sources"), pins = state.getJSONArray("installed"), assignments = state.getJSONArray("assignments");
    Set<String> ids = new HashSet<>(), urls = new HashSet<>();
    for (int i = 0; i < sources.length(); i++) {
      JSONObject source = sources.getJSONObject(i); String id = text(source, "id");
      if (!ids.add(id)) throw new JSONException("重复source ID");
      if (!source.optBoolean("requiresUrl")) {
        String url = https(text(source, "url"));
        if (!exportableUrl(url)) throw new JSONException("恢复文件不能包含带凭据的URL");
        if (!urls.add(url)) throw new JSONException("重复来源URL");
        source.put("url", url);
      }
    }
    ids.clear();
    for (int i = 0; i < pins.length(); i++) {
      JSONObject pin = pins.getJSONObject(i);
      String key = text(pin, "key");
      if (!text(pin, "sha256").matches("[0-9a-f]{64}")) throw new JSONException("安装pin摘要格式错误");
      String type = text(pin, "type");
      if (!type.equals("translation-pack") && !type.equals("module")) throw new JSONException("安装pin类型错误");
      if (!ids.add(key) || !key.equals(key(text(pin, "sourceId"), text(pin, "type"), text(pin, "id"), text(pin, "version"), text(pin, "sha256"))))
        throw new JSONException("损坏或重复安装pin");
    }
    ids.clear();
    for (int i = 0; i < assignments.length(); i++) {
      JSONObject a = assignments.getJSONObject(i);
      String game = scope(RuleFileValidator.integer(a.get("userId"), 0, Integer.MAX_VALUE) + ":" + text(a, "packageName"));
      if (!ids.add(game)) throw new JSONException("重复游戏配置");
      if (a.has("profileKey") || a.has("ruleKeys")) throw new JSONException("v2配置不支持旧数据选择");
      if (a.has("packKeys")) {
        JSONArray keys = a.getJSONArray("packKeys"); Set<String> seen = new HashSet<>();
        for (int j = 0; j < keys.length(); j++) {
          String key = keys.getString(j);
          if (!key.matches(".+:translation-pack:[0-9a-f]{64}") || !seen.add(key))
            throw new JSONException("无效或重复翻译包pin");
        }
      }
    }
    JSONArray directAssignments = state.optJSONArray("directAssignments");
    if (directAssignments != null) {
      ids.clear();
      for (int i = 0; i < directAssignments.length(); i++) {
        JSONObject a = directAssignments.getJSONObject(i);
        String pkg = text(a, "packageName");
        validatePackage(pkg);
        if (!ids.add(pkg)) throw new JSONException("重复直连模式游戏配置");
        if (a.has("enabled") && !(a.get("enabled") instanceof Boolean))
          throw new JSONException("enabled必须是布尔值");
        if (a.has("packKeys")) {
          JSONArray keys = a.getJSONArray("packKeys"); Set<String> seen = new HashSet<>();
          for (int j = 0; j < keys.length(); j++) {
            String key = keys.getString(j);
            if (!key.matches(".+:translation-pack:[0-9a-f]{64}") || !seen.add(key))
              throw new JSONException("无效或重复翻译包pin");
          }
        }
      }
    }
    JSONObject scopes = state.optJSONObject("moduleScopes");
    if (scopes != null) for (java.util.Iterator<String> it = scopes.keys(); it.hasNext();) {
      String pkg = it.next(); validatePackage(pkg); JSONArray keys = scopes.getJSONArray(pkg);
      for (int j = 0; j < keys.length(); j++) scope(keys.getString(j));
    }
    JSONObject clean = emptyState();
    for (int i = 0; i < sources.length(); i++) {
      JSONObject source = sources.getJSONObject(i), out = new JSONObject().put("id", source.getString("id"))
          .put("name", text(source, "name")).put("enabled", source.optBoolean("enabled"));
      if (source.optBoolean("requiresUrl")) out.put("requiresUrl", true).put("enabled", false);
      else out.put("url", source.getString("url"));
      clean.getJSONArray("sources").put(out);
    }
    for (int i = 0; i < pins.length(); i++) {
      JSONObject pin = pins.getJSONObject(i), out = new JSONObject();
      for (String field : new String[]{"key", "sourceId", "type", "id", "version", "sha256"}) out.put(field, pin.getString(field));
      clean.getJSONArray("installed").put(out);
    }
    for (int i = 0; i < assignments.length(); i++) {
      JSONObject a = assignments.getJSONObject(i), out = new JSONObject().put("userId", a.getInt("userId"))
          .put("packageName", a.getString("packageName"));
      if (a.has("packKeys")) out.put("packKeys", new JSONArray(a.getJSONArray("packKeys").toString()));
      clean.getJSONArray("assignments").put(out);
    }
    if (directAssignments != null) {
      JSONArray cleanDirect = new JSONArray();
      for (int i = 0; i < directAssignments.length(); i++) {
        JSONObject a = directAssignments.getJSONObject(i);
        JSONObject out = new JSONObject()
            .put("packageName", a.getString("packageName"))
            .put("enabled", a.optBoolean("enabled", false));
        if (a.has("packKeys")) out.put("packKeys", new JSONArray(a.getJSONArray("packKeys").toString()));
        cleanDirect.put(out);
      }
      clean.put("directAssignments", cleanDirect);
    }
    clean.put("moduleScopes", pendingScopes(null, scopes));
    clean.put("pendingModuleScopes", pendingScopes(null, state.optJSONObject("pendingModuleScopes")));
    return clean;
  }

  /** Removing discovery never removes installed byte pins or per-game selections. */
  public static JSONObject removeSource(JSONObject original, String id) throws Exception {
    JSONObject state = new JSONObject(original.toString()); JSONArray remaining = new JSONArray();
    JSONArray sources = state.getJSONArray("sources");
    for (int i = 0; i < sources.length(); i++) if (!id.equals(sources.getJSONObject(i).getString("id"))) remaining.put(sources.getJSONObject(i));
    state.put("sources", remaining); return state;
  }

  /** 只更新制品登记，不读取制品字节；损坏的未选中包也必须能够移除。 */
  public static void removeArtifactPin(JSONObject state, String key) throws JSONException {
    JSONArray assignments = state.getJSONArray("assignments");
    for (int i = 0; i < assignments.length(); i++) {
      JSONArray keys = assignments.getJSONObject(i).optJSONArray("packKeys");
      if (keys != null) for (int j = 0; j < keys.length(); j++) {
        if (key.equals(keys.getString(j))) throw new IllegalStateException("翻译包被游戏引用，请先取消选择");
      }
    }
    JSONArray directAssignments = state.optJSONArray("directAssignments");
    if (directAssignments != null) {
      for (int i = 0; i < directAssignments.length(); i++) {
        JSONArray keys = directAssignments.getJSONObject(i).optJSONArray("packKeys");
        if (keys != null) for (int j = 0; j < keys.length(); j++) {
          if (key.equals(keys.getString(j))) throw new IllegalStateException("翻译包被直连模式游戏引用，请先取消选择");
        }
      }
    }
    for (String field : new String[]{"installed", "restoredPins"}) {
      JSONArray rows = state.optJSONArray(field);
      if (rows == null) continue;
      JSONArray remaining = new JSONArray();
      for (int i = 0; i < rows.length(); i++) {
        JSONObject row = rows.getJSONObject(i);
        if (!key.equals(row.getString("key"))) remaining.put(row);
      }
      state.put(field, remaining);
    }
  }

  /** Import scope intentions into a separate pending map, never active loader configuration. */
  public static JSONObject pendingScopes(JSONObject current, JSONObject incoming) throws Exception {
    JSONObject result = current == null ? new JSONObject() : new JSONObject(current.toString());
    if (incoming != null) for (java.util.Iterator<String> it = incoming.keys(); it.hasNext();) {
      String module = it.next(); validatePackage(module); JSONArray rows = incoming.getJSONArray(module), copy = new JSONArray();
      for (int i = 0; i < rows.length(); i++) copy.put(scope(rows.getString(i)));
      result.put(module, copy);
    }
    return result;
  }

  public static boolean scopeAllows(List<String> scopes, int user, String pkg) {
    return user >= 0 && scopes != null && scopes.contains(user + ":" + pkg);
  }
}
