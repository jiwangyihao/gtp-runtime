# 仓库指令

- 默认使用简体中文编写项目文档、Issue 和评审结论；代码标识符与外部接口保留原文。
- 添加产品代码、fork、subtree 或 vendor 上游前，先阅读 `CONTEXT.md`、`docs/initial-plan.md` 与 `docs/audit/upstream-source-audit.md`。
- Stage 0 是路线与开发难度决策包，不要求身份/GMS 在开发前全部实现。产品容器从第一版起必须支持多游戏共存安装：安装注册表、虚拟 UID、数据目录、组件路由、进程槽和 Game Profile 均以 `(virtualUserId, packageName)` 为键，核心不得硬编码单一目标包。首轮运行验收只执行固定版本 `jp.gree_ent.mushoku`，不要求安装或运行第二款游戏，也不把单游戏结果外推为通用兼容。容器技术路线固定为成熟商业产品同构的应用级 VirtualApp 架构；不再以系统级 Android cell 或单包专用 runner 作为并列主路线。
- 端点观测、身份路由、broker 或 lease 拓扑由具体实现和外部功能结果决定；缺少某类端点观测只表示该观测尚未取得，不构成实现或候选准入禁令。
- 不把任何 BlackBox/NewBlackbox 分支未经验证地当作产品基座，也不继续累积修补旧 VirtualApp/AAR。候选进入 P1–P5 前只要求完成 V0 最小静态冻结；P1 原样构建、P4 只读 seam 复核和 P5 决策格式共用，P2 文档声明与 P3 源码入口必须按 C、B、A 各自固定上游材料生成，不能套用统一功能清单。C → B → A 只是验证资源优先级，不是 C 的专属胜出闸门；各候选结果不得互相抵扣。P4 不得修改候选或新增 GTP 产品代码帮助候选通过；已归档的历史 P4-C 差分只作 `source-entry`/适配成本证据。固定无职只作 `target-game-observation`：在无需修改候选或新增 GTP Adapter 时尽量导入、启动并保存停点，成功不自动胜出，失败、候选未声明支持该版本或 Android 超出声明范围均不得单独阻断或记为 `原样能力失败`。候选硬阻断仅来自匹配环境下可重复的原样构建/核心声明失败、关键依赖客观不可取得、不可接受的许可证/来源义务，或 P4 证明核心整体替换且无保留价值。installer/package/UID/user/AttributionSource/Provider/PM 运行时投影可以使用，但必须与宿主事实和后端结果分层记录；不得硬编码目标包、修改/重签目标 APK 或伪造许可证、PAIRIP、Play ownership、账号或 Integrity 结果。产品能力仍在 P5 选定基座后的 D1–D5 中开发和验收；实际选择 fork、vendor、直接依赖或吸收式重写后，再按真实迁入和发布范围完成相称的 LICENSE/NOTICE、来源与改动边界审查。
2026-08-23，P5 选择 `Monster-GM/sandbox@0a4d3d4` 作为 GPL-3.0 受控 fork；产品源码位于 `runtime/`。D1 已在 Android 16/API 36、`arm64-v8a` 真机闭合多包安装、full vUID/process generation、ADR0003 Provider Lease 和无职 M0–M2；D2 已闭合不依赖 Xposed 类型的 Hook Runtime、固定 Unity/IL2CPP Adapter、版本/签名/build ID/SHA 拒绝、无副作用 Java/native probe、禁用控制和 generation 重注册；2026-08-31 的 D4 又闭合固定无职的进程内文本观测、确定性 Rule Pack、首条中文呈现、递归/版本拒绝和前台生命周期回归。D5-G1 至 G5 已关闭：首发身份固定为 `top.jwyihao.gtp.runtime` 0.1.0，GitHub Releases 是权威 APK 渠道，稳定项目私钥/口令保存在仓库外，最终 v3 签名 APK、SPDX SBOM/NOTICE、空数据普通 fixture 与固定无职 release/R8 `TEXT_REPLACED` 均通过。A/B 只保留为 donor/reference；API 28/35 仅是未来扩展输入。不得把 D1 的 Vending service 连接/请求发送或 D2/D4 Hook、翻译成功写成 `LICENSED`、ownership、Integrity 或 D3 通过；D5-G6 因没有第二款真实游戏输入保持非阻断环境缺失，fixture 不得替代。
- `BindingLease` 可以选择容器侧路由并携带 Runtime Identity Projection；投影、宿主凭据和代理返回值可以按端点契约形成 caller/package/UID/service 视图，具体语义由实现决定。
- microG 默认使用锁定提交和摘要的未修改上游发布物；官方路径不得伪造 `LICENSED`、绕过 PAIRIP/Play Integrity 或主动修改/重签目标 APK。官方证据必须从干净进程启动、全程未加载任何用户模块，由模块权限之外的可信主体复核制品摘要，并从该主体维护的可信干净快照重建或清空后由官方路径初始化 guest 可写状态；必须保留状态时，须完整记录每项输入的来源与摘要并由同一可信主体复核。任何曾加载用户模块的运行及后续未恢复可写状态基线的无模块运行均归为用户模块环境观察。safe mode、进程重启或重新导入 APK 不能单独恢复基线；同 UID 模块改写可达字节时摘要不匹配并须重新导入。除非已实证不同 UID/进程与独立只读制品存储，不得宣称能强制隔离恶意模块。
- 上游内容实际进入仓库或发布物时，采用独立开源社区的风险分级：完整 fork/直接依赖保留固定 revision、上游 LICENSE/NOTICE 和本项目改动记录；明确独立声明的第三方材料保留其许可证/NOTICE；非标准冲突声明、单文件 vendor 和来源不明二进制记录直接来源、摘要和处置，并在发布前替换、排除或向上游补证。普通开发不要求逐个无相反声明的源码文件证明独立权属，也不把律师审阅作为默认前置；真实权利争议、下架请求或无法由许可证文本/上游说明解决的冲突才升级处理。
- 始终分开记录 A（许可证/GMS）、B（容器稳定性）、C（Unity/IL2CPP 翻译效果）三条证据链。native 载荷入口已验证，不等于游戏可运行、已翻译或可交付。
- 本文件约束实现流程与工程边界；产品契约、领域术语和验收口径以 `CONTEXT.md`、`README.md` 与 `docs/` 为准。
- 社区扩展分为 Game Profile、普通确定性 Rule Pack/规则文件和用户显式启用的源码/Native Hook 模块；Rule Pack 是纯数据，用户模块可按自身实现使用脚本、DEX/JAR、native `.so`、Hook、地址/偏移、模式匹配或补丁机制，平台不以沙箱、allowlist 或预审阻止用户模块。
- 用户选择的 GitHub/本地来源不因进入运行时而获得平台信任；若源码被复制、vendor 或吸收到本仓库，仍必须遵循第 10 条逐文件来源与许可证审计。
- 平台维护的 Engine/Hook Adapter 可以对自身路径复核 package/version/signature/build ID、方法签名和进程上下文；用户模块可以使用自己的加载与 Hook 逻辑，二者按各自实际功能结果评估。
- 官方容器路径和用户模块均可以采用 Runtime Identity Projection、caller/package/UID/signature/service 视图或代理返回值；这些是实现与端点契约选择，不构成模块、候选或发布门槛，缺失或差异也不单独决定证据结论。Kernel Identity、Guest Principal、投影字段和调用链可以作为可选诊断资料。任意进程内 DEX/native 模块按其实际拥有的目标进程地址空间和 Linux UID 权限运行；作用域与 loader 是加载路由。任何曾加载用户模块的运行及后续未恢复可信可写状态基线的运行均不进入官方 A/B/C 基线；watchdog、安全卸载、safe mode、进程重启和重新导入 APK 的效果由具体实现决定。截图/OCR/overlay 不是首轮 first-class 路径，但可作为后续独立 Adapter 或用户模块接入。
- 未经新的架构决策，不创建占位模块、空实现、兼容 shim 或通用插件系统。

## Agent skills

### Issue tracker

工作项使用 GitHub Issues；外部 PR 不作为统一 triage 请求入口。见 `docs/agents/issue-tracker.md`。

### Triage labels

使用默认五标签：`needs-triage`、`needs-info`、`ready-for-agent`、`ready-for-human`、`wontfix`。见 `docs/agents/triage-labels.md`。

### Domain docs

采用 single-context：根目录 `CONTEXT.md` + `docs/adr/`。见 `docs/agents/domain.md`。
