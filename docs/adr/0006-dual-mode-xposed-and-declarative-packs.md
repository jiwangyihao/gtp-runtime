---
status: accepted
---

# 双模式运行时（Root/LSPosed 直连 + 免 Root 虚拟容器）与纯数据声明式翻译包

## 背景

ADR 0005 将游戏翻译拆分为独立翻译包，但留下了两个结构性痛点：

1. **单包无法自洽**：凡涉及数据表解密拦截、按资源地址归属的 Unity `Image` 覆盖、或结构化动态拼接句式，都必须额外分发并维护一款针对特定游戏的伴生 Xposed 模块 APK（含 Java + C++/JNI）。用户必须分别安装翻译包 ZIP 与模块 APK、打开模块总开关、再单独配置模块作用域。
2. **仅支持免 Root 虚拟容器**：`gtp-runtime` 仅能在 Bcore 虚拟空间中运行游戏，无法直接以标准 Xposed / LSPosed 模块形式挂载到宿主机原版游戏进程中，导致有 Root 设备的用户仍需导入整包 APK 并承受虚拟容器的性能与账号/Play 生态摩擦；同时 `Bcore` 强编译打包 `pine-xposed`（导致 APK 中出现 `de.robv.android.xposed.*` 类碰撞）且把 `Gtp*` 翻译引擎直接编译进 `libsandbox.so`（依赖 Bcore 与 `libc++_shared.so`），无法被外部 LSPosed 宿主安全加载。

## 决策

1. **纯数据声明式 `engineHooks` 取代每游戏伴生模块 APK。**
   翻译包清单 `pack.json`（`gtp.translation-pack/v1`）新增可选顶级字段 `engineHooks`，以纯 JSON 数据声明三类通用 IL2CPP 引擎原语（零可执行代码，仍满足 `TranslationPack` 严苛纯数据约束，核心引擎零硬编码游戏信息）：
   - `tableHooks`：声明目标 IL2CPP 汇编/命名空间/类/方法、静态标志、返回类型与参数类型签名；命中后把解密明文交由引擎内置 TSV/文本表翻译器处理。
   - `imageOwners`：声明资源宿主类、资源地址获取方式（字段或零参 getter）、`UnityEngine.UI.Image`（数组或单实例）获取方式及触发/移除方法集合；由引擎内置多宿主契约统一驱动 `GtpIl2CppImageOverlay`。
   - `textComposers`：声明受控的高性能 UTF-16 文本合成器原语（`markerDigitsSuffix`、`segmentedTemplate`、`multilineLinePrefix`），在热路径上零堆分配并与传统合成器保持逐码元一致。

   核心 native 侧通过编译期 W^X 安全 ShadowHook 跳板槽（每槽独立原子计数器以防 ICF 折叠、重复 `method_pointer` 拒绝、失败全量原子回滚）承载所有声明式 Hook，同时保留既有 `gtp_engine_module_api_v1` C ABI 供高阶自定义模块向后兼容。

2. **Native 引擎拆分：`libgtp_engine.so` 与 `libsandbox.so` 解耦。**
   - `runtime/gtp-engine/` 独立编译 `libgtp_engine.so`，仅包含 `GtpEngineJni.cpp` 与 `Hook/Gtp*.cpp`，使用 `-DANDROID_STL=c++_static` 静态链接 C++ 运行时，仅显式链接 `log` 与 `shadowhook`（此外存在 Android 系统运行库依赖），**零 `libc++_shared.so` 依赖、零 Bcore 容器 Hook 符号**，由 `@Keep GtpEngineNative` 统一加载与桥接。
   - `libsandbox.so` 仅保留 Bcore 虚拟容器 Hook，仅在免 Root 虚拟环境模式下由 `NativeCore` 加载。

3. **PineXposed DEX 隔离与 `extractNativeLibs="false"` 兼容。**
   - 从 `Bcore` 主编译依赖中移除 `:Bcore:pine-xposed` 与 `:Bcore:pine-xposed-res`，改为构建期通过 SDK `d8` 打包为 `assets/bcore/pine-xposed.dex`，仅在免 Root 虚拟环境确实存在已启用且命中作用域的旧版用户模块时，由 `BcoreXposedLoader` 通过 `InMemoryDexClassLoader` 懒加载。
   - APK 主 `classes*.dex` 中**零 `de.robv.android.xposed.*` 类**，彻底消除与 LSPosed 宿主类加载器的冲突。
   - `ElfLibraryInspector`、`InstalledEngineArtifacts` 与 `GtpIl2CppInitObserver` 统一支持已解压 `.so` 与 `apkPath!/lib/arm64-v8a/lib*.so`（`extractNativeLibs="false"` / Split APK 未解压 `STORED` 库）。

4. **双模式共享同一底衬无关翻译内核。**
   `:Bcore` 和 `:app` 并列依赖 `:gtp-engine`；引擎不反向引用容器。宿主主进程由第一次虚拟空间操作启动容器，直连和开机供包不启动容器。抽取 `TargetInstallationInfo`、`GtpRuntimeHostBridge`、`GtpTranslationRuntime` 与 `GuestUiTranslation.HostAssetProvider`：
   - **免 Root 虚拟环境模式**：`AndroidHookRuntime` 作为薄适配器对接 `BActivityThread`、`CommunityCatalog` 与虚拟包管理。
   - **Root / LSPosed 直连模式**：`GtpXposedEntry`（经 `assets/xposed_init` 与 `AndroidManifest.xml` 中 `xposedmodule=true` / `xposedminversion=93` 注册，**不声明 `xposedscope`**，零游戏硬编码）在目标进程的 `ContextWrapper.attachBaseContext` 返回后，仅对首次成功绑定目标包的 `Application`直接启动 `GtpTranslationRuntime` 并加载 `libgtp_engine.so`，不触碰任何 Bcore 类或 `libsandbox.so`。

5. **Android 16 SELinux 安全三层跨进程数据通道。**
   - **Layer 1（快速配置读取）**：宿主在 `GtpPackStore.syncXposedConfig()` 中将启用的 `directAssignments` 写入 `gtp_xposed_config_v1`（`MODE_WORLD_READABLE` 由 LSPosed New XSharedPreferences 托管，未激活时自动降级 `MODE_PRIVATE`），并调用 `grantUriPermission` 赋予目标游戏对指定 `/pack/<sha256>` 与 `/assignment` URI 的最小权限读取及包可见性。
   - **Layer 2（主进程 UID 校验 `GtpPackProvider`）**：`GtpPackProvider` 运行在宿主主进程，严格依据 `Binder.getCallingUid()` 反查调用方包名并核对已启用的 `directAssignments`，共享偏好仅作未启用目标的快速过滤；即使本地已有缓存，仍经 `call("getAssignment")` 取得当前授权。`openFile()` 只返回同一描述符复核过摘要的只读 ZIP，拒绝跨用户及歧义 UID；`GtpBootReceiver` 在系统重启或应用更新后自动重新同步配置与 URI 授权。
   - **Layer 3（游戏私有本地验签缓存）**：`GtpXposedEntry` 将翻译包 ZIP 同步到目标游戏的 `<noBackupFilesDir>/gtp-packs/<sha256>`，并通过 `TranslationPack.extract/open` 执行全包 SHA-256 与全成员摘要密码学校验后再加载。

6. **双模式宿主界面与配置协议向后兼容。**
   - `CommunityProtocol` 的 `gtp.community-configuration/v2` 新增可选 `directAssignments` 字段（保留备份/恢复、去重校验及 `removeArtifactPin` 引用保护，对未启用直连模式的旧配置保持完全兼容）。
   - `GtpXposedStatus` 提供不可被 R8 常量折叠的自 Hook 激活探针；宿主 UI（同步支持 Miuix 与 Material 3）提供双模式切换器、LSPosed 激活状态卡、宿主机直连游戏配置与一键同步启动入口，并在制品详情/安装预览中完整展示 `engineHooks` 声明。

## 后果

- **一包直用**：目标游戏翻译只需分发单个经过 SHA-256 验签的纯数据翻译包 ZIP，在免 Root 虚拟环境模式与 Root / LSPosed 直连模式下完全通用，无需再分发或维护伴生模块 APK。
- **双模式零冲突、零污染**：单个 `gtp-runtime` APK 同时服务免 Root 与 Root 用户；Root 直连模式不加载 Bcore / `libsandbox.so` / `libc++_shared.so`，主 DEX 零 Xposed API 冲突。
- **兼容性与迁移节奏**：保留 `gtp_engine_module_api_v1` 与旧模块加载路径（延迟至按需加载 `assets/bcore/pine-xposed.dex`），样板旧模块源码和依赖说明已归档，不是统一包的安装前提。
