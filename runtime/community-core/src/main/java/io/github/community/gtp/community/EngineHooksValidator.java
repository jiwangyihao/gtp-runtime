package io.github.community.gtp.community;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Validates declarative engineHooks specifications in pack.json (no game-specific knowledge). */
final class EngineHooksValidator {
  static final int MAX_TABLE_HOOKS = 8;
  static final int MAX_IMAGE_OWNERS = 4;
  static final int MAX_IMAGE_OWNER_METHODS_TOTAL = 16;
  static final int MAX_OWNER_LOAD_METHODS = 8;
  static final int MAX_OWNER_UNLOAD_METHODS = 8;
  static final int MAX_STATIC_PARAMS = 6;
  static final int MAX_INSTANCE_PARAMS = 5;
  static final int MAX_TEXT_COMPOSERS = 16;
  static final int MAX_LINE_PREFIXES = 16;
  static final int MAX_PATTERN_UNITS = 256;

  private static final Set<String> BUILTIN_VALUE_TYPES = Collections.unmodifiableSet(
      new HashSet<>(Arrays.asList(
          "System.Boolean", "System.Byte", "System.Int32", "System.UInt32",
          "System.Int64", "System.UInt64", "System.IntPtr", "System.String", "System.Object")));

  private static final Set<String> REJECTED_CORLIB_VALUE_CLASSES = Collections.unmodifiableSet(
      new HashSet<>(Arrays.asList(
          "Void", "Boolean", "Byte", "SByte", "Char", "Int16", "UInt16", "Int32", "UInt32",
          "Int64", "UInt64", "IntPtr", "UIntPtr", "Single", "Double", "Decimal")));

  private EngineHooksValidator() {}

  static void validate(JSONObject engineHooks) throws Exception {
    RuleFileValidator.fields(engineHooks, "tableHooks", "imageOwners", "textComposers");
    if (engineHooks.has("tableHooks")) {
      validateTableHooks(engineHooks.getJSONArray("tableHooks"));
    }
    if (engineHooks.has("imageOwners")) {
      validateImageOwners(engineHooks.getJSONArray("imageOwners"));
    }
    if (engineHooks.has("textComposers")) {
      validateTextComposers(engineHooks.getJSONArray("textComposers"));
    }
  }

  private static void validateTableHooks(JSONArray hooks) throws Exception {
    if (hooks.length() > MAX_TABLE_HOOKS) {
      throw new JSONException("engineHooks.tableHooks 数量超过上限 " + MAX_TABLE_HOOKS);
    }
    Set<String> ids = new HashSet<>();
    for (int i = 0; i < hooks.length(); i++) {
      JSONObject row = hooks.getJSONObject(i);
      RuleFileValidator.fields(row, "id", "assembly", "namespace", "class", "method",
          "static", "returnType", "paramTypes");
      String id = hookId(row);
      if (!ids.add(id)) throw new JSONException("engineHooks.tableHooks ID 重复: " + id);
      identifier(row, "assembly", false);
      identifier(row, "namespace", true);
      identifier(row, "class", false);
      identifier(row, "method", false);
      Object staticRaw = row.get("static");
      if (!(staticRaw instanceof Boolean)) {
        throw new JSONException("engineHooks.tableHooks.static 必须是布尔值");
      }
      boolean isStatic = (Boolean) staticRaw;
      Object ret = row.get("returnType");
      if (!(ret instanceof String) || !"System.String".equals(ret)) {
        throw new JSONException("engineHooks.tableHooks.returnType 必须为 System.String");
      }
      JSONArray params = row.getJSONArray("paramTypes");
      int maxParams = isStatic ? MAX_STATIC_PARAMS : MAX_INSTANCE_PARAMS;
      if (params.length() > maxParams) {
        throw new JSONException("engineHooks.tableHooks 参数数量超过上限 " + maxParams);
      }
      for (int p = 0; p < params.length(); p++) {
        validateTypeRef(params.get(p), false);
      }
    }
  }

  private static void validateImageOwners(JSONArray owners) throws Exception {
    if (owners.length() > MAX_IMAGE_OWNERS) {
      throw new JSONException("engineHooks.imageOwners 数量超过上限 " + MAX_IMAGE_OWNERS);
    }
    Set<String> ids = new HashSet<>();
    int totalMethods = 0;
    for (int i = 0; i < owners.length(); i++) {
      JSONObject owner = owners.getJSONObject(i);
      RuleFileValidator.fields(owner, "id", "assembly", "namespace", "class",
          "addressSource", "imagesSource", "loadMethods", "unloadMethods");
      String id = hookId(owner);
      if (!ids.add(id)) throw new JSONException("engineHooks.imageOwners ID 重复: " + id);
      identifier(owner, "assembly", false);
      identifier(owner, "namespace", true);
      identifier(owner, "class", false);

      validateAddressSource(owner.getJSONObject("addressSource"));
      validateImagesSource(owner.getJSONObject("imagesSource"));

      JSONArray loadMethods = owner.getJSONArray("loadMethods");
      if (loadMethods.length() < 1 || loadMethods.length() > MAX_OWNER_LOAD_METHODS) {
        throw new JSONException("engineHooks.imageOwners.loadMethods 数量必须在 1.."
            + MAX_OWNER_LOAD_METHODS);
      }
      validateOwnerMethods(loadMethods);
      totalMethods += loadMethods.length();

      if (owner.has("unloadMethods")) {
        JSONArray unloadMethods = owner.getJSONArray("unloadMethods");
        if (unloadMethods.length() > MAX_OWNER_UNLOAD_METHODS) {
          throw new JSONException("engineHooks.imageOwners.unloadMethods 数量超过上限 "
              + MAX_OWNER_UNLOAD_METHODS);
        }
        validateOwnerMethods(unloadMethods);
        totalMethods += unloadMethods.length();
      }
      if (totalMethods > MAX_IMAGE_OWNER_METHODS_TOTAL) {
        throw new JSONException("engineHooks.imageOwners 方法总数超过上限 "
            + MAX_IMAGE_OWNER_METHODS_TOTAL);
      }
    }
  }

  private static void validateAddressSource(JSONObject source) throws Exception {
    String kind = CommunityProtocol.text(source, "kind");
    if ("method".equals(kind)) {
      RuleFileValidator.fields(source, "kind", "name", "returnType");
      identifier(source, "name", false);
      if (!"System.String".equals(source.get("returnType"))) {
        throw new JSONException("addressSource.returnType 必须为 System.String");
      }
    } else if ("field".equals(kind)) {
      RuleFileValidator.fields(source, "kind", "name", "type");
      identifier(source, "name", false);
      if (!"System.String".equals(source.get("type"))) {
        throw new JSONException("addressSource.type 必须为 System.String");
      }
    } else {
      throw new JSONException("addressSource.kind 必须为 method 或 field");
    }
  }

  private static void validateImagesSource(JSONObject source) throws Exception {
    String kind = CommunityProtocol.text(source, "kind");
    Object typeObj;
    if ("field".equals(kind)) {
      RuleFileValidator.fields(source, "kind", "name", "type");
      identifier(source, "name", false);
      typeObj = source.get("type");
    } else if ("method".equals(kind)) {
      RuleFileValidator.fields(source, "kind", "name", "returnType");
      identifier(source, "name", false);
      typeObj = source.get("returnType");
    } else {
      throw new JSONException("imagesSource.kind 必须为 field 或 method");
    }
    if (!(typeObj instanceof JSONObject)) {
      throw new JSONException("imagesSource 类型必须是 UnityEngine.UI.Image 或 Image[] 对象引用");
    }
    JSONObject typeRef = (JSONObject) typeObj;
    validateTypeRef(typeRef, false);
    if (!"UnityEngine.UI.dll".equals(typeRef.getString("assembly"))
        || !"UnityEngine.UI".equals(typeRef.getString("namespace"))
        || !"Image".equals(typeRef.getString("class"))) {
      throw new JSONException("imagesSource 类型必须为 UnityEngine.UI.Image 或 UnityEngine.UI.Image[]");
    }
  }

  private static void validateOwnerMethods(JSONArray methods) throws Exception {
    for (int i = 0; i < methods.length(); i++) {
      JSONObject m = methods.getJSONObject(i);
      RuleFileValidator.fields(m, "name", "returnType", "paramTypes");
      identifier(m, "name", false);
      validateTypeRef(m.get("returnType"), true);
      JSONArray params = m.getJSONArray("paramTypes");
      if (params.length() > MAX_INSTANCE_PARAMS) {
        throw new JSONException("imageOwners 方法参数数量超过上限 " + MAX_INSTANCE_PARAMS);
      }
      for (int p = 0; p < params.length(); p++) {
        validateTypeRef(params.get(p), false);
      }
    }
  }

  private static void validateTextComposers(JSONArray composers) throws Exception {
    if (composers.length() > MAX_TEXT_COMPOSERS) {
      throw new JSONException("engineHooks.textComposers 数量超过上限 " + MAX_TEXT_COMPOSERS);
    }
    Set<String> ids = new HashSet<>();
    for (int i = 0; i < composers.length(); i++) {
      JSONObject row = composers.getJSONObject(i);
      String id = hookId(row);
      if (!ids.add(id)) throw new JSONException("engineHooks.textComposers ID 重复: " + id);
      String kind = CommunityProtocol.text(row, "kind");
      if ("markerDigitsSuffix".equals(kind)) {
        RuleFileValidator.fields(row, "id", "kind", "marker");
        RuleFileValidator.boundedText(row, "marker", MAX_PATTERN_UNITS);
      } else if ("segmentedTemplate".equals(kind)) {
        validateSegmentedTemplate(row);
      } else if ("multilineLinePrefix".equals(kind)) {
        RuleFileValidator.fields(row, "id", "kind", "prefixes");
        JSONArray prefixes = row.getJSONArray("prefixes");
        if (prefixes.length() < 1 || prefixes.length() > MAX_LINE_PREFIXES) {
          throw new JSONException("textComposers.prefixes 数量必须在 1.." + MAX_LINE_PREFIXES);
        }
        Set<String> seen = new HashSet<>();
        for (int p = 0; p < prefixes.length(); p++) {
          Object raw = prefixes.get(p);
          if (!(raw instanceof String)) {
            throw new JSONException("textComposers.prefixes 成员必须是字符串");
          }
          String value = (String) raw;
          StrictJson.unicode(value);
          if (value.isEmpty() || value.length() > MAX_PATTERN_UNITS
              || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0 || !seen.add(value)) {
            throw new JSONException("textComposers.prefixes 包含无效、换行或重复前缀");
          }
        }
      } else {
        throw new JSONException("不支持的 textComposers.kind: " + kind);
      }
    }
  }

  private static String templateLiteral(JSONObject part) throws Exception {
    String value = RuleFileValidator.optionalString(part, "literal");
    if (value.isEmpty() || value.length() > MAX_PATTERN_UNITS) {
      throw new JSONException("模板 literal 长度必须在 1..256 UTF-16 单元");
    }
    return value;
  }

  private static String captureName(JSONObject part) throws Exception {
    String name = RuleFileValidator.boundedText(part, "capture", 32);
    if (!name.matches("[A-Za-z][A-Za-z0-9_]{0,31}")) {
      throw new JSONException("模板 capture 名称无效");
    }
    return name;
  }

  private static void validateTemplateParts(JSONArray parts, Map<String, JSONObject> captures,
      int limit, boolean definitions) throws Exception {
    if (parts.length() < 1 || parts.length() > 16) throw new JSONException("模板片段数量必须在 1..16");
    Set<String> seen = new HashSet<>();
    int maximum = 0;
    for (int i = 0; i < parts.length(); i++) {
      JSONObject part = parts.getJSONObject(i);
      if (part.has("literal")) {
        RuleFileValidator.fields(part, "literal");
        maximum += templateLiteral(part).length();
      } else {
        RuleFileValidator.fields(part, definitions
            ? new String[]{"capture", "charset", "minUnits", "maxUnits"} : new String[]{"capture"});
        String name = captureName(part);
        if (!seen.add(name)) throw new JSONException("模板输入或 lookup 重复 capture");
        JSONObject spec = part;
        if (definitions) {
          if (captures.size() >= 8) throw new JSONException("模板 capture 超过上限 8");
          captures.put(name, part);
        } else {
          spec = captures.get(name);
          if (spec == null) throw new JSONException("模板引用未知 capture: " + name);
        }
        String charset = CommunityProtocol.text(spec, "charset");
        if (!"utf16".equals(charset) && !"asciiDigits".equals(charset)) {
          throw new JSONException("模板 charset 必须为 utf16 或 asciiDigits");
        }
        int min = RuleFileValidator.integer(spec.get("minUnits"), 1, 8192);
        int max = RuleFileValidator.integer(spec.get("maxUnits"), min, 8192);
        maximum += max;
        if (min != max && i + 1 < parts.length()) {
          JSONObject next = parts.getJSONObject(i + 1);
          if (!next.has("literal")) throw new JSONException("变长 capture 后必须是 literal 或输入结尾");
          String literal = templateLiteral(next);
          if ("asciiDigits".equals(charset) && literal.charAt(0) >= '0' && literal.charAt(0) <= '9') {
            throw new JSONException("数字 capture 后的 literal 不能以数字开头");
          }
        }
      }
      if (maximum > limit) throw new JSONException("模板输入或 lookup 最大长度超过上限");
    }
  }

  private static void validateSegmentedTemplate(JSONObject row) throws Exception {
    RuleFileValidator.fields(row, "id", "kind", "maxInputUnits", "maxOutputUnits", "input", "output");
    int inputLimit = RuleFileValidator.integer(row.get("maxInputUnits"), 1, 8192);
    RuleFileValidator.integer(row.get("maxOutputUnits"), 1, 8192);
    Map<String, JSONObject> captures = new HashMap<>();
    validateTemplateParts(row.getJSONArray("input"), captures, inputLimit, true);
    JSONArray output = row.getJSONArray("output");
    if (output.length() < 1 || output.length() > 16) throw new JSONException("模板 output 数量必须在 1..16");
    for (int i = 0; i < output.length(); i++) {
      JSONObject part = output.getJSONObject(i);
      if (part.has("lookup")) {
        RuleFileValidator.fields(part, "lookup", "reserveKey");
        RuleFileValidator.optionalBoolean(part, "reserveKey");
        JSONArray key = part.getJSONArray("lookup");
        validateTemplateParts(key, captures, MAX_PATTERN_UNITS, false);
        if (part.optBoolean("reserveKey", false)) {
          boolean anchored = false;
          for (int j = 0; j < key.length(); j++) anchored |= key.getJSONObject(j).has("literal");
          if (!anchored) throw new JSONException("预留拼接键必须含 literal 锚点");
        }
      } else if (part.has("literal")) {
        RuleFileValidator.fields(part, "literal");
        templateLiteral(part);
      } else {
        RuleFileValidator.fields(part, "capture");
        if (!captures.containsKey(captureName(part))) throw new JSONException("模板 output 引用未知 capture");
      }
    }
  }
  private static void validateTypeRef(Object raw, boolean allowVoid) throws Exception {
    if (raw instanceof String) {
      String name = (String) raw;
      StrictJson.unicode(name);
      if (allowVoid && "System.Void".equals(name)) return;
      if (BUILTIN_VALUE_TYPES.contains(name)) return;
      throw new JSONException("不支持的内置 TypeRef: " + name);
    }
    if (raw instanceof JSONObject) {
      JSONObject ref = (JSONObject) raw;
      RuleFileValidator.fields(ref, "assembly", "namespace", "class", "array");
      String assembly = identifier(ref, "assembly", false);
      String ns = identifier(ref, "namespace", true);
      String cls = identifier(ref, "class", false);
      RuleFileValidator.optionalBoolean(ref, "array");
      boolean array = ref.optBoolean("array", false);
      if (!array && "mscorlib.dll".equals(assembly) && "System".equals(ns)
          && REJECTED_CORLIB_VALUE_CLASSES.contains(cls)) {
        throw new JSONException("非数组基元/值类型不支持对象形式 TypeRef: System." + cls);
      }
      return;
    }
    throw new JSONException("TypeRef 必须是受支持内置类型名或类型对象");
  }

  private static String hookId(JSONObject row) throws Exception {
    String id = CommunityProtocol.text(row, "id");
    if (id.length() > 95) throw new JSONException("engineHooks id 过长");
    for (int i = 0; i < id.length(); i++) {
      char ch = id.charAt(i);
      if (ch < 33 || ch > 126) throw new JSONException("engineHooks id 须为非空白 ASCII");
    }
    return id;
  }

  private static String identifier(JSONObject object, String field, boolean allowEmpty)
      throws JSONException {
    Object raw = object.get(field);
    if (!(raw instanceof String)) throw new JSONException(field + " 必须是字符串");
    String value = (String) raw;
    StrictJson.unicode(value);
    if (value.isEmpty()) {
      if (allowEmpty) return value;
      throw new JSONException(field + " 不能为空");
    }
    if (value.length() > 256 || !value.matches("[A-Za-z0-9_.+-]+")) {
      throw new JSONException("engineHooks 标识符无效: " + field);
    }
    return value;
  }
}
