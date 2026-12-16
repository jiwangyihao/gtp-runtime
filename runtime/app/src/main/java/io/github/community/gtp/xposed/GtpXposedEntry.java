package io.github.community.gtp.xposed;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import androidx.annotation.Keep;
import io.github.community.gtp.runtime.GtpPackStore;
import io.github.community.gtp.runtime.TranslationPackData;
import io.github.community.gtp.runtime.GtpRuntimeHostBridge;
import io.github.community.gtp.runtime.GtpTranslationRuntime;
import io.github.community.gtp.runtime.GuestUiTranslation;
import io.github.community.gtp.runtime.TargetInstallationInfo;
import com.rosan.installer.BuildConfig;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.IXposedHookZygoteInit;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XC_MethodReplacement;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import io.github.community.gtp.community.TranslationPack;
import io.github.community.gtp.hook.GameAdapterProfile;
import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.GuestSessionRegistry;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Standard Xposed / LSPosed module entry point for GTP Runtime direct-injection mode.
 *
 * <p>Compiled strictly against {@code compileOnly} Xposed APIs (zero {@code de.robv.android.xposed}
 * classes packaged in APK DEX) and delegates directly to the substrate-neutral
 * {@link GtpTranslationRuntime} and standalone {@code libgtp_engine.so} without ever loading Bcore
 * container hooks or {@code libsandbox.so}.
 */
@Keep
public final class GtpXposedEntry implements IXposedHookZygoteInit, IXposedHookLoadPackage {
  private static final String TAG = "GtpXposedEntry";
  private static final String HOST_PACKAGE = BuildConfig.APPLICATION_ID;
  private static final String DEFAULT_AUTHORITY = HOST_PACKAGE + ".packprovider";

  private static volatile String modulePath;

  @Override
  public void initZygote(StartupParam startupParam) {
    if (startupParam != null) {
      modulePath = startupParam.modulePath;
    }
  }

  @Override
  public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
    if (lpparam == null || lpparam.packageName == null) return;
    final String packageName = lpparam.packageName;

    // Self-hook: expose active LSPosed/Xposed status to the host UI and never hook self as a game.
    if (HOST_PACKAGE.equals(packageName)) {
      if (lpparam.processName == null || HOST_PACKAGE.equals(lpparam.processName)) {
        markHostActive(lpparam.classLoader);
      }
      return;
    }

    if (!lpparam.isFirstApplication) return;
    if ("android".equals(packageName) || "com.android.systemui".equals(packageName)) return;
    final String processName =
        lpparam.processName == null || lpparam.processName.isEmpty()
            ? packageName
            : lpparam.processName;
    if (!packageName.equals(processName)) return;

    if (knownUnassigned(packageName)) return;
    final AtomicReference<Application> runtimeStarted = new AtomicReference<>();
    final AtomicBoolean applicationCreated = new AtomicBoolean(false);

    try {
      XposedHelpers.findAndHookMethod(
          Instrumentation.class,
          "callApplicationOnCreate",
          Application.class,
          new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
              if (!param.hasThrowable() && param.args[0] == runtimeStarted.get()) applicationCreated.set(true);
            }
          });
    } catch (Throwable error) {
      Log.w(TAG, "Failed to hook Instrumentation.callApplicationOnCreate: " + error.getMessage());
    }

    try {
      XposedHelpers.findAndHookMethod(
          ContextWrapper.class,
          "attachBaseContext",
          Context.class,
          new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
              Application app = claimApplication(param, packageName, runtimeStarted);
              if (app != null) startTargetRuntime(app, (Context) param.args[0], packageName, processName,
                  applicationCreated);
            }
          });
    } catch (Throwable error) {
      Log.e(TAG, "Failed to hook ContextWrapper.attachBaseContext for " + packageName, error);
    }
  }

  static Application claimApplication(XC_MethodHook.MethodHookParam param, String targetPackage,
      AtomicReference<Application> runtimeStarted) {
    if (!(param.thisObject instanceof Application) || param.hasThrowable()) return null;
    Context base = (Context) param.args[0];
    if (base == null || !targetPackage.equals(base.getPackageName())) return null;
    Application app = (Application) param.thisObject;
    return runtimeStarted.compareAndSet(null, app) ? app : null;
  }

  private static void markHostActive(ClassLoader classLoader) {
    int frameworkVersion = 0;
    try {
      frameworkVersion = XposedBridge.getXposedVersion();
    } catch (Throwable ignored) {
    }
    try {
      Class<?> statusClass =
          XposedHelpers.findClass("io.github.community.gtp.xposed.GtpXposedStatus", classLoader);
      XposedHelpers.callStaticMethod(statusClass, "markActive", frameworkVersion);
      XposedHelpers.findAndHookMethod(
          statusClass, "isActive", XC_MethodReplacement.returnConstant(true));
      XposedHelpers.findAndHookMethod(
          statusClass, "frameworkVersion", XC_MethodReplacement.returnConstant(frameworkVersion));
      Log.i(TAG, "Marked GTP Runtime Xposed status active (api=" + frameworkVersion + ")");
    } catch (Throwable error) {
      Log.w(TAG, "Failed to mark host Xposed status: " + error.getMessage());
    }
  }

  // A readable negative snapshot avoids waking the host. An unreadable snapshot falls back to
  // the UID-checked provider. A positive snapshot is never a capability to use a stale local ZIP.
  private static boolean knownUnassigned(String packageName) {
    try {
      XSharedPreferences prefs = new XSharedPreferences(HOST_PACKAGE, GtpPackStore.XPOSED_PREFS_NAME);
      prefs.reload();
      String raw = prefs.getString(GtpPackStore.XPOSED_PREFS_KEY_ASSIGNMENTS, null);
      if (raw == null) return false;
      JSONObject entry = new JSONObject(raw).optJSONObject(packageName);
      return entry == null || !entry.optBoolean("enabled");
    } catch (Exception unavailable) {
      return false;
    }
  }

  private static JSONObject queryProviderAssignment(Context context) {
    try {
      Uri uri = Uri.parse("content://" + DEFAULT_AUTHORITY + "/assignment");
      Bundle reply =
          context
              .getContentResolver()
              .call(uri, GtpPackProvider.METHOD_GET_ASSIGNMENT, null, null);
      if (reply == null || !reply.getBoolean(GtpPackProvider.KEY_AUTHORIZED, false)) {
        return null;
      }
      String raw = reply.getString(GtpPackProvider.KEY_ASSIGNMENT_JSON, "");
      if (raw == null || raw.isEmpty()) return null;
      JSONObject entry = new JSONObject(raw);
      if (!entry.optBoolean("enabled", false)) return null;
      JSONArray packs = entry.optJSONArray("packs");
      if (packs == null || packs.length() == 0) return null;
      return entry;
    } catch (Throwable error) {
      Log.d(TAG, "GtpPackProvider assignment query failed: " + error.getMessage());
      return null;
    }
  }

  private static void startTargetRuntime(
      Application app,
      Context context,
      String packageName,
      String processName,
      AtomicBoolean applicationCreated) {
    try {
      JSONObject assignment = queryProviderAssignment(context);
      if (assignment == null || !packageName.equals(assignment.getString("packageName"))
          || !DEFAULT_AUTHORITY.equals(assignment.getString("authority"))) {
        Log.i(
            GtpTranslationRuntime.TAG,
            "event=ADAPTER_SKIPPED mode=xposed package="
                + packageName
                + " process="
                + processName
                + " reason=no-enabled-direct-assignment");
        return;
      }
      PackageInfo info =
          context
              .getPackageManager()
              .getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
      TargetInstallationInfo installation =
          TargetInstallationInfo.fromAndroidPackageInfo(info, processName);

      GameAdapterProfile startup = TargetInstallationInfo.declaredProfile(
          assignment.getJSONArray("packs").getJSONObject(0).getJSONObject("target"));
      if (!startup.matchesInstall(packageName, installation.versionCode, installation.versionName,
          installation.signatureSha256)) throw new IllegalArgumentException("Assigned pack target mismatch");

      String resolvedModulePath = modulePath;
      if (resolvedModulePath == null || resolvedModulePath.isEmpty()) {
        try {
          resolvedModulePath =
              context.getPackageManager().getApplicationInfo(HOST_PACKAGE, 0).sourceDir;
        } catch (Throwable ignored) {
        }
      }

      if (resolvedModulePath == null || resolvedModulePath.isEmpty()) {
        throw new IOException("Module APK path unavailable");
      }
      XposedHostBridge bridge =
          new XposedHostBridge(
              app,
              resolvedModulePath,
              installation,
              assignment, startup,
              applicationCreated);
      GtpTranslationRuntime.start(bridge);
    } catch (Throwable error) {
      Log.e(
          GtpTranslationRuntime.TAG,
          "event=ADAPTER_REJECTED mode=xposed package="
              + packageName
              + " process="
              + processName
              + " reason="
              + error,
          error);
    }
  }

  private static List<TranslationPackData> loadVerifiedPacks(
      Context context, JSONObject assignment, TargetInstallationInfo installation) throws Exception {
    File cacheRoot = new File(context.getNoBackupFilesDir(), "gtp-packs");
    if (!cacheRoot.isDirectory() && !cacheRoot.mkdirs()) {
      throw new IOException("Cannot create game-local pack cache directory");
    }
    if (Files.isSymbolicLink(cacheRoot.toPath())) throw new IOException("Refusing linked pack cache");
    JSONArray rows = assignment.getJSONArray("packs");
    List<TranslationPackData> result = new ArrayList<>(rows.length());
    String commonEngine = null;
    String commonSource = null;
    String commonTarget = null;
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      String key = row.getString("key");
      String sha = row.getString("sha256");
      if (!sha.matches("[0-9a-f]{64}")) {
        throw new IllegalArgumentException("Invalid pack digest in assignment");
      }
      TranslationPack pack = openOrSyncCachedPack(context, cacheRoot, sha);
      JSONObject manifest = pack.manifest();
      JSONObject target = manifest.getJSONObject("target");
      GameAdapterProfile profile = installation.matchProfile(target);
      JSONObject languages = manifest.getJSONObject("languages");
      String engine = target.getString("engine");
      String sourceLang = languages.getString("source");
      String targetLang = languages.getString("target");
      if (commonEngine != null
          && (!commonEngine.equals(engine)
              || !commonSource.equals(sourceLang)
              || !commonTarget.equals(targetLang))) {
        throw new IllegalArgumentException("Assigned packs have mismatched engine or language pair");
      }
      commonEngine = engine;
      commonSource = sourceLang;
      commonTarget = targetLang;
      result.add(TranslationPackData.of(key, pack, profile));
    }
    return result;
  }

  private static TranslationPack openOrSyncCachedPack(
      Context context, File cacheRoot, String sha) throws Exception {
    File packDir = new File(cacheRoot, sha);
    File cachedZip = new File(cacheRoot, sha + ".zip");
    if (Files.exists(packDir.toPath(), LinkOption.NOFOLLOW_LINKS)) {
      try {
        return TranslationPack.open(packDir, sha);
      } catch (Exception corrupted) {
        Log.w(TAG, "Cached pack verification failed, re-fetching " + sha + ": " + corrupted.getMessage());
        deleteRecursively(packDir);

      }
    }
    // Interrupted publication can leave a ZIP without its directory. Re-fetch the authorized pin.
    Files.deleteIfExists(cachedZip.toPath());
    Uri packUri = Uri.parse("content://" + DEFAULT_AUTHORITY + "/pack/" + sha);
    File stagingZip = File.createTempFile(".sync-" + sha.substring(0, 8) + "-", ".zip", cacheRoot);
    try {
      ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(packUri, "r");
      if (pfd == null) throw new IOException("Missing authorized pack descriptor: " + sha);
      try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
           FileOutputStream output = new FileOutputStream(stagingZip)) {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        for (int n; (n = input.read(buffer)) != -1;) {
          total += n;
          if (total > TranslationPack.MAX_PACK_BYTES) throw new IOException("Pack stream exceeds limit");
          output.write(buffer, 0, n);
        }
      }
      return TranslationPack.extract(stagingZip, cacheRoot, sha);
    } finally {
      if (stagingZip.exists()) stagingZip.delete();
    }
  }

  private static void deleteRecursively(File file) throws IOException {
    if (Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
      if (!file.setWritable(true, true)) throw new IOException("Cannot clean corrupted cache directory");
      File[] children = file.listFiles();
      if (children == null) throw new IOException("Cannot list corrupted cache directory");
      for (File child : children) deleteRecursively(child);
    }
    Files.deleteIfExists(file.toPath()); // unlink a symlink itself; never chmod/follow its target
  }

  private static final class XposedHostBridge implements GtpRuntimeHostBridge {
    private final Application application;
    private final String apkPath;
    private final TargetInstallationInfo installation;
    private final JSONObject assignment;
    private final GameAdapterProfile startup;
    private final AtomicBoolean appCreated;
    private final GuestSessionRegistry sessionRegistry;
    private final GuestSessionRef session;
    private Application.ActivityLifecycleCallbacks registeredCallbacks;

    XposedHostBridge(
        Application application,
        String apkPath,
        TargetInstallationInfo installation,
        JSONObject assignment, GameAdapterProfile startup,
        AtomicBoolean appCreated) {
      this.application = application;
      this.apkPath = apkPath;
      this.installation = installation;
      this.assignment = assignment;
      this.startup = startup;
      this.appCreated = appCreated;
      this.sessionRegistry = new GuestSessionRegistry();
      this.session =
          sessionRegistry
              .start(installation.userId, installation.packageName, installation.processName)
              .value();
    }

    @Override
    public String modeTag() {
      return "xposed";
    }

    @Override
    public String moduleApkPath() {
      return apkPath;
    }

    @Override
    public GuestSessionRegistry sessionRegistry() {
      return sessionRegistry;
    }

    @Override
    public GuestSessionRef currentSession() {
      return session;
    }

    @Override
    public TargetInstallationInfo targetInstallation() {
      return installation;
    }

    @Override
    public GameAdapterProfile startupProfile() { return startup; }

    @Override
    public List<TranslationPackData> loadSelectedPacks() throws Exception {
      return loadVerifiedPacks(application, assignment, installation);
    }

    @Override
    public boolean isApplicationCreated() {
      return appCreated.get();
    }

    @Override
    public GuestUiTranslation.HostAssetProvider hostAssetProvider() {
      return assetPath -> {
        if (apkPath == null || apkPath.isEmpty()) {
          throw new IOException("Module APK path unavailable for asset " + assetPath);
        }
        try (ZipFile zip = new ZipFile(apkPath)) {
          ZipEntry entry = zip.getEntry("assets/" + assetPath);
          if (entry == null) {
            throw new IOException("Asset not found in module APK: assets/" + assetPath);
          }
          try (InputStream input = zip.getInputStream(entry)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int count;
            while ((count = input.read(buf)) != -1) out.write(buf, 0, count);
            return new ByteArrayInputStream(out.toByteArray());
          }
        }
      };
    }

    @Override
    public synchronized void registerActivityLifecycle(ActivityLifecycleSink sink) {
      unregisterActivityLifecycle();
      if (sink == null || application == null) return;
      registeredCallbacks =
          new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) {}
            @Override public void onActivityStarted(Activity activity) {}
            @Override public void onActivityResumed(Activity activity) {
              appCreated.set(true); // Also covers custom Instrumentation that did not call super.
              sink.onActivityResumed(activity);
            }
            @Override public void onActivityPaused(Activity activity) {
              sink.onActivityPaused(activity);
            }
            @Override public void onActivityStopped(Activity activity) {}
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}
            @Override public void onActivityDestroyed(Activity activity) {}
          };
      application.registerActivityLifecycleCallbacks(registeredCallbacks);
    }

    @Override
    public synchronized void unregisterActivityLifecycle() {
      if (registeredCallbacks != null && application != null) {
        application.unregisterActivityLifecycleCallbacks(registeredCallbacks);
        registeredCallbacks = null;
      }
    }
  }
}
