# JNI registers the bridge by its binary name and signature; external modules use the C ABI entry.
-keep class io.github.community.gtp.engine.GtpEngineNative { *; }
-keep class io.github.community.gtp.engine.EngineModuleApi { public static long pointer(); }
-keepclassmembers,allowoptimization class io.github.community.gtp.runtime.GtpPackStore { public *; }
-keepnames class io.github.community.gtp.runtime.GtpPackStore
