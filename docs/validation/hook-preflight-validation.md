# Hook 轨开发前验证计划与证据台账

## 1. 定位

本文只管理 Root + LSPosed 试验台上的 Hook 轨开发前验证，不定义整个项目的 Stage 0，也不改变 [`../initial-plan.md`](../initial-plan.md) 的 Stage 0 决策口径。

它回答两个局部问题：

1. 受控 Hook 模块能否只进入目标游戏进程；
2. 在不修改目标 APK 的前提下，能否观察 Unity/IL2CPP 库加载，并在前后台切换后确认同一进程中的库映射仍然有效。

H0/H1 的交付物是 loader、作用域、库映射和生命周期事实，供正式 Hook Runtime 设计及未来免 Root guest loader 对照使用。

H0/H1 通过不等于身份/GMS 0A/0B 通过，不等于产品开发完成，也不交付翻译器、免 Root 容器、完整游戏兼容性或发布版本。容器化路线、身份/GMS 契约、真实取文、中文呈现和可靠性都必须在正式开发中继续推进。

## 2. 固定输入与边界

- 包名：`jp.gree_ent.mushoku`；
- versionCode：`828343`；versionName：`1.0.8`；
- base SHA-256：`50f7dbb7e4c53eb056b1732596298cf4bd70f432da6f4a7d666b4e9edcd724ed`；
- arm64 split SHA-256：`51ccee61fccd3d6f1d309a74503dcde36e0f2e6e936bd2b8fec7627f1fe46b76`；
- Android 16 / API 36、arm64-v8a、KernelSU root、SELinux Enforcing；
- LSPosed：`zygisk_lsposed v2.0.3 (7716)`；
- 探针：`io.github.community.gtp.hookprobe` 0.3.0，versionCode 2；
- ShadowHook：1.1.1，AAR SHA-256 `cc1545a950ee42d28862ea1ac49a478a60204a562b7559ae44585423ec8721a3`；
- 本台账的官方/探针基线不主动修改或重签目标 APK，也不改写许可证、PAIRIP、Play Integrity、DroidGuard 或服务器 verdict；固定 base/split 摘要是 H0/H1 的机制证据输入。H0/H1 使用仓库记录的受控官方探针，不等同于用户模块运行，也不证明 guest 可写状态干净；任何额外用户模块从启动到停止均不得加载，否则该运行只属于用户模块环境观察。进入后续官方 A/B/C 或 H5/H6 证据前，还须从可信快照重建、清空后官方初始化 guest 可写状态，或完整复核其来源与摘要；safe mode、进程重启和重新导入 APK 均不能单独满足该条件。
- 仓库证据不得包含设备串号、账号、token、临时安装根目录或本机临时文件路径。

## 3. 判定规则

- **事实**：设备、系统或探针直接观测到的字段、事件、进程和返回值。
- **机制通过**：固定输入和明确条件下，指定事件链满足验收条件。
- **条件限定**：结论只能用于记录中明确写出的安装来源、版本、设备类型和运行环境。
- **未验证**：没有直接证据；不得由相邻现象代替。
- **历史记录**：曾真实发生，但不代表当前条件或当前结论。

## 4. Hook 轨前置验收矩阵

| ID | 机制问题 | 通过条件 | 当前状态 |
| --- | --- | --- | --- |
| H0 | 模块能否只命中目标进程 | 三次冷启动分别命中一次；`SCOPE_VIOLATION=0`；对照应用无事件；移除作用域后目标无探针事件且无 crash/ANR | **通过** |
| H1 | Unity/IL2CPP 加载与恢复能否被可靠观察 | 同一 run/PID 中出现 `INITIAL_RESUME → PAUSE → RESUME → READY_RECONFIRMED`；两库映射完整且稳定；无作用域越界 | **在 B 安装归因条件下通过** |

H2–H7 是正式 Hook Runtime 开发中的风险递减闸门；K/G 轨与本台账独立。H0/H1 不抵扣身份/GMS、容器稳定性或真实翻译证据。

## 5. H0 验证记录

### 5.1 已证事实

- LSPosed 活动配置的唯一目标作用域为 `jp.gree_ent.mushoku`；
- 三次冷启动使用不同目标 PID，每次恰好一条 `MODULE_LOADED`；
- 已观察运行中 `SCOPE_VIOLATION=0`；
- 对照应用 `com.android.settings` 无探针事件；
- 移除目标作用域后，目标进程在采样窗口内稳定存在、探针事件为零且无 crash/ANR；随后恢复作用域。

### 5.2 判定

H0 **通过**。它只证明 loader/作用域机制成立，不证明文本 Hook、翻译或产品可靠性。

### 5.3 持久化证据

- [`../experiments/root-lsposed-h0-h1-evidence.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/root-lsposed-h0-h1-evidence.json)

## 6. H1 验证记录

### 6.1 条件 B

- 同一份未修改 base APK 和 arm64 split；
- 安装会话声明 `-i com.android.vending`；
- 系统观测：`installerPackageName=com.android.vending`、`initiatingPackageName=com.android.shell`、`originatingPackageName=null`、`packageSource=1`。

这表示安装来源归因条件已经建立。它不是 Google Play 正式下载、Play ownership、许可证结果、PAIRIP 完成或 Play Integrity 证据。

### 6.2 已证事实

- fresh LSPosed WAL 一致性查询为 `integrity_check=ok`；模块已启用，唯一目标作用域为目标游戏；
- fresh 运行 ID：`13165770e0b69-16253`，PID：`16253`；
- 前台序列：`UnityPlayerActivity → HOME → UnityPlayerActivity`，PID 保持不变；
- 事件序列号：`INITIAL_RESUME=7`、`PAUSE=15`、`RESUME=16`、`READY_RECONFIRMED=17`；
- `LINKER_LOAD_PHASE=4`、`LIBRARY_READY=2`、`SCOPE_VIOLATION=0`；
- `READY_RECONFIRMED` 报告 `libunity.so` 和 `libil2cpp.so` 映射完整、存在且相对基线稳定。

### 6.3 判定

H1 **在 B 安装归因条件下通过**。该结论是 Hook 轨加载/恢复机制证据，不是游戏可玩性、许可证服务、原始 Stage 0 或翻译功能结论。

### 6.4 持久化证据

- [`../experiments/h1-b-installer-attribution-evidence.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/h1-b-installer-attribution-evidence.json)
- [`../experiments/h1-b-lsposed-scope-evidence.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/h1-b-lsposed-scope-evidence.json)
- [`../experiments/h1-b-resume-evidence.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/h1-b-resume-evidence.json)
- [`../experiments/root-lsposed-h0-h1-evidence.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/root-lsposed-h0-h1-evidence.json)

三份 B 条件证据只保存复核结论所需的脱敏字段，并各自记录原始捕获文件名、SHA-256、字节数、来源边界和局限。原始设备捕获不进入公开仓库。

## 7. 历史阻塞记录

探针 0.3.0 的早期 PID `18721`、`20428` 运行进入 `com.pairip.licensecheck.LicenseActivity` / Play Store paywall 后退出。它们作为历史失败条件保留在 `root-lsposed-h0-h1-evidence.json`，不再代表 B 条件下的 H1 当前结论，也未执行任何许可证或 Integrity 绕过。

## 8. Hook 轨前置验证收尾条件

- H0 通过；
- H1 在明确的 B 安装归因条件下通过；
- 条件、事实、限制和历史失败均已进入仓库内持久化证据；
- 证据不含设备串号或账号凭据；
- 后续开发不得把 H0/H1 外推成未验证能力。

满足以上条件后，只能将 H0/H1 标记为 **通过**，并用于 Hook Runtime 接口设计。项目整体 Stage 0 决策见 `docs/initial-plan.md`：容器化开发已获批准，身份/GMS 0A/0B 仍为 0/2。

## 9. 正式开发阶段的后续闸门

1. 设计并实现稳定的 Hook Runtime 与禁用/卸载可靠性；
2. 解析固定版本 IL2CPP 元数据并建立版本拒绝机制；
3. 在真实游戏界面取得可核对的进程内日文文本，并记录 adapter 生成的文本 ID/固定特征；
4. 实现确定性规则映射和第一条固定中文：`textId` → 固定特征 → 上下文约束原文匹配，未知或冲突项不输出；
5. 用户显式启用模块后，记录其通过公开 Engine/Hook Adapter 注册 guest-local Hook、使用自有 loader/substrate 或生成 Rule Pack 的实际行为；普通 Rule Pack 只承载确定性数据，不执行 Hook。用户模块可加载 `.so`、DEX/JAR、地址/偏移、原始 Hook、模式、字节补丁或其他载荷；进程内模块按拥有目标进程地址空间和实际 Linux UID 权限的受信代码处理，loader 作用域不是恶意模块安全隔离。所有这类运行及后续未恢复可信可写状态基线的无模块运行均为用户模块环境观察，不进入官方 H5/H6 或 A/B/C 基线。
6. 验证官方 guest-local registration 的运行时可靠性：官方证据从干净进程启动且全程不加载用户模块，制品摘要经模块权限之外可信复核，并从可信快照重建、清空后官方初始化 guest 可写状态，或完整复核其来源与摘要；由官方 Adapter 复核 package/version/signature/build ID、实际方法签名、对象/组件上下文、线程、重入策略和进程代次。用户模块的 Kernel Identity、loader/substrate、声明及实际作用域、载荷、可写状态来源/摘要和失败/崩溃只在独立的用户模块环境观察中记录，不设置逐 Hook 预审或能力 ceiling。官方首轮不使用独立屏幕通道，但用户模块可自行选择并建立独立证据。
7. 完成冷启动、菜单、剧情/战斗、前后台、进程重启和资源泄漏回归；
8. 完成 GMS、许可、账号、网络、后端和 Integrity 的实际调用契约；
9. 开发免 Root 容器基座并迁移同一载荷接口；
10. 完成支持矩阵、发布、升级和长期兼容性验收；第一阶段不接入机器翻译或在线翻译。

真实设备上的“现在是否能玩”可作为独立环境行为记录，用于纠正风险判断和安排正式开发优先级；它不能反向扩大 H0/H1 的 Hook 轨前置结论。

### 独立环境观察（不属于 H0/H1 验收）

- 客观实机证据确认目标 `UnityPlayerActivity` 已进入战斗界面；
- 用户直接反馈“打开玩了，感觉基本上功能都是正常的”，该内容单列为主观环境观察；
- 自动 MENU 点击受强制教程遮罩影响，未确认菜单面板打开，不判定菜单自动化通过；
- 完整记录见 [`../experiments/p01-environment-observation-20260814.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/p01-environment-observation-20260814.json) 和 [`../experiments/p01-menu-operation-20260814.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/p01-menu-operation-20260814.json)。

这些观察用于安排正式开发优先级，不是 H0/H1 的通过条件，也不扩大 Hook 轨前置结论。

## 10. 证据更新纪律

每条新记录必须包含：

- 记录 ID、时间、目标版本和 APK 摘要；
- 安装来源条件和唯一处理变量；
- run ID/PID、实际步骤和直接观测；
- 仓库相对证据路径；
- 判定与明确未证明项；
- 若原始捕获不入库，记录原始文件名、SHA-256、字节数和受控存储说明。

APK、设备类型、安装归因、探针或 Hook Runtime 版本变化时新增记录，不覆盖旧结论。

## 11. 相关文档

- [`../../README.md`](../../README.md)
- [`../initial-plan.md`](../initial-plan.md)
- [`root-lsposed-il2cpp.md`](root-lsposed-il2cpp.md)
- [`gms-detection-contracts.md`](gms-detection-contracts.md)
- [`container-modifications.md`](container-modifications.md)
- [`../experiments/root-lsposed-h0-h1-evidence.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/root-lsposed-h0-h1-evidence.json)
