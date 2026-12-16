# 多游戏 GMS/Play capability 数据模型与无职首轮检测

## 状态

**产品数据模型多游戏化，首轮检测单游戏化。** Game Profile 和 GMS capability schema 从第一版按 package/version/signature 设计，可服务同一 virtual user 中的多个已安装游戏；本轮实证只服务固定版本 `jp.gree_ent.mushoku`（versionCode `828343`）。不把第二款游戏运行、并发或完整 GMS 平台设为首轮前置。

已完成的局部结果包括 installer attribution A/B/A/B/A、纯 AOSP x86_64 上未修改 microG Vending 的 synthetic Binder 基线，以及 D1 Android 16 真机中的真实官方 Vending licensing service 连接与请求发送。D1 没有替用户同意目标条款，也未记录受保护许可证结果；未修改 microG 上的目标完整身份链、真实账号、后端许可、资源授权和 Integrity 仍由 D3–D4 验收。

2026-08-30 的 D3 验证在同一 API 36/arm64 设备上复核冻结 Vending/GMS/目标摘要，并把 Service bind/peek 接入 transaction-scoped BindingLease。synthetic fixture 到达未修改 Vending 的 `checkLicenseV2`；服务端原样记录用户未登录并抑制负结果，未向客户端交付回调。解锁后从真实 carrier 前台点击无职：目标 Unity Activity 保持前台；LicenseClient 连接 Vending 后记录 license reporting 请求错误；Play Games GAMES 请求到达，microG 返回空账户/sign-in-required，Resolution/SignIn Activity 到达后返回 Unity。真实目标路径已观察，但目标所需业务结果尚未闭合，故 D3 仍未通过。证据见 [`../experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json)。

## 统一输入

- 目标包：`jp.gree_ent.mushoku`，versionCode `828343`；
- 原版 base/split SHA-256：见 `../initial-plan.md`；
- microG：`v0.3.15.250932`，commit `352f2d72fa52c6c3c4fdd79d575a071a0da72ad1`；
- Vending SHA-256：`a973e0235a2829773a4faf36d235d5f703d1c04a2adff674ebaa535a2e78f937`；
- GMS SHA-256：`52597e77fd25fdd347574d0457ed1936a4b9561cf4c8d34e7ac8dd8191dfd4b9`。

实验记录必须区分：

- **事实**：设备/系统观察到的包字段、Binder 事件、服务返回、进程状态；
- **派生判断**：对某检测面的假设；
- **未证实项**：没有到达的调用或无法观察的服务端行为。

进入官方 A/GMS 基线还必须满足统一证据准入：运行从干净进程启动且从启动到停止全程未加载任何用户模块；APK/base/split/asset 摘要由模块权限之外的可信主体复核；guest 数据目录、数据库、存档、配置、缓存和生成文件从模块权限之外维护的可信干净快照重建，或清空后由官方路径初始化。若必须保留状态，则须完整记录每项输入的来源与摘要并由同等可信主体复核。

任何曾加载用户模块的运行，以及此后尚未恢复上述可信可写状态基线的无模块运行，都只能标记为“用户模块环境观察”。禁用模块、safe mode、进程/guest/容器重启或重新导入 APK 均不能单独恢复该基线；重新导入 APK 只恢复制品输入。下文 G-01/G-02 继续保留各自已有记录所支持的局部机制结论，不据此补写未由当时记录证明的状态条件，也不提升为完整 A 证据链。

## 多游戏 capability 模型与首轮实证范围

GMS 必须按独立 capability 建模，而不是 `gmsRequired: true/false`；固定 microG 的模块/服务家族规模只是长期兼容性背景，不是首轮待实现清单。每个游戏 profile 从第一版独立声明 capability，首轮只观测无职实际触发的面；后续游戏复用同一模型。

Game Profile 必须声明独立 capability set：

| Capability | 典型契约 | 支持声明 |
| --- | --- | --- |
| `vending.license` | InstallSource、Vending Service、host caller credential、Guest Principal 投影视图、签名、许可回调 | 每游戏版本/签名验收 |
| `identity.auth` | AccountManager、authenticator、token、用户交互 | 真实账号与失败语义 |
| `games.signin` | Play Games 组件、账号选择、Games Binder/API | 与 Auth 分开验收 |
| `messaging.gcm` | GCM/Firebase IID、通知、Job/Broadcast | 后台和进程死亡矩阵 |
| `play.billing` | Billing Service、购买 UI、签名与后端 | 只记录真实流程，不修改金额/结果 |
| `play.delivery` | split、Play Core、PAD install-time/fast-follow/on-demand、更新失效 | 资产状态与路径生命周期 |
| `play.update_review` | In-App Update/Review、installer/Store UI | 每 Store/版本验收 |
| `location_maps` | Location/Maps Provider、权限、后台策略 | 独立权限与 Provider 契约 |
| `integrity` | app/account/device verdict、DroidGuard/后端 | 可真实失败；不得承诺普遍通过 |

后续游戏若只组合已通过 capability，主要增加 profile 与组合回归；首次出现新 capability 时属于平台开发，不得伪装成社区规则更新。这个运行覆盖后置判断不代表从产品数据模型中删除 capability。

## 已完成的局部证据

### G-01：installer attribution

固定设备、账号、网络与 APK 字节，A 条件使用普通安装会话，B 条件在安装会话声明 `-i com.android.vending`。A/B/A/B/A 的当前观测：

- A：`installerPackageName=null`，进入 `com.pairip.licensecheck.LicenseActivity`，Play 显示无法识别安装来源；
- B：`installerPackageName=com.android.vending`，未出现该初始拒绝；B3 进入 `UnityPlayerActivity` 并保持存活；
- 最终已回滚到普通侧载，未修改 APK。

证据原文已归档于 `docs/archive/stage0-full-experiment-handoff.md`；截图仍只保留在实验机临时目录，仓库不上传设备敏感信息。

结论：installer attribution 是**该游戏版本和该设备环境下 PAIRIP 初始启动分支的可重复控制变量**。不得写成“官方 Play 安装完成”“Play ownership 已取得”或“许可证已绕过”。

### G-02：架构无关 microG Binder 基线

纯 AOSP 36.0 x86_64、未修改 microG、synthetic client：

- 各 APK 获得独立真实系统 UID；
- `bindService → onServiceConnected → checkLicenseV2` 到达；
- microG 未登录时保留真实负结果；
- 没有旧 VirtualApp 的 Provider UID mismatch。

这只证明完整系统的基础服务契约可运行，不能外推目标游戏，也没有直接取得 Vending 内部 `Binder.getCallingUid/Pid()` 日志。

### C3-02：C 候选 `installGms` 源码入口观察

2026-08-20 在既有 API 36 P4-C carrier 状态上，候选现有 `installGms(0)` 以宿主官方 Google 包为输入，不混入冻结 microG；后续 H4 继续拆分 PM flags 与 Provider identity。完整记录见 [`../experiments/c-android16-install-gms-evidence-20260820.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-install-gms-evidence-20260820.json) 与 [`../experiments/c-android16-pm-flags-caller-h4-evidence-20260820.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/c-android16-pm-flags-caller-h4-evidence-20260820.json)：

- virtual user 0 额外登记 `com.android.vending`、`com.google.android.gms`、`com.google.android.gsf`、`com.google.android.configupdater` 和 `com.google.android.onetimeinitializer`；
- 候选 system-reference 安装只用宿主 base APK 解析组件，运行时仍可引用宿主 split 路径，因此不能写成自包含 split 安装；
- 普通 guest 在 Google 包登记及 H4 flags 适配后仍取得 `TARGET_READY`、`PROVIDER_OK` 和 `SERVICE_CONNECTED`；
- 固定无职的隐式许可请求解析并启动虚拟 Vending，部分运行到达 licensing service 连接/请求发送，证明不再停在“服务未解析”；
- API36 长 flags `4362076352` 曾触发候选 `Integer.parseInt` 崩溃；适配 `Number.longValue()` 后该崩溃消失，但候选旧 int AIDL 仍不能表达高位 `MATCH_ARCHIVED_PACKAGES`，所以这不是完整 long-flags 语义支持；
- 系统 Settings Provider 仍见 `10392↔10004`，虚拟 Provider 在 Vending/GMS/目标 guest 间仍见 `10004↔10003` 等 mismatch。Provider ThreadLocal、动态 caller UID 和二者组合均已反证并撤回；没有 `checkLicenseV2`、受保护结果或可玩节点。

上述 C3-02 是候选 `source-entry`/`target-game-observation`。后续 D1 产品实现已通过类型化 Provider Lease 越过旧 system/virtual Provider identity 崩溃，并让固定无职连接真实官方 Vending licensing service、发送请求并继续到 `TAP TO START`/利用规约界面；见 [`../experiments/d1-android16-m0-m2-evidence-20260825.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d1-android16-m0-m2-evidence-20260825.json)。这仍不是 G-04/G-05、受保护许可证结果或 D3 GMS 通过；D4 的进程内翻译与生命周期子项另有独立证据，见 [`../experiments/d4-android16-inprocess-translation-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d4-android16-inprocess-translation-evidence-20260831.json)，不能替代 GMS gate。宿主官方 Google APK 仍是外部实验输入，不主张再分发，也不与 microG 基线合并。

### D3 Service BindingLease 与冻结 synthetic 前置（2026-08-30）

Service bind/peek 现在携带发送方 guest user/package/process/generation、实际 Kernel UID/PID、发送方 process token、连接 token、目标 process generation 和 delegate Binder。目标进程返回的 `BindingLeaseBinder` 在每个 Binder transaction 进入业务 handler 前校验 active session、实际 caller UID/PID、目标 generation 和 transport 存活，并只在该事务作用域投影 PackageManager caller 视图；unbind、Service/发送方进程/delegate 死亡会撤销对应 lease。7 个 BindingLease、8 个 Provider Lease 与 6 个 Hook Runtime JVM 测试通过。

设备内 Vending `a973e0…f937`、GMS `52597e…d4b9`、目标 base `50f7db…24ed` 和 arm64 split `51ccee…b76` 与冻结摘要一致。synthetic fixture 的真实观测为：GMS settings 更新成功、GSF gservices 返回空 Cursor、microG check-in 返回一行 `androidId=0`、Vending 解析/绑定/连接成功、`checkLicenseV2` 到达服务端；未修改 Vending 随后记录“用户未登录”并抑制负结果，所以没有客户端 callback。该负结果没有被改写。

固定无职的早期 instrumentation 采集因 secure Keyguard 只创建 guest 进程，未进入前台；另一次 instrumentation 重跑又被 Android 16 后台 Activity 启动限制以结果码 `102` 拒绝。它们保留为采集环境边界。随后改走真实 carrier 前台点击路径，Unity Activity 在 90 秒窗口末仍为 `RESUMED`/前台且无目标 crash/ANR；LicenseClient 到达 Vending 后记录 license reporting 请求错误，Play Games 到达 GAMES 服务并返回空账户/sign-in-required，Resolution/SignIn Activity 后回到 Unity。该结果解除 Keyguard 环境阻断，但尚不满足 G-04/G-05/G-07 的完整业务通过条件。

## 首轮优先检测面与通过条件

| ID | 检测/契约 | D3–D4 具体操作 | 通过条件与边界 |
| --- | --- | --- | --- |
| G-03 | InstallSource / installer attribution | 在固定干净安装记录下，由无职实际查询安装来源；同时记录容器安装记录、端点接收视图和游戏后续行为 | 查询链完成且返回值来源可说明；虚拟安装视图、全局映射或投影均可作为实现。该项只证明端点行为，不证明 Play ownership、许可证或 Integrity |
| G-04 | Vending Service | 只有无职 trace 实际到达时，记录 bind、service component、请求、回调、原始错误/返回及游戏是否能继续 | 调用完成到目标所需状态，或真实负结果不阻断该目标路径；包存在、UI 出现和 installer 字段不能替代 service 结果 |
| G-05 | GMS/GSF Provider | 只有目标实际查询时，记录 authority、query/call、Provider/Service 路由、返回/异常和调用后的目标功能 | 实际 Provider/Service 功能完成且目标继续；caller/package/UID/AttributionSource 投影视图只作实现/诊断事实 |
| G-07 | Play Games | 从无职实际触发开始记录账号选择/Resolution、组件、Games API/Binder 返回、取消/失败及回到游戏后的状态 | 目标需要的 Play Games 路径完成并满足游戏功能；若产品明确允许跳过，则必须证明真实跳过后功能仍满足，不得伪造成功回调 |

`identity.auth`、`messaging.gcm`、`play.billing`、`play.delivery`、`integrity`、支付和更新等能力保留在多游戏数据模型中；没有无职真实调用就不为首轮增加验证矩阵。若 trace 首次出现新 capability，先冻结输入和真实请求/返回，再把它新增为独立原子项，不并入其他 G ID。

## D3–D4 GMS 功能闸门：运行时身份投影与真实服务语义

GMS V-gate 不要求 guest 虚拟 UID 等于宿主 Kernel Identity，也不限制 caller/package/UID/AttributionSource/signature/service 变换、替换视图、代理服务或全局映射。端点实际使用的视图由容器和端点契约共同决定。

对 C，静态代码已显示 `callingBUid`、host UID、AttributionSource、package/user、Provider 和 PackageManager 的投影/转发路径。这些实现特征本身已满足候选保留条件；Projection Record、host-side tracer 和字段分层只是可选诊断工具，未提供不影响候选、功能或发布资格。

GMS 功能评估在基座选定并完成 D3 必要接入后执行，只判断目标所需 GMS/Provider/Service 调用能否完成，以及结果是否满足游戏实际运行需求。身份投影、替换签名或服务视图、代理返回值、全局宿主映射、Play ownership/许可证/Integrity 处理方式和内部真实性政策差异均不构成候选淘汰条件。
### Provider session 对 D3 的契约输入

ADR 0003 的类型化 Provider Lease 已在 D1 实现：GMS/GSF/Vending Provider transport 绑定 guest session reference、system/virtual kind、实际发送/接收 Kernel Identity、Provider/transport generation 和回传 caller policy；synthetic core 测试与 Android 双 fixture 已验证 transport/session 闭环。D1 中无职也已连接 Vending licensing service 并发送真实请求。

这些只关闭 transport/session 前置，不推导 G-04/G-05、许可证、ownership 或 Integrity。D3 仍须在固定 microG/目标输入和可信可写状态上记录真实请求、回调/返回及游戏后续功能，且不得建立绕过 lease 或伪造后端结果的旁路。

## 首轮实验规则

- 首个可发布版本的宿主矩阵固定为 Android 16/API 36、`arm64-v8a`；D3–D4 的 GMS 正向结论只能由该矩阵内的运行证据支持。API 28/35、其他 ABI 和候选 README 声明不参与当前发布判定。
- D3 开始前复核固定目标 base/split、未修改 microG/Vending/GMS 摘要、设备/系统/服务版本、候选基座 commit、Game Profile 和 guest 可写状态来源；运行从干净进程开始且全程不加载用户模块。
- 每个 G ID 独立记录 `runId`、目标 package/version/signature、capability、处理变量、实际到达的组件/端点、请求类型、真实返回/异常、目标后续功能和证据路径；账号、token、设备序列号和未脱敏服务内容不得入库。
- 基线先保存未接入/未处理时的真实结果；每次只改变一个 Adapter、Provider/Service 路由或服务组合。caller/package/UID/AttributionSource/signature/service 投影、代理返回值和全局映射可以作为实现方式，但不得覆盖原始后端结果字段。
- 目标 trace 到达新的服务面时，验证对应 capability 是否完成目标所需调用及游戏实际功能；未到达的 capability 不纳入首轮功能结论。synthetic 多服务矩阵不是首轮前置条件，多游戏 capability schema 仍保留。
- 任一准备判为 D3/D4 功能失败的路径，须在重建可信可写状态后以相同输入重复三次，并确认停在同一端点/功能阶段；一次网络、账号交互或服务临时错误只记原始运行结果。

## D3–D4 停止条件与交付边界

- 只有在 D3–D4 完成必要 Adapter 接入后，目标所需 GMS/Provider/Service 调用仍无法完成，或目标游戏功能因此失败，才以 GMS 功能事实停止对应实现；
- P1 只有在匹配工具链中可重复原样构建失败，P2 只有候选明确声明的核心 carrier/普通 APK 流程在匹配环境和输入下可重复失败，才可作为候选原样硬失败；P3 源码入口不可用、超出声明范围的宿主版本失败和固定无职原样观察失败都不得改写为上游声明失败。固定无职对所有候选都只是 `target-game-observation`，不构成当前 P5 硬门槛；D1–D4 集成后仍无法运行，或选定发布方式存在明确许可证/来源冲突时，再按对应产品或发布事实停止。
- 身份投影、caller/package/UID/AttributionSource/signature/service 替换视图、代理结果、全局映射或 Projection Record 缺失均不是停止条件；不同实验基线和处理变量仍作为不同证据记录，不能合并为同一功能结论。

通过某个 G ID 不代表 A 证据链整体通过，也不代表第二款已安装游戏兼容；首轮只报告无职实际触发的 capability 和真实结果。
