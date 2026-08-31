# 上游逐文件来源与许可证预审

## 目的与边界

本文记录旧 BlackBox/BlackReflection 固定对象的详细来源预审，以及现代 A/B/C 候选的 V0 最小静态冻结。仓库当前不包含这些上游的源码或二进制。

旧对象预审结合固定 Git 提交、逐文件 SHA-256、文件头声明、根许可证、README credits 和少量二进制内容检查。对于现代候选，V0 只要求固定对象并盘点根许可证、显式 NOTICE/credits、构建入口、直接依赖、预编译制品路径和明显风险；完整 SBOM 按实际迁入与发布范围后置。项目采用独立开源社区的风险分级，不把发布级律师审阅或逐个普通源码文件证明独立权属作为默认开发前置。

逐文件结果：

- [`blackbox-files.csv`](blackbox-files.csv)
- [`blackreflection-files.csv`](blackreflection-files.csv)

每行记录上游仓库、固定提交、路径、SHA-256、大小、二进制标记、检测到的声明、初始归属分类、许可证状态和当前处置。自动分类必须经人工复核后才能用于代码导入。

## 固定对象

### BlackBox

- 仓库：`https://github.com/BlackBoxing/BlackBox`
- 固定提交：`a0a330732c51dd9476c618ede31ec7d4a168a5d5`
- GitHub fork network 记录的上游：`https://github.com/FBlackBox/BlackBox`
- 根 `LICENSE` SHA-256：`313605fbac6945e9324d4825470796b5b7dbc012f523fdc181f6e6fd234eb88f`
- README 项目声明：`Copyright 2022 BlackBox`、Apache License 2.0。

### BlackReflection

- 仓库：`https://github.com/CodingGay/BlackReflection`
- 固定提交：`5eadef2dd322964b7fa61246ba58e02bbb864c8a`
- 根 `LICENSE` SHA-256：`313605fbac6945e9324d4825470796b5b7dbc012f523fdc181f6e6fd234eb88f`
- README 项目声明：`Copyright 2022 Milk`、Apache License 2.0。

## 清单统计

| 上游 | 文件数 | 总字节 | 二进制文件 | 文件头或独立声明命中 |
| --- | ---: | ---: | ---: | ---: |
| BlackBox | 854 | 9,482,138 | 42 | 57 |
| BlackReflection | 71 | 243,229 | 11 | 1（根 LICENSE） |

“声明命中”只表示扫描到许可证或版权文本，不等于已经判定完整许可证兼容性。

## BlackBox 关键发现

1. **不能整体笼统标记为 Apache-2.0。** README credits 明确列出 VirtualApp、VirtualAPK、BlackReflection、AndroidHiddenApiBypass 和 Pine；代码树同时包含 AOSP、Apache Commons Lang、OpenJDK、SandHook/Pine 衍生代码和其他第三方文件。
2. `android-mirror` 中多份 AIDL，以及部分 PM/User 工具文件，带 Android Open Source Project 的 Apache-2.0 文件头。未来若需要同类接口，优先从对应 AOSP 版本直接取得并保留原始声明，而不是从 BlackBox 转抄。
3. `Bcore/pine-xposed/src/main/apacheCommonsLang/` 带独立 Apache-2.0 `LICENSE.txt` 和 `NOTICE.txt`。NOTICE 记载 Apache Commons Lang 2001–2011 以及 Spring Framework 的 `StringUtils.containsWhitespace()` 来源。若未来需要该能力，优先使用受锁定依赖而不是复制内嵌源码。
4. `CompoundEnumeration.java` 明确来自 Oracle/OpenJDK，采用 **GPL v2 only with Classpath Exception**，不能被根 Apache 声明覆盖。
5. `ModuleClassLoader.java` 带 AOSP Apache-2.0 文件头，并注明 Pine 修改；必须同时保留 AOSP 声明和修改来源。
6. `pine-core/.../elf_img.cpp` 与对应头文件注明来自 SandHook、经 Pine 修改，许可证为 **Anti 996 License Version 1.0**。这是明确的非标准许可证风险；在进入 GTP 发布物前必须替换、排除或取得可复核的上游说明，不需要以律师审阅作为普通开发前置。
7. `RockerView.java` 标注 `Copyright (C) 2016 GcsSloop`，文件内没有授权文本。它与运行时目标无关，禁止复制。
8. `Bcore/src/main/assets/junit.jar` 内含 Hamcrest BSD License，但该单个文件不能证明整个 JAR 的完整组成与授权；`empty.jar` 也缺少可确认来源。二者均禁止 vendor。
9. Gradle wrapper JAR、图片和其他二进制资产未完成独立来源确认；本项目不复制它们。
10. 大量文件只有根项目声明，没有逐文件来源头。CSV 将其标记为“根项目声明存在、逐文件来源未独立验证”，只能作为参考。

## BlackReflection 关键发现

1. 根 LICENSE 与 README 声明 Apache-2.0 / `Copyright 2022 Milk`。
2. 除根 LICENSE 外，扫描的源码、资源和构建文件没有独立许可证头；因此不能把逐文件作者和来源视为已验证。
3. 工程包含 `app`、`core`、`compiler`、Gradle wrapper JAR 和被跟踪的 `local.properties`。样例 App、wrapper 和机器配置都不是未来导入候选。
4. `core` 与 `compiler` 可作为“注解描述隐藏接口、构建时生成桥接代码”的设计参考；是否直接依赖、fork 或 clean-room 重写延后到 Stage 0 后，并要求逐文件历史追溯。

## 当前处置

- 两个旧固定树均为 **reference-only**；本仓库不恢复其整体 fork，也不复制已明确存在冲突声明或不明来源的旧材料。
- P5 已选择现代 C 固定提交作为 GPL-3.0 受控 fork 起点；A/B 保留为 donor/reference。整树 fork 保留固定 revision、上游 LICENSE/NOTICE 和本项目改动记录；单文件复制、vendor、来源不明二进制或冲突声明材料记录直接来源、原路径、摘要、许可证/NOTICE 与处置。
- 社区来源风险分三级：普通上游根许可证覆盖且无相反声明的源码可随 fork 开发；明确独立许可证/NOTICE 的材料保留其声明；非标准冲突声明和来源不明二进制在发布前替换、排除或向上游补证。
- 优先从直接上游取得 AOSP、Commons Lang、Dobby 等可独立依赖材料，减少聚合仓库歧义；这是维护偏好，不是每次开发前的法律门槛。
- 项目采用 GPL-3.0；第三方材料继续按各自许可证管理。只有出现真实权利争议、下架请求或无法由许可证文本/上游说明解决的冲突时，才升级寻求进一步专业帮助。

## 现代候选固定提交与 P5 处置

以下记录包含 V0 静态冻结，以及 C 的原始/历史 P4-C、B 的 Windows 环境阻断与 POSIX 原样构建/有限运行、A 的有限原样构建与 clone/run 证据。C 证据归档于 [`../experiments/c-g1-evidence-20260818.json`](../experiments/c-g1-evidence-20260818.json)、[`../experiments/c-android15-evidence-20260818.json`](../experiments/c-android15-evidence-20260818.json)、[`../experiments/c-android16-pm-flags-caller-h4-evidence-20260820.json`](../experiments/c-android16-pm-flags-caller-h4-evidence-20260820.json)、[`../experiments/c-g1-followup-evidence-20260821.json`](../experiments/c-g1-followup-evidence-20260821.json) 与 [`../experiments/c-android16-provider-session-seam-evidence-20260821.json`](../experiments/c-android16-provider-session-seam-evidence-20260821.json)；B、A 分别见 [`../experiments/b-p1-p2-followup-evidence-20260821.json`](../experiments/b-p1-p2-followup-evidence-20260821.json)、[`../experiments/b-posix-api36-followup-evidence-20260821.json`](../experiments/b-posix-api36-followup-evidence-20260821.json) 与 [`../experiments/a-p1-p2-followup-evidence-20260821.json`](../experiments/a-p1-p2-followup-evidence-20260821.json)。

C3-02/H4 使用的宿主官方 Google APK 只作为设备外部实验输入，未进入 GTP 仓库，也不产生复制、再分发或许可证授权结论。

| 仓库 | 固定提交 | 根许可证 | 静态处置 |
| --- | --- | --- | --- |
| `Lobanokivan11/NewBlackbox` | `2e4cb8f545ac63670c46d1f1aa1fa334ce672e32` | Apache-2.0 | V0 已完成；Xposed 加载链候选，实际引入 Dobby/LSPlant 或具体文件时再审计对应范围 |
| `NewBlackboxProjectMametchi/NewBlackbox` | `0be843c0e44a6a26bd1f4c4cde6512e259e14dfc` | Apache-2.0 | V0 已完成；现代 Account/Credential/Locale/GMS 候选，动态 GMS 制品留给构建/集成处理 |
| `ALEX5402/NewBlackbox` | `89b59836c66f173756a4ae258cf379a957649820` | Apache-2.0 | 同源差分 donor；若实际吸收其差分，再对所选范围审计 |
| `Monster-GM/sandbox` | `0a4d3d437bcac0775d416cc1c9c8ba66017bebe5` | GPL-3.0 | P5 已选受控 fork 起点；按社区风险分级保留声明、替换/排除明确冲突材料与来源不明二进制 |
| `Pangu-Immortal/LSPlantPro` | `2d2852786c8e18fe349971d7483061e1f5da2533` | LGPL-3.0 | reference-only 组件；不是容器，实际采用时按组件依赖方式处理 LGPL 义务 |

根许可证不覆盖已经明确声明不同许可证的嵌套材料；但普通开源 fork 也不要求为每个无相反声明的普通文件逐一证明独立权属。风险清单用于保留通知并聚焦明确冲突、非标准许可证和来源不明二进制，不自动阻塞开发。

C 的历史候选/P4-C 证据继续分层保存。P5 选择 C 后，固定提交的 1,625 个跟踪文件已从干净 detached Git 对象树导入 `runtime/`；未复制候选工作树历史差分、`.git`、`local.properties`、构建输出、`.gradle/.cxx`、日志、keystore 或秘密。导入元数据见 [`../../runtime/UPSTREAM.json`](../../runtime/UPSTREAM.json)，风险处置见 [`../../runtime/THIRD_PARTY_RISK.json`](../../runtime/THIRD_PARTY_RISK.json)。
2026-08-25 的 D1 产品实现加入社区无秘密构建、唯一 PM 安装事实源、base/split/installer attribution/full vUID/路径/Profile、process generation、类型化 Provider Lease，以及 Android 16 broadcast/Connectivity/external-service 兼容；双 fixture 与固定无职 M0–M2 已通过。证据见 [`../experiments/d1-android16-m0-m2-evidence-20260825.json`](../experiments/d1-android16-m0-m2-evidence-20260825.json)。这些是 GTP fork 修改，不回填 C 固定上游能力。
2026-08-28 的 D2 产品实现加入 substrate-neutral Hook Runtime、generation-bound LibraryReady、固定无职 Unity/IL2CPP Adapter、linker/init observer、只读 native/Java probe、版本/签名/build ID/SHA 拒绝与 lifecycle-aware initialization budget；M3/H2/H3/H7 已通过。直接依赖 `com.bytedance.android:shadowhook:1.1.1` 的 POM 与上游均声明 MIT，发布物须保留 ByteDance 版权和 MIT notice。证据见 [`../experiments/d2-android16-hook-runtime-evidence-20260828.json`](../experiments/d2-android16-hook-runtime-evidence-20260828.json)。D2 当时不改变第三方发布阻断；D5 后续处置另见下文。
2026-08-30 的 D3 产品实现加入 transaction-scoped Service BindingLease，并在冻结未修改 microG/Vending/GMS 与固定无职输入上取得 synthetic 服务端分派和真实前台路径证据。真实路径记录 Vending license reporting 请求错误、Play Games 空账户/sign-in-required、相关 Provider/Service 路由及返回 Unity；没有 `LICENSED`、账号授权、ownership 或 Integrity 结论，D3 仍未通过。证据见 [`../experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json`](../experiments/d3-service-binding-and-gms-preflight-evidence-20260830.json)。这些 GTP fork 改动不回填 C 固定上游能力，也不改变现有第三方发布阻断。
B 固定提交的 Windows 原样构建环境阻断与 POSIX 补充必须分层：Ubuntu 24.04 隔离环境用 OpenJDK 21/Gradle 8.13/compileSdk 35/NDK 29.0.13846066 成功生成多 ABI APK，API36/arm64 超声明观察完成普通 fixture 的有限 clone/run 和 carrier 重启回归；B3-01/B3-02、完整声明矩阵、User 1、No Root、device/location/VPN 实际路径、固定无职仍未闭合。A 在 JDK 22 下未修改源码生成多 ABI Debug/Release APK并完成 API36/arm64 普通 fixture 的有限 clone/run；A 的 No Root、完整声明矩阵、device/location/VPN 与实际 Xposed 方法 Hook 未闭合。两者的 Apache-2.0 根许可证判断不因运行结果改变，实际引入仍按范围审计 Dobby、LSPlant、动态制品和其他嵌套材料。
2026-08-31 的 D4 产品验证在 Android 16/API 36、`arm64-v8a` 真机完成固定无职 Unity/IL2CPP 进程内文本观测、确定性 Rule Pack 命中、CJK 字体呈现、递归/版本拒绝和三轮冷启动/前台生命周期回归；结构化证据见 [`../experiments/d4-android16-inprocess-translation-evidence-20260831.json`](../experiments/d4-android16-inprocess-translation-evidence-20260831.json)，原始日志、截图和测试报告已归档到 `../experiments/artifacts/d4-android16-inprocess-translation-20260831/`。D4 使用无用户模块的既有开发安装，来源风险、可信可写状态重建和发布 SBOM 仍未关闭；该结果不把 debug APK 变为 release-approved，也不回填 D3 GMS/许可证业务结论。
2026-08-31 的 D5-G2/G3/G4 处置确认 `empty.jar`、`junit.jar` 只由无活动消费者的初始化死链携带，完整删除资产、Java/JNI/cache 路径后，核心测试与 arm64 debug/release 构建通过；来源不明字体改为 Android 系统 Typeface，上游商业 Web bundle 改为四个 GTP 自有 GPLv3 本地静态页面并禁用 JavaScript/网络。Android16 普通 fixture 再次取得 `TARGET_READY`、`PROVIDER_OK`、`SERVICE_CONNECTED`，固定无职再次记录 `TEXT_REPLACED TAP TO START → 点击开始`。证据见 [`../experiments/d5-g2-g4-asset-resolution-evidence-20260831.json`](../experiments/d5-g2-g4-asset-resolution-evidence-20260831.json)。
## P5 选择与社区发布处置（2026-08-23）

P5 选择 C 后，受控 fork 已导入 `runtime/`；A/B 保留为 donor/reference。C fork 保留固定 revision、GPL-3.0 文本、适用第三方 LICENSE/NOTICE 和本项目修改记录。D5-G1 已用 GTP 自有 GPLv3 `ElfImg` 薄适配器与固定 ShadowHook/xDL 1.1.1（MIT）替换 SandHook/Pine Anti-996 活动实现；D5-G2/G3/G4 已删除无消费者 JAR 死链并替换来源不明字体/Web 资源。D5-G5 又冻结 `top.jwyihao.gtp.runtime` 0.1.0、GitHub Releases 权威渠道和仓库外稳定 RSA-4096 项目签名；最终 APK SHA-256 为 `6f95c82f98642e75835a725de761403e3b7d7bdf9382577e6f40c50aac0fbdf9`，公开证书 SHA-256 为 `31148845082c2904b528e212fbc7c1c635fb12ff426f8b24740dbdf71ee65ee4`。v3 签名、载荷/SBOM/NOTICE/禁入成员重扫、空数据普通 fixture 与固定无职 D4 翻译链均通过；证据见 [`../experiments/d5-g5-final-release-identity-evidence-20260831.json`](../experiments/d5-g5-final-release-identity-evidence-20260831.json)。D5-G6 仅因没有第二款真实游戏输入保持非阻断环境缺失。

C API 28/35 原生 arm64 继续作为上游声明矩阵的历史未知；首发仅承诺 Android 16/API 36、`arm64-v8a`。D1 debug carrier SHA-256 `955c44eeef3f6081622b19f6372d1ba37f0d88a9f447a2fe2394cd68c2f40df1` 仅作历史开发证据；首发更新身份以 `runtime/RELEASE_IDENTITY.json`、公开证书和最终签名 APK 为准。私钥、口令和 keystore 均不入库。

## 社区项目发布前清单

1. 固定实际 fork、vendor 和直接依赖的 revision；
2. 保留上游与第三方 LICENSE/NOTICE，并记录本项目修改；
3. 对实际发布依赖生成 SBOM 与许可证清单；
4. 对进入发布物的来源不明二进制核验来源与许可证，无法补证时替换或排除；
5. 确认构建脚本、对应源码和发布标签可公开复现；
6. 遇到真实权利争议、下架请求或无法由许可证文本和上游说明解决的冲突时，先暂停相关材料并向上游/社区求证，必要时再寻求专业帮助。

本地签名、keystore、密钥、token 或其他故意不入库的开发者配置不属于来源审计缺口；它们缺失不阻塞 V0。实际构建和发布时使用独立配置管理，不把秘密写入仓库。
