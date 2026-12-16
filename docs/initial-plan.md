# 初步方案：Stage 0 决策结论与三条开发轨道

## Stage 0 定位

Stage 0 是正式开发前的**决策性验证**，不是要求所有产品机制在开发前通过。它应以最小、可替代实验回答：路线是否存在根本障碍、哪些实现材料应淘汰、必须重写哪些契约，以及预期开发难度是否值得承担。

容器化是产品约束，长期目标是可持续扩展的**受支持游戏目录**。产品容器从第一版起必须支持多个游戏共存安装：Virtual Package Manager、安装注册表、虚拟 UID、隔离数据目录、组件路由、process slot 和 Game Profile 均按 `(virtualUserId, packageName)` 设计。首轮运行验收只使用固定版本的 `jp.gree_ent.mushoku`，不要求第二款游戏运行或多个游戏并发运行；这限制验收样本，不限制产品架构。

当前决策：

- **身份/GMS 机制：通过数 0/2。** 0A 未执行；0B 未建立服务连接，也未取得未修改 microG 服务端的 Binder caller 身份。该结果否决旧 VirtualApp/AAR 基座，不否决商业产品同构的应用级多游戏容器路线。
- **Hook 轨前置验证 2/2 通过。** Root + LSPosed H0/H1 只证明目标作用域、loader、Unity/IL2CPP 库映射和同 PID 恢复机制；它不能抵扣身份/GMS 闸门。
- **installer attribution 局部机制通过。** 它控制该版本 PAIRIP 初始分支，但不等于 Play ownership、许可、GMS 身份或 Integrity。
- **容器架构与母体决策：**应用级多游戏 VirtualApp 拓扑仍是产品路线：多包安装注册表、virtual system server/provider/daemon、proxy 组件、可复用 process slot 池、路径重定向和 guest 内 native loader。**P5 已选择 C（`Monster-GM/sandbox@0a4d3d4`）作为 GPL-3.0 受控 fork 的开发起点；A/B 保留为 donor/reference。**选择来自 C 在 Runtime Identity Projection、GMS/Provider/Service、Pine-Xposed 和 API36 改造边界上的现有证据优势，不表示其完整声明矩阵、无职可玩或产品能力已通过。
- **首轮验收决策：**只把无职转生导入、分配一个槽位并运行到 Unity 可操作画面；不提前验收第二款游戏、多游戏并发或完整 capability 矩阵。

Stage 0 决策包因此足以启动多游戏容器的无职首轮切片，但身份/GMS 完整链、容器稳定性、真实进程内文本和中文呈现仍未通过；生产能力声明继续冻结。

### Stage 0 决策覆盖

| 决策问题 | 现有证据 | 决策状态 |
| --- | --- | --- |
| 是否坚持容器化 | 产品目标与成熟商业产品使用事实 | **已决：必须坚持** |
| 容器是否从第一版支持多游戏共存安装 | 三款商业产品均提供多游戏容器体验；竞品材料显示虚拟包、路径和 slot 形态 | **已决：安装模型必须多包化** |
| 是否直接修补旧 VirtualApp/AAR | 0A 拓扑不可构造、0B Provider UID mismatch、损坏 Hook 栈与旧实现债务 | **已决：否决主线** |
| 是否直接选现成 BlackBox/NewBlackbox 母体 | C、B、A 固定提交的文档声明、源码入口、有限运行证据和许可证差异；项目明确采用 GPLv3 纯开源路线 | **已决：以 C 固定提交建立受控 GPL-3.0 fork；A/B 保留为 donor/reference** |
| Hook/loader 方向是否值得开发 | guest native load E2；Root + LSPosed H0/H1 E3 | **已决：并行开发窄接口** |
| 首轮运行验收对象 | 裸机 P01 已观察目标战斗；用户已报告三款商业产品可玩 | **已决：产品阶段只验收无职，不缩减容器安装架构** |
| 长期容器拓扑 | 三款商业产品共同的应用级 VirtualApp 形态 | **已决：作为主路线；不以系统级 cell 作为并列主路线** |

C、A、B 的候选阶段证据均已冻结；C 现为开发起点，A/B 继续作为对照与 donor。B 已在 POSIX 环境完成原样多 ABI 构建和有限 API36/arm64 clone/run，A 也有有限 API36/arm64 原样构建与 clone/run；这些结果都不等于完整声明矩阵、GMS/许可证成功或产品支持。

固定无职在候选阶段始终是 `target-game-observation`：只要无需修改候选或新增 GTP 产品代码就尽量导入、启动并保存停点。无职成功可增加窄目标适配证据；无职失败、候选未声明支持该版本或目标 Android 超出声明范围，均不得单独阻断候选或记为 `原样能力失败`。

## 容器代码母体候选、开发前验证与开发后验收

P1–P5 的历史候选证据继续按共同 P1/P4/P5 与候选专属 P2/P3 保存。P5 选择 C 后不得回写或美化历史状态；固定上游原样、历史 P4-C 差分和后续 GTP 产品改动必须保持分层。

验证优先级仍为 C → B → A，但这只是资源排序，不是 C 的专属胜出闸门，也不允许用一个候选的结果抵扣另一个候选。


### 方案 A：Loban Xposed-first

- 固定对象：`Lobanokivan11/NewBlackbox`，HEAD `2e4cb8f545ac63670c46d1f1aa1fa334ce672e32`。
- 文档声明：README/release notes 覆盖 clone/run、多实例、无 Root、多 ABI、device spoof、fake location 与 VPN；release notes 同时称已移除 Xposed manager/UI。
- 源码入口：固定树仍有 `USER_XPOSED`、`XposedInit.loadModule/onPackageLoad`、`installXPModule`、legacy Xposed API，以及 Dobby/LSPlant 链接；当前 `xposed.cpp` 可见行为主要是为 `XposedBridge.hook0` 执行 `RegisterNatives`，不能据此推定实际 Hook backend。
- 有限实证：JDK 22 下未修改源码生成 Debug/Release 多 ABI APK；API 36/arm64 普通 fixture 的 Activity、Provider、bound Service 与 User 0/User 1 初步状态分离可达。No Root、声明 Android/ABI 完整矩阵、device/location/VPN 均未闭合；模块加载回调可达但 `hookTarget()` 未改变，Xposed 记 `声明矛盾`。详见后文 A 补充与 [`experiments/a-p1-p2-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/a-p1-p2-followup-evidence-20260821.json)。
- **适用方向：**作为 Xposed 加载链、未闭合 native backend 和 Apache-2.0 引入边界的对照材料；仍不是已选母体。

### 方案 B：Mametchi/ALEX 现代容器-first + 独立 Hook 接入

- 固定对象：优先 `NewBlackboxProjectMametchi/NewBlackbox`，HEAD `0be843c0e44a6a26bd1f4c4cde6512e259e14dfc`；`ALEX5402/NewBlackbox` HEAD `89b59836c66f173756a4ae258cf379a957649820` 作为同源差分 donor。
- 静态材料：两者是高度同源的现代容器分支；Mametchi 可见 `CredentialManager`、`LocaleManager`、Account/ChooseAccount、WebView 和 `GmsPreloadManager` 相关适配。Mametchi release notes 明确记载移除 `BXposedManager`/Xposed UI，因此不能把它当现成 Xposed 基座；ALEX 作为 WebView、服务代理和现代系统契约差分来源。
- 可组合材料：Loban 的 legacy Xposed 链、Monster 的 Pine-Xposed 设计或 `Pangu-Immortal/LSPlantPro`（固定 HEAD `2d2852786c8e18fe349971d7483061e1f5da2533`，LGPL-3.0，非容器）可作为后续组合候选；实际采用某个组件或复制具体文件时，再按真实引入范围核对直接来源、许可证与 NOTICE。
- 未证实风险：Mametchi/ALEX 的 `compileSdk=35`、`targetSdk=28` 仍不能静态证明 Android 16；Xposed 接入需要真实设计和后续验证，GMS preload 也不等于真实账号、端点身份、许可或 Integrity。
- **适用方向：**现代容器/GMS 第二优先候选；按自身声明矩阵和源码入口独立评估，不以 C 的结果代替，也不是已选方案。

### 方案 C：Monster Pine-Xposed-first（P5 已选开发起点）

- 固定对象：`Monster-GM/sandbox`，HEAD `0a4d3d437bcac0775d416cc1c9c8ba66017bebe5`。
- 静态材料：GPL-3.0；存在 `PineXposed.loadModule/onPackageLoad`、`BXposedManager`、Xposed AIDL/service、`BActivityThread.loadXposed` 和 `AppInstrumentation` 接线；同时可见 seccomp、ServiceManager、`MethodParameterUtils`、`IActivityManagerProxy`、`IPackageManagerProxy`、Provider proxy/stub、GmsCore、AccountManager 及 GMS/GSF/Vending 分类。
- **稀缺价值：**其静态形态不是简单修改一处 UID，而是把 Guest Principal 通过调用参数、package/user、Provider authority、PackageManager 和 installer attribution 视图投影到宿主/proxy 服务，再在 guest 侧恢复语义；这类跨层集成比单独的 Pine、Xposed API 或 GMS 包安装更难从其他开源材料拼出。
- **未证实风险：**Android 9/API 28 与 Android 15/API 35 原生 arm64 声明单元格仍为环境阻断；Provider/Binder/process-session 需要进入 D 阶段重写；GPL-3.0、Pine 与嵌套第三方来源仍须按实际引入范围处理。固定无职未到可玩节点只是一条附加目标观察，不是候选阻断项。
- **采用方式：**从固定提交建立受控 GPL-3.0 fork，保留其 Runtime Identity Projection、GMS/Provider/Service 和 Pine-Xposed 组合价值；D1 clean cutover Provider Lease，明确冲突的非标准许可证材料和来源不明二进制在发布前替换、排除或补证。未闭合声明与目标停点继续作为风险，不回填为通过。


`itzgeniusboy/NewBlackBox` 当前 develop 树含嵌套 NewBlackbox、VBox/Zcore SDK、native injector 和反检测材料，虽然存在 `BXposedManager`，但静态接线带有 Optional/注释路径，暂不列入前三方案。旧 VirtualApp/AAR、整体 BlackBox fork 和商业闭源 payload 仍不是默认母体。

### 正式开发前候选选择验证（P1–P3 原样，P4 只读 seam 复核，零候选/GTP 产品代码变更）

**当前状态：C 的原始与历史 P4-C 证据、B 的 Windows 环境阻断与 POSIX 原样构建/有限运行证据、A 的有限原样构建与 clone/run 证据均已归档；P5 已选择 C 作为 GPL-3.0 受控 fork 的开发起点。** C 的 API36/arm64 普通 guest 已多次闭合 Activity、Provider 与 Service，历史 P4-C Hook 差分取得真实回调与方法行为改变；固定无职到达 Unity/IL2CPP、`LicenseActivity` 和虚拟 Vending 路由，但停在跨进程 Provider transport/session identity。该目标停点不构成候选失败，也不会因 C 被选定而变成通过。

#### C-G1 实际执行结果（2026-08-18，2026-08-21 补充）

原始结果见 [`c-g1-evidence-20260818.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-g1-evidence-20260818.json)，环境与 Hook 补充见 [`c-g1-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-g1-followup-evidence-20260821.json)：

| 范围 | 实际结果 | 状态 |
| --- | --- | --- |
| P1-C | Gradle 7.3.3/JDK 17 的原样 `assembleRelease` 生成并验签目标 arm64 carrier；32 位产物只作历史静态记录 | `通过` |
| P1-02 | 已保存当前制品与签名证据，但 `release_apk.sh` 入口本身未单独执行，完整原样发布链仍未闭合 | `未验证` |
| C2-03 | 宿主已安装普通测试 APK 的包名导入、`isInstalled`、user/应用/包枚举 | `通过` |
| C2-04 | `/data/local/tmp` 固定路径 APK 导入并在 user 1 持久化 | `通过` |
| C2-01/C2-02 | SDK 可取得 API 28/35 arm64 镜像，但 x86_64 主机上的 Android Emulator 在启动前拒绝 arm64 AVD；唯一 arm64 真机为 API 36 | `环境阻断` |
| C2-05 | user 0/1 创建、枚举与各自安装记录可观察；声明范围内的实际启动未闭合，API 36 历史 P4-C 重复性另列且不回填 | `未验证` |
| C2-06 | README 所列两款检测器仍未执行 | `未验证` |
| C3-01/P4-C Hook | 历史 P4-C consumer ABI keep 后，真实 `XC_LoadPackage`、`HOOK_INSTALLED`、`HOOK_TARGET_CALLED` 和 `hook=HOOKED_BY_C_PINE` 成立，卸载后恢复 `hook=ORIGINAL` | `通过` |
| P4-C API 36 | 三次可信普通 guest 冷启动均出现 `TARGET_READY`、`PROVIDER_OK`、`SERVICE_CONNECTED`；该结果属于历史差分证据 | `通过` |
| C3-02 | 候选现有 `installGms(0)` 登记宿主 Vending/GMS/GSF 等五个 Google 包，并把请求路由到虚拟 Vending；不证明 GMS、许可证或 ownership | `通过` |
| TGT-01–TGT-05 | 固定无职到达 guest Unity/IL2CPP、官方 `LicenseActivity` 与虚拟 Vending 路由，但未到可玩节点 | `未验证` |

现有证据证明 C 的 API36 历史 P4-C 普通 guest 主链和一个标准 Pine-Xposed 模块调用链可工作，也确认 API28/35 原生 arm64 声明矩阵在当前工作站不可执行。Provider transport/session 契约仍需重写；固定无职停点只降低窄目标适配信心，不单独淘汰 C。B 的 Windows 环境阻断与 POSIX 原样构建/有限运行结果、A 的有限原样结果必须各自进入 P5，不能由 C 的结果代替。
#### B 原样验证补充（2026-08-21，POSIX 回归）

固定 B `NewBlackboxProjectMametchi/NewBlackbox@0be843c0e44a6a26bd1f4c4cde6512e259e14dfc` 的 Windows 工作树保持干净。README/JDK 17 与源码 Java 21 的冲突、AIDL 生成注释中的 Windows 路径错误继续作为 Windows 环境阻断证据保留；随后在不修改候选的 Ubuntu 24.04 POSIX 隔离目录，使用 OpenJDK 21、Gradle 8.13、compileSdk 35、NDK `29.0.13846066` 完成 clean debug/release 构建，产出可验签 arm64、armeabi-v7a 和 universal APK。arm64 release SHA-256 为 `71657c9271a2939494a3d770bf82bcc3dc4885fd6bd58d22ef4e66b2ed298864`，证书 SHA-256 为 `d33b4cc32da208c7211bcfd7ffb9c63e10299bbaf16a1c2e58b70a486e794168`。

在 API36/arm64、SELinux Enforcing、仅 User 0 的设备上，使用 B 自身 UI 导入普通 `io.github.community.gtp.cg1.target` fixture（fixture SHA-256 `6dfd26c200d6277d8b025617d0ae0447baafa2d21b8c87bdc7c608c12f4fc7ee`），物理 PM 无目标包；虚拟 `ProxyActivity$P0` 前台运行取得 `TARGET_READY hook=ORIGINAL`、`PROVIDER_OK`、`SERVICE_BOUND`、`SERVICE_CONNECTED`，carrier 重启后再次取得同一类结果且安装记录仍在。该 API36 结果超出 B README Android 5–14/发布说明 Android 10–15+ 范围，只记有限 source-entry/运行观察；BA2-04 User 1、BA2-05 No Root、BA2-06/07、BA2-08 实际 VPN 流量、B3-01/B3-02、固定无职仍未验证，不能回填为完整 B 声明通过或 Android16 支持。

因此 B 的 P1 制品可追溯性已在 POSIX 环境闭合，P2 仅部分闭合；此前 Windows `环境阻断` 记录保留，不升级为源码失败。该结果不改变 C → A → B 的 P5 排序，也不把 C 的 P4-C 结果抵扣给 B。
#### A 原样验证补充（2026-08-21）

固定 A `Lobanokivan11/NewBlackbox@2e4cb8f545ac63670c46d1f1aa1fa334ce672e32` 的证据见 [`experiments/a-p1-p2-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/a-p1-p2-followup-evidence-20260821.json)。JDK 17 文档要求与源码 Java 21 设置不一致；JDK 22 下未修改候选源码完成 Debug/Release 构建。API 36/arm64 清洁宿主导入普通 fixture 后，A 的虚拟 `ProxyActivity$P0`、Provider 和 bound Service 均可达，User 0/User 1 计数分别为 2/1；这只证明有限 clone/run 与初步状态隔离。A 的 No Root、API 21/29/34/35、x86、device spoof、fake location、VPN 和完整 Xposed 行为未闭合；源码保留 Xposed 入口而 release notes 称移除，模块取得加载回调但未改变 `hookTarget()`，状态为 `声明矛盾`。A 保留为 reference/donor 对照，不是已选开发起点。

#### 固定输入与证据格式

执行前先冻结以下输入，并为每个 APK、AAR、JAR、SO、检测器和下载制品记录来源、版本与 SHA-256：

- 候选固定 checkout：C `Monster-GM/sandbox@0a4d3d437bcac0775d416cc1c9c8ba66017bebe5`，B `NewBlackboxProjectMametchi/NewBlackbox@0be843c0e44a6a26bd1f4c4cde6512e259e14dfc`，A `Lobanokivan11/NewBlackbox@2e4cb8f545ac63670c46d1f1aa1fa334ce672e32`；
- 普通验证 APK：C 只使用 `arm64-v8a` 变体，至少提供可见 Activity、持久化键值、一个本地 Provider、一个 bound Service、设备字段读取、定位读取、网络探针和无副作用的 `hookTarget()`；验证 APK 是独立测试输入，不属于候选或 GTP 产品代码；A/B 若后续启动，另按其各自矩阵决定 ABI 输入；
- Xposed 验证模块：只对普通验证 APK 生效，先记录 `XC_LoadPackage` 回调，再把 `hookTarget()` 的固定返回值从对照值改为另一固定值；不得 Hook 许可证、Integrity、账号或目标游戏；
- C README 所列 `Xposed Checker`、`XposedDetector` 的固定版本与摘要；只有同时证明 Xposed 回调和实际方法 Hook 生效时，“未检测到”才有意义；
- 固定无职输入：`jp.gree_ent.mushoku`，`versionCode=828343`、`versionName=1.0.8`；base SHA-256 `50f7dbb7e4c53eb056b1732596298cf4bd70f432da6f4a7d666b4e9edcd724ed`，arm64 split SHA-256 `51ccee61fccd3d6f1d309a74503dcde36e0f2e6e936bd2b8fec7627f1fe46b76`；其余 split 必须在执行前按实际导入集合另行冻结；
- 宿主矩阵：C 至少覆盖 Android 9/API 28 与 Android 15/API 35，并仅使用匹配的 `arm64-v8a` carrier；32 位 carrier 不属于 C 当前产品范围或 P2 矩阵。A/B 按各自声明矩阵执行。测试不要求所有 Android × ABI 的笛卡尔积；

每条原子结果必须独立保存：`testId`、候选/commit、`basis`、固定声明或源码引用、宿主 API/ABI/fingerprint、root/SELinux 状态、输入摘要、前置状态、唯一处理变量、操作步骤、实际观测、原始错误、重复次数、证据路径和 `status`。`basis` 只取 `documentation-claim`、`source-entry`、`gtp-use-hypothesis`、`target-game-observation`；`status` 只取 `通过`、`未验证`、`环境阻断`、`候选未声明/不适用`、`声明矛盾`、`原样能力失败`。

一个正向单元格至少完成一次干净状态成功；主环境的普通 APK 冷启动重复三次，用于发现明显不稳定，不升级为产品稳定性结论。任何准备记为 `原样能力失败` 的核心声明必须在相同固定输入、重建候选数据后重复三次，并保留三次同阶段原始错误；一次失败、设备缺失、下载失败或本地配置缺失不能形成候选硬失败。Xposed 子测试结束后必须清空候选数据再执行非 Xposed 单元格，避免模块状态污染其他证据。

#### P1：原样构建与制品闭合

| ID | 要验证什么 | 操作与观测 | 通过条件 | 失败语义 |
| --- | --- | --- | --- | --- |
| P1-01 | 固定对象与外部输入是否可复现 | 核对 HEAD、工作树、子模块、wrapper、AGP/Gradle/JDK/SDK/NDK 要求；本地配置只记录键名和脱敏摘要，不提交秘密 | checkout 与固定 commit 一致，工具链和外部输入可完整重建 | checkout 漂移先修正；秘密或签名缺失记 `环境阻断` |
| P1-C | C 是否能按上游入口产出目标 arm64 carrier | 在兼容 POSIX 环境执行 `release_apk.sh` 或等价原样 Gradle 入口；使用专用非生产测试签名和合法测试配置，观察 `SandBox64` release 任务及签名步骤 | 64 位 release APK 生成，APK 结构和签名可验证；32 位构建不再是 C 的验收条件 | 脚本环境问题与源码/依赖编译失败分开记录；不得改脚本后称“原样通过” |
| P1-B | B 是否按 README 原样构建 | 使用 JDK 17、SDK 34+、NDK `29.0.13846066` 和仓库 wrapper 依次执行 clean、debug、release 任务 | 任务退出 0；APK 可解析、可验签；记录包含的 ABI/native 库 | 动态 GMS 下载或远端依赖必须锁定实际 URL/版本/摘要；不可取得记环境或依赖风险 |
| P1-A | A 是否按 README 原样构建 | 与 B 相同，同时记录 JitPack 凭据入口、`:xposed`、`:lsplantaar` 和 native 链实际是否进入制品 | debug/release APK 可解析、可验签，预期模块和 native 库确实进入制品 | 凭据缺失不是源码失败；链接成功也不等于 Hook backend 已工作 |
| P1-02 | 产物是否可追溯 | 保存任务图、依赖解析、产物路径、大小、SHA-256、包名、version、签名证书摘要、min/target SDK、ABI 和 native 库清单 | 每个后续 P2/P3 输入都能唯一指向一份 P1 制品 | 不要求两次 APK 字节完全相同；无法确定实际制品来源则不得进入运行判定 |

P1 的候选硬失败仅指：在匹配工具链和已满足合法外部输入后，原样构建在同一源码/依赖阶段可重复失败，或关键依赖客观不可取得。为了通过而修改候选所得到的构建只能进入 P4 改造假设，不能回填 P1。

#### P2-C：Monster 文档声明能力 smoke

| ID | 文档声明与具体测试 | 通过条件 | 判定边界 |
| --- | --- | --- | --- |
| C2-01 | Android 9–15：在 API 28、35 上分别用匹配 carrier 导入并启动普通验证 APK | 两个边界均能完成导入、枚举、首个 Activity 和一次重启 | API 28/35 是声明范围；Android 16 不并入本单元格 |
| C2-02 | 64 位 carrier：`SandBox64 + arm64-v8a` | 匹配的 arm64 普通验证 APK 能被发现、导入和启动 | 仅验证 arm64；32 位 carrier 明确范围外，不记候选失败 |
| C2-03 | 已安装包导入：先把普通验证 APK 安装在宿主，再按包名调用候选现有入口 | 虚拟安装记录的 package/version/signature 与宿主输入一致，目标 user 可枚举并启动 | 不把宿主安装本身当作虚拟导入成功 |
| C2-04 | APK 路径导入：普通验证 APK 不预装在宿主，从固定文件路径导入 | 虚拟安装记录来自该文件摘要，目标 user 可枚举并启动 | 路径权限或测试文件缺失单独归类 |
| C2-05 | user、应用/包枚举与启动：在候选原样可创建或已有的两个 user 中执行安装、查询、启动 | `getUsers` 与 user-scoped 应用/包列表和实际操作一致；一个 user 的记录不被误报为另一个 user；`launchApk` 启动请求命中正确 package/user | 这是 API 行为验证，不宣称恶意代码隔离或独立 Linux UID |
| C2-06 | README 的 Xposed 与两款检测器说法 | 经候选原样可达入口启用固定模块；先证明 `XC_LoadPackage` 与 `hookTarget()` 结果变化，再在同一活动状态运行两款固定检测器并保存其实际结论 | 实际回调、方法 Hook、两款检测器均满足才可整体记通过；只有“未检出”不能证明 Xposed 工作 | README 明说删除功能入口；若原样无可达启用路径，记 `未验证` 并转入 C3-01/P5，不作为 carrier 核心声明硬失败 |
| C2-O1 | Android 16 附加宿主观察 | 用 64 位 carrier 和普通 APK 记录导入/启动停点 | 只记超出 Android 9–15 声明范围的观察；失败不得写成 C 的声明能力失败 |

C 的核心声明硬门槛是 C2-01 至 C2-05 的匹配环境普通 APK 流程；C2-06 影响 Hook 价值判断，但由于上游同时声明删除入口，不能仅因入口不可达自动淘汰 C。

#### P2-B/P2-A：Mametchi 与 Loban 文档声明能力 smoke

B 与 A 必须在各自固定制品和干净数据上分别执行，不能用一者结果代替另一者。两者 README/release notes 的共同矩阵如下：

| ID | 文档声明与具体测试 | 通过条件 | 判定边界 |
| --- | --- | --- | --- |
| BA2-01 | Android 版本：API 21 下界、API 29 的黑屏修复点、API 34、API 35，以及当前 API 36 对 `Android 15+` 的观察 | 每个单元格用匹配 ABI 的普通验证 APK 完成 clone/import、首个 Activity 和一次重启；黑屏、超时、provider/proxy 崩溃均保留原始阶段 | 每个候选独立判定；设备或镜像不可取得记 `环境阻断` |
| BA2-02 | ARMv7a、ARM64-v8a、x86 | 三种 ABI 在匹配宿主上都能导入并启动含对应 native 库的普通 APK | 不以 Java-only APK 冒充 native ABI 通过，不宣称 x86_64 |
| BA2-03 | clone/run 且无需把目标 APK 安装到系统：确认宿主 PM 中无该 package，再由候选导入并启动 | guest Activity 实际前台可见，进程属于候选承载链，重启后安装记录仍在 | 只证明候选原样虚拟运行，不证明 GTP 多包契约 |
| BA2-04 | multiple instances / sandboxed environment：在两个原样可用的 instance/user 中安装同一普通验证 APK，写入不同持久值，顺序启动、停止、重启并读取 | 两实例记录和可写状态不串用，停止一实例不删除另一实例 | 只证明正常路径状态分离，不声称抵御同 UID 恶意进程内模块 |
| BA2-05 | No Root Required | 在未 root 的 stock/user 环境、SELinux Enforcing 下执行 BA2-03/04，记录无 root/KernelSU/Magisk/LSPosed 依赖 | 不授予 root 仍能完成核心 clone/run | 有 root 的设备成功不能替代本项；未取得无 Root 环境记 `环境阻断` |
| BA2-06 | Device Spoofing | 通过候选现有 UI/API 只改一个明确设备字段；普通验证 APK 读取该字段，并由宿主对照应用读取原值 | guest 观察到配置值，宿主对照不变；恢复设置后 guest 回到基线 | 记录实际字段和 API，不以设置页存在代替 guest 结果 |
| BA2-07 | Fake Location | 授予正常定位权限，固定一组坐标；guest 与宿主对照分别读取位置，再关闭伪装复测 | guest 获得配置坐标，宿主对照保持真实/模拟基线，关闭后 guest 不再返回配置坐标 | 权限拒绝、系统定位关闭和候选失败分开记录 |
| BA2-08 | VPN network mode | 记录关闭模式的网络路径；启用设置、完成系统 VPN 授权并按 release notes 重启，再访问固定测试端点 | guest 请求确实经过候选 VPN 路径且仍可完成；关闭后回到基线路径 | 仅见 `VpnService`、通知或日志不算流量通过；不接触真实账号/token |
| BA2-09 | Xposed 文档边界 | B 按 release notes 记为已移除，不要求 Xposed；A 同一 release note 也称移除，但固定源码仍保留完整入口 | B 记 `候选未声明/不适用`；A 记 `声明矛盾` 并执行 A3-01/02 | 不把 B 无 Xposed 记失败，也不因 A 类名存在记通过 |

A/B 的核心声明硬门槛是匹配环境中的 BA2-01 至 BA2-05；设备伪装、虚拟定位和 VPN 是明确功能声明，其失败进入 P5 能力/改造成本，但不与核心 carrier 启动失败混成同一原因。

#### P3：候选当前源码入口 smoke

P3 只观察固定源码中原样存在且无需修改候选即可到达的入口，不形成上游文档能力承诺。

| ID | 候选与入口 | 操作、观测和通过条件 | 结果解释 |
| --- | --- | --- | --- |
| C3-01 | C 的 `pine-xposed`、`PineXposed`、`BXposedManager`、AIDL/service、`BActivityThread.loadXposed` | 用固定模块验证安装/启用状态、目标进程 `XC_LoadPackage`、`hookTarget()` 前后值和禁用后恢复 | 回调与方法结果同时成立才证明 backend 可用；入口不可达降低吸收价值，不改写为 README carrier 失败 |
| C3-02 | C 的 `installGms` | 仅在原样入口可达且制品来源可冻结时触发；记录安装的 GMS/GSF/Vending 包、版本/摘要、虚拟 user、进程以及首个 Provider/Service 实际结果 | 只证明安装/启动入口行为，不证明账号、Play ownership、许可证或 Integrity |
| C3-03 | C 的 Runtime Identity Projection、PM/Provider proxy | 普通验证 APK 查询自身 package/UID/user，并完成一次本地 Provider 与 bound Service 往返；记录 guest 看到的视图、接收端实际结果和失败阶段 | 功能往返成功即可；Projection Record 字段可选，不能用投影视图冒充 Kernel Identity 或后端结论 |
| B3-01 | B 的 `GmsPreloadManager.init`、`downloadGapps`、`BlackBoxCore` GMS 初始化 | 先把动态 URL 解析为固定版本和摘要，再触发原样 preload；记录下载、校验、安装、初始化和失败阶段 | 动态制品不可锁定则不执行并记环境/供应链风险；安装包存在不等于 GMS 功能通过 |
| B3-02 | B 的 Account/Credential/Locale/WebView 服务代理 | 使用不含真实账号或秘密的普通验证 APK 逐项调用可达 API，记录 API 返回、Activity/Provider/Service 路由和 crash/ANR | 每项独立记录；不可达项影响 donor 价值，不成为 README clone/run 失败 |
| A3-01 | A 的 `USER_XPOSED`、`installXPModule`、`BXposedManager`、`XposedInit.loadModule/onPackageLoad` | 若原样入口可达，安装并启用固定模块，验证目标 package/process 回调和禁用控制 | 与 release notes 的移除说明并列保存为 `声明矛盾`，运行事实不删除文档矛盾 |
| A3-02 | A 的 native `xposed.cpp`、Dobby/LSPlant 链 | 在 A3-01 后执行 `hookTarget()` 方法结果 A/B 对照，记录实际加载的 native 库、符号/初始化错误、进程和线程 | 只有真实方法行为改变且禁用后恢复才证明 Hook backend；`RegisterNatives` 或链接成功本身不算通过 |

#### 固定无职附加目标观察

候选在主环境完成普通 APK 核心 smoke 后，只要不修改候选、不新增 GTP Adapter、也不加载任何额外用户模块，就执行以下观察。C 优先在声明范围内的 Android 15/64 位 carrier 上执行，Android 16 另记超范围观察；A/B 在 Android 16/arm64 上执行。该观察不要求候选原本声明支持此游戏。

| ID | 操作与必须记录的停点 | 结果解释 |
| --- | --- | --- |
| TGT-01 | 核对 base/split/package/version/signature/SHA-256，按候选原样支持的导入方式提交；记录是否能保留 base/split 与安装记录 | 导入失败只说明固定目标观察停在导入阶段，不单独淘汰候选 |
| TGT-02 | 发起启动，记录候选请求、process slot/host PID（若可见）、进程创建、首个 Activity 和原始异常 | 进程或 Activity 出现不等于 Unity 可用 |
| TGT-03 | 观察是否进入 Unity 画面、首个可交互界面以及黑屏/退出/崩溃阶段 | 成功只证明该候选/设备/输入的窄目标兼容观察 |
| TGT-04 | 若已进入 Unity，执行 HOME→Resume 与 force-stop→restart，记录 PID/进程代次和画面恢复 | 不要求达到 D1 的 GTP session/slot 契约 |
| TGT-05 | 只记录实际出现的 InstallSource、Vending、Play Games、GMS/Provider/Service/UI 路径及真实返回/失败 | 不把 installer attribution、UI、包存在或投影视图写成许可证、ownership 或 Integrity 成功 |

TGT-01 至 TGT-05 的 `basis` 始终是 `target-game-observation`。失败不产生 `原样能力失败`；成功也不证明 M0–M4、H2–H7、目标 GMS 完整链、中文呈现或 GTP 产品交付。
TGT-01 至 TGT-05 对所有候选都只是附加适配证据。失败可以降低该固定游戏版本的适配信心，但不得单独迫使淘汰候选、切换候选或阻断 P5 选择；成功也不能替代候选声明能力、结构 seam、许可证与来源判断。

#### P4：只读 seam 复核；历史 P4-C 差分仅作归档输入

P4 先对当前候选逐项追踪真实调用链和调用方。下列每一面都必须给出入口/实现/调用方文件与符号，并分类为 `保留`、`小改`、`重写`、`新增` 或 `排除`：

1. 构建、依赖下载、预编译制品、签名和发布任务；
2. package 安装/更新/卸载、base/split、证书、virtual user 和稳定虚拟 UID；
3. `(package,user,session)`、process slot、process generation、Activity/Service/Provider 调度；
4. PM/AM/Service/Content proxy、Binder/Provider 路由和 Runtime Identity Projection；
5. guest 数据/native/resource 路径、Java/native I/O 重定向和正常路径状态分离；
6. native loader、库晚加载、幂等初始化、禁用/停止和崩溃边界；
7. Xposed/Pine/LSPlant/Dobby 接线、模块管理和实际 Hook backend；
8. GMS/GSF/Vending、Account/Credential/Locale/WebView 与目标可能需要的 Provider/Service；
9. Android 16 的 hidden API、AttributionSource、PendingIntent、组件导出、前台服务、WebView、通知和存储契约；
10. 结构化失败遥测、测试 seam、上游活跃度，以及整树 fork、直接依赖、vendor、选择性吸收或吸收式重写的许可证/NOTICE/来源成本。

P4 对所有候选均保持只读：不得修改候选，也不得新增 GTP 产品代码来帮助 P1、P2、P3 或 TGT 通过。仓库已归档的历史 P4-C 差分只作为 `source-entry`/`gtp-use-hypothesis` 与适配成本证据保存，不能回填为固定上游原样能力，也不再授权新的候选差分。

P4 输出必须是可核对的改造清单：每个改动涉及的根因、符号/文件、调用链、依赖关系、回退方式、受影响测试和后续 D1 验证入口。静态类数量不能替代调用链，`GTP 推定用途` 只能在此阶段被支持或否定。
2026-08-21 的 synthetic Provider session 红环若确认候选没有可达的 transport/session seam，应将 Provider/Binder/process-session 归类为 `重写`，而不是继续拆分为多个全局身份补丁。至少要在同一 session 记录中绑定发送方 Guest Principal、接收方 Kernel UID/PID、目标 Provider 进程与代次、transport Binder、Parcel 投影策略和回传 caller 语义；这类重建已超出 P4-C “不新增/替换核心子系统”的有界差分边界，进入基座选定后的 D1–D3 设计输入。证据见 [`experiments/c-android16-provider-session-seam-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-provider-session-seam-evidence-20260821.json)。
Provider/Binder/process-session 的 GTP 设计输入已在 ADR 0003 固定为类型化 Provider Lease：D1 建立由进程管理器签发的 `GuestSessionRef`、封闭的 system/virtual target、lease 状态与 generation，并将 Provider acquisition、Parcel 投影、入站 caller、回传和递归调用 clean cutover 到 `open/call/close` seam；D2 的 Hook Runtime 不得绕过该 seam；D3 接入真实 GMS/GSF/Vending adapter、Binder death/provider restart 失效、`IndeterminateDelivery` 和 synthetic red ring。Lease 不接受调用者自带 UID/PID、Binder 或 `AttributionSource`，不把 Kernel Identity 冒充 Guest Principal；旧全局映射和空 proxy 不保留双轨 fallback。该设计属于 GTP 产品阶段，不能回填 P4-C 或候选原样证据。

#### P5：候选专属证据比较与开发准入（已选择 C）

P5 的目标是选择开发基座，不是证明 GTP 已完成产品验收。它使用共同的决策记录格式，但不要求 C、B、A 通过同一功能清单；每个候选只按自己的 `documentation-claim`、`source-entry`、适配成本和发布条件判定。C → B → A 只是验证资源优先级，不是 C 的专属胜出闸门。

| ID | 决策输入 | 判定方式 |
| --- | --- | --- |
| P5-01 | 原样构建与依赖可复现性 | 使用 P1 的固定提交、工具链、外部输入、制品和摘要；匹配环境下的可重复源码失败、关键依赖客观不可取得或制品来源无法确认，才形成构建阻断 |
| P5-02 | 候选自己的文档声明 | C 使用 C2，B 与 A 分别使用各自 BA2 单元格；只比较已运行的同类声明，不用另一候选或超声明 Android 版本的结果抵扣 |
| P5-03 | 当前源码入口与 GTP 适配价值 | 使用 P3 与 P4 只读调用链判断 `保留`、`小改`、`重写`、`新增`、`排除`；入口不可达降低 donor/母体价值，但不自动成为上游声明失败 |
| P5-04 | 产品契约、来源与发布方式 | 比较多包/session、Provider/Binder、Hook Runtime、目标 GMS 等 D1–D4 所需改造量，以及整树 fork、直接依赖、vendor、选择性吸收或吸收式重写的 LICENSE/NOTICE/来源义务 |
| P5-05 | 固定无职附加观察 | 保存 TGT-01 至 TGT-05 的成功节点或失败停点；结果只说明固定版本的窄适配情况，成功不自动胜出，失败不单独阻断或淘汰任何候选 |

候选硬阻断仅限以下事实：

1. P1 在匹配工具链、合法外部输入和重建环境后，于同一源码/依赖阶段可重复失败，或关键依赖客观不可取得；
2. 候选明确声明的核心能力在匹配环境、固定输入和重建数据后可重复失败，并满足 `原样能力失败` 的三次证据规则；
3. 实际计划引入范围存在无法接受或无法履行的许可证、来源、NOTICE 或再分发义务；
4. P4 证明候选核心需要整体替换，且相较其他候选或吸收式重写没有可保留的工程价值。该项是 P5 选型结论，不得伪装成上游声明失败。

以下事实不得单独阻断候选：环境或设备缺失、本地签名/秘密缺失、候选未声明的能力、源码入口不可达、Android 超出声明范围、固定无职无法导入/启动/到达可玩节点，以及目标真实 GMS、许可证或 Integrity 返回负结果。它们必须保留原始停点，并分别记为 `环境阻断`、`候选未声明/不适用`、`未验证`、`source-entry` 价值降低或 `target-game-observation`。

P5 已于 2026-08-23 选择 C 作为 GPL-3.0 开发起点；A/B 保留为 donor/reference。决策记录继续保存每个候选实际执行/未执行的专属单元格、硬阻断与非阻断项、可保留 donor、初始引入方式、首批迁入边界和后续 D1 验收入口。此前以固定无职可玩性作为必要条件的 C-GATE 口径已经废止；历史证据中的该名称仅保留为当时实验标签。

P5 的完成只选择开发起点，不迁入实现代码，也不宣称 D1–D5 产品能力已经完成。

##### P5 当前排序记录（2026-08-21）

现有证据形成 **C → A → B** 的比较结果；项目随后明确采用纯开源 GPLv3 路线，因此选择 C 作为开发起点。该选择按运行证据、已知改造范围和来源风险作出，不是功能总分，也不覆盖 C → B → A 的历史验证资源优先级。

| 当前位次 | 已执行与未执行的专属单元格 | P4 分类与可保留价值 | 风险与非阻断项 |
| --- | --- | --- | --- |
| C | P1-C、C2-03、C2-04、历史 P4-C 的 C3-01/C3-02/普通 guest 已有正向证据；C2-01/C2-02 为环境阻断，C2-05/C2-06 与完整声明矩阵未闭合 | 安装/枚举、Activity/Service、Pine-Xposed 与 GMS 路由列为 `保留` 候选；窄 API36 兼容列为 `小改` 输入；Provider/Binder/process-session 列为 `重写`；GTP 多包/session、Provider Lease 与证据契约列为 `新增`；全局 UID、ThreadLocal caller、hidden reflection、吞异常和默认结果列为 `排除` | 运行证据最多，但 GPL-3.0、Pine 与嵌套来源、D1–D3 核心重写成本最高；API28/35 arm64 缺环境、检测器未运行和无职未到可玩节点均非阻断 |
| A | JDK22 原样 Debug/Release 多 ABI 制品与 API36/arm64 BA2-03 有限 clone/run、User 0/1 初步观察已执行；No Root、完整矩阵、BA2-04/06/07/08 未闭合，A3-01/02 为 `声明矛盾` | carrier/Bcore clone/run 骨架列为 `保留` 候选；Provider/Binder/process-session 列为 `重写`；现代 GMS 与真实 Hook backend 列为 `新增` | Apache-2.0 根许可证降低起步摩擦，但 Dobby/LSPlant 和嵌套来源仍须审计；未闭合单元格均未形成硬失败 |
| B | Windows 原样入口保留 JDK/Java21 与 AIDL 路径环境阻断；POSIX 固定提交已产出可验签 arm64/armeabi-v7a/universal APK，API36/arm64 BA2-03 普通 fixture 与 carrier 重启观察通过；BA2-01 声明边界、BA2-02 其他 ABI、BA2-04/05/06/07/08、B3-01/02 和目标观察未闭合，BA2-09 为不适用 | carrier/Bcore clone/run 骨架列为 `保留` 候选；Account/Credential/Locale/WebView、GMS preload 与现代服务代理列为 `保留 donor`；Provider/Binder/process-session 列为 `重写`，Hook Runtime 列为 `新增` | Apache-2.0 根许可证有利；POSIX 构建/普通 smoke 已消除“无制品”未知，但 API36 超声明观察不替代完整矩阵，Windows 阻断也不等于源码失败 |

三个候选都没有已证明的候选硬阻断。C 的完整声明矩阵、固定无职可玩性与目标 GMS 仍未闭合，但这些按既定规则不是母体选择硬门槛；它们进入 D1–D5 支持范围和产品验收。

##### 已定引入形态、首批边界与 D1 入口

- **C：**已选开发起点。以固定提交建立受控 GPL-3.0 fork；首批保留可构建 carrier、guest package/process/component 骨架和有证据价值的 Pine/GMS 接线，历史 P4-C 差分作为后续迁移输入但不得冒充上游原样能力。明确冲突的非标准许可证材料和来源不明二进制在进入发布物前替换、排除或补证。
- **A：**保留已实证 carrier/Bcore clone/run 骨架与 legacy Xposed 链作为对照，不迁入整树；有价值材料按实际需要从直接上游或固定 A 提交取得并保留相应许可证。
- **B：**保留 Account/Credential/Locale/WebView/GMS 和现代服务代理作为 donor；POSIX 制品与 API36 smoke 继续作为来源和行为证据，不迁入整树。
- **共同 D1 入口：**无论选择哪一候选，第一批产品改动都必须让两个普通 fixture 通过 `(virtualUserId, packageName, session)` 安装/状态不串用，并将 Provider acquisition/call clean cutover 到 ADR0003 的 `ProviderTransport.open → ProviderLease.call → close` seam；synthetic system/virtual Provider 红环、Binder death、Provider restart、旧 generation 拒绝和 `IndeterminateDelivery` 必须先于目标 GMS 与无职验收。

##### P5 最终选择与 D1 准入

1. 项目是无商业运作计划的独立开源项目，接受 GPLv3；C 的 GPL-3.0 不再是选择阻断项。
2. 在 C 实现进入主树时同步维护最小迁入清单：固定 revision、上游路径、LICENSE/NOTICE、明确排除项和本项目修改记录。完整 SBOM 在形成可发布制品前闭合，而不是普通开发的律师或逐文件权属前置。
3. `Anti 996` 等明确非标准/冲突声明材料与来源不明二进制列为发布阻断：优先替换或排除，也可向上游补证；只有出现真实争议时才寻求进一步专业帮助。
4. 首个可发布版本只承诺 Android 16/API 36、`arm64-v8a`。C API 28/35 原生 arm64 继续作为上游声明矩阵的环境阻断和未来扩展输入，不再阻断 P5、D1–D5 或首发发布；B 的兼容环境构建/普通 guest 未知已经闭合。

**P5、D1 与 D2 已完成。** 受控 fork 位于 `runtime/`；D1 的 Android 16/API 36、`arm64-v8a` 结构化证据见 [`experiments/d1-android16-m0-m2-evidence-20260825.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d1-android16-m0-m2-evidence-20260825.json)，D2 证据见 [`experiments/d2-android16-hook-runtime-evidence-20260828.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d2-android16-hook-runtime-evidence-20260828.json)。D3–D5 仍须按下表独立验收，D1/D2 结果不能替代后续能力。

2026-08-30 的 D3 证据见 [`experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json)：Service bind/peek 已接入 transaction-scoped BindingLease；冻结 Vending/GMS/目标摘要匹配；synthetic fixture 到达未修改 Vending `checkLicenseV2` 并保留未登录、服务端抑制负结果的原始语义。解锁后从真实 carrier 前台点击固定无职，Unity Activity 保持前台；LicenseClient 连接后记录 license reporting 请求错误；Play Games 到达 GAMES 服务并取得空账户/sign-in-required，Resolution/SignIn Activity 到达后返回 Unity。真实目标路径已观察，但目标所需业务结果尚未闭合，D3 仍未通过。

**D1–D5 产品验收矩阵固定为 Android 16/API 36、`arm64-v8a`。** 每个产品正向声明都必须在该范围内取得证据；API 28/35 与其他 ABI 的历史候选单元格继续保留，但不参与首发准入。扩展支持范围必须另立决策、设备矩阵和回归证据，不能由候选 README 或 API 36 单点结果自动推导。

| 阶段 | 具体要验证什么 | 通过条件与主要证据 |
| --- | --- | --- |
| D1：多包 substrate 与 M0–M2（`通过`） | 两个普通 fixture 已证明安装注册表按 `(virtualUserId, packageName)` 保存 package/version/signature/base/split/installer attribution/full vUID/数据与 native/resource 路径/Game Profile；A 更新/卸载未改变 B，user 0/1 分离。无职已完成 M0/M1/M2：base+arm64 split、slot/process generation、PM/AM/Service/Provider、Unity 标题页、利用规约界面、HOME→Resume、stop→restart | Provider Lease 7 个 JVM 测试通过；Android 双 fixture 的本地/跨包 Provider、Service、installer attribution 与 vUID 通过；无职同 PID Resume、旧 PID 退出、新 generation 启动通过。未同意条款，不声明条款后流程、许可证或翻译。证据：[`d1-android16-m0-m2-evidence-20260825.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d1-android16-m0-m2-evidence-20260825.json) |
| D2：Hook Runtime、Engine Adapter 与 M3/H2/H3/H7（`通过`） | 在 guest 内幂等发现 `libunity.so`/`libil2cpp.so`，接入不依赖 Xposed 类型的结构化 seam；完成无副作用 Java/native Hook 对照、固定版本 IL2CPP 元数据解析、版本/build ID 拒绝，以及 guest loader 对 `LibraryReady`/注册状态的驱动 | generation 180 完成双库 build ID/SHA 校验、`il2cpp_init` readiness、TextMeshPro `TMP_Text.set_text(System.String)` selector、native recursion probe 与 UnityPlayerActivity.onResume probe；officialHook=false 的 generation 190 仍启动且无 Hook 回调；generation 196/201 重新观察双库并验证旧 generation 拒绝。secure Keyguard 下前台 Activity 保持 STOPPED 的边界已记录，ActivePollBudget 只在 Activity Resumed 时消耗，6 个 Hook Runtime JVM tests 与 Android build 通过。证据：[`experiments/d2-android16-hook-runtime-evidence-20260828.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d2-android16-hook-runtime-evidence-20260828.json) |
| D3：目标实际 GMS/Provider/Service 与 M4（`真实路径已观察；业务结果未闭合`） | 使用 `gms-detection-contracts.md` 锁定的未修改 microG 制品；只沿无职实际触发路径验证 InstallSource、Vending、Play Games、Account、Provider/Service 等调用，分别记录 Guest Principal、可选投影视图、端点实际结果和后端返回。已完成 Service BindingLease、冻结摘要、synthetic Vending 分派和一次真实前台路径观察 | 每个实际需要的调用完成到游戏所需状态，或保留真实负结果并证明不阻断目标功能；不得伪造 `LICENSED`、绕过 PAIRIP/Integrity、改写未修改服务端结果，亦不得用 synthetic、UI/包存在或 installer attribution 代替目标服务结论。当前真实结果为 license reporting 请求错误、Play Games 空账户/sign-in-required、相关 Provider/Service 路由可达且返回 Unity；尚未证明目标所需全部业务结果，证据：[`experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json) |
| D4：进程内翻译与生命周期 H4–H7（`通过；发布载荷复验通过`） | 在 D1/D2 已验证的固定无职 guest 上，H4 取得可人工核对的真实运行时文本；H5 由版本绑定 Adapter 按固定规则命中并在 Unity/IL2CPP 进程内呈现首条中文；H6 完成三轮冷启动、每轮五次 HOME → carrier foreground → target foreground、force-stop 后新 session/PID/process generation 重启；H7 复核 guest loader 驱动的结构化 Hook/Rule Pack seam | Hook Runtime 6 项测试与 Rule Pack 3 项测试无失败，D4 原始设备证据记录 `TEXT_REPLACED`、`maxDepth=1/currentDepth=0` 和字体成功；D5-G5 又在空数据 `top.jwyihao.gtp.runtime` 0.1.0、稳定项目签名及 release/R8 制品上复验普通 fixture、Adapter 与 `TEXT_REPLACED`。D3 的 GMS/许可证业务结果仍单独未通过；OCR/overlay/MediaProjection 和用户模块结果不得替代官方证据 |
| D5：稳定性、第二款游戏与发布准入（`G1–G5 通过；G6 环境缺失`） | Android 16/arm64 上已回归 D4 release/R8 路径并完成实际迁入范围的 revision、LICENSE/NOTICE、SPDX SBOM、二进制来源、稳定 applicationId、仓库外项目签名和回滚边界。第二款真实游戏仍须在输入可取得后冻结 package/version/signature/base/split/Profile，并与无职执行共存/顺序运行 | `top.jwyihao.gtp.runtime` 0.1.0 最终 APK v3 签名、载荷与禁入成员重扫通过；空数据普通 fixture 和固定无职 `TEXT_REPLACED` 通过。D5-G6 因没有真实第二款游戏输入记非阻断环境缺失，不用 fixture 替代，也不宣称第二款游戏兼容。性能仍只记录基线；并发 guest 仅在产品声明并发时另设闸门 |

结构化 D5 资产证据见 [`experiments/d5-release-assets-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d5-release-assets-evidence-20260831.json)，G2/G3/G4 关闭证据见 [`experiments/d5-g2-g4-asset-resolution-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d5-g2-g4-asset-resolution-evidence-20260831.json)，G1 替换证据见 [`experiments/d5-g1-shadowhook-elf-replacement-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d5-g1-shadowhook-elf-replacement-evidence-20260831.json)，G5 技术预演见 [`experiments/d5-g5-signing-preflight-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d5-g5-signing-preflight-evidence-20260831.json)，最终稳定发布身份见 [`experiments/d5-g5-final-release-identity-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d5-g5-final-release-identity-evidence-20260831.json)。G1 至 G5 已关闭：`top.jwyihao.gtp.runtime` 0.1.0 的稳定仓库外项目证书、v3 签名、内容/SBOM/NOTICE 重扫、空数据普通 fixture 与固定无职 release/R8 `TEXT_REPLACED` 均通过。第二款真实游戏输入缺失按 D5-G6 记非阻断环境缺失。
D1 使用两个普通验证 APK 闭合了多包不变量，不等于第二款游戏兼容；D5 才执行第二款游戏真实回归。D1 官方运行未加载用户模块；无职只交互到利用规约界面，未替用户同意。任何曾加载用户模块的运行，以及之后未从可信快照重建/清空或完整复核 guest 可写状态的运行，只能记为用户模块环境观察，不能进入后续 D2–D5 官方证据。

## 共同产品边界与首轮验收范围

- 产品容器支持同一 virtual user 下多个游戏共存安装，分别保存 package、证书、版本、base/split、installer attribution、虚拟 UID、数据/native/resource 路径和 Game Profile；平台记录导入 base/split/原始 asset 的来源与预期摘要，官方工作流不主动就地改写这些输入，官方证据前须在模块权限之外可信复核摘要；
- 核心接口不得硬编码 `jp.gree_ent.mushoku` 或单一 `targetPackage`；
- 首轮只导入并运行 `jp.gree_ent.mushoku`，固定 `versionCode=828343`、`versionName=1.0.8`、arm64；不验收第二款游戏运行或多游戏并发；
- 首轮允许一个前台 guest session 和一个实际占用的 process slot，但这不是安装数量上限，也不是产品只能运行一个游戏的架构结论；
- GMS 按真实触发路径记录，未触发的 Billing、PAD、Integrity 等能力不增加首轮验证矩阵；
- 社区扩展分为 Game Profile、纯数据 Rule Pack/规则文件和用户显式启用的源码/Native Hook 模块。GitHub 与本地来源均展示实际位置、版本和可用摘要；固定 commit、摘要、签名或审计是用户可选治理手段，不是模块运行门槛。
- Rule Pack 按 `textId` → Adapter 固定文本特征 → 上下文约束的 exact/normalized 原文顺序输出固定译文；未知或冲突项不输出。该确定性约束只属于 Rule Pack 和首轮官方翻译路径。
- 用户模块可按自身实现和用户选择的 substrate/作用域使用脚本、DEX/JAR、native `.so`、Java/native Hook、地址/偏移、模式匹配、补丁、网络或其他取文与呈现方式；实际可达范围由地址空间、Kernel Identity、loader/substrate 和系统权限决定。平台不设置逐 Hook 授权状态机、资源 ceiling 或代码预审；同进程任意 Hook 按拥有目标进程地址空间和实际 Linux UID 权限的受信代码处理，作用域与 loader 只表示正常注入路由，不是恶意模块安全边界。
- 平台维护的 Engine/Hook Adapter 只对官方兼容路径复核 package/version/signature/build ID、实际方法签名、对象上下文和进程代次；用户模块可以绕过该 seam，其运行时修改或派生副本结果不自动成为平台支持或兼容性证据。
- 第一阶段官方路径不接入机器翻译或在线翻译，未知文本不输出；用户模块不受该产品范围限制。
- 官方 A/B/C 基线只接受从干净进程启动、从启动到停止全程未加载任何用户模块，由模块权限之外的可信主体复核制品摘要，并从可信快照重建或清空后由官方路径初始化 guest 数据库/存档/配置/缓存等可写状态的运行；必须保留状态时，须完整复核其来源与摘要。任何曾加载用户模块的运行及后续未恢复可写状态基线的无模块运行一律标记为用户模块环境观察。平台支持的持久修改生成独立标记的派生副本；当前同 UID 拓扑不宣称能阻止恶意模块改写可达字节，摘要不匹配时基线失效并须重新导入，但重新导入 APK 本身不能清除可写状态。
- 截图、OCR、MediaProjection、overlay 和图片翻译不是首轮 first-class 路径，也不进入当前 H4–H7 进程内证据；它们不作永久排除，后续可作为独立可选 Adapter 或社区模块接入。
- 各轨使用结构化证据记录输入、处理变量、实际观测和失败点。

## 轨道一：商业产品同构的多游戏容器与首轮运行切片

详细边界、竞品指标和 M0–M4 见 [`validation/container-modifications.md`](validation/container-modifications.md)。

当前路线决策：

1. 从第一版实现多包安装注册表、虚拟 PM、每包虚拟 UID/数据目录、组件代理和可复用 process slot；
2. 采用 virtual system server/provider/daemon → proxy Activity/Service/Provider → guest ActivityThread/Instrumentation/ClassLoader/Resources → Java/native I/O 重定向 → guest native Hook Runtime 的商业产品同构拓扑；
3. 旧 VirtualApp/AAR 只保留为失败基线，不再累积式修补；A/B/C 先按 P1–P5 的零 GTP 产品代码变更验证选定开发起点，再决定整树 fork、直接依赖、vendor 或吸收；
4. `VirtualPackageManager`、Guest Principal、Provider/Binder、进程槽、现代安装记录和身份边界由本项目拥有并重写；
5. Unity IL2CPP 是首轮受验收的 Engine/Hook Adapter，不是容器对单一游戏的硬编码；
6. 首轮只运行无职；第二款游戏、多 guest session、并发策略和跨游戏回归在首轮后验证；
7. 若应用级多游戏容器的单 guest 身份或生命周期契约不可验证，再评估更深的 clean-room 改造；不把系统级 Android cell作为当前并列主路线。

首轮难度按多包 VirtualApp 控制面 + 固定无职 guest 评估为 **XL 风险切片**；该切片不是多游戏运行兼容性完成声明。竞品表面积用于识别实现风险，不是要求首轮复制全部组件。

## 轨道二：目标游戏 GMS/许可证检测契约

详细矩阵见 [`validation/gms-detection-contracts.md`](validation/gms-detection-contracts.md)。GMS 兼容接口按多游戏 profile 设计，但首轮只记录无职实际触发的检测面，不把完整 GMS 平台作为前置。

已验证或已观察：

1. 固定 Root 真机上的 installer attribution A/B/A/B/A 可重复控制该版本的 PAIRIP 初始分支；
2. P01 裸机冷启动末端进入 `com.google.android.gms` 的 `SignInActivity`/`SelectAccountActivity`；
3. 纯 AOSP AVD synthetic client 可到达未修改 microG Vending 的基础 Binder 调用链，但调用方不是目标游戏。

这些事实不等于 Play ownership、许可证成功、账号授权、Integrity 或容器身份链通过。首轮只按无职真实调用记录 InstallSource、Games 及其真实失败/成功结果；不得用 installer 字段、包存在或 UI 出现替代服务端结论。

完整 GMS capability 矩阵、额外游戏和多游戏运行回归后置，但相关接口不能从产品设计中删除。

## 轨道三：Root + LSPosed Unity/IL2CPP Hook

详细方案见 [`validation/root-lsposed-il2cpp.md`](validation/root-lsposed-il2cpp.md)；H0/H1 台账见 [`validation/hook-preflight-validation.md`](validation/hook-preflight-validation.md)。

Hook 轨前置验证已证实：

1. H0：模块作用域只命中目标包；
2. H1：在 B 安装归因条件下，目标库加载、HOME 前后台同 PID 恢复和映射重确认成立。

它们只证明开发前机制假设，不证明真实文本取得、中文呈现、免 Root 产品或容器身份/GMS 通过。

正式开发递进：

1. 设计按 package/version 选择的稳定 Hook Runtime 与禁用/卸载可靠性；
2. 首轮解析固定无职版本 IL2CPP 元数据并建立版本拒绝机制；
3. 在无职 guest 内取得可核对的进程内日文文本，并记录 adapter 提供的文本 ID/固定特征；
4. 实现官方确定性映射器：按文本 ID、固定文本特征、上下文约束原文的固定优先级输出固定译文，并通过 guest 内平台维护且与目标版本绑定的 Engine/Hook Adapter 显示；当前 C 验收只认进程内取文与呈现，屏幕辅助路径另立证据；
5. 实现用户模块启停与加载接口：允许模块按所选 substrate/作用域提供脚本、DEX/JAR、native `.so`、任意 Hook 或补丁；将同进程模块视为拥有该进程地址空间和实际 Linux UID 权限的受信代码，不把 loader 作用域冒充安全隔离。记录用户显式启用、模块标识/版本/摘要、声明及实际作用域、Kernel Identity、loader/substrate、原件/派生摘要、guest 可写状态来源/摘要、加载结果、失败/崩溃和停止状态；任何曾加载用户模块的运行及后续未恢复可信可写状态基线的运行均为用户模块环境观察，一律不计入官方 H5/H6 或 A/B/C 基线。safe mode、进程重启和重新导入 APK 不能单独恢复基线；
6. 第一阶段官方路径不接入机器翻译；首轮通过后再验证第二款已安装游戏，并可独立评估截图/OCR 等可选 Adapter。

## 轨道间依赖

```text
多包安装/虚拟 PM/slot 基础 ──┐
                             ├─> 无职 guest 首轮端到端验收
目标 GMS 实际路径 ───────────┤
                             │
Root Hook 前置与 native loader ┘
```

多包安装架构是前置设计约束；第二款游戏运行、多 guest 并发和跨游戏回归不是首轮验收前置。Hook 轨不等待第二款游戏，GMS 轨不等待完整多游戏矩阵。

## 决策与研究入口

- [`research-evaluation.md`](research-evaluation.md)：竞品容器路线、多游戏共存安装决策、首轮验收口径和证据等级；
- [`validation/container-modifications.md`](validation/container-modifications.md)：多包容器边界、UU/Kuyo/OurPlay 指标和首轮 M0–M4；
- [`validation/gms-detection-contracts.md`](validation/gms-detection-contracts.md)：无职实际触发的 GMS/许可证检测面与多游戏 capability 数据模型；
- [`validation/community-profile-contract.md`](validation/community-profile-contract.md)：多包 Game Profile、普通规则文件、用户显式启用源码脚本与 guest-local Hook 注册的责任和硬边界；
- [`validation/root-lsposed-il2cpp.md`](validation/root-lsposed-il2cpp.md)：Root + LSPosed 下的 Unity/IL2CPP Hook 机制验证；
- [`validation/hook-preflight-validation.md`](validation/hook-preflight-validation.md)：Hook 轨 H0/H1 开发前验证、边界和证据台账；
- [`experiments/p01-environment-observation-20260814.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/p01-environment-observation-20260814.json)：裸机战斗画面与用户可玩性观察；
- [`archive/stage0-full-experiment-handoff.md`](archive/stage0-full-experiment-handoff.md)：安装来源归因实验归档；
- `../experiments/screen-overlay-archive/`：首轮不采用的历史屏幕辅助实验，可为后续独立可选 Adapter 提供输入。

## 当前硬停止条件

- 不恢复旧 VirtualApp/AAR 的累积式产品修补路线；
- 直接复制、vendor 单个文件或引入来源不明二进制前，须为实际引入对象保留来源、固定版本、摘要、许可证/NOTICE 和改动记录；整树 fork 或正常包依赖按上游许可证、NOTICE、固定 revision 和本项目改动记录管理，不要求候选冻结阶段逐文件证明独立权属。该工程规则不限制用户自行安装外部模块；
- 不因 H0/H1 或任意用户模块运行成功而宣称身份/GMS、官方翻译或免 Root 产品可交付；
- 正式开发前候选硬停止只依据：匹配工具链和合法外部输入下 P1 可重复原样构建失败；P2 明确声明的核心 carrier/普通 APK 流程在匹配环境和输入下可重复失败；关键源码/依赖客观不可取得；或拟采用引入方式存在不可接受的许可证/来源冲突。P3 入口不可用、Android 超声明范围失败、无职附加观察失败，以及候选没有预先实现 GTP 的 M0–M4、GMS V-gate、H2–H7、翻译或身份诊断，都只能进入 P5 风险与改造量判断。这些产品能力在选定基座后的 D1–D5 中开发和验收；Binder UID、caller/package/UID/AttributionSource/signature/service 投影或替换视图仍属于实现模式，不单独触发停止。

## 已决与延后

已决：多游戏共存安装从第一版进入产品容器；采用商业产品同构的应用级 VirtualApp 拓扑；P5 选择 `Monster-GM/sandbox@0a4d3d4` 作为 GPL-3.0 受控 fork 的开发起点，A/B 作为 donor/reference；项目按独立纯开源社区口径维护上游 revision、LICENSE/NOTICE、修改记录与发布 SBOM，不把律师审阅作为普通开发前置；首个可发布版本只承诺 Android 16/API 36、`arm64-v8a`，API 28/35 与其他 ABI 作为未来扩展输入；首轮只验收无职；旧 VirtualApp/AAR 不再作为修补主线；社区扩展采用“纯数据 Rule Pack + 用户负责的开放源码/Native Hook 模块”；Engine Adapter 与 substrate 分离；首轮官方路径做固定映射和进程内 C 证据，截图/OCR 后续可作为独立可选路径。待决：首批具体迁入/替换清单。延后：Android 15 及更早版本、其他 ABI、第二款游戏运行、多 guest 并发、跨游戏回归、额外 GMS capability 实证、可选屏幕辅助 Adapter 和最终模块树。
