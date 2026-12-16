package com.hello.sandbox.runtime;

import android.app.Activity;
import android.util.Log;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.BActivityThread;
import com.hello.sandbox.app.configuration.AppLifecycleCallback;
import com.hello.sandbox.community.CommunityCatalog;
import com.hello.sandbox.entity.pm.PackageInstallation;
import com.hello.sandbox.utils.FileUtils;
import io.github.community.gtp.runtime.GtpRuntimeHostBridge;
import io.github.community.gtp.runtime.GtpTranslationRuntime;
import io.github.community.gtp.runtime.GuestUiTranslation;
import io.github.community.gtp.runtime.TargetInstallationInfo;
import io.github.community.gtp.runtime.TranslationPackData;
import io.github.community.gtp.hook.GameAdapterProfile;
import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.GuestSessionRegistry;
import java.io.File;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/** Non-Root Bcore virtual container adapter delegating to {@link GtpTranslationRuntime}. */
public final class AndroidHookRuntime {
  public static final String TAG = GtpTranslationRuntime.TAG;
  private static final String LEGACY_ART_IMAGE_MIGRATION =
      "gtp-runtime-legacy-pine-onresume-art-image";

  private static final AtomicBoolean LIFECYCLE_REGISTERED = new AtomicBoolean();
  private static volatile GtpRuntimeHostBridge.ActivityLifecycleSink activeSink;

  private static final AppLifecycleCallback LIFECYCLE_CALLBACK =
      new AppLifecycleCallback() {
        @Override public void onActivityResumed(Activity activity) {
          GtpRuntimeHostBridge.ActivityLifecycleSink sink = activeSink;
          if (sink != null) sink.onActivityResumed(activity);
        }

        @Override public void onActivityPaused(Activity activity) {
          GtpRuntimeHostBridge.ActivityLifecycleSink sink = activeSink;
          if (sink != null) sink.onActivityPaused(activity);
        }
      };

  private AndroidHookRuntime() {}

  public static void recoverLegacyResumeArtImage(String packageName, String processName) {
    if (!Objects.equals(packageName, processName)) return;
    File markerDirectory = new File(
        SandBoxCore.getContext().getNoBackupFilesDir(), "gtp-migrations");
    File marker = new File(markerDirectory, LEGACY_ART_IMAGE_MIGRATION);
    if (marker.isFile()) return;
    // ART stores this derived image in the carrier cache before guest IO redirection.
    File legacyImage = new File(SandBoxCore.getContext().getCacheDir(), "oat_primary");
    try {
      int removed = legacyImage.exists() ? FileUtils.deleteDir(legacyImage) : 0;
      if (legacyImage.exists()) {
        Log.e(TAG, "event=LEGACY_ART_IMAGE_RECOVERY_FAILED package=" + packageName
            + " process=" + processName + " path=" + legacyImage);
        return;
      }
      if (!markerDirectory.isDirectory() && !markerDirectory.mkdirs()) {
        Log.e(TAG, "event=LEGACY_ART_IMAGE_RECOVERY_FAILED package=" + packageName
            + " process=" + processName + " reason=marker-directory");
        return;
      }
      if (!marker.createNewFile() && !marker.isFile()) {
        Log.e(TAG, "event=LEGACY_ART_IMAGE_RECOVERY_FAILED package=" + packageName
            + " process=" + processName + " reason=marker-file");
        return;
      }
      Log.i(TAG, "event=LEGACY_ART_IMAGE_RECOVERED package=" + packageName
          + " process=" + processName + " removed=" + removed
          + " migration=" + LEGACY_ART_IMAGE_MIGRATION);
    } catch (Exception error) {
      Log.e(TAG, "event=LEGACY_ART_IMAGE_RECOVERY_FAILED package=" + packageName
          + " process=" + processName + " error=" + error, error);
    }
  }

  /** Called after NativeCore.init and before the guest Application is created. */
  public static synchronized void startIfSupported() {
    GuestSessionRef session = AndroidGuestSessionRuntime.requireSession();
    PackageInstallation installation = SandBoxCore.getBPackageManager()
        .getPackageInstallation(session.packageName(), session.virtualUserId());
    if (installation == null) {
      Log.e(TAG, GtpTranslationRuntime.event("ADAPTER_REJECTED", session,
          "mode=container reason=installation-missing"));
      return;
    }
    if (!installation.officialHookEnabled) {
      Log.i(TAG, GtpTranslationRuntime.event("RUNTIME_DISABLED", session,
          "mode=container reason=installation-switch"));
      return;
    }
    GtpTranslationRuntime.start(new BcoreBridge(session, installation));
  }

  public static synchronized void stop() {
    GtpTranslationRuntime.stop();
  }

  private static final class BcoreBridge implements GtpRuntimeHostBridge {
    private final GuestSessionRef session;
    private final PackageInstallation installation;
    private List<TranslationPackData> packs;

    BcoreBridge(GuestSessionRef session, PackageInstallation installation) {
      this.session = session;
      this.installation = installation;
    }

    @Override public String modeTag() { return "container"; }

    @Override public String moduleApkPath() { return null; }

    @Override public GuestSessionRegistry sessionRegistry() {
      return AndroidGuestSessionRuntime.registry();
    }

    @Override public GuestSessionRef currentSession() { return session; }

    @Override public TargetInstallationInfo targetInstallation() {
      return installation.toTranslationTarget(session.processName());
    }

    @Override public GameAdapterProfile startupProfile() throws Exception {
      packs = CommunityCatalog.get(SandBoxCore.getContext())
          .selectedTranslationPacks(session.virtualUserId(), session.packageName());
      return packs.isEmpty() ? null : packs.get(0).profile;
    }

    @Override public List<TranslationPackData> loadSelectedPacks() { return packs; }

    @Override public boolean isApplicationCreated() {
      return BActivityThread.getApplication() != null;
    }

    @Override public GuestUiTranslation.HostAssetProvider hostAssetProvider() {
      return path -> SandBoxCore.getContext().getAssets().open(path);
    }

    @Override public void registerActivityLifecycle(ActivityLifecycleSink sink) {
      activeSink = sink;
      if (LIFECYCLE_REGISTERED.compareAndSet(false, true)) {
        SandBoxCore.get().addAppLifecycleCallback(LIFECYCLE_CALLBACK);
      }
    }

    @Override public void unregisterActivityLifecycle() {
      activeSink = null;
      if (LIFECYCLE_REGISTERED.compareAndSet(true, false)) {
        SandBoxCore.get().removeAppLifecycleCallback(LIFECYCLE_CALLBACK);
      }
    }
  }
}
