// IBPackageManagerService.aidl
package com.hello.sandbox.core.system.pm;

// Declare any non-default types here with import statements
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.ActivityInfo;
import android.content.pm.ProviderInfo;
import android.content.Intent;
import android.content.ComponentName;
import java.util.List;
import com.hello.sandbox.entity.pm.InstallResult;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.entity.pm.InstalledPackage;

import com.hello.sandbox.entity.pm.PackageInstallRequest;
import com.hello.sandbox.entity.pm.PackageInstallation;

interface IBPackageManagerService {
    ResolveInfo resolveService(in Intent intent, int flags, String resolvedType, int userId);
    ResolveInfo resolveActivity(in Intent intent, int flags, String resolvedType, int userId);
    ProviderInfo resolveContentProvider(String authority, int flag, int userId);
    ResolveInfo resolveIntent(in Intent intent, String resolvedType, int flags, int userId);

    ApplicationInfo getApplicationInfo(String packageName, int flags, int userId);
    PackageInfo getPackageInfo(String packageName, int flags, int userId);
    ServiceInfo getServiceInfo(in ComponentName component, int flags, int userId);
    ActivityInfo getReceiverInfo(in ComponentName componentName, int flags, int userId);
    ActivityInfo getActivityInfo(in ComponentName component, int flags, int userId);
    ProviderInfo getProviderInfo(in ComponentName component, int flags, int userId);
    List<ApplicationInfo> getInstalledApplications(int flags, int userId);
    List<PackageInfo> getInstalledPackages(int flags, int userId);

    List<ResolveInfo> queryIntentActivities(in Intent intent, int flags, String resolvedType, int userId);
    List<ResolveInfo> queryBroadcastReceivers(in Intent intent, int flags, String resolvedType, int userId);
    List<ResolveInfo> queryIntentServices(in Intent intent, int flags, int userId);
    List<ProviderInfo> queryContentProviders(String processName, int uid, int flags, int userId);

    InstallResult installPackage(in PackageInstallRequest request);
    PackageInstallation getPackageInstallation(String packageName, int userId);
    void setOfficialHookEnabled(String packageName, int userId, boolean enabled);
    void uninstallPackageAsUser(String packageName, int userId);
    void uninstallPackage(String packageName);
    void clearPackage(String packageName, int userId);
    void stopPackage(String packageName, int userId);
    // Reserved legacy transaction: always rejected. Authorized cleanup is Java-only and generation-bound.
    void deleteUser(int userId);

    boolean isInstalled(String packageName, int userId);
    List<InstalledPackage> getInstalledPackagesAsUser(int userId);
    String[] getPackagesForUid(int uid, int userId);
}
