# GTP Runtime（Android 宿主与通用引擎）

GTP Runtime 面向 Android 16（API 36）、`arm64-v8a`。安装、升级和游戏内效果见[用户指南](../README.md)。

## 运行方式与引擎边界

- **免 Root 虚拟环境**：`Bcore` 管理虚拟空间、原版游戏的 base / split APK 与进程生命周期。翻译包按空间和游戏选择。
- **Root / Xposed 直连**：GTP Runtime 本身是 Xposed 模块。LSPosed 将它加载到指定的原版游戏进程，不经虚拟容器。宿主通过 Provider 核对调用方 UID 和已启用的游戏配置，再提供只读译包。
- **共用引擎**：`:gtp-engine` 提供 Unity IL2CPP / TextMeshPro 文本拦截、字体回退、表格翻译、图片替换、格式与上下文规则及 WebView 翻译。游戏相关规则由纯数据 ZIP 声明，不编入 APK。进程内代码扩展与游戏共享进程和 UID，模块作用域不提供安全隔离。

## 本地构建

### 环境要求

| 组件 | 版本 / 说明 |
| --- | --- |
| JDK | 完整 JDK 21 或 22，`JAVA_HOME` 指向包含 `javac` 的 JDK |
| Gradle | 使用仓库自带的 Wrapper（Gradle `9.7.1`，AGP `9.4.1`，Kotlin `2.4.20`） |
| Android SDK | `platforms;android-36`、`platforms;android-37`、`build-tools;36.1.0`；应用使用 `compileSdk` 37，`minSdk` 和 `targetSdk` 均为 36 |
| 原生工具链 | NDK `29.0.13846066`、CMake `3.22.1`，可通过 SDK Manager 安装 |

首次构建时，`prepareEmbeddedMicrogAssets` 任务会按 [app/build.gradle](app/build.gradle) 中锁定的上游地址与 SHA-256 下载并校验 microG 组件缓存（仅用于容器内可选 GMS 支持，与翻译包无关）。

### 编译与安装

在仓库根目录执行：

```sh
cd runtime
# 构建 arm64-v8a 调试版
bash gradlew :app:assembleSandBox64Debug

# 可选：通过已授权的 ADB 连接安装调试版
bash gradlew :app:installSandBox64Debug
```

Windows 请在 `runtime` 目录下使用 `gradlew.bat`。如果 Shell 脚本的换行符不兼容，可直接调用 Wrapper：

```sh
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain :app:assembleSandBox64Debug
```

运行 `bash gradlew :app:assembleSandBox64Release` 可构建未签名的发布版。应用包名为 `top.jwyihao.gtp.runtime`，调试版使用本机调试证书。签名不同不能覆盖安装；请在独立测试环境中调试，避免影响已有安装和虚拟空间数据。

## 不启动容器的安装查询

从启动器打开独立的「安装只读查询」，手动填写虚拟空间 ID 和完整包名后点击「只读查询」。此入口不进入游戏库、不启动容器，不读取游戏数据、共享安装注册表或翻译包配置；空间 2、负数和超出虚拟 UID 范围的 ID 会在访问记录前拒绝。它与正常游戏库入口互不替代。

返回 `installed` 表示该 tuple 存在正常事务提交的隔离安装记录，包含版本、签名摘要、虚拟 UID、官方 Hook 开关和 generation；仅成功持久化的卸载可返回 `not_installed`。没有隔离记录的旧安装、损坏记录或未提交且写者已退出的事务返回 `unknown`，活跃事务或两次观察版本变化返回 `busy`，均不能解释为未安装。活性由独立写代次的内核租约判断，不靠文件时间或等待时长；读者不持主事务写锁，也不恢复或清理文件。空间删除/重建会使旧代次记录失效。查询不扫描旧共享数据、不自动回填；后续正常安装/升级或开关事务才会维护记录。结果不证明游戏运行、译包加载、许可证或 Integrity。

## 调试翻译加载

1. 在「扩展 → 在线译包」下载安装，或导入本地 ZIP。在游戏详情保存「翻译包选择与顺序」并开启对应模式的翻译。保存和启动时都会检查目标包名、签名、版本、可选的构建标识及引擎兼容性。
2. 虚拟环境中，在同一空间停止并重新启动游戏。直连时，LSPosed 作用域只勾选目标游戏，点「立即同步 Xposed 配置」，强行停止原版游戏后重新启动。无需为检查激活标记扩大作用域。
3. 核对游戏内的目标文字或图片。宿主的模块激活标记不能证明游戏已加载译包。可在「设置」中导出诊断，提交前移除个人信息。

## 目录结构

| 模块 | 说明 |
| --- | --- |
| `app/` | Android 宿主 UI、游戏库、虚拟空间、扩展与翻译包管理 |
| `gtp-engine/` | 两种入口共同依赖的 Android 库，拥有 `libgtp_engine.so`、翻译运行时、WebView 资产和摘要寻址包存储；不依赖容器 |
| `Bcore/` | 应用级虚拟容器与虚拟 PM、生命周期、显式用户模块适配；不包含通用翻译引擎源码 |
| `engine-api/` | 供游戏专属原生扩展使用的版本化 C ABI 头文件 |
| `translation-core/` | 通用翻译规则编译器、TextAsset 解码器、翻译包打包与校验工具 |
| `community-core/` | 社区索引解析、翻译包元数据与签名/版本校验 |
| `hook-runtime-core/` | Hook 会话生命周期、引擎约束与加载状态契约 |
| `provider-lease-core/` | 外部扩展/提供者租约契约 |
| `d1-fixture-target/`、`d1-fixture-peer/`、`d1-harness/` | 不依赖真实游戏的容器与 Hook 集成测试应用 |

## 运行测试

在 `runtime` 目录下运行应用、引擎与核心模块的 JVM 单元测试。第一行覆盖在线选源、版本识别、下载取消、完整性校验和双模式选包：

```sh
bash gradlew :app:testSandBox64DebugUnitTest :gtp-engine:testDebugUnitTest :community-core:test
bash gradlew :translation-core:test :hook-runtime-core:test :provider-lease-core:test
```

安装查询的隔离读写、真实 PM/Settings 持久化与旧 Binder 删除事务回归可独立离线运行（JDK 21、Android SDK、所列依赖与 Robolectric API 34 镜像须已在本地缓存）：

```sh
python3 Bcore/tests/run_query_transactions.py
```

尚未合并用户表改动时，使用 `--user-source-root <实际用户表源码根目录>` 在临时目录组合依赖；驱动记录所用生产源码摘要，不用 PM/Settings 替身。测试仅生成空数据的本地签名夹具，不连接设备。

如需构建容器集成测试夹具：

```sh
bash gradlew :d1-fixture-target:assembleDebug :d1-fixture-peer:assembleDebug :d1-harness:assembleDebug
```

## 相关文档与归属

- [运行时与翻译包边界](../docs/adr/0005-game-translation-packs.md) · [双模式与声明式翻译包](../docs/adr/0006-dual-mode-xposed-and-declarative-packs.md)
- [翻译包格式](../docs/translation-pack-format.md) · [引擎模块 C ABI](../docs/engine-module-api.md)
- 运行时源码与 APK 采用 [GPL-3.0-only](../LICENSE)。第三方组件的来源和许可见 [NOTICE](NOTICE)。
