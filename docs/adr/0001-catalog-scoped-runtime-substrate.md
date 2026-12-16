---
status: accepted
---

# 采用商业产品同构的应用级多游戏容器，首轮只验收无职

容器路线固定为 UU、Kuyo/RayBox、OurPlay/SpaceCore 所代表的应用级 VirtualApp 拓扑，不再把单包专用 process cell 或系统级 Android cell 作为当前并列主路线。**本 ADR 决定的是产品拓扑，不决定代码母体。**用户已实际使用三款成熟商业产品并确认可以游玩；本地静态材料用于还原可观察接口，不能替代 GTP 自己的契约和证据。

产品从第一版起支持**多游戏共存安装**。Virtual Package Manager 维护多个 `(virtualUserId, packageName)` 安装记录，分别保存证书、版本、base/split、installer attribution、稳定虚拟 UID、数据目录和 Game Profile；核心模块不得持有全局 `targetPackage`。首轮验收只导入并运行固定版本 `jp.gree_ent.mushoku`，不增加第二款游戏的安装或运行测试。初期仍只要求一个前台 guest session，但进程槽分配、组件代理、存储路径和 Hook 选择全部按包与 session 路由。

实现拓扑完全沿用商业产品的共同路线：carrier/游戏库 → 独立 virtual system server/provider/daemon → Virtual Package/Activity/Service/Content 管理器 → 预声明的 proxy Activity/Service/Provider 与 guest process slot 池 → guest `ActivityThread`/Instrumentation/ClassLoader/Resources 启动 → Java/native I/O 重定向 → guest 内 native Hook Runtime。虚拟用户内安装一组共享的 Vending/GMS/GSF/Play Games 兼容包，游戏以独立虚拟 UID 和数据目录访问它们；应用级容器通常保持宿主 Kernel Identity，并通过 Runtime Identity Projection 提供 guest 可见的 package/UID/user、Provider、PackageManager 或 installer 视图；Guest Principal、宿主 Kernel Identity、投影字段、原始调用链和端点观察可按需作为诊断资料。

代理组件采用构建期生成矩阵，初始结构目标直接参照 SpaceCore：50 个 `:sc*` 等价进程槽、每槽 25 个 Activity 模板（合计 1,250 个 proxy Activity）和 50 个 proxy Provider；槽位数量不是已安装游戏数量上限，停止 session 后可复用。安装注册表和数据目录可容纳多个游戏，首轮只实际占用一个槽位。官方翻译 first-class 路径以 package/version 选择平台 Adapter 并进入同一 guest；截图/OCR 等路径不进入首轮，但可在后续作为独立可选 Adapter 或用户模块接入。

“同构商业技术路线”不等于复制商业闭源代码，也不再预先排除所有开源 BlackBox/NewBlackbox 材料。固定候选形成 C、B、A 三条路线：P1 原样构建、P4 只读 seam 复核与 P5 决策格式共用，P2 文档声明和 P3 源码入口按各候选自己的上游材料生成。C → B → A 只是资源优先级，不是 C 的专属胜出闸门。固定无职仅作 `target-game-observation`；成功不自动选定候选，失败或不适用不单独阻断。历史 P4-C 差分与候选原样证据继续分层保存；M0–M4、GMS 功能、H2–H7 与翻译仍是基座选定后的 D1–D5 产品验收。

首轮产品验收只覆盖无职：在 D1–D4 从多包安装接口导入该包、分配一个槽位、进入 Unity 可操作画面、完成生命周期恢复、加载官方 Hook Runtime、记录目标实际 GMS 路径，并通过 guest 内平台维护且与目标版本绑定的 Engine/Hook Adapter 显示至少一处中文。当前验收只认进程内取文与呈现；截图/OCR/MediaProjection/overlay 等屏幕辅助路径后续另立验收。第二款游戏、多游戏并发运行和跨游戏兼容回归后置。
社区扩展的责任模型见 [`0002-source-script-and-deterministic-rules.md`](0002-source-script-and-deterministic-rules.md)：用户模块可按用户选择的 substrate 和作用域使用源码、DEX/JAR、native `.so`、任意 Hook、地址/偏移、模式、补丁或屏幕辅助机制。任意进程内模块按拥有目标进程地址空间和实际 Linux UID 权限的受信代码处理；作用域与 loader 只是正常加载路由，当前同 UID VirtualApp 拓扑不提供恶意模块安全隔离。官方证据仍按干净进程、制品摘要和 guest 可写状态基线分类；Runtime Identity Projection、caller/package/UID/signature/service 视图及端点观察可按需作为诊断资料，不构成额外准入或淘汰条件；许可证、Play ownership 和 Integrity 仍按各自事实层处理。

## 代码母体决策、开发前验证与开发后验收

当前已决的是多游戏应用级 VirtualApp 拓扑、package/user/session 路由和 GTP 拥有的证据契约。候选阶段不得修改候选或新增 GTP 产品代码来帮助 P1、P2、P3 或目标观察通过；P4 对所有候选保持只读，已归档的历史 P4-C 差分只作适配成本输入。固定无职在无需修改候选时尽量导入和启动，并按阶段记录停点；未到可玩节点不构成上游声明失败或候选硬阻断。installer attribution/InstallSourceInfo 可作有记录的运行时投影，但不能冒充真实 Play 安装、ownership、许可证或 Integrity。完整条件见 [`../initial-plan.md`](../initial-plan.md)。
2026-08-21 的 synthetic Provider session 红环确认 C 没有 per-transport session seam；2026-08-25 的 D1 受控 fork已按 ADR0003 实现并验证该契约。system/virtual Provider acquisition 与调用接入类型化 Provider Lease，7 个 JVM 测试和 Android 双 fixture 覆盖种类隔离、跨 guest、generation、Binder death/restart、非幂等不确定交付、close 与并发 lineage。证据见 [`../experiments/d1-android16-m0-m2-evidence-20260825.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d1-android16-m0-m2-evidence-20260825.json)。该实现不回填上游能力，也不推导 GMS 业务结果。
2026-08-23，项目确认独立开源 GPLv3 路线并选择 C `Monster-GM/sandbox@0a4d3d4`；产品源码位于 `runtime/`。首发只承诺 Android 16/API 36、`arm64-v8a`。D1 已完成多包不变量与无职 M0–M2；D2 已完成不依赖 Xposed 类型的 Hook Runtime、固定 Unity/IL2CPP Adapter、版本/库身份拒绝、禁用控制和 process-generation 重注册；2026-08-31 的 D4 完成固定无职进程内文本观测、确定性规则、首条中文呈现、递归/版本拒绝和前台生命周期回归。D5-G1 至 G5 随后关闭来源、SBOM/NOTICE 和稳定发布身份门槛：`top.jwyihao.gtp.runtime` 0.1.0 的仓库外项目证书、v3 签名、空数据普通 fixture 与无职 release/R8 `TEXT_REPLACED` 均通过，证据见 [`../experiments/d5-g5-final-release-identity-evidence-20260831.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d5-g5-final-release-identity-evidence-20260831.json)。D3 的真实 GMS/许可证业务结果仍未闭合；D5-G6 因没有第二款真实游戏输入保持非阻断环境缺失，不宣称第二游戏兼容。来源管理继续采用社区常规 LICENSE/NOTICE、修改记录与发布 SBOM。
