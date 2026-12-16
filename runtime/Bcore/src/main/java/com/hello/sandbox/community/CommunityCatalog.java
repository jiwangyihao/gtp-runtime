package com.hello.sandbox.community;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.core.system.user.BUserHandle;
import com.hello.sandbox.entity.pm.InstallResult;
import com.hello.sandbox.entity.pm.InstalledModule;
import com.hello.sandbox.entity.pm.PackageInstallation;
import com.hello.sandbox.fake.frameworks.BXposedManager;
import io.github.community.gtp.community.CommunityProtocol;
import io.github.community.gtp.runtime.GtpPackFiles;
import io.github.community.gtp.runtime.GtpPackStore;
import io.github.community.gtp.runtime.TargetInstallationInfo;
import io.github.community.gtp.runtime.TranslationPackData;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Virtual installation and executable-module adapters; byte pins live in the shared pack store. */
public final class CommunityCatalog {
  private final GtpPackStore store;

  public static CommunityCatalog get(Context context) { return new CommunityCatalog(context); }

  private CommunityCatalog(Context context) {
    store = GtpPackStore.get(context, new ModuleArtifacts(context.getApplicationContext()));
  }

  private static TargetInstallationInfo game(int user, String packageName) {
    CommunityProtocol.scope(user + ":" + packageName);
    PackageInstallation installation = SandBoxCore.getBPackageManager().getPackageInstallation(packageName, user);
    if (installation == null) throw new IllegalArgumentException("目标游戏尚未安装");
    return installation.toTranslationTarget(installation.packageName);
  }

  public void selectTranslationPacks(int user, String packageName, List<String> orderedKeys) throws Exception {
    store.selectTranslationPacks(game(user, packageName), orderedKeys);
  }

  public List<TranslationPackData> selectedTranslationPacks(int user, String packageName) throws Exception {
    return store.selectedTranslationPacks(game(user, packageName));
  }

  public JSONObject snapshot(int userId) throws Exception {
    if (userId < 0) throw new IllegalArgumentException("user不能为负数");
    JSONObject snapshot = store.snapshotIncludingModules();
    JSONArray pins = snapshot.getJSONArray("installed");
    JSONObject scopes = new JSONObject();
    for (InstalledModule module : BXposedManager.get().getInstalledModules()) {
      scopes.put(module.packageName, new JSONArray(getModuleScope(module.packageName)));
      boolean found = false;
      for (int i = 0; i < pins.length(); i++) {
        if (module.packageName.equals(pins.getJSONObject(i).optString("modulePackage"))) found = true;
      }
      if (!found) pins.put(installedModuleEntry(module));
    }
    return snapshot.put("moduleScopes", scopes);
  }

  public JSONObject previewArtifact(byte[] bytes, String displayName, String origin) throws Exception {
    return store.previewArtifact(bytes, displayName, origin);
  }

  public String importArtifact(byte[] bytes, String displayName, String origin) throws Exception {
    return store.importArtifact(bytes, displayName, origin);
  }

  public String install(String availableKey) throws Exception { return store.install(availableKey); }

  public void removeArtifact(String installedKey) throws Exception { store.removeArtifact(installedKey); }

  public void setModuleScope(String modulePackage, List<String> keys) throws Exception {
    List<String> requested = new ArrayList<>(keys);
    for (String key : requested) CommunityProtocol.scope(key);
    store.confirmModuleScope(modulePackage, new GtpPackStore.ScopeChange() {
      private List<String> previous;

      @Override public void apply() {
        previous = BXposedManager.get().getModuleScope(modulePackage);
        BXposedManager.get().setModuleScope(modulePackage, requested);
      }

      @Override public void rollback() {
        if (previous != null) BXposedManager.get().setModuleScope(modulePackage, previous);
      }
    });
  }

  public List<String> getModuleScope(String modulePackage) {
    return BXposedManager.get().getModuleScope(modulePackage);
  }

  public String exportConfiguration() throws Exception {
    JSONObject scopes = new JSONObject();
    for (InstalledModule module : BXposedManager.get().getInstalledModules())
      scopes.put(module.packageName, new JSONArray(getModuleScope(module.packageName)));
    return store.exportConfiguration(scopes);
  }

  private static JSONObject moduleMetadata(PackageInfo info, String name) throws Exception {
    return new JSONObject().put("id", info.packageName).put("type", "module").put("name", name)
        .put("version", info.versionName == null ? String.valueOf(info.versionCode) : info.versionName)
        .put("authors", new JSONArray()).put("license", "未声明").put("targets", new JSONArray())
        .put("modulePackage", info.packageName);
  }

  private static JSONObject installedModuleEntry(InstalledModule module) throws Exception {
    PackageInfo info = module.getPackageInfo();
    if (info == null) throw new IllegalStateException("已安装模块缺少PM记录: " + module.packageName);
    JSONObject metadata = moduleMetadata(info, module.name == null ? module.packageName : module.name)
        .put("description", "现有已安装模块；空作用域不注入，请选择游戏。作用域不是安全隔离。");
    String sha = GtpPackFiles.sha256(new File(module.getApplication().sourceDir));
    return CommunityProtocol.entry(metadata, "legacy-pm", "现有模块安装记录", sha, false)
        .put("modulePackage", module.packageName).put("installed", true);
  }

  private static final class ModuleArtifacts implements GtpPackStore.ModuleArtifacts {
    private final Context context;

    ModuleArtifacts(Context context) { this.context = context; }

    @Override public JSONObject inspect(File archive, String displayName) throws Exception {
      if (!SandBoxCore.get().isXposedModule(archive)) throw new IllegalArgumentException("APK不是有效Xposed模块");
      PackageInfo info = context.getPackageManager().getPackageArchiveInfo(archive.getAbsolutePath(), PackageManager.GET_META_DATA);
      if (info == null) throw new IllegalArgumentException("无法解析模块APK");
      return moduleMetadata(info, displayName);
    }

    @Override public void install(File archive, JSONObject entry, JSONArray installedPins) throws Exception {
      String packageName = entry.getString("modulePackage");
      for (int i = 0; i < installedPins.length(); i++) {
        JSONObject old = installedPins.getJSONObject(i);
        if (packageName.equals(old.optString("modulePackage"))
            && !entry.getString("sourceId").equals(old.getString("sourceId")))
          throw new IllegalArgumentException("相同模块package已由其他来源安装；请先显式卸载旧模块");
      }
      InstallResult result = SandBoxCore.get().installXPModule(archive);
      if (!result.success) throw new IllegalStateException("模块安装失败: " + result.msg);
      BXposedManager.get().setModuleEnable(packageName, false);
      if (BXposedManager.get().isModuleEnable(packageName)) throw new IllegalStateException("模块未成功禁用");
    }

    @Override public void remove(JSONObject entry) throws Exception {
      String packageName = entry.getString("modulePackage");
      // The legacy convenience uninstaller also deletes virtual users; only remove the module user.
      SandBoxCore.getBPackageManager().uninstallPackageAsUser(packageName, BUserHandle.USER_XPOSED);
      if (SandBoxCore.get().isInstalledXposedModule(packageName)) throw new IllegalStateException("模块卸载失败");
    }

    @Override public JSONObject findInstalled(String key) throws Exception {
      for (InstalledModule module : BXposedManager.get().getInstalledModules()) {
        JSONObject entry = installedModuleEntry(module);
        if (key.equals(entry.getString("key"))) return entry;
      }
      return null;
    }
  }
}
