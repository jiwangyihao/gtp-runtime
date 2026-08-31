# GTP Runtime

GTP Runtime 是一个面向**受支持游戏目录**的 Android 进程内中文翻译平台研究项目。目标路线是：在免 Root 兼容运行环境中运行原版 APK/split/asset 内容，通过受维护的 Engine/Hook Adapter 取得原文并呈现社区译文。Unity/IL2CPP 是首个 adapter，不是产品唯一引擎。

仓库已完成 **Stage 0、V0、P5、D1、D2、D4 和 D5-G1 至 G5**；P5 选择 C（`Monster-GM/sandbox@0a4d3d4`）作为 GPL-3.0 受控 fork，产品源码位于 [`runtime/`](runtime/)。D1 已在 Android 16/API 36、`arm64-v8a` 真机闭合多包安装、类型化 Provider Lease 和无职 M0–M2；D2 又闭合了不依赖 Xposed 类型的 Hook Runtime、固定无职 Unity/IL2CPP 版本校验、无副作用 Java/native Hook、禁用控制和 process generation 绑定；D4 已闭合固定无职的进程内文本观测、首条中文呈现和生命周期回归。D5-G5 已冻结首发身份 `top.jwyihao.gtp.runtime` 0.1.0、GitHub Releases 渠道和仓库外稳定项目证书，并在空数据新包名下通过普通 fixture 与无职 `TEXT_REPLACED` release/R8 回归；D3 业务结果仍未闭合，D5-G6 因缺少第二款真实游戏输入保持非阻断环境缺失。D4 证据见 [`d4-android16-inprocess-translation-evidence-20260831.json`](docs/experiments/d4-android16-inprocess-translation-evidence-20260831.json)，最终发布身份证据见 [`d5-g5-final-release-identity-evidence-20260831.json`](docs/experiments/d5-g5-final-release-identity-evidence-20260831.json)：

2026-08-30 的 D3 验证已闭合 transaction-scoped Service BindingLease、冻结 Vending/GMS/目标制品摘要，以及未修改 microG Vending 的 synthetic `bindService → onServiceConnected → checkLicenseV2` 服务端分派；服务端原样记录“未登录并抑制负结果”，没有伪造回调。解锁后保持冻结输入不变，从真实 carrier 前台点击无职：目标 Unity Activity 在 90 秒窗口末仍前台存活；LicenseClient 连接 Vending 后记录 license reporting 请求错误；Play Games GAMES 请求到达，microG 返回空账户/sign-in-required，Resolution/SignIn Activity 到达后回到 Unity。真实目标路径已观察，但未取得 `LICENSED`、账号授权、ownership、Integrity 或目标所需全部业务结果，所以 D3 仍未通过。证据见 [`d3-service-binding-and-gms-preflight-evidence-20260830.json`](docs/experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json)。

- **产品容器能力：**从第一版起支持多个游戏共存安装；安装注册表、虚拟 UID、数据目录、组件路由、process slot 和 Game Profile 按 `(virtualUserId, packageName)` 设计，核心不硬编码单一目标包。
- **容器技术路线：**完全沿用成熟商业产品共同的应用级 VirtualApp 形态：virtual system server/provider/daemon、虚拟 PM/AM/Service/Content 管理器、proxy 组件、可复用进程槽、路径重定向和 guest 内 native loader。
- **首轮验收范围：**只导入并运行固定版本 `jp.gree_ent.mushoku`，占用一个 process slot；不要求第二款游戏运行、多个 guest 并发或跨游戏兼容回归。
- **身份/GMS：**旧 VirtualApp/AAR 的 0A/0B 仍为 0/2；这否决旧样本，不否决成熟商业容器路线。首轮只记录无职真实触发的 InstallSource、Vending、GMS/GSF Provider/Service 和 Play Games 路径及原始结果。
- **Hook 轨前置验证：**H0/H1 在 Root + LSPosed 的限定条件下通过；只覆盖作用域、loader、Unity/IL2CPP 库映射和同 PID 恢复。
- **截图翻译首轮范围：**MediaProjection、OCR、悬浮层和图片翻译不是首轮官方 first-class 路径，但不永久排除；后续可作为独立可选 Adapter 或用户模块接入，且其结果不替代进程内 C 证据。

Stage 0 与 V0 支持选择开发起点，不代表完整候选声明矩阵、GTP 多包容器、身份/GMS 完整链、完整游戏流程、完整翻译或免 Root 产品已经交付；D4 的固定版本首条中文与生命周期结果另有独立证据。

## 当前有价值的证据

1. **商业产品成熟度**：用户已实际使用 UU、Kuyo 和 OurPlay，并确认三款都能安装、运行游戏。该事实证明应用级商业容器路线在产品上成立；本地静态材料用于还原技术形态，不以抽取 SDK spike 失败否定商业产品。
2. **共同容器形态**：三款材料共同指向虚拟包/路径、独立控制面、proxy 组件/进程槽、Java/native 重定向和 guest Hook 装载；SpaceCore Manifest 还展示了 50 个 `:sc*` 槽、1,250 个 proxy Activity 和 50 个 proxy Provider 的具体规模参照。
3. **裸机目标行为**：P01 已在 `jp.gree_ent.mushoku` 的 `UnityPlayerActivity` 观察到战斗画面；用户反馈基本功能可用。这是无职首轮的裸机基线。
4. **裸机 Play Games 路径**：P01 冷启动日志进入 GMS `SignInActivity`、`SelectAccountActivity` 和 `GamesResolutionActivity`；证明目标触发该 UI 路径，不证明授权或后端许可成功。
5. **容器载荷入口**：隔离 VirtualApp 原型曾把宿主 native 探针加载到目标 guest，并观察到 `libunity.so` 与 `libil2cpp.so`；只证明 loader seam 存在。
6. **旧样本缺口**：旧基座在 Vending 初始化时混用 guest-visible UID 与宿主 Linux UID；这是本项目重写身份/Provider/Binder 契约的输入，不是商业容器路线失败。
7. **安装来源与 Hook 前置**：A/B/A/B/A 证明 installer attribution 控制该版本 PAIRIP 初始分支；H0/H1 证明限定条件下的 loader/恢复机制。两者均不能替代真实许可或免 Root 产品验收。

## 容器代码母体：P5 已选择 C

此前“独立开发、没有现成代码母体”的表述过强。P5 已比较 Lobanokivan11/NewBlackbox（A，Xposed-first）、NewBlackboxProjectMametchi/NewBlackbox（B，现代容器/GMS-first）和 Monster-GM/sandbox（C，Pine-Xposed-first），并选择 C 作为开发起点。C → B → A 只保留为历史验证资源优先级；A/B 的原样证据继续独立保存，不能由 C 的结果抵扣。固定无职始终只作非阻断 `target-game-observation`。
C 的历史 API 36 P4-C 普通 guest、Pine-Xposed、GMS 路由与 Provider session 停点证据见 [`c-android16-pm-flags-caller-h4-evidence-20260820.json`](docs/experiments/c-android16-pm-flags-caller-h4-evidence-20260820.json)、[`c-g1-followup-evidence-20260821.json`](docs/experiments/c-g1-followup-evidence-20260821.json) 和 [`c-android16-provider-session-seam-evidence-20260821.json`](docs/experiments/c-android16-provider-session-seam-evidence-20260821.json)。API 28/35 原生 arm64 声明单元格与两款检测器仍未验证；固定无职未到可玩节点不单独淘汰 C。
B 的证据见 [`b-p1-p2-followup-evidence-20260821.json`](docs/experiments/b-p1-p2-followup-evidence-20260821.json) 与 [`b-posix-api36-followup-evidence-20260821.json`](docs/experiments/b-posix-api36-followup-evidence-20260821.json)：固定工作树干净；Windows 原样入口仍记录 JDK/Java21 与 AIDL 路径环境阻断，但在不改候选的 Ubuntu 24.04 POSIX 隔离目录用 OpenJDK 21、Gradle 8.13、compileSdk 35、NDK 29.0.13846066 成功产出可追溯多 ABI APK。API36/arm64 超声明观察中，B 自身 UI 导入普通 fixture 后 Activity、Provider、bound Service 与 carrier 重启后安装记录均可达；多用户、No Root、device spoof、fake location、VPN 实际流量、GMS 运行和固定无职仍未闭合，不能写成完整 B 声明通过。
当前产品接口由 GTP 自有 `VirtualPackageManager`、安装记录、完整 vUID、进程代次和类型化 Provider Lease 承载。D1 已将 system/virtual Provider 调用接入 `ProviderTransport.open → ProviderLease.call → close`，并以 7 个 JVM 测试和 Android 双 fixture 运行覆盖种类隔离、跨 guest、generation、Binder death/restart、非幂等不确定交付、close 和并发 lineage；历史 P4-C 继续只作来源与适配输入。
详细的候选专属矩阵、状态分类、硬阻断边界与固定无职非阻断规则见 [`docs/initial-plan.md`](docs/initial-plan.md) 和 [`docs/research-evaluation.md`](docs/research-evaluation.md)。

GTP 是无商业运作计划的独立开源项目，采用 GPL-3.0 发布路线。C 将从固定提交建立受控 fork；A/B 保留为 donor/reference。首个可发布版本只承诺 Android 16/API 36、`arm64-v8a`；API 28/35 只保留为 C 上游声明矩阵的历史未知和未来扩展输入，不再阻断母体选择或 D1–D5。来源管理采用普通社区项目的风险分级：保留上游 revision、LICENSE/NOTICE、修改记录和发布 SBOM；明确冲突的非标准许可证材料与来源不明二进制在进入发布物前替换、排除或向上游补证。普通开发不以律师审阅或逐个普通源码文件证明独立权属为前置；只有出现真实权利争议、下架请求或无法由许可证文本和上游说明解决的冲突时才升级处理。D1 以两个普通 fixture 和 synthetic system/virtual Provider 红环验收。

## 当前未完成
- D1 已完成多包安装注册、虚拟 UID/数据路径、process generation、Provider Lease 和无职 M0–M2；
- **D2 Hook Runtime：**已完成 M3/H2/H3/H7；官方 Adapter 仅对固定无职版本和已核验库身份启用，禁用控制不阻断 D1，D2 证据保留 secure Keyguard 下未完成前台回调的明确边界。
- D3 已完成 Service BindingLease、冻结输入复核、未修改 microG Vending synthetic 服务端负结果和一次真实无职前台路径观察；当前原始结果是 license reporting 请求错误、Play Games 空账户/sign-in-required 和 GMS Provider/Service 路由可达，目标随后回到 Unity。尚未闭合目标所需全部业务结果，不宣称 `LICENSED`、账号授权、ownership 或 Integrity；
- **D4 进程内翻译：**固定版本 `jp.gree_ent.mushoku` 在 Android 16/API 36、`arm64-v8a` 真机已完成 Unity/IL2CPP 文本观测、确定性 Rule Pack 命中、`TAP TO START` 首条中文呈现、递归/版本拒绝，以及三轮冷启动和五次前台生命周期回归；结构化证据见 [`d4-android16-inprocess-translation-evidence-20260831.json`](docs/experiments/d4-android16-inprocess-translation-evidence-20260831.json)。
- D4 原始运行来自无用户模块的既有开发安装；D5-G5 又在 `top.jwyihao.gtp.runtime` 空数据安装、冻结无职/microG 输入和正式 release/R8 制品上复验普通 fixture、Adapter 与 `TEXT_REPLACED`，因此来源、签名和载荷门槛已由独立证据闭合。D4 本身仍不证明 D3 后端结果。
- **D5 发布准入：**G1 至 G5 已关闭。首发身份固定为 `top.jwyihao.gtp.runtime`、`versionCode=1`、`versionName=0.1.0`；GitHub Releases 是官方 APK 的权威更新渠道。仓库外稳定项目证书 SHA-256 为 `31148845082c2904b528e212fbc7c1c635fb12ff426f8b24740dbdf71ee65ee4`，私钥与口令均不入库。最终 arm64 APK SHA-256 为 `6f95c82f98642e75835a725de761403e3b7d7bdf9382577e6f40c50aac0fbdf9`，v3 签名通过，载荷与 unsigned 候选一致且无禁入成员；普通 fixture 与固定无职 generation 7 的 `OBSERVER_READY`、`ADAPTER_READY`、`TEXT_REPLACED TAP TO START → 点击开始` 均通过。D5-G6 因没有第二款真实游戏输入保持非阻断环境缺失；这不等于第二款游戏兼容已通过。D3 的 license reporting 错误、空账号/sign-in-required 及未取得 `LICENSED`/ownership/Integrity 继续作为已知限制。

## 修订后的扩展边界

- 社区扩展分为 Game Profile、普通 Rule Pack/规则文件和用户显式启用的源码/Native Hook 模块：Profile 描述版本与能力，Rule Pack 承载确定性映射，用户模块可自行实现加载、脚本和 Hook。
- GitHub 仓库和本地文件都可以作为来源。平台展示来源、版本和可用摘要；用户可自行固定 commit、路径或摘要以便复现，但不要求用户模块源码采用不可变 snapshot、平台 allowlist、人工审计或预先审批。
- 外部源码默认不自动执行；用户显式启用后自行承担模块风险。用户模块可以包含 DEX/JAR、native `.so`、地址/偏移、模式匹配、字节补丁或自己的 Hook 实现；平台不把官方 Adapter 的推荐路径误写成对社区模块的能力禁令。
- 普通 Rule Pack/规则文件只包含确定性数据，按固定优先级匹配未知或冲突文本；它们不等于源码/Native 模块，也不接入在线服务。
- 任意 DEX/native Hook 进入目标 guest 后是与该进程共享地址空间和实际 Linux UID 权限的受信代码；用户选择的作用域和平台 loader 只提供正常注入路由，不是恶意模块安全边界。当前应用级 VirtualApp 拓扑不宣称能隔离同 UID 模块对 carrier、其他 guest 文件或原件存储的直接访问，root/内核 substrate 的实际权限必须如实记录。
- 平台记录原版 base/split/asset 的来源和预期摘要；官方兼容性与 A/B/C 证据只接受从干净进程启动、从启动到停止全程未加载任何用户模块、制品摘要匹配，且 guest 数据库/存档/配置/缓存等可写状态已从可信快照重建或清空后由官方路径初始化的运行。必须保留状态时，须由模块权限之外的主体完整复核其来源与摘要。任何曾加载用户模块的运行及后续未重建可写状态的无模块运行均属于用户模块环境观察。若同 UID 模块改写可达字节，摘要不匹配会使官方基线失效；强制防写需要未来不同 UID/进程与独立只读制品存储，当前尚未实现。watchdog、safe mode、进程重启和重新导入 APK 均不能单独恢复基线。
- 首轮翻译默认走 guest 内 Engine/Hook Adapter 的进程内 seam，第一阶段不接入机器翻译或在线翻译；未知文本不输出。
- 截图、OCR、MediaProjection 或 overlay 不是首轮 first-class 方案，但不作永久排除，后续可作为独立可选 Adapter 或用户模块接入；其结果不替代进程内 C 证据。
- Engine/Hook Adapter 由受信任平台代码提供并按版本维护；Android/GMS capability 仍由平台实现并逐项验收，不能由用户模块自报为平台已支持。

详细边界见 [`docs/validation/container-modifications.md`](docs/validation/container-modifications.md)、[`docs/validation/gms-detection-contracts.md`](docs/validation/gms-detection-contracts.md)、[`docs/validation/community-profile-contract.md`](docs/validation/community-profile-contract.md)、[`docs/adr/0001-catalog-scoped-runtime-substrate.md`](docs/adr/0001-catalog-scoped-runtime-substrate.md) 与 [`docs/adr/0002-source-script-and-deterministic-rules.md`](docs/adr/0002-source-script-and-deterministic-rules.md)。

## 研究路线

- [`docs/research-evaluation.md`](docs/research-evaluation.md)：商业容器路线、多游戏共存安装决策、首轮验收口径和证据等级。
- [`docs/validation/container-modifications.md`](docs/validation/container-modifications.md)：多包安装/虚拟 PM/slot 边界、UU/Kuyo/OurPlay 指标和无职 M0–M4。
- [`docs/validation/gms-detection-contracts.md`](docs/validation/gms-detection-contracts.md)：多游戏 capability 数据模型与无职实际触发的检测面。
- [`docs/validation/community-profile-contract.md`](docs/validation/community-profile-contract.md)：Game Profile、纯数据 Rule Pack 与开放用户模块的责任模型，以及同进程信任、原件摘要基线、恢复能力和官方证据边界。
- [`docs/validation/root-lsposed-il2cpp.md`](docs/validation/root-lsposed-il2cpp.md)：Root + LSPosed 下的 Unity/IL2CPP Hook 机制验证。
- [`docs/validation/hook-preflight-validation.md`](docs/validation/hook-preflight-validation.md)：Hook 轨 H0/H1 前置验证与证据台账。
- [`docs/experiments/p01-environment-observation-20260814.json`](docs/experiments/p01-environment-observation-20260814.json)：无职裸机战斗画面与用户可玩性观察。
- [`docs/archive/stage0-full-experiment-handoff.md`](docs/archive/stage0-full-experiment-handoff.md)：安装来源归因实验归档。


## 历史旁路实验

`experiments/screen-overlay-archive/` 仅保留历史证据，不属于首轮官方产品路线；它不会进入首轮 C 证据链，但后续可作为独立可选 Adapter 或用户模块的研究输入，并须建立自己的证据链。

## 安全与许可证边界

- 官方容器/Adapter 路径只从可信复核后与已知摘要一致的 APK/base/split/asset 启动，并且从启动到停止全程不加载用户模块；guest 可写状态还必须从可信快照重建、清空后由官方路径初始化，或由模块权限之外的主体完整复核来源与摘要。任何曾加载用户模块的运行及后续未恢复可写状态基线的无模块运行均作为用户模块环境观察；safe mode、进程重启或重新导入 APK 不能单独恢复该基线。在不同 UID/只读存储隔离实现前，不宣称能阻止恶意同 UID 模块改写可达字节；
- 官方 A/GMS 基线不伪造许可证结果，不绕过 PAIRIP 或 Play Integrity；用户模块改变运行时身份、许可证或 Integrity 视图时只形成用户模块环境观察，不改写官方结论；
- installer attribution 实验只用于识别客户端决策输入，不等同于获得 Play 所有权；
- microG 默认保持锁定、未修改的上游发布物；
- 上游代码进入仓库前遵循 [`docs/audit/upstream-source-audit.md`](docs/audit/upstream-source-audit.md) 的逐文件审计；
- 本项目采用根目录 [`LICENSE`](LICENSE) 中的 GPL-3.0；第三方材料继续保留各自适用的 LICENSE/NOTICE，发布前按实际进入发布物的范围生成许可证清单与 SBOM。
