# GTP Runtime

**安装 GTP Runtime 后，直接在「扩展 → 在线译包」一键下载官方翻译包。** 无需另找 ZIP，也不需要修改或重签游戏。支持免 Root 虚拟空间与 Root / LSPosed 直连。

## [下载 GTP Runtime v0.2.2（APK）](https://github.com/jiwangyihao/gtp-runtime/releases/download/v0.2.2/gtp-runtime-0.2.2-arm64-v8a.apk)

Android 16（API 36）起，`arm64-v8a`。**v0.2.0、v0.2.1 用户可直接覆盖升级**，无需卸载或清除数据。 [发布说明](https://github.com/jiwangyihao/gtp-runtime/releases/tag/v0.2.2) · [校验清单](https://github.com/jiwangyihao/gtp-runtime/releases/download/v0.2.2/SHA256SUMS)

> **已安装 v0.1.0？先保留旧版和原虚拟空间。** v0.2.0 更换了签名证书，不能直接覆盖安装。请先按游戏提供的方式备份或转移进度，确认可以恢复。GTP 的配置导出**不含游戏存档**。未确认能恢复前，请勿卸载旧版或清除数据。

## 安装与更新

**本次译包更新 `2026.12.21.9`**：补译 12 月 21 日直播预告等公告的标题、正文和海报，新增倒计时、来信征集及日期星期等动态模板，压缩网页图片。[译包发布说明](https://github.com/jiwangyihao/gtp-runtime/releases/tag/pack-mushoku-2026.12.21.9)

1. 准备日服原版《无职转生》1.4.3（`jp.gree_ent.mushoku`），安装 GTP Runtime。
2. 打开「扩展 → 在线译包」，选择「官方来源」，找到简体中文全量包 `2026.12.21.9`，点「下载并安装」。可以随时取消下载；完成后 GTP 按索引核验 SHA-256，再校验包内文件和目标版本。已有相同译包会显示「已安装」。
3. 到「游戏库」选一种模式，在游戏详情中**选用**译包、保存并开启翻译，按下面的步骤冷启动游戏。两种模式共用已下载的译包，不需要额外的翻译模块；切换模式不会迁移存档。

**只更新译包时**，从第 2 步开始。在「翻译包选择与顺序」中移除旧版选择，只选 `2026.12.21.9` 并保存。全量包无需叠加，旧 ZIP 可以保留。按下方对应模式冷启动游戏。

仅支持日服原版 **1.4.3（1001483）**，不支持 1.4.4。

**本次实测**：在系统主用户（User 0）下用 GTP 0.2.1 直连，仅选 `.9` 冷启动原版游戏。主页 13 个入口、12 月 21 日 Vol.05 直播公告列表加载稳定后的条目、详情标题、海报主文案、正文和页尾均显示中文。分类图加载初期可能短暂显示日文，原标和版权信息保留。本次未实测免 Root 模式。

下方在线下载图和选包图仅为历史操作示例，当前版本以索引为准。

![在扩展页刷新官方来源，查看适用的游戏版本和已安装状态](docs/images/online-packs.png)

<details>
<summary>查看下载进度和取消操作的平板实屏</summary>

![已导入相同译包时，重新下载校验不会改变已选版本](docs/images/online-download.png)

</details>

### 切换来源与离线安装

- 在「在线译包」点「切换 / 添加来源 · 设置镜像」，选择已启用的来源，或填写可信的 HTTPS 社区索引 URL。默认使用 [GitHub 最新发行版](https://github.com/jiwangyihao/gtp-runtime/releases/latest/download/index.json)；网络不可达时尝试[仓库索引](packs/index.json)和 GitHub API。刷新失败时保留上一次列表。
- 若官方 ZIP 连接失败且尚未写入数据，应用可通过 GitHub API 查找同一发行版的文件，核对下载地址、大小和 SHA-256。支持分段传输的官方大包会在本次下载中补传中断区间，最后仍核验整个文件。取消或校验失败不会替换已选译包。
- 直连较慢时，可填写信任的 HTTPS 镜像前缀。镜像会收到请求并能提供索引和文件，只使用可信服务。清空前缀即可恢复直连。
- 离线备选：[下载 `.9` 全量 ZIP](https://github.com/jiwangyihao/gtp-runtime/releases/download/pack-mushoku-2026.12.21.9/mushoku-chronicle.zh-cn-2026.12.21.9-1.4.3.zip)，在「扩展 → 导入本地翻译包 ZIP」中导入，不要解压。已有同一份 ZIP 不必重复导入。
- 如需回退，导入或选用 [.7 全量包](https://github.com/jiwangyihao/gtp-runtime/releases/download/pack-mushoku-2026.12.19.7/mushoku-chronicle.zh-cn-2026.12.19.7-1.4.3.zip)，仅保留 `.7` 勾选，保存后冷启动游戏。

### 免 Root 虚拟环境模式

1. 选择原有虚拟空间，首次使用可新建空间。从已安装应用导入游戏，或用「导入 base / split APK」一次选齐同一版本的 base 和全部 split。已导入的游戏直接打开详情。
2. 在「翻译包选择与顺序」中添加 `2026.12.21.9`，点「保存」，开启「游戏翻译」。
3. 若游戏正在运行，先在该空间点「停止游戏」，再点「启动游戏」。从系统桌面打开的是原版安装，不是这个虚拟空间。

### Root / Xposed 直连模式

1. 在 LSPosed 中启用 **GTP Runtime** 模块，作用域只勾选原版《无职转生》，不要勾选系统框架。无需将游戏导入虚拟空间。
2. 在 GTP 游戏库打开原版游戏详情；若未列出，点「配置宿主机已安装游戏」选择它。在「翻译包选择与顺序」中添加 `2026.12.21.9` 并保存。
3. 开启「直连模式游戏翻译」，点「立即同步 Xposed 配置」。在 Android 的应用信息中强行停止**原版游戏**，再点 GTP 的「启动原版游戏」或从系统桌面启动。

## 检查与反馈

**冷启动**是结束旧游戏进程后重新打开，只切回桌面再返回游戏不算。重新打开游戏详情，确认只选中了 `2026.12.21.9`。若仍是日文，先核对原版游戏版本和签名，再检查虚拟空间是否选对，或检查 LSPosed 作用域并重新同步。最终以游戏内画面为准。

如需[反馈问题](https://github.com/jiwangyihao/gtp-runtime/issues/new)，请写明运行模式、Android 版本、GTP 版本、游戏版本、译包版本和复现步骤。可附上对应画面或「设置」→「导出诊断」的结果，提交前请遮去个人信息。

## 实机画面

以下为原版 **1.4.3** 仅选用 **2026.12.18.6 全量包**直连冷启动后的原始实屏。主页的「成就」「追忆」「兑换商店」等 13 个入口显示中文；主页角色字幕、概率提升卡池与五星必得卡池也已抽验。

![原版 1.4.3 的直连配置，仅选用 2026.12.18.6](docs/images/mushoku-selected.png)

![主页的简体中文菜单](docs/images/mushoku-home.png)

![主页角色字幕：……有、有什么事吗？](docs/images/mushoku-home-talk.png)

![召唤列表中的中文卡池横幅](docs/images/mushoku-summon.png)

![五星必得召唤与圣夜看板娘艾莉丝](docs/images/mushoku-five-star.png)

截图保留原有 AP、3D、PICK UP 及 GTP 顶部原游戏名「クロエコ」。等级 1 的「我的房间」仍锁定，共斗战需 Rank 8；主剧情与房间改译行仅离线逐键核对，不冒充逐场景实机验证。[原图版本、时间与 SHA-256](docs/images/mushoku-2026.12.18.6.json)

**包内旧描述说明**：已验 ZIP 的 `pack.json.description` 继承了「1.4.1 离线候选」旧文字；实际 `target` 为日服 **1.4.3（1001483）**，以结构化目标、本页与[索引](packs/index.json)为准。本次不改 ZIP 字节，SHA-256 保持不变。

## 文档与许可

[《无职转生》译包内容与验证范围](packs/jp.gree_ent.mushoku/README.md) · [翻译包格式](docs/translation-pack-format.md) · [运行时开发指南](runtime/README.md)

项目代码及运行时 APK 采用 [GPL-3.0-only](LICENSE)，独立编写的发布工具采用 [MPL-2.0](LICENSE-MPL-2.0)。[第三方组件归属](runtime/NOTICE) · [社区译文许可与署名（CC BY-SA 4.0）](packs/jp.gree_ent.mushoku/pack/NOTICE)
