package com.hello.sandbox.core.system.pm;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Parcel;
import androidx.core.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.ISystemService;
import com.hello.sandbox.core.system.user.BUserHandle;
import com.hello.sandbox.entity.pm.InstalledModule;
import com.hello.sandbox.entity.pm.XposedConfig;
import com.hello.sandbox.utils.CloseUtils;
import com.hello.sandbox.utils.FileUtils;
import com.hello.sandbox.utils.compat.XposedParserCompat;

/** Created by Milk on 5/2/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class BXposedManagerService extends IBXposedManagerService.Stub
    implements ISystemService, PackageMonitor {
  private static final BXposedManagerService sService = new BXposedManagerService();

  private XposedConfig mXposedConfig;
  private final Object mLock = new Object();
  private BPackageManagerService mPms;
  private final Map<String, InstalledModule> mCacheModule = new HashMap<>();

  public static BXposedManagerService get() {
    return sService;
  }

  public BXposedManagerService() {}

  @Override
  public void systemReady() {
    loadModuleStateLr();
    mPms = BPackageManagerService.get();
    mPms.addPackageMonitor(this);
  }

  @Override
  public boolean isXPEnable() {
    synchronized (mLock) {
      return mXposedConfig.enable;
    }
  }

  @Override
  public void setXPEnable(boolean enable) {
    synchronized (mLock) {
      boolean old = mXposedConfig.enable;
      mXposedConfig.enable = enable;
      try { saveModuleStateLw(); }
      catch (RuntimeException e) { mXposedConfig.enable = old; throw e; }
    }
  }

  @Override
  public boolean isModuleEnable(String packageName) {
    synchronized (mLock) {
      Boolean enable = mXposedConfig.moduleState.get(packageName);
      return enable != null && enable;
    }
  }

  @Override
  public void setModuleEnable(String packageName, boolean enable) {
    synchronized (mLock) {
      if (!mPms.isInstalled(packageName, BUserHandle.USER_XPOSED)) {
        throw new IllegalArgumentException("模块尚未安装");
      }
      Boolean old = mXposedConfig.moduleState.put(packageName, enable);
      try { saveModuleStateLw(); }
      catch (RuntimeException e) {
        if (old == null) mXposedConfig.moduleState.remove(packageName);
        else mXposedConfig.moduleState.put(packageName, old);
        throw e;
      }
    }
  }

  @Override
  public List<String> getModuleScope(String packageName) {
    synchronized (mLock) {
      List<String> keys = mXposedConfig.moduleScopes.get(packageName);
      return keys == null ? new ArrayList<>() : new ArrayList<>(keys);
    }
  }

  @Override
  public void setModuleScope(String packageName, List<String> keys) {
    if (keys == null) throw new IllegalArgumentException("scope不能为null");
    ArrayList<String> checked = new ArrayList<>();
    for (String key : keys) {
      io.github.community.gtp.community.CommunityProtocol.scope(key);
      int colon = key.indexOf(':');
      if (!mPms.isInstalled(key.substring(colon + 1), Integer.parseInt(key.substring(0, colon))))
        throw new IllegalArgumentException("作用域游戏尚未安装: " + key);
      if (!checked.contains(key)) checked.add(key);
    }
    synchronized (mLock) {
      if (!mPms.isInstalled(packageName, BUserHandle.USER_XPOSED))
        throw new IllegalArgumentException("模块尚未安装");
      List<String> old = mXposedConfig.moduleScopes.put(packageName, checked);
      try { saveModuleStateLw(); }
      catch (RuntimeException e) {
        if (old == null) mXposedConfig.moduleScopes.remove(packageName);
        else mXposedConfig.moduleScopes.put(packageName, old);
        throw e;
      }
    }
  }

  @Override
  public List<InstalledModule> getInstalledModules() {
    List<ApplicationInfo> installedApplications =
        mPms.getInstalledApplications(PackageManager.GET_META_DATA, BUserHandle.USER_XPOSED);
    synchronized (mCacheModule) {
      for (ApplicationInfo installedApplication : installedApplications) {
        if (mCacheModule.containsKey(installedApplication.packageName)) continue;
        InstalledModule installedModule = XposedParserCompat.parseModule(installedApplication);
        if (installedModule != null) {
          mCacheModule.put(installedApplication.packageName, installedModule);
        }
      }
      ArrayList<InstalledModule> installedModules = new ArrayList<>(mCacheModule.values());
      for (InstalledModule installedModule : installedModules) {
        installedModule.enable = isModuleEnable(installedModule.packageName);
        installedModule.scope = getModuleScope(installedModule.packageName);
      }
      return installedModules;
    }
  }

  private void loadModuleStateLr() {
    File xpModuleConf = BEnvironment.getXPModuleConf();
    if (!xpModuleConf.exists()) {
      mXposedConfig = new XposedConfig();
      saveModuleStateLw();
      return;
    }
    Parcel parcel = null;
    try {
      parcel = FileUtils.readToParcel(xpModuleConf);
      mXposedConfig = new XposedConfig(parcel);
    } catch (Exception e) {
      throw new IllegalStateException("读取模块配置失败；未覆盖旧记录", e);
    } finally {
      if (parcel != null) {
        parcel.recycle();
      }
    }
  }

  private void saveModuleStateLw() {
    Parcel parcel = Parcel.obtain();
    AtomicFile atomicFile = new AtomicFile(BEnvironment.getXPModuleConf());
    FileOutputStream fileOutputStream = null;
    try {
      mXposedConfig.writeToParcel(parcel, 0);
      parcel.setDataPosition(0);
      fileOutputStream = atomicFile.startWrite();
      FileUtils.writeParcelToOutput(parcel, fileOutputStream);
      atomicFile.finishWrite(fileOutputStream);
    } catch (Exception e) {
      atomicFile.failWrite(fileOutputStream);
      throw new IllegalStateException("保存模块配置失败", e);
    } finally {
      parcel.recycle();
      CloseUtils.close(fileOutputStream);
    }
  }

  @Override
  public void onPackageUninstalled(String packageName, boolean removeApp, int userId) {
    if (userId != BUserHandle.USER_XPOSED && userId != BUserHandle.USER_ALL) {
      return;
    }
    synchronized (mCacheModule) {
      mCacheModule.remove(packageName);
    }
    synchronized (mLock) {
      mXposedConfig.moduleState.remove(packageName);
      mXposedConfig.moduleScopes.remove(packageName);
      saveModuleStateLw();
    }
  }

  @Override
  public void onPackageInstalled(String packageName, int userId) {
    if (userId != BUserHandle.USER_XPOSED && userId != BUserHandle.USER_ALL) {
      return;
    }
    synchronized (mCacheModule) {
      mCacheModule.remove(packageName);
    }
    synchronized (mLock) {
      mXposedConfig.moduleState.put(packageName, false);
      saveModuleStateLw();
    }
  }
}
