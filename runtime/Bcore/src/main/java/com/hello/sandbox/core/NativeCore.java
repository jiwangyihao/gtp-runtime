package com.hello.sandbox.core;

import androidx.annotation.Keep;
import com.hello.sandbox.utils.compat.DexFileCompat;
import java.io.File;
import java.util.List;


/** Created by Milk on 4/9/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class NativeCore {
  public static final String TAG = "NativeCore";

  static {
    new File("");
    System.loadLibrary("sandbox");
  }

  public static native void init(int apiLevel);

  public static native void enableIO();

  public static native void addIORule(String targetPath, String relocatePath);

  public static native void hideXposed();

  public static native void init_seccomp();
  public static native int installHookRuntimeObserver();

  public static native String[] drainHookRuntimeEvents();

  public static native void resetHookRuntimeObserver();

  public static native String inspectIl2CppAdapter(
      String libraryPath,
      String imageName,
      String namespaceName,
      String className,
      String methodName,
      int parameterCount);

  public static native String readElfBuildId(String libraryPath);
  public static native void captureIl2CppAdapter(String libraryPath);


  public static native String readIl2CppProbeState();

  public static native void uninstallIl2CppProbe();

  public static native String installIl2CppInitObserver(String libraryPath);

  public static native boolean isIl2CppInitialized();

  public static native String readIl2CppInitState();

  public static native void uninstallIl2CppInitObserver();
  public static native void configureIl2CppTextRules(String[] sources, String[] targets, String[] ids);

  public static native String installIl2CppTextHook(
      String libraryPath,
      String imageName,
      String namespaceName,
      String className,
      String methodName,
      int parameterCount);

  public static native String[] drainIl2CppTextEvents();

  public static native String readIl2CppTextHookState();

  public static native void uninstallIl2CppTextHook();

  public static void dumpDex(ClassLoader classLoader, String packageName) {
    List<Long> cookies = DexFileCompat.getCookies(classLoader);
    for (Long cookie : cookies) {
      if (cookie == 0) continue;
      //            File file = new File(SandBoxCore.get().getDexDumpDir(), packageName);
      //            FileUtils.mkdirs(file);
      //            dumpDex(cookie, file.getAbsolutePath());
    }
  }


  @Keep
  public static String redirectPath(String path) {
    return IOCore.get().redirectPath(path);
  }

  @Keep
  public static File redirectPath(File path) {
    return IOCore.get().redirectPath(path);
  }
}
