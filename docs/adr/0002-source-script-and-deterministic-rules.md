---
status: accepted
---

# 采用用户负责的开放模块与确定性 Rule Pack

社区扩展分为 Game Profile、纯数据 Rule Pack 和用户模块。用户模块采用类似 Xposed/LSPosed、Magisk/KernelSU 的责任模型：模块可以包含源码、DEX/JAR、native `.so`、Java/native Hook、地址/偏移、模式匹配、补丁以及模块自行选择的取文与呈现逻辑；用户显式启用并承担风险。平台展示来源和版本，但不要求模块源码采用不可变 snapshot、allowlist、人工审计、逐 Hook capability、request/grant 或资源 ceiling。目标游戏的原件摘要是官方证据准入条件，不是当前同 UID 拓扑已实现的恶意模块隔离保证。

平台维护的 Engine/Hook Adapter 是官方 first-class 兼容 seam，不是社区模块唯一允许的实现。官方 Adapter 对自身支持的 package/version/signature/build ID、方法签名、对象上下文和进程代次负责；用户模块可以绕过该 seam 使用自己的 loader 和 Hook 逻辑。任意 DEX/native Hook 加载进目标 guest 后与该进程共享地址空间和实际 Linux UID 权限，按受信进程内代码处理；用户选择的作用域和 loader 配置只是正常加载路由，不是恶意模块安全边界。当前应用级 VirtualApp 拓扑不承诺同 UID 模块无法访问 carrier、其他 guest 文件或原件存储；root/内核 substrate 的更广能力按实际环境记录。模块启停、safe mode、崩溃归因、watchdog、安全卸载和重启仅是尽力恢复能力。

官方基线只接受从干净进程启动、从启动到停止全程未加载任何用户模块，制品摘要由模块权限之外可信复核，且 guest 数据库、存档、配置、缓存等可写状态从可信快照重建、清空后由官方路径初始化，或完整复核来源与摘要的运行。任何曾加载用户模块的运行及后续未恢复可写状态基线的无模块运行均记为用户模块环境观察，不能进入官方 A/B/C 基线。平台支持的持久修改生成独立标记的派生副本。当前尚未实现以不同 Linux UID/进程（必要时独立 SELinux domain）承载模块、由独立 UID 制品保管进程或内核只读挂载保存原件的强隔离配置，因此不宣称能阻止恶意同 UID 模块直接改写可达文件；摘要不匹配时须重新导入，但重新导入 APK、safe mode 或进程重启都不能单独恢复可写状态基线。

Rule Pack 的官方确定性路径仍按 `textId` → Adapter 固定特征 → 上下文约束的 exact/normalized 原文顺序匹配固定译文；未知或冲突项不输出。该规则只约束纯数据 Rule Pack 和首轮官方翻译路径，不限制用户模块采用其他匹配、网络、生成或修改方式。

首轮官方翻译仍以 guest 进程内取文和进程内呈现为 first-class 路径。截图、OCR、MediaProjection、overlay 和图片翻译不进入首轮 MVP 或当前 H4–H7 证据，但不永久排除；后续可以作为独立可选 Adapter 或社区模块接入。第一阶段官方路径不接入机器翻译或在线翻译，用户模块不受此产品范围限制。