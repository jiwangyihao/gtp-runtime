# 外部 Xposed 模块按这些公开类名和成员签名编译；release shrink 不得重命名其二进制接口。
-keep class de.robv.android.xposed.** { *; }
