# Root + LSPosed Unity/IL2CPP Hook 机制验证

## 状态

**H0/H1 历史 Root + LSPosed 机制已通过；D2 的产品 Hook Runtime 已在受控 guest 中完成 M3/H2/H3/H7。** 历史脱敏证据见 [`../experiments/root-lsposed-h0-h1-evidence.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/root-lsposed-h0-h1-evidence.json)，D2 产品证据见 [`../experiments/d2-android16-hook-runtime-evidence-20260828.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d2-android16-hook-runtime-evidence-20260828.json)。

- Android 16 / API 36、arm64-v8a、KernelSU root、SELinux Enforcing；
- LSPosed `v2.0.3 (7716)` 的活动配置只把探针作用于 `jp.gree_ent.mushoku`；
- 三次冷启动分别在不同目标 PID 中各记录一次 `MODULE_LOADED`，且 `SCOPE_VIOLATION=0`；
- 对照应用 `com.android.settings` 没有探针事件；
- `libunity.so` 与 `libil2cpp.so` 在三次冷启动中均记录完整 linker pre/post、load address、加载线程、单调时钟、ELF build ID 与 SHA-256；
- 作用域移除负对照中，目标 PID `20805` 在采样窗口内稳定存在，清空后的 `GtpHookProbe` 事件数为 0，且没有 crash/ANR；
- 作用域随后已恢复，UI 勾选为 `true`，活动 scope 重新包含 `jp.gree_ent.mushoku`，模块保持启用且数据库 `integrity_check=ok`；
- 探针 0.3.0（versionCode 2）已在目标进程中通过运行时 classloader 解析并安装 `UnityPlayerActivity.onPause`/`onResume` Hook。
- 两次早期运行（PID `18721`、`20428`）均记录 `INITIAL_RESUME`、两条 `LIBRARY_READY`、四条真实 `LINKER_LOAD_PHASE`、`PAUSE` 和 `SCOPE_VIOLATION=0`；它们随后进入 `LicenseActivity`/Play Store paywall 并退出，作为历史阻塞运行保留。
- B 条件使用同一原版 APK，只通过 `install-multiple -i com.android.vending` 建立 `installerPackageName=com.android.vending` 安装归因；`initiatingPackageName` 仍为 `com.android.shell`。
- fresh 活动 LSPosed WAL 快照 `integrity_check=ok`，模块已启用且唯一作用域为 `jp.gree_ent.mushoku`。
- fresh 运行 `13165770e0b69-16253` 在 PID `16253` 中依次记录 `INITIAL_RESUME`、`PAUSE`、`RESUME`、`READY_RECONFIRMED`；前台从 `UnityPlayerActivity` 切到 HOME 后返回同一 Activity，PID 保持不变。
- `READY_RECONFIRMED` 证明 `libunity.so` 与 `libil2cpp.so` 映射完整且相对基线稳定；本次仍只有最初四条 linker phase 事件、两条 `LIBRARY_READY`，且 `SCOPE_VIOLATION=0`。
- 该结论只覆盖上述安装归因条件下的 H1 Hook/恢复机制；未验证 Play ownership、许可证结果、PAIRIP 完成、Play Integrity、菜单可用性、运行时文本或完整游戏可玩性。

H0 按原始条件通过。H1 在明确限定的安装归因 B 条件下通过；尚未取得运行时文本或呈现译文。

D2 受控 fork 不依赖 Xposed 类型作为外部接口：`HookRuntime.open → HookRuntimeLease.onLibraryReady/state/close` 绑定 `GuestSessionRef` 和 process generation；固定无职 Adapter 校验版本、签名、metadata、Unity/IL2CPP build ID 与 SHA。generation 180 完成 `TMP_Text.set_text(System.String)` selector、无副作用 native probe 与 Java lifecycle probe；generation 190 禁用控制无回调且不阻断 D1；generation 196/201 重新观察双库。secure Keyguard 下 Activity STOPPED 的时间不计入 Hook 初始化预算。

## 目的

在不依赖容器的真实目标进程中证明翻译载荷所需的最小机制：

```text
目标进程命中
  → 观察 Unity/IL2CPP 库加载
  → 定位稳定文本点
  → 取得一条真实日文
  → 确定性规则命中
  → 只读呈现一条中文
```

本轨不要求可用 MVP、剧情翻译、通用 IL2CPP 框架或免 Root 运行。

## 固定输入

- 目标 base/split SHA-256 与 `../initial-plan.md` 一致；
- 设备 fingerprint、boot ID、LSPosed/zygisk 模块版本、目标版本、进程 PID/UID 和 APK path 在每次实验开始时记录；
- 初始安装来源状态单独记录，但 Hook 机制判定不由许可证结果代替；
本台账的 H0/H1 实验 loader 配置固定只向目标包注入，默认不注入 Play、GMS、system_server 或其他应用；这是该实验的处理变量和官方基线条件，不是恶意模块隔离，也不是对用户模块作用域的产品能力上限。用户模块实验必须记录声明及实际作用域、loader/substrate 和 Kernel Identity。

## 技术边界

### Java/ART Hook

优先使用现有 LSPosed 模块入口验证类加载、Activity 生命周期和 UnityPlayer Java 层事件。产品 Hook Runtime 的长期候选是 LSPlant；本实验可借助 LSPosed 装载，但不得让载荷接口依赖 Xposed 类型。

### Native Hook

官方路径的 Engine/Hook Adapter 可在其内部使用 ShadowHook 或只读 linker/load 观测；不得复用旧 SandHook/Pine。官方 native 载荷只在目标进程初始化一次，并能处理 `libunity.so`/`libil2cpp.so` 晚加载；这些限制适用于官方 Adapter 和本台账探针，不是用户模块的技术禁令。用户显式启用的模块可由自身 loader/substrate 提供或替换 native、DEX/JAR、Java/ART/native Hook、地址/偏移和补丁实现；其作用域与结果另行记录。

### 文本策略

先选择只读观测点，不直接改写游戏内存。候选按风险从低到高：

1. Unity/IL2CPP 对 managed `String` 进入 UI setter 前的参数；
2. TextMeshPro / Unity UI 文本 setter 的 native bridge；
3. 由元数据解析得到的特定方法入口；
4. 最后才考虑引擎内部布局或对象扫描。

官方 Adapter 和本台账不以硬编码偏移作为长期接口；官方固定版本实验若确需偏移，只能由平台维护的 Adapter 在内部使用，并同时记录 ELF build ID、库 SHA-256 和验证方式。该官方实验不接收社区载荷提供的绝对偏移、原始地址、原始指针、字节模式或字节补丁；这一条件保护官方基线，不限制用户模块自行选择这些实现技术。用户模块运行后若原件摘要无法由模块权限之外的可信主体复核，或摘要不匹配，则该运行不具备官方证据资格。

## 分阶段实验

### H0：环境与作用域

产物：脱敏 JSON，包含 API/ABI、root/SELinux、LSPosed 模块版本、目标版本、作用域配置证明。

通过：模块仅在目标 PID 记录一次 `MODULE_LOADED`；对照应用无日志；三次冷启动 PID 更新但作用域不漂移。

当前判定：**通过**。作用域活动配置只包含目标包；三个冷启动 PID 分别为 `26976`、`27586`、`27828`，每次恰好一个 `MODULE_LOADED`；对照应用事件数为 0；作用域移除控制另有稳定 PID `20805`、零探针事件和零 crash/ANR 证据。模块禁用态不是 H0 的必要条件，归入 H2。

本 H0 官方实验停止条件：探针只有扩大为全局作用域、关闭 SELinux 或修改目标 APK 才能加载。该条件保护 H0 基线，不禁止用户模块在其他已记录 substrate 中选择更广作用域或使用独立派生副本。

### H1：库加载与恢复确认

处理：在不改写参数、返回值或内存的前提下，注册真实 linker 观测，并通过目标 classloader 解析并 Hook `UnityPlayerActivity.onPause`/`onResume`；恢复确认在独立 daemon executor 中读取 `/proc/self/maps`，只产生 `RESUME`/`READY_RECONFIRMED` 或显式失败/延迟事件，不重发 linker 回调。

证据：两库实际 path、load address、ELF build ID、文件 SHA-256、加载线程和时序，以及 `INITIAL_RESUME`、`PAUSE`、`RESUME`、`READY_RECONFIRMED` 的同一 run/PID 关系。

当前判定：**在安装归因 B 条件下通过**。fresh 运行 `13165770e0b69-16253` 的 PID `16253` 在 `UnityPlayerActivity → HOME → UnityPlayerActivity` 过程中保持不变，并依次产生 `PAUSE`、`RESUME` 与 `READY_RECONFIRMED`；两库映射完整且相对基线稳定，`SCOPE_VIOLATION=0`。旧的 PID `18721`、`20428` 许可证流程阻塞运行保留为历史记录，不再代表当前 H1 结论。该通过不外推到 Play ownership、许可证、PAIRIP、Integrity 或游戏可玩性。

### H2：基础 Hook 可靠性

处理：选择无副作用的 Java 生命周期点和一个只读 native 函数，记录进入/退出、线程和递归深度。

通过：调用次数与对照事件相符；无无限递归、ANR 或对象生命周期破坏；禁用模块后日志完全消失。

### H3：IL2CPP 元数据解析

处理：对固定目标版本解析 `global-metadata.dat` 与 `libil2cpp.so`，建立 image/class/method 映射；不扫描任意对象内存。

通过：运行时验证至少一个已知 Unity 类型和一个文本相关方法的名称、参数数量与地址一致；库更新时旧映射明确拒绝运行而不是继续使用。

### H4：真实文本观测

处理：在一个固定、可重复进入的目标界面观察文本 setter 参数。

通过：结构化记录至少一条屏幕上可人工核对的日文原文，包含方法、线程、时间、对象/场景关联和脱敏截图摘要；重复进入三次文本一致。不得把日志常量、APK strings 或 OCR 结果冒充运行时文本。

### H5：确定性规则载荷接线

处理：官方 H5 将 H4 的 `TextObserved` 事件送入确定性规则引擎，按 `textId` → adapter 固定特征 → 上下文约束的 exact/normalized 原文匹配的固定顺序查找固定译文。用户显式启用模块后，可以使用公开 Engine/Hook Adapter，也可以由自己的 loader/substrate 实现文本观察、Hook、补丁、Rule Pack 或其他取文与呈现；普通 Rule Pack 文件只承载数据，不执行 Hook。

官方 Adapter 注册路径从干净进程启动且从启动到停止全程不加载用户模块；制品摘要由模块权限之外可信复核，guest 可写状态从可信快照重建、清空后由官方路径初始化，或完整复核来源与摘要；随后复核 package/version/signature/build ID、adapter、实际方法签名、接收对象/组件上下文、线程、重入策略和进程代次，不匹配时拒绝或跳过注册且不静默替换目标。上述复核只约束官方兼容 seam，不是用户模块能力白名单。任意进程内用户模块按拥有目标进程地址空间和实际 Linux UID 权限的受信代码处理；摘要不匹配时撤销官方基线资格。

官方 H5 通过：一条真实运行时日文文本按固定 ID 或固定特征命中一条固定中文，并由同一 guest 内平台提供且与目标版本绑定的 Engine/Hook Adapter 的进程内呈现 seam 显示；禁用官方规则或 Adapter 后中文消失。官方路径异常时停止 Hook、原值透传、安全卸载或重启 guest，且不改变官方基线中的游戏身份或许可证语义。任何曾加载用户模块的运行及后续未恢复可信可写状态基线的无模块运行一律只记为用户模块环境观察，不计入官方 H5 或 A/B/C 基线；safe mode、重启和重新导入 APK 不能单独恢复该基线。

官方 H4–H7 不使用独立 overlay、悬浮窗、MediaProjection、OCR 或图片翻译作为首轮取文/呈现通道；第一阶段官方路径不接入机器翻译、在线翻译或自动回退。该条款是官方验收和证据边界，不限制用户模块自行选择屏幕辅助或其他实现；用户模块结果必须建立独立证据，不能替代官方进程内 C 证据。

### H6：稳定性重复

场景：官方 H6 从干净进程启动且全程不加载用户模块，制品摘要可信复核，guest 可写状态从可信快照重建、清空后官方初始化或完整复核来源与摘要；执行三次冷启动、五次界面进入/退出、前后台、旋转/分辨率变化（若游戏支持）和目标进程死亡重启，并覆盖官方 Adapter 的目标版本与不匹配版本、方法/对象/线程不匹配、重复注册和新进程代次重新注册。用户模块另立运行记录，覆盖标识/版本、Kernel Identity、loader/substrate、声明及实际作用域、制品及可写状态来源/摘要、失败/崩溃和停止状态。

官方 H6 通过：满足上述干净制品与可写状态基线的运行中无 native crash、ANR、无限递归、重复初始化或持续增长的呈现对象、线程或映射；官方版本或运行时签名不匹配时注册被拒绝或跳过；禁用官方扩展后回调停止，超时或 watchdog 触发后安全卸载、原值透传或重启 guest；新进程不会复用旧进程中的 Hook 状态。

用户模块运行只证明实际行为，不证明平台批准或兼容：模块可以使用自己的 `.so`、DEX/JAR、绝对偏移、原始地址、原始指针、字节模式、字节补丁、全局注入或任意 native Hook。任何曾加载用户模块的运行及后续未恢复可信可写状态基线的无模块运行均为用户模块环境观察，不进入官方 H6 或 A/B/C 基线。A（许可证/GMS）、B（容器稳定性）和 C（取文/呈现）仍保留独立证据链。

### H7：容器可迁移 seam

官方 H7 将平台 Hook 实现和官方注册状态隐藏在结构化接口后；该 seam 供平台 Adapter 和可选使用它的用户模块复用，不要求所有用户模块采用：

- `LibraryReady(library, buildId, baseAddress)`；
- `TextObserved(source, context, monotonicSequence)`；
- `TranslationPresented(sourceId, ruleId)`；
- `GuestHookRegistered(extensionId, target, selector, operation)`；
- `GuestHookStateChanged(extensionId, status, sessionId, processGeneration)`。

通过：Root/LSPosed loader 与 guest callback/System.load loader 都能驱动同一官方载荷接口；官方注册状态绑定具体 guest session/process generation，新进程重新注册；官方翻译核心不依赖 LSPosed、microG、容器内部类型或用户模块提供的原始 Hook 地址。官方版本/签名/方法上下文不匹配时拒绝，watchdog 或安全停止后不再回调。用户模块可以绕过该 seam，但其运行不构成 H7 或官方兼容性证据。

## 证据与安全要求

- 不记录 Google 账号、token、设备序列号或代理凭据；
- 截图只保留目标文本区域，并记录 SHA-256；
- 每个事件包含 run ID、monotonic sequence、PID、process、process generation、source module 和版本；
- 用户模块运行记录来源、标识/版本/摘要、用户启用状态、loader/substrate、声明及实际作用域、目标 session/PID/process generation、原件或派生副本摘要、首次调用、失败/崩溃和停止原因；不得记录账号、token 或未脱敏文本。
- Hook 禁用/停止及替换操作原值透传或安全卸载，是 H2 及后续可靠性阶段的官方对照要求。对用户模块，watchdog、卸载和重启只作尽力恢复；同进程模块可以破坏这些机制并持久修改 guest 可写状态。任何曾加载用户模块的运行及后续未恢复可写状态基线的无模块运行均为用户模块环境观察；后续官方基线必须从干净进程启动、全程不加载用户模块，可信复核制品摘要，并重建/清空 guest 可写状态或完整复核其来源与摘要。safe mode、重启和重新导入 APK 不能单独恢复基线。
- 失败日志、截图与 tombstone 先脱敏再归档；截图只保留目标文本区域并记录 SHA-256。

当前 H1 历史机制证据仍保留；D2 产品路径已单独完成 H2/H3/H7 和禁用控制。H4 真实文本观测、H5 中文呈现与 H6 完整稳定性重复仍未完成；D2 通过不代表 H4/H5 或 D3 GMS 通过。

## 停止条件

- 对官方路径，若只能通过修改/重签目标 APK、关闭 SELinux、全局注入或 Hook 许可证/Integrity 才能继续，必须停止该官方方案；用户模块可生成派生副本或进行运行时修改，相关结果不属于官方基线。当前同 UID 拓扑不声称能阻止恶意模块改写可达字节，摘要不匹配时须重新导入；
- 对官方 Adapter，文本点若只能依赖不可验证的随机偏移，或在目标更新后静默误命中，必须停止该版本；用户模块可自行选择定位方式，但其结果只作为用户模块环境观察；
- 任一官方或用户模块 Hook 若引入可重复崩溃、ANR、无法停止或宿主不可用，停止具体扩展并记录原因；同进程用户模块的有意内存/运行时修改属于其开放能力，不等于官方兼容性声明。

## 结果解释

H0–H7 分阶段通过仍只是 C 机制证据，不是完整剧情翻译或免 Root 产品。只有将同一载荷接口迁入通过容器轨验证的 loader，并在真实游戏路径重复验证，才进入产品级 C 证据链。
