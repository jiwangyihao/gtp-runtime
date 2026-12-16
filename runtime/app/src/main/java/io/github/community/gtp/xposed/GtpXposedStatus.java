package io.github.community.gtp.xposed;

import androidx.annotation.Keep;

/**
 * Self-hooked activation probe read by the host UI to detect whether GTP Runtime is active in an
 * Xposed/LSPosed framework.
 *
 * <p>Methods read mutable volatile state also writable through {@link #markActive(int)} so R8
 * cannot constant-fold {@link #isActive()} or {@link #frameworkVersion()}.
 */
@Keep
public final class GtpXposedStatus {
  private static volatile boolean active;
  private static volatile int version;

  private GtpXposedStatus() {}

  @Keep
  public static boolean isActive() {
    return active;
  }

  @Keep
  public static int frameworkVersion() {
    return version;
  }

  @Keep
  public static void markActive(int frameworkVersion) {
    version = frameworkVersion;
    active = true;
  }
}
