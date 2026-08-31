# V0 许可证、NOTICE、二进制与吸收边界矩阵

状态不是法律意见；“后续审计”表示按最终引入方式和实际发布范围处理，不阻塞 V0。

| 方案 | 根 LICENSE | 已发现嵌套声明 | 已发现预编译/内嵌制品 | 当前归属结论 | 暂定吸收边界 |
| --- | --- | --- | --- | --- | --- |
| C | GPL-3.0 | Apache Commons Lang `LICENSE.txt`/`NOTICE.txt`；README credits VirtualApp、VirtualAPK、BlackReflection、FreeReflection、Pine | `walle-cli-all.jar`、Gradle wrapper JAR、`junit.jar`、`empty.jar` | V0 风险已盘点；嵌套材料和制品义务取决于最终是否进入构建/发布 | 可进入 P1；若整树 fork，按 GPL-3.0 与上游 NOTICE 发布；若选择性吸收，只审计实际迁入范围 |
| B | Apache-2.0 | 本轮未发现 NOTICE；不等于无 NOTICE 义务 | 本地 AAR、Dobby `libdobby.a`（armv7/arm64）、`junit.jar`、`empty.jar`、wrapper JAR；GMS 下载制品为动态来源 | V0 风险已盘点；动态依赖与制品在 P1/D3 或发布时锁定 | 可进入 P1；实际选择整树 fork、依赖或 vendor 后按对应范围处理许可证/NOTICE |
| A | Apache-2.0 | Apache Commons Lang `LICENSE.txt`/`NOTICE.txt`；Dobby `LICENSE`；LSPlant 来源声明/本地仓库 | LSPlant standalone AAR、LSPlant sources/symbols/javadoc JAR、backup ZIP、本地 AAR、Dobby static libs、junit/empty/wrapper JAR | V0 风险已盘点；外部凭据入口不构成阻塞，组件义务按实际采用方式处理 | 可进入 P1；整树 fork 保留上游声明，独立组件/vendor 只审计实际引入范围 |

## 逐文件范围与摘要证据

- C：`v0-C-tracked-tree.txt` 1,625 行；`v0-C-tracked-sha256.txt` 1,625 行；树清单 SHA-256 `e7dc2ce0af453c2e49120db31454b7a61d56582da6063df7aaa5ea9551e428a8`。
- B：`v0-B-tracked-tree.txt` 794 行；`v0-B-tracked-sha256.txt` 794 行；树清单 SHA-256 `13cf722571eada826bf82c32864e2631a283149e0e9b79b8c0a6012341d89c66`。
- A：`v0-A-tracked-tree.txt` 1,158 行；`v0-A-tracked-sha256.txt` 1,158 行；树清单 SHA-256 `e6680fb494fd8abe6b46dbd54af0cbe3d81ed96fac86047f2f76d5f214c593ea`。
- 三者 `git ls-files --others --exclude-standard` 均无输出；`git submodule status --recursive` 均无输出。忽略文件不属于冻结源对象；C 的 `app/local.properties` 由构建入口要求但本轮未读取其值。

## 结论分类

- **V0 已闭合：**固定 commit/origin/branch、工作树/子模块、根 LICENSE、Git tracked tree/逐文件摘要、显式 NOTICE/credits、直接依赖、制品路径和外部配置入口已盘点。
- **后续审计：**传递依赖、全树逐文件权属、二进制 provenance、完整 SBOM 和最终 LICENSE/NOTICE 组合按选定引入方式与真实发布范围处理。
- **外部输入/非阻塞：**C 的 `app/local.properties` 和 A 的 `github_user`/`github_token` 属于不应入库的开发者配置；缺失不阻塞 V0。
- **待决策：**最终整树 fork、直接依赖、vendor、逐文件吸收或 clean-room 重写边界由 P1–P5 决定。
