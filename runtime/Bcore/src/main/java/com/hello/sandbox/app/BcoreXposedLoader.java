package com.hello.sandbox.app;

import android.content.pm.ApplicationInfo;
import com.hello.sandbox.SandBoxCore;
import dalvik.system.InMemoryDexClassLoader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

/**
 * Lazily loads the isolated {@code assets/bcore/pine-xposed.dex} bridge inside Non-Root Bcore
 * guest processes only when an enabled in-scope legacy Xposed module is actually present.
 *
 * <p>Keeping {@code de.robv.android.xposed.*} out of the host APK's {@code classes*.dex} ensures
 * clean standard Xposed/LSPosed module loading when {@code gtp-runtime} runs in Root/Direct mode.
 */
final class BcoreXposedLoader {
  private static final String ASSET_PATH = "bcore/pine-xposed.dex";
  private static final String PINE_XPOSED_CLASS = "top.canyie.pine.xposed.PineXposed";

  private static volatile boolean initialized;
  private static Method loadModuleMethod;
  private static Method onPackageLoadMethod;

  private BcoreXposedLoader() {}

  private static void ensureLoaded() throws Exception {
    if (initialized) return;
    synchronized (BcoreXposedLoader.class) {
      if (initialized) return;
      byte[] dexBytes;
      try (InputStream input = SandBoxCore.getContext().getAssets().open(ASSET_PATH)) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        int count;
        while ((count = input.read(buf)) != -1) out.write(buf, 0, count);
        dexBytes = out.toByteArray();
      }
      // The real framework may also be present on a rooted host. Legacy callbacks and their
      // API classes must share the same defining loader, not the framework's zygote globals.
      ClassLoader parent = new ClassLoader(BcoreXposedLoader.class.getClassLoader()) {
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
          if (name.startsWith("de.robv.android.xposed.") || name.startsWith("top.canyie.pine.xposed.")
              || name.startsWith("xposed.dummy.") || name.equals("android.app.AndroidAppHelper")
              || name.startsWith("android.content.res.XResources") || name.startsWith("android.content.res.XModuleResources")
              || name.startsWith("android.content.res.XResForwarder")) throw new ClassNotFoundException(name);
          return super.loadClass(name, resolve);
        }
      };
      ClassLoader loader = new InMemoryDexClassLoader(ByteBuffer.wrap(dexBytes).asReadOnlyBuffer(), parent);
      Class<?> pineXposed = loader.loadClass(PINE_XPOSED_CLASS);
      loadModuleMethod = pineXposed.getMethod("loadModule", File.class, String.class);
      onPackageLoadMethod =
          pineXposed.getMethod(
              "onPackageLoad",
              String.class,
              String.class,
              ApplicationInfo.class,
              boolean.class,
              ClassLoader.class);
      initialized = true;
    }
  }

  static int loadModule(File apk, String librarySearchPath) throws Exception {
    ensureLoaded();
    Object result = loadModuleMethod.invoke(null, apk, librarySearchPath);
    return result instanceof Integer ? (Integer) result : 0;
  }

  static void onPackageLoad(
      String packageName,
      String processName,
      ApplicationInfo appInfo,
      boolean isFirstApplication,
      ClassLoader classLoader)
      throws Exception {
    if (!initialized) return;
    onPackageLoadMethod.invoke(
        null, packageName, processName, appInfo, isFirstApplication, classLoader);
  }
}
