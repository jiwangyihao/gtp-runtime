# Pine 通过 JNI_OnLoad 的 RegisterNatives 动态绑定 native 方法，并按固定类名反射加载 bridge。
-keep class top.canyie.pine.Pine { *; }
-keep class top.canyie.pine.Ruler { *; }
-keep class top.canyie.pine.Ruler$I { *; }
-keep class top.canyie.pine.entry.** { *; }
-keep class * {
    native <methods>;
}