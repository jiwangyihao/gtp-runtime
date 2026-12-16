---
status: accepted
---

# 以类型化 Provider Lease 承载端到端传输会话

Android 36 会在 `ContentProviderNative` 业务分派前校验 `AttributionSource` 与实际 Binder caller UID/PID。A、B、C 三个固定候选都没有可达的 per-transport session seam：它们的 authority 分流、Provider wrapper、进程级 caller 映射和全局 Parcel 投影无法在同一条记录中绑定 Guest Principal、实际 transport 身份、目标 Provider 代次与回传 caller。GTP 因此在 D1–D3 自行拥有这项核心契约，不把它继续拆成候选局部身份补丁。

## 决策

GTP 采用**类型化、线性的 Provider Lease** 作为 Provider transport session 模块的唯一 caller seam：

```text
ProviderTransport.open<K : ProviderKind>(
    sender: GuestSessionRef,
    target: ProviderTarget<K>
) -> Result<ProviderLease<K>, OpenFailure>

ProviderLease<K>.call<R>(
    operation: ProviderOperation<R>
) -> Result<ProviderReply<R>, CallFailure>

ProviderLease<K>.close()
```

`ProviderKind` 是封闭的 `SystemProviderKind` 或 `VirtualProviderKind`；两类 lease 在类型和运行时记录上都不可互换。`GuestSessionRef` 由 GTP 进程管理器签发并绑定 `(virtualUserId, packageName, guest session, process generation)`。`ProviderTarget<K>` 只表达已登记的 authority 与端点种类，不接受调用者提交 UID、PID、Binder、`AttributionSource`、目标进程或投影策略。`ProviderLease<K>` 是模块本地、不可由 caller 构造或跨 guest Parcel 传递的 opaque handle；Java/Kotlin 泛型只帮助避免误用，真正的校验依赖模块私有 nonce、状态和 generation。

每条内部 transport session 原子绑定：

- authority、Provider kind 与发送方 Guest Principal；
- 实际发送端 Kernel Identity，以及接收端从 Binder 观察到的 caller UID/PID；
- 目标 Provider 进程、process/provider generation 和 transport Binder；
- 该 kind 专用的 Parcel projection policy 与 return-caller policy；
- session nonce、transport generation、状态和 Binder death 关系。

每次 `call` 在内部生成密封的 invocation record，固定 lease generation、call ID、操作语义和显式因果关系。system Provider 的框架 `AttributionSource` 必须反映真实可校验的 transport caller；Guest Principal 只作为独立事实保留。virtual Provider 由 GTP 自有 adapter 在业务 handler 前同时验证 Binder proof、lease generation、target generation 与 invocation record，再从同一 session 恢复 Guest Principal；不得从 Binder UID/PID 反推 guest。递归、异步 callback 和回传使用密封 call record，而不是全局或 `ThreadLocal` caller。

Binder death、Provider restart、目标 process generation 改变或 guest session 结束都会撤销旧 lease。旧 lease 永不静默重绑到同 authority 的新 Provider；调用者必须重新 `open`。已经可能送达的非幂等调用返回 `IndeterminateDelivery`，不能未经证明自动重放。Cursor、文件描述符、callback gate 等派生资源继续绑定原 lease generation；`close` 禁止新调用，并按各资源契约排空或撤销在途使用。

Provider acquisition、route/session 表、Binder death、transport generation、Parcel projection、入站 accept/reply、caller 回传、重入因果链、结构化错误和证据记录全部隐藏在模块内部。system Android Provider adapter 与 GTP virtual/synthetic Provider adapter 是这个 seam 的两个真实 adapter；synthetic 红环与生产调用使用同一 `open/call/close` interface，不另设绕过校验的测试入口。

## 考虑过的方案

- **单次密封信封 Broker：**公开 interface 最小，也能集中 route、投影与重取；但单次 `exchange` 难以自然表达稳定/不稳定 `ContentProviderClient`、Cursor、文件描述符、callback 和取消的生命周期，最终仍会泄漏隐式 lease。保留其密封 per-call record、delivery phase 和 causality 作为租约模块内部机制。
- **声明式 Route Catalog + 事件溯源状态机：**transport epoch、竞态证据和可观察性最强；但五个公开操作、稳定 route key 与持久事件一致性把实现复杂度暴露给 caller，并引入当前不需要的日志恢复和单写者问题。保留其 epoch、tombstone、结构化事件与旧代次拒绝机制作为内部实现。
- **候选现有全局投影或 wrapper：**已被 API 36 system/virtual Provider 双向 mismatch 和 synthetic 红环反证，无法形成端到端 session 契约，明确拒绝。

## 后果

D1 已实现 `GuestSessionRef`、进程/Provider generation、类型化 target、lease table、system/virtual adapter 和 synthetic 红环；Provider acquisition 与调用已接入该 seam。7 个 JVM 测试覆盖种类隔离、跨 guest、旧 generation、Binder death/restart、非幂等 `IndeterminateDelivery`、close 与并发 lineage；Android 双 fixture 已完成本地和跨包 Provider 往返。D3 仍须以真实 GMS/GSF/Vending 路径验证业务结果。旧进程级 `callingBUid` 尚服务于非 Provider 兼容链，但 Provider 调用不再以它作为 lease/caller 恢复旁路。

synthetic 正向结果最多证明：指定 Guest Principal 经绑定的 lease generation、真实 Kernel endpoint 和指定 Provider 完成了 request/return 闭环。错误 kind、错误 UID/PID、跨 guest capability、旧 generation、Binder death、Provider restart、递归串线或迟到 reply 必须在业务 handler 前结构化拒绝。该模块不生成、改写或推导 `LICENSED`、Play ownership、账号授权、Integrity verdict 或任何后端业务结果；真实成功、失败和不确定性一律原样保留。

此决策现已在 D1 产品代码中实现；它不回填 P4-C 或上游原样能力，也不自动证明真实 GMS、许可证、Play ownership、账号授权或 Integrity 结果。D1 实证见 [`../experiments/d1-android16-m0-m2-evidence-20260825.json`](https://github.com/jiwangyihao/gtp-runtime/blob/v0.1.0/docs/experiments/d1-android16-m0-m2-evidence-20260825.json)。

2026-08-30 的 D3 为 bound/peek Service 建立了同一 session/process-generation 语义的 sibling `BindingLease`：发送方 guest、实际 Kernel UID/PID、发送方与目标 generation、连接 token 和 delegate Binder 在一条记录中绑定，每次 transaction 在业务 Binder 前校验，并在 unbind、Service/进程/transport 死亡时撤销。7 个 BindingLease 测试与冻结 microG Vending synthetic `checkLicenseV2` 服务端分派通过。解锁后真实无职前台路径又到达 Vending license reporting 和 Play Games sign-in-required，并返回 Unity；原始结果仍是许可报告错误与空账户，目标所需业务结果未闭合。这扩展了 transport 身份证据，但不能由 synthetic、路由可达或标题页替代 D3 业务通过。

## 设计验收不变量

D1 实现已在同一 `open/call/close` seam 上验证以下场景；D3 继续以真实 GMS adapter 和业务结果扩展，而不建立旁路：

- **端点与种类隔离**：system 与 virtual lease 的 authority、adapter、投影策略和回传策略不可互换；错误 UID/PID 或错误 Binder 在业务 handler 前得到结构化拒绝，并保留 Android `SecurityException` 原因。
- **代次与失效**：Binder death、Provider 重启、目标进程 incarnation 改变和 guest session 结束都使旧 lease/call 失效；同 authority 的新 Provider 只能得到新 generation，迟到 reply 不得附着到新会话。
- **递归与并发**：回调、异步 continuation 和跨线程重入携带显式 call lineage，不依赖全局 `ThreadLocal`；同一 lease 的并发 call 不串线，`close` 与在途调用的结果确定且不伪造回滚。
- **交付不确定性**：可能已经送达的非幂等操作返回 `IndeterminateDelivery`，只有明确幂等或未送达才允许重取/重试；不得以空 Cursor、`false` 或默认 Bundle 掩盖失败。
- **多游戏隔离**：不同 package、virtual user 或 guest session 即使共享宿主 UID/PID，也不能互换 lease、caller、reply 或 projection；system/virtual 同名 authority 不得静默 fallback。
- **红环与后端边界**：synthetic Provider 与真实 adapter 使用同一 seam；正向结果最多是 transport/session identity 闭环，真实 GMS、许可证、Play ownership、账号授权和 Integrity 结果必须来自真实端点并原样记录。

这些不变量已在 D1 的核心测试和 Android 双 fixture 中取得证据；真实 GMS/许可证/账号/Integrity 与 D2–D5 产品能力仍须按各自阶段独立验收。
