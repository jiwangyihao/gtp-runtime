package io.github.community.gtp.runtime;

import io.github.community.gtp.engine.GtpEngineNative;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Merged declarative engineHooks from ordered verified translation packs. */
final class DeclarativeEngineHooks {
  private static final int MAX_TABLE_HOOKS = 8;
  private static final int MAX_IMAGE_OWNERS = 4;
  private static final int MAX_IMAGE_METHODS = 16;
  private static final int MAX_COMPOSERS = 16;

  private final List<TableHook> tableHooks;
  private final List<ImageOwner> imageOwners;
  private final List<ImageMethod> imageMethods;
  private final List<Composer> composers;

  private DeclarativeEngineHooks(
      List<TableHook> tableHooks,
      List<ImageOwner> imageOwners,
      List<ImageMethod> imageMethods,
      List<Composer> composers) {
    this.tableHooks = tableHooks;
    this.imageOwners = imageOwners;
    this.imageMethods = imageMethods;
    this.composers = composers;
  }

  static DeclarativeEngineHooks load(List<TranslationPackData> selected)
      throws Exception {
    List<TableHook> tables = new ArrayList<>();
    Set<String> tableKeys = new HashSet<>();
    List<ImageOwner> owners = new ArrayList<>();
    Set<String> ownerKeys = new HashSet<>();
    List<ImageMethod> methods = new ArrayList<>();
    List<Composer> composers = new ArrayList<>();
    Set<String> composerKeys = new HashSet<>();

    for (int packIndex = 0; packIndex < selected.size(); packIndex++) {
      JSONObject manifest = selected.get(packIndex).pack.manifest();
      JSONObject hooks = manifest.optJSONObject("engineHooks");
      if (hooks == null) continue;
      String prefix = "p" + packIndex + ":";

      JSONArray tableArray = hooks.optJSONArray("tableHooks");
      if (tableArray != null) {
        for (int i = 0; i < tableArray.length(); i++) {
          JSONObject row = tableArray.getJSONObject(i);
          TableHook hook = parseTableHook(prefix, row);
          if (!tableKeys.add(hook.signatureKey())) continue;
          if (tables.size() >= MAX_TABLE_HOOKS) {
            throw new IllegalArgumentException("合并后的 engineHooks.tableHooks 超过上限 " + MAX_TABLE_HOOKS);
          }
          tables.add(hook);
        }
      }

      JSONArray ownerArray = hooks.optJSONArray("imageOwners");
      if (ownerArray != null) {
        for (int i = 0; i < ownerArray.length(); i++) {
          JSONObject row = ownerArray.getJSONObject(i);
          ImageOwner owner = parseImageOwner(prefix, row);
          int ownerIndex = owners.size();
          List<ImageMethod> ownerMethods = parseOwnerMethods(ownerIndex, row);
          StringBuilder ownerKey = new StringBuilder(owner.signatureKey());
          for (ImageMethod method : ownerMethods) ownerKey.append('\1').append(method.signatureKey());
          if (!ownerKeys.add(ownerKey.toString())) continue;
          if (owners.size() >= MAX_IMAGE_OWNERS) {
            throw new IllegalArgumentException("合并后的 engineHooks.imageOwners 超过上限 " + MAX_IMAGE_OWNERS);
          }
          if (methods.size() + ownerMethods.size() > MAX_IMAGE_METHODS) {
            throw new IllegalArgumentException("合并后的 engineHooks.imageOwners 方法总数超过上限 " + MAX_IMAGE_METHODS);
          }
          owners.add(owner);
          methods.addAll(ownerMethods);
        }
      }

      JSONArray composerArray = hooks.optJSONArray("textComposers");
      if (composerArray != null) {
        for (int i = 0; i < composerArray.length(); i++) {
          JSONObject row = composerArray.getJSONObject(i);
          Composer composer = parseComposer(prefix, row);
          if (!composerKeys.add(composer.signatureKey())) continue;
          if (composers.size() >= MAX_COMPOSERS) {
            throw new IllegalArgumentException("合并后的 engineHooks.textComposers 超过上限 " + MAX_COMPOSERS);
          }
          composers.add(composer);
        }
      }
    }

    return new DeclarativeEngineHooks(tables, owners, methods, composers);
  }

  void configureNative() {
    int tableCount = tableHooks.size();
    String[] tIds = new String[tableCount];
    String[] tAsm = new String[tableCount];
    String[] tNs = new String[tableCount];
    String[] tCls = new String[tableCount];
    String[] tMth = new String[tableCount];
    boolean[] tStatic = new boolean[tableCount];
    String[] tRet = new String[tableCount];
    String[][][] tParams = new String[tableCount][][];
    for (int i = 0; i < tableCount; i++) {
      TableHook h = tableHooks.get(i);
      tIds[i] = h.id;
      tAsm[i] = h.assembly;
      tNs[i] = h.namespace;
      tCls[i] = h.className;
      tMth[i] = h.methodName;
      tStatic[i] = h.isStatic;
      tRet[i] = h.returnType;
      tParams[i] = h.paramTypes;
    }
    GtpEngineNative.configureDeclarativeTableHooks(
        tIds, tAsm, tNs, tCls, tMth, tStatic, tRet, tParams);

    int ownerCount = imageOwners.size();
    String[] oIds = new String[ownerCount];
    String[] oAsm = new String[ownerCount];
    String[] oNs = new String[ownerCount];
    String[] oCls = new String[ownerCount];
    int[] oAddrKinds = new int[ownerCount];
    String[] oAddrNames = new String[ownerCount];
    int[] oImgKinds = new int[ownerCount];
    String[] oImgNames = new String[ownerCount];
    boolean[] oImgArray = new boolean[ownerCount];
    for (int i = 0; i < ownerCount; i++) {
      ImageOwner o = imageOwners.get(i);
      oIds[i] = o.id;
      oAsm[i] = o.assembly;
      oNs[i] = o.namespace;
      oCls[i] = o.className;
      oAddrKinds[i] = o.addrIsField ? 1 : 0;
      oAddrNames[i] = o.addrName;
      oImgKinds[i] = o.imgIsField ? 1 : 0;
      oImgNames[i] = o.imgName;
      oImgArray[i] = o.imgIsArray;
    }
    int methodCount = imageMethods.size();
    int[] mOwnerIdx = new int[methodCount];
    String[] mNames = new String[methodCount];
    boolean[] mRemoved = new boolean[methodCount];
    String[][] mRet = new String[methodCount][];
    String[][][] mParams = new String[methodCount][][];
    for (int i = 0; i < methodCount; i++) {
      ImageMethod m = imageMethods.get(i);
      mOwnerIdx[i] = m.ownerIndex;
      mNames[i] = m.name;
      mRemoved[i] = m.removed;
      mRet[i] = m.returnType;
      mParams[i] = m.paramTypes;
    }
    GtpEngineNative.configureDeclarativeImageOwners(
        oIds, oAsm, oNs, oCls, oAddrKinds, oAddrNames, oImgKinds, oImgNames, oImgArray,
        mOwnerIdx, mNames, mRemoved, mRet, mParams);

    int composerCount = composers.size();
    String[] cIds = new String[composerCount];
    int[] cKinds = new int[composerCount];
    String[] cMarkers = new String[composerCount];
    String[][] cLinePrefixes = new String[composerCount][];
    int[] cMaxInputs = new int[composerCount], cMaxOutputs = new int[composerCount];
    String[][][] cInputs = new String[composerCount][][], cOutputs = new String[composerCount][][];
    for (int i = 0; i < composerCount; i++) {
      Composer c = composers.get(i);
      cIds[i] = c.id;
      cKinds[i] = c.kind;
      cMarkers[i] = c.marker;
      cLinePrefixes[i] = c.linePrefixes;
      cMaxInputs[i] = c.maxInputUnits;
      cMaxOutputs[i] = c.maxOutputUnits;
      cInputs[i] = c.input;
      cOutputs[i] = c.output;
    }
    GtpEngineNative.configureDeclarativeComposers(
        cIds, cKinds, cMarkers, cLinePrefixes, cMaxInputs, cMaxOutputs, cInputs, cOutputs);
  }

  int tableHookCount() { return tableHooks.size(); }
  int imageOwnerCount() { return imageOwners.size(); }
  int imageMethodCount() { return imageMethods.size(); }
  int composerCount() { return composers.size(); }
  boolean isEmpty() { return tableHooks.isEmpty() && imageOwners.isEmpty() && composers.isEmpty(); }

  private static String boundedId(String prefix, String raw) {
    String combined = prefix + raw;
    return combined.length() <= 95 ? combined : combined.substring(0, 95);
  }

  private static String[] typeRefTuple(Object raw) throws Exception {
    if (raw instanceof String) {
      return new String[] {"", "", (String) raw, "0"};
    }
    JSONObject obj = (JSONObject) raw;
    return new String[] {
        obj.getString("assembly"),
        obj.getString("namespace"),
        obj.getString("class"),
        obj.optBoolean("array", false) ? "1" : "0"
    };
  }

  private static String[][] paramTuples(JSONArray params) throws Exception {
    String[][] out = new String[params.length()][];
    for (int i = 0; i < params.length(); i++) {
      out[i] = typeRefTuple(params.get(i));
    }
    return out;
  }

  private static TableHook parseTableHook(String prefix, JSONObject row) throws Exception {
    return new TableHook(
        boundedId(prefix, row.getString("id")),
        row.getString("assembly"),
        row.getString("namespace"),
        row.getString("class"),
        row.getString("method"),
        row.getBoolean("static"),
        row.getString("returnType"),
        paramTuples(row.getJSONArray("paramTypes")));
  }

  private static ImageOwner parseImageOwner(String prefix, JSONObject row) throws Exception {
    JSONObject addr = row.getJSONObject("addressSource");
    JSONObject imgs = row.getJSONObject("imagesSource");
    boolean addrField = "field".equals(addr.getString("kind"));
    boolean imgField = "field".equals(imgs.getString("kind"));
    JSONObject imgType = imgField ? imgs.getJSONObject("type") : imgs.getJSONObject("returnType");
    return new ImageOwner(
        boundedId(prefix, row.getString("id")),
        row.getString("assembly"),
        row.getString("namespace"),
        row.getString("class"),
        addrField,
        addr.getString("name"),
        imgField,
        imgs.getString("name"),
        imgType.optBoolean("array", false));
  }

  private static List<ImageMethod> parseOwnerMethods(int ownerIndex, JSONObject owner)
      throws Exception {
    List<ImageMethod> out = new ArrayList<>();
    JSONArray loads = owner.getJSONArray("loadMethods");
    for (int i = 0; i < loads.length(); i++) {
      JSONObject m = loads.getJSONObject(i);
      out.add(new ImageMethod(
          ownerIndex,
          m.getString("name"),
          false,
          typeRefTuple(m.get("returnType")),
          paramTuples(m.getJSONArray("paramTypes"))));
    }
    JSONArray unloads = owner.optJSONArray("unloadMethods");
    if (unloads != null) {
      for (int i = 0; i < unloads.length(); i++) {
        JSONObject m = unloads.getJSONObject(i);
        out.add(new ImageMethod(
            ownerIndex,
            m.getString("name"),
            true,
            typeRefTuple(m.get("returnType")),
            paramTuples(m.getJSONArray("paramTypes"))));
      }
    }
    return out;
  }

  private static String[] templatePart(JSONObject part, boolean input) throws Exception {
    if (part.has("literal")) return new String[]{"literal", part.getString("literal")};
    if (!input) return new String[]{"capture", part.getString("capture")};
    return new String[]{"capture", part.getString("capture"), part.getString("charset"),
        Integer.toString(part.getInt("minUnits")), Integer.toString(part.getInt("maxUnits"))};
  }

  private static Composer parseComposer(String prefix, JSONObject row) throws Exception {
    String id = boundedId(prefix, row.getString("id"));
    String kind = row.getString("kind");
    if ("markerDigitsSuffix".equals(kind)) {
      return new Composer(id, 0, row.getString("marker"), new String[0], 8192, 8192,
          new String[0][], new String[0][]);
    }
    if ("segmentedTemplate".equals(kind)) {
      JSONArray source = row.getJSONArray("input"), target = row.getJSONArray("output");
      String[][] input = new String[source.length()][], output = new String[target.length()][];
      for (int i = 0; i < input.length; i++) input[i] = templatePart(source.getJSONObject(i), true);
      for (int i = 0; i < output.length; i++) {
        JSONObject segment = target.getJSONObject(i);
        if (!segment.has("lookup")) {
          output[i] = templatePart(segment, false);
        } else {
          JSONArray parts = segment.getJSONArray("lookup");
          String[] tuple = new String[2 + parts.length() * 2];
          tuple[0] = "lookup";
          tuple[1] = segment.optBoolean("reserveKey", false) ? "1" : "0";
          for (int j = 0; j < parts.length(); j++) {
            String[] part = templatePart(parts.getJSONObject(j), false);
            tuple[2 + j * 2] = part[0];
            tuple[3 + j * 2] = part[1];
          }
          output[i] = tuple;
        }
      }
      return new Composer(id, 1, "", new String[0], row.getInt("maxInputUnits"),
          row.getInt("maxOutputUnits"), input, output);
    }
    if ("multilineLinePrefix".equals(kind)) {
      JSONArray arr = row.getJSONArray("prefixes");
      String[] prefixes = new String[arr.length()];
      for (int i = 0; i < arr.length(); i++) prefixes[i] = arr.getString(i);
      return new Composer(id, 2, "", prefixes, 8192, 8192, new String[0][], new String[0][]);
    }
    throw new IllegalArgumentException("未知 declarative textComposer kind: " + kind);
  }

  private static final class TableHook {
    final String id, assembly, namespace, className, methodName, returnType;
    final boolean isStatic;
    final String[][] paramTypes;

    TableHook(String id, String assembly, String namespace, String className,
        String methodName, boolean isStatic, String returnType, String[][] paramTypes) {
      this.id = id;
      this.assembly = assembly;
      this.namespace = namespace;
      this.className = className;
      this.methodName = methodName;
      this.isStatic = isStatic;
      this.returnType = returnType;
      this.paramTypes = paramTypes;
    }

    String signatureKey() {
      StringBuilder sb = new StringBuilder();
      sb.append(assembly).append('\0').append(namespace).append('\0').append(className)
          .append('\0').append(methodName).append('\0').append(isStatic).append('\0')
          .append(returnType);
      for (String[] p : paramTypes) {
        sb.append('\0').append(p[0]).append('/').append(p[1]).append('/').append(p[2])
            .append('/').append(p[3]);
      }
      return sb.toString();
    }
  }

  private static final class ImageOwner {
    final String id, assembly, namespace, className, addrName, imgName;
    final boolean addrIsField, imgIsField, imgIsArray;

    ImageOwner(String id, String assembly, String namespace, String className,
        boolean addrIsField, String addrName, boolean imgIsField, String imgName,
        boolean imgIsArray) {
      this.id = id;
      this.assembly = assembly;
      this.namespace = namespace;
      this.className = className;
      this.addrIsField = addrIsField;
      this.addrName = addrName;
      this.imgIsField = imgIsField;
      this.imgName = imgName;
      this.imgIsArray = imgIsArray;
    }

    String signatureKey() {
      return assembly + '\0' + namespace + '\0' + className + '\0' + addrIsField + '\0'
          + addrName + '\0' + imgIsField + '\0' + imgName + '\0' + imgIsArray;
    }
  }

  private static final class ImageMethod {
    final int ownerIndex;
    final String name;
    final boolean removed;
    final String[] returnType;
    final String[][] paramTypes;

    ImageMethod(int ownerIndex, String name, boolean removed,
        String[] returnType, String[][] paramTypes) {
      this.ownerIndex = ownerIndex;
      this.name = name;
      this.removed = removed;
      this.returnType = returnType;
      this.paramTypes = paramTypes;
    }

    String signatureKey() {
      StringBuilder key = new StringBuilder();
      key.append(name).append('\0').append(removed).append('\0').append(String.join("/", returnType));
      for (String[] parameter : paramTypes) key.append('\0').append(String.join("/", parameter));
      return key.toString();
    }
  }

  private static final class Composer {
    final String id, marker;
    final int kind, maxInputUnits, maxOutputUnits;
    final String[] linePrefixes;
    final String[][] input, output;

    Composer(String id, int kind, String marker, String[] linePrefixes,
        int maxInputUnits, int maxOutputUnits, String[][] input, String[][] output) {
      this.id = id;
      this.kind = kind;
      this.marker = marker;
      this.linePrefixes = linePrefixes;
      this.maxInputUnits = maxInputUnits;
      this.maxOutputUnits = maxOutputUnits;
      this.input = input;
      this.output = output;
    }

    private static void append(StringBuilder key, String[] values) {
      key.append(values.length).append(':');
      for (String value : values) key.append(value.length()).append(':').append(value);
    }

    String signatureKey() {
      StringBuilder key = new StringBuilder();
      key.append(kind).append(':').append(maxInputUnits).append(':').append(maxOutputUnits).append(':');
      append(key, new String[]{marker});
      append(key, linePrefixes);
      key.append(input.length).append(':');
      for (String[] part : input) append(key, part);
      key.append(output.length).append(':');
      for (String[] part : output) append(key, part);
      return key.toString();
    }
  }
}
