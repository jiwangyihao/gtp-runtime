# 引擎模块接口 v1

## 用途与边界

`runtime/engine-api/include/gtp/engine_api.h` 是游戏专属可执行模块调用通用 Unity IL2CPP 引擎的 C ABI。核心只认识引擎；统一翻译包通过 `engineHooks` 声明表格入口、资源组件和拼接模板，无需额外 APK。此接口保留供用户自行启用的可执行扩展使用。参见 [ADR 0005](adr/0005-game-translation-packs.md) 与 [翻译包格式](translation-pack-format.md)。

ABI 的结构地址、IL2CPP 指针及 Hook stub 都只在当前进程有效。`version` 必须为 `GTP_ENGINE_API_VERSION`，`size` 不得小于模块所需的结构大小。v1 字段布局和函数签名不变；以后只允许在结构末尾追加字段，破坏性变化须使用新版本。

这不是安全边界。模块与 guest、引擎共享地址空间和 Linux UID，可以自行 Hook、改写内存、读写同 UID 可达文件。接口不审查或隔离模块，也不能替代模块来源、APK 摘要和证书记录。平台签发样板模块进入官方证据的条件仍由 ADR 0002/0005 规定，其他用户模块的运行按用户模块环境记录。

## 取得指针

carrier 中的公开类 `io.github.community.gtp.engine.EngineModuleApi` 提供 `public static long pointer()`，内部调用 独立引擎的 `GtpEngineNative.engineModuleApiPointer()`。该类及方法由 `@Keep` 保留。模块可直接编译依赖公开入口，也可像样板一样从 carrier 的类加载器反射取得：

```java
Class<?> api = Class.forName("io.github.community.gtp.engine.EngineModuleApi", false,
    IXposedHookLoadPackage.class.getClassLoader());
long pointer = (Long) api.getMethod("pointer").invoke(null);
System.loadLibrary("gtpmushoku");
nativeInit(pointer);
```

模块 loader 把模块自身的 `nativeLibraryDir` 传给模块类加载器。不要在模块中打包另一份引擎、ShadowHook 或 Xposed API；样板对仓库内 Pine-Xposed 使用 `compileOnly`。native 入口将 `jlong` 转为 `const gtp_engine_api_v1*`，先核对 `version`/`size`，再调用函数表。

## 生命周期与线程

1. Xposed `handleLoadPackage` 阶段同步注册。宿主须先完成模块入口，再开始引擎 Hook 安装。
2. 引擎先解析 TMP、字体、格式化/上下文目标，进入模块 API 准备阶段时封闭注册，然后解析需要的 Unity 图片目标。没有图片持有者契约时，资源地址规则不启用，Sprite 规则仍独立可用。
3. 所有通用目标解析成功后，在同一个引擎 Hook 线程上按注册顺序调用 `on_ready`；此时元数据 API 和表格服务可用，尚未安装引擎自己的 TMP/格式化/Canvas 呈现 Hook。之前的库加载与 IL2CPP 初始化观测 Hook 不在这个时序承诺之内。
4. 每项就绪回调在本进程中最多调用一次；通用解析失败时不调用。进入准备阶段后注册不再开放，安装重试、停止/重新安装也不重新调用已经通知的回调。更换模块或重新注册须重启 guest 进程。
5. 注册表复制回调结构；`user`、函数代码及其引用的数据由模块持有，必须存活到进程结束。没有卸载回调。模块自己的 Hook stub 由模块持有并可自行 `unhook`；停止引擎会让表格服务透传、图片事件失效，但不会偷偷卸载模块的 Hook。
6. 组合器在 Unity 主线程的 TMP 解析路径同步执行，不得阻塞或分配 IL2CPP 对象。图片 `address`/`images` 只在 Unity 主线程的 Canvas 回调中执行。`image_owner_event` 可从任意线程提交，它只保活对象、合并事件；不在提交线程读取资源地址或查询 Unity 图片。
7. `translate_table` 应从已附加到 IL2CPP 的线程调用，例如被 Hook 的 managed 方法；引擎串行保护表格状态，防止重入并记录计数/事件。模块从自己新建的线程操作 IL2CPP 时，必须自己遵守 IL2CPP 附加与对象生命周期约束。

## 函数语义

### 注册

| 函数 | 语义 |
| --- | --- |
| `on_ready(fn, user)` | 注册一次就绪通知。`fn` 不可为空，`user` 可为空。回调得到保留到进程结束的 `il2cpp_handle`，不得关闭该借用 handle。 |
| `register_text_composer(composer)` | 复制组合器；两个函数指针都必须提供。按注册顺序询问，第一个非零结果胜出。最多 16 个。 |
| `register_image_owner(contract)` | 复制一份图片持有者契约，`address` 和 `images` 都必须提供。v1 只有一个契约；多个组件族需要由这一契约自行分派。 |

最多 16 个就绪回调、16 个组合器、1 个图片持有者契约；重复注册不去重，也占容量。所有注册函数线程安全；封闭后优先返回 `GTP_ERR_STATE`。

### 元数据与 Hook

| 函数 | 语义 |
| --- | --- |
| `symbol(name)` | 通过引擎保留的 IL2CPP handle 查导出；就绪前或未找到返回 `NULL`。 |
| `find_class(assembly, namespace, name)` | 精确匹配程序集名（含 `.dll`）、命名空间和类名；程序集重名、参数缺失或找不到均返回 `NULL`。 |
| `find_method(klass, name, return_type, param_types, param_count, is_static, bindings, binding_count)` | 复用 `gtp_il2cpp_metadata::Api`，验证参数数目、完整类型、引用类型身份、静态性、声明类和 native method pointer。只接受本类声明；拒绝抽象、泛型/膨胀共享方法和实例值类型接收者，不偷偷回退父类。签名不匹配或有歧义返回 `NULL`。 |
| `method_pointer(method)` | 在受支持引擎 ABI 下读取 MethodInfo 的 native 入口；只应传入解析成功的 MethodInfo，就绪前/空输入返回 `NULL`。 |
| `instance_field_offset(klass, name, type, bindings, binding_count)` | 沿父类查实例字段，验证声明类、类型和非静态/非常量约束；拒绝值类型接收者。返回从对象起始地址计算的字节偏移；错误或超出 `int32_t` 返回 `-1`。 |
| `hook(target, proxy)` | 经同一份共享模式 ShadowHook 安装 Hook，返回模块持有的 stub；未就绪/空参数/安装失败返回 `NULL`。代理必须使用与目标一致的 native ABI。 |
| `unhook(stub)` | 原样调用 ShadowHook 并原样返回其错误码；`0` 表示成功。 |
| `prev(proxy)` | 在正在执行的 proxy 内取得本次共享调用链的上一级函数。不能当永久原函数地址缓存，也不能在 proxy 外使用。 |
| `pop_stack(return_address)` | 每次 proxy 退出前调用一次，参数必须是在 proxy 入口捕获的 `__builtin_return_address(0)`；建议用栈上 RAII 对象覆盖全部返回分支。 |

非内置引用类型和数组必须提供实际类绑定，不能只凭同名字符串信任类型。`type_name` 是签名中的完整名字（数组含 `[]`）；数组绑定的 `klass` 是元素类，`array != 0` 表示要求一维 SZARRAY。每次最多 32 个绑定；重复同名绑定在类型检查时被拒绝。元数据查询用栈上的独立绑定，不改写共享查询表。内置原始类型也检查 ECMA-335 类型种类，`System.String`/`System.Object` 额外验证 corlib 类身份。

### 文本组合

完整的精确/上下文规则优先。模块的 `is_composition_key` 标记“给组合器查词用、不应作为完整标签解释”的键：普通 TMP 匹配遇到这种键时只查普通规则，不按祖先组件解释。组合器内部的 lookup 不走这个豁免，而始终按当前 TMP 组件的祖先上下文查词。

`compose(user, text, size, lookup, lookup_ctx, out, capacity)` 使用 UTF-16 单元长度，不要求 NUL 结束。`out` 是引擎提供的栈上缓冲区，当前容量为 256；返回写入长度，`0` 表示不认识、未命中或容量不足。超过容量的返回值不应用。不能保留输入、输出或 lookup 上下文的指针；lookup 返回的视图仅在本次 compose 内有效。未命中返回 `{NULL, 0}`，不会回退到其他组件或全局词典。引擎负责创建最终 System.String、应用字体及记录事件。

### 表格与图片

- `translate_table(System.String*)` 调用原有 TSV Catalog：精确整表匹配、逐行/条目/术语回退与计数均在引擎内。未启用、重入、空值、不匹配、无变化或创建字符串失败时返回原对象。有变化时返回新 System.String，事件 seam 为 `TranslateTable`；保留 `assetCalls`、`assetReplacements`、`assetRowCells`、`assetEntryCells`、`assetTermCells`、`assetKeptCells` 等计数。
- `address(user, owner)` 返回当前资源地址 System.String，`images(user, owner)` 返回实际承载该资源的 `UnityEngine.UI.Image[]`；无对象/获取失败返回 `NULL`。返回的是借用 managed 对象，引擎在使用期间建立 GC root，不把原始指针跨帧保存。模块必须保证类型正确；接口不是对象类型安全沙箱。
- `image_owner_event(owner, removed)`：`removed == 0` 表示加载/切换完成，非零表示卸载；空 owner、未启用或未注册契约时忽略。队列按 owner 合并到最后一项状态，Canvas 回调再读取地址并应用资源选择器。只有已跟踪或已有待处理事件的卸载才有清理工作。队列和活动对象保活原 owner，沿用引擎的有界图片队列与 Canvas 清理流程。
- 资源地址与 Sprite 名称使用同一 UTF-16 selector 契约：非空、最多 512 个单元、拒绝 U+0000–U+001F 与 U+007F，不要求路径字符格式。资源规则按每个源 Image 的地址及原 Sprite 宽高选择；同一完整键有多项时记录 `ambiguous-resource-selector` 并拒绝替换，不取首项。内部图片 ID 另用路径式标识，不作为资源地址。
- 未注册契约时资源规则不参与替换，也不会因为缺少游戏自有类阻断 Sprite 图片；通用 TMP CJK fallback 字体不再依赖表格规则存在。

## 返回值与错误

| 值 | 使用范围 |
| --- | --- |
| `GTP_OK`（0） | 注册成功。 |
| `GTP_ERR_ARGUMENT`（-1） | 注册结构或必需回调为空。 |
| `GTP_ERR_STATE`（-2） | 已封闭注册。 |
| `GTP_ERR_CAPACITY`（-3） | 注册槽用完；已有图片契约时再注册也返回此值。 |
| `NULL` / `-1` | 元数据、Hook 安装或字段查询失败；不伪造对象或偏移。 |
| ShadowHook 原始返回值 | `unhook`，不与上述注册错误码混为一谈。 |

模块回调没有异常隔离；C++ 异常不得跨 C ABI，native 崩溃由模块承担。样板在解析或 Hook 安装失败时记录 `GtpMushoku module-not-ready`，并回滚该次已安装的 Hook；不会以固定偏移或猜测类型继续执行。

## 无职转生样板

《无职转生》1.4.3 的[简体中文全量包](../packs/jp.gree_ent.mushoku/README.md)通过 `engineHooks` 声明数据表、图片归属和文本组合。两种运行模式均由内建引擎处理，无需额外安装可执行模块。声明格式见[翻译包规范](translation-pack-format.md#声明式-enginehooks)。
