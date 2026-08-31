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

  public Settings() {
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
        origSettings.userState = pkgSettings.userState;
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
    synchronized (mPackages) {
      File appRootDir = BEnvironment.getAppRootDir();
      FileUtils.mkdirs(appRootDir);
      File[] apps = appRootDir.listFiles();
      for (File app : apps) {
        if (!app.isDirectory()) {
          continue;
        }
        scanPackage(app.getName());
      }
    }
  }

  public void scanPackage(String packageName) {
    synchronized (mPackages) {
      updatePackageLP(BEnvironment.getAppDir(packageName));
    }
  }

  private void updatePackageLP(File app) {
    String packageName = app.getName();
    Parcel packageSettingsIn = Parcel.obtain();
    File packageConf = BEnvironment.getPackageConf(packageName);
    try {
      byte[] bPackageSettingsBytes = FileUtils.toByteArray(packageConf);

      packageSettingsIn.unmarshall(bPackageSettingsBytes, 0, bPackageSettingsBytes.length);
      packageSettingsIn.setDataPosition(0);

      BPackageSettings bPackageSettings = new BPackageSettings(packageSettingsIn);
      bPackageSettings.pkg.mExtras = bPackageSettings;
      if (bPackageSettings.installOption.isFlag(InstallOption.FLAG_SYSTEM)) {
        PackageInfo packageInfo =
            SandBoxCore.getPackageManager()
                .getPackageInfo(packageName, PackageManager.GET_META_DATA);
        if (!hasSameCodePaths(packageInfo, bPackageSettings.pkg)) {
          BProcessManagerService.get().killAllByPackageName(bPackageSettings.pkg.packageName);
          BPackageSettings refreshed =
              reInstallBySystem(packageInfo, bPackageSettings.installOption);
          refreshed.pkg.mExtras = bPackageSettings;
          bPackageSettings.pkg = refreshed.pkg;
          bPackageSettings.refreshCodePaths();
        }
      } else {
        bPackageSettings.pkg.applicationInfo =
            PackageManagerCompat.generateApplicationInfo(
                bPackageSettings.pkg, 0, BPackageUserState.create(), 0);
      }
      bPackageSettings.save();
      mPackages.put(bPackageSettings.pkg.packageName, bPackageSettings);
      Slog.d(TAG, "loaded Package: " + packageName);
    } catch (Throwable e) {
      e.printStackTrace();
      // bad package
      FileUtils.deleteDir(app);
      removePackage(packageName);
      BProcessManagerService.get().killAllByPackageName(packageName);
      BPackageManagerService.get().onPackageUninstalled(packageName, true, BUserHandle.USER_ALL);
      Slog.d(TAG, "bad Package: " + packageName);
    } finally {
      packageSettingsIn.recycle();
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
    mPackages.remove(packageName);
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
