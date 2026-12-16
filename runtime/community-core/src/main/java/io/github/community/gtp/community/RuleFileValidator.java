package io.github.community.gtp.community;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 规则文件只承载确定性数据；任何来源使用同一套校验。 */
final class RuleFileValidator {
  private RuleFileValidator() {}

  static void validate(JSONObject root, JSONObject pack) throws Exception {
    fields(root, "schemaVersion", "id", "displayName", "revision", "license",
        "description", "authors", "homepage", "target", "languages", "matchSemantics",
        "rules", "nonstoryRules", "contextRules", "templates", "textAssets", "terms",
        "webRules", "textAssetVersionCode", "sourceApkSha256");
    integer(root.get("schemaVersion"), 1, 1);
    if (!"utf16-exact".equals(root.getString("matchSemantics")))
      throw new JSONException("规则文件要求utf16-exact");
    for (String field : new String[]{"id", "displayName", "license"}) CommunityProtocol.text(root, field);
    integer(root.get("revision"), 1, Integer.MAX_VALUE);
    optionalString(root, "description");
    if (root.has("authors")) strings(root.getJSONArray("authors"), false);
    if (root.has("homepage")) CommunityProtocol.https(CommunityProtocol.text(root, "homepage"));
    JSONObject target = root.getJSONObject("target"), languages = root.getJSONObject("languages");
    fields(target, "packageName");
    CommunityProtocol.validatePackage(CommunityProtocol.text(target, "packageName"));
    languages(languages);
    if (pack != null) {
      if (!target.getString("packageName").equals(pack.getJSONObject("target").getString("packageName")))
        throw new JSONException("规则文件目标与翻译包不一致");
      for (String field : new String[]{"source", "target"}) {
        if (!languages.getString(field).equals(pack.getJSONObject("languages").getString(field)))
          throw new JSONException("规则文件语言与翻译包不一致");
      }
    }
    if (root.has("textAssetVersionCode")) integer(root.get("textAssetVersionCode"), 1, Integer.MAX_VALUE);
    if (root.has("sourceApkSha256")) hash(CommunityProtocol.text(root, "sourceApkSha256"));
    Set<String> ids = new HashSet<>();
    exact(root.getJSONArray("rules"), ids);
    for (String field : new String[]{"nonstoryRules", "webRules"})
      if (root.has(field)) exact(root.getJSONArray(field), ids);
    if (root.has("contextRules")) contexts(root.getJSONArray("contextRules"), ids);
    if (root.has("templates")) templates(root.getJSONArray("templates"), ids);
    if (root.has("textAssets")) textAssets(root.getJSONArray("textAssets"), ids);
    if (root.has("terms")) terms(root.getJSONArray("terms"));
  }

  private static void exact(JSONArray rows, Set<String> ids) throws Exception {
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      fields(row, "id", "source", "target", "match", "priority");
      id(row, ids);
      CommunityProtocol.text(row, "source"); CommunityProtocol.text(row, "target");
      if (row.has("match") && !"exact".equals(row.getString("match")))
        throw new JSONException("只支持exact规则");
      if (row.has("priority")) integer(row.get("priority"), Integer.MIN_VALUE, Integer.MAX_VALUE);
    }
  }

  private static void contexts(JSONArray rows, Set<String> ids) throws Exception {
    if (rows.length() > 512) throw new JSONException("上下文规则数量超限");
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      fields(row, "id", "source", "target", "ancestor");
      if (id(row, ids).length() > 95) throw new JSONException("上下文ID过长");
      boundedText(row, "source", 8192); boundedText(row, "target", 8192);
      JSONObject type = row.getJSONObject("ancestor");
      fields(type, "assembly", "namespace", "class");
      for (String field : new String[]{"assembly", "namespace", "class"}) {
        if (!(type.get(field) instanceof String)) throw new JSONException("组件选择器必须是字符串");
        String value = type.getString(field);
        if (value.length() > 256 || !(field.equals("namespace") && value.isEmpty())
            && !value.matches("[A-Za-z0-9_.+-]+")) throw new JSONException("组件选择器无效");
      }
    }
  }

  private static void templates(JSONArray rows, Set<String> ids) throws Exception {
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      fields(row, "id", "source", "target", "scope", "priority");
      id(row, ids);
      if (row.has("scope") && !"web".equals(row.getString("scope")))
        throw new JSONException("模板scope只能为web");
      if (row.has("priority")) integer(row.get("priority"), Integer.MIN_VALUE, Integer.MAX_VALUE);
      Map<String, Integer> source = slots(CommunityProtocol.text(row, "source"));
      Map<String, Integer> target = slots(CommunityProtocol.text(row, "target"));
      if (source.isEmpty() || !source.equals(target)) throw new JSONException("模板数字槽必须完整保留");
      for (int count : source.values()) if (count != 1) throw new JSONException("模板源槽不得重复");
    }
  }

  private static Map<String, Integer> slots(String text) throws JSONException {
    Map<String, Integer> result = new LinkedHashMap<>();
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (ch == '}') throw new JSONException("模板包含未配对的括号");
      if (ch != '{') continue;
      int end = text.indexOf('}', i + 1);
      if (end < 0) throw new JSONException("模板包含未配对的括号");
      String slot = text.substring(i + 1, end);
      if (!slot.matches("[A-Za-z_][A-Za-z0-9_]*")) throw new JSONException("模板要求具名数字槽");
      Integer count = result.get(slot);
      result.put(slot, count == null ? 1 : count + 1);
      i = end;
    }
    return result;
  }

  private static void textAssets(JSONArray rows, Set<String> ids) throws Exception {
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      fields(row, "id", "address", "source", "target", "sourceSha256", "cellFallback");
      id(row, ids);
      CommunityProtocol.text(row, "address");
      String source = CommunityProtocol.text(row, "source");
      String target = CommunityProtocol.text(row, "target");
      hash(CommunityProtocol.text(row, "sourceSha256"));
      CommunityProtocol.verify(source.getBytes(StandardCharsets.UTF_8), row.getString("sourceSha256"));
      if (!(row.get("cellFallback") instanceof Boolean)) throw new JSONException("cellFallback要求布尔值");
      String[] before = tableLines(source), after = tableLines(target);
      if (before.length != after.length) throw new JSONException("TSV行数不一致");
      for (int j = 0; j < before.length; j++)
        if (columns(before[j]) != columns(after[j])) throw new JSONException("TSV列数不一致");
    }
  }

  private static String[] tableLines(String value) {
    String[] rows = value.split("\\r\\n|[\\n\\r\\u000B\\f\\u001C-\\u001E\\u0085\\u2028\\u2029]", -1);
    return rows[rows.length - 1].isEmpty() ? Arrays.copyOf(rows, rows.length - 1) : rows;
  }

  private static int columns(String row) {
    int columns = 1;
    for (int i = 0; i < row.length(); i++) if (row.charAt(i) == '\t') columns++;
    return columns;
  }

  private static void terms(JSONArray rows) throws Exception {
    if (rows.length() > 50000) throw new JSONException("资源表术语数量超限");
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      fields(row, "source", "target", "tier", "whole");
      boundedText(row, "source", 256); boundedText(row, "target", 256);
      integer(row.get("tier"), 1, 9);
      optionalBoolean(row, "whole");
    }
  }

  private static String id(JSONObject row, Set<String> ids) throws Exception {
    String id = CommunityProtocol.text(row, "id");
    if (!ids.add(id)) throw new JSONException("重复规则ID: " + id);
    return id;
  }

  static void fields(JSONObject object, String... allowed) throws JSONException {
    for (Iterator<String> it = object.keys(); it.hasNext();) {
      String key = it.next(); boolean known = false;
      for (String field : allowed) if (field.equals(key)) { known = true; break; }
      if (!known) throw new JSONException("未知数据字段: " + key);
    }
  }

  static int integer(Object value, int minimum, int maximum) throws JSONException {
    if (!(value instanceof Integer) && !(value instanceof Long)) throw new JSONException("要求整数");
    long number = ((Number) value).longValue();
    if (number < minimum || number > maximum) throw new JSONException("整数超出允许范围");
    return (int) number;
  }

  static String hash(String value) throws JSONException {
    if (!value.matches("[0-9a-f]{64}")) throw new JSONException("要求小写SHA-256摘要");
    return value;
  }

  static void languages(JSONObject value) throws Exception {
    fields(value, "source", "target");
    for (String field : new String[]{"source", "target"}) {
      String language = CommunityProtocol.text(value, field);
      new Locale.Builder().setLanguageTag(language).build();
    }
  }

  static String optionalString(JSONObject object, String field) throws JSONException {
    if (!object.has(field)) return "";
    Object value = object.get(field);
    if (!(value instanceof String)) throw new JSONException(field + "必须是字符串");
    StrictJson.unicode((String) value);
    return (String) value;
  }

  static void strings(JSONArray rows, boolean nonempty) throws JSONException {
    if (nonempty && rows.length() == 0) throw new JSONException("字符串列表不能为空");
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < rows.length(); i++) {
      if (!(rows.get(i) instanceof String)) throw new JSONException("列表成员必须是字符串");
      String value = rows.getString(i);
      StrictJson.unicode(value);
      if (value.trim().isEmpty() || !seen.add(value)) throw new JSONException("字符串列表为空或重复");
    }
  }

  static String boundedText(JSONObject row, String field, int maximum) throws Exception {
    String value = CommunityProtocol.text(row, field);
    if (value.length() > maximum) throw new JSONException(field + "过长");
    return value;
  }

  static void optionalBoolean(JSONObject row, String field) throws JSONException {
    if (row.has(field) && !(row.get(field) instanceof Boolean)) throw new JSONException(field + "要求布尔值");
  }
}
