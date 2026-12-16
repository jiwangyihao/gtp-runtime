# GTP Runtime

GTP Runtime 为 Android 游戏实时加载社区翻译包，不修改或重签原版游戏。**v0.2.0（版本码 3）** 适用于 **Android 16（API 36）· `arm64-v8a`**。可在免 Root 虚拟空间中运行游戏，也可用 LSPosed 直连系统里安装的原版游戏。

## 下载

- [安装 GTP Runtime v0.2.0（APK）](https://github.com/jiwangyihao/gtp-runtime/releases/download/v0.2.0/gtp-runtime-0.2.0-arm64-v8a.apk)
- [下载《无职转生》1.4.3 简体中文全量包 2026.12.16.5（ZIP）](https://github.com/jiwangyihao/gtp-runtime/releases/download/v0.2.0/mushoku-chronicle.zh-cn-2026.12.16.5-1.4.3.zip)
- [SHA256SUMS 校验清单](https://github.com/jiwangyihao/gtp-runtime/releases/download/v0.2.0/SHA256SUMS) · [发布说明与签名证书](https://github.com/jiwangyihao/gtp-runtime/releases/tag/v0.2.0)

> **已安装 v0.1.0？先保留旧版和原虚拟空间。** v0.2.0 更换了签名证书，不能直接覆盖安装。请先按游戏提供的方式备份或转移进度，确认可以恢复。GTP 的配置导出**不含游戏存档**。未确认能恢复前，请勿卸载旧版或清除数据。

## 安装与更新

1. 准备原版《无职转生》1.4.3（`jp.gree_ent.mushoku`）。下载上面的 APK 和 ZIP，对照校验清单核对两份文件的 SHA-256。安装 GTP Runtime，**ZIP 不要解压**。
2. 打开 GTP 的「扩展」→「导入本地翻译包 ZIP」，选择 ZIP，核对版本 `2026.12.16.5` 后点「确认安装」。**导入不会自动选用或开启翻译。**
3. 在「游戏库」顶部选一种模式。两种模式用同一份 ZIP，不需要额外的游戏翻译模块；如曾启用旧翻译模块，请先停用。切换模式不会迁移存档。

**只更新译包时**，从第 2 步开始。`.5` 是全量包，无需叠加旧包。在对应游戏的「翻译包选择与顺序」中移除旧版选择，添加 `.5` 并保存。旧 ZIP 可保留。按下方对应模式重新冷启动游戏。

### 免 Root 虚拟环境模式

1. 选择原有虚拟空间，首次使用可新建空间。从已安装应用导入游戏，或用「导入 base / split APK」一次选齐同一版本的 base 和全部 split。已导入的游戏直接打开详情。
2. 在「翻译包选择与顺序」中添加 `2026.12.16.5`，点「保存」，开启「游戏翻译」。
3. 若游戏正在运行，先在该空间点「停止游戏」，再点「启动游戏」。从系统桌面打开的是原版安装，不是这个虚拟空间。

### Root / Xposed 直连模式

1. 在 LSPosed 中启用 **GTP Runtime** 模块，作用域只勾选原版《无职转生》，不要勾选系统框架。无需将游戏导入虚拟空间。
2. 在 GTP 游戏库打开原版游戏详情；若未列出，点「配置宿主机已安装游戏」选择它。在「翻译包选择与顺序」中添加 `2026.12.16.5` 并保存。
3. 开启「直连模式游戏翻译」，点「立即同步 Xposed 配置」。在 Android 的应用信息中强行停止**原版游戏**，再点 GTP 的「启动原版游戏」或从系统桌面启动。

## 检查与反馈

**冷启动**是结束旧游戏进程后重新打开，只切回桌面再返回游戏不算。重新打开游戏详情，确认只选中了 `2026.12.16.5`。若仍是日文，先核对原版游戏版本和签名，再检查虚拟空间是否选对，或检查 LSPosed 作用域并重新同步。最终以游戏内画面为准。

如需[反馈问题](https://github.com/jiwangyihao/gtp-runtime/issues/new)，请写明运行模式、Android 版本、GTP 版本、游戏版本、译包版本和复现步骤。可附上对应画面或「设置」→「导出诊断」的结果，提交前请遮去个人信息。

## 实机画面

原版 **1.4.3** 使用 **2026.12.16.5** 直连冷启动后，主页的「成就」「追忆」「兑换商店」等 13 个入口均显示简体中文。召唤列表和五星卡池可见「特别开启！★5必得召唤」与「圣夜看板娘／艾莉丝」。

![主页的简体中文菜单](docs/images/mushoku-home.png)

![召唤列表中的中文卡池横幅](docs/images/mushoku-summon.png)

![五星必得召唤与圣夜看板娘艾莉丝](docs/images/mushoku-five-star.png)

## 文档与许可

[《无职转生》译包内容与验证范围](packs/jp.gree_ent.mushoku/README.md) · [翻译包格式](docs/translation-pack-format.md) · [运行时开发指南](runtime/README.md)

项目代码及运行时 APK 采用 [GPL-3.0-only](LICENSE)，独立编写的发布工具采用 [MPL-2.0](LICENSE-MPL-2.0)。[第三方组件归属](runtime/NOTICE) · [社区译文许可与署名（CC BY-SA 4.0）](packs/jp.gree_ent.mushoku/pack/NOTICE)
