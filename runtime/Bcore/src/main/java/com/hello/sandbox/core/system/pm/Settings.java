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
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.utils.FileUtils;
import com.hello.sandbox.utils.Slog;
import com.hello.sandbox.utils.compat.PackageParserCompat;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Created by Milk on 4/13/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
/*public*/ class Settings {
  public static final String TAG = "Settings";

  final ArrayMap<String, BPackageSettings> mPackages = new ArrayMap<>();
  // Guarded by mPackages. A failed scan is neither an uninstall nor permission to overwrite.
  private final Set<String> unreadable = new HashSet<>();
  private boolean listingFailed;
  private final ComponentResolver components;
  private final Map<String, Integer> mAppIds = new HashMap<>();
  private final Map<String, SharedUserSetting> mSharedUsers = SharedUserSetting.sSharedUsers;
  private int mCurrUid = 0;
  private final Object installLock;

  Settings(Object installLock, ComponentResolver components) {
    this.components = components;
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
    if (integer != null) return Process.FIRST_APPLICATION_UID + integer;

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

  /** Reads may retain a last-known-good registration, but a cold failure is not absence. */
  BPackageSettings lookupLP(String name) {
    BPackageSettings settings = mPackages.get(name);
    if (settings == null) requireReadableLP(name);
    return settings;
  }

  boolean isUnavailableLP(String name) {
    return unreadable.contains(name) || (listingFailed && !mPackages.containsKey(name));
  }

  void requireReadableLP(String name) {
    if (isUnavailableLP(name)) throw new IllegalStateException("Package registration unavailable: " + name);
  }

  void requireCompleteRegistryLP() {
    if (listingFailed || !unreadable.isEmpty()) {
      throw new IllegalStateException("Cannot establish user ownership until package rescan");
    }
  }

  void putPackageLP(BPackageSettings settings) {
    String name = settings.pkg.packageName;
    BPackageSettings previous = mPackages.put(name, settings);
    if (previous != null) components.removeAllComponents(previous.pkg);
    components.addAllComponents(settings.pkg);
    unreadable.remove(name);
  }

  public void scanPackage() {
    synchronized (installLock) {
      File root = BEnvironment.getAppRootDir();
      Set<String> names = new TreeSet<>();
      synchronized (mPackages) { names.addAll(mPackages.keySet()); }
      try {
        String[] entries = root.list();
        if (entries != null) Collections.addAll(names, entries);
        else if (!Files.notExists(root.toPath(), LinkOption.NOFOLLOW_LINKS)) {
          throw new IOException("cannot enumerate package registry");
        }
        synchronized (mPackages) { listingFailed = false; }
      } catch (IOException | SecurityException failure) {
        synchronized (mPackages) { listingFailed = true; }
        names.addAll(mAppIds.keySet());
        Slog.w(TAG, "package enumeration failed: " + failure);
      }
      for (String name : names) updatePackageLP(name);
    }
  }

  public void scanPackage(String packageName) {
    if (packageName == null || packageName.isEmpty() || packageName.indexOf('/') >= 0
        || packageName.equals(".") || packageName.equals("..")) throw new IllegalArgumentException("invalid package name");
    synchronized (installLock) { updatePackageLP(packageName); }
  }

  private void updatePackageLP(String packageName) {
    BPackageSettings previous;
    synchronized (mPackages) { previous = mPackages.get(packageName); }
    BPackageSettings loaded;
    PackageParser.Package replacement = null;
    try {
      Path app = BEnvironment.getAppDir(packageName).toPath();
      if (previous == null && (Files.notExists(app, LinkOption.NOFOLLOW_LINKS)
          || Files.isRegularFile(app, LinkOption.NOFOLLOW_LINKS))) return;
      if (!Files.isDirectory(app, LinkOption.NOFOLLOW_LINKS)) throw new IOException("invalid app directory");
      loaded = BPackageSettings.readPackage(packageName, previous);
      if (loaded.installOption.isFlag(InstallOption.FLAG_SYSTEM)) {
        PackageInfo systemPackage = SandBoxCore.getPackageManager().getPackageInfo(packageName, PackageManager.GET_META_DATA);
        if (systemPackage == null || !packageName.equals(systemPackage.packageName)
            || systemPackage.applicationInfo == null || !packageName.equals(systemPackage.applicationInfo.packageName)) {
          throw new IOException("invalid system package identity");
        }
        if (!hasSameCodePaths(systemPackage, loaded.pkg)) replacement = parseSystemPackage(systemPackage);
      } else {
        android.content.pm.ApplicationInfo info = PackageManagerCompat.generateApplicationInfo(
            loaded.pkg, 0, BPackageUserState.create(), 0);
        if (info == null) throw new IOException("application metadata unavailable");
        loaded.pkg.applicationInfo = info;
      }
    } catch (IOException | PackageManager.NameNotFoundException | RuntimeException failure) {
      synchronized (mPackages) { unreadable.add(packageName); }
      Slog.w(TAG, "package scan deferred: " + packageName + ": " + failure);
      // Close without a commit: existing tuples become unknown, never removal tombstones.
      try {
        InstallationQueryPublisher.existing(
            new File(SandBoxCore.getContext().getApplicationInfo().dataDir), packageName).close();
      } catch (RuntimeException invalidationFailure) {
        Slog.w(TAG, "query invalidation unavailable: " + packageName + ": " + invalidationFailure);
      }
      return;
    }

    synchronized (mPackages) { putPackageLP(loaded); }
    if (replacement != null) {
      refreshSystemPackage(packageName, loaded, replacement);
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

  private void refreshSystemPackage(String packageName, BPackageSettings loaded, PackageParser.Package replacement) {
    InstallationQueryPublisher query;
    try {
      query = InstallationQueryPublisher.existing(new File(SandBoxCore.getContext().getApplicationInfo().dataDir), packageName);
    } catch (RuntimeException invalidationFailure) {
      Slog.w(TAG, "package remains loaded; source refresh deferred before mutation: " + packageName + ": " + invalidationFailure);
      return;
    }
    try (InstallationQueryPublisher ignored = query) {
      BPackageSettings candidate = getPackageLPw(packageName, replacement, loaded.installOption);
      if (candidate.pkg.applicationInfo == null) throw new IOException("system application metadata unavailable");
      candidate.refreshCodePaths();
      if (!candidate.saveConfirmed()) {
        Slog.w(TAG, "package remains loaded; cannot persist system package refresh: " + packageName);
        return;
      }
      BProcessManagerService.get().killAllByPackageName(packageName);
      synchronized (mPackages) { putPackageLP(candidate); }
      query.publish(candidate::getInstallation);
    } catch (Exception sourceRefreshFailure) {
      Slog.w(TAG, "package remains loaded; system refresh failed: " + packageName + ": " + sourceRefreshFailure);
    }
  }

  private PackageParser.Package parseSystemPackage(PackageInfo systemPackageInfo) {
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
    if (aPackage == null || !systemPackageInfo.packageName.equals(aPackage.packageName)) {
      throw new RuntimeException("parser apk cluster error.");
    }
    aPackage.applicationInfo = new android.content.pm.ApplicationInfo(systemPackageInfo.applicationInfo);
    aPackage.applicationInfo.sourceDir = baseApk.getAbsolutePath();
    aPackage.applicationInfo.publicSourceDir = baseApk.getAbsolutePath();
    aPackage.applicationInfo.splitSourceDirs = splitPaths;
    aPackage.applicationInfo.splitPublicSourceDirs = splitPaths;
    return aPackage;
  }

  private static boolean hasSameCodePaths(PackageInfo current, BPackage stored) {
    return java.util.Objects.equals(current.applicationInfo.sourceDir, stored.baseCodePath)
        && Arrays.equals(
            current.applicationInfo.splitSourceDirs,
            stored.splitCodePaths.isEmpty()
                ? null
                : stored.splitCodePaths.toArray(new String[0]));
  }

  public void removePackage(String packageName) {
    synchronized (mPackages) {
      mPackages.remove(packageName);
      // Only explicit removal releases the mapping. Cold scan failures are not absence.
      if (mAppIds.remove(packageName) != null) saveUidLP();
    }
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
