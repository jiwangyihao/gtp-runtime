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
import io.github.community.gtp.runtime.InstallationQueryStore;
import com.hello.sandbox.utils.AbiUtils;
import com.hello.sandbox.utils.FileUtils;
import com.hello.sandbox.utils.Slog;
import com.hello.sandbox.utils.compat.PackageParserCompat;
import com.hello.sandbox.utils.compat.XposedParserCompat;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Created by Milk on 4/1/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class BPackageManagerService extends IBPackageManagerService.Stub implements ISystemService {
  public static final String TAG = "BPackageManagerService";
  public static BPackageManagerService sService = new BPackageManagerService();
  final Object mInstallLock = new Object();
  private final ComponentResolver mComponentResolver = new ComponentResolver();
  private final Settings mSettings = new Settings(mInstallLock, mComponentResolver);
  private static final BUserManagerService sUserManager = BUserManagerService.get();
  private final List<PackageMonitor> mPackageMonitors = new ArrayList<>();

  final Map<String, BPackageSettings> mPackages = mSettings.mPackages;

  public static BPackageManagerService get() {
    return sService;
  }

  public Object getInstallLock() { return mInstallLock; }

  /** Internal lifecycle check; deleted users are intentionally absent from the user table. */
  public boolean hasUserPackages(int userId) {
    synchronized (mPackages) {
      for (BPackageSettings settings : mPackages.values()) {
        if (settings.userState.containsKey(userId)) return true;
      }
      mSettings.requireCompleteRegistryLP();
      return false;
    }
  }

  public void invalidateUserQueryState(int userId) {
    if (!InstallationQueryStore.allowedUser(userId)) return;
    synchronized (mInstallLock) {
      try {
        InstallationQueryStore.invalidateUser(new File(SandBoxCore.getContext().getApplicationInfo().dataDir), userId);
      } catch (IOException | RuntimeException e) {
        throw new IllegalStateException("cannot invalidate user installation queries", e);
      }
    }
  }

  public BPackageManagerService() {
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
      return installPackageLocked(request, null, false);
    }
  }

  @Override
  public PackageInstallation getPackageInstallation(String packageName, int userId) {
    if (!sUserManager.exists(userId)) return null;
    synchronized (mPackages) {
      BPackageSettings settings = mSettings.lookupLP(packageName);
      return settings == null ? null : settings.getInstallation(userId);
    }
  }

  @Override
  public void setOfficialHookEnabled(String packageName, int userId, boolean enabled) {
    synchronized (mInstallLock) {
      synchronized (mPackages) {
        mSettings.requireReadableLP(packageName);
        BPackageSettings settings = mPackages.get(packageName);
        if (settings == null || !settings.getInstalled(userId)) {
          throw new IllegalArgumentException("package is not installed for user: " + packageName);
        }
        try (InstallationQueryPublisher query = InstallationQueryPublisher.begin(
            new File(SandBoxCore.getContext().getApplicationInfo().dataDir), packageName,
            Collections.singletonList(userId), userId)) {
          if (!settings.persistOfficialHookEnabled(enabled, userId)) {
            throw new IllegalStateException("cannot persist official Hook state for " + packageName);
          }
          query.publish(user -> settings.getInstallation(user));
        }
      }
    }
  }

  @Override
  public void uninstallPackageAsUser(String packageName, int userId) throws RemoteException {
    synchronized (mInstallLock) {
      if (!sUserManager.exists(userId)) return;
      uninstallPackageAsUserLocked(packageName, userId, false);
    }
  }

  /** Caller owns installLock. Unlike the public API, user-table membership is not required. */
  private void uninstallPackageAsUserLocked(String packageName, int userId, boolean deletingUser) {
    boolean removeApp;
    synchronized (mPackages) {
      mSettings.requireReadableLP(packageName);
      BPackageSettings ps = mPackages.get(packageName);
      if (ps == null) return;
      if (deletingUser) {
        if (!ps.userState.containsKey(userId)) return;
      } else {
        if (!ps.getInstalled(userId)) return;
        if (ps.installOption.isFlag(InstallOption.FLAG_XPOSED) && userId != BUserHandle.USER_XPOSED) return;
      }
      try (InstallationQueryPublisher query = InstallationQueryPublisher.begin(
          new File(SandBoxCore.getContext().getApplicationInfo().dataDir), packageName,
          Collections.singletonList(userId), userId)) {
        removeApp = ps.userState.size() <= 1;
        BProcessManagerService.get().killPackageAsUser(packageName, userId);
        int result = BPackageInstallerService.get().uninstallPackageAsUser(ps, removeApp, userId);
        if (result < 0) throw new IllegalStateException("cannot uninstall package for user: " + packageName);
        boolean sourceRemoved = true;
        if (removeApp) {
          sourceRemoved = !BEnvironment.getAppDir(packageName).exists();
          if (deletingUser && !sourceRemoved) throw new IllegalStateException("package source remains after user cleanup: " + packageName);
          mSettings.removePackage(packageName);
          mComponentResolver.removeAllComponents(ps.pkg);
        } else if (!ps.removeUserAndSave(userId, deletingUser)) {
          throw new IllegalStateException("cannot persist package removal for user: " + packageName);
        }
        if (sourceRemoved) query.publish(userId, null);
      }
    }
    onPackageUninstalled(packageName, removeApp, userId);
  }

  @Override
  public void uninstallPackage(String packageName) {
    synchronized (mInstallLock) {
      BPackageSettings ps;
      synchronized (mPackages) {
        mSettings.requireReadableLP(packageName);
        ps = mPackages.get(packageName);
      }
      if (ps == null) return;
      try (InstallationQueryPublisher query = InstallationQueryPublisher.begin(
          new File(SandBoxCore.getContext().getApplicationInfo().dataDir), packageName,
          ps.getUserIds(), BUserHandle.USER_ALL)) {
        List<Integer> removedUsers = new ArrayList<>();
        BProcessManagerService.get().killAllByPackageName(packageName);
        List<Integer> users = ps.getUserIds();
        if (ps.installOption.isFlag(InstallOption.FLAG_XPOSED)) {
          users = new ArrayList<>();
          for (BUserInfo user : sUserManager.getAllUsers()) users.add(user.id);
        }
        for (int user : users) {
          int result = BPackageInstallerService.get().uninstallPackageAsUser(ps, true, user);
          if (result < 0) throw new IllegalStateException("cannot uninstall package for user: " + packageName);
          removedUsers.add(user);
        }
        synchronized (mPackages) {
          mSettings.removePackage(packageName);
          mComponentResolver.removeAllComponents(ps.pkg);
        }
        if (!BEnvironment.getAppDir(packageName).exists()) {
          for (int user : removedUsers) query.publish(user, null);
        }
        for (int user : removedUsers) onPackageUninstalled(packageName, true, user);
      }
    }
  }

  @Override
  public void clearPackage(String packageName, int userId) {
    synchronized (mInstallLock) {
      BPackageSettings ps;
      synchronized (mPackages) {
        mSettings.requireReadableLP(packageName);
        if (!isInstalled(packageName, userId)) return;
        ps = mPackages.get(packageName);
      }
      BProcessManagerService.get().killPackageAsUser(packageName, userId);
      BPackageInstallerService.get().clearPackage(ps, userId);
    }
  }

  @Override
  public void stopPackage(String packageName, int userId) {
    BProcessManagerService.get().killPackageAsUser(packageName, userId);
  }

  @Override
  public void deleteUser(int userId) throws RemoteException {
    throw new SecurityException("Legacy PM user deletion is retired; a committed generation ticket is required");
  }

  /** Java-only entry; deliberately absent from the PM Binder interface. */
  public void cleanupDeletedUser(int userId, long expectedCreateTime) throws RemoteException {
    if (userId < 0 || expectedCreateTime <= 0) throw new SecurityException("A positive user-generation ticket is required");
    if (!Thread.holdsLock(mInstallLock)) throw new IllegalStateException("User cleanup caller must own installLock");
    synchronized (mInstallLock) {
      if (!sUserManager.matchesPendingUserDeletion(userId, expectedCreateTime)) {
        throw new SecurityException("No matching committed user deletion");
      }
      invalidateUserQueryState(userId);
      try {
        final String[] packageNames;
        synchronized (mPackages) {
          mSettings.requireCompleteRegistryLP();
          packageNames = mPackages.keySet().toArray(new String[0]);
        }
        for (String packageName : packageNames) uninstallPackageAsUserLocked(packageName, userId, true);
        synchronized (mPackages) { mSettings.requireCompleteRegistryLP(); }
      } finally { invalidateUserQueryState(userId); }
    }
  }

  @Override
  public boolean isInstalled(String packageName, int userId) {
    if (!sUserManager.exists(userId)) return false;
    synchronized (mPackages) {
      BPackageSettings ps = mSettings.lookupLP(packageName);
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

  /** Binder installer inputs are sources, not authority to replace user state or choose a UID. */
  int installFromInstaller(BPackageSettings source, Integer user) {
    synchronized (mInstallLock) {
      if (source == null || source.pkg == null || source.pkg.packageName == null) return -1;
      PackageInstallRequest request = new PackageInstallRequest(
          user == null ? BUserHandle.USER_ALL : user, source.pkg.baseCodePath, source.installOption)
          .setSplitCodePaths(source.pkg.splitCodePaths);
      if (user != null && source.userState.containsKey(user)) {
        PackageInstallation input = source.getInstallation(user);
        if (input != null) request.setGameProfileRef(input.gameProfileRef)
            .setInstallationOrigin(input.installationOrigin)
            .setInstallSource(input.initiatingPackageName, input.originatingPackageName, input.installingPackageName);
      }
      return installPackageLocked(request, source.pkg.packageName, user == null).success ? 0 : -1;
    }
  }

  private InstallResult installPackageLocked(PackageInstallRequest request, String expected, boolean updateOnly) {
    long startedAt = System.currentTimeMillis();
    InstallResult result = new InstallResult();
    PreparedPackage prepared = null;
    try {
      if (request == null || request.option == null || TextUtils.isEmpty(request.baseCodePath)) {
        return result.installError("invalid package install request");
      }
      int userId = request.userId;
      InstallOption option = request.option;
      if (option.isFlag(InstallOption.FLAG_SYSTEM) == option.isFlag(InstallOption.FLAG_STORAGE)) {
        return result.installError("invalid package source");
      }
      prepared = preparePackage(request);
      File baseApk = prepared.baseApk;

      if (!updateOnly && option.isFlag(InstallOption.FLAG_XPOSED) && userId != BUserHandle.USER_XPOSED) {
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
      if (expected != null && !expected.equals(parsed.packageName)) {
        return result.installError("package source identity changed");
      }
      BPackageSettings previous;
      synchronized (mPackages) {
        mSettings.requireReadableLP(parsed.packageName);
        previous = mPackages.get(parsed.packageName);
        if (updateOnly && previous == null) return result.installError("package is not installed");
        if (previous == null && !Files.notExists(BEnvironment.getAppDir(parsed.packageName).toPath(),
            java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
          return result.installError("existing package directory requires a successful scan");
        }
      }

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
                  isContentUri(request.baseCodePath) ? baseApk.getAbsolutePath() : request.baseCodePath,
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
      BPackageInstallerService installer = BPackageInstallerService.get();
      try (PackageInstallTransaction transaction = installer.prepareInstall(
          settings, previous, updateOnly ? null : request, prepared.stagingDir != null)) {
        if (!updateOnly) {
          if (!sUserManager.exists(userId)) sUserManager.createUser(userId);
          if (installer.prepareUser(settings, userId) != 0) return result.installError("user directory unavailable");
        }
        try (InstallationQueryPublisher query = InstallationQueryPublisher.begin(
            new File(SandBoxCore.getContext().getApplicationInfo().dataDir), parsed.packageName,
            previous == null ? Collections.emptyList() : previous.getUserIds(), userId)) {
          try {
            synchronized (mPackages) { mSettings.publishInstallLP(transaction, settings, previous); }
            if (previous != null) BProcessManagerService.get().killAllByPackageName(parsed.packageName);
            PackageInstallTransaction.recover(parsed.packageName);
            if (updateOnly) {
              for (int user : settings.getUserIds()) {
                if (settings.userState.get(user).installed) onPackageInstalled(parsed.packageName, user);
              }
            } else onPackageInstalled(parsed.packageName, userId);
          } finally {
            synchronized (mPackages) {
              // Failed publication restores old facts. Never turn an aborted add into a removal.
              if (!mSettings.isUnavailableLP(parsed.packageName)) {
                BPackageSettings current = mPackages.get(parsed.packageName);
                if (transaction.isPublished()) {
                  query.publish(user -> current == null ? null : current.getInstallation(user));
                } else if (current != null) {
                  for (int user : current.getUserIds()) query.publish(user, current.getInstallation(user));
                }
              }
            }
          }
        }
      }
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

    File staging = Files.createTempDirectory(BEnvironment.getCacheDir().toPath(), "install-").toFile();
    try {
      File base = materialize(request.baseCodePath, new File(staging, "base.apk"));
      List<File> splits = new ArrayList<>();
      for (int i = 0; i < request.splitCodePaths.size(); i++) {
        splits.add(materialize(request.splitCodePaths.get(i), new File(staging, "split-" + i + ".apk")));
      }
      return new PreparedPackage(staging, staging, base, splits);
    } catch (Exception failure) {
      FileUtils.deleteDir(staging);
      throw failure;
    }
  }

  private File materialize(String source, File target) throws Exception {
    if (isContentUri(source)) {
      try (InputStream input = SandBoxCore.getContext().getContentResolver().openInputStream(Uri.parse(source))) {
        if (input == null || Files.copy(input, target.toPath()) == 0) throw new IOException("empty install URI");
      }
    } else {
      java.nio.file.Path path = new File(source).toPath();
      long size = Files.size(path);
      Files.copy(path, target.toPath());
      if (size == 0 || Files.size(target.toPath()) != size) throw new IOException("incomplete APK input");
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

    static PreparedPackage direct(File baseApk) {
      return new PreparedPackage(null, baseApk, baseApk, Collections.emptyList());
    }

    PreparedPackage(
        File stagingDir,
        File parseTarget,
        File baseApk,
        List<File> splits) {
      this.stagingDir = stagingDir;
      this.parseTarget = parseTarget;
      this.baseApk = baseApk;
      this.allApks = new ArrayList<>();
      this.allApks.add(baseApk);
      this.allApks.addAll(splits);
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
    for (PackageMonitor packageMonitor : new ArrayList<>(mPackageMonitors)) {
      try { packageMonitor.onPackageInstalled(packageName, userId); }
      catch (RuntimeException failure) { Slog.w(TAG, "install monitor failed after commit: " + failure); }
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
  }
}
