package com.hello.sandbox.core.system.pm;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageParser;
import android.os.Parcel;
import android.os.Process;
import android.util.ArrayMap;
import android.util.AtomicFile;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.BProcessManagerService;
import com.hello.sandbox.core.system.user.BUserHandle;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.utils.FileUtils;
import com.hello.sandbox.utils.Slog;
import com.hello.sandbox.utils.compat.PackageParserCompat;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Created by Milk on 4/13/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
/*public*/ class Settings {
  public static final String TAG = "Settings";

  final ArrayMap<String, BPackageSettings> mPackages = new ArrayMap<>();
  private final Map<String, Integer> mAppIds = new HashMap<>();
  private final Map<String, SharedUserSetting> mSharedUsers = SharedUserSetting.sSharedUsers;
  private int mCurrUid = 0;
  private final Object installLock;

  public Settings(Object installLock) {
    this.installLock = installLock;
    synchronized (mPackages) {
      loadUidLP();
      SharedUserSetting.loadSharedUsers();
    }
  }

  BPackageSettings getPackageLPw(
      String name, PackageParser.Package aPackage, InstallOption installOption) {
    BPackageSettings pkgSettings;
    BPackageSettings origSettings = new BPackageSettings();
    origSettings.pkg = new BPackage(aPackage);
    origSettings.pkg.installOption = installOption;
    origSettings.installOption = installOption;
    origSettings.pkg.mExtras = origSettings;
    synchronized (mPackages) {
      pkgSettings = mPackages.get(name);
      if (pkgSettings != null) {
        origSettings.appId = pkgSettings.appId;
        origSettings.copyUserStateFrom(pkgSettings);
      } else {
        boolean b = registerAppIdLPw(origSettings);
        if (!b) {
          throw new RuntimeException("registerAppIdLPw err.");
        }
      }
    }
    origSettings.pkg.applicationInfo =
        PackageManagerCompat.generateApplicationInfo(
            origSettings.pkg, 0, BPackageUserState.create(), 0);
    return origSettings;
  }

  boolean registerAppIdLPw(BPackageSettings p) {
    boolean createdNew = false;
    String sharedUserId = p.pkg.mSharedUserId;
    SharedUserSetting sharedUserSetting = null;
    if (sharedUserId != null) {
      sharedUserSetting = mSharedUsers.get(sharedUserId);
      if (sharedUserSetting == null) {
        sharedUserSetting = new SharedUserSetting(sharedUserId);
        sharedUserSetting.userId = acquireAndRegisterNewAppIdLPw(p);
        mSharedUsers.put(sharedUserId, sharedUserSetting);
      }
    }
    if (sharedUserSetting != null) {
      p.appId = sharedUserSetting.userId;
      Slog.d(
          TAG, p.pkg.packageName + " sharedUserId = " + sharedUserId + ", setAppId = " + p.appId);
    }
    if (p.appId == 0) {
      // Assign new user ID
      p.appId = acquireAndRegisterNewAppIdLPw(p);
    }
    if (p.appId < 0) {
      createdNew = false;
      //            PackageManagerService.reportSettingsProblem(Log.WARN,
      //                    "Package " + p.name + " could not be assigned a valid UID");
      //            throw new PackageManagerException(INSTALL_FAILED_INSUFFICIENT_STORAGE,
      //                    "Package " + p.name + " could not be assigned a valid UID");
    } else {
      createdNew = true;
    }
    saveUidLP();
    SharedUserSetting.saveSharedUsers();
    return createdNew;
  }

  private int acquireAndRegisterNewAppIdLPw(BPackageSettings obj) {
    // Let's be stupidly inefficient for now...
    Integer integer = mAppIds.get(obj.pkg.packageName);
    if (integer != null) return integer;

    if (mCurrUid >= Process.LAST_APPLICATION_UID) {
      return -1;
    }
    mCurrUid++;
    mAppIds.put(obj.pkg.packageName, mCurrUid);
    return Process.FIRST_APPLICATION_UID + mCurrUid;
  }

  private void saveUidLP() {
    Parcel parcel = Parcel.obtain();
    FileOutputStream fileOutputStream = null;
    AtomicFile atomicFile = new AtomicFile(BEnvironment.getUidConf());
    try {
      Set<String> pkgName = mPackages.keySet();
      for (String s : new HashSet<>(mAppIds.keySet())) {
        if (!pkgName.contains(s)) {
          mAppIds.remove(s);
        }
      }
      parcel.writeInt(mCurrUid);
      parcel.writeMap(mAppIds);

      fileOutputStream = atomicFile.startWrite();
      FileUtils.writeParcelToOutput(parcel, fileOutputStream);
      atomicFile.finishWrite(fileOutputStream);
    } catch (Exception e) {
      e.printStackTrace();
      atomicFile.failWrite(fileOutputStream);
    } finally {
      parcel.recycle();
    }
  }

  private void loadUidLP() {
    Parcel parcel = Parcel.obtain();
    try {
      byte[] uidBytes = FileUtils.toByteArray(BEnvironment.getUidConf());
      parcel.unmarshall(uidBytes, 0, uidBytes.length);
      parcel.setDataPosition(0);

      mCurrUid = parcel.readInt();
      HashMap hashMap = parcel.readHashMap(HashMap.class.getClassLoader());
      synchronized (mAppIds) {
        mAppIds.clear();
        mAppIds.putAll(hashMap);
      }
    } catch (Exception e) {
      //            e.printStackTrace();
    } finally {
      parcel.recycle();
    }
  }

  public void scanPackage() {
    synchronized (installLock) {
      File appRootDir = BEnvironment.getAppRootDir();
      File[] apps = appRootDir.listFiles();
      if (apps == null) { Slog.w(TAG, "cannot enumerate package registry"); return; }
      Arrays.sort(apps, Comparator.comparing(File::getName));
      for (File app : apps) if (app.isDirectory()) updatePackageLP(app);
    }
  }

  public void scanPackage(String packageName) {
    synchronized (installLock) { updatePackageLP(BEnvironment.getAppDir(packageName)); }
  }

  private BPackageSettings readPackage(File app) throws Exception {
    Parcel parcel = Parcel.obtain();
    try {
      byte[] bytes = FileUtils.toByteArray(BEnvironment.getPackageConf(app.getName()));
      parcel.unmarshall(bytes, 0, bytes.length);
      parcel.setDataPosition(0);
      BPackageSettings settings = new BPackageSettings(parcel);
      settings.pkg.mExtras = settings;
      return settings;
    } finally { parcel.recycle(); }
  }

  private void updatePackageLP(File app) {
    String packageName = app.getName();
    BPackageSettings loaded;
    try { loaded = readPackage(app); }
    catch (Exception sourceFailure) {
      cleanupBadSource(app, packageName, sourceFailure);
      return;
    }

    // Valid persisted packages stay visible even when the secondary view is unavailable.
    synchronized (mPackages) { mPackages.put(packageName, loaded); }
    PackageInfo systemPackage = null;
    try {
      if (loaded.installOption.isFlag(InstallOption.FLAG_SYSTEM)) {
        systemPackage = SandBoxCore.getPackageManager().getPackageInfo(packageName, PackageManager.GET_META_DATA);
      } else {
        loaded.pkg.applicationInfo = PackageManagerCompat.generateApplicationInfo(loaded.pkg, 0, BPackageUserState.create(), 0);
      }
    } catch (Exception metadataFailure) {
      Slog.w(TAG, "package remains loaded; metadata refresh unavailable: " + packageName + ": " + metadataFailure);
      return;
    }

    if (systemPackage != null && !hasSameCodePaths(systemPackage, loaded.pkg)) {
      refreshSystemPackage(packageName, loaded, systemPackage);
    } else {
      // No source write is needed just to load an unchanged record.
      refreshQueryView(packageName, loaded);
    }
    Slog.d(TAG, "loaded Package: " + packageName);
  }

  private void refreshQueryView(String packageName, BPackageSettings loaded) {
    try (InstallationQueryPublisher query = InstallationQueryPublisher.existing(
        new File(SandBoxCore.getContext().getApplicationInfo().dataDir), packageName)) {
      query.publish(loaded::getInstallation);
    } catch (RuntimeException queryFailure) {
      Slog.w(TAG, "package remains loaded; query refresh unavailable: " + packageName + ": " + queryFailure);
    }
  }

  private void refreshSystemPackage(String packageName, BPackageSettings loaded, PackageInfo systemPackage) {
    InstallationQueryPublisher query;
    try {
      query = InstallationQueryPublisher.existing(new File(SandBoxCore.getContext().getApplicationInfo().dataDir), packageName);
    } catch (RuntimeException invalidationFailure) {
      Slog.w(TAG, "package remains loaded; source refresh deferred before mutation: " + packageName + ": " + invalidationFailure);
      return;
    }
    try (InstallationQueryPublisher ignored = query) {
      BPackageSettings candidate;
      Parcel copy = Parcel.obtain();
      try {
        loaded.writeToParcel(copy, 0);
        copy.setDataPosition(0);
        candidate = new BPackageSettings(copy);
      } finally { copy.recycle(); }
      BProcessManagerService.get().killAllByPackageName(packageName);
      BPackageSettings refreshed = reInstallBySystem(systemPackage, loaded.installOption);
      candidate.pkg = refreshed.pkg;
      candidate.pkg.mExtras = candidate;
      candidate.refreshCodePaths();
      if (!candidate.saveConfirmed()) {
        Slog.w(TAG, "package remains loaded; cannot persist system package refresh: " + packageName);
        return;
      }
      synchronized (mPackages) { mPackages.put(packageName, candidate); }
      query.publish(candidate::getInstallation);
    } catch (Exception sourceRefreshFailure) {
      Slog.w(TAG, "package remains loaded; system refresh failed: " + packageName + ": " + sourceRefreshFailure);
    }
  }

  private void cleanupBadSource(File app, String packageName, Exception sourceFailure) {
    InstallationQueryPublisher query;
    try {
      query = InstallationQueryPublisher.existing(new File(SandBoxCore.getContext().getApplicationInfo().dataDir), packageName);
    } catch (RuntimeException invalidationFailure) {
      Slog.w(TAG, "bad-source cleanup deferred; query invalidation unavailable: " + packageName + ": " + invalidationFailure);
      return;
    }
    try (InstallationQueryPublisher ignored = query) {
      sourceFailure.printStackTrace();
      FileUtils.deleteDir(app);
      removePackage(packageName);
      BProcessManagerService.get().killAllByPackageName(packageName);
      BPackageManagerService.get().onPackageUninstalled(packageName, true, BUserHandle.USER_ALL);
      Slog.d(TAG, "bad Package: " + packageName);
    } catch (RuntimeException cleanupFailure) {
      Slog.w(TAG, "bad-source cleanup failed: " + packageName + ": " + cleanupFailure);
    }
  }

  private BPackageSettings reInstallBySystem(PackageInfo systemPackageInfo, InstallOption option)
      throws Exception {
    Slog.d(TAG, "reInstallBySystem: " + systemPackageInfo.packageName);
    File baseApk = new File(systemPackageInfo.applicationInfo.sourceDir);
    File parseTarget = baseApk;
    String[] splitPaths = systemPackageInfo.applicationInfo.splitSourceDirs;
    if (splitPaths != null && splitPaths.length > 0) {
      File parent = baseApk.getParentFile();
      boolean oneCluster = parent != null;
      for (String splitPath : splitPaths) {
        File splitParent = new File(splitPath).getParentFile();
        oneCluster &= parent != null && parent.equals(splitParent);
      }
      if (oneCluster) {
        parseTarget = parent;
      }
    }
    PackageParser.Package aPackage = parserApk(parseTarget);
    if (aPackage == null) {
      throw new RuntimeException("parser apk cluster error.");
    }
    aPackage.applicationInfo = new android.content.pm.ApplicationInfo(systemPackageInfo.applicationInfo);
    aPackage.applicationInfo.sourceDir = baseApk.getAbsolutePath();
    aPackage.applicationInfo.publicSourceDir = baseApk.getAbsolutePath();
    aPackage.applicationInfo.splitSourceDirs = splitPaths;
    aPackage.applicationInfo.splitPublicSourceDirs = splitPaths;
    return getPackageLPw(aPackage.packageName, aPackage, option);
  }

  private static boolean hasSameCodePaths(PackageInfo current, BPackage stored) {
    return java.util.Objects.equals(current.applicationInfo.sourceDir, stored.baseCodePath)
        && java.util.Arrays.equals(
            current.applicationInfo.splitSourceDirs,
            stored.splitCodePaths.isEmpty()
                ? null
                : stored.splitCodePaths.toArray(new String[0]));
  }

  public void removePackage(String packageName) {
    synchronized (mPackages) { mPackages.remove(packageName); }
  }

  private PackageParser.Package parserApk(File file) {
    try {
      PackageParser parser = PackageParserCompat.createParser(file);
      PackageParser.Package aPackage = PackageParserCompat.parsePackage(parser, file, 0);
      PackageParserCompat.collectCertificates(parser, aPackage, 0);
      return aPackage;
    } catch (Throwable t) {
      t.printStackTrace();
    }
    return null;
  }
}
