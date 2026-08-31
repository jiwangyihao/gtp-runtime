# V0 声明式依赖与敏感配置证据

本文件记录固定 checkout 中可见构建文件的静态声明；没有解析传递依赖，没有下载依赖，没有执行构建。它是 V0 风险盘点和后续 P1–P5/发布审计输入，不是候选原样验证前必须闭合的完整 SBOM。

## C：Monster-sandbox

- 工具链：`build.gradle` 的 `compileSdkVersion=34`、`targetSdkVersion=34`、`buildToolsVersion=28.0.2`、AGP `7.2.2`、Kotlin `1.5.31`；wrapper 为 Gradle `7.3.3`。
- 外部配置入口：`settings.gradle:16-28` 读取 `app/local.properties`，并读取 `sign_storeFile`、`sign_storePassword`、`sign_keyAlias`、`sign_keyPassword`、升级 URL、app ID 和 app secret。签名、密钥和本地配置故意不入库是正常惯例；值未读取、未复制，文件缺失不阻塞 V0。实际构建时再选择并记录适用的 debug/临时/正式配置。
- 主要模块依赖：`Bcore/build.gradle:73-84` 的 FreeReflection、BlackReflection、black-fake/black-hook、android-mirror、pine-core、pine-xposed、pine-xposed-res；`app/build.gradle:124-177` 的 AndroidX、Material、Lifecycle、Rx/网络/界面和本地模块；`common/build.gradle`、`network/build.gradle`、`xpopup/build.gradle`、`calc/build.gradle` 另有声明式依赖。
- Native：`Bcore/pine-core/src/main/cpp/CMakeLists.txt` 构建 `pine` shared library；`Bcore/pine-xposed/src/main/cpp/CMakeLists.txt` 构建 `sandbox` shared library。实际构建和 ABI 结果未验证。
- 明示归属：`Bcore/pine-xposed/src/main/apacheCommonsLang/LICENSE.txt`、`NOTICE.txt`；README credits VirtualApp、VirtualAPK、BlackReflection、FreeReflection、Pine。

## B：Mametchi-NewBlackbox

- 工具链：根 `build.gradle:9-10` 为 compileSdk `35`、targetSdk `28`；`gradle/libs.versions.toml:2-10` 声明 AGP `8.13.2`、Kotlin `1.9.23`；app/Bcore 指定 NDK `29.0.13846066`；wrapper 为 Gradle `8.13`。
- 主要模块依赖：`Bcore/build.gradle:81-89` 的本地 fileTree、Material、black-reflection/compiler、AppCompat、toml4j、FreeReflection；`app/build.gradle:57-90` 的 Bcore、version catalog、AndroidX、RVAdapter、CornerLabelView、StateView、SimpleSearchView、dotsindicator、osmdroid、material-dialogs、WorkManager；`compiler/build.gradle.kts:10-14` 的 auto-service、JavaPoet 和 black-reflection。
- Native：`Bcore/src/main/cpp/Android.mk:4-56` 使用预编译 Dobby `libdobby.a`，编译 xdl 和 blackbox shared library，链接 `libdobby`、xdl、log、android、z。
- GMS 下载：`Bcore/download_gapps.gradle:8-12` 使用三个 `releases/latest` 或固定 release URL 下载 gms、GsfProxy、vending；脚本未声明固定摘要。这不阻塞 V0；P1 若实际执行该下载，或 D3/发布使用该制品时，必须固定实际版本和摘要，或改用已锁定输入。
- NOTICE/配置：本轮文件入口盘点未发现 NOTICE；这不是“无第三方义务”结论。完整传递依赖和 NOTICE 清单按实际发布依赖后置。

## A：Loban-NewBlackbox

- 工具链：根 `build.gradle:9-17` 为 compileSdk `35`、targetSdk `28`；`gradle/libs.versions.toml:2-10` 声明 AGP `8.13.2`、Kotlin `1.9.23`；app 指定 NDK `29.0.13846066`，xposed 指定 NDK `27.0.12077973`；wrapper 为 Gradle `8.14.5`。
- 外部凭据入口：`settings.gradle:5-8`、`31-35` 在 JitPack plugin/dependency 仓库引用 `github_user`、`github_token`。凭据故意不入库是正常惯例，缺失不阻塞 V0；P1 若公共依赖无需凭据则移除该配置，若确实需要则通过受控环境变量/本地配置提供并记录取得路径。
- 主要模块依赖：`Bcore/build.gradle:101-108` 的 black-reflection/compiler、toml4j、xposed、FreeReflection；`app/build.gradle:64-105` 的本地 fileTree、Bcore、version catalog 和 UI 依赖；`xposed/build.gradle:79-80` 依赖 `lsplantaar`；`compiler/build.gradle.kts:10-14` 依赖 auto-service、JavaPoet 和 black-reflection。
- Native：`Bcore/src/main/cpp/Android.mk:4-56` 使用预编译 Dobby；`xposed/src/main/cpp/CMakeLists.txt:26-57` 加入 Dobby、查找 LSPlant 并链接 xposed；Dobby 自身含大量 CMake/native 源码。
- 明示归属：`xposed/src/main/apacheCommonsLang/LICENSE.txt`、`NOTICE.txt`、`xposed/src/main/cpp/Dobby/LICENSE`；本地 LSPlant Maven 仓库和 AAR/ZIP 制品已列为高信号审计对象，实际采用或发布时再核对直接来源、摘要和许可证义务。

## 后续按实际引入范围处理

- 声明式依赖已足够完成 V0；解析后的传递依赖图、POM/module metadata 和可再现仓库响应属于 P1 或发布准备工作。
- 根许可证和显式嵌套 LICENSE/NOTICE 已完成风险盘点；实际复制/vendor 的文件或组件再做直接上游与改动边界审查。
- 预编译 AAR/JAR/APK/SO/static archive 已盘点路径；实际进入构建或发布物时核对来源/许可证，无法核对则替换或排除。
- `v0-sbom-draft.json` 是声明式草案；完整 SPDX/CycloneDX SBOM 只对选定并准备发布的依赖图生成，不是 V0 门槛。
