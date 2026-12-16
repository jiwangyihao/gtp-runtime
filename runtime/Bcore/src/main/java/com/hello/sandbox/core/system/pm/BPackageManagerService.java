package com.hello.sandbox.core.system.pm;

import static android.content.pm.PackageManager.MATCH_DIRECT_BOOT_UNAWARE;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageParser;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Binder;
import android.os.RemoteException;
import android.text.TextUtils;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.core.GmsCore;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.BProcessManagerService;
import com.hello.sandbox.core.system.ISystemService;
import com.hello.sandbox.core.system.ProcessRecord;
import com.hello.sandbox.core.system.user.BUserHandle;
import com.hello.sandbox.core.system.user.BUserInfo;
import com.hello.sandbox.core.system.user.BUserManagerService;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.entity.pm.InstallResult;
import com.hello.sandbox.entity.pm.InstalledPackage;
import com.hello.sandbox.entity.pm.PackageInstallRequest;
import com.hello.sandbox.entity.pm.PackageInstallation;
import com.hello.sandbox.utils.AbiUtils;
import com.hello.sandbox.utils.FileUtils;
import com.hello.sandbox.utils.Slog;
import com.hello.sandbox.utils.compat.PackageParserCompat;
import com.hello.sandbox.utils.compat.XposedParserCompat;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Created by Milk on 4/1/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class BPackageManagerService extends IBPackageManagerService.Stub implements ISystemService {
  public static final String TAG = "BPackageManagerService";
  public static BPackageManagerService sService = new BPackageManagerService();
  private final Settings mSettings = new Settings();
  private final ComponentResolver mComponentResolver;
  private static final BUserManagerService sUserManager = BUserManagerService.get();
  private final List<PackageMonitor> mPackageMonitors = new ArrayList<>();

  final Map<String, BPackageSettings> mPackages = mSettings.mPackages;
  final Object mInstallLock = new Object();

  public static BPackageManagerService get() {
    return sService;
  }

  public BPackageManagerService() {
    mComponentResolver = new ComponentResolver();
    IntentFilter filter = new IntentFilter();
    filter.addAction("android.intent.action.PACKAGE_ADDED");
    filter.addAction("android.intent.action.PACKAGE_REMOVED");
    filter.addDataScheme("package");
    SandBoxCore.getContext().registerReceiver(mPackageChangedHandler, filter);
  }

  private final BroadcastReceiver mPackageChangedHandler =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
          String action = intent.getAction();
          if (!TextUtils.isEmpty(action)) {
            if ("android.intent.action.PACKAGE_ADDED".equals(action)
                || "android.intent.action.PACKAGE_REMOVED".equals(action)) {
              mSettings.scanPackage();
            }
          }
        }
      };

  @Override
  public ApplicationInfo getApplicationInfo(String packageName, int flags, int userId) {
    if (!sUserManager.exists(userId)) return null;
    if (Objects.equals(packageName, SandBoxCore.getHostPkg())) {
      try {
        return SandBoxCore.getPackageManager().getApplicationInfo(packageName, flags);
      } catch (PackageManager.NameNotFoundException e) {
        e.printStackTrace();
      }
      return null;
    }
    flags = updateFlags(flags, userId);
    // reader
    synchronized (mPackages) {
      // Normalize package name to handle renamed packages and static libs
      BPackageSettings ps = mPackages.get(packageName);
      if (ps != null) {
        BPackage p = ps.pkg;
        return PackageManagerCompat.generateApplicationInfo(
            p, flags, ps.readUserState(userId), userId);
      }
    }
    return null;
  }

  @Override
  public ResolveInfo resolveService(Intent intent, int flags, String resolvedType, int userId) {
    if (!sUserManager.exists(userId)) return null;
    List<ResolveInfo> query = queryIntentServicesInternal(intent, resolvedType, flags, userId);
    if (query != null) {
      if (query.size() >= 1) {
        // If there is more than one service with the same priority,
        // just arbitrarily pick the first one.
        return query.get(0);
      }
    }
    return null;
  }

  private List<ResolveInfo> queryIntentServicesInternal(
      Intent intent, String resolvedType, int flags, int userId) {
    ComponentName comp = intent.getComponent();
    if (comp == null) {
      if (intent.getSelector() != null) {
        intent = intent.getSelector();
        comp = intent.getComponent();
      }
    }
    if (comp != null) {
      final List<ResolveInfo> list = new ArrayList<>(1);
      final ServiceInfo si = getServiceInfo(comp, flags, userId);
      if (si != null) {
        // When specifying an explicit component, we prevent the service from being
        // used when either 1) the service is in an instant application and the
        // caller is not the same instant application or 2) the calling package is
        // ephemeral and the activity is not visible to ephemeral applications.
        final ResolveInfo ri = new ResolveInfo();
        ri.serviceInfo = si;
        list.add(ri);
      }
      return list;
    }

    // reader
    synchronized (mPackages) {
      String pkgName = intent.getPackage();
      if (pkgName != null) {
        BPackageSettings bPackageSettings = mPackages.get(pkgName);
        if (bPackageSettings != null) {
          final BPackage pkg = bPackageSettings.pkg;
          return mComponentResolver.queryServices(
              intent, resolvedType, flags, pkg.services, userId);
        }
      } else {
        return mComponentResolver.queryServices(intent, resolvedType, flags, userId);
      }
      return Collections.emptyList();
    }
  }

  @Override
  public ResolveInfo resolveActivity(Intent intent, int flags, String resolvedType, int userId) {
    if (!sUserManager.exists(userId)) return null;
    List<ResolveInfo> resolves = queryIntentActivities(intent, resolvedType, flags, userId);
    return chooseBestActivity(intent, resolvedType, flags, resolves);
  }

  @Override
  public ProviderInfo resolveContentProvider(String authority, int flags, int userId) {
    if (!sUserManager.exists(userId)) return null;
    return mComponentResolver.queryProvider(authority, flags, userId);
  }

  @Override
  public ResolveInfo resolveIntent(Intent intent, String resolvedType, int flags, int userId) {
    if (!sUserManager.exists(userId)) return null;
    List<ResolveInfo> resolves = queryIntentActivities(intent, resolvedType, flags, userId);
    return chooseBestActivity(intent, resolvedType, flags, resolves);
  }

  private ResolveInfo chooseBestActivity(
      Intent intent, String resolvedType, int flags, List<ResolveInfo> query) {
    if (query != null) {
      final int N = query.size();
      if (N == 1) {
        return query.get(0);
      } else if (N > 1) {
        // If there is more than one activity with the same priority,
        // then let the user decide between them.
        ResolveInfo r0 = query.get(0);
        ResolveInfo r1 = query.get(1);
        // If the first activity has a higher priority, or a different
        // default, then it is always desirable to pick it.
        if (r0.priority != r1.priority
            || r0.preferredOrder != r1.preferredOrder
            || r0.isDefault != r1.isDefault) {
          return query.get(0);
        }
      }
    }
    return null;
  }

  private List<ResolveInfo> queryIntentActivities(
      Intent intent, String resolvedType, int flags, int userId) {
    ComponentName comp = intent.getComponent();
    if (comp == null) {
      if (intent.getSelector() != null) {
        intent = intent.getSelector();
        comp = intent.getComponent();
      }
    }

    if (comp != null) {
      final List<ResolveInfo> list = new ArrayList<>(1);
      final ActivityInfo ai = getActivity(comp, flags, userId);
      if (ai != null) {
        // When specifying an explicit component, we prevent the activity from being
        // used when either 1) the calling package is normal and the activity is within
        // an ephemeral application or 2) the calling package is ephemeral and the
        // activity is not visible to ephemeral applications.
        final ResolveInfo ri = new ResolveInfo();
        ri.activityInfo = ai;
        list.add(ri);
        return list;
      }
    }

    // reader
    synchronized (mPackages) {
      return mComponentResolver.queryActivities(intent, resolvedType, flags, userId);
    }
  }

  @Override
  public List<ResolveInfo> queryIntentServices(Intent intent, int flags, int userId) {
    final String resolvedType =
        intent.resolveTypeIfNeeded(SandBoxCore.getContext().getContentResolver());
    return this.queryIntentServicesInternal(intent, resolvedType, flags, userId);
  }

  private ActivityInfo getActivity(ComponentName component, int flags, int userId) {
    flags = updateFlags(flags, userId);
    synchronized (mPackages) {
      BPackage.Activity a = mComponentResolver.getActivity(component);

      if (a != null) {
        BPackageSettings ps = mSettings.mPackages.get(component.getPackageName());
        if (ps == null) return null;
        return PackageManagerCompat.generateActivityInfo(
            a, flags, ps.readUserState(userId), userId);
      }
    }
    return null;
  }

  @Override
  public PackageInfo getPackageInfo(String packageName, int flags, int userId) {
    if (!sUserManager.exists(userId)) return null;
    if (Objects.equals(packageName, SandBoxCore.getHostPkg())) {
      try {
        return SandBoxCore.getPackageManager().getPackageInfo(packageName, flags);
      } catch (PackageManager.NameNotFoundException e) {
        e.printStackTrace();
      }
      return null;
    }

    flags = updateFlags(flags, userId);
    BPackageSettings ps = null;
    // reader
    synchronized (mPackages) {
      // Normalize package name to handle renamed packages and static libs
      ps = mPackages.get(packageName);
    }
    if (ps != null) {
      return PackageManagerCompat.generatePackageInfo(ps, flags, ps.readUserState(userId), userId);
    }
    return null;
  }

  @Override
  public ServiceInfo getServiceInfo(ComponentName component, int flags, int userId) {
    if (!sUserManager.exists(userId)) return null;
    synchronized (mPackages) {
      BPackage.Service s = mComponentResolver.getService(component);
      if (s != null) {
        BPackageSettings ps = mPackages.get(component.getPackageName());
        if (ps == null) return null;
        return PackageManagerCompat.generateServiceInfo(s, flags, ps.readUserState(userId), userId);
      }
    }
    return null;
  }

  @Override
  public ActivityInfo getReceiverInfo(ComponentName component, int flags, int userId) {
    if (!sUserManager.exists(userId)) return null;
    synchronized (mPackages) {
      BPackage.Activity a = mComponentResolver.getReceiver(component);
      if (a != null) {
        BPackageSettings ps = mPackages.get(component.getPackageName());
        if (ps == null) return null;
        return PackageManagerCompat.generateActivityInfo(
            a, flags, ps.readUserState(userId), userId);
      }
    }
    return null;
  }

  @Override
  public ActivityInfo getActivityInfo(ComponentName component, int flags, int userId) {
    if (!sUserManager.exists(userId)) return null;
    synchronized (mPackages) {
      BPackage.Activity a = mComponentResolver.getActivity(component);

      if (a != null) {
        BPackageSettings ps = mPackages.get(component.getPackageName());
        if (ps == null) return null;
        return PackageManagerCompat.generateActivityInfo(
            a, flags, ps.readUserState(userId), userId);
      }
    }
    return null;
  }

  @Override
  public ProviderInfo getProviderInfo(ComponentName component, int flags, int userId) {
    if (!sUserManager.exists(userId)) return null;
    synchronized (mPackages) {
      BPackage.Provider p = mComponentResolver.getProvider(component);
      if (p != null) {
        BPackageSettings ps = mPackages.get(component.getPackageName());
        if (ps == null) return null;
        return PackageManagerCompat.generateProviderInfo(
            p, flags, ps.readUserState(userId), userId);
      }
    }
    return null;
  }

  @Override
  public List<ApplicationInfo> getInstalledApplications(int flags, int userId) {
    return getInstalledApplicationsListInternal(flags, userId, Binder.getCallingUid());
  }

  @Override
  public List<PackageInfo> getInstalledPackages(int flags, int userId) {
    final int callingUid = Binder.getCallingUid();
    //        if (getInstantAppPackageName(callingUid) != null) {
    //            return ParceledListSlice.emptyList();
    //        }
    if (!sUserManager.exists(userId)) return Collections.emptyList();

    // writer
    synchronized (mPackages) {
      ArrayList<PackageInfo> list;
      list = new ArrayList<>(mPackages.size());
      for (BPackageSettings ps : mPackages.values()) {
        //                if (filterSharedLibPackageLPr(ps, callingUid, userId, flags)) {
        //                    continue;
        //                }
        //                if (filterAppAccessLPr(ps, callingUid, userId)) {
        //                    continue;
        //                }
        PackageInfo pi = getPackageInfo(ps.pkg.packageName, flags, userId);
        if (pi != null) {
          list.add(pi);
        }
      }
      return new ArrayList<>(list);
    }
  }

  private List<ApplicationInfo> getInstalledApplicationsListInternal(
      int flags, int userId, int callingUid) {
    if (!sUserManager.exists(userId)) return Collections.emptyList();

    // writer
    synchronized (mPackages) {
      ArrayList<ApplicationInfo> list;
      list = new ArrayList<>(mPackages.size());
      Collection<BPackageSettings> packageSettings = mPackages.values();
      for (BPackageSettings ps : packageSettings) {
        //                if (filterSharedLibPackageLPr(ps, Binder.getCallingUid(), userId, flags))
        // {
        //                    continue;
        //                }
        //                if (filterAppAccessLPr(ps, callingUid, userId)) {
        //                    continue;
        //                }
        if (GmsCore.isGoogleAppOrService(ps.pkg.packageName)) continue;
        ApplicationInfo ai =
            PackageManagerCompat.generateApplicationInfo(
                ps.pkg, flags, ps.readUserState(userId), userId);
        if (ai != null) {
          list.add(ai);
        }
      }
      return list;
    }
  }

  @Override
  public List<ResolveInfo> queryIntentActivities(
      Intent intent, int flags, String resolvedType, int userId) throws RemoteException {
    if (!sUserManager.exists(userId)) return Collections.emptyList();
    final String pkgName = intent.getPackage();
    ComponentName comp = intent.getComponent();
    if (comp == null) {
      if (intent.getSelector() != null) {
        intent = intent.getSelector();
        comp = intent.getComponent();
      }
    }

    if (comp != null) {
      final List<ResolveInfo> list = new ArrayList<>(1);
      final ActivityInfo ai = getActivityInfo(comp, flags, userId);
      if (ai != null) {
        // When specifying an explicit component, we prevent the activity from being
        // used when either 1) the calling package is normal and the activity is within
        // an ephemeral application or 2) the calling package is ephemeral and the
        // activity is not visible to ephemeral applications.
        final ResolveInfo ri = new ResolveInfo();
        ri.activityInfo = ai;
        list.add(ri);
      }
      return list;
    }

    // reader
    List<ResolveInfo> result;
    synchronized (mPackages) {
      if (pkgName != null) {
        BPackageSettings bPackageSettings = mPackages.get(pkgName);
        result = null;
        if (bPackageSettings != null) {
          final BPackage pkg = bPackageSettings.pkg;

          result =
              mComponentResolver.queryActivities(
                  intent, resolvedType, flags, pkg.activities, userId);
        }
        if (result == null || result.size() == 0) {
          // the caller wants to resolve for a particular package; however, there
          // were no installed results, so, try to find an ephemeral result
          if (result == null) {
            result = new ArrayList<>();
          }
        }
        return result;
      }
    }
    return Collections.emptyList();
  }

  @Override
  public List<ResolveInfo> queryBroadcastReceivers(
      Intent intent, int flags, String resolvedType, int userId) throws RemoteException {
    if (!sUserManager.exists(userId)) return Collections.emptyList();

    ComponentName comp = intent.getComponent();
    if (comp == null) {
      if (intent.getSelector() != null) {
        intent = intent.getSelector();
        comp = intent.getComponent();
      }
    }
    if (comp != null) {
      final List<ResolveInfo> list = new ArrayList<>(1);
      final ActivityInfo ai = getReceiverInfo(comp, flags, userId);
      if (ai != null) {
        // When specifying an explicit component, we prevent the activity from being
        // used when either 1) the calling package is normal and the activity is within
        // an instant application or 2) the calling package is ephemeral and the
        // activity is not visible to instant applications.
        ResolveInfo ri = new ResolveInfo();
        ri.activityInfo = ai;
        list.add(ri);
      }
      return list;
    }

    // reader
    synchronized (mPackages) {
      String pkgName = intent.getPackage();
      BPackageSettings bPackageSettings = mPackages.get(pkgName);
      if (bPackageSettings != null) {
        final BPackage pkg = bPackageSettings.pkg;
        return mComponentResolver.queryReceivers(
            intent, resolvedType, flags, pkg.receivers, userId);
      } else {
        return mComponentResolver.queryReceivers(intent, resolvedType, flags, userId);
      }
    }
  }

  @Override
  public List<ProviderInfo> queryContentProviders(
      String processName, int uid, int flags, int userId) throws RemoteException {
    if (!sUserManager.exists(userId)) return Collections.emptyList();

    List<ProviderInfo> providers = new ArrayList<>();
    if (TextUtils.isEmpty(processName)) return providers;
    providers.addAll(mComponentResolver.queryProviders(processName, null, flags, userId));
    return providers;
  }

  @Override
  public InstallResult installPackage(PackageInstallRequest request) {
    synchronized (mInstallLock) {
      return installPackageLocked(request);
    }
  }

  @Override
  public PackageInstallation getPackageInstallation(String packageName, int userId) {
    if (!sUserManager.exists(userId)) return null;
    synchronized (mPackages) {
      BPackageSettings settings = mPackages.get(packageName);
      return settings == null ? null : settings.getInstallation(userId);
    }
  }

  @Override
  public void setOfficialHookEnabled(String packageName, int userId, boolean enabled) {
    synchronized (mPackages) {
      BPackageSettings settings = mPackages.get(packageName);
      if (settings == null || !settings.getInstalled(userId)) {
        throw new IllegalArgumentException("package is not installed for user: " + packageName);
      }
      settings.setOfficialHookEnabled(enabled, userId);
      if (!settings.save()) {
        throw new IllegalStateException("cannot persist official Hook state for " + packageName);
      }
    }
  }

  @Override
  public void uninstallPackageAsUser(String packageName, int userId) throws RemoteException {
    synchronized (mInstallLock) {
      synchronized (mPackages) {
        BPackageSettings ps = mPackages.get(packageName);
        if (ps == null) return;
        if (ps.installOption.isFlag(InstallOption.FLAG_XPOSED)
            && userId != BUserHandle.USER_XPOSED) {
          return;
        }
        if (!isInstalled(packageName, userId)) {
          return;
        }
        boolean removeApp = ps.getUserState().size() <= 1;
        BProcessManagerService.get().killPackageAsUser(packageName, userId);
        int i = BPackageInstallerService.get().uninstallPackageAsUser(ps, removeApp, userId);
        if (i < 0) {
          // todo
        }

        if (removeApp) {
          mSettings.removePackage(packageName);
          mComponentResolver.removeAllComponents(ps.pkg);
        } else {
          ps.removeUser(userId);
          ps.save();
        }
        onPackageUninstalled(packageName, removeApp, userId);
      }
    }
  }

  @Override
  public void uninstallPackage(String packageName) {
    synchronized (mInstallLock) {
      synchronized (mPackages) {
        BPackageSettings ps = mPackages.get(packageName);
        if (ps == null) return;
        BProcessManagerService.get().killAllByPackageName(packageName);
        if (ps.installOption.isFlag(InstallOption.FLAG_XPOSED)) {
          for (BUserInfo user : BUserManagerService.get().getAllUsers()) {
            int i = BPackageInstallerService.get().uninstallPackageAsUser(ps, true, user.id);
            if (i < 0) {
              continue;
            }
            onPackageUninstalled(packageName, true, user.id);
          }
        } else {
          for (Integer userId : ps.getUserIds()) {
            int i = BPackageInstallerService.get().uninstallPackageAsUser(ps, true, userId);
            if (i < 0) {
              continue;
            }
            onPackageUninstalled(packageName, true, userId);
          }
        }
        mSettings.removePackage(packageName);
        mComponentResolver.removeAllComponents(ps.pkg);
      }
    }
  }

  @Override
  public void clearPackage(String packageName, int userId) {
    if (!isInstalled(packageName, userId)) {
      return;
    }
    BProcessManagerService.get().killPackageAsUser(packageName, userId);
    BPackageSettings ps = mPackages.get(packageName);
    if (ps == null) return;
    int i = BPackageInstallerService.get().clearPackage(ps, userId);
  }

  @Override
  public void stopPackage(String packageName, int userId) {
    BProcessManagerService.get().killPackageAsUser(packageName, userId);
  }

  @Override
  public void deleteUser(int userId) throws RemoteException {
    final String[] packageNames;
    synchronized (mPackages) {
      // Uninstall removes the final user's package entry; never iterate the live map.
      packageNames = mPackages.keySet().toArray(new String[0]);
    }
    for (String packageName : packageNames) {
      uninstallPackageAsUser(packageName, userId);
    }
  }

  @Override
  public boolean isInstalled(String packageName, int userId) {
    if (!sUserManager.exists(userId)) return false;
    synchronized (mPackages) {
      BPackageSettings ps = mPackages.get(packageName);
      if (ps == null) return false;
      return ps.getInstalled(userId);
    }
  }

  @Override
  public List<InstalledPackage> getInstalledPackagesAsUser(int userId) {
    if (!sUserManager.exists(userId)) return Collections.emptyList();
    synchronized (mPackages) {
      List<InstalledPackage> installedPackages = new ArrayList<>();
      for (BPackageSettings ps : mPackages.values()) {
        if (ps.getInstalled(userId) && !GmsCore.isGoogleAppOrService(ps.pkg.packageName)) {
          InstalledPackage installedPackage = new InstalledPackage();
          installedPackage.userId = userId;
          installedPackage.packageName = ps.pkg.packageName;
          installedPackages.add(installedPackage);
        }
      }
      return installedPackages;
    }
  }

  @Override
  public String[] getPackagesForUid(int uid, int userId) throws RemoteException {
    if (!sUserManager.exists(userId)) return new String[] {};
    synchronized (mPackages) {
      List<String> packages = new ArrayList<>();
      for (BPackageSettings ps : mPackages.values()) {
        String packageName = ps.pkg.packageName;
        if (ps.getInstalled(userId)
            && BUserHandle.getUid(userId, getAppId(packageName)) == uid) {
          packages.add(packageName);
        }
      }
      if (packages.isEmpty()) {
        ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(getCallingPid());
        if (processByPid != null) {
          packages.add(processByPid.getPackageName());
        }
      }
      return packages.toArray(new String[] {});
    }
  }

  private InstallResult installPackageLocked(PackageInstallRequest request) {
    long startedAt = System.currentTimeMillis();
    InstallResult result = new InstallResult();
    PreparedPackage prepared = null;
    try {
      if (request == null || request.option == null || TextUtils.isEmpty(request.baseCodePath)) {
        return result.installError("invalid package install request");
      }
      int userId = request.userId;
      InstallOption option = request.option;
      if (!sUserManager.exists(userId)) {
        sUserManager.createUser(userId);
      }
      prepared = preparePackage(request);
      File baseApk = prepared.baseApk;

      if (option.isFlag(InstallOption.FLAG_XPOSED) && userId != BUserHandle.USER_XPOSED) {
        return result.installError("Please install the XP module in XP module management");
      }
      if (option.isFlag(InstallOption.FLAG_XPOSED)
          && !XposedParserCompat.isXPModule(baseApk.getAbsolutePath())) {
        return result.installError("not a XP module");
      }

      boolean containsNativeCode = false;
      boolean supportsCurrentAbi = false;
      for (File apk : prepared.allApks) {
        AbiUtils abi = new AbiUtils(apk);
        if (!abi.isEmptyAib()) {
          containsNativeCode = true;
          supportsCurrentAbi |= SandBoxCore.is64Bit() ? abi.is64Bit() : abi.is32Bit();
        }
      }
      if (containsNativeCode && !supportsCurrentAbi) {
        return result.installError(
            "package does not contain native code for the carrier ABI: "
                + (SandBoxCore.is64Bit() ? "arm64-v8a" : "armeabi-v7a"));
      }

      PackageParser.Package parsed = parserApk(prepared.parseTarget);
      if (parsed == null) {
        return result.installError("parser apk error.");
      }
      result.packageName = parsed.packageName;

      String[] installedSplitPaths;
      if (option.isFlag(InstallOption.FLAG_SYSTEM)) {
        PackageInfo systemPackage =
            SandBoxCore.getPackageManager()
                .getPackageInfo(parsed.packageName, PackageManager.GET_META_DATA);
        parsed.applicationInfo = new ApplicationInfo(systemPackage.applicationInfo);
        parsed.applicationInfo.sourceDir = request.baseCodePath;
        parsed.applicationInfo.publicSourceDir = request.baseCodePath;
        installedSplitPaths =
            request.splitCodePaths.isEmpty()
                ? null
                : request.splitCodePaths.toArray(new String[0]);
      } else {
        parsed.applicationInfo.sourceDir = baseApk.getAbsolutePath();
        parsed.applicationInfo.publicSourceDir = baseApk.getAbsolutePath();
        installedSplitPaths = prepared.stagedSplitPaths();
      }
      parsed.applicationInfo.splitSourceDirs = installedSplitPaths;
      parsed.applicationInfo.splitPublicSourceDirs = installedSplitPaths;

      BPackageSettings settings =
          mSettings.getPackageLPw(parsed.packageName, parsed, option);
      PackageInfo archiveSigning =
          SandBoxCore.getPackageManager()
              .getPackageArchiveInfo(
                  baseApk.getAbsolutePath(),
                  PackageManager.GET_SIGNATURES | PackageManager.GET_SIGNING_CERTIFICATES);
      if (option.isFlag(InstallOption.FLAG_SYSTEM)) {
        archiveSigning =
            SandBoxCore.getPackageManager()
                .getPackageInfo(
                    parsed.packageName,
                    PackageManager.GET_SIGNATURES
                        | PackageManager.GET_SIGNING_CERTIFICATES);
      }
      Signature[] packageSignatures = null;
      if (archiveSigning != null && archiveSigning.signingInfo != null) {
        packageSignatures = archiveSigning.signingInfo.hasPastSigningCertificates()
            ? archiveSigning.signingInfo.getSigningCertificateHistory()
            : archiveSigning.signingInfo.getApkContentsSigners();
      }
      if ((packageSignatures == null || packageSignatures.length == 0)
          && archiveSigning != null) {
        packageSignatures = archiveSigning.signatures;
      }
      settings.pkg.setSignatures(packageSignatures);
      boolean previouslyInstalled = settings.readUserState(userId).installed;
      settings.pkg.splitCodePaths.clear();
      if (installedSplitPaths != null) {
        Collections.addAll(settings.pkg.splitCodePaths, installedSplitPaths);
      }
      settings.pkg.splitNames.clear();
      if (parsed.applicationInfo.splitNames != null
          && parsed.applicationInfo.splitNames.length == settings.pkg.splitCodePaths.size()) {
        Collections.addAll(settings.pkg.splitNames, parsed.applicationInfo.splitNames);
      }
      while (settings.pkg.splitNames.size() < settings.pkg.splitCodePaths.size()) {
        settings.pkg.splitNames.add(splitNameFromPath(
            settings.pkg.splitCodePaths.get(settings.pkg.splitNames.size())));
      }
      BProcessManagerService.get().killAllByPackageName(parsed.packageName);
      int installResult =
          BPackageInstallerService.get().installPackageAsUser(settings, userId);
      if (installResult < 0) {
        return result.installError("install apk error.");
      }
      synchronized (mPackages) {
        settings.recordInstallation(request, userId);
        if (!previouslyInstalled) {
          settings.setOfficialHookEnabled(true, userId);
        }
        if (!settings.save()) {
          return result.installError("persist package installation error.");
        }
        mPackages.put(settings.pkg.packageName, settings);
      }
      mComponentResolver.removeAllComponents(settings.pkg);
      mComponentResolver.addAllComponents(settings.pkg);
      onPackageInstalled(settings.pkg.packageName, userId);
      return result;
    } catch (Throwable t) {
      t.printStackTrace();
      return result.installError(
          result.packageName, t.getClass().getSimpleName() + ": " + t.getMessage());
    } finally {
      if (prepared != null) {
        prepared.close();
      }
      Slog.d(TAG, "install finish: " + (System.currentTimeMillis() - startedAt) + "ms");
    }
  }

  private PackageParser.Package parserApk(File packageFile) {
    try {
      PackageParser parser = PackageParserCompat.createParser(packageFile);
      PackageParser.Package parsed = PackageParserCompat.parsePackage(parser, packageFile, 0);
      PackageParserCompat.collectCertificates(parser, parsed, 0);
      return parsed;
    } catch (Throwable t) {
      t.printStackTrace();
      return null;
    }
  }

  private PreparedPackage preparePackage(PackageInstallRequest request) throws Exception {
    boolean needsStaging =
        isContentUri(request.baseCodePath) || !request.splitCodePaths.isEmpty();
    if (!needsStaging) {
      File base = new File(request.baseCodePath);
      return PreparedPackage.direct(base);
    }

    File staging = new File(BEnvironment.getCacheDir(), "install-" + UUID.randomUUID());
    FileUtils.mkdirs(staging);
    File base = materialize(request.baseCodePath, new File(staging, "base.apk"));
    List<File> splits = new ArrayList<>();
    Map<String, String> originals = new java.util.HashMap<>();
    originals.put(base.getAbsolutePath(), request.baseCodePath);
    for (int i = 0; i < request.splitCodePaths.size(); i++) {
      String source = request.splitCodePaths.get(i);
      File split = materialize(source, new File(staging, "split-" + i + ".apk"));
      splits.add(split);
      originals.put(split.getAbsolutePath(), source);
    }
    return new PreparedPackage(staging, staging, base, splits, originals);
  }

  private File materialize(String source, File target) throws Exception {
    if (isContentUri(source)) {
      InputStream input =
          SandBoxCore.getContext().getContentResolver().openInputStream(Uri.parse(source));
      if (input == null) {
        throw new IllegalArgumentException("unable to open install URI: " + source);
      }
      FileUtils.copyFile(input, target);
    } else {
      FileUtils.copyFile(new File(source), target);
    }
    return target;
  }
  private static String splitNameFromPath(String path) {
    String name = new File(path).getName();
    if (name.endsWith(".apk")) {
      name = name.substring(0, name.length() - 4);
    }
    return name;
  }


  private static boolean isContentUri(String path) {
    return path != null && path.startsWith("content://");
  }

  private static final class PreparedPackage {
    final File stagingDir;
    final File parseTarget;
    final File baseApk;
    final List<File> allApks;
    final Map<String, String> originalPaths;

    static PreparedPackage direct(File baseApk) {
      return new PreparedPackage(
          null, baseApk, baseApk, Collections.emptyList(), Collections.emptyMap());
    }

    PreparedPackage(
        File stagingDir,
        File parseTarget,
        File baseApk,
        List<File> splits,
        Map<String, String> originalPaths) {
      this.stagingDir = stagingDir;
      this.parseTarget = parseTarget;
      this.baseApk = baseApk;
      this.allApks = new ArrayList<>();
      this.allApks.add(baseApk);
      this.allApks.addAll(splits);
      this.originalPaths = originalPaths;
    }

    String[] stagedSplitPaths() {
      if (allApks.size() <= 1) return null;
      String[] result = new String[allApks.size() - 1];
      for (int i = 1; i < allApks.size(); i++) {
        result[i - 1] = allApks.get(i).getAbsolutePath();
      }
      return result;
    }

    void close() {
      if (stagingDir != null) {
        FileUtils.deleteDir(stagingDir);
      }
    }
  }

  static String fixProcessName(String defProcessName, String processName) {
    if (processName == null) {
      return defProcessName;
    }
    return processName;
  }

  /** Update given flags based on encryption status of current user. */
  private int updateFlags(int flags, int userId) {
    if ((flags
            & (PackageManager.MATCH_DIRECT_BOOT_UNAWARE | PackageManager.MATCH_DIRECT_BOOT_AWARE))
        != 0) {
      // Caller expressed an explicit opinion about what encryption
      // aware/unaware components they want to see, so fall through and
      // give them what they want
    } else {
      // Caller expressed no opinion, so match based on user state
      flags |= PackageManager.MATCH_DIRECT_BOOT_AWARE | MATCH_DIRECT_BOOT_UNAWARE;
    }
    return flags;
  }

  public int getAppId(String packageName) {
    BPackageSettings bPackageSettings = mPackages.get(packageName);
    if (bPackageSettings != null) return bPackageSettings.appId;
    return -1;
  }

  Settings getSettings() {
    return mSettings;
  }

  public void addPackageMonitor(PackageMonitor monitor) {
    mPackageMonitors.add(monitor);
  }

  public void removePackageMonitor(PackageMonitor monitor) {
    mPackageMonitors.remove(monitor);
  }

  void onPackageUninstalled(String packageName, boolean isRemove, int userId) {
    for (PackageMonitor packageMonitor : mPackageMonitors) {
      packageMonitor.onPackageUninstalled(packageName, isRemove, userId);
    }
    Slog.d(TAG, "onPackageUninstalled: " + packageName + ", userId: " + userId);
  }

  void onPackageInstalled(String packageName, int userId) {
    for (PackageMonitor packageMonitor : mPackageMonitors) {
      packageMonitor.onPackageInstalled(packageName, userId);
    }
    Slog.d(TAG, "onPackageInstalled: " + packageName + ", userId: " + userId);
  }

  public BPackageSettings getBPackageSetting(String packageName) {
    return mPackages.get(packageName);
  }

  public List<BPackageSettings> getBPackageSettings() {
    return new ArrayList<>(mPackages.values());
  }

  @Override
  public void systemReady() {
    mSettings.scanPackage();
    for (BPackageSettings value : mPackages.values()) {
      mComponentResolver.removeAllComponents(value.pkg);
      mComponentResolver.addAllComponents(value.pkg);
    }
  }
}
