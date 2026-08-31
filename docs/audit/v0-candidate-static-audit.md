# V0 候选代码母体静态审计报告

> **本报告对应的 V0 轮次判定：V0 最小静态冻结已完成；当时 P1–P5 尚未开始。** 本报告冻结候选身份与可见风险：固定提交、远端、工作树/子模块、跟踪树摘要、根许可证、可见构建入口、显式第三方声明、预编译制品路径和外部配置入口。2026-08-18 已另行执行 C-G1，当前运行状态以 [`../experiments/c-g1-evidence-20260818.json`](../experiments/c-g1-evidence-20260818.json) 和主计划为准；V0 的历史边界不因此改写。

## 证据范围

- 固定 Git 命令与 checkout：[`v0-command-capture.json`](v0-command-capture.json)、[`v0-remote-metadata.json`](v0-remote-metadata.json) 以及 `v0-{A,B,C}-history.txt`。
- 完整固定树与摘要：[`v0-candidate-file-manifest.json`](v0-candidate-file-manifest.json)、`v0-{A,B,C}-tracked-tree.txt`、`v0-{A,B,C}-tracked-sha256.txt`、`v0-{A,B,C}-untracked.txt`。
- 逐文件初始分类与高信号盘点：[`v0-source-license-summary.json`](v0-source-license-summary.json)、[`v0-A-files.csv`](v0-A-files.csv)、[`v0-B-files.csv`](v0-B-files.csv)、[`v0-C-files.csv`](v0-C-files.csv)。这些文件用于发现风险，不替代实际迁入前的目标范围审计。
- 依赖声明、NOTICE/制品路径和后续审计清单：[`v0-dependency-capture.md`](v0-dependency-capture.md)、[`v0-candidate-dependency-inventory.json`](v0-candidate-dependency-inventory.json)、[`v0-license-binary-absorption-matrix.md`](v0-license-binary-absorption-matrix.md)、[`v0-sbom-draft.json`](v0-sbom-draft.json)。
- 本轮未执行构建、安装、启动、adb、Android 16、真实 Hook、GMS 或无职运行验证。

V0 只回答“候选是否已冻结、是否存在需要在后续阶段处理的明显风险”。它不要求候选在进入 P1–P5 前完成发布级法律尽调。

状态术语：

- **已闭合**：本项静态冻结证据足以确认，但不外推为可构建、可运行或可发布。
- **已盘点/后续审计**：已发现对象或风险，留给选定材料实际迁入/发布前的针对性审计；不阻塞 V0。
- **外部输入/非阻塞**：本地签名文件、密钥、凭据或其他故意不入库的开发者配置；缺失不代表候选不完整。
- **待决策**：由后续 P1–P5、实际导入范围和发布方式决定处置。

## 固定对象与实际 checkout

| 方案 | 实际 checkout | 冻结 commit | 实际 HEAD | origin | 分支 | 工作树 | Git submodule | 根许可证 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| C：Monster Pine-Xposed-first | `C:/tmp/Monster-sandbox` | `0a4d3d437bcac0775d416cc1c9c8ba66017bebe5` | 一致 | `https://github.com/Monster-GM/sandbox.git` | `master` | clean | 未报告 | GPL-3.0 |
| B：Mametchi modern container-first | `C:/tmp/Mametchi-NewBlackbox` | `0be843c0e44a6a26bd1f4c4cde6512e259e14dfc` | 一致 | `https://github.com/NewBlackboxProjectMametchi/NewBlackbox.git` | `main` | clean | 未报告 | Apache-2.0 |
| A：Loban Xposed-first | `C:/tmp/Loban-NewBlackbox` | `2e4cb8f545ac63670c46d1f1aa1fa334ce672e32` | 一致 | `https://github.com/Lobanokivan11/NewBlackbox.git` | `main` | clean | 未报告 | Apache-2.0 |

空的 `git status --porcelain=v1 --untracked-files=all` 和 `git submodule status --recursive` 输出已原样保存在命令证据中。未报告 Git submodule 不代表仓库没有内嵌第三方源码、预编译库或远程依赖。

## 工具链静态事实与口径修正

| 方案 | Gradle wrapper | compileSdk | targetSdk | 其他静态工具链事实 | 当前结论 |
| --- | --- | ---: | ---: | --- | --- |
| C | Gradle 7.3.3 | 34 | 34 | AGP 7.2.2；Kotlin 1.5.31；Java/Kotlin target 1.8；armv7/arm64 flavor | 固定 HEAD 的真实配置；旧文档中“35/28”不适用于 C |
| B | Gradle 8.13 | 35 | 28 | app 指定 NDK `29.0.13846066`；Java/Kotlin 21 | 仅静态配置，不证明 Android 16 可用 |
| A | Gradle 8.14.5 | 35 | 28 | app 指定 NDK `29.0.13846066`；Java/Kotlin 21 | 仅静态配置，不证明 Android 16 可用 |

C 的 `build.gradle` 明确写出 compileSdk/targetSdk `34`、AGP `7.2.2`、Kotlin `1.5.31`。此前把 C 写成 compileSdk `35`、targetSdk `28` 是候选间口径串用；后续文档必须以固定 commit 的实际配置为准。

## 已发现的构建与敏感配置风险

- **C：** `settings.gradle` 读取 `app/local.properties`，并引用签名文件/密码、升级 URL、应用 ID 和 app secret。签名/密钥文件是预期的外部开发者输入，值不应入库；缺失不阻塞 V0，实际构建时再记录所采用的 debug、临时或正式签名配置。
- **B：**本轮未在 `settings.gradle` 中发现私有凭据引用；动态依赖和下载来源作为后续可复现构建/发布审计事项，不阻塞 V0。
- **A：** `settings.gradle` 的 JitPack plugin/dependency 仓库引用 `github_user`/`github_token`。这是后续构建可复现性风险；凭据不应写入仓库，缺失不阻塞 V0，实际构建时若确实需要再记录公共或受控取得路径。

## 已发现的 NOTICE、第三方源码和二进制

### C

- 根许可证：GPL-3.0。
- `Bcore/pine-xposed/src/main/apacheCommonsLang/` 含独立 `LICENSE.txt`、`NOTICE.txt`。
- 已发现 `walle/walle-cli-all.jar`、Gradle wrapper JAR、`Bcore/src/main/assets/junit.jar`、`empty.jar` 等预编译对象。
- README 已声明 VirtualApp、VirtualAPK、BlackReflection、FreeReflection、Pine 等来源；这不是逐文件来源闭合。

### B

- 根许可证：Apache-2.0。
- 本次文件入口盘点未发现 NOTICE 文件；这不能推出“没有第三方 NOTICE 义务”。
- 已发现 app 本地 AAR、`Bcore/src/main/cpp/Dobby/{armeabi-v7a,arm64-v8a}/libdobby.a`、Gradle wrapper JAR、`junit.jar`、`empty.jar`。
- GMS 下载/预装脚本及其下载制品来源仍须单独冻结、摘要和授权审计。

### A

- 根许可证：Apache-2.0。
- `xposed/src/main/apacheCommonsLang/` 含独立 `LICENSE.txt`、`NOTICE.txt`；`xposed/src/main/cpp/Dobby/LICENSE` 存在。
- 已发现 Dobby 源码与 CMake、`lsplant-standalone-6.4.aar`、本地 LSPlant Maven 仓库、`assets/lsplantbackup/ubuntu-latest-library.zip`、app 本地 AAR、`libdobby.a`、Gradle wrapper JAR、`junit.jar`、`empty.jar`。
- 上述 LSPlant、Dobby、Apache Commons 和本地二进制不能由根 Apache-2.0 自动覆盖。

## V0 最小冻结逐项状态

| 审计项 | C | B | A |
| --- | --- | --- | --- |
| 固定 commit、HEAD、origin、分支 | 已闭合 | 已闭合 | 已闭合 |
| 当前工作树与 Git submodule 观察 | 已闭合 | 已闭合 | 已闭合 |
| 根 LICENSE 与显式项目声明 | 已闭合 | 已闭合 | 已闭合 |
| 完整 tracked/untracked/submodule 范围与摘要 | 已闭合 | 已闭合 | 已闭合 |
| 可见 Gradle/native 构建入口与工具链字段 | 已闭合（静态） | 已闭合（静态） | 已闭合（静态） |
| 高信号 NOTICE、credits、第三方和制品路径盘点 | 已盘点；后续审计 | 已盘点；后续审计 | 已盘点；后续审计 |
| 逐文件版权/许可证/直接上游闭合 | 后续审计 | 后续审计 | 后续审计 |
| 传递依赖、完整 SBOM、二进制 provenance | 后续审计 | 后续审计 | 后续审计 |
| 本地签名/密钥/凭据输入 | 外部输入；非阻塞 | 未发现；非阻塞 | 外部凭据入口；非阻塞 |
| fork/vendor/直接依赖/逐文件吸收边界 | P1–P5/实际迁入前决策 | P1–P5/实际迁入前决策 | P1–P5/实际迁入前决策 |

## 当前结论

按修订后的目标，V0 **通过最小静态冻结**：三者的固定对象、checkout 状态、根许可证、可见构建入口、工具链画像、第三方/NOTICE/制品高信号风险和敏感配置入口均已记录并落盘。逐文件法律闭合、传递依赖、完整 SBOM、二进制来源和最终吸收边界继续保留为后续审计事项，不再被错误地当作 V0 阻塞。

签名文件、密钥、`app/local.properties` 或 `github_user`/`github_token` 等故意不入库的本地输入，按外部开发者配置处理；它们缺失不改变候选冻结结论。实际构建前仍须说明采用何种签名/凭据方案，实际迁入或发布前须对选定代码面完成适用的许可证与 NOTICE 审查。

V0 通过本身不代表任何候选可构建、可安装、可运行、Android 16 兼容、Hook/GMS 通过或无职通过；本 V0 轮次未执行运行验证。后续 C-G1 已另行启动并取得部分证据，但 C-GATE 未触发，不能回填为 V0 结论。
