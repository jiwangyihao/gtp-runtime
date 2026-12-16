# 游戏翻译包格式

本文定义社区和平台共同使用的“翻译包”格式（`gtp.translation-pack/v1`）。决策背景见 [ADR 0005](adr/0005-game-translation-packs.md)；Rule Pack 的匹配语义沿用 [社区 Game Profile、Rule Pack 与用户模块](validation/community-profile-contract.md)。无职转生样板 `packs/jp.gree_ent.mushoku/` 是本格式的参考实现。

## 制品

翻译包是一个 ZIP 文件，根目录有一个 `pack.json`，其余成员都由 `pack.json` 的 `files` 列出并带 SHA-256。安装时宿主依次执行以下步骤，任何一步失败都不安装：

- 按来源索引核对整包摘要；
- 拒绝重复成员、目录穿越（`..`、绝对路径、反斜杠）、未列出的成员和摘要不符的成员；
- 解压到按整包摘要寻址的只读目录。

来源索引沿用 `gtp.community-index/v1` 与 `gtp.community-artifact/v1`。制品类型只有 `translation-pack`（ZIP）和 `module`（Xposed APK）两种；单独的 JSON Game Profile 和 JSON 规则包不再是独立制品，一律装进翻译包。

整包上限 256 MiB；单个 JSON 成员上限 16 MiB；单张 PNG 上限 8 MiB。成员只允许 JSON、PNG，以及 `LICENSE`/`NOTICE`（可带 `.txt` 或 `.md` 扩展名）；ZIP 不得含前导数据、重叠或孤立的本地文件区段。

数据上限（宿主与校验工具一致执行）：

| 项目 | 上限 |
| --- | --- |
| `contextRules` | 512 条；`id` 不超过 95 字符；`source`/`target` 各不超过 8192 字符；祖先 `assembly`/`namespace`/`class` 各不超过 256 字符，字符集 `[A-Za-z0-9_.+-]`，`namespace` 可空 |
| `terms` | 50000 条；`source`/`target` 各不超过 256 字符；`tier` 取 1–9 |
| Unity 图片 | 256 张；区域合计 2048 个；`sourceWidth`/`sourceHeight` 不超过 8192；单个区域不超过 8,388,608 像素；宿主按区域引用累计 PNG 字节，重复引用重复计算，合计不超过 64 MiB |

## `pack.json`

以下为字段示例。当前[《无职转生》全量包](../packs/jp.gree_ent.mushoku/README.md)使用声明式 `engineHooks`，无需另装模块。实际版本、适配目标和文件摘要见[来源索引](../packs/index.json)。

```json
{
  "schema": "gtp.translation-pack/v1",
  "schemaVersion": 1,
  "id": "mushoku-chronicle.zh-cn",
  "version": "2026.11.16",
  "displayName": "无职转生 简体中文（样板）",
  "description": "菜单、表格、图片与公告网页的简体中文翻译。",
  "license": "CC-BY-SA-4.0",
  "authors": ["GTP Runtime maintainers"],
  "homepage": "https://github.com/jiwangyihao/gtp-runtime/tree/main/packs/jp.gree_ent.mushoku",
  "target": {
    "packageName": "jp.gree_ent.mushoku",
    "signatureSha256": ["<64 位小写十六进制>"],
    "engine": "unity-il2cpp-tmp"
  },
  "languages": { "source": "ja-JP", "target": "zh-CN" },
  "rules": ["rules/menu.json"],
  "unityImages": "unity-images/manifest.json",
  "webImages": "web-images/manifest.json",
  "web": {
    "origins": [
      { "origin": "https://webapi-jp.games.mushokutensei-coe.com", "pathPrefix": "/webview/" }
    ]
  },
  "modules": [
    { "package": "<模块包名>", "provides": ["text-asset-tables", "resource-images", "composed-text"] }
  ],
  "files": { "rules/menu.json": "<sha256>" }
}
```

| 字段 | 要求 |
| --- | --- |
| `id`、`version` | 与来源索引中的制品清单一致；同一来源下 `id` 稳定，`version` 每次发布都要变化。 |
| `license`、`authors` | 必填。包内若含第三方材料，须在 `NOTICE` 成员中逐项署名。 |
| `target.packageName`、`target.signatureSha256` | 必填，即 Game Profile。签名可以列多个；已安装游戏的签名集合必须与其中之一相交。 |
| `target.engine` | 引用核心“受支持引擎构建表”中的 Adapter；当前只有 `unity-il2cpp-tmp`。包不能声明核心没有的引擎。 |
| `target.versionCode`、`versionName`、`buildId` | 可选的显式约束；声明后不满足就不加载。不声明时，由 Adapter 在启动时按引擎 ABI、安装制品和方法契约决定能否安装 Hook。 |
| `languages` | BCP 47 语言标签；所有规则文件的语言对必须与此一致。 |
| `rules` | 有序规则文件列表。同一游戏选中多个翻译包时，先按包的选择顺序、再按包内顺序合并，冲突规则仍按 Rule Pack 规则处理。 |
| `unityImages`、`webImages` | 可选。路径相对包根目录；清单中的图片路径相对清单所在目录。 |
| `web.origins` | 可选。只在列出的 HTTPS origin 和路径前缀内注入网页翻译；不允许通配符。安装界面逐条展示。 |
| `modules` | 可选的推荐模块，只用于提示和引导用户安装。宿主不会自动安装或启用；模块是否属于平台签发样板模块，由宿主核对签名决定，不看包里的声明。 |
| `engineHooks` | 可选的声明式方法、图片持有者和分段模板，见下节；由通用引擎校验，不要求独立模块。 |
| `files` | 除 `pack.json` 外每个成员的 SHA-256；不得遗漏，也不得多列。 |

## 声明式 `engineHooks`

`engineHooks` 是可选的纯数据对象，只允许 `tableHooks`、`imageOwners`、`textComposers`。它不包含代码、地址、偏移、脚本或任意 patch 指令。缺省数组视为空。各数组内 `id` 唯一，为 1–95 个可打印非空白 ASCII 字符；未知字段和未知类型直接拒绝。同一游戏选中多个包时先按选择顺序、再按数组顺序合并，完全相同的声明去重，合并后仍执行总量上限。

### 方法与图片声明

- `tableHooks` 最多 8 项：`{id, assembly, namespace, class, method, static, returnType, paramTypes}`。`static` 必须是布尔值，`returnType` 固定为 `System.String`。静态方法最多 6 个显式参数；实例方法最多 5 个，接收者必须是引用类型。只转换目标方法正常返回的明文字符串，不改变解密流程本身。
- `imageOwners` 最多 4 项：`{id, assembly, namespace, class, addressSource, imagesSource, loadMethods, unloadMethods?}`。`addressSource` 是 `{kind:"field", name, type:"System.String"}` 或 `{kind:"method", name, returnType:"System.String"}`。`imagesSource` 采用同样结构，类型必须为 `{assembly:"UnityEngine.UI.dll", namespace:"UnityEngine.UI", class:"Image", array?:true|false}`。方法源为零显式参数的实例 getter；字段源必须为实例引用字段。`loadMethods` 为 1–8 项，`unloadMethods` 为 0–8 项，所有 owner 的事件方法总计不超过 16；每项为 `{name, returnType, paramTypes}`，最多 5 个显式参数。
- `assembly`、`namespace`、`class`、方法/字段名使用 `[A-Za-z0-9_.+-]`，长度不超过 256，只有 `namespace` 可空。程序集名须与实际 IL2CPP image 完全一致。
- `TypeRef` 可以是 `System.Boolean`、`System.Byte`、`System.Int32`、`System.UInt32`、`System.Int64`、`System.UInt64`、`System.IntPtr`、`System.String`、`System.Object`；只有事件方法返回值允许 `System.Void`。引用类型使用 `{assembly, namespace, class, array?:true|false}`，`array:true` 表示 SZARRAY（可以是基元数组），不是 byref。
- 引擎仅在受支持的 AArch64 IL2CPP 构建上安装声明 Hook。元数据再核验实际类型、程序集身份、静态/实例、参数、返回值、字段范围；拒绝浮点、byref、值类型结构体接收者/参数/返回值、泛型/共享泛型、重复方法地址及重叠 owner 类。固定 trampoline 原样转发隐藏 `MethodInfo*`，不把浮点、结构体或间接返回误当成通用寄存器参数。安装不完整时关闭声明副作用并回滚；无法卸载的 stub 保留所有权并阻止重新配置。

### 有界分段模板

`textComposers` 最多 16 项，支持：

| `kind` | 字段与语义 |
| --- | --- |
| `markerDigitsSuffix` | `{id, kind, marker}`；尾部至少一个 ASCII 数字，前面紧邻 `marker` 且 marker 前有文本。查找去掉数字后的完整键，再原样接回数字（含前导零）。 |
| `segmentedTemplate` | `{id, kind, maxInputUnits, maxOutputUnits, input, output}`；整串匹配输入片段，按独立输出片段渲染，可重排、重复捕获、改写字面量与执行多个查表。 |
| `multilineLinePrefix` | `{id, kind, prefixes}`；`prefixes` 为 1–16 个不同的非空前缀，不含 CR/LF。只查找具有这些前缀的完整行，未命中行与原 LF/CRLF 保持不变。 |

`marker`、每个前缀和模板 `literal` 上限为 **256 个 UTF-16 单元**。所有拼接输入和查表结果的总长度有 **8192 单元**硬上限，孤立代理项一律不参与拼接。模板另外必须显式声明 `maxInputUnits` / `maxOutputUnits`，各为 1–8192 的整数。

输入、输出和每个 lookup 键各有 1–16 个片段，最多 8 个命名捕获：

- 输入 literal：`{"literal":"..."}`，非空，空格、换行及其他文字原样匹配，不做 trim/Unicode 归一化。
- 输入 capture：`{"capture":"name", "charset":"utf16"|"asciiDigits", "minUnits":1, "maxUnits":12}`。名称满足 `[A-Za-z][A-Za-z0-9_]{0,31}`，输入内不能重复；`1 ≤ minUnits ≤ maxUnits ≤ 8192`。所有输入 literal 长度与 capture 的 `maxUnits` 之和不得超过 `maxInputUnits`。
- `minUnits == maxUnits` 精确消耗固定单元数；任何 capture 边界都不得切开代理对。变长 `asciiDigits` 只贪婪消耗 `0`–`9`，不解析整数；变长 `utf16` 到下一个 literal 的**第一次**出现处结束，位于末段时到串尾结束。
- 变长 capture 后只能接非空 literal 或串尾；数字 capture 后的 literal 不能以 ASCII 数字开头。第一次分隔符不满足长度约束就失败，不尝试下一个分隔符；无正则、无回溯。
- 输出片段只能是 `{"literal":"..."}`、`{"capture":"已有名称"}` 或 `{"lookup":[literal/capture 片段...]}`。捕获可以重排或重复。lookup 不能嵌套；每个键内捕获不能重复，并遵循同样的确定性边界约束，按捕获最大长度计算的键长度不得超过 256 单元。lookup 从当前组件的上下文词典取译文，不执行代码。
- 全部必需 lookup 命中且输出完整容纳才返回模板结果。查词未命中/空结果、输入模式不符或无效 UTF-16 时尝试下一候选；候选按已合并的数组顺序优先，成功不继续套用其他模板。模板的完整候选超出 `maxOutputUnits` 或调用者容量时保持原文，不降级套用低优先级候选。缓冲区必须比返回长度至少多 1 单元；返回长度不含终止符，调用者只消费非零长度的结果，不使用失败时的缓冲区内容。
- lookup 默认**不预留**独立键，也不改变独立文本的精确/上下文规则优先级。例如 `Cargo:{item}` 使用单个 capture 查词，不能因此阻止独立 `Settings` 命中既有上下文译文。
- 只有确需把查词键排除于独立上下文渲染之外的规则，才在 lookup 片段上显式设置 `"reserveKey":true`（默认 false，必须是布尔值）。预留键必须至少包含一个非空 literal 锚点；纯 capture 键禁止预留。该开关不影响模板内部查词，迁移旧拼接行为时可显式保留其带锚点的键。
- 热路径只使用视图、固定栈数组和配置时编译好的片段，不分配堆内存。只有显式预留的 lookup 模式参与独立拼接键识别。

例如，这不是固定前缀/数字/后缀的变体，输入与输出的段顺序和文字都可不同：

```json
{
  "id": "cargo", "kind": "segmentedTemplate",
  "maxInputUnits": 48, "maxOutputUnits": 80,
  "input": [
    {"literal":"Cargo["},
    {"capture":"item", "charset":"utf16", "minUnits":1, "maxUnits":12},
    {"literal":"]="},
    {"capture":"mass", "charset":"asciiDigits", "minUnits":1, "maxUnits":4},
    {"literal":"kg"}
  ],
  "output": [
    {"capture":"mass"}, {"literal":" kilograms of "},
    {"lookup":[{"literal":"item:"}, {"capture":"item"}]}
  ]
}
```

词典中 `item:ore → iron` 时，`Cargo[ore]=0012kg` 得到 `0012 kilograms of iron`。未命中的物品不生成半句。其他界面、计量单位、语言和捕获顺序可以用同一 schema 表达。

## 规则文件

规则文件沿用 Rule Pack `schemaVersion: 1`、`matchSemantics: "utf16-exact"`，其 `target.packageName` 与 `languages` 须与 `pack.json` 一致。除 `rules` 外，以下数据段对任何来源的包都可用：

| 数据段 | 内容 | 执行者 |
| --- | --- | --- |
| `rules` | 精确原文 → 译文，带优先级。.NET 格式串（`String.Format`、`DateTime.ToString` 用到的含 `{0}` 等占位符的原文）也写在这里，引擎自动识别并挂格式化钩子。 | 引擎（TMP、Android View） |
| `nonstoryRules` | 从游戏表格收集的界面原文精确规则；既参与 TMP 精确匹配，也作为表格单元格回退。 | 引擎 |
| `contextRules` | 原文 + 祖先组件 `{assembly, namespace, class}` → 译文；只在该组件子树内生效，声明式模板也从这里查词。 | 引擎；独立模块可经引擎模块接口查询 |
| `templates` | 带具名数字槽的网页文本模板，例如 `{n}人中{m}人がこの記事が役に立ったと言っています` → `{n} 人中有 {m} 人认为这篇文章有帮助`；槽只匹配 ASCII 数字，原样搬到译文；可选 `scope` 只能是 `web`。 | 网页 DOM 翻译 |
| `textAssets` | 整张 TSV 表的原文与译文、来源摘要和单元格回退策略。 | 引擎表格翻译器；明文由声明式 `tableHooks` 的返回值或独立模块提供 |
| `terms` | 分级术语，供表格单元格回退。 | 引擎表格翻译器 |
| `webRules` | 网页文本精确规则。 | 网页 DOM 翻译 |

未知数据段一律拒绝，不静默忽略。规则文件可声明 `textAssetVersionCode` 与 `sourceApkSha256`：它们只约束 `textAssets` 与网页图片的适用版本，不影响其他数据段。

## Unity 图片

`unityImages` 指向 `gtp.unity-image-overlays/v3` 清单：

- 每张图带 `selector`：`{kind: "sprite", name, texture}` 由引擎处理；`{kind: "resource", address}` 需要声明式 `imageOwners` 或独立模块注册的图片持有者契约，无契约时不加载。
- `sourceWidth`/`sourceHeight` 是原图尺寸。
- `regions` 列出替换框、PNG 路径与 SHA-256。
- 清单根节点的 `versionCode` 与 `sourceApkSha256` 是适用条件：已安装游戏的版本号或 base APK 摘要不符时，整份清单不加载，以免按新版资源地址错贴旧图。

## 网页图片

`webImages` 指向 `gtp.web-image-assets/v1` 清单：每项为原图 URL、尺寸、原图摘要、替换 PNG 路径、摘要与字节数。只有当网页位于 `web.origins` 之内时才会替换，替换前校验 PNG 摘要。

## 引擎、模块与包的分工

- 引擎执行通用规则与有界 `engineHooks`，不内置任何游戏的方法名、文本或资源地址。
- 统一包通过声明式方法签名、图片来源和模板描述适配；无需单独的游戏模块。只有无法用声明表达的能力才属于独立的可执行模块制品，不能将其混入翻译 ZIP。
- 包只放数据；包内不得含可执行代码（DEX、`.so`、脚本）。可执行部分作为独立的 `module` 制品发布。

## 构建与校验

- `runtime/translation-core/build_translation_pack.py <包源目录> <输出.zip>`：按 `pack.json` 模板生成 `files` 摘要，以固定时间戳和排序写出可复现的 ZIP。
- `runtime/translation-core/validate_translation_pack.py <包.zip>`：执行与宿主安装时相同的结构、路径、摘要和数据段检查，供贡献者提交前自检。
- 构建工具递归读取包源目录。语料、审校记录、术语表与生成工具应放在该目录之外。
