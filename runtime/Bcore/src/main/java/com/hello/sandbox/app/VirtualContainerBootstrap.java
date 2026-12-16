package com.hello.sandbox.app;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.configuration.ClientConfiguration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/** Process-local owner of the two Android lifecycle phases of the built-in container. */
public final class VirtualContainerBootstrap {
  private static boolean attached; // Main thread only.
  private static volatile boolean started;

  private VirtualContainerBootstrap() {}

  /** Server/slot processes need the attachment before framework providers are installed. */
  public static void attach(Context base) {
    if (attached) return;
    final String hostPackage = base.getPackageName();
    SandBoxCore.get().doAttachBaseContext(base, new ClientConfiguration() {
      @Override public String getHostPackageName() { return hostPackage; }
      @Override public boolean isEnableDaemonService() { return false; }
      @Override public boolean isEnableLauncherActivity() { return false; }
    });
    attached = true;
  }

  /** Also used by a cold main process when its first *virtual* operation is requested on IO. */
  public static void ensureStarted(Context context) {
    if (started) return;
    if (Looper.myLooper() == Looper.getMainLooper()) {
      startOnMain(context);
      return;
    }
    FutureTask<Void> start = new FutureTask<>(() -> { startOnMain(context); return null; });
    if (!new Handler(Looper.getMainLooper()).post(start)) {
      throw new IllegalStateException("Container main looper is exiting");
    }
    try {
      start.get();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Container initialization interrupted", interrupted);
    } catch (ExecutionException failed) {
      throw new IllegalStateException("Container initialization failed", failed.getCause());
    }
  }

  private static void startOnMain(Context context) {
    if (started) return;
    Application app = (Application) context.getApplicationContext();
    attach(app.getBaseContext());
    SandBoxCore.get().doCreate();
    started = true;
  }
}
