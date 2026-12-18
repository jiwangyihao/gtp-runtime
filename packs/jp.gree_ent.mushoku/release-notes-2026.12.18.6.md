# 《无职转生》简体中文全量包 2026.12.18.6 · 日服 1.4.3

这是独立的**数据译包更新**，不是运行时 APK 更新。GTP Runtime 稳定版仍为 **v0.2.1**，无需卸载、清除数据或替换现有游戏。

## 译文与覆盖

依据文库 8 逐场景精修主剧情、房间对话和主页台词，**避免刻意口语、保留适度日味**，保留角色口吻、叙述分寸和原有控制符。

核对全部 9 张对白表，8 张有改译，副本对话的 23 行沿用原译。较 `2026.12.16.5` 净增 **9,517 行**改译：主剧情 2,261 行、房间 6,796 行、主页 373 行，另有互动和语音 87 行；累计精修 9,829 行。

全量包保留 **20,166 个剧情及说话人键、5,824 条文字规则、135 个文本资源、198 个游戏图片区域（195 张独立 PNG）、2,076 条网页规则和 74 张网页图片**。无需叠加旧包。

## 下载与更新

在 GTP Runtime 的「扩展 → 在线译包 → 官方来源」更新，或[下载全量 ZIP](https://github.com/jiwangyihao/gtp-runtime/releases/download/pack-mushoku-2026.12.18.6/mushoku-chronicle.zh-cn-2026.12.18.6-1.4.3.zip)后选择「导入本地翻译包 ZIP」，不要解压。

在「翻译包选择与顺序」移除旧版选择，只选 `2026.12.18.6` 并保存。免 Root 用户从对应虚拟空间停止并重启游戏；直连用户同步 Xposed 配置后，强行停止原版游戏再重新启动。旧 ZIP 可以保留，不删除游戏存档。

- 适用：日服原版 **1.4.3（1001483）**，包名 `jp.gree_ent.mushoku`。
- 文件：`mushoku-chronicle.zh-cn-2026.12.18.6-1.4.3.zip`，**85,241,389 字节**。
- [SHA256SUMS](https://github.com/jiwangyihao/gtp-runtime/releases/download/pack-mushoku-2026.12.18.6/SHA256SUMS) · [在线索引](https://github.com/jiwangyihao/gtp-runtime/releases/download/pack-mushoku-2026.12.18.6/index.json)。

```text
7d488266cb5d17ffa4c70b021d3c54919636a2274da5678670d8146de3878378
```

**包内旧描述说明**：已验 ZIP 的 `pack.json.description` 继承了「原签名 1.4.1 (985296) 的统一离线候选」旧文字。实际 `target` 为日服 **1.4.3（1001483）**，以结构化目标、外部索引和本说明为准。本次不改 ZIP 字节，保留已验 SHA-256。

## 实机画面与边界

原版 1.4.3 仅选用本版全量包，直连冷启动后，抽验主页 13 个中文入口、主页角色字幕、概率提升卡池与五星必得卡池。以下为原始 PNG，不重绘或拼接；[全部 5 张实屏与安装指南](https://github.com/jiwangyihao/gtp-runtime/blob/pack-mushoku-2026.12.18.6/README.md#实机画面) · [原图时间与 SHA-256](https://github.com/jiwangyihao/gtp-runtime/blob/pack-mushoku-2026.12.18.6/docs/images/mushoku-2026.12.18.6.json)。

![2026.12.18.6 全量包冷启动后的中文主页](https://raw.githubusercontent.com/jiwangyihao/gtp-runtime/pack-mushoku-2026.12.18.6/docs/images/mushoku-home.png)

![本版五星必得召唤与圣夜看板娘艾莉丝](https://raw.githubusercontent.com/jiwangyihao/gtp-runtime/pack-mushoku-2026.12.18.6/docs/images/mushoku-five-star.png)

等级 1 的「我的房间」未解锁，共斗战需 Rank 8；主剧情、房间改译行和教程图以离线逐键核对为准，未声称逐场景实机验证。AP、3D、PICK UP、GTP 顶部原游戏名「クロエコ」及部分原标保留；部分旧教程示例昵称和网页商店游戏标志仍为日文。

社区原创译文与译文字效修改采用 **CC BY-SA 4.0**；游戏原文、原图、商标与字体权利归各自权利人。[来源、署名与权利说明](https://github.com/jiwangyihao/gtp-runtime/blob/pack-mushoku-2026.12.18.6/packs/jp.gree_ent.mushoku/pack/NOTICE)。
