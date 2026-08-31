#include "GtpIl2CppTextHook.h"

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>
#include <sys/syscall.h>
#include <unistd.h>

#include "shadowhook.h"

namespace {
using domain_get_assemblies_t = const void** (*)(const void*, size_t*);
using assembly_get_image_t = void* (*)(const void*);
using image_get_name_t = const char* (*)(const void*);
using class_from_name_t = void* (*)(const void*, const char*, const char*);
using class_get_method_from_name_t = const void* (*)(void*, const char*, int);
using class_get_methods_t = const void* (*)(void*, void**);
using method_get_name_t = const char* (*)(const void*);
using method_get_param_count_t = unsigned int (*)(const void*);
using method_get_param_t = const void* (*)(const void*, unsigned int);
using method_get_return_type_t = const void* (*)(const void*);
using type_get_name_t = char* (*)(const void*);
using il2cpp_free_t = void (*)(void*);
using runtime_invoke_t = void* (*)(const void*, void*, void**, void**);
using gchandle_t = void*;
using gchandle_new_t = gchandle_t (*)(void*, bool);
using gchandle_get_target_t = void* (*)(gchandle_t);
using gchandle_free_t = void (*)(gchandle_t);
using class_get_field_from_name_t = void* (*)(void*, const char*);
using field_get_value_t = void (*)(void*, void*, void*);
using string_length_t = int32_t (*)(const void*);
using string_chars_t = const uint16_t* (*)(const void*);
using string_new_utf16_t = void* (*)(const uint16_t*, int32_t);
using setter_t = void (*)(void*, void*, void*);
using on_enable_t = void (*)(void*, void*);
using generate_text_mesh_t = void (*)(void*, void*);

constexpr size_t kMaxRules = 128;
constexpr size_t kMaxText = 256;
constexpr size_t kMaxRuleId = 96;
constexpr size_t kMaxSeam = 24;
constexpr size_t kEventCount = 128;

struct Rule {
  std::u16string source;
  std::u16string target;
  std::string id;
};

struct Event {
  std::atomic<uint64_t> sequence{0};
  uint16_t source[kMaxText]{};
  uint16_t target[kMaxText]{};
  uint16_t source_length{0};
  uint16_t target_length{0};
  char rule_id[kMaxRuleId]{};
  char seam[kMaxSeam]{};
  pid_t tid{0};
  bool replaced{false};
};

std::vector<Rule> rules;
std::atomic<uint64_t> write_index{0};
std::atomic<uint64_t> read_index{0};
std::atomic<uint64_t> dropped{0};
std::atomic<unsigned long long> setter_calls{0};
std::atomic<unsigned long long> replacements{0};
std::atomic<unsigned long long> on_enable_calls{0};
std::atomic<unsigned long long> awake_calls{0};
std::atomic<unsigned long long> field_reads{0};
std::atomic<unsigned long long> render_setter_calls{0};
std::atomic<unsigned long long> generate_calls{0};
std::atomic<unsigned long long> font_init_calls{0};
std::atomic<unsigned long long> font_apply_calls{0};
std::atomic<unsigned long long> font_failures{0};
std::atomic<unsigned int> font_failure_stage{0};
std::atomic<unsigned int> font_state{0};
thread_local unsigned int depth = 0;
std::atomic_flag recording = ATOMIC_FLAG_INIT;
thread_local unsigned int translation_depth = 0;
Event events[kEventCount];

void* setter_hook_stub = nullptr;
void* on_enable_hook_stub = nullptr;
void* generate_hook_stubs[2]{};
size_t generate_hook_count = 0;
void* awake_hook_stubs[2]{};
size_t awake_hook_count = 0;
setter_t original_setter = nullptr;
const void* setter_method_info = nullptr;
on_enable_t original_on_enable = nullptr;
void* text_field = nullptr;
field_get_value_t field_get_value = nullptr;
string_length_t string_length = nullptr;
string_chars_t string_chars = nullptr;
string_new_utf16_t string_new_utf16 = nullptr;
runtime_invoke_t runtime_invoke = nullptr;
gchandle_new_t gchandle_new = nullptr;
gchandle_get_target_t gchandle_get_target = nullptr;
gchandle_free_t gchandle_free = nullptr;
const void* tmp_font_factory_method = nullptr;
const void* tmp_set_font_method = nullptr;
gchandle_t tmp_font_handle = nullptr;

const char* utf(JNIEnv* env, jstring value) {
  return value == nullptr ? nullptr : env->GetStringUTFChars(value, nullptr);
}

void release(JNIEnv* env, jstring value, const char* chars) {
  if (value != nullptr && chars != nullptr) env->ReleaseStringUTFChars(value, chars);
}

std::u16string read_utf16(JNIEnv* env, jstring value) {
  if (value == nullptr) return {};
  const jchar* chars = env->GetStringChars(value, nullptr);
  if (chars == nullptr) return {};
  jsize length = env->GetStringLength(value);
  std::u16string result(reinterpret_cast<const char16_t*>(chars), static_cast<size_t>(length));
  env->ReleaseStringChars(value, chars);
  return result;
}

bool copy_text(uint16_t* destination, uint16_t* length, const uint16_t* source, int32_t count) {
  if (destination == nullptr || length == nullptr || source == nullptr || count < 0) return false;
  size_t copied = static_cast<size_t>(count);
  if (copied >= kMaxText) copied = kMaxText - 1U;
  std::memcpy(destination, source, copied * sizeof(uint16_t));
  destination[copied] = 0;
  *length = static_cast<uint16_t>(copied);
  return true;
}

const Rule* find_rule(const uint16_t* source, int32_t length) {
  if (source == nullptr || length < 0) return nullptr;
  for (const Rule& rule : rules) {
    if (rule.source.size() == static_cast<size_t>(length)
        && std::memcmp(rule.source.data(), source, rule.source.size() * sizeof(uint16_t)) == 0) {
      return &rule;
    }
  }
  return nullptr;
}

void record_event(const uint16_t* source, int32_t source_length_value, const Rule* rule,
                  bool replaced, const char* seam) {
  if (recording.test_and_set(std::memory_order_acquire)) {
    dropped.fetch_add(1, std::memory_order_relaxed);
    return;
  }
  uint64_t write = write_index.load(std::memory_order_relaxed);
  uint64_t read = read_index.load(std::memory_order_acquire);
  if (write - read >= kEventCount) {
    dropped.fetch_add(1, std::memory_order_relaxed);
    recording.clear(std::memory_order_release);
    return;
  }
  Event& event = events[write % kEventCount];
  event.source_length = 0;
  event.target_length = 0;
  event.rule_id[0] = '\0';
  event.seam[0] = '\0';
  copy_text(event.source, &event.source_length, source, source_length_value);
  if (rule != nullptr) {
    copy_text(event.target, &event.target_length,
              reinterpret_cast<const uint16_t*>(rule->target.data()),
              static_cast<int32_t>(rule->target.size()));
    std::snprintf(event.rule_id, sizeof(event.rule_id), "%s", rule->id.c_str());
  } else {
    copy_text(event.target, &event.target_length, source, source_length_value);
  }
  if (seam != nullptr) std::snprintf(event.seam, sizeof(event.seam), "%s", seam);
  event.tid = static_cast<pid_t>(syscall(SYS_gettid));
  event.replaced = replaced;
  event.sequence.store(write + 1U, std::memory_order_release);
  write_index.store(write + 1U, std::memory_order_release);
  recording.clear(std::memory_order_release);
}

bool type_matches(const void* type, const char* expected,
                  type_get_name_t type_get_name, il2cpp_free_t free_value) {
  if (type == nullptr || expected == nullptr || type_get_name == nullptr || free_value == nullptr) {
    return false;
  }
  char* actual = type_get_name(type);
  bool matches = actual != nullptr && std::strcmp(actual, expected) == 0;
  if (actual != nullptr) free_value(actual);
  return matches;
}

const void* find_typed_method(void* klass, const char* name, const char* return_type,
                              const char* const* parameter_types, size_t parameter_count,
                              class_get_methods_t get_methods,
                              method_get_name_t get_name,
                              method_get_param_count_t get_parameter_count,
                              method_get_param_t get_parameter,
                              method_get_return_type_t get_return_type,
                              type_get_name_t get_type_name,
                              il2cpp_free_t free_value) {
  if (klass == nullptr || name == nullptr || return_type == nullptr || get_methods == nullptr
      || get_name == nullptr || get_parameter_count == nullptr || get_parameter == nullptr
      || get_return_type == nullptr) return nullptr;
  void* iterator = nullptr;
  const void* method = nullptr;
  while ((method = get_methods(klass, &iterator)) != nullptr) {
    const char* actual_name = get_name(method);
    if (actual_name == nullptr || std::strcmp(actual_name, name) != 0
        || get_parameter_count(method) != parameter_count
        || !type_matches(get_return_type(method), return_type, get_type_name, free_value)) {
      continue;
    }
    bool matches = true;
    for (size_t index = 0; index < parameter_count; ++index) {
      if (!type_matches(get_parameter(method, static_cast<unsigned int>(index)),
                        parameter_types[index], get_type_name, free_value)) {
        matches = false;
        break;
      }
    }
    if (matches) return method;
  }
  return nullptr;
}

void release_font_handles() {
  if (gchandle_free != nullptr && tmp_font_handle != nullptr) {
    gchandle_free(tmp_font_handle);
  }
  tmp_font_handle = nullptr;
  font_state.store(0, std::memory_order_release);
}

bool ensure_translation_font() {
  unsigned int current = font_state.load(std::memory_order_acquire);
  if (current == 2U) {
    return tmp_font_handle != nullptr && gchandle_get_target != nullptr
        && gchandle_get_target(tmp_font_handle) != nullptr;
  }
  if (current != 0U) return false;
  unsigned int expected = 0;
  if (!font_state.compare_exchange_strong(expected, 1U, std::memory_order_acq_rel)) {
    return expected == 2U;
  }
  font_init_calls.fetch_add(1, std::memory_order_relaxed);
  font_failure_stage.store(0, std::memory_order_release);
  bool ready = false;
  do {
    if (runtime_invoke == nullptr || gchandle_new == nullptr || gchandle_get_target == nullptr
        || tmp_font_factory_method == nullptr || string_new_utf16 == nullptr) {
      font_failure_stage.store(1, std::memory_order_release);
      break;
    }
    constexpr char16_t family[] = u"Noto Sans CJK SC";
    constexpr char16_t style[] = u"Regular";
    void* family_name = string_new_utf16(
        reinterpret_cast<const uint16_t*>(family),
        static_cast<int32_t>((sizeof(family) / sizeof(family[0])) - 1U));
    if (family_name == nullptr) {
      font_failure_stage.store(2, std::memory_order_release);
      break;
    }
    void* style_name = string_new_utf16(
        reinterpret_cast<const uint16_t*>(style),
        static_cast<int32_t>((sizeof(style) / sizeof(style[0])) - 1U));
    if (style_name == nullptr) {
      font_failure_stage.store(3, std::memory_order_release);
      break;
    }
    int32_t size = 64;
    void* font_arguments[3] = {family_name, style_name, &size};
    void* exception = nullptr;
    void* tmp_font = runtime_invoke(
        tmp_font_factory_method, nullptr, font_arguments, &exception);
    if (exception != nullptr) {
      font_failure_stage.store(4, std::memory_order_release);
      break;
    }
    if (tmp_font == nullptr) {
      font_failure_stage.store(5, std::memory_order_release);
      break;
    }
    tmp_font_handle = gchandle_new(tmp_font, false);
    if (tmp_font_handle == nullptr) {
      font_failure_stage.store(5, std::memory_order_release);
      break;
    }
    ready = gchandle_get_target(tmp_font_handle) != nullptr;
    if (!ready) font_failure_stage.store(6, std::memory_order_release);
  } while (false);
  if (!ready) {
    font_failures.fetch_add(1, std::memory_order_relaxed);
    release_font_handles();
    font_state.store(3U, std::memory_order_release);
    return false;
  }
  font_state.store(2U, std::memory_order_release);
  return true;
}

bool apply_translation_font(void* self) {
  if (self == nullptr || !ensure_translation_font() || runtime_invoke == nullptr
      || tmp_set_font_method == nullptr || gchandle_get_target == nullptr) return false;
  void* font = gchandle_get_target(tmp_font_handle);
  if (font == nullptr) return false;
  void* arguments[1] = {font};
  void* exception = nullptr;
  ++translation_depth;
  runtime_invoke(tmp_set_font_method, self, arguments, &exception);
  --translation_depth;
  if (exception != nullptr) {
    font_failure_stage.store(7, std::memory_order_release);
    font_failures.fetch_add(1, std::memory_order_relaxed);
    return false;
  }
  font_apply_calls.fetch_add(1, std::memory_order_relaxed);
  return true;
}

void setter_proxy(void* self, void* value, void* method_info) {
  SHADOWHOOK_STACK_SCOPE();
  ++depth;
  setter_calls.fetch_add(1, std::memory_order_relaxed);
  const Rule* rule = nullptr;
  void* replacement = nullptr;
  const uint16_t* source = nullptr;
  int32_t source_size = -1;
  if (value != nullptr && string_length != nullptr && string_chars != nullptr) {
    source_size = string_length(value);
    source = string_chars(value);
    rule = find_rule(source, source_size);
    if (rule != nullptr && string_new_utf16 != nullptr && translation_depth == 0U
        && apply_translation_font(self)) {
      replacement = string_new_utf16(
          reinterpret_cast<const uint16_t*>(rule->target.data()),
          static_cast<int32_t>(rule->target.size()));
      if (replacement != nullptr) replacements.fetch_add(1, std::memory_order_relaxed);
    }
    if (source != nullptr && source_size >= 0) {
      record_event(source, source_size, rule, replacement != nullptr, "set_text");
    }
  }
  void* effective_value = replacement == nullptr ? value : replacement;
  ++translation_depth;
  SHADOWHOOK_CALL_PREV(setter_proxy, self, effective_value, method_info);
  --translation_depth;
  --depth;
}

void observe_serialized_text(void* self, const char* seam) {
  if (self == nullptr || text_field == nullptr || field_get_value == nullptr
      || string_length == nullptr || string_chars == nullptr) return;
  field_reads.fetch_add(1, std::memory_order_relaxed);
  void* value = nullptr;
  field_get_value(self, text_field, &value);
  if (value == nullptr) return;
  int32_t source_size = string_length(value);
  const uint16_t* source = string_chars(value);
  if (source == nullptr || source_size < 0) return;
  record_event(source, source_size, find_rule(source, source_size), false, seam);
}

void process_render_text(void* self) {
  if (self == nullptr || text_field == nullptr || field_get_value == nullptr
      || string_length == nullptr || string_chars == nullptr || translation_depth != 0U) return;
  field_reads.fetch_add(1, std::memory_order_relaxed);
  void* value = nullptr;
  field_get_value(self, text_field, &value);
  if (value == nullptr) return;
  int32_t source_size = string_length(value);
  const uint16_t* source = string_chars(value);
  if (source == nullptr || source_size < 0) return;
  uint16_t original[kMaxText]{};
  uint16_t original_length = 0;
  copy_text(original, &original_length, source, source_size);
  const Rule* rule = find_rule(original, original_length);
  bool applied = false;
  if (rule != nullptr && apply_translation_font(self) && string_new_utf16 != nullptr
      && original_setter != nullptr && setter_method_info != nullptr) {
    void* replacement = string_new_utf16(
        reinterpret_cast<const uint16_t*>(rule->target.data()),
        static_cast<int32_t>(rule->target.size()));
    if (replacement != nullptr) {
      render_setter_calls.fetch_add(1, std::memory_order_relaxed);
      ++translation_depth;
      original_setter(self, replacement, const_cast<void*>(setter_method_info));
      --translation_depth;
      void* applied_value = nullptr;
      field_get_value(self, text_field, &applied_value);
      if (applied_value != nullptr) {
        int32_t applied_size = string_length(applied_value);
        const uint16_t* applied_chars = string_chars(applied_value);
        applied = applied_chars != nullptr
            && applied_size == static_cast<int32_t>(rule->target.size())
            && std::memcmp(applied_chars, rule->target.data(),
                           rule->target.size() * sizeof(uint16_t)) == 0;
      }
      if (applied) replacements.fetch_add(1, std::memory_order_relaxed);
    }
  }
  if (rule != nullptr) record_event(original, original_length, rule, applied, "GenerateTextMesh");
}

void generate_text_mesh_proxy(void* self, void* method_info) {
  SHADOWHOOK_STACK_SCOPE();
  ++depth;
  generate_calls.fetch_add(1, std::memory_order_relaxed);
  SHADOWHOOK_CALL_PREV(generate_text_mesh_proxy, self, method_info);
  process_render_text(self);
  --depth;
}

void on_enable_proxy(void* self, void* method_info) {
  SHADOWHOOK_STACK_SCOPE();
  ++depth;
  on_enable_calls.fetch_add(1, std::memory_order_relaxed);
  observe_serialized_text(self, "OnEnable");
  SHADOWHOOK_CALL_PREV(on_enable_proxy, self, method_info);
  --depth;
}

void awake_proxy(void* self, void* method_info) {
  SHADOWHOOK_STACK_SCOPE();
  ++depth;
  awake_calls.fetch_add(1, std::memory_order_relaxed);
  observe_serialized_text(self, "Awake");
  SHADOWHOOK_CALL_PREV(awake_proxy, self, method_info);
  --depth;
}

template <typename T>
T symbol(void* handle, const char* name) {
  return reinterpret_cast<T>(shadowhook_dlsym(handle, name));
}

void* find_image(void* handle, const char* image_name) {
  auto domain_get = symbol<domain_get_assemblies_t>(handle, "il2cpp_domain_get_assemblies");
  auto assembly_image = symbol<assembly_get_image_t>(handle, "il2cpp_assembly_get_image");
  auto image_name_get = symbol<image_get_name_t>(handle, "il2cpp_image_get_name");
  if (!domain_get || !assembly_image || !image_name_get) return nullptr;
  size_t count = 0;
  const void** assemblies = domain_get(nullptr, &count);
  if (assemblies == nullptr || count == 0) return nullptr;
  for (size_t index = 0; index < count; ++index) {
    void* candidate = assembly_image(assemblies[index]);
    const char* current_name = candidate == nullptr ? nullptr : image_name_get(candidate);
    if (current_name != nullptr && std::strcmp(current_name, image_name) == 0) return candidate;
  }
  return nullptr;
}

const void* method_pointer(const void* method) {
  return method == nullptr ? nullptr : *reinterpret_cast<const void* const*>(method);
}

struct ResolvedTarget {
  const void* setter_method_info{nullptr};
  const void* setter_pointer{nullptr};
  const void* on_enable_pointer{nullptr};
  const void* generate_text_pointer{nullptr};
  const void* generate_ugui_pointer{nullptr};
  const void* awake_text_pointer{nullptr};
  const void* awake_ugui_pointer{nullptr};
  void* field{nullptr};
  field_get_value_t get_field{nullptr};
  string_length_t get_length{nullptr};
  string_chars_t get_chars{nullptr};
  string_new_utf16_t new_string{nullptr};
  runtime_invoke_t invoke{nullptr};
  gchandle_new_t new_handle{nullptr};
  gchandle_get_target_t get_handle_target{nullptr};
  gchandle_free_t free_handle{nullptr};
  const void* tmp_font_factory{nullptr};
  const void* set_font{nullptr};
};

bool resolve_target(void* handle, const char* image_name, const char* namespace_name,
                    const char* class_name, const char* setter_name, int parameter_count,
                    ResolvedTarget* target) {
  if (handle == nullptr || image_name == nullptr || namespace_name == nullptr
      || class_name == nullptr || setter_name == nullptr || target == nullptr) return false;
  auto class_from = symbol<class_from_name_t>(handle, "il2cpp_class_from_name");
  auto method_from = symbol<class_get_method_from_name_t>(
      handle, "il2cpp_class_get_method_from_name");
  auto field_from = symbol<class_get_field_from_name_t>(
      handle, "il2cpp_class_get_field_from_name");
  auto get_methods = symbol<class_get_methods_t>(handle, "il2cpp_class_get_methods");
  auto get_method_name = symbol<method_get_name_t>(handle, "il2cpp_method_get_name");
  auto get_parameter_count = symbol<method_get_param_count_t>(
      handle, "il2cpp_method_get_param_count");
  auto get_parameter = symbol<method_get_param_t>(handle, "il2cpp_method_get_param");
  auto get_return_type = symbol<method_get_return_type_t>(
      handle, "il2cpp_method_get_return_type");
  auto get_type_name = symbol<type_get_name_t>(handle, "il2cpp_type_get_name");
  auto free_value = symbol<il2cpp_free_t>(handle, "il2cpp_free");
  target->get_field = symbol<field_get_value_t>(handle, "il2cpp_field_get_value");
  target->get_length = symbol<string_length_t>(handle, "il2cpp_string_length");
  target->get_chars = symbol<string_chars_t>(handle, "il2cpp_string_chars");
  target->new_string = symbol<string_new_utf16_t>(handle, "il2cpp_string_new_utf16");
  target->invoke = symbol<runtime_invoke_t>(handle, "il2cpp_runtime_invoke");
  target->new_handle = symbol<gchandle_new_t>(handle, "il2cpp_gchandle_new");
  target->get_handle_target = symbol<gchandle_get_target_t>(
      handle, "il2cpp_gchandle_get_target");
  target->free_handle = symbol<gchandle_free_t>(handle, "il2cpp_gchandle_free");
  if (!class_from || !method_from || !field_from || !get_methods || !get_method_name
      || !get_parameter_count || !get_parameter || !get_return_type || !get_type_name
      || !free_value || !target->get_field || !target->get_length || !target->get_chars
      || !target->new_string || !target->invoke || !target->new_handle
      || !target->get_handle_target || !target->free_handle) return false;
  void* image = find_image(handle, image_name);
  if (image == nullptr) return false;
  void* base = class_from(image, namespace_name, class_name);
  if (base == nullptr) return false;
  const void* setter = method_from(base, setter_name, parameter_count);
  const void* on_enable = method_from(base, "OnEnable", 0);
  target->field = field_from(base, "m_text");
  target->setter_method_info = setter;
  target->setter_pointer = method_pointer(setter);
  target->on_enable_pointer = method_pointer(on_enable);
  void* text = class_from(image, namespace_name, "TextMeshPro");
  void* ugui = class_from(image, namespace_name, "TextMeshProUGUI");
  target->generate_text_pointer =
      method_pointer(text == nullptr ? nullptr : method_from(text, "GenerateTextMesh", 0));
  target->generate_ugui_pointer =
      method_pointer(ugui == nullptr ? nullptr : method_from(ugui, "GenerateTextMesh", 0));
  target->awake_text_pointer =
      method_pointer(text == nullptr ? nullptr : method_from(text, "Awake", 0));
  target->awake_ugui_pointer =
      method_pointer(ugui == nullptr ? nullptr : method_from(ugui, "Awake", 0));
  void* tmp_font = class_from(image, namespace_name, "TMP_FontAsset");
  const char* tmp_font_parameters[3] = {
      "System.String", "System.String", "System.Int32"};
  const char* set_font_parameters[1] = {"TMPro.TMP_FontAsset"};
  target->tmp_font_factory = find_typed_method(
      tmp_font, "CreateFontAsset", "TMPro.TMP_FontAsset", tmp_font_parameters, 3,
      get_methods, get_method_name, get_parameter_count, get_parameter, get_return_type,
      get_type_name, free_value);
  target->set_font = find_typed_method(
      base, "set_font", "System.Void", set_font_parameters, 1,
      get_methods, get_method_name, get_parameter_count, get_parameter, get_return_type,
      get_type_name, free_value);
  return target->setter_pointer != nullptr && target->field != nullptr
      && target->tmp_font_factory != nullptr && target->set_font != nullptr;
}
void reset_counters() {
  setter_calls.store(0, std::memory_order_release);
  replacements.store(0, std::memory_order_release);
  on_enable_calls.store(0, std::memory_order_release);
  awake_calls.store(0, std::memory_order_release);
  field_reads.store(0, std::memory_order_release);
  render_setter_calls.store(0, std::memory_order_release);
  generate_calls.store(0, std::memory_order_release);
  font_init_calls.store(0, std::memory_order_release);
  font_apply_calls.store(0, std::memory_order_release);
  font_failures.store(0, std::memory_order_release);
  font_failure_stage.store(0, std::memory_order_release);
  font_state.store(0, std::memory_order_release);
  dropped.store(0, std::memory_order_release);
  write_index.store(0, std::memory_order_release);
  read_index.store(0, std::memory_order_release);
  recording.clear(std::memory_order_release);
}

void clear_resolved_api() {
  release_font_handles();
  text_field = nullptr;
  field_get_value = nullptr;
  string_length = nullptr;
  string_chars = nullptr;
  string_new_utf16 = nullptr;
  runtime_invoke = nullptr;
  gchandle_new = nullptr;
  gchandle_get_target = nullptr;
  gchandle_free = nullptr;
  tmp_font_factory_method = nullptr;
  tmp_set_font_method = nullptr;
  setter_method_info = nullptr;
}

void rollback_hooks() {
  if (on_enable_hook_stub != nullptr) shadowhook_unhook(on_enable_hook_stub);
  for (size_t i = 0; i < awake_hook_count; ++i) {
    if (awake_hook_stubs[i] != nullptr) shadowhook_unhook(awake_hook_stubs[i]);
    awake_hook_stubs[i] = nullptr;
  }
  for (size_t i = 0; i < generate_hook_count; ++i) {
    if (generate_hook_stubs[i] != nullptr) shadowhook_unhook(generate_hook_stubs[i]);
    generate_hook_stubs[i] = nullptr;
  }
  if (setter_hook_stub != nullptr) shadowhook_unhook(setter_hook_stub);
  on_enable_hook_stub = nullptr;
  setter_hook_stub = nullptr;
  awake_hook_count = 0;
  generate_hook_count = 0;
  original_on_enable = nullptr;
  original_setter = nullptr;
  clear_resolved_api();
}

void append_ascii(std::u16string* result, const char* value) {
  if (result == nullptr || value == nullptr) return;
  while (*value != '\0') result->push_back(static_cast<char16_t>(*value++));
}

}

namespace gtp_il2cpp_text {
void configure(JNIEnv* env, jobjectArray sources, jobjectArray targets, jobjectArray ids) {
  rules.clear();
  if (env == nullptr || sources == nullptr || targets == nullptr || ids == nullptr) return;
  jsize count = env->GetArrayLength(sources);
  if (count != env->GetArrayLength(targets) || count != env->GetArrayLength(ids)) return;
  if (count > static_cast<jsize>(kMaxRules)) count = static_cast<jsize>(kMaxRules);
  rules.reserve(static_cast<size_t>(count));
  for (jsize index = 0; index < count; ++index) {
    auto source = static_cast<jstring>(env->GetObjectArrayElement(sources, index));
    auto target = static_cast<jstring>(env->GetObjectArrayElement(targets, index));
    auto id = static_cast<jstring>(env->GetObjectArrayElement(ids, index));
    Rule rule;
    rule.source = read_utf16(env, source);
    rule.target = read_utf16(env, target);
    const char* id_chars = utf(env, id);
    if (id_chars != nullptr) rule.id.assign(id_chars);
    release(env, id, id_chars);
    if (!rule.source.empty() && !rule.target.empty()) rules.push_back(std::move(rule));
    env->DeleteLocalRef(source);
    env->DeleteLocalRef(target);
    env->DeleteLocalRef(id);
  }
}

jstring install(JNIEnv* env, jstring library_path, jstring image_name, jstring namespace_name,
                jstring class_name, jstring method_name, jint parameter_count) {
  const char* path = utf(env, library_path);
  const char* image = utf(env, image_name);
  const char* namespace_value = utf(env, namespace_name);
  const char* klass = utf(env, class_name);
  const char* method = utf(env, method_name);
  char result[512]{};
  void* handle = nullptr;

  if (setter_hook_stub != nullptr || on_enable_hook_stub != nullptr
      || awake_hook_count != 0 || generate_hook_count != 0) {
    std::snprintf(result, sizeof(result),
                  "status=installed reused=true field=m_text generateHooks=%zu awakeHooks=%zu rules=%zu",
                  generate_hook_count, awake_hook_count, rules.size());
  } else if (path == nullptr || image == nullptr || namespace_value == nullptr
             || klass == nullptr || method == nullptr || rules.empty()) {
    std::snprintf(result, sizeof(result), "status=invalid-input");
  } else {
    handle = shadowhook_dlopen(path);
    ResolvedTarget target;
    if (handle == nullptr
        || !resolve_target(handle, image, namespace_value, klass, method,
                           parameter_count, &target)) {
      std::snprintf(result, sizeof(result), "status=selector-field-resolve-failed");
    } else {
      field_get_value = target.get_field;
      string_length = target.get_length;
      string_chars = target.get_chars;
      string_new_utf16 = target.new_string;
      runtime_invoke = target.invoke;
      gchandle_new = target.new_handle;
      gchandle_get_target = target.get_handle_target;
      gchandle_free = target.free_handle;
      tmp_font_factory_method = target.tmp_font_factory;
      tmp_set_font_method = target.set_font;
      setter_method_info = target.setter_method_info;
      text_field = target.field;
      reset_counters();
      setter_hook_stub = shadowhook_hook_func_addr(
          const_cast<void*>(target.setter_pointer), reinterpret_cast<void*>(setter_proxy),
          reinterpret_cast<void**>(&original_setter));
      if (setter_hook_stub == nullptr || original_setter == nullptr) {
        std::snprintf(result, sizeof(result), "status=setter-hook-failed errno=%d error=%s",
                      shadowhook_get_errno(), shadowhook_to_errmsg(shadowhook_get_errno()));
        rollback_hooks();
      } else {
        if (target.on_enable_pointer != nullptr) {
          on_enable_hook_stub = shadowhook_hook_func_addr(
              const_cast<void*>(target.on_enable_pointer),
              reinterpret_cast<void*>(on_enable_proxy),
              reinterpret_cast<void**>(&original_on_enable));
        }
        const void* generate_pointers[2] = {
            target.generate_text_pointer, target.generate_ugui_pointer};
        for (size_t i = 0; i < 2; ++i) {
          if (generate_pointers[i] == nullptr) continue;
          bool duplicate = false;
          for (size_t j = 0; j < generate_hook_count; ++j) {
            if (generate_pointers[i] == generate_pointers[j]) duplicate = true;
          }
          if (duplicate || generate_hook_count >= 2) continue;
          void* stub = shadowhook_hook_func_addr(
              const_cast<void*>(generate_pointers[i]),
              reinterpret_cast<void*>(generate_text_mesh_proxy), nullptr);
          if (stub == nullptr) {
            std::snprintf(result, sizeof(result),
                          "status=generate-hook-failed errno=%d error=%s",
                          shadowhook_get_errno(), shadowhook_to_errmsg(shadowhook_get_errno()));
            rollback_hooks();
            break;
          }
          generate_hook_stubs[generate_hook_count++] = stub;
        }
        if (result[0] == '\0' && generate_hook_count == 0) {
          std::snprintf(result, sizeof(result), "status=generate-selector-missing");
          rollback_hooks();
        }
        if (result[0] == '\0') {
          const void* awake_pointers[2] = {
              target.awake_text_pointer, target.awake_ugui_pointer};
          for (size_t i = 0; i < 2; ++i) {
            if (awake_pointers[i] == nullptr) continue;
            bool duplicate = false;
            for (size_t j = 0; j < awake_hook_count; ++j) {
              if (awake_pointers[i] == awake_pointers[j]) duplicate = true;
            }
            if (duplicate || awake_hook_count >= 2) continue;
            void* stub = shadowhook_hook_func_addr(
                const_cast<void*>(awake_pointers[i]), reinterpret_cast<void*>(awake_proxy),
                nullptr);
            if (stub == nullptr) {
              std::snprintf(result, sizeof(result),
                            "status=awake-hook-failed errno=%d error=%s",
                            shadowhook_get_errno(), shadowhook_to_errmsg(shadowhook_get_errno()));
              rollback_hooks();
              break;
            }
            awake_hook_stubs[awake_hook_count++] = stub;
          }
        }
        if (result[0] == '\0') {
          if (awake_hook_count == 0) {
            std::snprintf(result, sizeof(result), "status=awake-selector-missing");
            rollback_hooks();
          } else {
            std::snprintf(result, sizeof(result),
                          "status=installed methodPointer=%p onEnablePointer=%p generateHooks=%zu awakeHooks=%zu field=m_text font=system-sans-serif rules=%zu",
                          target.setter_pointer, target.on_enable_pointer, generate_hook_count,
                          awake_hook_count, rules.size());
          }
        }
      }
    }
  }

  if (handle != nullptr) shadowhook_dlclose(handle);
  release(env, library_path, path);
  release(env, image_name, image);
  release(env, namespace_name, namespace_value);
  release(env, class_name, klass);
  release(env, method_name, method);
  return env->NewStringUTF(result);
}

jobjectArray drain(JNIEnv* env) {
  uint64_t read = read_index.load(std::memory_order_relaxed);
  uint64_t write = write_index.load(std::memory_order_acquire);
  size_t count = static_cast<size_t>(write - read);
  if (count > kEventCount) count = kEventCount;
  jclass string_class = env->FindClass("java/lang/String");
  if (string_class == nullptr) return nullptr;
  jobjectArray result = env->NewObjectArray(static_cast<jsize>(count), string_class, nullptr);
  env->DeleteLocalRef(string_class);
  if (result == nullptr) return nullptr;
  size_t output = 0;
  while (output < count) {
    Event& event = events[(read + output) % kEventCount];
    if (event.sequence.load(std::memory_order_acquire) != read + output + 1U) break;
    std::u16string encoded;
    append_ascii(&encoded, event.seam);
    if (event.rule_id[0] != '\0') {
      encoded.push_back(u':');
      append_ascii(&encoded, event.rule_id);
    }
    encoded.push_back(u'\t');
    encoded.push_back(event.replaced ? u'1' : u'0');
    encoded.push_back(u'\t');
    encoded.append(reinterpret_cast<const char16_t*>(event.source), event.source_length);
    encoded.push_back(u'\t');
    encoded.append(reinterpret_cast<const char16_t*>(event.target), event.target_length);
    encoded.push_back(u'\t');
    char tid[32];
    std::snprintf(tid, sizeof(tid), "%d", event.tid);
    append_ascii(&encoded, tid);
    jstring value = env->NewString(reinterpret_cast<const jchar*>(encoded.data()),
                                   static_cast<jsize>(encoded.size()));
    if (value == nullptr) break;
    env->SetObjectArrayElement(result, static_cast<jsize>(output), value);
    env->DeleteLocalRef(value);
    ++output;
  }
  read_index.store(read + output, std::memory_order_release);
  return result;
}

jstring state(JNIEnv* env) {
  char message[512];
  std::snprintf(message, sizeof(message),
                "status=%s calls=%llu replacements=%llu onEnableCalls=%llu awakeCalls=%llu fieldReads=%llu renderSetterCalls=%llu generateCalls=%llu fontState=%u fontFailureStage=%u fontInitCalls=%llu fontApplyCalls=%llu fontFailures=%llu dropped=%llu rules=%zu onEnableHook=%s generateHooks=%zu awakeHooks=%zu",
                setter_hook_stub == nullptr ? "disabled" : "installed",
                setter_calls.load(std::memory_order_acquire),
                replacements.load(std::memory_order_acquire),
                on_enable_calls.load(std::memory_order_acquire),
                awake_calls.load(std::memory_order_acquire),
                field_reads.load(std::memory_order_acquire),
                render_setter_calls.load(std::memory_order_acquire),
                generate_calls.load(std::memory_order_acquire),
                font_state.load(std::memory_order_acquire),
                font_failure_stage.load(std::memory_order_acquire),
                font_init_calls.load(std::memory_order_acquire),
                font_apply_calls.load(std::memory_order_acquire),
                font_failures.load(std::memory_order_acquire),
                dropped.load(std::memory_order_acquire), rules.size(),
                on_enable_hook_stub == nullptr ? "disabled" : "installed",
                generate_hook_count, awake_hook_count);
  return env->NewStringUTF(message);
}

void uninstall() {
  rollback_hooks();
  rules.clear();
  reset_counters();
  depth = 0;
  translation_depth = 0;
}
}
