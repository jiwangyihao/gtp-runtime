/*
 * GTP 引擎模块接口 v1（C ABI）。
 *
 * 平台维护的 Unity IL2CPP 引擎导出本结构，供游戏专用的可执行模块调用引擎的通用能力：
 * IL2CPP 方法解析与签名校验、共享 native Hook、表格翻译器、图片持有者事件和文本组合。
 * 模块的 Java 入口经 carrier 类 io.github.community.gtp.engine.EngineModuleApi#pointer()
 * 取得本结构的地址，再交给自己的 native 库。
 *
 * 这是正常调用路由，不是安全边界：模块与游戏、引擎共享进程与 Linux UID（见 ADR 0002、ADR 0005）。
 *
 * 线程与时序：
 *  - register_* 与 on_ready 只能在引擎解析/安装阶段开始前调用（模块 Xposed 入口内）；
 *    解析阶段封闭注册，之后返回 GTP_ERR_STATE（失败重试/停止也不重新开放）。
 *  - on_ready 回调在引擎完成通用目标解析、尚未安装自身呈现 Hook 时，于引擎 Hook
 *    线程按注册顺序调用一次；模块在回调内解析方法并安装自己的 Hook，不再注册。
 *  - text composer 在 Unity 主线程的 TMP 文本钩子内同步调用，不得阻塞或分配 IL2CPP 对象。
 *  - image owner 契约在 Canvas 渲染回调（Unity 主线程）内调用；image_owner_event 可在任意线程调用。
 */
#ifndef GTP_ENGINE_API_H
#define GTP_ENGINE_API_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define GTP_ENGINE_API_VERSION 1u

#define GTP_OK 0
#define GTP_ERR_ARGUMENT (-1)
#define GTP_ERR_STATE (-2)
#define GTP_ERR_CAPACITY (-3)

/* UTF-16 视图；不以 0 结尾，生命周期由提供方说明。 */
typedef struct gtp_u16_view {
  const uint16_t *data;
  size_t size;
} gtp_u16_view;

/* 方法/字段签名里引用类型名到实际类的绑定，用于精确校验参数与返回类型。 */
typedef struct gtp_type_binding {
  const char *type_name; /* 签名完整类型名，如 "UnityEngine.Sprite" 或 "System.Byte[]" */
  void *klass;           /* find_class 返回的 Il2CppClass*；数组时是元素类 */
  int array;             /* 非 0 要求 SZARRAY，type_name 仍须包含 [] */
} gtp_type_binding;

typedef void (*gtp_ready_fn)(void *user, void *il2cpp_handle);

/* 在当前 TMP 组件的上下文规则中查找 text 的译文；未命中返回 size == 0。返回视图在本次 compose 调用内有效。 */
typedef gtp_u16_view (*gtp_context_lookup_fn)(void *lookup_ctx, const uint16_t *text, size_t size);

/*
 * 文本组合器：引擎的精确规则与上下文规则都未命中时，按注册顺序询问组合器。
 *  is_composition_key：text 是否是组合器自己生成的查词键。
 *    返回非 0 时，引擎对该键不按祖先组件限定，而按普通规则查找。
 *  compose：把 text 组合成译文写入 out（容量 capacity 个 UTF-16 单元），返回写入长度；
 *    不认识 text 时返回 0；容量不足返回 0，引擎保持原文。
 */
typedef struct gtp_text_composer {
  void *user;
  int (*is_composition_key)(void *user, const uint16_t *text, size_t size);
  size_t (*compose)(void *user, const uint16_t *text, size_t size, gtp_context_lookup_fn lookup,
                    void *lookup_ctx, uint16_t *out, size_t capacity);
} gtp_text_composer;

/*
 * 图片持有者契约：游戏自有的“按资源地址加载图片”的组件。
 *  address：返回持有者当前加载的资源地址（System.String*），没有则 NULL。
 *  images：返回持有者显示该资源的 UnityEngine.UI.Image[]（Il2CppArray*），没有则 NULL。
 * 模块在持有者加载、更换或卸载图片后调用 image_owner_event(owner, removed)，
 * 引擎随后在 Canvas 回调内用 address 匹配包内 {kind: "resource"} 规则并替换。
 */
typedef struct gtp_image_owner_contract {
  void *user;
  void *(*address)(void *user, void *owner);
  void *(*images)(void *user, void *owner);
} gtp_image_owner_contract;

typedef struct gtp_engine_api_v1 {
  uint32_t version; /* GTP_ENGINE_API_VERSION */
  uint32_t size;    /* sizeof(gtp_engine_api_v1)；新增字段只追加在末尾 */

  /* 注册：各复制结构但不复制 user；回调代码/user 必须存活到进程退出。
   * 最多 16 个就绪回调、16 个组合器、1 个图片契约；重复注册也占用容量。 */
  int (*on_ready)(gtp_ready_fn fn, void *user);
  int (*register_text_composer)(const gtp_text_composer *composer);
  int (*register_image_owner)(const gtp_image_owner_contract *contract);

  /* IL2CPP 元数据：进入 on_ready 时起可用，失败返回 NULL / -1。
   * find_method 只匹配本类声明的非泛型/非共享泛型方法；实例接收者须为引用类型。
   * 字段可查父类，拒绝静态/常量/值类型接收者；offset 从对象起始地址计算。
   * 每次查询最多 32 个类型绑定；非内置引用类型及数组必须绑定实际类。 */
  void *(*symbol)(const char *il2cpp_export_name);
  void *(*find_class)(const char *assembly, const char *name_space, const char *name);
  const void *(*find_method)(void *klass, const char *name, const char *return_type,
                             const char *const *param_types, size_t param_count, int is_static,
                             const gtp_type_binding *bindings, size_t binding_count);
  void *(*method_pointer)(const void *method);
  int32_t (*instance_field_offset)(void *klass, const char *name, const char *type,
                                   const gtp_type_binding *bindings, size_t binding_count);

  /* 共享 native Hook（与引擎使用同一份 ShadowHook，共享模式）。 */
  void *(*hook)(void *target, void *proxy);           /* on_ready 起可用；stub 由模块持有，失败 NULL */
  int (*unhook)(void *stub);                         /* 原样返回 ShadowHook 结果（0 成功） */
  void *(*prev)(void *proxy);                          /* 在 proxy 内取上一级函数 */
  void (*pop_stack)(void *return_address);             /* 在 proxy 返回前调用，参数为 __builtin_return_address(0) */

  /* 引擎服务。 */
  void *(*translate_table)(void *il2cpp_string);       /* IL2CPP 已附加线程；未启用/无变化返回原对象 */
  void (*image_owner_event)(void *owner, int removed); /* 非 0 = 卸载；无契约/未启用时忽略 */
} gtp_engine_api_v1;

#ifdef __cplusplus
}
#endif

#endif /* GTP_ENGINE_API_H */
