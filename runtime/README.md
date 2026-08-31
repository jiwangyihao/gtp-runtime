# GTP Runtime Android 16 基线

本目录是 GTP Runtime 的 Android 产品源码，源自固定上游 `Monster-GM/sandbox@0a4d3d437bcac0775d416cc1c9c8ba66017bebe5` 的干净 Git 对象树。完整导入信息见 [`UPSTREAM.json`](UPSTREAM.json)，发布前第三方处置见 [`THIRD_PARTY_RISK.json`](THIRD_PARTY_RISK.json)。

## 当前范围

- 许可证：GPL-3.0；第三方独立 LICENSE/NOTICE 继续保留。
- 首发矩阵：Android 16/API 36、`arm64-v8a`。
- carrier 包名：`top.jwyihao.gtp.runtime`；GitHub Releases 是官方 APK 的权威更新渠道。
- 社区构建不需要私有升级服务、渠道配置、生产签名或任何 secret。
- D1 已闭合：多包安装记录、base/split、installer attribution、full vUID、路径/Game Profile、进程代次、类型化 Provider Lease，以及固定无职 M0–M2。
- D2 已闭合：substrate-neutral Hook Runtime、固定无职 Unity/IL2CPP Adapter、双库/metadata/签名版本拒绝、无副作用 Java/native probe、禁用控制和 process generation 绑定。D3 已完成 Service BindingLease、冻结制品摘要和未修改 microG Vending synthetic 服务端负结果，并观察一次真实无职前台路径：许可报告错误、Play Games 空账户/sign-in-required、Provider/Service 路由可达且返回 Unity；目标所需业务结果仍未闭合。D4 已完成固定版本进程内文本纵切；D5-G1 至 G5 已关闭并完成稳定项目签名 release/R8 回归，G6 仅因第二款真实游戏输入缺失保持非阻断环境缺失。

## 构建

使用 JDK 17、Android SDK/build-tools 36.1.0 和 NDK 29.0.13846066：

```text
./gradlew :provider-lease-core:test :hook-runtime-core:test :app:assembleDebug :d1-fixture-target:assembleDebug :d1-fixture-peer:assembleDebug :d1-harness:assembleDebug
```

Windows 可直接使用固定 JDK 运行 Gradle Wrapper：

```text
<jdk17>/bin/java -Dorg.gradle.appname=gradlew -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain :provider-lease-core:test :hook-runtime-core:test :app:assembleDebug :d1-fixture-target:assembleDebug :d1-fixture-peer:assembleDebug :d1-harness:assembleDebug
```

输出包括 carrier，以及 `d1-fixture-target/`、`d1-fixture-peer/` 和 `d1-harness/` 的 debug APK；这些测试 APK 只用于 D1 回归，不进入发布载荷。

## D1 验证

结构化证据：[`../docs/experiments/d1-android16-m0-m2-evidence-20260825.json`](../docs/experiments/d1-android16-m0-m2-evidence-20260825.json)。

D1 验证了：

1. 两个普通 fixture 的安装、更新、卸载、user 0/1 状态、installer attribution、full vUID、Provider 和 bound Service 不串用；
2. system/virtual Provider 全部经 `ProviderTransport.open → ProviderLease.call → close` 路径；generation、Binder death/restart、旧代次拒绝、并发 lineage 和 `IndeterminateDelivery` 由 7 个 JVM 测试覆盖；
3. 固定无职 base+arm64 split 的 M0/M1/M2：标题页 `TAP TO START`、利用规约界面、HOME→Resume、stop→restart 和新 process generation。

验证未接受游戏利用规约，不证明条款后的完整游戏流程，也不证明 Play ownership、`LICENSED`、Integrity、D3–D5、真实文本、翻译或发布准入。

## D2 验证

结构化证据：[`../docs/experiments/d2-android16-hook-runtime-evidence-20260828.json`](../docs/experiments/d2-android16-hook-runtime-evidence-20260828.json)。

D2 验证了固定无职版本的 linker/IL2CPP readiness、TextMeshPro selector、只读 native probe、Java lifecycle probe、禁用控制和 generation 重注册。secure Keyguard 下 guest Activity 保持 STOPPED 的时间不会消耗 Hook 初始化预算；该边界有 JVM 测试和最终 Android 构建覆盖。

## D3 验证（部分完成）

结构化证据：[`../docs/experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json`](../docs/experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json)。

Service bind/peek 现以发送方 guest session、Kernel UID/PID、发送方与目标 process generation、连接 token 和 delegate Binder 签发线性 `BindingLeaseBinder`；每次事务在进入业务 Binder 前校验身份，并在 unbind、Service/进程/transport 死亡时撤销。冻结 Vending、GMS、目标 base 与 arm64 split 的设备内 SHA-256 全部匹配；synthetic fixture 到达未修改 Vending 的 `checkLicenseV2`，服务端原样记录未登录并抑制负结果，没有回调或伪造结果。

早期 instrumentation 采集受 secure Keyguard 和 Android 16 后台 Activity 启动限制影响，只作为环境边界保留。随后从真实 carrier 前台点击固定无职：Unity Activity 在 90 秒窗口末仍为前台；LicenseClient 连接 Vending 后记录 license reporting 请求错误；Play Games GAMES 请求返回空账户/sign-in-required，Resolution/SignIn Activity 到达后返回 Unity。未取得 `LICENSED`、账号授权、ownership、Integrity 或目标所需全部业务结果，因此 D3 仍未通过。


## D4 验证

结构化证据：[`../docs/experiments/d4-android16-inprocess-translation-evidence-20260831.json`](../docs/experiments/d4-android16-inprocess-translation-evidence-20260831.json)。固定无职版本已完成真实 Unity/IL2CPP 文本观测、确定性规则命中、首条中文呈现、递归保护、版本拒绝和生命周期回归。

## D5 发布状态

D5-G1 至 G5 已关闭。SandHook/Pine Anti-996 `elf_img` 活动实现已替换为 GTP 自有 GPLv3 薄适配器并复用固定 ShadowHook/xDL 1.1.1（MIT）；无消费者的 `empty.jar`/`junit.jar` 死链、来源不明字体和继承 Web bundle 已删除或替换。实际 release 载荷对应的 `RELEASE_ASSET_MANIFEST.json`、`RELEASE_SBOM.spdx.json` 和 `NOTICE` 已重建。
首发身份固定为 `top.jwyihao.gtp.runtime` 0.1.0（`versionCode=1`），GitHub Releases 是官方 APK 的权威更新渠道。稳定 RSA-4096 项目私钥与口令分离保存在仓库外，仓库仅保留公开证书 [`release/gtp-runtime-release-cert.pem`](release/gtp-runtime-release-cert.pem)；证书 SHA-256 为 `31148845082c2904b528e212fbc7c1c635fb12ff426f8b24740dbdf71ee65ee4`。最终 `gtp-runtime-0.1.0-arm64-v8a.apk` 的 SHA-256 为 `6f95c82f98642e75835a725de761403e3b7d7bdf9382577e6f40c50aac0fbdf9`，APK Signature Scheme v3 校验通过，签名后有效载荷与 unsigned 候选一致且未发现密钥、`local.properties`、Google APK 或游戏 APK。空数据新包名真机回归取得普通 fixture `TARGET_READY/PROVIDER_OK/SERVICE_CONNECTED`，以及固定无职 generation 7 的 `OBSERVER_READY`、`ADAPTER_READY` 和 `TEXT_REPLACED TAP TO START → 点击开始`。证据见 [`d5-g5-final-release-identity-evidence-20260831.json`](../docs/experiments/d5-g5-final-release-identity-evidence-20260831.json)。D5-G6 因没有第二款真实游戏输入保持非阻断环境缺失；D3 真实业务负结果仍是已知限制。逐项状态见 [`RELEASE_GATE_PLAN.json`](RELEASE_GATE_PLAN.json) 和 [`RELEASE_IDENTITY.json`](RELEASE_IDENTITY.json)。
