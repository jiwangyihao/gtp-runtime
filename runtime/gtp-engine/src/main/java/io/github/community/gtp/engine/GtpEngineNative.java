package io.github.community.gtp.engine;

import androidx.annotation.Keep;
import java.io.File;

/**
 * Native bridge for the standalone {@code libgtp_engine.so} translation engine.
 *
 * <p>Deliberately decoupled from {@code libsandbox.so} (Bcore container hooks) so that both
 * Non-Root virtual container sessions and Root/Xposed direct-injection sessions share the
 * exact same native engine without pulling container hooks or {@code libc++_shared.so} into
 * target processes.
 */
@Keep
public final class GtpEngineNative {
  private static volatile boolean loaded;

  private GtpEngineNative() {}

  /**
   * Loads {@code libgtp_engine.so} (and its {@code libshadowhook.so} dependency) once per process.
   *
   * @param moduleApkPath optional path to the host/module APK for fallback loading inside Xposed
   *     processes whose ClassLoader search path omits the module's native library directory.
   */
  public static void load(String moduleApkPath) {
    if (loaded) return;
    synchronized (GtpEngineNative.class) {
      if (loaded) return;
      if (moduleApkPath == null) {
        System.loadLibrary("gtp_engine"); // DT_NEEDED resolves ShadowHook in the host namespace.
      } else {
        File parent = new File(moduleApkPath).getParentFile();
        File extracted = new File(parent, "lib/arm64/libgtp_engine.so");
        String prefix = extracted.isFile() ? extracted.getParent() + "/"
            : moduleApkPath + "!/lib/arm64-v8a/";
        // Use the module's own libraries, never a same-named .so in the game's search path.
        // APK-backed libraries must be STORED and page-aligned; never copy to writable executable storage.
        System.load(prefix + "libshadowhook.so");
        System.load(prefix + "libgtp_engine.so");
      }
      loaded = true;
    }
  }

  public static boolean isLoaded() {
    return loaded;
  }

  public static native long engineModuleApiPointer();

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

  public static native void configureIl2CppTextRules(
      String[] sources, String[] targets, String[] ids);

  public static native void configureIl2CppTextAssets(
      String[] sources,
      String[] targets,
      String[] ids,
      boolean[] cellFallback,
      String[] entrySources,
      String[] entryTargets,
      String[] termSources,
      String[] termTargets,
      int[] termTiers,
      boolean[] termWhole);

  public static native void configureIl2CppContextRules(
      String[] sources, String[] targets, String[] ids, String[][] ancestors);

  public static native void configureIl2CppImageOverlays(
      String[][] selectors, int[][] layouts, byte[][] pngs);

  public static native void configureDeclarativeTableHooks(
      String[] ids,
      String[] assemblies,
      String[] namespaces,
      String[] classes,
      String[] methods,
      boolean[] isStatic,
      String[] returnTypes,
      String[][][] paramTypes);

  public static native void configureDeclarativeImageOwners(
      String[] ownerIds,
      String[] ownerAssemblies,
      String[] ownerNamespaces,
      String[] ownerClasses,
      int[] addrKinds,
      String[] addrNames,
      int[] imgKinds,
      String[] imgNames,
      boolean[] imgIsArray,
      int[] methodOwnerIndices,
      String[] methodNames,
      boolean[] methodRemoved,
      String[][] methodReturnTypes,
      String[][][] methodParamTypes);

  public static native void configureDeclarativeComposers(
      String[] ids,
      int[] kinds,
      String[] markers,
      String[][] linePrefixes,
      int[] maxInputUnits,
      int[] maxOutputUnits,
      String[][][] templateInputs,
      String[][][] templateOutputs);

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
}
