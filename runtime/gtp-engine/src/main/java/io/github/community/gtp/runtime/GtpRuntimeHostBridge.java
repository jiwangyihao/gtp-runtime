package io.github.community.gtp.runtime;

import android.app.Activity;
import io.github.community.gtp.hook.GameAdapterProfile;
import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.GuestSessionRegistry;
import java.util.List;

/**
 * Substrate-neutral host bridge implemented by both the Non-Root Bcore virtual container adapter
 * and the Root/LSPosed standard Xposed entry.
 */
public interface GtpRuntimeHostBridge {

  interface ActivityLifecycleSink {
    void onActivityResumed(Activity activity);
    void onActivityPaused(Activity activity);
  }

  /** Diagnostic mode label ({@code "container"} or {@code "xposed"}). */
  String modeTag();

  /** Optional APK path of the GTP module for native library fallback loading. */
  String moduleApkPath();

  /** Session registry owning the active {@link GuestSessionRef}. */
  GuestSessionRegistry sessionRegistry();

  /** Active session reference for this process launch. */
  GuestSessionRef currentSession();

  /** Installed APK/signature/native-dir metadata of the running target game. */
  TargetInstallationInfo targetInstallation() throws Exception;

  /** Pin/profile for the early installed-engine gate, or null when translation is disabled. */
  GameAdapterProfile startupProfile() throws Exception;

  /** Ordered, cryptographically verified translation packs assigned to the target game. */
  List<TranslationPackData> loadSelectedPacks() throws Exception;

  /** Returns {@code true} once the target game's {@link android.app.Application} is created. */
  boolean isApplicationCreated();

  /** Supplies host-packaged static assets such as {@code translation/guest-ui.js}. */
  GuestUiTranslation.HostAssetProvider hostAssetProvider();

  /** Registers an Activity resume/pause sink for active poll budgeting and UI overlay hooks. */
  void registerActivityLifecycle(ActivityLifecycleSink sink);

  /** Unregisters any previously registered Activity lifecycle sink. */
  void unregisterActivityLifecycle();
}
