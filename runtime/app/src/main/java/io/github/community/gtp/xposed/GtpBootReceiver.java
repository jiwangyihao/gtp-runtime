package io.github.community.gtp.xposed;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import androidx.annotation.Keep;
import io.github.community.gtp.runtime.GtpPackStore;

/**
 * Re-synchronizes Xposed preferences and re-grants pack URI permissions after device reboot or
 * package replacement (Android clears runtime URI grants across reboots).
 */
@Keep
public final class GtpBootReceiver extends BroadcastReceiver {
  private static final String TAG = "GtpBootReceiver";

  @Override
  public void onReceive(Context context, Intent intent) {
    if (context == null || intent == null) return;
    String action = intent.getAction();
    if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
        && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
      return;
    }
    PendingResult pending = goAsync();
    Context host = context.getApplicationContext();
    new Thread(() -> {
      try {
        GtpPackStore.get(host).syncXposedConfig();
      } catch (Exception failure) {
        Log.w(TAG, "Failed to restore direct-mode grants after " + action, failure);
      } finally {
        pending.finish();
      }
    }, "gtp-boot-grants").start();
  }
}
