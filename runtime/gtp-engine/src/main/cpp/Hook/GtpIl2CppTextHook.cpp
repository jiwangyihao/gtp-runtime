#include "GtpIl2CppTextHook.h"
#include "GtpIl2CppImageOverlay.h"
#include "GtpIl2CppMetadata.h"
#include "GtpEngineModuleApi.h"
#include "GtpDeclarativeHooks.h"
#include "GtpTextAssetTables.h"
#include "GtpCallbackGate.h"
#include "GtpIl2CppInitObserver.h"
#include "GtpLibraryIdentity.h"

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <climits>
#include <cstdio>
#include <memory>
#include <mutex>
#include <cstring>
#include <string>
#include <string_view>
#include <vector>
#include <sys/syscall.h>
#include <unistd.h>

#include "shadowhook.h"

namespace {
using domain_get_assemblies_t = const void** (*)(const void*, size_t*);
using assembly_get_image_t = void* (*)(const void*);
using image_get_name_t = const char* (*)(const void*);
using class_from_name_t = void* (*)(const void*, const char*, const char*);
using object_get_class_t = void* (*)(void*);
using runtime_invoke_t = void* (*)(const void*, void*, void**, void**);
using gchandle_t = void*;
using gchandle_new_t = gchandle_t (*)(void*, bool);
using gchandle_get_target_t = void* (*)(gchandle_t);
using gchandle_free_t = void (*)(gchandle_t);
using field_get_value_t = void (*)(void*, void*, void*);
using string_length_t = int32_t (*)(const void*);
using string_chars_t = const uint16_t* (*)(const void*);
using string_new_utf16_t = void* (*)(const uint16_t*, int32_t);
using class_get_type_t = const void* (*)(void*);
using type_get_object_t = void* (*)(const void*);
using class_is_assignable_from_t = bool (*)(void*, void*);
using setter_t = void (*)(void*, void*, void*);
using on_enable_t = void (*)(void*, void*);

constexpr size_t kMaxText = 256;
constexpr size_t kMaxRuleId = 96;
constexpr size_t kMaxSeam = 24;
constexpr size_t kEventCount = 128;
constexpr size_t kFormatOverloadCount = 10;

struct Rule {
  std::u16string source;
  std::u16string target;
  std::string id;
};

struct ContextRule {
  Rule rule;
  std::string assembly, namespace_name, class_name;
  void* klass{nullptr};
  gchandle_t type_handle{nullptr};
};

struct FormatRule {
  const Rule* rule{nullptr};
  std::atomic<gchandle_t> translated{nullptr};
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
std::mutex control_mutex;
gtp_hooks::CallbackGate callback_gate;
gtp_library::Identity installed_identity;
gtp_text_assets::Catalog asset_tables;
std::mutex asset_mutex;
bool asset_service_enabled = false;
std::vector<ContextRule> context_rules;
std::mutex context_mutex;
class_get_type_t context_class_type = nullptr;
type_get_object_t context_type_object = nullptr;
const void* context_parent_method = nullptr;
std::atomic<unsigned long long> context_matches{0};
std::atomic<unsigned long long> context_misses{0};
std::atomic<unsigned long long> context_failures{0};
std::atomic<unsigned long long> asset_calls{0};
std::atomic<unsigned long long> asset_replacements{0};
std::atomic<unsigned long long> asset_row_cells{0};
std::atomic<unsigned long long> asset_entry_cells{0};
std::atomic<unsigned long long> asset_term_cells{0};
std::atomic<unsigned long long> asset_kept_cells{0};
std::unique_ptr<FormatRule[]> format_rules;
size_t format_rule_count = 0;
std::mutex format_cache_mutex;
std::atomic<unsigned long long> format_replacements{0};
void* format_hook_stubs[kFormatOverloadCount]{};
size_t format_hook_count = 0;
std::atomic<unsigned int> fallback_state{0};
std::atomic<uint64_t> write_index{0};
std::atomic<uint64_t> read_index{0};
std::atomic<uint64_t> dropped{0};
std::atomic<unsigned long long> setter_calls{0};
std::atomic<unsigned long long> replacements{0};
std::atomic<unsigned long long> on_enable_calls{0};
std::atomic<unsigned long long> awake_calls{0};
std::atomic<unsigned long long> field_reads{0};
std::atomic<unsigned long long> render_setter_calls{0};
std::atomic<unsigned long long> parse_calls{0};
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
void* parse_hook_stub = nullptr;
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
const void* tmp_fallbacks_method = nullptr;
object_get_class_t object_get_class = nullptr;
class_is_assignable_from_t text_is_assignable_from = nullptr;
void* tmp_text_class = nullptr;
const void* tmp_add_fallback_method = nullptr;
void* tmp_fallback_list_class = nullptr;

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

const Rule* find_rule_in(const std::vector<Rule>& dictionary,
                         const uint16_t* source, int32_t length) {
  if (source == nullptr || length < 0) return nullptr;
  const std::u16string_view key(reinterpret_cast<const char16_t*>(source),
                                static_cast<size_t>(length));
  const auto found = std::lower_bound(dictionary.begin(), dictionary.end(), key,
      [](const Rule& rule, std::u16string_view value) {
        return std::u16string_view(rule.source) < value;
      });
  return found != dictionary.end() && std::u16string_view(found->source) == key
      ? &*found : nullptr;
}

const Rule* find_rule(const uint16_t* source, int32_t length) {
  return find_rule_in(rules, source, length);
}

void record_event(const uint16_t* source, int32_t source_length_value, const Rule* rule,
                  bool replaced, const char* seam, std::u16string_view rendered_target = {}) {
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
  if (rule != nullptr || !rendered_target.empty()) {
    const std::u16string_view target = rendered_target.empty()
        ? std::u16string_view(rule->target) : rendered_target;
    copy_text(event.target, &event.target_length,
              reinterpret_cast<const uint16_t*>(target.data()), static_cast<int32_t>(target.size()));
    if (rule != nullptr) std::snprintf(event.rule_id, sizeof(event.rule_id), "%s", rule->id.c_str());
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


bool is_format_rule(const Rule& rule) {
  return rule.source != rule.target && (rule.source.find(u'{') != std::u16string::npos
      || (rule.source.find(u"yyyy") != std::u16string::npos
          && rule.source.find(u"MM") != std::u16string::npos
          && rule.source.find(u"dd") != std::u16string::npos));
}

void prepare_format_rules() {
  format_rule_count = static_cast<size_t>(std::count_if(rules.begin(), rules.end(), is_format_rule));
  if (format_rule_count == 0) return;
  format_rules = std::make_unique<FormatRule[]>(format_rule_count);
  size_t index = 0;
  for (const Rule& rule : rules) {
    if (is_format_rule(rule)) format_rules[index++].rule = &rule;
  }
}

void clear_format_rules() {
  for (size_t index = 0; index < format_rule_count; ++index) {
    gchandle_t handle = format_rules[index].translated.load(std::memory_order_acquire);
    if (handle != nullptr && gchandle_free != nullptr) gchandle_free(handle);
  }
  format_rules.reset();
  format_rule_count = 0;
}

// Translate the exact composite template before .NET inserts values. Arguments,
// providers, alignment, numeric formats and exceptions remain the game's own.
void* translate_format(void* format, const char* seam = "String.Format") {
  gtp_hooks::CallbackGate::Scope scope(callback_gate);
  if (!scope) return format;
  if (format == nullptr || format_rule_count == 0 || translation_depth != 0U) return format;
  const int32_t length = string_length(format);
  const uint16_t* chars = string_chars(format);
  if (chars == nullptr || length < 0) return format;
  const std::u16string_view key(reinterpret_cast<const char16_t*>(chars),
                                static_cast<size_t>(length));
  FormatRule* end = format_rules.get() + format_rule_count;
  FormatRule* found = std::lower_bound(format_rules.get(), end, key,
      [](const FormatRule& item, std::u16string_view value) {
        return std::u16string_view(item.rule->source) < value;
      });
  if (found == end || std::u16string_view(found->rule->source) != key) return format;
  struct TranslationScope {
    TranslationScope() { ++translation_depth; }
    ~TranslationScope() { --translation_depth; }
  } translation_scope;
  gchandle_t handle = found->translated.load(std::memory_order_acquire);
  if (handle == nullptr) {
    // Allocate each translated template once, on an already attached game thread.
    std::lock_guard<std::mutex> lock(format_cache_mutex);
    handle = found->translated.load(std::memory_order_relaxed);
    if (handle == nullptr) {
      void* translated = string_new_utf16(
          reinterpret_cast<const uint16_t*>(found->rule->target.data()),
          static_cast<int32_t>(found->rule->target.size()));
      if (translated != nullptr) handle = gchandle_new(translated, false);
      if (handle != nullptr) found->translated.store(handle, std::memory_order_release);
    }
  }
  void* translated = handle == nullptr ? nullptr : gchandle_get_target(handle);
  if (translated == nullptr) return format;
  format_replacements.fetch_add(1, std::memory_order_relaxed);
  record_event(string_chars(format), length, found->rule, true, seam);
  return translated;
}

void* format_one_proxy(void* format, void* arg, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  return SHADOWHOOK_CALL_PREV(format_one_proxy, translate_format(format), arg, method);
}

void* format_two_proxy(void* format, void* first, void* second, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  return SHADOWHOOK_CALL_PREV(format_two_proxy, translate_format(format), first, second, method);
}

void* format_three_proxy(void* format, void* first, void* second, void* third, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  return SHADOWHOOK_CALL_PREV(format_three_proxy, translate_format(format), first, second, third, method);
}

void* format_provider_one_proxy(void* provider, void* format, void* arg, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  return SHADOWHOOK_CALL_PREV(format_provider_one_proxy, provider, translate_format(format), arg, method);
}

void* format_provider_two_proxy(void* provider, void* format, void* first, void* second, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  return SHADOWHOOK_CALL_PREV(format_provider_two_proxy, provider, translate_format(format), first, second, method);
}

void* format_provider_three_proxy(void* provider, void* format, void* first, void* second,
                                  void* third, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  return SHADOWHOOK_CALL_PREV(format_provider_three_proxy, provider, translate_format(format), first, second, third, method);
}

void* date_format_proxy(void* self, void* format, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  return SHADOWHOOK_CALL_PREV(date_format_proxy, self,
      translate_format(format, "DateTime.ToString"), method);
}

void* date_format_provider_proxy(void* self, void* format, void* provider, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  return SHADOWHOOK_CALL_PREV(date_format_provider_proxy, self,
      translate_format(format, "DateTime.ToString"), provider, method);
}

struct FormatHookSpec {
  const char* parameters[5];
  size_t count;
  void* proxy;
};

const FormatHookSpec kFormatHooks[kFormatOverloadCount] = {
    {{"System.String", "System.Object"}, 2, reinterpret_cast<void*>(format_one_proxy)},
    {{"System.String", "System.Object", "System.Object"}, 3, reinterpret_cast<void*>(format_two_proxy)},
    {{"System.String", "System.Object", "System.Object", "System.Object"}, 4, reinterpret_cast<void*>(format_three_proxy)},
    {{"System.String", "System.Object[]"}, 2, reinterpret_cast<void*>(format_one_proxy)},
    {{"System.IFormatProvider", "System.String", "System.Object"}, 3, reinterpret_cast<void*>(format_provider_one_proxy)},
    {{"System.IFormatProvider", "System.String", "System.Object", "System.Object"}, 4, reinterpret_cast<void*>(format_provider_two_proxy)},
    {{"System.IFormatProvider", "System.String", "System.Object", "System.Object", "System.Object"}, 5, reinterpret_cast<void*>(format_provider_three_proxy)},
    {{"System.IFormatProvider", "System.String", "System.Object[]"}, 3, reinterpret_cast<void*>(format_provider_one_proxy)},
    {{"System.String"}, 1, reinterpret_cast<void*>(date_format_proxy)},
    {{"System.String", "System.IFormatProvider"}, 2, reinterpret_cast<void*>(date_format_provider_proxy)},
};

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

// Run before TMP chooses glyphs/materials. Keep the game's primary font and
// styling; only missing glyphs use the system CJK font.
void prepare_fallback_font() {
  if (translation_depth != 0U || fallback_state.load(std::memory_order_acquire) != 0U) return;
  unsigned int expected = 0;
  if (!fallback_state.compare_exchange_strong(expected, 1U, std::memory_order_acq_rel)) return;
  ++translation_depth;
  bool ready = false;
  if (ensure_translation_font() && tmp_fallbacks_method != nullptr
      && tmp_add_fallback_method != nullptr && tmp_fallback_list_class != nullptr
      && object_get_class != nullptr && text_is_assignable_from != nullptr) {
    void* exception = nullptr;
    void* list = runtime_invoke(tmp_fallbacks_method, nullptr, nullptr, &exception);
    if (exception == nullptr && list != nullptr
        && text_is_assignable_from(tmp_fallback_list_class, object_get_class(list))) {
      void* font = gchandle_get_target(tmp_font_handle);
      if (font != nullptr) {
        void* arguments[1] = {font};
        runtime_invoke(tmp_add_fallback_method, list, arguments, &exception);
        ready = exception == nullptr;
      }
    }
  }
  --translation_depth;
  fallback_state.store(ready ? 2U : 3U, std::memory_order_release);
  if (!ready) font_failures.fetch_add(1, std::memory_order_relaxed);
}

void* translate_table_impl(void* original) {
  gtp_hooks::CallbackGate::Scope activity(callback_gate);
  if (!activity) return original;
  if (translation_depth != 0U) return original;
  std::lock_guard<std::mutex> lock(asset_mutex);
  if (!asset_service_enabled) return original;
  struct Scope {
    Scope() { ++translation_depth; }
    ~Scope() { --translation_depth; }
  } scope;
  asset_calls.fetch_add(1, std::memory_order_relaxed);
  if (original == nullptr || string_length == nullptr || string_chars == nullptr
      || string_new_utf16 == nullptr) return original;
  const int32_t length = string_length(original);
  const uint16_t* source = string_chars(original);
  if (source == nullptr || length < 0) return original;
  std::u16string output;
  gtp_text_assets::Counts counts;
  const std::string* table = asset_tables.translate(
      std::u16string_view(reinterpret_cast<const char16_t*>(source), static_cast<size_t>(length)),
      output, counts);
  if (table == nullptr) return original;
  asset_row_cells.fetch_add(counts.row_cells, std::memory_order_relaxed);
  asset_entry_cells.fetch_add(counts.entry_cells, std::memory_order_relaxed);
  asset_term_cells.fetch_add(counts.term_cells, std::memory_order_relaxed);
  asset_kept_cells.fetch_add(counts.kept_cells, std::memory_order_relaxed);
  if (!counts.changed) return original;
  void* translated = string_new_utf16(reinterpret_cast<const uint16_t*>(output.data()),
                                     static_cast<int32_t>(output.size()));
  if (translated == nullptr) return original;
  asset_replacements.fetch_add(1, std::memory_order_relaxed);
  Rule event;
  event.id = *table + ":row=" + std::to_string(counts.row_cells)
      + ":entry=" + std::to_string(counts.entry_cells) + ":term=" + std::to_string(counts.term_cells)
      + ":keep=" + std::to_string(counts.kept_cells);
  record_event(source, length, &event, true, "TranslateTable", output);
  return translated;
}

void setter_proxy(void* self, void* value, void* method_info) {
  SHADOWHOOK_STACK_SCOPE();
  ++depth;
  void* effective_value = value;
  {
    gtp_hooks::CallbackGate::Scope activity(callback_gate);
    if (activity) {
      setter_calls.fetch_add(1, std::memory_order_relaxed);
      const Rule* rule = nullptr;
      void* replacement = nullptr;
      if (value != nullptr && string_length != nullptr && string_chars != nullptr) {
        const int32_t source_size = string_length(value);
        const uint16_t* source = string_chars(value);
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
      if (replacement != nullptr) effective_value = replacement;
    }
  }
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

const Rule* find_render_rule(void* self, const uint16_t* source, int32_t length,
                             bool context_only) {
  if (self == nullptr || source == nullptr || length < 0 || context_rules.empty()) {
    return context_only ? nullptr : find_rule(source, length);
  }
  const std::u16string_view text(reinterpret_cast<const char16_t*>(source),
                                 static_cast<size_t>(length));
  // 组合器生成的查词键不是完整标签，不在这里按祖先组件解释。
  if (!context_only
      && (gtp_engine_modules::is_composition_key(source, static_cast<size_t>(length))
          || gtp_declarative_hooks::is_composition_key(source, static_cast<size_t>(length)))) {
    return find_rule(source, length);
  }
  auto first = std::lower_bound(context_rules.begin(), context_rules.end(), text,
      [](const ContextRule& candidate, std::u16string_view value) {
        return std::u16string_view(candidate.rule.source) < value;
      });
  if (first == context_rules.end() || std::u16string_view(first->rule.source) != text) {
    return context_only ? nullptr : find_rule(source, length);
  }
  // ParseInputText runs before Unity's layout/mesh work. Do not query scene
  // components from arbitrary set_text callers or while the hierarchy is absent.
  std::lock_guard<std::mutex> lock(context_mutex);
  if (!context_class_type || !context_type_object || !context_parent_method
      || !runtime_invoke || !gchandle_new || !gchandle_get_target) return nullptr;
  const Rule* selected = nullptr;
  for (auto iterator = first; iterator != context_rules.end()
       && std::u16string_view(iterator->rule.source) == text; ++iterator) {
    ContextRule& candidate = *iterator;
    if (candidate.type_handle == nullptr) {
      void* type = context_type_object(context_class_type(candidate.klass));
      if (type != nullptr) candidate.type_handle = gchandle_new(type, false);
    }
    void* type = candidate.type_handle == nullptr ? nullptr
        : gchandle_get_target(candidate.type_handle);
    if (type == nullptr) { context_failures.fetch_add(1); return nullptr; }
    bool include_inactive = true;
    void* arguments[] = {type, &include_inactive};
    void* exception = nullptr;
    void* component = runtime_invoke(context_parent_method, self, arguments, &exception);
    if (exception != nullptr) {
      if (context_failures.fetch_add(1) < 8) record_event(source, length, nullptr, false, "ContextError");
      return nullptr;
    }
    if (component == nullptr) continue;
    if (selected != nullptr && selected->target != candidate.rule.target) {
      if (context_failures.fetch_add(1) < 8) record_event(source, length, nullptr, false, "ContextConflict");
      return nullptr;
    }
    selected = &candidate.rule;
  }
  if (selected != nullptr) context_matches.fetch_add(1, std::memory_order_relaxed);
  else if (context_misses.fetch_add(1) < 8) record_event(source, length, nullptr, false, "ContextMiss");
  return selected;
}

void release_context_handles() {
  std::lock_guard<std::mutex> lock(context_mutex);
  for (ContextRule& candidate : context_rules) {
    if (candidate.type_handle != nullptr && gchandle_free != nullptr) gchandle_free(candidate.type_handle);
    candidate.type_handle = nullptr;
    candidate.klass = nullptr;
  }
  context_class_type = nullptr;
  context_type_object = nullptr;
  context_parent_method = nullptr;
}

struct ComposeContext {
  void* self;
  const Rule* first_match = nullptr;
};

gtp_u16_view composition_lookup(void* opaque, const uint16_t* text, size_t size) {
  if (!text || size > INT32_MAX) return {};
  auto& context = *static_cast<ComposeContext*>(opaque);
  const Rule* match = find_render_rule(context.self, text, static_cast<int32_t>(size), true);
  if (!match) return {};
  if (!context.first_match) context.first_match = match;
  return {reinterpret_cast<const uint16_t*>(match->target.data()), match->target.size()};
}

void prepare_parsed_text(void* self) {
  if (self == nullptr || text_field == nullptr || field_get_value == nullptr
      || string_length == nullptr || string_chars == nullptr || translation_depth != 0U) return;
  field_reads.fetch_add(1, std::memory_order_relaxed);
  void* value = nullptr;
  field_get_value(self, text_field, &value);
  if (value == nullptr) return;
  int32_t source_size = string_length(value);
  const uint16_t* source = string_chars(value);
  if (source == nullptr || source_size < 0) return;
  const Rule* rule = find_render_rule(self, source, source_size, false);
  std::u16string_view target;
  char16_t composed[kMaxText];
  if (rule != nullptr) {
    target = rule->target;
  } else {
    ComposeContext context{self};
    size_t size = gtp_engine_modules::compose(source, static_cast<size_t>(source_size),
        composition_lookup, &context, reinterpret_cast<uint16_t*>(composed), kMaxText);
    if (size == 0) {
      size = gtp_declarative_hooks::compose(source, static_cast<size_t>(source_size),
          composition_lookup, &context, reinterpret_cast<uint16_t*>(composed), kMaxText);
    }
    if (size == 0) return;
    rule = context.first_match;
    target = std::u16string_view(composed, size);
  }
  uint16_t original[kMaxText]{};
  uint16_t original_length = 0;
  copy_text(original, &original_length, source, source_size);
  bool applied = false;
  // ParseInputText is already inside TMP's mesh preparation. Switching the
  // primary font here can leave material/atlas references from the old font.
  // Prefer the installed CJK fallback while preserving the game's font/style.
  if (!target.empty() && (fallback_state.load(std::memory_order_acquire) == 2U
          || apply_translation_font(self)) && string_new_utf16 != nullptr
      && original_setter != nullptr && setter_method_info != nullptr) {
    void* replacement = string_new_utf16(
        reinterpret_cast<const uint16_t*>(target.data()), static_cast<int32_t>(target.size()));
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
            && applied_size == static_cast<int32_t>(target.size())
            && std::memcmp(applied_chars, target.data(), target.size() * sizeof(uint16_t)) == 0;
      }
      if (applied) replacements.fetch_add(1, std::memory_order_relaxed);
    }
  }
  record_event(original, original_length, rule, applied, "ParseInputText", target);
}

void parse_input_text_proxy(void* self, void* method_info) {
  SHADOWHOOK_STACK_SCOPE();
  ++depth;
  {
    gtp_hooks::CallbackGate::Scope activity(callback_gate);
    if (activity) {
      parse_calls.fetch_add(1, std::memory_order_relaxed);
      // Prepare before TMP builds character, material and layout caches.
      prepare_fallback_font();
      prepare_parsed_text(self);
    }
  }
  SHADOWHOOK_CALL_PREV(parse_input_text_proxy, self, method_info);
  --depth;
}

void on_enable_proxy(void* self, void* method_info) {
  SHADOWHOOK_STACK_SCOPE();
  ++depth;
  {
    gtp_hooks::CallbackGate::Scope activity(callback_gate);
    // MaskableGraphic.OnEnable also serves Images; only TMP owns m_text.
    if (activity && self != nullptr && object_get_class != nullptr && text_is_assignable_from != nullptr
        && tmp_text_class != nullptr && text_is_assignable_from(tmp_text_class, object_get_class(self))) {
      on_enable_calls.fetch_add(1, std::memory_order_relaxed);
      observe_serialized_text(self, "OnEnable");
    }
  }
  SHADOWHOOK_CALL_PREV(on_enable_proxy, self, method_info);
  --depth;
}

void awake_proxy(void* self, void* method_info) {
  SHADOWHOOK_STACK_SCOPE();
  ++depth;
  {
    gtp_hooks::CallbackGate::Scope activity(callback_gate);
    if (activity) {
      awake_calls.fetch_add(1, std::memory_order_relaxed);
      observe_serialized_text(self, "Awake");
    }
  }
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
  void* found = nullptr;
  for (size_t index = 0; index < count; ++index) {
    void* candidate = assembly_image(assemblies[index]);
    const char* current_name = candidate == nullptr ? nullptr : image_name_get(candidate);
    if (current_name == nullptr || std::strcmp(current_name, image_name) != 0) continue;
    if (found != nullptr) return nullptr;
    found = candidate;
  }
  return found;
}

using gtp_il2cpp_metadata::method_pointer;

struct ResolvedTarget {
  const void* setter_method_info{nullptr};
  const void* setter_pointer{nullptr};
  const void* on_enable_pointer{nullptr};
  const void* parse_pointer{nullptr};
  const void* awake_text_pointer{nullptr};
  const void* awake_ugui_pointer{nullptr};
  const void* format_pointers[kFormatOverloadCount]{};
  const void* get_fallbacks{nullptr};
  object_get_class_t get_object_class{nullptr};
  class_is_assignable_from_t is_assignable_from{nullptr};
  void* text_class{nullptr};
  const void* add_fallback{nullptr};
  void* fallback_list_class{nullptr};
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
  class_get_type_t context_class_type{nullptr};
  type_get_object_t context_type_object{nullptr};
  const void* context_parent{nullptr};
};

bool resolve_target(void* handle, const char* image_name, const char* namespace_name,
                    const char* class_name, const char* setter_name, int parameter_count,
                    ResolvedTarget* target) {
  if (handle == nullptr || image_name == nullptr || namespace_name == nullptr
      || class_name == nullptr || setter_name == nullptr || target == nullptr
      || std::strcmp(image_name, "Unity.TextMeshPro.dll") != 0
      || std::strcmp(namespace_name, "TMPro") != 0 || std::strcmp(class_name, "TMP_Text") != 0
      || std::strcmp(setter_name, "set_text") != 0 || parameter_count != 1) return false;
  gtp_il2cpp_metadata::Api metadata;
  if (!metadata.load(handle)) return false;
  auto class_from = symbol<class_from_name_t>(handle, "il2cpp_class_from_name");
  target->get_field = symbol<field_get_value_t>(handle, "il2cpp_field_get_value");
  target->get_length = symbol<string_length_t>(handle, "il2cpp_string_length");
  target->get_chars = symbol<string_chars_t>(handle, "il2cpp_string_chars");
  target->new_string = symbol<string_new_utf16_t>(handle, "il2cpp_string_new_utf16");
  target->invoke = symbol<runtime_invoke_t>(handle, "il2cpp_runtime_invoke");
  target->new_handle = symbol<gchandle_new_t>(handle, "il2cpp_gchandle_new");
  target->get_handle_target = symbol<gchandle_get_target_t>(handle, "il2cpp_gchandle_get_target");
  target->free_handle = symbol<gchandle_free_t>(handle, "il2cpp_gchandle_free");
  target->get_object_class = symbol<object_get_class_t>(handle, "il2cpp_object_get_class");
  target->is_assignable_from = symbol<class_is_assignable_from_t>(handle, "il2cpp_class_is_assignable_from");
  if (!class_from || !target->get_field || !target->get_length || !target->get_chars
      || !target->new_string || !target->invoke || !target->new_handle
      || !target->get_handle_target || !target->free_handle
      || !target->get_object_class || !target->is_assignable_from) return false;
  void* image = find_image(handle, image_name);
  if (image == nullptr) return false;
  void* core = find_image(handle, "mscorlib.dll");
  void* unity = find_image(handle, "UnityEngine.CoreModule.dll");
  void* tmp_font = class_from(image, namespace_name, "TMP_FontAsset");
  void* component = unity == nullptr ? nullptr : class_from(unity, "UnityEngine", "Component");
  const auto system_class = [&](const char* name) {
    return core == nullptr ? nullptr : class_from(core, "System", name);
  };
  const gtp_il2cpp_metadata::Api::ReferenceType references[] = {
      {"TMPro.TMP_FontAsset", tmp_font},
      {"System.Object[]", system_class("Object"), true},
      {"System.IFormatProvider", system_class("IFormatProvider")},
      {"System.Type", system_class("Type")},
      {"UnityEngine.Component", component}};
  metadata.bind_reference_types(references);
  void* base = class_from(image, namespace_name, class_name);
  if (base == nullptr || metadata.value_type(base)) return false;
  target->text_class = base;
  const char* string_parameter[] = {"System.String"};
  const void* setter = metadata.find_method(base, setter_name, "System.Void",
      string_parameter, 1, false, false, true);
  const void* on_enable = metadata.find_method(base, "OnEnable", "System.Void",
      nullptr, 0, false, true, true);
  target->field = metadata.instance_field(base, "m_text", "System.String");
  target->setter_method_info = setter;
  target->setter_pointer = method_pointer(setter);
  target->on_enable_pointer = method_pointer(on_enable);
  void* text = class_from(image, namespace_name, "TextMeshPro");
  void* ugui = class_from(image, namespace_name, "TextMeshProUGUI");
  if (!text || !ugui || !target->is_assignable_from(base, text)
      || !target->is_assignable_from(base, ugui)) return false;
  target->parse_pointer = method_pointer(metadata.find_method(base, "ParseInputText", "System.Void",
      nullptr, 0, false, false, true));
  // These observers read TMP fields, so unlike OnEnable they must be declared on
  // TMP classes, not an inherited shared non-TMP lifecycle implementation.
  target->awake_text_pointer = method_pointer(metadata.find_method(text, "Awake", "System.Void",
      nullptr, 0, false, false, true));
  target->awake_ugui_pointer = method_pointer(metadata.find_method(ugui, "Awake", "System.Void",
      nullptr, 0, false, false, true));
  const char* tmp_font_parameters[] = {"System.String", "System.String", "System.Int32"};
  const char* set_font_parameters[] = {"TMPro.TMP_FontAsset"};
  target->tmp_font_factory = metadata.find_method(tmp_font, "CreateFontAsset", "TMPro.TMP_FontAsset",
      tmp_font_parameters, 3, true);
  target->set_font = metadata.find_method(base, "set_font", "System.Void", set_font_parameters, 1, false);
  {
    void* settings = class_from(image, namespace_name, "TMP_Settings");
    auto get_class_name = symbol<const char* (*)(void*)>(handle, "il2cpp_class_get_name");
    auto get_class_namespace = symbol<const char* (*)(void*)>(handle, "il2cpp_class_get_namespace");
    auto get_class_image = symbol<void* (*)(void*)>(handle, "il2cpp_class_get_image");
    if (!core || !get_class_name || !get_class_namespace || !get_class_image) return false;
    // Generic display-name punctuation is not an ABI contract. Check the closed
    // core List<T> class here and its concrete Add(TMP_FontAsset) signature below.
    const auto is_font_list = [&](const void* type, const char*) {
      if (!type || metadata.type_byref(type) || metadata.type_kind(type) != 0x15) return false;
      void* collection = metadata.type_class(type);
      if (!collection || metadata.value_type(collection) || get_class_image(collection) != core) return false;
      const char* name = get_class_name(collection);
      const char* ns = get_class_namespace(collection);
      return name && ns && std::strcmp(name, "List`1") == 0
          && std::strcmp(ns, "System.Collections.Generic") == 0;
    };
    target->get_fallbacks = metadata.find_method(settings, "get_fallbackFontAssets",
        "System.Collections.Generic.List<TMPro.TMP_FontAsset>", nullptr, 0,
        true, false, false, false, is_font_list);
    if (target->get_fallbacks == nullptr) return false;
    target->fallback_list_class = metadata.type_class(metadata.return_type(target->get_fallbacks));
    // Add belongs to the concrete inflated List<TMP_FontAsset>; invoke it through
    // IL2CPP's invoker, never hook/call a shared generic native entry directly.
    target->add_fallback = metadata.find_method(target->fallback_list_class, "Add", "System.Void",
        set_font_parameters, 1, false);
    if (target->add_fallback == nullptr) return false;
  }
  if (std::any_of(rules.begin(), rules.end(), is_format_rule)) {
    void* strings = system_class("String");
    void* dates = system_class("DateTime");
    if (!dates || !metadata.value_type(dates)) return false;
    for (size_t index = 0; index < kFormatOverloadCount; ++index) {
      const FormatHookSpec& spec = kFormatHooks[index];
      target->format_pointers[index] = method_pointer(metadata.find_method(
          index < 8 ? strings : dates, index < 8 ? "Format" : "ToString",
          "System.String", spec.parameters, spec.count, index < 8, false, true, index >= 8));
      if (target->format_pointers[index] == nullptr) return false;
      for (size_t previous = 0; previous < index; ++previous) {
        if (target->format_pointers[index] == target->format_pointers[previous]) return false;
      }
    }
  }
  if (!context_rules.empty()) {
    target->context_class_type = symbol<class_get_type_t>(handle, "il2cpp_class_get_type");
    target->context_type_object = symbol<type_get_object_t>(handle, "il2cpp_type_get_object");
    auto assignable = target->is_assignable_from;
    const char* parameters[] = {"System.Type", "System.Boolean"};
    target->context_parent = metadata.find_method(component, "GetComponentInParent",
        "UnityEngine.Component", parameters, 2, false);
    if (!target->context_class_type || !target->context_type_object
        || !target->context_parent || !component || !assignable(component, base)) return false;
    for (ContextRule& candidate : context_rules) {
      void* context_image = find_image(handle, candidate.assembly.c_str());
      candidate.klass = context_image == nullptr ? nullptr : class_from(context_image,
          candidate.namespace_name.c_str(), candidate.class_name.c_str());
      if (candidate.klass == nullptr || !assignable(component, candidate.klass)) return false;
    }
  }
  const void* fixed[] = {target->setter_pointer, target->on_enable_pointer, target->parse_pointer,
      target->awake_text_pointer, target->awake_ugui_pointer};
  for (size_t i = 0; i < 5; ++i) {
    for (size_t j = 0; j < i; ++j) {
      if (fixed[i] && fixed[i] == fixed[j] && !(i == 4 && j == 3)) return false;
    }
    for (const void* format : target->format_pointers) {
      if (format && format == fixed[i]) return false;
    }
  }
  return target->setter_pointer != nullptr && target->field != nullptr
      && target->tmp_font_factory != nullptr && target->set_font != nullptr
      && target->parse_pointer != nullptr && target->on_enable_pointer != nullptr
      && target->awake_text_pointer != nullptr && target->awake_ugui_pointer != nullptr;
}
void reset_counters() {
  asset_calls.store(0, std::memory_order_release);
  asset_replacements.store(0, std::memory_order_release);
  asset_row_cells.store(0, std::memory_order_release);
  asset_entry_cells.store(0, std::memory_order_release);
  asset_term_cells.store(0, std::memory_order_release);
  asset_kept_cells.store(0, std::memory_order_release);
  format_replacements.store(0, std::memory_order_release);
  fallback_state.store(0, std::memory_order_release);
  setter_calls.store(0, std::memory_order_release);
  replacements.store(0, std::memory_order_release);
  on_enable_calls.store(0, std::memory_order_release);
  awake_calls.store(0, std::memory_order_release);
  field_reads.store(0, std::memory_order_release);
  render_setter_calls.store(0, std::memory_order_release);
  parse_calls.store(0, std::memory_order_release);
  font_init_calls.store(0, std::memory_order_release);
  font_apply_calls.store(0, std::memory_order_release);
  font_failures.store(0, std::memory_order_release);
  font_failure_stage.store(0, std::memory_order_release);
  font_state.store(0, std::memory_order_release);
  context_matches.store(0, std::memory_order_release);
  context_misses.store(0, std::memory_order_release);
  context_failures.store(0, std::memory_order_release);
  dropped.store(0, std::memory_order_release);
  write_index.store(0, std::memory_order_release);
  read_index.store(0, std::memory_order_release);
  recording.clear(std::memory_order_release);
}

void clear_resolved_api() {
  release_font_handles();
  clear_format_rules();
  release_context_handles();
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
  tmp_fallbacks_method = nullptr;
  object_get_class = nullptr;
  text_is_assignable_from = nullptr;
  tmp_text_class = nullptr;
  tmp_add_fallback_method = nullptr;
  tmp_fallback_list_class = nullptr;
}

void rollback_hooks() {
  callback_gate.stop();
  {
    std::lock_guard<std::mutex> lock(asset_mutex);
    asset_service_enabled = false;
  }
  // Never hold asset/control callback locks while entering another hook subsystem.
  gtp_declarative_hooks::unhook();
  gtp_il2cpp_images::uninstall();
  const auto unhook = [](void*& stub) {
    if (stub && shadowhook_unhook(stub) == 0) stub = nullptr;
  };
  size_t remaining = 0;
  for (size_t index = 0; index < format_hook_count; ++index) {
    unhook(format_hook_stubs[index]);
    if (format_hook_stubs[index]) format_hook_stubs[remaining++] = format_hook_stubs[index];
  }
  format_hook_count = remaining;
  unhook(on_enable_hook_stub);
  remaining = 0;
  for (size_t i = 0; i < awake_hook_count; ++i) {
    unhook(awake_hook_stubs[i]);
    if (awake_hook_stubs[i]) awake_hook_stubs[remaining++] = awake_hook_stubs[i];
  }
  awake_hook_count = remaining;
  unhook(parse_hook_stub);
  unhook(setter_hook_stub);
  original_on_enable = nullptr;
  original_setter = nullptr;
  clear_resolved_api();
}

void append_ascii(std::u16string* result, const char* value) {
  if (result == nullptr || value == nullptr) return;
  while (*value != '\0') result->push_back(static_cast<char16_t>(*value++));
}

void append_text_field(std::u16string& result, const uint16_t* text, size_t length) {
  for (size_t i = 0; i < length; ++i) {
    switch (text[i]) {
      case u'\\': result.append(u"\\\\"); break;
      case u'\t': result.append(u"\\t"); break;
      case u'\r': result.append(u"\\r"); break;
      case u'\n': result.append(u"\\n"); break;
      default: result.push_back(static_cast<char16_t>(text[i])); break;
    }
  }
}

}

namespace gtp_il2cpp_text {
void* translate_table(void* il2cpp_string) {
  return translate_table_impl(il2cpp_string);
}

static void configure_rules(JNIEnv* env, jobjectArray sources, jobjectArray targets,
                            jobjectArray ids, std::vector<Rule>& destination) {
  if (env == nullptr || env->ExceptionCheck()) return;
  const auto reject = [env](const char* type, const char* reason) {
    jclass exception = env->FindClass(type);
    if (exception != nullptr) {
      env->ThrowNew(exception, reason);
      env->DeleteLocalRef(exception);
    }
  };
  if (setter_hook_stub != nullptr || on_enable_hook_stub != nullptr
      || parse_hook_stub != nullptr || awake_hook_count != 0 || format_hook_count != 0) {
    reject("java/lang/IllegalStateException", "Text rules apply on the next guest launch, not while hooks are installed");
    return;
  }
  if (sources == nullptr || targets == nullptr || ids == nullptr) {
    reject("java/lang/IllegalArgumentException", "Text rule arrays must not be null");
    return;
  }
  const jsize count = env->GetArrayLength(sources);
  if (count != env->GetArrayLength(targets) || count != env->GetArrayLength(ids)) {
    reject("java/lang/IllegalArgumentException", "Text rule arrays have different lengths");
    return;
  }
  std::vector<Rule> configured;
  configured.reserve(static_cast<size_t>(count));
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
    env->DeleteLocalRef(source);
    env->DeleteLocalRef(target);
    env->DeleteLocalRef(id);
    if (env->ExceptionCheck()) return;
    if (rule.source.empty() || rule.target.empty() || rule.id.empty()) {
      reject("java/lang/IllegalArgumentException", "Text rules must contain a nonempty source, target and id");
      return;
    }
    configured.push_back(std::move(rule));
  }
  std::sort(configured.begin(), configured.end(), [](const Rule& left, const Rule& right) {
    return left.source < right.source;
  });
  for (size_t i = 1; i < configured.size(); ++i) {
    if (configured[i - 1].source == configured[i].source
        && configured[i - 1].target != configured[i].target) {
      reject("java/lang/IllegalArgumentException", "Conflicting text rules must be resolved before native configuration");
      return;
    }
  }
  configured.erase(std::unique(configured.begin(), configured.end(),
      [](const Rule& left, const Rule& right) { return left.source == right.source; }),
      configured.end());
  destination.swap(configured);
}

void configure(JNIEnv* env, jobjectArray sources, jobjectArray targets, jobjectArray ids) {
  std::lock_guard<std::mutex> lock(control_mutex);
  configure_rules(env, sources, targets, ids, rules);
}

void configure_assets(JNIEnv* env, jobjectArray sources, jobjectArray targets, jobjectArray ids,
                      jbooleanArray cell_fallback, jobjectArray entry_sources,
                      jobjectArray entry_targets, jobjectArray term_sources,
                      jobjectArray term_targets, jintArray term_tiers, jbooleanArray term_whole) {
  std::lock_guard<std::mutex> control_lock(control_mutex);
  if (env == nullptr || env->ExceptionCheck()) return;
  std::lock_guard<std::mutex> lock(asset_mutex);
  const auto reject = [env](const char* type, const char* reason) {
    jclass exception = env->FindClass(type);
    if (exception != nullptr) { env->ThrowNew(exception, reason); env->DeleteLocalRef(exception); }
  };
  if (setter_hook_stub != nullptr || on_enable_hook_stub != nullptr
      || parse_hook_stub != nullptr || awake_hook_count != 0 || format_hook_count != 0) {
    reject("java/lang/IllegalStateException", "Text rules apply on the next guest launch, not while hooks are installed");
    return;
  }
  if (sources == nullptr || targets == nullptr || ids == nullptr || cell_fallback == nullptr
      || entry_sources == nullptr || entry_targets == nullptr || term_sources == nullptr
      || term_targets == nullptr || term_tiers == nullptr || term_whole == nullptr) {
    reject("java/lang/IllegalArgumentException", "TextAsset rule arrays must not be null");
    return;
  }
  const jsize count = env->GetArrayLength(sources);
  const jsize entry_count = env->GetArrayLength(entry_sources);
  const jsize term_count = env->GetArrayLength(term_sources);
  if (count != env->GetArrayLength(targets) || count != env->GetArrayLength(ids)
      || count != env->GetArrayLength(cell_fallback)
      || entry_count != env->GetArrayLength(entry_targets)
      || term_count != env->GetArrayLength(term_targets)
      || term_count != env->GetArrayLength(term_tiers)
      || term_count != env->GetArrayLength(term_whole)) {
    reject("java/lang/IllegalArgumentException", "TextAsset rule arrays have different lengths");
    return;
  }
  gtp_text_assets::Catalog configured;
  std::vector<jboolean> fallback(static_cast<size_t>(count));
  if (count > 0) {
    env->GetBooleanArrayRegion(cell_fallback, 0, count, fallback.data());
    if (env->ExceptionCheck()) return;
  }
  for (jsize index = 0; index < count; ++index) {
    auto source = static_cast<jstring>(env->GetObjectArrayElement(sources, index));
    auto target = static_cast<jstring>(env->GetObjectArrayElement(targets, index));
    auto id = static_cast<jstring>(env->GetObjectArrayElement(ids, index));
    std::u16string source_text = read_utf16(env, source);
    std::u16string target_text = read_utf16(env, target);
    std::string table_id;
    const char* id_chars = utf(env, id);
    if (id_chars != nullptr) table_id.assign(id_chars);
    release(env, id, id_chars);
    env->DeleteLocalRef(source);
    env->DeleteLocalRef(target);
    env->DeleteLocalRef(id);
    if (env->ExceptionCheck()) return;
    const gtp_text_assets::AddResult added = configured.add_table(
        std::move(table_id), std::move(source_text), std::move(target_text),
        fallback[static_cast<size_t>(index)] == JNI_TRUE);
    if (added == gtp_text_assets::AddResult::kInvalid) {
      reject("java/lang/IllegalArgumentException", "TextAsset rules must be id-keyed TSV tables with the same shape");
      return;
    }
    if (added == gtp_text_assets::AddResult::kConflict) {
      reject("java/lang/IllegalArgumentException", "Conflicting TextAsset rules must be resolved before native configuration");
      return;
    }
  }
  for (jsize index = 0; index < entry_count; ++index) {
    auto source = static_cast<jstring>(env->GetObjectArrayElement(entry_sources, index));
    auto target = static_cast<jstring>(env->GetObjectArrayElement(entry_targets, index));
    std::u16string source_text = read_utf16(env, source);
    std::u16string target_text = read_utf16(env, target);
    env->DeleteLocalRef(source);
    env->DeleteLocalRef(target);
    if (env->ExceptionCheck()) return;
    configured.add_entry(std::move(source_text), std::move(target_text));
  }
  std::vector<jint> tiers(static_cast<size_t>(term_count));
  std::vector<jboolean> whole(static_cast<size_t>(term_count));
  if (term_count > 0) {
    env->GetIntArrayRegion(term_tiers, 0, term_count, tiers.data());
    env->GetBooleanArrayRegion(term_whole, 0, term_count, whole.data());
    if (env->ExceptionCheck()) return;
  }
  for (jsize index = 0; index < term_count; ++index) {
    if (tiers[static_cast<size_t>(index)] < 1) {
      reject("java/lang/IllegalArgumentException", "TextAsset fallback term tiers start at 1");
      return;
    }
    auto source = static_cast<jstring>(env->GetObjectArrayElement(term_sources, index));
    auto target = static_cast<jstring>(env->GetObjectArrayElement(term_targets, index));
    std::u16string source_text = read_utf16(env, source);
    std::u16string target_text = read_utf16(env, target);
    env->DeleteLocalRef(source);
    env->DeleteLocalRef(target);
    if (env->ExceptionCheck()) return;
    configured.add_term(std::move(source_text), std::move(target_text),
                        tiers[static_cast<size_t>(index)], whole[static_cast<size_t>(index)] == JNI_TRUE);
  }
  asset_tables = std::move(configured);
}

void configure_contexts(JNIEnv* env, jobjectArray sources, jobjectArray targets,
                        jobjectArray ids, jobjectArray ancestors) {
  std::lock_guard<std::mutex> control_lock(control_mutex);
  if (env == nullptr || env->ExceptionCheck()) return;
  const auto reject = [env](const char* type, const char* reason) {
    jclass exception = env->FindClass(type);
    if (exception != nullptr) { env->ThrowNew(exception, reason); env->DeleteLocalRef(exception); }
  };
  if (setter_hook_stub || on_enable_hook_stub || parse_hook_stub || awake_hook_count || format_hook_count) {
    reject("java/lang/IllegalStateException", "Context rules apply on the next guest launch"); return;
  }
  if (!sources || !targets || !ids || !ancestors) {
    reject("java/lang/IllegalArgumentException", "Context rule arrays must not be null"); return;
  }
  jsize count = env->GetArrayLength(sources);
  if (count > 512 || count != env->GetArrayLength(targets) || count != env->GetArrayLength(ids)
      || count != env->GetArrayLength(ancestors)) {
    reject("java/lang/IllegalArgumentException", "Context rule counts differ or exceed limit"); return;
  }
  const auto identifier = [](const std::string& value, bool allow_empty) {
    if (value.empty()) return allow_empty;
    if (value.size() > 256) return false;
    return std::all_of(value.begin(), value.end(), [](unsigned char ch) {
      return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
          || ch == '_' || ch == '.' || ch == '+' || ch == '-';
    });
  };
  std::vector<ContextRule> configured;
  configured.reserve(static_cast<size_t>(count));
  for (jsize index = 0; index < count; ++index) {
    auto source = static_cast<jstring>(env->GetObjectArrayElement(sources, index));
    auto target = static_cast<jstring>(env->GetObjectArrayElement(targets, index));
    auto id = static_cast<jstring>(env->GetObjectArrayElement(ids, index));
    auto selector = static_cast<jobjectArray>(env->GetObjectArrayElement(ancestors, index));
    ContextRule candidate;
    candidate.rule.source = read_utf16(env, source);
    candidate.rule.target = read_utf16(env, target);
    const char* id_chars = utf(env, id);
    if (id_chars) candidate.rule.id.assign(id_chars);
    release(env, id, id_chars);
    bool valid = selector != nullptr && env->GetArrayLength(selector) == 3;
    if (valid) {
      std::string* fields[] = {&candidate.assembly, &candidate.namespace_name, &candidate.class_name};
      for (jsize field = 0; field < 3; ++field) {
        auto part = static_cast<jstring>(env->GetObjectArrayElement(selector, field));
        const char* chars = utf(env, part);
        if (chars) fields[field]->assign(chars); else valid = false;
        release(env, part, chars);
        if (part) env->DeleteLocalRef(part);
      }
    }
    if (source) env->DeleteLocalRef(source);
    if (target) env->DeleteLocalRef(target);
    if (id) env->DeleteLocalRef(id);
    if (selector) env->DeleteLocalRef(selector);
    if (env->ExceptionCheck()) return;
    if (!valid || candidate.rule.source.empty() || candidate.rule.target.empty()
        || candidate.rule.source.size() > 8192 || candidate.rule.target.size() > 8192
        || candidate.rule.id.empty() || candidate.rule.id.size() >= kMaxRuleId
        || !identifier(candidate.assembly, false) || !identifier(candidate.namespace_name, true)
        || !identifier(candidate.class_name, false)) {
      reject("java/lang/IllegalArgumentException", "Invalid text context rule or component selector"); return;
    }
    configured.push_back(std::move(candidate));
  }
  std::sort(configured.begin(), configured.end(), [](const ContextRule& left, const ContextRule& right) {
    if (left.rule.source != right.rule.source) return left.rule.source < right.rule.source;
    if (left.assembly != right.assembly) return left.assembly < right.assembly;
    if (left.namespace_name != right.namespace_name) return left.namespace_name < right.namespace_name;
    return left.class_name < right.class_name;
  });
  const auto same_key = [](const ContextRule& left, const ContextRule& right) {
    return left.rule.source == right.rule.source && left.assembly == right.assembly
        && left.namespace_name == right.namespace_name && left.class_name == right.class_name;
  };
  for (size_t i = 1; i < configured.size(); ++i) {
    if (same_key(configured[i - 1], configured[i]) && configured[i - 1].rule.target != configured[i].rule.target) {
      reject("java/lang/IllegalArgumentException", "Conflicting context rules"); return;
    }
  }
  configured.erase(std::unique(configured.begin(), configured.end(), same_key), configured.end());
  release_context_handles();
  context_rules.swap(configured);
}

jstring install(JNIEnv* env, jstring library_path, jstring image_name, jstring namespace_name,
                jstring class_name, jstring method_name, jint parameter_count) {
#if !defined(__aarch64__)
  return env->NewStringUTF("status=unsupported-native-abi");
#endif
  std::lock_guard<std::mutex> control_lock(control_mutex);
  const char* path = utf(env, library_path);
  const char* image = utf(env, image_name);
  const char* namespace_value = utf(env, namespace_name);
  const char* klass = utf(env, class_name);
  const char* method = utf(env, method_name);
  char result[512]{};
  void* handle = nullptr;
  gtp_library::Identity identity;
  int identity_error = 0;

  if (!gtp_il2cpp_init::ready_for(path) || !gtp_library::identify(path, identity, identity_error)) {
    std::snprintf(result, sizeof(result), "status=library-identity-or-init-mismatch");
  } else if (setter_hook_stub != nullptr || on_enable_hook_stub != nullptr
      || awake_hook_count != 0 || parse_hook_stub != nullptr || format_hook_count != 0) {
    std::snprintf(result, sizeof(result), "status=%s reused=true",
        callback_gate.active() && gtp_library::same(identity, installed_identity)
            ? "installed" : "hook-cleanup-pending-or-identity-mismatch");
  } else if (image == nullptr || namespace_value == nullptr || klass == nullptr || method == nullptr) {
    std::snprintf(result, sizeof(result), "status=invalid-input");
  } else {
    handle = shadowhook_dlopen(path);
    ResolvedTarget target;
    if (handle == nullptr || !gtp_library::owns_address(
            shadowhook_dlsym(handle, "il2cpp_domain_get_assemblies"), identity, identity_error)
        || !resolve_target(handle, image, namespace_value, klass, method,
                           parameter_count, &target)) {
      std::snprintf(result, sizeof(result), "status=selector-field-resolve-failed");
    } else if (!gtp_engine_modules::prepare(handle, path)) {
      std::snprintf(result, sizeof(result), "status=module-api-resolve-failed");
    } else if (!gtp_declarative_hooks::prepare(handle, result, sizeof(result))) {
      // Declarative hook resolution failed; result carries diagnostic status.
    } else if (!gtp_il2cpp_images::prepare(handle, result, sizeof(result))) {
      gtp_declarative_hooks::unhook();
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
      tmp_fallbacks_method = target.get_fallbacks;
      object_get_class = target.get_object_class;
      text_is_assignable_from = target.is_assignable_from;
      tmp_text_class = target.text_class;
      tmp_add_fallback_method = target.add_fallback;
      tmp_fallback_list_class = target.fallback_list_class;
      context_class_type = target.context_class_type;
      context_type_object = target.context_type_object;
      context_parent_method = target.context_parent;
      reset_counters();
      prepare_format_rules();
      {
        std::lock_guard<std::mutex> lock(asset_mutex);
        asset_service_enabled = true;
      }
      setter_hook_stub = shadowhook_hook_func_addr(
          const_cast<void*>(target.setter_pointer), reinterpret_cast<void*>(setter_proxy),
          reinterpret_cast<void**>(&original_setter));
      if (setter_hook_stub == nullptr || original_setter == nullptr) {
        std::snprintf(result, sizeof(result), "status=setter-hook-failed errno=%d error=%s",
                      shadowhook_get_errno(), shadowhook_to_errmsg(shadowhook_get_errno()));
        rollback_hooks();
      } else {
        on_enable_hook_stub = shadowhook_hook_func_addr(
            const_cast<void*>(target.on_enable_pointer), reinterpret_cast<void*>(on_enable_proxy),
            reinterpret_cast<void**>(&original_on_enable));
        if (on_enable_hook_stub == nullptr) {
          std::snprintf(result, sizeof(result), "status=on-enable-hook-failed errno=%d", shadowhook_get_errno());
          rollback_hooks();
        } else {
          parse_hook_stub = shadowhook_hook_func_addr(
              const_cast<void*>(target.parse_pointer), reinterpret_cast<void*>(parse_input_text_proxy), nullptr);
          if (parse_hook_stub == nullptr) {
            std::snprintf(result, sizeof(result), "status=parse-hook-failed errno=%d error=%s",
                          shadowhook_get_errno(), shadowhook_to_errmsg(shadowhook_get_errno()));
            rollback_hooks();
          }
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
          for (size_t index = 0; index < kFormatOverloadCount; ++index) {
            if (target.format_pointers[index] == nullptr) continue;
            void* stub = shadowhook_hook_func_addr(
                const_cast<void*>(target.format_pointers[index]), kFormatHooks[index].proxy, nullptr);
            if (stub == nullptr) {
              std::snprintf(result, sizeof(result), "status=format-hook-failed errno=%d error=%s",
                            shadowhook_get_errno(), shadowhook_to_errmsg(shadowhook_get_errno()));
              rollback_hooks();
              break;
            }
            format_hook_stubs[format_hook_count++] = stub;
          }
        }
        if (result[0] == '\0') {
          char image_error[256]{};
          if (!gtp_il2cpp_images::install(image_error, sizeof(image_error))) {
            std::snprintf(result, sizeof(result), "status=image-overlay-hook-failed detail=%s",
                          image_error);
            rollback_hooks();
          }
        }
        if (result[0] == '\0') {
          char decl_error[256]{};
          if (!gtp_declarative_hooks::install(decl_error, sizeof(decl_error))) {
            std::snprintf(result, sizeof(result), "status=declarative-hook-failed detail=%s",
                          decl_error);
            rollback_hooks();
          }
        }
        if (result[0] == '\0') {
          if (awake_hook_count == 0) {
            std::snprintf(result, sizeof(result), "status=awake-selector-missing");
            rollback_hooks();
          } else {
            installed_identity = identity;
            callback_gate.start();
            gtp_engine_modules::notify_ready();
            std::snprintf(result, sizeof(result),
                          "status=installed methodPointer=%p onEnablePointer=%p parseHook=installed awakeHooks=%zu formatHooks=%zu field=m_text font=system-sans-serif rules=%zu",
                          target.setter_pointer, target.on_enable_pointer,
                          awake_hook_count, format_hook_count, rules.size());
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
  std::lock_guard<std::mutex> control_lock(control_mutex);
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
    encoded.reserve(2U * (event.source_length + event.target_length)
        + kMaxSeam + kMaxRuleId + 40U);
    append_ascii(&encoded, event.seam);
    if (event.rule_id[0] != '\0') {
      encoded.push_back(u':');
      append_ascii(&encoded, event.rule_id);
    }
    encoded.push_back(u'\t');
    encoded.push_back(event.replaced ? u'1' : u'0');
    encoded.push_back(u'\t');
    append_text_field(encoded, event.source, event.source_length);
    encoded.push_back(u'\t');
    append_text_field(encoded, event.target, event.target_length);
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
  std::lock_guard<std::mutex> control_lock(control_mutex);
  char message[2560];
  std::snprintf(message, sizeof(message),
                "status=%s calls=%llu replacements=%llu onEnableCalls=%llu awakeCalls=%llu fieldReads=%llu renderSetterCalls=%llu parseCalls=%llu fontState=%u fontFailureStage=%u fontInitCalls=%llu fontApplyCalls=%llu fontFailures=%llu dropped=%llu rules=%zu onEnableHook=%s parseHook=%s awakeHooks=%zu assetTables=%zu assetEntries=%zu assetTerms=%zu assetCalls=%llu assetReplacements=%llu assetRowCells=%llu assetEntryCells=%llu assetTermCells=%llu assetKeptCells=%llu fallbackState=%u formatHooks=%zu formatReplacements=%llu",
                callback_gate.active() ? "installed" : "disabled",
                setter_calls.load(std::memory_order_acquire),
                replacements.load(std::memory_order_acquire),
                on_enable_calls.load(std::memory_order_acquire),
                awake_calls.load(std::memory_order_acquire),
                field_reads.load(std::memory_order_acquire),
                render_setter_calls.load(std::memory_order_acquire),
                parse_calls.load(std::memory_order_acquire),
                font_state.load(std::memory_order_acquire),
                font_failure_stage.load(std::memory_order_acquire),
                font_init_calls.load(std::memory_order_acquire),
                font_apply_calls.load(std::memory_order_acquire),
                font_failures.load(std::memory_order_acquire),
                dropped.load(std::memory_order_acquire), rules.size(),
                on_enable_hook_stub == nullptr ? "disabled" : "installed",
                parse_hook_stub == nullptr ? "disabled" : "installed", awake_hook_count,
                asset_tables.size(), asset_tables.entry_count(), asset_tables.term_count(),
                asset_calls.load(std::memory_order_acquire),
                asset_replacements.load(std::memory_order_acquire),
                asset_row_cells.load(std::memory_order_acquire),
                asset_entry_cells.load(std::memory_order_acquire),
                asset_term_cells.load(std::memory_order_acquire),
                asset_kept_cells.load(std::memory_order_acquire),
                fallback_state.load(std::memory_order_acquire), format_hook_count,
                format_replacements.load(std::memory_order_acquire));
  char image_state[512]{};
  gtp_il2cpp_images::state(image_state, sizeof(image_state));
  const size_t used = std::strlen(message);
  std::snprintf(message + used, sizeof(message) - used, " %s", image_state);
  const size_t context_used = std::strlen(message);
  std::snprintf(message + context_used, sizeof(message) - context_used,
      " contextRules=%zu contextMatches=%llu contextMisses=%llu contextFailures=%llu",
      context_rules.size(), context_matches.load(), context_misses.load(), context_failures.load());
  char decl_state[384]{};
  gtp_declarative_hooks::state(decl_state, sizeof(decl_state));
  const size_t decl_used = std::strlen(message);
  std::snprintf(message + decl_used, sizeof(message) - decl_used, " %s", decl_state);
  return env->NewStringUTF(message);
}

void uninstall() {
  std::lock_guard<std::mutex> control_lock(control_mutex);
  rollback_hooks();
  gtp_declarative_hooks::uninstall();
  rules.clear();
  {
    std::lock_guard<std::mutex> lock(asset_mutex);
    asset_tables.clear();
  }
  context_rules.clear();
  reset_counters();
  depth = 0;
  translation_depth = 0;
}
}
