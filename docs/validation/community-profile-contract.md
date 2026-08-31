# 社区 Game Profile、Rule Pack 与用户模块

## 目的

社区扩展用于维护受支持游戏的取文、呈现和译文。本契约采用与 Xposed/LSPosed、Magisk/KernelSU 模块生态一致的责任模型：**用户主动安装并启用可执行模块，用户承担模块行为风险；平台不以逐 Hook 审批限制模块实现。**平台仍负责正常工作流的包/session 路由和官方证据准入，但在当前同 UID/同进程拓扑下，不把这些接口约定宣称为抵御恶意模块的宿主、跨 guest 或原件存储安全隔离。

平台识别三类社区制品：

- **Game Profile**：描述目标游戏版本、兼容状态、推荐 Adapter 和扩展来源；它本身不执行代码。
- **Rule Pack/规则文件**：保存确定性文本映射和上下文数据；它是纯数据。
- **User Module/用户模块**：用户显式启用的可执行扩展，可以包含源码脚本、DEX/JAR、native `.so`、Java/ART/native Hook、地址或偏移解析、模式匹配、补丁逻辑，以及模块自行选择的取文或呈现方式。

## 信任与责任

- GitHub、本地目录、个人仓库、作者身份、star、签名或社区评价都不等于平台背书。
- 平台在安装或启用界面展示可取得的来源、版本、revision、摘要和风险提示；固定 commit、摘要、签名与审计是作者或用户可选的治理手段，不是模块运行门槛。
- 外部模块默认不自动启用。用户显式启用后，即接受其崩溃、性能、隐私、账号、内容质量、版权和数据修改风险。
- 平台不为模块建立逐 Hook capability、request/grant、limits ceiling、代码审核或逐字段批准流程，也不根据实现技术禁止 `.so`、DEX/JAR、原始 Hook、偏移、指针、模式或补丁。
- 任意 DEX/native Hook 一旦进入目标 guest 进程，就与该进程共享地址空间和实际 Linux UID 权限；它应被视为用户授予目标进程权限的受信代码。用户选择的作用域和平台 loader 配置只决定正常加载路由，不是抵御恶意模块的安全边界。同 UID 模块可能绕过 Java 路由直接访问可达文件，root/内核 substrate 还可能取得更广权限；实验必须记录声明作用域、实际作用域和 Kernel Identity。

## 原版制品、派生副本与保护等级

- 平台为导入的 base APK、split APK 和原始 asset 保存来源与预期摘要；官方基线只接受重新校验后与该记录一致的字节。平台提供的正常写入接口不就地修改这组字节，持久修改通过明确标记的派生安装/副本表达。
- 当前应用级 VirtualApp 拓扑尚未证明能抵御同 UID 或同进程恶意 native 模块：若模块能访问原件存储，它可以绕过 Java 层约定直接写文件，也可能干扰同进程校验。因此“原件不可变”目前是官方工作流和证据准入规则，不是已实现的强制安全边界。
- 发现摘要不匹配时，该安装和后续运行立即失去官方基线资格；平台从独立可信来源重新导入后才能恢复官方证据路径。用户模块可以修改运行时参数、返回值、内存、Hook 结果、呈现和可写数据视图，也可以创建 overlay 或派生副本。
- 若未来宣称对恶意模块强制保护，必须先实证：模块承载进程与 carrier/其他 guest 使用不同 Linux UID（必要时不同 SELinux domain），原件由独立 UID 的制品保管进程或内核只读挂载持有，只向 guest 暴露只读文件描述符/映射，并由模块权限之外的主体完成摘要复核。该隔离配置尚未实现或验收。
- “不要求不可变 snapshot”只指平台不强制把模块源码固定到某个 revision，不改变官方证据必须匹配已知原件摘要的要求。
- 原件摘要匹配不证明 guest 可写状态干净。用户模块可以持久修改数据目录、数据库、存档、配置、缓存、生成文件或其他同 UID 可写状态；后续无模块进程会继承这些状态。
- 官方证据运行前，可写状态必须满足二选一：从模块权限之外维护的可信干净快照重建，或清空后由官方路径重新初始化；若业务必须保留状态，则须完整记录每项输入的来源与摘要，并由模块权限之外的可信主体复核。不能满足任一条件时，只能记为用户模块环境观察。
- 禁用模块、safe mode、进程/guest/容器重启或重新导入 APK 都不能单独恢复可写状态基线；这些动作必须与上述可信重建、清空初始化或完整来源/摘要复核组合。

## 官方路径与用户模块分层

平台维护的 Engine/Hook Adapter 是官方 first-class 兼容路径。平台可以为该路径提供稳定 selector、版本适配、生命周期、诊断和回归验证；这不构成社区模块必须使用的唯一接口。

用户模块可以：

- 使用平台 Adapter 提供的结构化注册接口；
- 自行加载 DEX/JAR 或 native 库；
- 自行定位方法、符号、对象、地址或偏移并安装 Java/native Hook；
- 修改参数、返回值、内存、Hook 结果、呈现、可写文件或资源视图；平台支持的持久改写流程生成明确标记的派生副本，不就地改写官方原件记录。未经强隔离时，恶意同 UID 模块仍可能绕过该流程，因此每次官方运行都必须重新验证摘要；
- 在所选 substrate 和权限允许时使用网络、文件、截图、OCR、MediaProjection、overlay 或其他取文与呈现机制。

平台不保证用户模块安全、正确、可卸载或与其他模块兼容。模块列表、启用/禁用、safe mode、崩溃归因、watchdog 和 guest/容器重启都是尽力恢复能力，不是权限审批、安全认证或恶意代码隔离；同进程模块可以破坏 watchdog、校验逻辑或进程本身。平台默认不把模块加载到未选择进程，但在缺少不同 UID/进程和内核强制存储隔离时，不宣称能阻止模块访问同 UID 可达的 carrier、其他 guest 文件或原件字节。

## 能力许可与证据声明分离

模块开放能力不等于平台把模块行为纳入官方产品承诺：

- 平台发布的兼容性、许可证、GMS、容器稳定性和翻译效果结论，只基于从干净进程启动且从启动到停止全程未加载任何用户模块的官方 Adapter/容器运行；输入摘要和 guest 可写状态基线还必须由模块权限之外的可信主体复核通过。
- 每次用户模块实验记录显式启用状态、模块标识/版本/摘要、声明及实际目标作用域、loader/substrate、原件或派生副本摘要、可写状态来源/摘要、失败或崩溃以及停止状态；host Kernel Identity、Guest Principal、Runtime Identity Projection 字段/接收方、原始调用链和端点观察可在启用诊断 profile 时附加。
- 任何曾加载用户模块的运行，无论模块是否声明只读、处理变量是否看似受控、最终是否禁用或输入摘要是否匹配，都标记为“用户模块环境观察”，不能进入官方 A/B/C 基线；此后无模块启动仍继承不可信可写状态，直至完成可信重建、清空初始化或完整来源/摘要复核。运行时身份投影视图、许可证路径、Integrity 状态、文本、呈现通道或派生副本等变化作为额外处理变量记录。
- 平台默认实现不把 Runtime Identity Projection 冒充宿主 Kernel Identity、真实端点 caller credential、Play ownership、许可证或 Integrity verdict；允许兼容链投影 Guest Principal，但用户模块选择的修改由用户负责。摘要不匹配会使官方基线失效，但原件重新导入只能恢复制品输入，不能清除 guest 可写状态；在强隔离实现前，平台也不声称能从物理上阻止恶意同 UID 模块改写可达字节。
- A（许可证/GMS）、B（容器稳定性）和 C（翻译效果）证据仍分别记录；模块加载成功不自动证明其中任何一条。

## Rule Pack

Rule Pack 只表达确定性数据：

- `textId -> fixedTargetText`；
- `fixedFeatureKey -> fixedTargetText`；
- 上述键不可用时的上下文约束 exact/normalized 原文匹配；
- 占位符、复数、格式字段和布局提示。

官方确定性匹配顺序仍为 `textId` → Adapter 固定特征 → 上下文约束原文；未知或冲突项不输出。该约束只定义 Rule Pack 和首轮官方翻译路径，不限制用户模块实现自己的匹配、网络、生成或修改逻辑。

## 模块加载与恢复

- 用户模块可以声明目标 package/version/ABI、作用域、入口、依赖和推荐加载顺序；这些是模块元数据和加载意图，不是安全授权边界。
- 平台 loader 默认只把模块注入用户选择的 guest，并可提示目标版本或 ABI 不匹配；同进程模块加载后是否遵守该意图由模块负责。用户模块是否继续加载由用户和具体 loader 决定，平台维护的官方 Adapter 则必须拒绝未经验证的版本，避免官方兼容性误声明。
- 新进程是否重载模块、模块如何保存自身状态以及是否可卸载，由模块和 loader 决定。未实现不同 UID/进程隔离时，不得把“未注入 carrier/其他 guest”外推为其文件或内存绝对不可达。
- safe mode 应尝试在不加载第三方模块的情况下重启对应 guest 或容器；重复崩溃时可以建议或自动进入 safe mode。它只提供恢复机会，不能证明恶意模块未持久修改同 UID 可写状态；进程重启、safe mode 或重新导入 APK 均不能单独恢复官方基线，仍须可信重建/清空 guest 可写状态，或由模块权限之外的主体完整复核其来源与摘要。

### 模块清单示例（非运行时 schema）

> 以下 JSON 仅说明可记录的信息，不是固定 schema、授权对象或能力白名单；`example-*` 均为占位值。

```json
{
  "schema": "gtp.user-module-example/v1",
  "moduleId": "example-module",
  "moduleVersion": "example-version",
  "moduleDigest": "example-module-digest",
  "source": "example-source",
  "targets": ["jp.gree_ent.mushoku"],
  "declaredScope": "example-selected-scope",
  "actualScope": "example-observed-scope",
  "loader": "example-loader",
  "substrate": "example-substrate",
  "isolationMode": "same-process-trusted",
  "artifactProtection": "hash-verified-baseline",
  "entrypoints": [
    {"type": "script", "path": "example-script"},
    {"type": "dex", "path": "example-module.jar"},
    {"type": "native", "path": "libexample.so"}
  ],
  "artifactContext": {
    "originalDigest": "example-original-digest",
    "derivedDigest": null
  },
  "writableStateContext": {
    "mode": "module-influenced",
    "baselineId": null,
    "stateDigest": null
  },
  "enabledByUser": true,
  "runState": "example-stopped-state"
}
```

历史严格方案中的 `sha256:64-lowercase-hex-digits` 和 `request-id-from-submitted-request` 仅为旧文档占位文本，不能当作现行模块 schema；若保留摘要算法实验，应与模块加载路径隔离。

## 取文与呈现路线

- 首轮官方验收仍以 guest 进程内取文和进程内呈现为 first-class 路径，因为该路径是当前产品目标和 C 证据对象。
- 截图、OCR、MediaProjection、overlay 和图片翻译不进入首轮 MVP 验收，也不能替代当前 H4–H7 的进程内证据。
- 这些屏幕辅助机制不是永久禁用能力；后续可以作为独立、可选的 Adapter 或社区模块接入，并建立自己的证据与产品声明。
- 第一阶段官方路径仍不接入机器翻译、在线翻译或自动回退；用户模块不受此产品范围限制。

## 结果解释

模块来源、用户启用记录和一次成功运行只证明用户选择并执行了该模块。官方原件基线、可信可写状态基线、派生副本、用户模块结果、屏幕辅助结果和官方 Adapter 结果必须按实际处理变量分别记录，不得互相冒充。派生运行不会在证据语义上重新定义父级原件；若同 UID 模块实际改写可达字节或 guest 可写状态，则后续无模块启动仍不具备官方证据资格，只有模块权限之外的可信制品复核加可写状态重建/清空，或完整来源与摘要复核，才能恢复。