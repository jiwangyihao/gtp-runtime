package io.github.community.gtp.hookprobe;

/**
 * JNI seam for the native linker observer. Linker callbacks only write fixed native slots;
 * Java drains those slots later from the watcher thread.
 */
final class NativeLinkerProbe {
    static {
        System.loadLibrary("gtp_linker_probe");
    }

    private NativeLinkerProbe() {}

    static int install() {
        return nativeInstall();
    }

    static String version() {
        String version = nativeVersion();
        return version == null ? "unknown" : version;
    }

    static String[] drainEvents() {
        return nativeDrainEvents();
    }

    private static native int nativeInstall();

    private static native String nativeVersion();

    private static native String[] nativeDrainEvents();
}
