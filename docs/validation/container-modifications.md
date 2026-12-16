# 多游戏共存容器路线与无职首轮验收

## 状态

**产品容器从第一版起支持多游戏共存安装；首轮只验收无职转生一款。** 同一 virtual user 可以登记多个 package 的 base/split、虚拟 UID、隔离数据目录、Game Profile 和安装来源；停止一个 guest 不删除其他安装。首轮运行、生命周期、GMS 和翻译验收仅使用固定 `jp.gree_ent.mushoku`，不要求第二款游戏运行，也不要求多个游戏并发运行。

长期路线固定为成熟商业产品同构的应用级 VirtualApp 容器：独立 virtual system server/provider/daemon、Virtual Package/Activity/Service/Content 管理器、proxy 组件和可复用 process slot 池。它不是单包专用 runner；首轮只限制验收样本，不限制产品的多游戏安装模型。

## 冻结基线

- carrier commit：`0f9165454ef78c7be65ae06a69ec5ac0536a770e`；
- 目标 base/split 摘要见 `../initial-plan.md`；
- microG 固定发布物见 `gms-detection-contracts.md`；
- Android 16 arm64 真机；
- 原始失败证据：`../experiments/stage0-result.md` 和对应 JSON。

候选选择阶段的 P1–P5 已结束；历史上不得修改候选或新增 GTP 产品代码来帮助 P1、P2、P3 或目标观察通过，P4 对所有候选保持只读。P5 已选择 C；下文历史 P4-C 差分继续作为 `source-entry`/适配成本证据，不能回填为固定上游原样能力。真正的产品改造从受控 fork 的 D1 开始。

## 代码母体状态与静态候选

产品拓扑已经确定为应用级、多游戏 VirtualApp；**P5 已选择 C `Monster-GM/sandbox@0a4d3d4` 作为 GPL-3.0 受控 fork 的开发起点。** A/B 固定提交保留为 donor/reference；C 的历史隔离分支、B 的 Windows 环境阻断与 POSIX 原样构建/有限运行证据、A 的有限原样运行证据仍须分层保存。C → B → A 只表示历史验证资源优先级，固定无职成功或失败都不改变既有选择或证据状态。

| 路线 | 固定静态对象 | 可见材料 | 未证实项与主要风险 |
| --- | --- | --- | --- |
| A：Loban Xposed-first | `Lobanokivan11/NewBlackbox@2e4cb8f` | `USER_XPOSED`、legacy Xposed 加载链、Dobby/LSPlant 链接 | `xposed.cpp` 的实际 Hook backend 未闭合；compile 35/target 28；第三方逐文件来源待审计 |
| B：Mametchi/ALEX 现代容器-first | `Mametchi@0be843c`、ALEX `@89b5983` | Account/Credential/Locale/WebView/GMS preload 与服务代理差分 | Xposed 已移除，需另接 Hook；compile 35/target 28；Android 16 和 M0–M4 未证实 |
| C：Monster Pine-Xposed-first | `Monster-GM/sandbox@0a4d3d4` | PineXposed、BXposedManager、AIDL/service、`loadXposed → loadModule/onPackageLoad` | GPL-3.0、旧代际、Pine/第三方来源和 Android 16 风险；M0–M4 未证实 |

`LSPlantPro@2d28527` 是 LGPL-3.0 的 VA-adapted LSPlant 组件，不是容器；`itzgeniusboy/NewBlackBox` 的 Xposed 接线含 Optional/注释路径，暂不采用。C 从固定提交建立受控 fork；实际进入发布物的材料按独立开源社区惯例保留 revision、LICENSE/NOTICE、修改记录与 SBOM，明确冲突的非标准许可证材料和来源不明二进制在发布前替换、排除或补证。GTP 始终拥有 `VirtualPackageManager`、Guest Principal、Kernel Identity、Provider/Binder、安装记录和进程代次接口。

### C 历史实证与三候选当前输入

2026-08-18 的 C-G1 原始证据归档于 [`../experiments/c-g1-evidence-20260818.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-g1-evidence-20260818.json)：目标 arm64 carrier 构建、两种导入、两个虚拟 user 和状态持久化成功；原始普通 guest 停在 AttributionSource source UID 校验，Pine Hook 激活未闭合。

2026-08-19 的 Provider 参数与 OsStub UID-only 试验分别因未触达远端反序列化或形成 guest package/carrier UID 的 AppOps 不一致而撤回。2026-08-20 保留的 P4-C Parcel 差分使用公开 `AttributionSourceState.writeToParcel` seam，仅在 API 36 为与当前 Guest Principal 匹配的最外层 parcel head 同步投影 carrier package/UID，并保持 guest 对象、next chain 与虚拟 PM UID 不变。后续保留的 `AppInstrumentation` 路由仅在 API 36 将虚拟 PM 可解析 Activity 送入现有 `startActivityAms`；稳定 transaction 消息码与空 callbacks 防护避免不可达 hidden-field 依赖。最终普通 guest 真实前台运行取得 `TARGET_READY`、`PROVIDER_OK` 和 `SERVICE_CONNECTED`；签名 APK SHA-256 为 `691ebd47a9b57158740507d1867f1d8b7b3b6f98acd7f7e43c94cf697153b7db`。证据见 [`../experiments/c-android16-parcel-identity-evidence-20260820.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-parcel-identity-evidence-20260820.json) 与 [`../experiments/c-android16-activity-route-evidence-20260820.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-activity-route-evidence-20260820.json)。

同一无用户模块状态下，固定无职 v1.0.8 导入成功，guest 进程创建并加载 Unity/IL2CPP；官方 `LicenseActivity` 已稳定进入虚拟 Activity 栈。未安装虚拟 Google 包的先行观察中，PAIRIP 对 `com.android.vending.licensing.ILicensingService` 的四次连接均因服务未解析而失败，前台呈现官方 “Something went wrong” 页；这只是 C3-02 之前的基线停点。

随后 C3-02 在不改代码、不混入 microG 的条件下调用候选现有 `installGms(0)`。virtual user 0 登记宿主 Vending/GMS/GSF、ConfigUpdater 和 OneTimeInitializer；固定无职的许可请求解析并启动虚拟 Vending，部分运行到达 licensing service 连接/请求发送。H4 消除了真实 Vending 的 64 位 PM flags `NumberFormatException`，但 Provider transport/session identity 仍未闭合。固定无职未到可玩节点只是一条 `target-game-observation`，不构成候选阻断或上游声明失败。证据见 [`../experiments/c-android16-pm-flags-caller-h4-evidence-20260820.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-pm-flags-caller-h4-evidence-20260820.json)。
2026-08-21 的 C 补充证据见 [`../experiments/c-g1-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-g1-followup-evidence-20260821.json)。API 28/35 原生 arm64 声明单元格为环境阻断；历史 P4-C consumer ABI keep 后取得真实 Xposed 回调、方法行为改变、卸载恢复和三次普通 guest 冷启动。该结果只提高 C 的 source-entry/适配价值，不回填声明范围或检测器结果。
2026-08-21 的 B 证据分为 Windows 环境阻断与 POSIX 补充两层：固定工作树干净；Windows 原样入口受 JDK/Java21 与 AIDL 注释路径阻断，但 Ubuntu 24.04 隔离环境已成功产出可追溯多 ABI APK，并在 API36/arm64 超声明观察中完成普通 fixture 的 Activity、Provider、bound Service 与 carrier 重启后安装记录回归。B3-01/B3-02、完整声明矩阵、User 1、No Root、device/location/VPN 实际路径和固定无职仍未闭合。证据见 [`../experiments/b-p1-p2-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/b-p1-p2-followup-evidence-20260821.json) 与 [`../experiments/b-posix-api36-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/b-posix-api36-followup-evidence-20260821.json)。A 的证据见 [`../experiments/a-p1-p2-followup-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/a-p1-p2-followup-evidence-20260821.json)：JDK 22 下未修改源码生成多 ABI Debug/Release APK，API 36/arm64 普通 fixture 有限 clone/run 与 User 0/User 1 初步状态分离可达；No Root、完整声明矩阵和实际 Xposed 方法 Hook 未闭合。两者均不能由 C 的结果抵扣，基座仍未选定。


## 多游戏容器与首轮 guest 边界

容器从第一版就必须拥有通用的多包数据模型；本轮只把一个目标 package 跑通：

- `VirtualPackageManager` 以 `(virtualUserId, packageName)` 为主键保存证书、version、base/split、installer attribution、稳定虚拟 UID、数据目录、native/resource 路径和 Game Profile；核心不得持有全局 `targetPackage`；
- carrier/游戏库负责导入、安装、卸载和选择已登记游戏；安装多个游戏不要求本轮运行第二款游戏；
- 控制面负责按 package/user 创建和停止 guest session，必记实际 session 路由、host PID/UID/PPID、进程代次、进程槽和失败阶段；Guest Principal、Host Kernel Identity 及其他身份分层字段仅在启用诊断 profile 时附加，缺失不淘汰候选。
- 每个 guest 使用独立 process cell、ClassLoader/Resources、数据目录和逻辑 Guest Principal；不同 package 不共享 client 配置。
- proxy Activity/Service/Provider、PackageManager 视图、路径重定向和 Hook 选择都按 `(virtualUserId, packageName, session)` 路由；运行时可通过可追踪 Runtime Identity Projection 将 guest package/UID/user、Provider authority 或 PM 视图投影到宿主/proxy 服务，并在返回 guest 时恢复语义。
- 虚拟用户内的 Vending/GMS/GSF/Play Games 兼容包作为共享虚拟安装面存在；caller/package/UID/AttributionSource/signature/service 视图、代理返回值和映射方式由具体实现与端点契约决定，相关字段可作为诊断资料。
- Native Loader 在 guest 内幂等初始化，首轮先确认固定目标的 `libunity.so`/`libil2cpp.so` 发现、映射和生命周期；
- 截图翻译、MediaProjection、OCR、悬浮层和图片翻译不进入首轮官方 first-class API；后续可作为独立可选 Adapter 或用户模块接入。首轮官方翻译只走 guest 内 Engine/Hook Adapter。
## Runtime Identity Projection 契约

容器可以采用成熟 VirtualApp 类项目常见的运行时身份投影：Guest Principal 经 `MethodParameterUtils`/proxy 等路由转换为 package、UID、user、Provider authority、PackageManager 或 installer attribution 视图，再由 `ContentProviderStub` 等承载层恢复 guest 语义。投影和替换视图属于实现模式，不构成候选、功能或发布门槛。

host Kernel Identity、Guest Principal、投影前后字段、规则版本、接收方、调用链、端点观察和后端结果可以保存为可选诊断资料；缺失任一字段不单独改变候选或功能结论。

- 允许某个实现返回虚拟的 installer/package/UID 视图，只要其来源和接收方明确、不会被写成真实系统安装/内核凭据，并且与实际服务结果分开记录。固定返回 `com.android.vending`、GMS proxy 或类似静态行为本身不能证明 Play ownership、许可证、账号授权或 Integrity。
### Provider transport/session 架构缺口

2026-08-21 的只读 synthetic 红环核对了 Android 36 `ContentProviderClient`/`AttributionSource` 接收校验与 C 的真实 Provider 获取链。候选现有接口没有共同传递 authority、发送方 Guest Principal、接收方 Kernel UID/PID、Provider 进程/代次、transport Binder 和回传 caller policy；`callingBUid` 在进程配置创建时一次性固定，不能代表每条 Provider transport。结论是 `no-reachable-per-transport-session-seam`，不实施新 P4-C 差分；若 C 后续作为基座，必须在 GTP 自有 D1–D3 Provider/Binder/process-session 契约中重写并建立独立红环。证据见 [`../experiments/c-android16-provider-session-seam-evidence-20260821.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-provider-session-seam-evidence-20260821.json)。
### GTP Provider Lease 设计输入

ADR 0003 将 Provider transport/session 重写收敛为 GTP 自有的类型化、线性 Provider Lease 模块。外部 caller 只提交已签发的 guest session reference、封闭的 system/virtual target 和 Provider operation；模块内部绑定 authority、Guest Principal、发送/接收 Kernel Identity、Provider/transport generation、Binder transport、端点投影及 return-caller policy。`close`、Binder death、Provider restart 或 guest session 结束均使旧 lease 失效；错误 UID/PID、错误 kind、跨 guest reply、旧代次和未知送达状态必须结构化失败，不能返回默认值或自动重放非幂等调用。

该模块是 D1–D3 的产品契约和 synthetic Provider 红环测试面，不是候选 P4-C 局部补丁。system Provider 与 virtual Provider 使用不同 adapter/policy；GTP 不修改 Guest Principal 事实来迎合宿主 UID，也不由该模块生成 LICENSED、Play ownership、账号授权或 Integrity 结果。


## 竞品容器路线与可观测指标

下表只比较容器控制面、guest 运行面、进程/存储隔离和 native 装载；竞品的截图/OCR 机制不属于本轮 GTP 官方路线，但不构成对未来可选 Adapter 或用户模块的能力禁令。

| 产品 | 技术路线 | 已观察功能 | 可量化指标 | 证据边界 |
| --- | --- | --- | --- | --- |
| UU | 应用内 VirtualApp/VA：`virtual` 文件树、虚拟包/PM、Instrumentation、NativeEngine | guest `data/app`、system/user 树；Java/native I/O 重定向；IL2CPP/Unity 文本、AssetBundle、TMP/字体入口 | 采集清单 `addedVirtual=219`、`matchingVirtualPaths=175`、`addedFiles=5`、`processes=3`、`logs=386`；虚拟 GMS 包含 Vending、GMS、GSF、GSF login、Play Games；`LocalizeConfig` 含文本/字体/重定向/AssetBundle 字段；`libuh2.so` 命中 A64Hook/MSHook、IL2CPP bridge 和 Unity setter 符号 | 静态/快照证据未闭合每个 guest 的实际 PID/命令行、Hook 安装与执行、免 Root 矩阵和性能 |
| Kuyo/RayBox | VirtualApp 命名路线 + RayHook native/ART Hook + XposedCompat 模块 | `launchVirtualApp`/`exportVirtualApp`/`removeVirtualApp`；独立模块 APK；native Hook 与 Java Hook 分层 | 发现 6 个 `com.raybox.module.*` 模块，合计约 1,971,886 bytes；`libraybox.so`/`librayhook.so` 命中 Dobby/DobbyHook、ART trampoline、`backupAndHookNative` | 主要是静态反汇编/ELF 证据；容器创建、进程隔离、Hook 成功率、性能和免 Root 运行未闭环 |
| OurPlay/SpaceCore | carrier → `FSystemProvider/system_process` → `DaemonService` → `ProxyContentProvider`/`:sc0..:sc49` slot | 启动请求、daemon/provider 生命周期、proxy Activity、slot/process 命名和 native 兼容层 | Manifest 统计 2,552 activities、5 services、52 providers、1 receiver、51 个声明进程；其中 1,250 个 proxy activities、50 个 proxy providers、50 个 `:sc*` slots；arm64/armeabi-v7a 各 5 个 native 库（含 `libfcore.so`、`libpine.so`、`libshadowhook.so`），x86/x86_64 仅 2 个 xcrash 库 | spike 在 `Unexpected android version`、缺 proxy provider、mixed `libbinder` 后崩溃；没有目标 guest 进程、独立 guest UID 或 GMS 游戏成功证据 |

竞品给 GTP 的可复用对象是**可观察接口**：`launch(package,user)`、guest session、安装记录、provider/daemon 生命周期、独立 process cell、路径映射、native loader 事件和结构化失败遥测；不复用闭源 `fcore`/`pine`/`shadowhook`、私有 payload、商业插件或未经逐文件审计的代码。上述数字是静态清单/采集规模，不是吞吐量、延迟、成功率或性能指标。
## 修订后的开发难度画像

难度等级不是工期承诺：`M` 表示已有直接机制证据、主要是受控实现；`L` 表示一个跨版本深模块或一个新引擎适配族；`XL` 表示需重建多组 Android/GMS 契约；`XXL` 表示多个 XL 轨长期共同演化，且每个 Android、Play 服务、引擎和游戏版本都会产生维护矩阵。

| 路线 | 现有可复用面 | MVP 必须拥有/重写 | 决策 |
| --- | --- | --- | --- |
| 继续修补旧 VirtualApp/AAR | guest 安装、组件代理、stub、IO 重定向、native loader seam | 身份模型、Provider、Binder/Service、进程模型、现代 PM；还需清除损坏 Hook 栈 | **否决为主线**；只作失败基线 |
| 未经候选原样验证的整体 fork BlackBox/NewBlackbox | 大量系统代理和 AIDL 参考面 | Android 现代契约、来源治理、身份和进程语义 | **尚未选为主线**；A/B/C 已完成 V0，可进入 P1–P5；选定具体引入方式后按实际范围完成许可证与来源审查 |
| 自有应用级多游戏 VirtualApp 容器 | 商业产品共同的控制面、虚拟 PM、代理组件、路径重定向和 slot 池形态 | 多包安装注册表、虚拟 UID/数据隔离、Provider/Binder、进程槽、现代 PM 和 native loader | **MVP 主线**；首轮只运行无职 |
| 全面 clean-room Kernel | 可拥有完整接口和身份模型 | PM/AM/Provider/Binder/GMS 全面契约 | **仅作失败转向**；不与主路线并列 |
| 系统级 Android cell | 真实 Linux UID 和 framework 语义 | 镜像、启动、GPU/音频/输入、资源与更新 | **不作为当前主路线** |

这些表面积数字只用于说明竞品容器内部规模，不是 MVP 任务清单；多游戏共存安装是容器设计要求，第二款游戏运行和多游戏并发运行不是首轮验收要求。

## 基座选定后的 D1–D5 产品边界与 MVP 三层

| 层 | MVP 责任 | 明确不做 |
| --- | --- | --- |
| substrate | 多包安装注册表、虚拟 PM、每包 UID/数据目录、组件代理、process slot、窗口输入和目标实际 GMS 路径 | 第二款游戏运行验收、多个 guest 并发运行、全 capability 平台 |
| Engine/Hook Adapter | 固定目标 `libunity.so`/`libil2cpp.so` 发现、装载、生命周期和禁用恢复 seam | 首轮实现其他引擎或为第二款游戏做兼容回归 |
| Game Profile/Rule Pack/Rule Source | 多包可匹配的 package/version/signature/build 信息、来源元数据、固定文本映射和用户启用的开放模块记录 | 任何曾加载用户模块的运行均不进入官方兼容或 A/B/C 证据；官方路径不得把 Runtime Identity Projection 冒充 host Kernel Identity、真实端点 caller credential、许可证或 Integrity，原件摘要不匹配时撤销基线资格，不把截图等旁路纳入首轮 C 证据 |

普通规则文件只由确定性匹配器执行，不包含可执行代码，也不请求 Hook。用户显式启用模块后，可自行加载脚本、DEX/JAR、native `.so`，使用绝对偏移、原始 Hook、模式、补丁或自己的取文/呈现逻辑。任意进程内模块按拥有目标进程地址空间和实际 Linux UID 权限的受信代码处理；作用域和 loader 是正常注入路由，不是恶意代码隔离。官方证据只接受从干净进程启动、从启动到停止全程未加载任何用户模块，制品摘要由模块权限之外的可信主体复核，且 guest 可写状态从该主体维护的可信干净快照重建、清空后由官方路径初始化，或在必须保留时完整记录每项输入的来源与摘要并由同一可信主体复核的运行。任何曾加载用户模块的运行及后续未恢复可写状态基线的无模块运行均为用户模块环境观察；safe mode、进程重启和重新导入 APK 不能单独恢复基线。官方 Adapter 复核是官方兼容性检查，不是用户模块能力白名单；watchdog、安全卸载和重启只作尽力恢复。

容器 M0–M4 的目标是形成一条可复现的“多包注册 → 目标 guest 启动 → Unity 渲染 → 生命周期恢复 → native loader”链；它是单游戏运行验收切片，不是单游戏架构。容器链通过后，在同一 guest 接入文本 ID/固定特征映射，并通过平台提供且与目标版本绑定的 Engine/Hook Adapter 的 Unity/TMP 或其他版本绑定进程内呈现 seam 显示首条固定中文。截图、OCR、MediaProjection、overlay 等屏幕辅助机制不进入首轮官方 C 证据，但不永久排除；用户模块可自行选择这些机制并单独记录证据。

## 产品边界与首轮验收范围

- 产品容器支持同一 virtual user 下多个游戏共存安装、独立安装记录、虚拟 UID、数据目录、组件路由和 Game Profile；
- 首轮只匹配并运行 `jp.gree_ent.mushoku` 的固定版本和已核对 base/split；不验证第二款游戏运行或多游戏并发；
- 首个可发布版本只承诺 Android 16/API 36、`arm64-v8a` 真机；D1–D5 的产品正向声明均须在该矩阵内闭合。API 28/35 和其他 ABI 只保留为上游声明证据或未来扩展输入；
- 只记录目标真实触发的 GMS/Play 路径、端点调用和真实结果；Host Kernel Identity、Guest Principal、投影字段/接收方、原始调用链和端点观察仅在启用诊断 profile 时附加，缺失不淘汰候选。许可、账号、Games 或 Integrity 结果允许真实失败。
- 官方实验基线从干净进程启动且全程不加载用户模块；每次基线运行由模块权限之外的可信主体复核制品摘要并重建、清空或完整复核 guest 可写状态。身份投影、caller/package/UID/AttributionSource/signature/service 视图不影响该实验状态分类。
- 首轮官方产品不承诺任意 APK、第二款游戏、Android 15 及更早版本或其他 ABI 的运行兼容性，也不把未显式启用的模块纳入 guest；32 位不属于当前产品方向。用户显式启用的模块可以按自身 loader/substrate 使用任意脚本、DEX/JAR、native Hook、地址/偏移、模式、补丁或屏幕辅助机制。当前同 UID 拓扑将其视为受信进程内代码，不宣称对恶意模块隔离 carrier、其他 guest 文件或原件存储；任何曾加载用户模块的运行均不自动成为、也不得进入官方兼容性或 A/B/C 证据。
- 冷启动耗时、峰值 RSS、帧率和重连延迟在首轮只采集，不设置未经实测的硬阈值。

## D1–D4 首轮运行验收顺序

M0/D1（`通过`）：两个普通 fixture 已验证通用安装注册表/虚拟 PM 按 `(virtualUserId, packageName)` 保存证书、版本、base/split、installer attribution、full vUID、数据/native/resource 路径和 Game Profile；A 更新/卸载不改变 B，user 0/1 记录和数据路径分离。固定无职 base+arm64 split 的版本、签名、摘要、Vending attribution 和 vUID 已持久化。

M1/D1（`通过`）：固定无职由同一多包接口导入并分配 guest slot；`libunity.so`/`libil2cpp.so`、PM/AM/Service/Provider、GMS/GSF/Vending 路由和持久 process generation 均可观察。system/virtual Provider 已 clean cutover 到类型化 Provider Lease；7 个 JVM 测试和 Android 双 fixture 覆盖种类隔离、跨 guest、generation、death/restart、不确定交付、close 和并发 lineage。

M2/D1（`通过`）：无职冷启动到 `TAP TO START`，点击进入真实利用规约界面但未同意；HOME→最近任务→Resume 保持同一 PID/界面，虚拟 stop 结束旧 PID，restart 使用新 PID 和更高 process generation 并重新到达标题页。结构化证据与截图见 [`../experiments/d1-android16-m0-m2-evidence-20260825.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d1-android16-m0-m2-evidence-20260825.json)。

M3/D2（`通过`）：受控 guest 内的 substrate-neutral Hook Runtime 已幂等观察 `libunity.so`/`libil2cpp.so`，按固定 package/version/signature/profile/metadata/build ID/SHA fail closed；generation 180 完成 TextMeshPro `TMP_Text.set_text(System.String)` 解析、native recursion probe 与 Java onResume probe，generation 190 禁用控制仍启动且无回调，generation 196/201 重新注册双库 observer。secure Keyguard 的 STOPPED 生命周期边界采用只在 Activity Resumed 时消耗的等待预算处理。结构化证据见 [`../experiments/d2-android16-hook-runtime-evidence-20260828.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d2-android16-hook-runtime-evidence-20260828.json)。

M4/D3：只沿无职实际触发路径验证 InstallSource、Vending、Play Games、Account、GMS/Provider/Service 的端点调用和真实结果；不得把投影视图、包/UI 出现或 installer attribution 写成 Play ownership、许可证或 Integrity 成功。
本轮真实无职前台路径已观察：Unity Activity 保持前台，许可服务连接后 license reporting 请求报错；Play Games 返回空账户/sign-in-required，Resolution/SignIn Activity 后回到 Unity；GMS/GSF/Vending Provider/Service 路由可见。以上只闭合“真实调用与原始结果记录”，不证明目标所需业务完成、`LICENSED`、账号授权、ownership 或 Integrity；因此 M4/D3 仍未通过。

D4（`通过；发布载荷门槛已由 D5-G5 复验`）：在 D1/D2 已验证的固定无职 guest 上，H4 取得可人工核对的真实运行时文本；H5 由版本绑定 Adapter 按固定规则命中并在 Unity/IL2CPP 进程内呈现首条中文；H6 完成三轮冷启动、每轮五次 HOME → carrier foreground → target foreground、force-stop 后新 session/PID/process generation 重启；H7 复核 guest loader 驱动的结构化 Hook/Rule Pack seam。D5-G5 又在空数据 `top.jwyihao.gtp.runtime` 0.1.0、稳定项目签名和 release/R8 载荷上复验普通 fixture、Adapter 与 `TEXT_REPLACED TAP TO START → 点击开始`；SPDX SBOM/NOTICE 与禁入成员重扫通过。D3 的 GMS/许可证业务结果仍单独未通过；D5-G6 因没有第二款真实游戏输入保持非阻断环境缺失。OCR/overlay/MediaProjection 和用户模块结果不得替代官方证据。

上述是无职首轮运行验收，不是多游戏安装能力的完整验收；多包模型、包键以及正常容器路由/数据命名的隔离不变量必须从实现接口中成立，但不增加第二款游戏回归测试。这些接口不变量不构成对同 UID 恶意进程内模块的安全隔离声明。

## 多游戏运行验收（首轮后）

首轮通过后，再逐步验证第二款游戏、不同引擎/GMS capability、多个 guest session 和并发策略。多游戏共存安装不是首轮后才设计的能力；后置的是运行兼容性和回归覆盖。不得用无职单一样本宣称所有已安装游戏兼容。

## MVP 已知缺口

| ID | 当前观测 | 当前处置 |
| --- | --- | --- |
| C-M01 | 旧 Provider stub 在 Android 16 AttributionSource 校验前失败 | `已闭合 D1`：system/virtual Provider 经类型化 lease 和端点专用投影完成双 fixture 往返 |
| C-M02 | 旧虚拟 Vending/GSF/GMS 初始化与 Provider/Service 链失败 | `D3 真实路径已观察，业务结果未闭合`：D1 已到固定无职 Vending 连接/请求；D3 又完成 transaction-scoped Service BindingLease、冻结输入复核和未修改 microG synthetic `checkLicenseV2` 原始负结果。解锁后真实无职路径到达 Unity、Vending license reporting 与 Play Games sign-in-required，并返回 Unity；当前仍有许可报告错误、空账户和未闭合的目标业务结果 |
| C-M03 | 旧 VAMS 以 processName/appId 分配，代次易串用 | `已闭合 D1`：full vUID、package/user/session、持久 generation 与 stop/restart 代次验收通过 |
| C-M04 | 旧 Hook 栈有 JNI/打包缺口 | `已闭合 D2`：不依赖 Xposed 类型的 Hook Runtime、generation-bound LibraryReady、固定 Unity/IL2CPP Adapter、禁用与版本拒绝已通过 |
| C-M05 | 旧实现固定 Vending installer 且只保存 base | `已闭合 D1`：唯一 PM 事实源保存 base/split、真实 installer attribution、签名、版本、vUID 和路径/Profile |
| C-M06 | 上游/竞品在 Android 16 控制面崩溃 | `D1 已修复已触发项`：broadcast completion、Connectivity calling package、external service calling package；D2–D5 继续结构化记录新失败 |

## 材料与拓扑决策

- 采用 UU/Kuyo/RayBox/OurPlay/SpaceCore 共同呈现的应用级 VirtualApp 容器形态；
- 旧 VirtualApp/AAR 只保留可复现实验和行为参考，不再累积式修补；A/B/C 已完成 V0 最小静态冻结。候选按 P1–P5 选择开发起点，产品功能与工程证据在 D1–D5 形成；实际迁入/发布前再审计所选范围。
- `VirtualPackageManager`、安装注册表、虚拟 UID/数据隔离、Provider/Binder、进程槽和现代 PM 契约由本项目拥有并重写；
- AOSP 派生接口优先直接取得，商业产品的代理矩阵和 slot 池只作为行为/规模参照；
- 首轮只运行无职，但任何核心接口不得硬编码 `jp.gree_ent.mushoku`；
- `BindingLease` 可以选择容器侧路由并携带 Runtime Identity Projection、caller/package/UID/signature/service 替换视图或代理返回值；这些由端点契约决定，不构成准入或停止条件。
- 竞品的 `fcore`、`pine`、`shadowhook`、RayHook 和 UU 私有 payload 不作为默认依赖；
- 每个实验只改变一个处理变量，失败保留真实错误，不通过日志字符串或全局硬编码“修复”。


## 产物要求

每个首轮实验新增一份 JSON：固定目标输入、环境、唯一处理变量、实际观测、判定和回滚状态。总结文档只引用 JSON，不粘贴完整 logcat；第二款游戏运行和多游戏并发矩阵后置。
