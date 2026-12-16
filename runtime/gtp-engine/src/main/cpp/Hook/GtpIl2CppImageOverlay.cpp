#include "GtpIl2CppImageOverlay.h"
#include "GtpIl2CppMetadata.h"
#include "GtpEngineModuleApi.h"
#include "GtpDeclarativeHooks.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <initializer_list>
#include <mutex>
#include <string>
#include <utility>
#include <vector>
#include <unistd.h>
#include <android/log.h>
#include "shadowhook.h"

#include <string_view>

namespace {
constexpr size_t kMaxRegions = 2048;
constexpr size_t kMaxImages = 256;
constexpr size_t kMaxLiveImages = 128;
constexpr size_t kMaxPendingImages = 4096;
constexpr size_t kCacheBudget = 128U * 1024U * 1024U;
struct Vec2 { float x, y; };
struct Rect { float x, y, w, h; };
struct Color { float r, g, b, a; };

// Managed contracts are checked only after the Java-side engine ABI and current
// artifact gate. No game-version RVAs or original texture bytes are used.
struct Api : gtp_il2cpp_metadata::Api {
  void* (*domain_get)() = nullptr;
  const void** (*assemblies)(const void*, size_t*) = nullptr;
  void* (*image)(const void*) = nullptr;
  const char* (*image_name)(const void*) = nullptr;
  void* (*klass)(const void*, const char*, const char*) = nullptr;
  void* (*nested_types)(void*, void**) = nullptr;
  void (*static_field_value)(void*, void*) = nullptr;
  void (*field_value)(void*, void*, void*) = nullptr;
  struct ValueType { const char* name; void* klass = nullptr; };
  ValueType value_types[8] = {{"UnityEngine.Vector2"}, {"UnityEngine.Rect"}, {"UnityEngine.Color"},
      {"UnityEngine.TextureFormat"}, {"UnityEngine.TextureWrapMode"}, {"UnityEngine.FilterMode"},
      {"UnityEngine.SpriteMeshType"}, {"UnityEngine.UI.Image.Type"}};
  ReferenceType reference_bindings[9] = {
      {"UnityEngine.Sprite", nullptr}, {"System.Byte[]", nullptr, true},
      {"UnityEngine.Component", nullptr}, {"System.Type", nullptr},
      {"UnityEngine.Transform", nullptr}, {"UnityEngine.GameObject", nullptr},
      {"UnityEngine.Object", nullptr}, {"UnityEngine.Material", nullptr},
      {"UnityEngine.Texture2D", nullptr}};
  const void* (*class_type)(void*) = nullptr;
  void* (*type_object)(const void*) = nullptr;
  void* (*object_new)(void*) = nullptr;
  void* (*object_class)(void*) = nullptr;
  bool (*assignable)(void*, void*) = nullptr;
  void* (*unbox)(void*) = nullptr;
  void* (*array_new)(void*, uintptr_t) = nullptr;
  uintptr_t (*array_length)(void*) = nullptr;
  void* (*string_new)(const char*) = nullptr;
  int32_t (*string_length)(const void*) = nullptr;
  const uint16_t* (*string_chars)(const void*) = nullptr;
  void* (*invoke)(const void*, void*, void**, void**) = nullptr;
  void* (*new_handle)(void*, bool) = nullptr;
  void* (*handle_target)(void*) = nullptr;
  void (*free_handle)(void*) = nullptr;
  void *go_class = nullptr, *texture_class = nullptr, *byte_class = nullptr;
  void *image_class = nullptr, *rect_class = nullptr, *layout_class = nullptr;
  void *material_class = nullptr, *array_class = nullptr;
  void* override_field = nullptr;
  const void* canvas = nullptr;
  const void *array_get = nullptr, *copy_bytes = nullptr;
  const void *go_ctor = nullptr, *add_component = nullptr, *go_transform = nullptr;
  const void *component_go = nullptr, *component_transform = nullptr;
  const void *get_layer = nullptr, *set_layer = nullptr, *set_active = nullptr;
  const void *set_parent = nullptr, *destroy = nullptr, *exists = nullptr;
  const void *get_rect = nullptr, *get_pivot = nullptr, *pixel_rect = nullptr;
  const void *anchor_min = nullptr, *anchor_max = nullptr, *position = nullptr;
  const void *size_delta = nullptr, *pivot = nullptr, *ignore_layout = nullptr;
  const void *get_sprite = nullptr, *set_sprite = nullptr, *sprite_rect = nullptr;
  const void *base_sprite = nullptr, *set_override = nullptr;
  const void *sprite_pivot = nullptr, *sprite_pixels = nullptr;
  const void *image_type = nullptr, *preserve_aspect = nullptr, *use_sprite_mesh = nullptr;
  const void *active = nullptr, *get_color = nullptr, *set_color = nullptr;
  const void *raycast = nullptr, *texture_ctor = nullptr, *load_png = nullptr;
  const void *apply_texture = nullptr, *wrap_mode = nullptr, *filter_mode = nullptr;
  const void* create_sprite = nullptr;
  const void *image_enable = nullptr, *sprite_texture = nullptr, *object_name = nullptr;
  const void *get_material = nullptr, *set_material = nullptr, *material_ctor = nullptr;
  const void *get_render_queue = nullptr, *set_render_queue = nullptr;
} api;

class Root {
 public:
  Root() = default;
  explicit Root(void* object) : handle_(object ? api.new_handle(object, false) : nullptr) {}
  ~Root() { reset(); }
  Root(const Root&) = delete;
  Root& operator=(const Root&) = delete;
  Root(Root&& other) noexcept : handle_(std::exchange(other.handle_, nullptr)) {}
  Root& operator=(Root&& other) noexcept {
    if (this != &other) { reset(); handle_ = std::exchange(other.handle_, nullptr); }
    return *this;
  }
  void* get() const { return handle_ ? api.handle_target(handle_) : nullptr; }
  void reset() { if (handle_) api.free_handle(std::exchange(handle_, nullptr)); }
 private:
  void* handle_ = nullptr;
};
struct Region {
  int x = 0, y = 0, w = 0, h = 0;
  Vec2 pivot{0.5f, 0.5f};
  float pixels_per_unit = 100;
  std::vector<uint8_t> png;
  Root texture, sprite;
  size_t users = 0;
  uint64_t used_at = 0;
  bool failed = false;
};
struct Rule {
  std::string id;
  bool sprite_selector = false;
  bool replacement = false;
  std::u16string resource_key, sprite_name, texture_name;
  int w = 0, h = 0;
  std::vector<size_t> regions;
};
struct Entry {
  Root owner, source, source_sprite, game_object, transform;
  Root material;
  std::vector<Root> labels;
  size_t rule = 0;
  Rect layout{};
  Color color{1, 1, 1, -1};
  bool visible = false, laid_out = false;
  int32_t render_queue = -1;
  bool override_slot = false;
};
struct Pending { Root target; bool remove = false; bool sprite = false; };
std::recursive_mutex mutex;
std::atomic<bool> enabled{false};
std::atomic<pid_t> owner_process{0};
bool cleanup_pending = false;
const char* status = "not-installed";
char failure_stage[96]{};
std::vector<Rule> rules;
std::vector<Region> regions;
std::vector<Entry> entries;
std::vector<Pending> pending, processing;
std::array<void*, 4> hooks{};
const gtp_image_owner_contract* owner_contract = nullptr;
bool prepared = false;
bool has_active_rules = false;
size_t sprite_rule_count = 0;
size_t replacement_rule_count = 0;
Root image_type_object, rect_type_object, layout_type_object, object_name;
size_t cache_bytes = 0;
uint64_t clock_value = 0, applied = 0, failures = 0, mismatches = 0;
uint64_t replaced = 0, restored = 0;
thread_local bool in_canvas = false;

void fail(const char* stage) {
  ++failures;
  std::snprintf(failure_stage, sizeof(failure_stage), "%s", stage);
  if (failures <= 8) __android_log_print(ANDROID_LOG_WARN, "GtpImageOverlay", "imageFailure=%s", stage);
}
void* pointer(const void* method) {
  return gtp_il2cpp_metadata::method_pointer(method);
}
bool type_is(const void* type, const char* expected) {
  for (const auto& value : api.value_types) {
    if (std::strcmp(expected, value.name) == 0) {
      return value.klass != nullptr && api.type_is(type, expected, value.klass);
    }
  }
  return api.type_is(type, expected);
}
void* find_class(const char* assembly, const char* ns, const char* name) {
  size_t count = 0;
  const void** all = api.assemblies(api.domain_get(), &count);
  if (!all) return nullptr;
  void* found = nullptr;
  for (size_t i = 0; i < count; ++i) {
    void* image = api.image(all[i]);
    const char* actual = image ? api.image_name(image) : nullptr;
    if (!actual || std::strcmp(actual, assembly) != 0) continue;
    if (found) return nullptr;
    found = image;
  }
  return found ? api.klass(found, ns, name) : nullptr;
}
const void* method(void* klass, const char* name, const char* result,
                   std::initializer_list<const char*> parameters, bool is_static,
                   bool inherited) {
  return api.find_method(klass, name, result, parameters.begin(), parameters.size(),
      is_static, inherited, true, false, type_is);
}
bool value_layout(void* klass, std::initializer_list<const char*> fields) {
  if (!klass || !api.value_type(klass) || api.enum_type(klass)) return false;
  uint32_t alignment = 0;
  if (api.value_size(klass, &alignment) != static_cast<int32_t>(fields.size() * sizeof(float))
      || alignment != alignof(float)) return false;
  const size_t header = api.object_header_size();
  if (header == 0) return false;
  size_t count = 0;
  void* iterator = nullptr;
  while (void* field = api.fields(klass, &iterator)) {
    if ((api.field_flags(field) & (0x10 | 0x40)) == 0) ++count;
  }
  if (count != fields.size()) return false;
  size_t index = 0;
  for (const char* name : fields) {
    void* field = api.instance_field(klass, name, "System.Single");
    if (!field || api.field_parent(field) != klass
        || api.field_offset(field) != header + index * sizeof(float)) return false;
    ++index;
  }
  return true;
}
bool enum_layout(void* klass, const char* type, const char* constant, int32_t expected) {
  if (!klass || !api.value_type(klass) || !api.enum_type(klass)
      || !api.type_is(api.enum_base(klass), "System.Int32")) return false;
  uint32_t alignment = 0;
  if (api.value_size(klass, &alignment) != sizeof(int32_t) || alignment != alignof(int32_t)) return false;
  void* value = api.instance_field(klass, "value__", "System.Int32");
  if (!value || api.field_parent(value) != klass
      || api.field_offset(value) != api.object_header_size()) return false;
  void* iterator = nullptr;
  void* found = nullptr;
  size_t instance_fields = 0;
  while (void* field = api.fields(klass, &iterator)) {
    const int flags = api.field_flags(field);
    if ((flags & (0x10 | 0x40)) == 0) ++instance_fields;
    const char* name = api.field_name(field);
    if (!name || std::strcmp(name, constant) != 0) continue;
    if (found || api.field_parent(field) != klass || (flags & (0x10 | 0x40)) != (0x10 | 0x40)
        || !api.type_is(api.field_type(field), type, klass)) return false;
    found = field;
  }
  if (!found || instance_fields != 1) return false;
  int32_t actual = 0;
  api.static_field_value(found, &actual);
  return actual == expected;
}
bool resolve(void* handle, char* error, size_t capacity) {
  if (!api.load(handle)) { std::snprintf(error, capacity, "image-metadata-api"); return false; }
#define SYMBOL(member, name) \
  api.member = reinterpret_cast<decltype(api.member)>(shadowhook_dlsym(handle, name)); \
  if (!api.member) { std::snprintf(error, capacity, "image-symbol:%s", name); return false; }
  SYMBOL(domain_get, "il2cpp_domain_get")
  SYMBOL(assemblies, "il2cpp_domain_get_assemblies")
  SYMBOL(image, "il2cpp_assembly_get_image")
  SYMBOL(image_name, "il2cpp_image_get_name")
  SYMBOL(klass, "il2cpp_class_from_name")
  SYMBOL(nested_types, "il2cpp_class_get_nested_types")
  SYMBOL(static_field_value, "il2cpp_field_static_get_value")
  SYMBOL(field_value, "il2cpp_field_get_value")
  SYMBOL(class_type, "il2cpp_class_get_type")
  SYMBOL(type_object, "il2cpp_type_get_object")
  SYMBOL(object_new, "il2cpp_object_new")
  SYMBOL(unbox, "il2cpp_object_unbox")
  SYMBOL(array_new, "il2cpp_array_new")
  SYMBOL(array_length, "il2cpp_array_length")
  SYMBOL(string_new, "il2cpp_string_new")
  SYMBOL(string_length, "il2cpp_string_length")
  SYMBOL(string_chars, "il2cpp_string_chars")
  SYMBOL(invoke, "il2cpp_runtime_invoke")
  SYMBOL(new_handle, "il2cpp_gchandle_new")
  SYMBOL(handle_target, "il2cpp_gchandle_get_target")
  SYMBOL(free_handle, "il2cpp_gchandle_free")
  SYMBOL(object_class, "il2cpp_object_get_class")
  SYMBOL(assignable, "il2cpp_class_is_assignable_from")
#undef SYMBOL
  auto core = [](const char* name) { return find_class("UnityEngine.CoreModule.dll", "UnityEngine", name); };
  auto ui = [](const char* name) { return find_class("UnityEngine.UI.dll", "UnityEngine.UI", name); };
  void* canvas = find_class("UnityEngine.UIModule.dll", "UnityEngine", "Canvas");
  void* conversion = find_class("UnityEngine.ImageConversionModule.dll", "UnityEngine", "ImageConversion");
  void* array = find_class("mscorlib.dll", "System", "Array");
  api.array_class = array;
  void* marshal = find_class("mscorlib.dll", "System.Runtime.InteropServices", "Marshal");
  api.go_class = core("GameObject"); api.texture_class = core("Texture2D");
  api.byte_class = find_class("mscorlib.dll", "System", "Byte");
  api.rect_class = core("RectTransform"); api.image_class = ui("Image"); api.layout_class = ui("LayoutElement");
  api.material_class = core("Material");
  void* object = core("Object");
  void* component_class = core("Component");
  void* behaviour = core("Behaviour");
  void* graphic = ui("Graphic");
  void* transform = core("Transform");
  void* texture = core("Texture");
  void* sprite = core("Sprite");
  // These chains cover every base-class receiver used for Image, RectTransform,
  // Texture2D and Unity Object calls. Signature identity alone cannot prove them.
  struct ReceiverContract { void* base; void* derived; const char* name; };
  const ReceiverContract receivers[] = {
      {object, component_class, "Component:Object"},
      {component_class, behaviour, "Behaviour:Component"},
      {behaviour, graphic, "Graphic:Behaviour"},
      {graphic, api.image_class, "Image:Graphic"},
      {component_class, transform, "Transform:Component"},
      {transform, api.rect_class, "RectTransform:Transform"},
      {component_class, api.layout_class, "LayoutElement:Component"},
      {object, texture, "Texture:Object"},
      {texture, api.texture_class, "Texture2D:Texture"},
      {object, api.go_class, "GameObject:Object"},
      {object, api.material_class, "Material:Object"},
      {object, sprite, "Sprite:Object"}};
  for (const auto& receiver : receivers) {
    if (!receiver.base || !receiver.derived || api.value_type(receiver.base)
        || api.value_type(receiver.derived) || !api.assignable(receiver.base, receiver.derived)) {
      std::snprintf(error, capacity, "image-receiver:%s", receiver.name); return false;
    }
  }
  api.reference_bindings[0].klass = sprite;
  api.reference_bindings[1].klass = api.byte_class;
  api.reference_bindings[2].klass = component_class;
  api.reference_bindings[3].klass = find_class("mscorlib.dll", "System", "Type");
  api.reference_bindings[4].klass = transform;
  api.reference_bindings[5].klass = api.go_class;
  api.reference_bindings[6].klass = object;
  api.reference_bindings[7].klass = api.material_class;
  api.reference_bindings[8].klass = api.texture_class;
  api.bind_reference_types(api.reference_bindings);
  api.value_types[0].klass = core("Vector2");
  api.value_types[1].klass = core("Rect");
  api.value_types[2].klass = core("Color");
  api.value_types[3].klass = core("TextureFormat");
  api.value_types[4].klass = core("TextureWrapMode");
  api.value_types[5].klass = core("FilterMode");
  api.value_types[6].klass = core("SpriteMeshType");
  api.value_types[7].klass = nullptr;
  if (api.image_class) {
    void* iterator = nullptr;
    while (void* nested = api.nested_types(api.image_class, &iterator)) {
      if (!api.type_is(api.class_type(nested), api.value_types[7].name, nested)) continue;
      if (api.value_types[7].klass) {
        std::snprintf(error, capacity, "image-enum-ambiguous"); return false;
      }
      api.value_types[7].klass = nested;
    }
  }
  if (!api.material_class) {
    std::snprintf(error, capacity, "image-material-class"); return false;
  }
  if (!api.go_class || !api.texture_class || !api.byte_class || !api.rect_class
      || !api.image_class || !api.layout_class
      || !value_layout(api.value_types[0].klass, {"x", "y"})
      || !value_layout(api.value_types[1].klass, {"m_XMin", "m_YMin", "m_Width", "m_Height"})
      || !value_layout(api.value_types[2].klass, {"r", "g", "b", "a"})) {
    std::snprintf(error, capacity, "image-class-or-value-layout"); return false;
  }
  constexpr const char* constants[] = {"RGBA32", "Clamp", "Bilinear", "FullRect", "Simple"};
  constexpr int32_t values[] = {4, 1, 1, 0, 0};
  for (size_t index = 0; index < 5; ++index) {
    const auto& type = api.value_types[index + 3];
    if (!enum_layout(type.klass, type.name, constants[index], values[index])) {
      std::snprintf(error, capacity, "image-enum-layout:%s", type.name); return false;
    }
  }
  if (replacement_rule_count) {
    api.override_field = api.instance_field(api.image_class, "m_OverrideSprite", "UnityEngine.Sprite");
    if (!api.override_field) {
      std::snprintf(error, capacity, "image-override-field"); return false;
    }
  }
#define BIND_KIND(member, klass, name, result, is_static, inherited, ...) \
  api.member = method(klass, name, result, {__VA_ARGS__}, is_static, inherited); \
  if (!api.member) { std::snprintf(error, capacity, "image-method:%s", #member); return false; }
#define BIND(member, klass, name, result, ...) \
  BIND_KIND(member, klass, name, result, false, false, __VA_ARGS__)
#define BIND_STATIC(member, klass, name, result, ...) \
  BIND_KIND(member, klass, name, result, true, false, __VA_ARGS__)
#define BIND_INHERITED(member, klass, name, result, ...) \
  BIND_KIND(member, klass, name, result, false, true, __VA_ARGS__)
  BIND_STATIC(canvas, canvas, "SendWillRenderCanvases", "System.Void")
  BIND(array_get, array, "GetValue", "System.Object", "System.Int32")
  BIND_STATIC(copy_bytes, marshal, "Copy", "System.Void", "System.IntPtr", "System.Byte[]", "System.Int32", "System.Int32")
  BIND(go_ctor, api.go_class, ".ctor", "System.Void", "System.String")
  BIND(add_component, api.go_class, "AddComponent", "UnityEngine.Component", "System.Type")
  BIND(go_transform, api.go_class, "get_transform", "UnityEngine.Transform")
  BIND(component_go, component_class, "get_gameObject", "UnityEngine.GameObject")
  BIND(component_transform, component_class, "get_transform", "UnityEngine.Transform")
  BIND(get_layer, api.go_class, "get_layer", "System.Int32")
  BIND(set_layer, api.go_class, "set_layer", "System.Void", "System.Int32")
  BIND(set_active, api.go_class, "SetActive", "System.Void", "System.Boolean")
  BIND(set_parent, transform, "SetParent", "System.Void", "UnityEngine.Transform", "System.Boolean")
  BIND_STATIC(destroy, object, "Destroy", "System.Void", "UnityEngine.Object")
  BIND_STATIC(exists, object, "op_Implicit", "System.Boolean", "UnityEngine.Object")
  BIND(get_rect, api.rect_class, "get_rect", "UnityEngine.Rect")
  BIND(get_pivot, api.rect_class, "get_pivot", "UnityEngine.Vector2")
  BIND(pixel_rect, graphic, "GetPixelAdjustedRect", "UnityEngine.Rect")
  BIND(anchor_min, api.rect_class, "set_anchorMin", "System.Void", "UnityEngine.Vector2")
  BIND(anchor_max, api.rect_class, "set_anchorMax", "System.Void", "UnityEngine.Vector2")
  BIND(position, api.rect_class, "set_anchoredPosition", "System.Void", "UnityEngine.Vector2")
  BIND(size_delta, api.rect_class, "set_sizeDelta", "System.Void", "UnityEngine.Vector2")
  BIND(pivot, api.rect_class, "set_pivot", "System.Void", "UnityEngine.Vector2")
  BIND(ignore_layout, api.layout_class, "set_ignoreLayout", "System.Void", "System.Boolean")
  BIND(get_sprite, api.image_class, "get_overrideSprite", "UnityEngine.Sprite")
  BIND(set_sprite, api.image_class, "set_sprite", "System.Void", "UnityEngine.Sprite")
  BIND(set_override, api.image_class, "set_overrideSprite", "System.Void", "UnityEngine.Sprite")
  if (replacement_rule_count) {
    BIND(base_sprite, api.image_class, "get_sprite", "UnityEngine.Sprite")
    BIND(sprite_pivot, sprite, "get_pivot", "UnityEngine.Vector2")
    BIND(sprite_pixels, sprite, "get_pixelsPerUnit", "System.Single")
  }
  BIND_INHERITED(get_material, api.image_class, "get_material", "UnityEngine.Material")
  BIND(set_material, graphic, "set_material", "System.Void", "UnityEngine.Material")
  BIND(material_ctor, api.material_class, ".ctor", "System.Void", "UnityEngine.Material")
  BIND(get_render_queue, api.material_class, "get_renderQueue", "System.Int32")
  BIND(set_render_queue, api.material_class, "set_renderQueue", "System.Void", "System.Int32")
  BIND(sprite_rect, sprite, "get_rect", "UnityEngine.Rect")
  BIND(image_type, api.image_class, "get_type", "UnityEngine.UI.Image.Type")
  BIND(preserve_aspect, api.image_class, "get_preserveAspect", "System.Boolean")
  BIND(use_sprite_mesh, api.image_class, "get_useSpriteMesh", "System.Boolean")
  BIND(active, behaviour, "get_isActiveAndEnabled", "System.Boolean")
  BIND(get_color, graphic, "get_color", "UnityEngine.Color")
  BIND(set_color, graphic, "set_color", "System.Void", "UnityEngine.Color")
  BIND(raycast, graphic, "set_raycastTarget", "System.Void", "System.Boolean")
  BIND(texture_ctor, api.texture_class, ".ctor", "System.Void", "System.Int32", "System.Int32", "UnityEngine.TextureFormat", "System.Boolean")
  BIND_STATIC(load_png, conversion, "LoadImage", "System.Boolean", "UnityEngine.Texture2D", "System.Byte[]")
  BIND(apply_texture, api.texture_class, "Apply", "System.Void", "System.Boolean", "System.Boolean")
  BIND(wrap_mode, texture, "set_wrapMode", "System.Void", "UnityEngine.TextureWrapMode")
  BIND(filter_mode, texture, "set_filterMode", "System.Void", "UnityEngine.FilterMode")
  BIND_STATIC(create_sprite, sprite, "Create", "UnityEngine.Sprite", "UnityEngine.Texture2D", "UnityEngine.Rect", "UnityEngine.Vector2", "System.Single", "System.UInt32", "UnityEngine.SpriteMeshType")
  if (sprite_rule_count != 0 || replacement_rule_count != 0) {
    BIND_INHERITED(image_enable, api.image_class, "OnEnable", "System.Void")
    BIND(sprite_texture, sprite, "get_texture", "UnityEngine.Texture2D")
    BIND(object_name, object, "get_name", "System.String")
  }
#undef BIND
#undef BIND_STATIC
#undef BIND_INHERITED
#undef BIND_KIND
  return true;
}

// Validated POD layouts and full generated method signatures permit allocation-
// free getters on the Canvas thread. Mutators/constructors use runtime_invoke so
// our own failures remain separate from the original game's exception behavior.
template<typename T> T get(const void* method, void* object) {
  return reinterpret_cast<T (*)(void*, const void*)>(pointer(method))(object, method);
}
bool alive(void* object) {
  // op_Implicit is static with one object argument, not an instance getter.
  return object && reinterpret_cast<bool (*)(void*, const void*)>(pointer(api.exists))(object, api.exists);
}
void* invoke(const void* method, void* object, void** args, bool& ok) {
  if (!ok) return nullptr;
  void* exception = nullptr;
  void* result = api.invoke(method, object, args, &exception);
  if (exception) { ok = false; fail("managed-invocation"); return nullptr; }
  return result;
}
bool set(const void* method, void* object, void* value) {
  bool ok = object != nullptr;
  void* args[] = {value}; invoke(method, object, args, ok); return ok;
}
void destroy(Root& root, bool game_object = false) {
  void* object = root.get();
  if (alive(object)) {
    if (game_object) { bool off = false; set(api.set_active, object, &off); }
    bool ok = true; void* args[] = {object}; invoke(api.destroy, nullptr, args, ok);
  }
  root.reset();
}
void clear_cache(Region& region) {
  if (region.texture.get()) cache_bytes -= static_cast<size_t>(region.w) * region.h * 4;
  destroy(region.sprite); destroy(region.texture);
}
bool ensure_cache(size_t index) {
  Region& region = regions[index];
  region.used_at = ++clock_value;
  if (alive(region.sprite.get()) && alive(region.texture.get())) return true;
  if (region.failed || region.users) return false;
  clear_cache(region);
  const size_t needed = static_cast<size_t>(region.w) * region.h * 4;
  while (cache_bytes + needed > kCacheBudget) {
    Region* victim = nullptr;
    for (Region& candidate : regions) {
      if (!candidate.users && candidate.texture.get()
          && (!victim || candidate.used_at < victim->used_at)) victim = &candidate;
    }
    if (!victim) { fail("decoded-cache-budget"); return false; }
    clear_cache(*victim);
  }
  bool ok = true;
  Root texture(api.object_new(api.texture_class));
  int32_t w = region.w, h = region.h, rgba32 = 4;
  bool no_mips = false;
  void* ctor_args[] = {&w, &h, &rgba32, &no_mips};
  if (!texture.get()) ok = false;
  invoke(api.texture_ctor, texture.get(), ctor_args, ok);
  Root bytes(ok ? api.array_new(api.byte_class, region.png.size()) : nullptr);
  if (!bytes.get()) ok = false;
  intptr_t data = reinterpret_cast<intptr_t>(region.png.data());
  int32_t zero = 0, length = static_cast<int32_t>(region.png.size());
  void* copy_args[] = {&data, bytes.get(), &zero, &length};
  invoke(api.copy_bytes, nullptr, copy_args, ok);
  void* load_args[] = {texture.get(), bytes.get()};
  Root loaded(invoke(api.load_png, nullptr, load_args, ok));
  bool decoded = false;
  if (ok && loaded.get()) std::memcpy(&decoded, api.unbox(loaded.get()), sizeof(decoded));
  ok = ok && decoded;
  bool discard_cpu = true;
  void* apply_args[] = {&no_mips, &discard_cpu};
  invoke(api.apply_texture, texture.get(), apply_args, ok);
  int32_t clamp = 1, bilinear = 1;
  if (ok) ok = set(api.wrap_mode, texture.get(), &clamp) && set(api.filter_mode, texture.get(), &bilinear);
  Rect rect{0, 0, static_cast<float>(w), static_cast<float>(h)};
  Vec2 pivot = region.pivot; float pixels_per_unit = region.pixels_per_unit;
  uint32_t extrude = 0; int32_t full_rect = 0;
  void* sprite_args[] = {texture.get(), &rect, &pivot, &pixels_per_unit, &extrude, &full_rect};
  Root sprite(invoke(api.create_sprite, nullptr, sprite_args, ok));
  if (!ok || !alive(sprite.get())) {
    destroy(sprite); destroy(texture); region.failed = true; fail("png-or-sprite"); return false;
  }
  region.texture = std::move(texture); region.sprite = std::move(sprite);
  cache_bytes += needed;
  return true;
}
bool ensure_types() {
  if (image_type_object.get()) return true;
  image_type_object = Root(api.type_object(api.class_type(api.image_class)));
  rect_type_object = Root(api.type_object(api.class_type(api.rect_class)));
  layout_type_object = Root(api.type_object(api.class_type(api.layout_class)));
  object_name = Root(api.string_new("GTP.ImageTranslation"));
  return image_type_object.get() && rect_type_object.get() && layout_type_object.get() && object_name.get();
}
bool is_instance(void* object, void* expected_class) {
  if (!object || !expected_class) return false;
  void* actual = api.object_class(object);
  return actual && api.assignable(expected_class, actual);
}
Root component(void* object, void* type, void* expected_class, bool& ok) {
  void* args[] = {type};
  Root result(invoke(api.add_component, object, args, ok));
  if (ok && !is_instance(result.get(), expected_class)) { ok = false; fail("component-receiver"); }
  return result;
}
Root new_object(void* parent, int32_t layer, bool& ok) {
  Root object(ok ? api.object_new(api.go_class) : nullptr);
  if (!object.get()) ok = false;
  void* args[] = {object_name.get()}; invoke(api.go_ctor, object.get(), args, ok);
  if (ok) ok = set(api.set_layer, object.get(), &layer);
  Root rect(component(object.get(), rect_type_object.get(), api.rect_class, ok));
  Root transform(invoke(api.go_transform, object.get(), nullptr, ok));
  bool world_stays = false;
  void* parent_args[] = {parent, &world_stays}; invoke(api.set_parent, transform.get(), parent_args, ok);
  if (!ok) destroy(object, true);
  return object;
}
void* replacement_slot(const Entry& entry) {
  void* source = entry.source.get();
  if (!entry.override_slot) return get<void*>(api.base_sprite, source);
  void* value = nullptr;
  api.field_value(source, api.override_field, &value);
  return value;
}
// The game assigned a sprite to a slot we replaced; the entry no longer owns
// what is visible, even when the game re-assigned the same original sprite.
bool reassigned(const Entry& entry) {
  const Rule& rule = rules[entry.rule];
  return rule.replacement && alive(entry.source.get())
      && replacement_slot(entry) != regions[rule.regions.front()].sprite.get();
}
bool dispose(Entry& entry) {
  const Rule& rule = rules[entry.rule];
  if (rule.replacement) {
    Region& region = regions[rule.regions.front()];
    // Restore only the property we still own. A later game assignment wins.
    if (alive(entry.source.get()) && replacement_slot(entry) == region.sprite.get()) {
      void* original = alive(entry.source_sprite.get()) ? entry.source_sprite.get() : nullptr;
      const void* setter = entry.override_slot ? api.set_override : api.set_sprite;
      if (!set(setter, entry.source.get(), original) || replacement_slot(entry) != original) {
        fail("restore-sprite"); return false;
      }
      if (original) {
        ++restored;
        __android_log_print(ANDROID_LOG_INFO, "GtpImageOverlay", "imageRestored=%s", rule.id.c_str());
      }
    }
    if (region.users) --region.users;
  }
  destroy(entry.game_object, true);
  for (size_t i = 0; i < entry.labels.size(); ++i) {
    Region& region = regions[rule.regions[i]];
    if (region.users) --region.users;
  }
  entry.labels.clear(); entry.transform.reset(); entry.owner.reset();
  destroy(entry.material);
  entry.source.reset(); entry.source_sprite.reset();
  return true;
}
void remove_owner(void* owner) {
  for (size_t i = entries.size(); i-- > 0;) {
    if (entries[i].owner.get() == owner && dispose(entries[i])) entries.erase(entries.begin() + i);
  }
}
bool managed_equals(void* value, const std::u16string& expected) {
  if (!value || api.string_length(value) != static_cast<int32_t>(expected.size())) return false;
  const uint16_t* text = api.string_chars(value);
  return text && std::memcmp(text, expected.data(), expected.size() * sizeof(uint16_t)) == 0;
}
int match_address(void* address, void* sprite) {
  if (!address || !alive(sprite)) return -1;
  Rect rect = get<Rect>(api.sprite_rect, sprite);
  int selected = -1;
  for (size_t i = 0; i < rules.size(); ++i) {
    const Rule& rule = rules[i];
    if (rule.sprite_selector || rect.w != rule.w || rect.h != rule.h
        || !managed_equals(address, rule.resource_key)) continue;
    if (selected >= 0) { fail("ambiguous-resource-selector"); return -1; }
    selected = static_cast<int>(i);
  }
  return selected;
}

int match_sprite(void* sprite) {
  if (!sprite_rule_count || !alive(sprite)) return -1;
  Root original(sprite);
  Root name(get<void*>(api.object_name, original.get()));
  Root texture_name;
  Rect rect = get<Rect>(api.sprite_rect, original.get());
  int selected = -1;
  for (size_t i = 0; i < rules.size(); ++i) {
    const Rule& rule = rules[i];
    if (!rule.sprite_selector || rect.w != rule.w || rect.h != rule.h
        || !managed_equals(name.get(), rule.sprite_name)) continue;
    if (!texture_name.get()) {
      Root texture(get<void*>(api.sprite_texture, original.get()));
      if (!alive(texture.get())) return -1;
      texture_name = Root(get<void*>(api.object_name, texture.get()));
    }
    if (!managed_equals(texture_name.get(), rule.texture_name)) continue;
    if (selected >= 0) { fail("ambiguous-sprite-selector"); return -1; }
    selected = static_cast<int>(i);
  }
  return selected;
}
bool sync_render_queue(Entry& entry, void* source) {
  void* source_material = get<void*>(api.get_material, source);
  if (!alive(source_material)) return false;
  int32_t queue = get<int32_t>(api.get_render_queue, source_material);
  if (queue == entry.render_queue) return true;
  if (!entry.material.get()) {
    void* base = get<void*>(api.get_material, entry.labels.front().get());
    if (!alive(base)) return false;
    if (queue == get<int32_t>(api.get_render_queue, base)) {
      entry.render_queue = queue;
      return true;
    }
    // Keep the normal UI shader and clipping. Only a different source queue
    // needs an owned material; never change either shared original material.
    Root base_root(base);
    entry.material = Root(api.object_new(api.material_class));
    bool ok = entry.material.get() != nullptr;
    void* args[] = {base_root.get()};
    invoke(api.material_ctor, entry.material.get(), args, ok);
    if (!ok || !alive(entry.material.get())
        || !set(api.set_render_queue, entry.material.get(), &queue)) return false;
    for (Root& label : entry.labels) {
      if (!alive(label.get()) || !set(api.set_material, label.get(), entry.material.get())) return false;
    }
  } else if (!set(api.set_render_queue, entry.material.get(), &queue)) {
    return false;
  }
  entry.render_queue = queue;
  return true;
}
bool update(Entry& entry) {
  void* source = entry.source.get();
  if (!alive(source) || !alive(entry.source_sprite.get())) return false;
  if (get<int32_t>(api.image_type, source) != 0 || get<bool>(api.use_sprite_mesh, source)) return false;
  if (rules[entry.rule].replacement) {
    void* replacement = regions[rules[entry.rule].regions.front()].sprite.get();
    return alive(replacement) && replacement_slot(entry) == replacement
        && get<void*>(api.get_sprite, source) == replacement;
  }
  if (!alive(entry.game_object.get()) || get<void*>(api.get_sprite, source) != entry.source_sprite.get()) return false;
  void* transform = get<void*>(api.component_transform, source);
  if (!alive(transform)) return false;
  if (!is_instance(transform, api.rect_class)) { fail("source-rect-transform"); return false; }
  Rect parent = get<Rect>(api.get_rect, transform);
  Rect drawing = get<Rect>(api.pixel_rect, source);
  Vec2 pivot = get<Vec2>(api.get_pivot, transform);
  if (get<bool>(api.preserve_aspect, source) && drawing.w > 0 && drawing.h > 0) {
    float aspect = static_cast<float>(rules[entry.rule].w) / rules[entry.rule].h;
    if (aspect > drawing.w / drawing.h) {
      float height = drawing.w / aspect; drawing.y += (drawing.h - height) * pivot.y; drawing.h = height;
    } else {
      float width = drawing.h * aspect; drawing.x += (drawing.w - width) * pivot.x; drawing.w = width;
    }
  }
  bool finite = std::isfinite(drawing.x) && std::isfinite(drawing.y)
      && std::isfinite(drawing.w) && std::isfinite(drawing.h) && drawing.w > 0 && drawing.h > 0;
  bool visible = finite && get<bool>(api.active, source);
  if (visible && !sync_render_queue(entry, source)) return false;
  Color color = get<Color>(api.get_color, source);
  // The parent's tint is part of its visible UI state; CanvasGroup alpha and
  // RectMask2D clipping are inherited naturally by the child hierarchy.
  if (std::memcmp(&color, &entry.color, sizeof(Color)) != 0) {
    for (Root& label : entry.labels) if (!alive(label.get()) || !set(api.set_color, label.get(), &color)) return false;
    entry.color = color;
  }
  if (finite) {
    Rect layout{drawing.x - parent.x, drawing.y - parent.y, drawing.w, drawing.h};
    if (!entry.laid_out || std::memcmp(&layout, &entry.layout, sizeof(Rect)) != 0) {
      Vec2 position{layout.x, layout.y}, size{layout.w, layout.h};
      if (!set(api.position, entry.transform.get(), &position) || !set(api.size_delta, entry.transform.get(), &size)) return false;
      entry.layout = layout; entry.laid_out = true;
    }
  }
  if (visible != entry.visible) {
    if (!set(api.set_active, entry.game_object.get(), &visible)) return false;
    entry.visible = visible;
  }
  return true;
}
bool create_entry(void* owner, void* source, void* sprite, size_t rule_index) {
  if (entries.size() >= kMaxLiveImages) { fail("live-image-limit"); return false; }
  Rule& rule = rules[rule_index];
  Rect original = get<Rect>(api.sprite_rect, sprite);
  if (original.w != rule.w || original.h != rule.h || get<int32_t>(api.image_type, source) != 0
      || get<bool>(api.use_sprite_mesh, source)) { ++mismatches; return false; }
  Entry entry;
  entry.owner = Root(owner); entry.source = Root(source); entry.source_sprite = Root(sprite); entry.rule = rule_index;
  if (rule.replacement) {
    Region& region = regions[rule.regions.front()];
    float ppu = get<float>(api.sprite_pixels, sprite);
    Vec2 pivot = get<Vec2>(api.sprite_pivot, sprite);
    pivot.x /= rule.w; pivot.y /= rule.h;
    if (!std::isfinite(ppu) || ppu <= 0 || !std::isfinite(pivot.x) || !std::isfinite(pivot.y)) {
      ++mismatches; return false;
    }
    if (ppu != region.pixels_per_unit || pivot.x != region.pivot.x || pivot.y != region.pivot.y) {
      if (region.users) { ++mismatches; return false; }
      clear_cache(region); region.pixels_per_unit = ppu; region.pivot = pivot;
    }
    if (!ensure_cache(rule.regions.front())) return false;
    void* override = nullptr;
    api.field_value(source, api.override_field, &override);
    // Destroyed Unity objects can still have non-null managed wrappers.
    entry.override_slot = alive(override);
    const void* setter = entry.override_slot ? api.set_override : api.set_sprite;
    ++region.users;
    if (!set(setter, source, region.sprite.get()) || replacement_slot(entry) != region.sprite.get()
        || get<void*>(api.get_sprite, source) != region.sprite.get()) {
      if (!dispose(entry)) {
        entries.push_back(std::move(entry)); enabled.store(false); cleanup_pending = true;
      }
      fail("replace-sprite"); return false;
    }
    entries.push_back(std::move(entry)); ++applied; ++replaced;
    __android_log_print(ANDROID_LOG_INFO, "GtpImageOverlay", "imageApplied=%s imageMode=replace imageRegions=1 imageSelector=%s",
        rule.id.c_str(), rule.sprite_selector ? "sprite" : "resource");
    return true;
  }
  if (!ensure_types()) { fail("image-types"); return false; }
  bool ok = true;
  Root source_go(invoke(api.component_go, source, nullptr, ok));
  Root source_transform(invoke(api.component_transform, source, nullptr, ok));
  if (!source_go.get() || !source_transform.get()) ok = false;
  if (ok && !is_instance(source_transform.get(), api.rect_class)) { ok = false; fail("source-rect-transform"); }
  int32_t layer = ok ? get<int32_t>(api.get_layer, source_go.get()) : 0;
  entry.game_object = new_object(source_transform.get(), layer, ok);
  entry.transform = Root(invoke(api.go_transform, entry.game_object.get(), nullptr, ok));
  if (ok && !is_instance(entry.transform.get(), api.rect_class)) { ok = false; fail("overlay-rect-transform"); }
  bool off = false, on = true;
  Vec2 zero{0, 0};
  if (ok) ok = set(api.set_active, entry.game_object.get(), &off)
      && set(api.anchor_min, entry.transform.get(), &zero) && set(api.anchor_max, entry.transform.get(), &zero)
      && set(api.pivot, entry.transform.get(), &zero);
  Root layout(component(entry.game_object.get(), layout_type_object.get(), api.layout_class, ok));
  if (ok) ok = set(api.ignore_layout, layout.get(), &on);
  entry.labels.reserve(rule.regions.size());
  for (size_t index : rule.regions) {
    if (!ok || !ensure_cache(index)) { ok = false; break; }
    Region& region = regions[index];
    Root child(new_object(entry.transform.get(), layer, ok));
    Root label(component(child.get(), image_type_object.get(), api.image_class, ok));
    Root rect(invoke(api.go_transform, child.get(), nullptr, ok));
    if (ok && !is_instance(rect.get(), api.rect_class)) { ok = false; fail("child-rect-transform"); }
    Vec2 lo{static_cast<float>(region.x) / rule.w, 1.0f - static_cast<float>(region.y + region.h) / rule.h};
    Vec2 hi{static_cast<float>(region.x + region.w) / rule.w, 1.0f - static_cast<float>(region.y) / rule.h};
    if (ok) ok = set(api.raycast, label.get(), &off)
        && set(api.set_sprite, label.get(), region.sprite.get())
        && set(api.anchor_min, rect.get(), &lo) && set(api.anchor_max, rect.get(), &hi)
        && set(api.position, rect.get(), &zero) && set(api.size_delta, rect.get(), &zero);
    if (!ok) { destroy(child, true); break; }
    ++region.users;
    entry.labels.push_back(std::move(label));
  }
  if (ok) ok = update(entry);
  if (!ok) { dispose(entry); fail("create-image-layer"); return false; }
  entries.push_back(std::move(entry));
  ++applied;
  __android_log_print(ANDROID_LOG_INFO, "GtpImageOverlay", "imageApplied=%s imageMode=overlay imageRegions=%zu imageSelector=%s", rule.id.c_str(), rule.regions.size(), rule.sprite_selector ? "sprite" : "resource");
  return true;
}
void* visible_original(void* source) {
  if (!alive(source)) return nullptr;
  void* sprite = get<void*>(api.get_sprite, source);
  for (const Entry& entry : entries) {
    if (entry.source.get() == source && rules[entry.rule].replacement
        && sprite == regions[rules[entry.rule].regions.front()].sprite.get()) return entry.source_sprite.get();
  }
  return sprite;
}
bool refresh_owner_source(void* owner, void* address, void* source, bool& matched_any) {
  if (!is_instance(source, api.image_class)) { fail("source-image-receiver"); return true; }
  if (!alive(source)) return true;
  void* sprite = visible_original(source);
  const int matched = match_address(address, sprite);
  matched_any |= matched >= 0;
  for (size_t j = entries.size(); j-- > 0;) {
    const Entry& entry = entries[j];
    if (entry.source.get() == source
        && (matched < 0 ? entry.owner.get() == owner
            : entry.owner.get() != owner || entry.rule != static_cast<size_t>(matched)
                || entry.source_sprite.get() != sprite || reassigned(entry))) {
      if (!dispose(entries[j])) return false;
      entries.erase(entries.begin() + j);
    }
  }
  if (matched < 0) return true;
  bool present = std::any_of(entries.begin(), entries.end(),
      [&](const Entry& entry) { return entry.source.get() == source; });
  if (!present && alive(sprite)) create_entry(owner, source, sprite, static_cast<size_t>(matched));
  return true;
}

void refresh(void* owner) {
  if (!owner || !owner_contract) return;
  Root address(owner_contract->address(owner_contract->user, owner));
  if (!address.get()) { remove_owner(owner); return; }
  Root images(owner_contract->images(owner_contract->user, owner));
  if (!images.get()) { remove_owner(owner); return; }
  bool matched_any = false;
  if (is_instance(images.get(), api.image_class)) {
    if (!refresh_owner_source(owner, address.get(), images.get(), matched_any)) return;
  } else {
    if (!is_instance(images.get(), api.array_class)) {
      remove_owner(owner);
      fail("source-image-type");
      return;
    }
    uintptr_t count = api.array_length(images.get());
    if (count > kMaxLiveImages) { remove_owner(owner); fail("source-image-array-limit"); return; }
    for (uintptr_t i = 0; i < count; ++i) {
      int32_t index = static_cast<int32_t>(i); bool ok = true; void* args[] = {&index};
      Root source(invoke(api.array_get, images.get(), args, ok));
      if (!ok || !source.get()) continue;
      if (!refresh_owner_source(owner, address.get(), source.get(), matched_any)) return;
    }
  }
  if (!matched_any) remove_owner(owner);
}
void refresh_image(void* source) {
  // Resource-address selection wins when both mechanisms observe one Image.
  for (const Entry& entry : entries) {
    if (entry.source.get() == source && entry.owner.get() != nullptr) return;
  }
  void* sprite = visible_original(source);
  int matched = match_sprite(sprite);
  bool present = false;
  for (size_t i = entries.size(); i-- > 0;) {
    Entry& entry = entries[i];
    if (entry.source.get() != source) continue;
    if (matched < 0 || entry.rule != static_cast<size_t>(matched) || entry.source_sprite.get() != sprite
        || reassigned(entry)) {
      if (!dispose(entry)) return;
      entries.erase(entries.begin() + i);
    } else present = true;
  }
  if (!present && matched >= 0) create_entry(nullptr, source, sprite, static_cast<size_t>(matched));
}

void queue(void* owner, bool remove) {
  if (!enabled.load(std::memory_order_acquire) || owner_process.load() != getpid() || !owner) return;
  std::lock_guard<std::recursive_mutex> lock(mutex);
  if (!enabled.load(std::memory_order_relaxed) || !owner_contract) return;
  for (Pending& item : pending) if (item.target.get() == owner && !item.sprite) { item.remove = remove; return; }
  bool tracked = std::any_of(entries.begin(), entries.end(), [&](const Entry& entry) { return entry.owner.get() == owner; });
  // 地址与图片数组只能在 Canvas 线程查询；这里只合并事件和保活持有者。
  if (!tracked && remove) return;
  if (pending.size() >= kMaxPendingImages) {
    fail("pending-owner-limit"); status = "failed"; enabled.store(false); cleanup_pending = true; return;
  }
  pending.push_back(Pending{Root(owner), remove, false});
}
void queue_sprite(void* source) {
  if (in_canvas || !source || !enabled.load(std::memory_order_acquire)
      || owner_process.load() != getpid()) return;
  std::lock_guard<std::recursive_mutex> lock(mutex);
  if (!enabled.load(std::memory_order_relaxed) || (!sprite_rule_count && !replacement_rule_count)
      || !api.assignable(api.image_class, api.object_class(source))) return;
  // Query names/texture and touch Unity objects only on the Canvas thread.
  // Owned children must never become inputs to this observer, including when a
  // parent GameObject is re-enabled by the game rather than by our own callback.
  for (const Entry& entry : entries) {
    for (const Root& label : entry.labels) if (label.get() == source) return;
    if (entry.source.get() == source && entry.owner.get()) { queue(entry.owner.get(), false); return; }
  }
  for (const Pending& item : pending) if (item.sprite && item.target.get() == source) return;
  if (pending.size() >= kMaxPendingImages) {
    fail("pending-image-limit"); status = "failed"; enabled.store(false); cleanup_pending = true; return;
  }
  pending.push_back(Pending{Root(source), false, true});
}

bool has_hooks() {
  return std::any_of(hooks.begin(), hooks.end(), [](void* hook) { return hook != nullptr; });
}
bool unhook_all() {
  bool removed = true;
  for (size_t i = hooks.size(); i-- > 0;) {
    // Keep Canvas alive to retry failed cleanup on the correct Unity thread.
    if (i == 0 && !removed) break;
    void*& hook = hooks[i];
    if (!hook) continue;
    if (shadowhook_unhook(hook) == 0) hook = nullptr;
    else removed = false;
  }
  if (!removed) { status = "failed"; fail("unhook-failed"); }
  return removed;
}
void cleanup() {
  pending.clear(); processing.clear();
  for (size_t i = entries.size(); i-- > 0;) {
    if (dispose(entries[i])) entries.erase(entries.begin() + i);
  }
  // A failed restoration still owns its cache entry; never free a bound texture.
  if (!entries.empty()) return;
  for (Region& region : regions) clear_cache(region);
  image_type_object.reset(); rect_type_object.reset(); layout_type_object.reset(); object_name.reset();
  if (!unhook_all()) return;
  cleanup_pending = false;
  if (std::strcmp(status, "failed") != 0) status = "stopped";
}
void image_enable_proxy(void* self, void* info) {
  SHADOWHOOK_STACK_SCOPE();
  SHADOWHOOK_CALL_PREV(image_enable_proxy, self, info);
  queue_sprite(self);
}
void sprite_setter_proxy(void* self, void* sprite, void* info) {
  SHADOWHOOK_STACK_SCOPE();
  SHADOWHOOK_CALL_PREV(sprite_setter_proxy, self, sprite, info);
  queue_sprite(self);
}
void override_setter_proxy(void* self, void* sprite, void* info) {
  SHADOWHOOK_STACK_SCOPE();
  SHADOWHOOK_CALL_PREV(override_setter_proxy, self, sprite, info);
  queue_sprite(self);
}
void canvas_proxy(void* info) {
  SHADOWHOOK_STACK_SCOPE();
  if (owner_process.load() == getpid() && !in_canvas) {
    in_canvas = true;
    {
      std::lock_guard<std::recursive_mutex> lock(mutex);
      if (cleanup_pending) cleanup();
      else if (enabled.load(std::memory_order_relaxed)) {
        processing.swap(pending);
        for (Pending& item : processing) {
          if (item.sprite) refresh_image(item.target.get());
          else if (item.remove) remove_owner(item.target.get());
          else refresh(item.target.get());
        }
        processing.clear();
        for (size_t i = entries.size(); i-- > 0;) {
          if (!update(entries[i]) && dispose(entries[i])) entries.erase(entries.begin() + i);
        }
      }
    }
    in_canvas = false;
  }
  SHADOWHOOK_CALL_PREV(canvas_proxy, info);
}
void throw_java(JNIEnv* env, const char* type, const char* message) {
  jclass klass = env->FindClass(type);
  if (klass) { env->ThrowNew(klass, message); env->DeleteLocalRef(klass); }
}
uint32_t be32(const uint8_t* bytes) {
  return static_cast<uint32_t>(bytes[0]) << 24 | static_cast<uint32_t>(bytes[1]) << 16
      | static_cast<uint32_t>(bytes[2]) << 8 | bytes[3];
}
template<typename Text>
bool valid_address(const Text& address) {
  if (address.empty() || address.size() > 512) return false;
  bool empty_segment = true, has_separator = false;
  for (auto ch : address) {
    if (ch == '/') {
      if (empty_segment) return false;
      empty_segment = true; has_separator = true;
    } else {
      if (!((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
          || (ch >= '0' && ch <= '9') || ch == '_' || ch == '-')) return false;
      empty_segment = false;
    }
  }
  return has_separator && !empty_segment;
}

// Borrow JNI character buffers during validation; copy selector names only once
// per configured image, not once for every region belonging to that image.
struct SelectorInput {
  JNIEnv* env;
  jstring strings[4]{};
  const jchar* chars[4]{};
  std::u16string_view fields[4];
  bool valid = false;
  SelectorInput(JNIEnv* env, jobjectArray row) : env(env) {
    if (!row || env->GetArrayLength(row) != 4) return;
    for (jsize i = 0; i < 4; ++i) {
      strings[i] = static_cast<jstring>(env->GetObjectArrayElement(row, i));
      if (!strings[i] || env->ExceptionCheck()) return;
      jsize length = env->GetStringLength(strings[i]);
      if (length > 512) return;
      chars[i] = env->GetStringChars(strings[i], nullptr);
      if (!chars[i]) return;
      fields[i] = std::u16string_view(reinterpret_cast<const char16_t*>(chars[i]), length);
    }
    valid = true;
  }
  ~SelectorInput() {
    for (size_t i = 0; i < 4; ++i) {
      if (chars[i]) env->ReleaseStringChars(strings[i], chars[i]);
      if (strings[i]) env->DeleteLocalRef(strings[i]);
    }
  }
};
} // namespace

namespace gtp_il2cpp_images {
void configure(JNIEnv* env, jobjectArray selectors, jobjectArray layouts, jobjectArray pngs) {
  std::lock_guard<std::recursive_mutex> lock(mutex);
  if (enabled.load() || cleanup_pending || has_hooks()) {
    throw_java(env, "java/lang/IllegalStateException", "image overlays are active or awaiting Canvas cleanup"); return;
  }
  if (!selectors || !layouts || !pngs) {
    throw_java(env, "java/lang/IllegalArgumentException", "all image arrays are required"); return;
  }
  jsize count = env->GetArrayLength(selectors);
  if (count > kMaxRegions || count != env->GetArrayLength(layouts) || count != env->GetArrayLength(pngs)) {
    throw_java(env, "java/lang/IllegalArgumentException", "image array lengths differ or exceed limit"); return;
  }
  std::vector<Rule> next_rules;
  std::vector<Region> next_regions;
  next_rules.reserve(std::min(static_cast<size_t>(count), kMaxImages));
  next_regions.reserve(count);
  size_t total = 0;
  for (jsize i = 0; i < count; ++i) {
    auto selector = static_cast<jobjectArray>(env->GetObjectArrayElement(selectors, i));
    auto layout = static_cast<jintArray>(env->GetObjectArrayElement(layouts, i));
    auto png = static_cast<jbyteArray>(env->GetObjectArrayElement(pngs, i));
    SelectorInput input(env, selector);
    jint values[7]{};
    bool sprite_selector = input.fields[0] == u"sprite";
    bool valid = input.valid && valid_address(input.fields[1]) && layout && png
        && env->GetArrayLength(layout) == 7;
    const auto valid_name = [](std::u16string_view value) {
      return !value.empty() && std::all_of(value.begin(), value.end(), [](char16_t ch) { return ch >= 32 && ch != 127; });
    };
    valid = valid && ((input.fields[0] == u"resource" && valid_name(input.fields[2]) && input.fields[3].empty())
        || (sprite_selector && valid_name(input.fields[2]) && valid_name(input.fields[3])));
    if (valid) env->GetIntArrayRegion(layout, 0, 7, values);
    jsize length = png ? env->GetArrayLength(png) : 0;
    const auto [sw, sh, x, y, w, h, mode] = std::array<jint, 7>{values[0], values[1], values[2], values[3], values[4], values[5], values[6]};
    valid = valid && sw > 0 && sh > 0 && sw <= 8192 && sh <= 8192
        && x >= 0 && y >= 0 && w > 0 && h > 0 && static_cast<int64_t>(x) + w <= sw
        && static_cast<int64_t>(y) + h <= sh && static_cast<int64_t>(w) * h <= 8388608
        && length >= 24 && length <= 8 * 1024 * 1024 && total + length <= 64U * 1024U * 1024U
        && (mode == 0 || mode == 1) && (mode == 0 || (x == 0 && y == 0 && w == sw && h == sh));
    Region region;
    if (valid) {
      region.x = x; region.y = y; region.w = w; region.h = h;
      region.png.resize(length);
      env->GetByteArrayRegion(png, 0, length, reinterpret_cast<jbyte*>(region.png.data()));
      const uint8_t* bytes = region.png.data();
      valid = be32(bytes) == 0x89504e47 && be32(bytes + 4) == 0x0d0a1a0a
          && be32(bytes + 8) == 13 && be32(bytes + 12) == 0x49484452
          && be32(bytes + 16) == static_cast<uint32_t>(w) && be32(bytes + 20) == static_cast<uint32_t>(h);
    }
    if (selector) env->DeleteLocalRef(selector);
    if (layout) env->DeleteLocalRef(layout);
    if (png) env->DeleteLocalRef(png);
    if (env->ExceptionCheck()) return;
    auto found = std::find_if(next_rules.begin(), next_rules.end(), [&](const Rule& rule) {
      return rule.id.size() == input.fields[1].size()
          && std::equal(rule.id.begin(), rule.id.end(), input.fields[1].begin());
    });
    if (found != next_rules.end()) {
      valid = valid && found->w == sw && found->h == sh && found->sprite_selector == sprite_selector
          && !found->replacement && mode == 0
          && (sprite_selector
              ? std::u16string_view(found->sprite_name) == input.fields[2] && std::u16string_view(found->texture_name) == input.fields[3]
              : std::u16string_view(found->resource_key) == input.fields[2]);
    }
    if (!valid || (found == next_rules.end() && next_rules.size() >= kMaxImages)) {
      throw_java(env, "java/lang/IllegalArgumentException", "invalid image selector, layout or PNG"); return;
    }
    if (found == next_rules.end()) {
      Rule rule;
      rule.id.assign(input.fields[1].begin(), input.fields[1].end());
      rule.sprite_selector = sprite_selector;
      rule.replacement = mode == 1;
      if (sprite_selector) { rule.sprite_name.assign(input.fields[2]); rule.texture_name.assign(input.fields[3]); }
      else rule.resource_key.assign(input.fields[2]);
      rule.w = sw; rule.h = sh;
      next_rules.push_back(std::move(rule)); found = next_rules.end() - 1;
    }
    found->regions.push_back(next_regions.size());
    next_regions.push_back(std::move(region)); total += length;
  }
  rules.swap(next_rules); regions.swap(next_regions);
  sprite_rule_count = static_cast<size_t>(std::count_if(rules.begin(), rules.end(), [](const Rule& rule) { return rule.sprite_selector; }));
  replacement_rule_count = static_cast<size_t>(std::count_if(rules.begin(), rules.end(), [](const Rule& rule) { return rule.replacement; }));
  replaced = restored = 0;
  applied = failures = mismatches = clock_value = 0; failure_stage[0] = '\0';
  status = regions.empty() ? "empty" : "configured";
}

bool prepare(void* handle, char* error, size_t capacity) {
  if (!error || capacity == 0) return false;
  error[0] = '\0';
  if (owner_process.load() != 0 && owner_process.load() != getpid()) {
    std::snprintf(error, capacity, "image-other-process"); return false;
  }
  std::lock_guard<std::recursive_mutex> lock(mutex);
  if (cleanup_pending || has_hooks() || enabled.load()) {
    std::snprintf(error, capacity, "image-active-or-cleanup-pending"); return false;
  }
  prepared = false;
  owner_contract = gtp_engine_modules::image_owner();
  if (!owner_contract) owner_contract = gtp_declarative_hooks::image_owner();
  if (!owner_contract && std::any_of(rules.begin(), rules.end(), [](const Rule& rule) {
        return !rule.sprite_selector;
      })) {
    status = "failed";
    std::snprintf(error, capacity, "image-owner-contract-missing");
    return false;
  }
  has_active_rules = sprite_rule_count != 0 || (owner_contract && !regions.empty());
  replacement_rule_count = static_cast<size_t>(std::count_if(rules.begin(), rules.end(),
      [](const Rule& rule) { return rule.replacement && (rule.sprite_selector || owner_contract); }));
  if (!has_active_rules) { status = "empty"; prepared = true; return true; }
  if (!handle || !resolve(handle, error, capacity)) { status = "failed"; return false; }
  owner_process.store(getpid(), std::memory_order_release);
  prepared = true;
  return true;
}
bool install(char* error, size_t capacity) {
  if (!error || capacity == 0) return false;
  error[0] = '\0';
  std::lock_guard<std::recursive_mutex> lock(mutex);
  if (!prepared || cleanup_pending || has_hooks() || enabled.load()) {
    std::snprintf(error, capacity, "image-not-prepared-or-active"); return false;
  }
  if (!has_active_rules) return true;
  const void* methods[] = {api.canvas, api.image_enable, api.set_sprite, api.set_override};
  void* proxies[] = {reinterpret_cast<void*>(canvas_proxy), reinterpret_cast<void*>(image_enable_proxy),
      reinterpret_cast<void*>(sprite_setter_proxy), reinterpret_cast<void*>(override_setter_proxy)};
  size_t hook_count = (sprite_rule_count || replacement_rule_count) ? hooks.size() : 1;
  for (size_t i = 0; i < hook_count; ++i) {
    for (size_t j = 0; j < i; ++j) {
      if (pointer(methods[i]) == pointer(methods[j])) {
        std::snprintf(error, capacity, "image-shared-method-pointer"); unhook_all(); status = "failed"; return false;
      }
    }
    hooks[i] = shadowhook_hook_func_addr(pointer(methods[i]), proxies[i], nullptr);
    if (!hooks[i]) {
      std::snprintf(error, capacity, "image-hook:%zu errno=%d", i, shadowhook_get_errno());
      unhook_all(); status = "failed"; return false;
    }
  }
  entries.reserve(kMaxLiveImages);
  pending.reserve(kMaxPendingImages); processing.reserve(kMaxPendingImages);
  status = "installed"; enabled.store(true, std::memory_order_release); return true;
}
void image_owner_event(void* owner, int removed) {
  queue(owner, removed != 0);
}
void uninstall() {
  if (owner_process.load() != 0 && owner_process.load() != getpid()) return;
  std::lock_guard<std::recursive_mutex> lock(mutex);
  enabled.store(false, std::memory_order_release);
  if (hooks[0]) {
    cleanup_pending = true;
    if (std::strcmp(status, "failed") != 0) status = "stopping";
  }
  else if (has_hooks()) unhook_all();
}
void state(char* output, size_t capacity) {
  if (!output || capacity == 0) return;
  std::lock_guard<std::recursive_mutex> lock(mutex);
  std::snprintf(output, capacity,
      "imageStatus=%s imageRules=%zu imageSpriteRules=%zu imageRegions=%zu imageApplied=%llu imageLive=%zu imageFailures=%llu imageMismatches=%llu imageCacheBytes=%zu imageCleanupPending=%d imageFailure=%s imageReplaced=%llu imageRestored=%llu",
      owner_process.load() != 0 && owner_process.load() != getpid() ? "other-process" : status,
      rules.size(), sprite_rule_count, regions.size(), static_cast<unsigned long long>(applied), entries.size(),
      static_cast<unsigned long long>(failures), static_cast<unsigned long long>(mismatches), cache_bytes,
      cleanup_pending ? 1 : 0, failure_stage[0] ? failure_stage : "none",
      static_cast<unsigned long long>(replaced), static_cast<unsigned long long>(restored));
}
} // namespace gtp_il2cpp_images
