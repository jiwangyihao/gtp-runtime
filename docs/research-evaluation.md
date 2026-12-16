# 偏离阶段成果价值评估

## 结论

Stage 0 的任务是用最小、可替代实验形成路线决策，不要求在开发前实现完整产品。当前决策分成两个层次：

- **产品架构：**从第一版起支持多游戏共存安装。安装注册表、虚拟 UID、隔离数据目录、组件路由、可复用 process slot 和 Game Profile 均按 `(virtualUserId, packageName)` 设计，核心不得硬编码单一目标包。
- **首轮验收：**只用固定版本 `jp.gree_ent.mushoku` 验证一条完整 guest 垂直链；不要求第二款游戏运行、多 guest 并发或跨游戏回归。这个范围限制验收样本，不收缩容器能力。
- **技术路线：**采用 UU、Kuyo/RayBox、OurPlay/SpaceCore 共同体现的应用级 VirtualApp 容器形态：virtual system server/provider/daemon、虚拟包/组件管理、proxy 组件、进程槽、路径重定向和 guest 内 native loader。GTP 重建可观察行为契约，不复制商业闭源代码。
- **商业成熟度事实：**用户已实际使用 UU、Kuyo 和 OurPlay，并确认三款产品都能安装、运行游戏。这足以证明应用级商业容器路线在产品上成立，并支持 GTP 优先复现这条路线；它不自动证明 GTP 已复现商业产品的内部实现、性能矩阵或全部游戏兼容性。
- **已否决材料：**旧 VirtualApp/AAR 的身份/GMS 0A/0B 为 0/2，旧样本否决为主线；Root + LSPosed H0/H1 仅是 Hook/loader 前置机制证据；installer attribution 只证明该版本 PAIRIP 初始分支的局部输入。

P1–P5 已完成候选选择；D1 已闭合多包安装模型、虚拟 PM/process generation、Provider Lease 和无职 M0–M2，D2 已闭合 Hook Runtime、M3/H2/H3/H7，D4 已闭合进程内中文，D5-G1 至 G5 已闭合来源、SPDX SBOM/NOTICE、稳定发布身份和最终签名 release/R8 回归。D3 目标 GMS 业务结果仍未闭合；D5-G6 因没有第二款真实游戏输入保持非阻断环境缺失。

## 现代候选代码母体的静态复核

本节表格只记录固定提交的静态事实；运行证据另列于候选实证补充，不得回填为固定上游的原样能力。A 已完成有限 API36/arm64 构建与核心 clone/run 观察，B 已在 POSIX 环境完成可追溯构建和 API36/arm64 普通 guest 的有限 smoke，C 已执行原始与历史 P4-C 回归。P5 已选择 C 作为开发起点，但三者未完成的声明矩阵、无职、GMS 和许可证结果仍保持原状态。

| 方案 | 固定对象 | 静态容器能力 | 静态 Hook 能力 | 许可证/主要风险 | 当前角色 |
| --- | --- | --- | --- | --- | --- |
| A：Loban Xposed-first | `Lobanokivan11/NewBlackbox@2e4cb8f` | BlackBox/NewBlackbox 多包、进程和 guest 初始化代码 | `USER_XPOSED`、`XposedInit.loadModule/onPackageLoad`、legacy Xposed API；CMake 链接 Dobby/LSPlant，但实际 backend 未闭合 | Apache-2.0；compile 35/target 28；逐文件第三方来源仍需审计 | 对照路线，主要作 Xposed 链差分 |
| B：Mametchi/ALEX 现代容器-first | `Mametchi@0be843c`；ALEX `@89b5983` 作差分 | Account、Credential、Locale、WebView、GMS preload 和服务代理静态改动 | 当前分支明确移除 BXposedManager/Xposed UI；需另接 Hook | Apache-2.0；compile 35/target 28；Xposed 接入成本未评估 | 第二候选，现代容器/GMS donor |
| C：Monster Pine-Xposed-first | `Monster-GM/sandbox@0a4d3d4` | BlackBox 容器、ServiceManager、seccomp、Runtime Identity Projection、GMS/Account/Provider/Service 接线 | PineXposed、BXposedManager、AIDL/service、`loadXposed→loadModule/onPackageLoad` 接线；固定原样入口未闭合，历史 P4-C 另有真实回调与方法 Hook 证据 | GPL-3.0；compile 34/target 34；声明环境、Provider session、Pine/第三方来源风险 | P5 已选 GPL-3.0 受控 fork 开发起点；运行结果与未闭合项见后文 |

补充：`Pangu-Immortal/LSPlantPro@2d28527` 是 LGPL-3.0 的 VA-adapted LSPlant 组件，不是容器。A/B 固定提交继续作为 reference/donor；C 的固定提交已作为受控 fork 导入 `runtime/`，导入与风险元数据见 `runtime/UPSTREAM.json`、`runtime/THIRD_PARTY_RISK.json`。

### 候选声明能力矩阵（静态输入）

三层信息必须分开记录；下表中的“文档声明”和“当前源码入口”仍是未运行的静态输入，不能升级为通过证据。“GTP 推定用途”只说明为什么值得验证，不参与候选现状判定。

| 方案 | 文档声明 | 当前源码入口 | GTP 推定用途 | 候选专属 P2/P3 子测试 |
| --- | --- | --- | --- | --- |
| C：Monster Pine-Xposed-first | README 明示 Android 9–15、不同 carrier 分别覆盖 32/64 位、已安装应用或 APK 路径导入、应用/user 枚举、启动，以及“包含 Xposed 模块但删除功能入口”和两款检测器未检出的说法；当前 GTP 的 C 产品方向仅取 `arm64-v8a`，32 位不进入本轮 P2 | `SandBoxCore.installPackageAsUser`、`launchApk`、`getInstalledApplications`、`getInstalledPackages`、`getUsers`；`pine-xposed`/`PineXposed`/`BXposedManager`、AIDL/service、`BActivityThread.loadXposed`；另有 `installGms` 入口 | 观察 Pine-Xposed 与容器安装、身份投影、Provider/GMS 接线的组合价值；不把静态入口推定为运行成功 | Android 9/15 边界；仅验证匹配的 arm64 carrier 与普通测试 APK；两种导入路径；user/应用枚举与启动；实际 Xposed 回调和文档所列检测器观察；GMS 入口仅作源码入口观察 |
| B：Mametchi/ALEX 现代容器-first | README 明示 Android 5.0–14.0+、clone/run、多实例、无 Root、多 ABI、device spoof 和 fake location；release notes 另明示 Android 10–15+ 与 VPN network mode | `GmsPreloadManager.init`、`downloadGapps`、`BlackBoxCore` GMS 初始化、账户/服务代理；release 明确移除 `BXposedManager`/Xposed UI | 观察现代容器、GMS preload 和服务代理的保留价值；Hook 需另接，不能从 B 的静态树推定已有 Xposed | 无 Root carrier；普通 APK clone/run；第二实例或 user；可用 ABI；device/location/VPN 入口；GMS preload 触发（构建可取得外部制品时） |
| A：Loban Xposed-first | README 明示 Android 5.0–14.0+、clone/run、多实例、无 Root、多 ABI、device spoof 和 fake location；release notes 另明示 Android 10–15+ 与 VPN network mode | `USER_XPOSED`、`XposedInit.loadModule/onPackageLoad`、`BlackBoxCore.installXPModule`、legacy Xposed API；`xposed.cpp` 当前可见为对 `hook0` 的 `RegisterNatives` 接线；release notes 又称移除 Xposed UI/manager | 作为 Xposed 加载链与 native backend 的差分材料；README/release notes 版本与 Xposed 表述矛盾，不能把 CMake 链接、类或入口存在推定为实际 Hook | carrier；实例/user；ABI；device/location/VPN 入口；Xposed 只作源码入口观察，并单独记录“声明矛盾” |

每条原子能力都必须标记 `basis`：`documentation-claim`、`source-entry`、`gtp-use-hypothesis` 或 `target-game-observation`。运行状态只使用 `通过`、`未验证`、`环境阻断`、`候选未声明/不适用`、`声明矛盾` 或 `原样能力失败`；C-G1 的实际运行结果另由证据 JSON 记录，并不改变静态矩阵与运行证据的分层。

### 候选选择的共同实施原则

- GTP 始终拥有 `VirtualPackageManager`、Guest Principal、Kernel Identity、Runtime Identity Projection、Provider/Binder、安装记录、进程代次、证据记录和 M0–M4/H2–H7 接口；选择候选不等于把这些产品契约外包给上游。
- C 的静态代码直接展示了这类投影惯例：`ContextCompat.fixAttributionSourceState` 将 AttributionSource 的 package/uid 设为容器侧值，`MethodParameterUtils` 改写代理参数，`IActivityManagerProxy`/`ContentProviderStub` 路由 Provider，`IPackageManagerProxy` 提供虚拟包管理视图。由此，caller/package/UID/AttributionSource/Provider/PackageManager/service 视图投影是可选实现模式，不再作为候选、功能或发布门槛；端点如何解释该视图由具体端点契约决定。
- host/guest/projection 字段和端点结果可以作为诊断资料保存；缺少这些资料只降低当前观测完整度，不单独淘汰候选。许可证、来源、构建、运行和目标功能仍按各自外部验收处理。
- 可采用整树 fork、选择性 fork、vendor、直接依赖或逐文件吸收式重写；V0 只完成常规候选冻结，具体开发起点和初始引入方式由 P1–P5 决策。许可证与来源审查按最终引入方式和实际迁入范围执行，而不是要求所有候选在构建前完成全树逐文件权属证明。
### 候选专属验证与当前排序

验证资源优先级为 **C → B → A**，但 P2/P3 必须按每个候选自己的文档声明和源码入口执行，P4 对所有候选保持只读，P5 再比较原样证据、适配成本与发布条件。固定无职只作非阻断附加观察；完整原子测试、状态分类与硬阻断边界以 [`initial-plan.md`](initial-plan.md) 为准。

#### C-G1 实证结论

2026-08-18 在 KernelSU Root、SELinux Enforcing、Android 16/API 36、arm64-v8a 平板上执行 C-G1。直接 arm64 carrier 构建、宿主包名/APK 文件导入、两个虚拟用户创建/枚举和跨 instrumentation 状态持久化成功；原始 P4-C 普通 guest 最终停在 AttributionSource source UID 校验。模块安装/启用成功，但未取得 `XC_LoadPackage` 或方法行为改变。

2026-08-19 的 A/B 差分只提供源码参考：两者 release notes 仅声明 Android 15+，没有 Android 16 运行证据。Provider 参数遍历未触达远端 AttributionSource 反序列化，OsStub UID-only 投影虽越过 source UID 校验，却立即形成 guest package/carrier UID 的 AppOps 不一致；两项均撤回。证据见 [`experiments/c-android16-ab-diff-evidence-20260819.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-ab-diff-evidence-20260819.json) 与 [`experiments/c-android16-osuid-evidence-20260819.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-osuid-evidence-20260819.json)。

2026-08-20 的 P4-C Parcel 差分改在公开 `AttributionSourceState.writeToParcel` 边界，仅对与当前 Guest Principal 同时匹配的最外层 uid/package head 重建 carrier endpoint identity，保持 guest 对象、next chain 和虚拟 PM UID 不变。干净普通 fixture 单次取得 `TARGET_READY`、`PROVIDER_OK` 与 `SERVICE_CONNECTED`。后续 API 36 `AppInstrumentation` 路由差分只把虚拟 PM 可解析 Activity 交给已有 `startActivityAms`，并对空 legacy callbacks 做兼容防护；固定无职的 PAIRIP 错误页因此稳定进入虚拟栈。最终真实 carrier 前台运行中，仅 guest `com.hello.miheapp:p0` 存活、物理 `jp.gree_ent.mushoku` 无 PID；PAIRIP 对 `com.android.vending.licensing.ILicensingService` 的四次真实连接全部失败，官方 `LicenseActivity` 呈现 “Something went wrong”，未到可玩节点。完整记录见 [`experiments/c-android16-parcel-identity-evidence-20260820.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-parcel-identity-evidence-20260820.json) 与 [`experiments/c-android16-activity-route-evidence-20260820.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-activity-route-evidence-20260820.json)。

同日的 C3-02 单变量实验只调用候选现有 `installGms(0)`，未修改代码、未混入 microG。virtual user 0 登记了宿主 Vending/GMS/GSF、ConfigUpdater 和 OneTimeInitializer；普通 guest 随后继续取得 `TARGET_READY`、`PROVIDER_OK` 与 `SERVICE_CONNECTED`。固定无职的许可请求解析到虚拟 `com.android.vending`、经 `ProxyService$P3` 启动 Vending guest；部分运行到达 licensing service 连接与请求发送。H4 进一步确认 API36 `PackageInfoFlags` 可携带 `4362076352 (0x1040000c0)`，候选旧代理的 `Integer.parseInt` 会使 Vending 崩溃；统一 `Number.longValue()` 到旧 int PM 契约后该崩溃消失，普通 guest 仍通过。但 Provider ThreadLocal 作用域、动态 PID→虚拟 UID 以及 flags+H1 组合均无法同时满足系统和虚拟 Provider，真机仍见系统 `10392↔10004` 及虚拟 Vending/GMS `10004↔10003` 等 mismatch，故这些身份方案均撤回。证据见 [`experiments/c-android16-pm-flags-caller-h4-evidence-20260820.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-pm-flags-caller-h4-evidence-20260820.json) 与 [`experiments/c-android16-flags-h1-combination-evidence-20260820.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-flags-h1-combination-evidence-20260820.json)。这不证明宿主 Google 包可再分发、自包含 split 安装、许可证或后端成功。

Android 15/API 35 Google APIs x86_64 AVD 的 P4-C arm64 观察仍停在 `NativeCore/JniHook` 经 `libndk_translation.so` 的 SIGSEGV；它不是原生 arm64 结果。宿主直启进入 Pairip LicenseActivity 也仅作基线。

结论：C 的历史候选/P4-C 证据保持原分层；P5 选择 C 后，D1 已由 GTP 自有实现闭合此前 Provider transport/session 缺口和产品 M0–M2。类型化 Provider Lease、唯一 PM 安装事实源、full vUID、process generation、Android 16 控制面兼容和双 fixture/无职真机证据见 [`experiments/d1-android16-m0-m2-evidence-20260825.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d1-android16-m0-m2-evidence-20260825.json)。这不是固定上游声明通过，也不替代 D2–D5。
无职在 D1 到达 `TAP TO START`，点击进入真实利用规约界面；HOME→Resume 保持同一 PID/界面，stop→restart 使用新 PID 和更高 generation。Vending licensing service 已连接并发送请求，但 D1 没有接受条款，也不宣称 `LICENSED`、ownership、Integrity 或条款后的完整游戏流程。
2026-08-21 的 C-G1 补充验证分离了声明环境与历史 P4-C Hook 价值。SDK 仓库提供 API 28/35 arm64 镜像，但 Android Emulator 拒绝在 x86_64 主机启动 arm64 AVD；唯一 arm64 真机是 API 36，所以 C2-01/C2-02 为 `环境阻断`，不是原样能力失败。历史 P4-C 则在 consumer ABI keep 后取得标准模块的真实 `XC_LoadPackage`、方法行为改变、特殊 user 卸载回退，以及可信清空基线上的三次普通 guest 冷启动。该结果提高 C 的 Hook donor/适配价值，但不替代声明范围、检测器或 P5 选型。证据见 [`experiments/c-g1-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-g1-followup-evidence-20260821.json)。
#### A 原样验证补充（2026-08-21）

固定 A `Lobanokivan11/NewBlackbox@2e4cb8f545ac63670c46d1f1aa1fa334ce672e32` 的有限原样证据见 [`a-p1-p2-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/a-p1-p2-followup-evidence-20260821.json)。README 要求 JDK 17，但固定源码的 Java/Kotlin 设置要求 Java 21；JDK 17 在 Bcore Java 编译阶段报 `invalid source release: 21`，JDK 22 配合未修改源码和临时属性后 Debug/Release 均成功，生成 arm64-v8a、armeabi-v7a 和 universal APK。API 36/arm64 清洁宿主 PM 无目标包时，经 A 自身 UI 导入普通 fixture，`ProxyActivity$P0` 前台运行取得 `TARGET_READY hook=ORIGINAL`、`PROVIDER_OK`、`SERVICE_BOUND`、`SERVICE_CONNECTED`；User 0/User 1 计数分别为 2/1，初步证明状态隔离。

A 设备存在 KernelSU root，因此 No Root、API 21/29/34/35、x86、device spoof、fake location、VPN 和完整声明矩阵未闭合。A release notes 称移除 Xposed，而固定源码/UI/`USER_XPOSED` 仍在；A 自身模块管理可取得 `XC_LOAD_PACKAGE` 与 `HOOK_INSTALLED`，但 `hookTarget()` 仍为 `ORIGINAL`，记为 `声明矛盾`，不是 Hook backend 通过。A 保留为 reference/donor 对照。
2026-08-21 的 B 验证保留两层证据：Windows README/JDK17 与 AIDL 路径冲突是环境阻断；POSIX 隔离环境已用固定提交成功产出多 ABI APK，并在 API36/arm64 超声明观察中完成普通 fixture 的 Activity、Provider、bound Service 与 carrier 重启后安装记录回归。证据见 [`b-p1-p2-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/b-p1-p2-followup-evidence-20260821.json) 与 [`b-posix-api36-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/b-posix-api36-followup-evidence-20260821.json)。B 的多用户、No Root、device/location/VPN 实际路径、B3-01/B3-02、固定无职和完整声明矩阵仍未闭合；BA2-09 按 release notes 记 `候选未声明/不适用`。该结果不改写为完整 B 声明通过，也不把 C 的结果抵扣给 B。

- **P1 原样构建与制品闭合：**核对固定 commit、wrapper、工具链和外部输入。C 按 `release_apk.sh` 或等价原样入口产出并核验目标 arm64 carrier；32 位不属于 C 验收。A/B 若后续启动，按各自矩阵构建 debug/release。保存依赖解析、APK/ABI/native 库、签名摘要和 SHA-256；不得修改候选后回填“原样通过”。
- **P2-C 文档声明：**在 Android 9/API 28 与 Android 15/API 35 上验证匹配的 arm64 carrier、已安装包导入、APK 路径导入、user/应用/包枚举和启动。API 35 的 x86_64/native-bridge 观察必须单独标记环境边界，不能替代原生 arm64 单元格；32 位不属于 C 矩阵。Xposed 子项必须先证明实际回调与方法行为改变，再观察 README 所列两款检测器；Android 16 另作超声明范围观察。
- **P2-B/P2-A 文档声明：**两候选分别覆盖 API 21、29、34、35、36，ARMv7a/ARM64-v8a/x86，普通 APK clone/run、两个 instance/user、无 Root、device spoof、fake location 和 VPN。B 的 Xposed 按 release notes 记为已移除/不适用；A 的 release notes 与固定源码入口冲突，记 `声明矛盾`。
- **P3 源码入口：**C 分别观察 Pine-Xposed、`installGms` 和 PM/Provider/Service 投影往返；B 观察 GMS preload 与 Account/Credential/Locale/WebView 代理；A 观察 `installXPModule`、`XposedInit` 和 native backend。真实方法行为改变且禁用后恢复，才证明 Hook backend；包安装、类名、链接或 `RegisterNatives` 均不能替代。
- **无职附加观察：**只在不修改候选、不新增 GTP 产品代码且不加载额外用户模块时记录导入、进程、首个 Activity、Unity、生命周期和实际 GMS 停点。结果的 `basis` 始终为 `target-game-observation`；成功不自动胜出，失败或不适用不单独阻断任何候选。
- **P4/P5：**P4 对所有候选只读；历史 P4-C 差分只作 `source-entry`/适配成本归档，不授权新的候选修改。P5 分别依据每个候选的 P1、专属 P2/P3、P4 改造量、来源与发布条件形成决策，不再先判固定无职可玩性闸门。

每个正向单元格至少有一次干净成功；主环境普通 APK 冷启动三次。任何核心声明要判为 `原样能力失败`，必须在匹配环境、相同固定输入和重建数据后重复三次并保留同阶段原始错误。环境缺失、秘密/签名缺失、动态制品不可取得、超声明 Android 版本、P3 入口不可用或无职失败不得伪装成核心源码硬失败。

### 基座选定后的开发和验证

D1 已完成：两个普通验证 APK 的多包注册/状态不串用、类型化 Provider Lease，以及固定无职 M0–M2。D2 完成 guest Hook Runtime、M3/H2/H3/H7；D3 完成无职实际触发的 GMS/Provider/Service 观察，但业务结果仍未闭合；D4 已闭合固定无职真实进程内日文观测、确定性规则、首条中文和生命周期回归，证据见 [`experiments/d4-android16-inprocess-translation-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d4-android16-inprocess-translation-evidence-20260831.json)；D5 执行稳定性、第二款固定游戏、多游戏共存/顺序运行和发布来源/许可证验收。


## 竞品容器路线复核

### UU：应用级 VirtualApp/VA + Unity 本地化载荷

- 运行面：`/data/user/0/com.netease.uu/virtual` 下存在 `framework/data/app/system/user/user_de` 虚拟树；采集清单记录 `addedVirtual=219`、`matchingVirtualPaths=175`、`addedFiles=5`、`processes=3`、`logs=386`。
- 控制/兼容面：静态材料命中 `com.lody.virtual.client.NativeEngine`、`InstrumentationVirtualApp`、Java I/O 与 native I/O 路径重定向；虚拟包清单包含 Vending、GMS、GSF、GSF login、Play Games。
- Hook/资源面：`libuh2.so` 命中 A64Hook/MSHook、IL2CPP bridge、Unity Text/TMP setter、AssetBundle 和 TMP/字体入口；`LocalizeConfig` 承载文本、字体、文件重定向和 AssetBundle 字段。
- 边界：这些是快照、字段和符号证据，不是每个 guest PID/命令行、Hook 安装成功率、免 Root 矩阵或性能基准。

### Kuyo/RayBox：VirtualApp 命名 + native ART Hook + 模块化载荷

- 控制/Hook 面：静态材料命中 `launchVirtualApp`/`exportVirtualApp`/`removeVirtualApp`、RayHook、Dobby/DobbyHook、ART trampoline 和 `backupAndHookNative`。
- 模块面：发现 6 个 `com.raybox.module.*` 模块，合计约 1,971,886 bytes；这些数字是 APK 清单规模，不是运行吞吐量。
- 边界：没有运行时证据闭合容器创建、guest 进程隔离、Hook 成功率、恢复或免 Root 性能。

### OurPlay/SpaceCore：carrier + provider/daemon + slot proxy

- 控制面推断：carrier 发起 launch 后进入私有 `FSystemProvider/system_process`、`DaemonService`、`ProxyContentProvider` 和 `:sc0..:sc49` slot；这是由 Manifest 拓扑和 spike 日志共同支持的架构模型。
- 静态规模：Manifest 统计 2,552 activities、5 services、52 providers、1 receiver、51 个声明进程；其中 1,250 个 proxy activities、50 个 proxy providers、50 个 `:sc*` slots。arm64/armeabi-v7a 各含 5 个 native 库（`libfcore`、`libpine`、`libshadowhook`、xcrash 组件），x86/x86_64 仅含 2 个 xcrash 库。
- 运行边界：spike 在 `Unexpected android version`、缺 proxy provider、mixed `libbinder` 后崩溃；没有目标 guest 进程、独立 guest UID 或 GMS 游戏成功证据。

竞品数字均为静态清单或采集规模，不宣称延迟、吞吐、帧率、内存或成功率。GTP 只吸收可观察接口：launch(package,user)、session、安装记录、provider/daemon 生命周期、process cell、路径映射、native loader 事件和结构化失败遥测。


## 偏离点与纠正

### 偏离一：把旧样本阻断误当成商业容器路线终止

旧 VirtualApp/AAR 的三次实验稳定复现了 Provider 路由错误：guest-visible virtual UID `10004` 与宿主 Linux UID `10379` 混用，Vending 在返回 Binder 前失败；同一基座的 0A 进程模型也不能把目标和 Vending 调度到同一实际进程。

这否定的是旧样本的身份/Provider 实现，不是应用级商业容器路线。正确动作是保留多包 VirtualApp 架构，重写 `VirtualPackageManager`、Guest Principal、Provider/Binder、进程槽和现代 PM 契约，并先用无职验收。

### 偏离二：把首轮单游戏验收误写成单游戏架构

首轮只运行无职，是为了控制变量和缩短反馈回路；安装注册表、虚拟 UID、数据目录、proxy 路由、slot 分配和 Hook 选择必须从第一版按 package/user/session 设计。第二款游戏运行和并发回归后置，不得把多包安装能力、Profile schema 或 capability 接口一并后置。

### 偏离三：把 GMS 轨道扩大为首轮前置平台

纯 AOSP x86_64 AVD 上 synthetic client 成功完成未修改 Vending 的 `bindService → onServiceConnected → checkLicenseV2`，并保留未登录的原始负结果；P01 裸机另观察到目标触发 Play Games sign-in/account UI。

这些结果只支持“存在可复核的局部调用链”。多游戏 capability 数据模型从第一版保留；首轮实证只记录无职真实触发的 InstallSource/Play Games 路径和原始结果，第二款游戏及额外 capability 的运行覆盖后置。

### 偏离四：把截图/OCR 旁路当成首轮主路径

`experiments/screen-overlay-archive/` 的 MediaProjection + OCR + 悬浮层证明屏幕辅助机制曾独立运行，但不能证明容器或进程内取文/呈现。它不进入首轮 MVP 和当前 C 证据；这不是永久排除，后续可作为独立可选 Adapter 或社区模块重新接入并建立自己的证据。

### 偏离五：把 native 载荷入口、Hook 前置验证和产品机制混为一谈

旧 probe 证明宿主 `.so` 可进入 guest；Root + LSPosed H0/H1 证明限定条件下的作用域、loader、映射和恢复。这些结果约束多游戏容器按 package/version 选择载荷的 loader seam，但没有证明文本定位、规则接线、译文呈现、免 Root 或身份/GMS。

## 证据等级

- **E0：计划/假设**——尚未运行，不能作为能力声明。
- **E1：环境事实**——设备、版本、进程或安装状态的直接观测。
- **E2：局部机制**——单一调用链或组件在受控条件下成功。
- **E3：重复机制**——控制变量重复且结果稳定，但仍非产品验收。
- **E4：产品证据**——支持矩阵内的真实端到端验收；当前没有任何“游戏已翻译/可交付”E4。

当前成果：

| 成果 | 证据等级 | 可支持的结论 | 不可支持的结论 |
| --- | --- | --- | --- |
| 用户实际使用 UU、Kuyo、OurPlay 并确认可玩 | E1 | 成熟商业产品已证明应用级容器路线具有产品可行性，可作为路线选择输入 | GTP 已复现其实现、性能或支持矩阵；静态材料揭示全部内部契约 |
| 裸机 P01 战斗画面/用户可玩性观察 | E1 | 目标游戏在该设备进入 Unity 战斗，用户报告基本可用 | 容器可玩、许可成功、已翻译 |
| 裸机 P01 Play Games UI 路径 | E1 | 目标实际触发 SignIn/SelectAccount/GamesResolution UI | 授权、ownership、后端许可、Integrity 成功 |
| 宿主 native probe 进入 guest | E2 | 存在 native 载荷入口 | Hook 已可靠、游戏已翻译 |
| 旧容器 Provider/进程失败 | E3 | 当前基座的具体改造缺口 | 所有容器路线不可行 |
| synthetic client → microG Binder | E2 | 完整系统可建立基础调用链 | 目标游戏身份链通过 |
| A/B/A/B/A installer attribution | E3 | 该环境下 PAIRIP 初始分支受安装归因控制 | Play ownership、Integrity 或长期运行通过 |
| Google APIs native bridge 加载 arm64 Unity/IL2CPP | E2 | 原版 native 输入可被该环境加载 | 翻译 Hook 已验证 |
| Root + LSPosed H0/H1 | E3 | 限定条件下的作用域、loader、映射与同 PID 恢复 | 文本 Hook、免 Root loader、身份/GMS或产品交付 |
| OCR/MediaProjection 历史旁路 | E2 | 屏幕辅助机制曾独立运行，可作为未来可选 Adapter 的研究输入 | 当前进程内 C 证据或首轮 MVP 已通过 |

## P5 代码母体决定

截至 2026-08-23，候选比较结果为 **C → A → B**。项目明确为无商业运作计划的独立开源项目，并接受 GPLv3，因此 P5 选择 C `Monster-GM/sandbox@0a4d3d4` 作为 GPL-3.0 受控 fork 的开发起点；A/B 保留为 donor/reference。该选择衡量现有运行证据和已知改造边界，不是功能总分，也不改变 C → B → A 的历史验证资源优先级。

C 固定上游的完整声明矩阵、API28/35 原生 arm64 和两款检测器仍未闭合；这些保持候选历史事实。GTP 受控 fork 已在 D1 重写 Provider/Binder/process-session 并通过产品 M0–M2，但选择和开发结果不会回填为上游原样通过，也不授权伪造后端结果。

来源管理按独立开源社区惯例执行：C 根 GPL-3.0 作为项目发布路线，保留上游 revision、LICENSE/NOTICE 和修改记录；明确冲突的非标准许可证材料与来源不明二进制在发布前替换、排除或向上游补证；发布制品形成前生成 SBOM。普通开发不以律师审阅或逐个普通源码文件证明独立权属为前置，真实权利争议再升级处理。

首个可发布版本只承诺 Android 16/API 36、`arm64-v8a`，D1–D5 的产品正向结论必须在该矩阵内闭合。C API 28/35 原生 arm64 继续作为上游声明环境未知与未来扩展输入，不再是母体选择、D1 启动或首发发布的硬门槛；这不把对应候选单元格回填为通过。

## 当前研究决策

- Stage 0、V0、P5、D1、D2、D4 与 D5-G1 至 G5 已完成；受控 GPLv3 fork 位于 `runtime/`，A/B 保留为 donor/reference。首发身份固定为 `top.jwyihao.gtp.runtime` 0.1.0，GitHub Releases 为官方 APK 权威渠道；D3 的服务业务结果仍未闭合，D5-G6 因没有第二款真实游戏输入保持非阻断环境缺失。
- 首发矩阵为 Android 16/API 36、`arm64-v8a`；D1 已闭合双 fixture 多包不变量、Provider Lease 和无职 M0–M2。
- D2 已完成不依赖 Xposed 类型的 Hook Runtime、固定无职版本/签名/双库身份拒绝、TextMeshPro selector、无副作用 Java/native Hook、禁用控制与新 process generation 重新注册；其成功不替代 D3 或 D4 证据。
- D4 已在固定无职版本上闭合 Unity/IL2CPP 进程内文本观测、`TAP TO START` → `点击开始` 的确定性 Rule Pack 命中与 CJK 呈现、native/Java 递归与生命周期探针，以及三轮冷启动、每轮五次 HOME → carrier foreground → target foreground、force-stop 后新 PID/session/generation 重启。D5-G5 又在空数据稳定包名、项目签名和 release/R8 制品上复验普通 fixture、Adapter 与 `TEXT_REPLACED`，关闭来源、签名和载荷门槛；该结果仍不替代 D3 后端结论。结构化证据见 [`experiments/d4-android16-inprocess-translation-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d4-android16-inprocess-translation-evidence-20260831.json) 与 [`experiments/d5-g5-final-release-identity-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d5-g5-final-release-identity-evidence-20260831.json)。
- 无职已到 `TAP TO START` 和利用规约界面，HOME→Resume、stop→restart、新 generation 与 D4 前台生命周期回归通过；未替用户同意条款，因此不声明条款后的流程、完整翻译或完整游戏可玩性。
- D1 观察到 Vending licensing service 连接和请求发送，但不推导 `LICENSED`、Play ownership、Integrity 或 D3 GMS 通过。
- D3 已完成 transaction-scoped Service BindingLease、冻结 Vending/GMS/目标摘要和未修改 microG Vending synthetic 服务端分派；服务端原样记录未登录并抑制负结果。真实无职路径记录 license reporting 请求错误、Play Games 空账户/sign-in-required、Resolution/SignIn Activity 回到 Unity；目标所需业务结果尚未闭合，不能把 D4 中文结果写成 D3 或后端成功。
- D5-G1 至 G5 已关闭来源、未知资产、稳定 applicationId、仓库外项目签名、SPDX SBOM/NOTICE 和最终发布载荷门槛。核心测试、全量 arm64 debug/release 构建、空数据普通 fixture 与固定无职 D4 `TEXT_REPLACED` release/R8 回归通过。D5-G6 因没有独立真实第二款游戏输入保持非阻断环境缺失；性能继续只记录基线，第二游戏兼容仍不得宣称。
- D5-G1 至 G5 已关闭。稳定 RSA-4096 项目私钥与口令分离保存在仓库外，公开证书 SHA-256 为 `31148845082c2904b528e212fbc7c1c635fb12ff426f8b24740dbdf71ee65ee4`。最终 `top.jwyihao.gtp.runtime` 0.1.0 arm64 APK SHA-256 为 `6f95c82f98642e75835a725de761403e3b7d7bdf9382577e6f40c50aac0fbdf9`，v3 签名、载荷/SBOM/NOTICE/禁入成员重扫通过；空数据新包名真机回归取得普通 fixture 核心契约与固定无职 generation 7 的 `OBSERVER_READY`、`ADAPTER_READY`、`TEXT_REPLACED TAP TO START → 点击开始`。证据见 [`experiments/d5-g5-final-release-identity-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d5-g5-final-release-identity-evidence-20260831.json)。D5-G6 因没有独立真实第二款游戏输入保持非阻断环境缺失，fixture 不得替代；D3 原始负结果和未取得 `LICENSED`/账号授权/ownership/Integrity 的边界不变。
- 截图、OCR、MediaProjection、overlay 不进入官方 H4–H7；社区用户模块仍按开放责任模型运行。
