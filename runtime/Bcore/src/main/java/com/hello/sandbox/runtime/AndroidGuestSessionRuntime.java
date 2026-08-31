package com.hello.sandbox.runtime;

import com.hello.sandbox.app.BActivityThread;
import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.GuestSessionRegistry;

/** Single Android-side owner of the active guest session shared by Provider and Hook runtimes. */
public final class AndroidGuestSessionRuntime {
  private static final GuestSessionRegistry REGISTRY = new GuestSessionRegistry();
  private static GuestSessionRef current;

  private AndroidGuestSessionRuntime() {}

  public static synchronized GuestSessionRegistry registry() {
    return REGISTRY;
  }

  public static synchronized GuestSessionRef requireSession() {
    String packageName = BActivityThread.getAppPackageName();
    String processName = BActivityThread.getAppProcessName();
    if (packageName == null || processName == null || BActivityThread.getAppConfig() == null) {
      throw new IllegalStateException("guest process is not initialized");
    }
    long generation = BActivityThread.getAppConfig().processGeneration;
    if (current == null
        || !REGISTRY.isActive(current)
        || !packageName.equals(current.packageName())
        || !processName.equals(current.processName())
        || generation != current.processGeneration()) {
      current =
          REGISTRY
              .startWithGeneration(
                  BActivityThread.getUserId(), packageName, processName, generation)
              .value();
      if (current == null) {
        throw new IllegalStateException("cannot create guest session generation=" + generation);
      }
    }
    return current;
  }

  public static synchronized GuestSessionRef currentSession() {
    return current;
  }

  public static synchronized void clear(GuestSessionRef expected) {
    if (expected == null || expected.equals(current)) {
      current = null;
    }
  }
}
