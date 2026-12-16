package io.github.community.gtp.runtime;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Binder;
import android.os.Process;
import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.util.Log;
import io.github.community.gtp.community.CommunityProtocol;
import io.github.community.gtp.community.TranslationPack;
import io.github.community.gtp.hook.GameAdapterProfile;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/** Host-owned byte pins and configuration. Installation facts come from the selected target host. */
public final class GtpPackStore {
  private static final String TAG = "GtpPackStore";
  public static final String OFFICIAL_INDEX = PackStoreState.SAMPLE_SOURCE_URL;
  public static final String XPOSED_PREFS_NAME = "gtp_xposed_config_v1";
  public static final String XPOSED_PREFS_KEY_ASSIGNMENTS = "direct_assignments_json";
  public static final String XPOSED_PREFS_KEY_AUTHORITY = "pack_provider_authority";
  public static final String XPOSED_PREFS_KEY_UPDATED_AT = "updated_at";
  private static final int MAX_ARTIFACT_BYTES = (int) TranslationPack.MAX_PACK_BYTES;
  private final Context context;
  private final File directory;
  private final PackStoreState configuration;
  private final PackSources online;
  private final ModuleArtifacts modules;

  /** Only explicit executable operations use this port; data-only store instances have no port. */
  public interface ModuleArtifacts {
    JSONObject inspect(File archive, String displayName) throws Exception;
    void install(File archive, JSONObject entry, JSONArray installedPins) throws Exception;
    void remove(JSONObject entry) throws Exception;
    JSONObject findInstalled(String key) throws Exception;
  }

  /** Allows an adapter's scope change and its pending-state acknowledgement to share one lock. */
  public interface ScopeChange {
    void apply() throws Exception;
    void rollback() throws Exception;
  }

  public static GtpPackStore get(Context context) { return new GtpPackStore(context, null); }
  public static GtpPackStore get(Context context, ModuleArtifacts modules) {
    if (modules == null) throw new IllegalArgumentException("缺少模块适配器");
    return new GtpPackStore(context, modules);
  }

  private GtpPackStore(Context context, ModuleArtifacts modules) {
    this.context = context.getApplicationContext();
    this.modules = modules;
    directory = new File(this.context.getFilesDir(), "gtp-community");
    configuration = new PackStoreState(directory);
    online = new PackSources(configuration, GtpPackFiles.HTTPS);
  }

  static JSONObject find(JSONArray rows, String field, String key) throws Exception {
    if (rows == null) return null;
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      if (key.equals(row.optString(field))) return row;
    }
    return null;
  }

  private static JSONArray without(JSONArray rows, String field, String key) throws Exception {
    JSONArray result = new JSONArray();
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      if (!key.equals(row.optString(field))) result.put(row);
    }
    return result;
  }

  private static JSONObject installed(JSONObject state, String key) throws Exception {
    JSONObject entry = find(state.getJSONArray("installed"), "key", key);
    if (entry == null) throw new IllegalArgumentException("未安装或缺失指定pin: " + key);
    return entry;
  }

  /** Pure translation-pack and direct-mode view; never queries executable installation services. */
  public JSONObject snapshot() throws Exception {
    return configuration.access(transaction -> snapshot(transaction.state, false));
  }

  /** Stored metadata only; an executable adapter may supplement this view with installation facts. */
  public JSONObject snapshotIncludingModules() throws Exception {
    return configuration.access(transaction -> snapshot(transaction.state, true));
  }

  private JSONObject snapshot(JSONObject state, boolean includeModules) throws Exception {
    JSONArray sources = new JSONArray(), available = new JSONArray(), pins = new JSONArray();
    JSONArray savedPins = state.getJSONArray("installed"), savedSources = state.getJSONArray("sources");
    for (int i = 0; i < savedSources.length(); i++) {
      JSONObject source = savedSources.getJSONObject(i), visible = new JSONObject(source.toString());
      JSONArray cache = source.optJSONArray("cache");
      int count = 0;
      if (cache != null) for (int j = 0; j < cache.length(); j++) {
        JSONObject entry = cache.getJSONObject(j);
        if (!includeModules && !"translation-pack".equals(entry.optString("type"))) continue;
        JSONObject copy = new JSONObject(entry.toString());
        copy.put("installed", find(savedPins, "key", entry.getString("key")) != null);
        JSONObject manifest = entry.optJSONObject("manifest");
        JSONObject artifact = manifest == null ? null : manifest.optJSONObject("artifact");
        if (artifact != null && artifact.has("byteLength")) copy.put("byteLength", artifact.get("byteLength"));
        available.put(copy);
        count++;
      }
      visible.remove("cache");
      sources.put(visible.put("entryCount", count));
    }
    for (int i = 0; i < savedPins.length(); i++) {
      JSONObject saved = savedPins.getJSONObject(i);
      if (!includeModules && !"translation-pack".equals(saved.optString("type"))) continue;
      JSONObject pin = new JSONObject(saved.toString()).put("installed", true);
      if ("translation-pack".equals(pin.getString("type"))) {
        try {
          CommunityProtocol.packMetadata(pin, StoredTranslationPacks.open(new File(directory, "packs"), pin).manifest());
          pin.remove("validationError");
        } catch (Exception error) {
          pin.put("validationError", error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
        }
      }
      boolean update = false;
      for (int j = 0; j < available.length(); j++) {
        JSONObject candidate = available.getJSONObject(j);
        if (pin.getString("sourceId").equals(candidate.getString("sourceId"))
            && pin.getString("type").equals(candidate.getString("type"))
            && pin.getString("id").equals(candidate.getString("id"))
            && !pin.getString("key").equals(candidate.getString("key"))) update = true;
      }
      pin.put("updateAvailable", update);
      pin.remove("payload");
      pin.remove("file");
      pins.put(pin);
    }
    JSONArray missing = new JSONArray(), restored = state.optJSONArray("restoredPins");
    if (restored != null) for (int i = 0; i < restored.length(); i++) {
      JSONObject pin = restored.getJSONObject(i);
      if ((includeModules || "translation-pack".equals(pin.optString("type")))
          && find(savedPins, "key", pin.getString("key")) == null) missing.put(pin);
    }
    JSONArray direct = state.optJSONArray("directAssignments");
    return new JSONObject().put("sources", sources).put("available", available).put("installed", pins)
        .put("assignments", state.getJSONArray("assignments"))
        .put("directAssignments", direct == null ? new JSONArray() : direct)
        .put("moduleScopes", new JSONObject()).put("pendingModuleScopes", state.optJSONObject("pendingModuleScopes"))
        .put("missingPins", missing);
  }

  static JSONObject source(JSONObject state, String id) throws Exception {
    JSONObject source = find(state.getJSONArray("sources"), "id", id);
    if (source == null) throw new IllegalArgumentException("来源不存在");
    return source;
  }

  public void addSource(String httpsIndexUrl) throws Exception {
    String url = CommunityProtocol.https(httpsIndexUrl);
    configuration.access(transaction -> {
      JSONArray sources = transaction.state.getJSONArray("sources");
      if (find(sources, "url", url) != null) throw new IllegalArgumentException("该来源URL已添加");
      sources.put(new JSONObject().put("id", UUID.randomUUID().toString()).put("name", new URL(url).getHost())
          .put("url", url).put("enabled", true).put("lastSuccess", 0).put("lastError", "").put("cache", new JSONArray()));
      transaction.save();
      return null;
    });
  }

  public void supplySourceUrl(String id, String httpsIndexUrl) throws Exception {
    String url = CommunityProtocol.https(httpsIndexUrl);
    configuration.access(transaction -> {
      JSONObject state = transaction.state, restored = source(state, id);
      if (!restored.optString("url").isEmpty()) throw new IllegalArgumentException("来源已有地址，不能替换其身份");
      if (find(state.getJSONArray("sources"), "url", url) != null) throw new IllegalArgumentException("该来源URL已添加");
      restored.put("url", url).put("enabled", false).put("requiresUrl", false)
          .put("lastError", "").put("lastSuccess", 0).put("cache", new JSONArray());
      transaction.save();
      return null;
    });
  }

  public static String validateMirrorPrefix(String mirrorPrefix) {
    return GtpPackFiles.mirrorPrefix(mirrorPrefix);
  }

  public void refreshSource(String id) throws Exception { refreshSource(id, ""); }

  public void refreshSource(String id, String mirrorPrefix) throws Exception {
    online.refresh(id, mirrorPrefix);
  }

  public void setSourceEnabled(String id, boolean enabled) throws Exception {
    configuration.access(transaction -> {
      JSONObject source = source(transaction.state, id);
      if (enabled && source.optString("url").isEmpty()) throw new IllegalArgumentException("请先补填来源地址");
      if (source.optBoolean("enabled") != enabled) source.put("cacheRevision", UUID.randomUUID().toString());
      source.put("enabled", enabled);
      transaction.save();
      return null;
    });
  }

  public void removeSource(String id) throws Exception {
    configuration.access(transaction -> {
      source(transaction.state, id);
      transaction.state.put("sources", without(transaction.state.getJSONArray("sources"), "id", id));
      transaction.save();
      return null;
    });
  }

  public String install(String availableKey) throws Exception {
    return online.install(availableKey, "", null, modules != null, context.getCacheDir(), this::storeArtifact);
  }

  /** Like local import, this never selects a pin or invokes the executable module adapter. */
  public String importArtifact(String availableKey, String mirrorPrefix, PackDownload download) throws Exception {
    return online.install(availableKey, mirrorPrefix, Objects.requireNonNull(download), false,
        context.getCacheDir(), this::storeArtifact);
  }

  private static void validateArchiveBytes(byte[] bytes) {
    if (bytes == null || bytes.length < 4 || bytes.length > MAX_ARTIFACT_BYTES || bytes[0] != 'P' || bytes[1] != 'K')
      throw new IllegalArgumentException("请选择不超过256 MiB的翻译包 ZIP 或受支持的模块 APK");
  }

  private static ModuleArtifacts requireModules(ModuleArtifacts modules) {
    if (modules == null) throw new IllegalArgumentException("此入口只接受纯数据翻译包，模块请使用模块管理入口");
    return modules;
  }

  private static boolean isTranslationPack(File archive) throws Exception {
    try (ZipFile zip = new ZipFile(archive)) { return zip.getEntry("pack.json") != null; }
  }

  /** Validation only: importing and selecting are separate user operations. */
  public JSONObject previewArtifact(byte[] bytes, String displayName, String origin) throws Exception {
    validateArchiveBytes(bytes);
    String sha = CommunityProtocol.sha256(bytes);
    String source = "local-" + CommunityProtocol.sha256(origin.getBytes(StandardCharsets.UTF_8));
    File temporary = File.createTempFile("gtp-preview-", ".zip", context.getCacheDir());
    File root = new File(temporary.getParentFile(), temporary.getName() + "-packs");
    try {
      try (FileOutputStream output = new FileOutputStream(temporary)) { output.write(bytes); }
      if (isTranslationPack(temporary)) {
        TranslationPack pack = TranslationPack.extract(temporary, root, sha);
        JSONObject manifest = pack.manifest();
        TargetInstallationInfo.declaredProfile(manifest.getJSONObject("target"));
        JSONObject entry = CommunityProtocol.entry(packArtifact(manifest), source, origin, sha, false);
        CommunityProtocol.packMetadata(entry, manifest);
        return entry;
      }
      JSONObject manifest = requireModules(modules).inspect(temporary, displayName);
      return CommunityProtocol.entry(manifest, source, origin, sha, false)
          .put("modulePackage", manifest.getString("modulePackage"));
    } finally {
      GtpPackFiles.remove(root);
      GtpPackFiles.remove(temporary);
    }
  }

  public String importArtifact(byte[] bytes, String displayName, String origin) throws Exception {
    validateArchiveBytes(bytes);
    String source = "local-" + CommunityProtocol.sha256(origin.getBytes(StandardCharsets.UTF_8));
    File temporary = File.createTempFile("gtp-import-", ".tmp", context.getCacheDir());
    try {
      try (FileOutputStream output = new FileOutputStream(temporary)) {
        output.write(bytes);
        output.getFD().sync();
      }
      return configuration.access(transaction -> storeArtifact(transaction, temporary,
          new JSONObject().put("sourceId", source).put("sourceName", origin), displayName));
    } finally {
      GtpPackFiles.remove(temporary);
    }
  }

  private String storeArtifact(PackStoreState.Transaction transaction, File temporary,
      JSONObject entry, String displayName) throws Exception {
    String key = storeArtifact(transaction, temporary, entry, displayName, directory, modules);
    if (transaction.saved) syncXposedConfigLocked(transaction.state);
    return key;
  }

  static String storeArtifact(PackStoreState.Transaction transaction, File temporary,
      JSONObject entry, String displayName, File directory, ModuleArtifacts modules) throws Exception {
    JSONObject state = transaction.state;
    String sha = GtpPackFiles.sha256(temporary);
    if (entry.has("sha256") && !sha.equals(entry.getString("sha256")))
      throw new IllegalArgumentException("SHA256摘要不匹配，未安装制品");
    String type = isTranslationPack(temporary) ? "translation-pack" : "module";
    if (entry.has("type") && !type.equals(entry.getString("type")))
      throw new IllegalArgumentException("来源清单与制品类型不一致");
    entry.put("type", type).put("sha256", sha);
    File directoryCreated = null, zipCreated = null;
    try {
      File destination;
      if ("translation-pack".equals(type)) {
        File packs = new File(directory, "packs"), extracted = new File(packs, sha);
        destination = new File(packs, sha + ".zip");
        boolean hadDirectory = Files.exists(extracted.toPath(), LinkOption.NOFOLLOW_LINKS);
        boolean hadZip = Files.exists(destination.toPath(), LinkOption.NOFOLLOW_LINKS);
        TranslationPack pack = TranslationPack.extract(temporary, packs, sha);
        if (!hadDirectory) directoryCreated = extracted;
        if (!hadZip) zipCreated = destination;
        JSONObject manifest = pack.manifest();
        boolean online = entry.has("id");
        if (!online) entry = CommunityProtocol.entry(packArtifact(manifest),
            entry.getString("sourceId"), entry.getString("sourceName"), sha, false);
        TargetInstallationInfo.declaredProfile(manifest.getJSONObject("target"));
        // packMetadata replaces targetConstraints. Authenticate the index claim before that happens.
        StoredTranslationPacks.verifyEntry(entry, manifest);
        if (online) {
          JSONArray installed = state.getJSONArray("installed");
          for (int i = 0; i < installed.length(); i++) {
            JSONObject pin = installed.getJSONObject(i);
            if (!type.equals(pin.optString("type")) || !sha.equals(pin.optString("sha256"))
                || !entry.getString("id").equals(pin.optString("id"))
                || !entry.getString("version").equals(pin.optString("version"))) continue;
            // extract() already authenticated the existing ZIP and all its extracted members.
            StoredTranslationPacks.verifyEntry(pin, manifest);
            return pin.getString("key");
          }
        }
        CommunityProtocol.packMetadata(entry, manifest);
      } else {
        ModuleArtifacts adapter = requireModules(modules);
        JSONObject metadata = adapter.inspect(temporary, displayName);
        if (!entry.has("id")) entry = CommunityProtocol.entry(metadata,
            entry.getString("sourceId"), entry.getString("sourceName"), sha, false);
        entry.put("modulePackage", metadata.getString("modulePackage"));
        File artifacts = new File(directory, "artifacts");
        if (!artifacts.isDirectory() && !artifacts.mkdirs()) throw new IllegalStateException("无法创建制品目录");
        destination = new File(artifacts, sha + ".apk");
        if (destination.exists() && !sha.equals(GtpPackFiles.sha256(destination)))
          throw new IllegalArgumentException("已存制品摘要不匹配");
        adapter.install(temporary, entry, state.getJSONArray("installed"));
        if (!destination.exists() && !temporary.renameTo(destination)) throw new IllegalStateException("制品原子提交失败");
      }
      entry.put("file", destination.getName()).put("installed", true);
      entry.remove("url");
      entry.remove("manifest");
      JSONArray retained = without(state.getJSONArray("installed"), "key", entry.getString("key"));
      if ("module".equals(type)) retained = without(retained, "modulePackage", entry.getString("modulePackage"));
      state.put("installed", retained.put(entry));
      JSONArray restored = state.optJSONArray("restoredPins");
      if (restored != null) state.put("restoredPins", without(restored, "key", entry.getString("key")));
      transaction.save();
    } catch (Exception failure) {
      if (directoryCreated != null) GtpPackFiles.remove(directoryCreated);
      if (zipCreated != null) GtpPackFiles.remove(zipCreated);
      throw failure;
    }
    return entry.getString("key");
  }

  public void removeArtifact(String installedKey) throws Exception {
    configuration.access(transaction -> {
      JSONObject state = transaction.state, entry = find(state.getJSONArray("installed"), "key", installedKey);
      if (entry == null && installedKey.startsWith("legacy-pm:")) entry = requireModules(modules).findInstalled(installedKey);
      boolean missing = entry == null;
      if (entry == null) entry = find(state.optJSONArray("restoredPins"), "key", installedKey);
      if (entry == null) throw new IllegalArgumentException("未安装或缺失指定pin: " + installedKey);
      if (!"translation-pack".equals(entry.getString("type"))) requireModules(modules);
      CommunityProtocol.removeArtifactPin(state, installedKey);
      if (!missing && "module".equals(entry.getString("type"))) modules.remove(entry);
      transaction.save();
      syncXposedConfigLocked(state);
      String sha = entry.getString("sha256");
      if (sha.matches("[0-9a-f]{64}") && find(state.getJSONArray("installed"), "sha256", sha) == null) {
        if ("translation-pack".equals(entry.getString("type"))) {
          GtpPackFiles.remove(new File(new File(directory, "packs"), sha));
          GtpPackFiles.remove(new File(new File(directory, "packs"), sha + ".zip"));
        } else {
          GtpPackFiles.remove(new File(new File(directory, "artifacts"), sha + ".apk"));
        }
      }
      return null;
    });
  }

  private TargetInstallationInfo hostGame(String packageName, int expectedUid) throws Exception {
    CommunityProtocol.validatePackage(packageName);
    PackageInfo info;
    String[] uidPackages;
    long identity = Binder.clearCallingIdentity();
    try {
      PackageManager manager = context.getPackageManager();
      info = manager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
      uidPackages = info.applicationInfo == null ? null : manager.getPackagesForUid(info.applicationInfo.uid);
    } catch (PackageManager.NameNotFoundException error) {
      throw new IllegalArgumentException("宿主机尚未安装目标游戏: " + packageName, error);
    } finally {
      Binder.restoreCallingIdentity(identity);
    }
    if (info.applicationInfo == null || info.sharedUserId != null
        || !DirectPackAccess.targetAllowed(Process.myUid(), info.applicationInfo.uid, packageName, uidPackages)
        || expectedUid >= 0 && expectedUid != info.applicationInfo.uid)
      throw new SecurityException("直连目标必须是当前用户的独立应用，不支持系统或共享UID应用");
    return TargetInstallationInfo.fromAndroidPackageInfo(info, packageName);
  }

  private List<TranslationPackData> loadTranslationPacks(JSONObject state, TargetInstallationInfo game,
      List<String> keys) throws Exception {
    List<TranslationPackData> packs = new ArrayList<>(keys.size());
    Set<String> seen = new HashSet<>();
    String engine = null, sourceLanguage = null, targetLanguage = null;
    for (String key : keys) {
      if (!seen.add(key)) throw new IllegalArgumentException("同一个翻译包不能重复选择");
      JSONObject entry = installed(state, key);
      TranslationPack pack = StoredTranslationPacks.open(new File(directory, "packs"), entry);
      JSONObject manifest = pack.manifest(), target = manifest.getJSONObject("target");
      GameAdapterProfile profile = game.matchProfile(target);
      JSONObject languages = manifest.getJSONObject("languages");
      if (engine != null && (!engine.equals(target.getString("engine"))
          || !sourceLanguage.equals(languages.getString("source")) || !targetLanguage.equals(languages.getString("target"))))
        throw new IllegalArgumentException("同一游戏选择的翻译包必须使用相同引擎和语言对");
      engine = target.getString("engine");
      sourceLanguage = languages.getString("source");
      targetLanguage = languages.getString("target");
      packs.add(TranslationPackData.of(key, pack, profile));
    }
    return packs;
  }

  private static List<String> keys(JSONObject row) throws Exception {
    JSONArray values = row.optJSONArray("packKeys");
    if (values == null || values.length() == 0) return Collections.emptyList();
    List<String> result = new ArrayList<>(values.length());
    for (int i = 0; i < values.length(); i++) result.add(values.getString(i));
    return result;
  }

  /** The caller supplies installation facts from its own package manager, including the virtual user. */
  public void selectTranslationPacks(TargetInstallationInfo game, List<String> orderedKeys) throws Exception {
    CommunityProtocol.scope(game.userId + ":" + game.packageName);
    List<String> keys = orderedKeys == null ? Collections.emptyList() : new ArrayList<>(orderedKeys);
    configuration.access(transaction -> {
      loadTranslationPacks(transaction.state, game, keys);
      JSONArray rows = transaction.state.getJSONArray("assignments");
      JSONObject assignment = null;
      for (int i = 0; i < rows.length(); i++) {
        JSONObject row = rows.getJSONObject(i);
        if (row.getInt("userId") == game.userId && game.packageName.equals(row.getString("packageName"))) assignment = row;
      }
      if (assignment == null) {
        assignment = new JSONObject().put("userId", game.userId).put("packageName", game.packageName);
        rows.put(assignment);
      }
      assignment.put("packKeys", new JSONArray(keys));
      transaction.save();
      return null;
    });
  }

  public List<TranslationPackData> selectedTranslationPacks(TargetInstallationInfo game) throws Exception {
    CommunityProtocol.scope(game.userId + ":" + game.packageName);
    return configuration.access(transaction -> {
      JSONArray rows = transaction.state.getJSONArray("assignments");
      for (int i = 0; i < rows.length(); i++) {
        JSONObject row = rows.getJSONObject(i);
        if (row.getInt("userId") == game.userId && game.packageName.equals(row.getString("packageName")))
          return loadTranslationPacks(transaction.state, game, keys(row));
      }
      return Collections.emptyList();
    });
  }

  private static JSONArray directRows(JSONObject state) throws Exception {
    JSONArray rows = state.optJSONArray("directAssignments");
    if (rows == null) {
      rows = new JSONArray();
      state.put("directAssignments", rows);
    }
    return rows;
  }

  private static JSONObject directRow(JSONObject state, String pkg) throws Exception {
    JSONArray rows = directRows(state);
    JSONObject row = find(rows, "packageName", pkg);
    if (row == null) {
      row = new JSONObject().put("packageName", pkg).put("enabled", false).put("packKeys", new JSONArray());
      rows.put(row);
    }
    return row;
  }

  public void selectDirectTranslationPacks(String packageName, List<String> orderedKeys) throws Exception {
    CommunityProtocol.validatePackage(packageName);
    List<String> keys = orderedKeys == null ? Collections.emptyList() : new ArrayList<>(orderedKeys);
    configuration.access(transaction -> {
      // Clearing a removed or invalid target must remain possible without an installation query.
      if (!keys.isEmpty()) loadTranslationPacks(transaction.state, hostGame(packageName, -1), keys);
      JSONObject row = directRow(transaction.state, packageName);
      row.put("packKeys", new JSONArray(keys));
      if (keys.isEmpty()) row.put("enabled", false);
      transaction.save();
      syncXposedConfigLocked(transaction.state);
      return null;
    });
  }

  public void setDirectEnabled(String packageName, boolean enabled) throws Exception {
    CommunityProtocol.validatePackage(packageName);
    configuration.access(transaction -> {
      JSONObject row = directRow(transaction.state, packageName);
      if (enabled) {
        List<String> keys = keys(row);
        if (keys.isEmpty()) throw new IllegalArgumentException("请先选择翻译包");
        loadTranslationPacks(transaction.state, hostGame(packageName, -1), keys);
      }
      row.put("enabled", enabled);
      transaction.save();
      syncXposedConfigLocked(transaction.state);
      return null;
    });
  }

  private String packProviderAuthority() { return context.getPackageName() + ".packprovider"; }

  private JSONObject buildDirectPayload(JSONObject state, JSONObject row, int expectedUid) throws Exception {
    if (row == null || !row.optBoolean("enabled", false)) return null;
    List<String> keys = keys(row);
    if (keys.isEmpty()) return null;
    String pkg = row.getString("packageName");
    TargetInstallationInfo game = hostGame(pkg, expectedUid);
    JSONArray packs = new JSONArray();
    Set<String> seen = new HashSet<>();
    for (String key : keys) {
      JSONObject entry = installed(state, key), target = entry.getJSONObject("targetConstraints");
      String sha = entry.getString("sha256");
      if (!seen.add(key) || !"translation-pack".equals(entry.getString("type"))
          || !sha.matches("[0-9a-f]{64}") || !key.equals(CommunityProtocol.key(entry.getString("sourceId"),
              "translation-pack", entry.getString("id"), entry.getString("version"), sha))
          || !Files.isRegularFile(new File(new File(directory, "packs"), sha + ".zip").toPath(), LinkOption.NOFOLLOW_LINKS)
          || !TargetInstallationInfo.declaredProfile(target).matchesInstall(game.packageName, game.versionCode,
              game.versionName, game.signatureSha256)) return null;
      // These are the pins authenticated at selection, not authority for arbitrary file paths.
      // The consumer also checks the actual manifest/build ID after validating the bytes.
      packs.put(new JSONObject().put("key", key).put("sha256", sha)
          .put("id", entry.getString("id")).put("version", entry.getString("version"))
          .put("engine", target.getString("engine")).put("target", target));
    }
    return new JSONObject().put("packageName", pkg).put("enabled", true)
        .put("authority", packProviderAuthority()).put("packs", packs);
  }

  @SuppressWarnings("deprecation")
  private SharedPreferences directPreferences() {
    try { return context.getSharedPreferences(XPOSED_PREFS_NAME, Context.MODE_WORLD_READABLE); }
    catch (SecurityException notActive) { return context.getSharedPreferences(XPOSED_PREFS_NAME, Context.MODE_PRIVATE); }
  }

  private void publishPreferences(JSONObject directMap) {
    if (!directPreferences().edit().clear().putString(XPOSED_PREFS_KEY_ASSIGNMENTS, directMap.toString())
        .putString(XPOSED_PREFS_KEY_AUTHORITY, packProviderAuthority())
        .putLong(XPOSED_PREFS_KEY_UPDATED_AT, System.currentTimeMillis()).commit())
      throw new IllegalStateException("直连配置同步失败");
  }

  private void revokeDirectUris() {
    context.revokeUriPermission(Uri.parse("content://" + packProviderAuthority()), Intent.FLAG_GRANT_READ_URI_PERMISSION);
  }

  private void syncXposedConfigLocked(JSONObject state) throws Exception {
    // Revoking the authority root also removes obsolete package/ZIP grants, without a second registry.
    JSONObject directMap = new JSONObject();
    JSONArray rows = state.optJSONArray("directAssignments");
    if (rows != null) for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      try {
        JSONObject selected = DirectPackAccess.enabledAssignment(state, row.getString("packageName"));
        JSONObject payload = buildDirectPayload(state, selected, -1);
        if (payload != null) directMap.put(payload.getString("packageName"), payload);
      } catch (Exception error) {
        Log.w(TAG, "Direct assignment rejected: " + row.optString("packageName") + " (" + error.getClass().getSimpleName() + ")");
      }
    }
    revokeDirectUris();
    for (java.util.Iterator<String> it = directMap.keys(); it.hasNext();) {
      String pkg = it.next();
      JSONObject payload = directMap.getJSONObject(pkg);
      try {
        context.grantUriPermission(pkg, Uri.parse("content://" + packProviderAuthority() + "/assignment"),
            Intent.FLAG_GRANT_READ_URI_PERMISSION);
        JSONArray packs = payload.getJSONArray("packs");
        for (int i = 0; i < packs.length(); i++) context.grantUriPermission(pkg,
            Uri.parse("content://" + packProviderAuthority() + "/pack/" + packs.getJSONObject(i).getString("sha256")),
            Intent.FLAG_GRANT_READ_URI_PERMISSION);
      } catch (SecurityException error) {
        // Provider access still authenticates every Binder caller; lack of a grant never bypasses it.
        Log.w(TAG, "Direct URI grant unavailable: " + pkg, error);
      }
    }
    publishPreferences(directMap);
  }

  public void syncXposedConfig() throws Exception {
    configuration.access(transaction -> {
      syncXposedConfigLocked(transaction.state);
      return null;
    }, () -> {
      revokeDirectUris();
      publishPreferences(new JSONObject());
    });
  }

  private String callerPackage(int uid, String[] callerPackages) {
    String[] resolved;
    long identity = Binder.clearCallingIdentity();
    try { resolved = context.getPackageManager().getPackagesForUid(uid); }
    finally { Binder.restoreCallingIdentity(identity); }
    return DirectPackAccess.callerPackage(Process.myUid(), uid, callerPackages, resolved);
  }

  /** No system, cross-user, isolated or shared-UID caller can select another package's assignment. */
  public JSONObject resolveAuthorizedAssignment(String[] callerPackages) throws Exception {
    int uid = Binder.getCallingUid();
    String pkg = callerPackage(uid, callerPackages);
    if (pkg == null) return null;
    return configuration.access(transaction -> {
      JSONObject row = DirectPackAccess.enabledAssignment(transaction.state, pkg);
      return buildDirectPayload(transaction.state, row, uid);
    });
  }

  /** Pin authorization and FD acquisition are one transaction; bytes are verified on that FD. */
  public ParcelFileDescriptor openAuthorizedPack(String[] callerPackages, String sha256) throws Exception {
    if (sha256 == null || !sha256.matches("[0-9a-f]{64}")) return null;
    int uid = Binder.getCallingUid();
    String pkg = callerPackage(uid, callerPackages);
    if (pkg == null) return null;
    ParcelFileDescriptor pack = configuration.access(transaction -> {
      JSONObject payload = buildDirectPayload(transaction.state, DirectPackAccess.enabledAssignment(transaction.state, pkg), uid);
      if (payload == null || find(payload.getJSONArray("packs"), "sha256", sha256) == null) return null;
      File archive = new File(new File(directory, "packs"), sha256 + ".zip");
      FileDescriptor fd = Os.open(archive.getPath(), OsConstants.O_RDONLY | OsConstants.O_CLOEXEC
          | OsConstants.O_NOFOLLOW | OsConstants.O_NONBLOCK, 0);
      try {
        StructStat stat = Os.fstat(fd);
        if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_size > TranslationPack.MAX_PACK_BYTES) {
          throw new SecurityException("Invalid pack file");
        }
        return ParcelFileDescriptor.dup(fd);
      } finally { Os.close(fd); }
    });
    if (pack == null) return null;
    try {
      try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(pack.getFileDescriptor()))) {
        if (!sha256.equals(GtpPackFiles.sha256(input, TranslationPack.MAX_PACK_BYTES))) {
          throw new SecurityException("Authorized pack digest mismatch");
        }
      }
      Os.lseek(pack.getFileDescriptor(), 0, OsConstants.SEEK_SET);
      return pack;
    } catch (Exception error) {
      pack.close();
      throw error;
    }
  }

  private static JSONObject packArtifact(JSONObject pack) throws Exception {
    JSONObject result = new JSONObject().put("schema", "gtp.community-artifact/v1").put("schemaVersion", 1)
        .put("id", pack.getString("id")).put("version", pack.getString("version"))
        .put("type", "translation-pack").put("name", pack.getString("displayName"))
        .put("description", pack.optString("description")).put("license", pack.getString("license"))
        .put("authors", pack.getJSONArray("authors")).put("homepage", pack.optString("homepage"))
        .put("targets", new JSONArray().put(pack.getJSONObject("target")))
        .put("web", pack.optJSONObject("web") == null ? new JSONObject().put("origins", new JSONArray()) : pack.getJSONObject("web"))
        .put("modules", pack.optJSONArray("modules") == null ? new JSONArray() : pack.getJSONArray("modules"));
    if (pack.has("engineHooks")) result.put("engineHooks", pack.getJSONObject("engineHooks"));
    return result;
  }

  public void confirmModuleScope(String modulePackage, ScopeChange change) throws Exception {
    CommunityProtocol.validatePackage(modulePackage);
    configuration.access(transaction -> {
      try {
        change.apply();
        JSONObject pending = transaction.state.optJSONObject("pendingModuleScopes");
        if (pending != null && pending.has(modulePackage)) {
          pending.remove(modulePackage);
          transaction.save();
        }
      } catch (Exception error) {
        try { change.rollback(); } catch (Exception rollback) { error.addSuppressed(rollback); }
        throw error;
      }
      return null;
    });
  }

  public String exportConfiguration() throws Exception { return exportConfiguration(new JSONObject()); }

  public String exportConfiguration(JSONObject activeModuleScopes) throws Exception {
    return configuration.access(transaction -> CommunityProtocol.backup(transaction.state,
        transaction.state.getJSONArray("installed"), activeModuleScopes).toString(2));
  }

  public JSONObject previewConfiguration(String json) throws Exception {
    JSONObject incoming = CommunityProtocol.configuration(json);
    return configuration.access(transaction -> {
      JSONObject current = transaction.state;
      JSONArray missing = new JSONArray(), conflicts = new JSONArray(), reenter = new JSONArray();
      JSONArray pins = incoming.getJSONArray("installed"), sources = incoming.getJSONArray("sources");
      for (int i = 0; i < pins.length(); i++) if (find(current.getJSONArray("installed"), "key", pins.getJSONObject(i).getString("key")) == null)
        missing.put(pins.getJSONObject(i));
      for (int i = 0; i < sources.length(); i++) {
        JSONObject source = sources.getJSONObject(i), old = find(current.getJSONArray("sources"), "id", source.getString("id"));
        if (source.optBoolean("requiresUrl")) reenter.put(source.getString("id"));
        else {
          if (old != null && !old.optString("url").equals(source.optString("url"))) conflicts.put("来源ID已有不同URL: " + source.getString("id"));
          JSONObject sameUrl = find(current.getJSONArray("sources"), "url", source.getString("url"));
          if (sameUrl != null && !sameUrl.getString("id").equals(source.getString("id"))) conflicts.put("来源URL已由另一ID使用: " + sameUrl.getString("id"));
        }
      }
      JSONArray assignments = incoming.getJSONArray("assignments"), existing = current.getJSONArray("assignments");
      for (int i = 0; i < assignments.length(); i++) {
        JSONObject assignment = assignments.getJSONObject(i);
        for (int j = 0; j < existing.length(); j++) {
          JSONObject old = existing.getJSONObject(j);
          if (old.getInt("userId") == assignment.getInt("userId") && old.getString("packageName").equals(assignment.getString("packageName")))
            conflicts.put("将替换游戏选择: " + assignment.getInt("userId") + ":" + assignment.getString("packageName"));
        }
      }
      JSONArray direct = incoming.optJSONArray("directAssignments");
      if (direct != null) for (int i = 0; i < direct.length(); i++) {
        String pkg = direct.getJSONObject(i).getString("packageName");
        if (find(current.optJSONArray("directAssignments"), "packageName", pkg) != null) conflicts.put("将替换直连模式游戏选择: " + pkg);
      }
      return new JSONObject().put("schema", "gtp.community-configuration-preview/v1").put("sourceCount", sources.length())
          .put("pinCount", pins.length()).put("assignmentCount", assignments.length() + (direct == null ? 0 : direct.length()))
          .put("missingPins", missing).put("conflicts", conflicts).put("requiresUrl", reenter)
          .put("moduleScopesPending", incoming.optJSONObject("moduleScopes"))
          .put("message", "确认后仅恢复配置；缺失pin不会下载或替换为最新版。模块作用域待重新确认，恢复不启用模块。");
    });
  }

  public void importConfiguration(String json) throws Exception {
    JSONObject incoming = CommunityProtocol.configuration(json);
    configuration.access(transaction -> {
      JSONObject state = transaction.state;
      JSONArray sources = incoming.getJSONArray("sources"), currentSources = state.getJSONArray("sources");
      for (int i = 0; i < sources.length(); i++) {
        JSONObject source = sources.getJSONObject(i), existing = find(currentSources, "id", source.getString("id"));
        if (existing != null) {
          if (!source.optBoolean("requiresUrl") && !existing.optString("url").equals(source.optString("url")))
            throw new IllegalArgumentException("来源ID冲突：旧配置未修改");
          continue;
        }
        if (!source.optBoolean("requiresUrl") && find(currentSources, "url", source.getString("url")) != null)
          throw new IllegalArgumentException("来源URL冲突：旧配置未修改");
        source.put("cache", new JSONArray()).put("lastSuccess", 0)
            .put("lastError", source.optBoolean("requiresUrl") ? "需要重新输入来源URL" : "");
        if (source.optBoolean("requiresUrl")) source.put("url", "").put("enabled", false);
        currentSources.put(source);
      }
      JSONArray restored = incoming.getJSONArray("assignments"), merged = state.getJSONArray("assignments");
      for (int i = 0; i < restored.length(); i++) {
        JSONObject assignment = restored.getJSONObject(i);
        JSONArray next = new JSONArray();
        for (int j = 0; j < merged.length(); j++) {
          JSONObject old = merged.getJSONObject(j);
          if (old.getInt("userId") != assignment.getInt("userId") || !old.getString("packageName").equals(assignment.getString("packageName"))) next.put(old);
        }
        merged = next.put(assignment);
      }
      state.put("assignments", merged);
      JSONArray direct = incoming.optJSONArray("directAssignments");
      if (direct != null) {
        JSONArray current = directRows(state);
        for (int i = 0; i < direct.length(); i++) {
          JSONObject assignment = direct.getJSONObject(i);
          current = without(current, "packageName", assignment.getString("packageName")).put(assignment);
        }
        state.put("directAssignments", current);
      }
      // Only restore intentions; this path has no executable adapter calls.
      state.put("pendingModuleScopes", CommunityProtocol.pendingScopes(state.optJSONObject("pendingModuleScopes"), incoming.optJSONObject("moduleScopes")))
          .put("restoredPins", CommunityProtocol.mergePins(state.optJSONArray("restoredPins"), incoming.getJSONArray("installed")));
      transaction.save();
      syncXposedConfigLocked(state);
      return null;
    });
  }
}
