#include "GtpDeclarativeHooks.h"

#include "GtpDeclarativeComposers.h"
#include "GtpIl2CppImageOverlay.h"
#include "GtpIl2CppMetadata.h"
#include "GtpIl2CppTextHook.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <climits>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

#include "shadowhook.h"

namespace {

constexpr size_t kMaxTableHooks = 8;
constexpr size_t kMaxImageOwners = 4;
constexpr size_t kMaxImageMethods = 16;
constexpr size_t kMaxOwnerLoadMethods = 8;
constexpr size_t kMaxOwnerUnloadMethods = 8;
constexpr size_t kMaxStaticParams = 6;
constexpr size_t kMaxInstanceParams = 5;
constexpr size_t kMaxBindings = 32;

struct TypeRefSpec {
  std::string assembly;        // Empty => built-in corlib type in name
  std::string namespace_name;
  std::string name;            // Built-in full name or class name
  bool is_array = false;

  bool is_builtin() const { return assembly.empty(); }

  std::string full_type_name() const {
    if (is_builtin()) return name;
    std::string result = namespace_name.empty() ? name : (namespace_name + "." + name);
    if (is_array) result += "[]";
    return result;
  }
};

struct TableHookSpec {
  std::string id;
  std::string assembly;
  std::string namespace_name;
  std::string class_name;
  std::string method_name;
  bool is_static = true;
  std::vector<TypeRefSpec> param_types;
};

struct ImageOwnerMethodSpec {
  size_t owner_index = 0;
  std::string name;
  bool removed = false;
  TypeRefSpec return_type;
  std::vector<TypeRefSpec> param_types;
};

struct ImageOwnerSpec {
  std::string id;
  std::string assembly;
  std::string namespace_name;
  std::string class_name;
  bool addr_is_field = false;
  std::string addr_name;
  bool img_is_field = true;
  std::string img_name;
  bool img_is_array = true;
};

struct ResolvedTableHook {
  void* method_pointer = nullptr;
  size_t arity = 0;  // Number of args before MethodInfo* (0..6)
};

struct ResolvedImageOwner {
  void* klass = nullptr;
  bool addr_is_field = false;
  const void* addr_method = nullptr;
  int32_t addr_field_offset = -1;
  bool img_is_field = true;
  const void* img_method = nullptr;
  int32_t img_field_offset = -1;
};

struct ResolvedImageMethod {
  void* method_pointer = nullptr;
  size_t arity = 1;  // 1 (self) + param_count, 1..6
  bool removed = false;
  bool returns_void = true;
};

std::mutex config_mutex;
std::atomic<uint64_t> active{0};  // Nonzero installation epoch; stale calls stay pass-through.
uint64_t epoch_serial = 0;  // Protected by config_mutex; never reset on uninstall.
bool prepared = false;
const char* status_text = "not-installed";
char failure_detail[160]{};

std::vector<TableHookSpec> table_specs;
std::vector<ImageOwnerSpec> owner_specs;
std::vector<ImageOwnerMethodSpec> image_method_specs;
using ComposerRules = std::vector<gtp_declarative_composers::ComposerRule>;
std::shared_ptr<const ComposerRules> composer_rules = std::make_shared<const ComposerRules>();

std::vector<ResolvedTableHook> resolved_tables;
std::vector<ResolvedImageOwner> resolved_owners;
std::vector<ResolvedImageMethod> resolved_image_methods;

std::array<void*, kMaxTableHooks> table_stubs{};
std::array<void*, kMaxImageMethods> image_stubs{};
std::array<std::atomic<unsigned long long>, kMaxTableHooks> table_slot_calls{};
std::array<std::atomic<unsigned long long>, kMaxImageMethods> image_slot_calls{};
std::array<std::atomic<bool>, kMaxImageMethods> image_slot_removed{};
std::atomic<unsigned long long> compose_hits{0};

// IL2CPP runtime dispatch symbols captured during prepare().
void* (*il2cpp_object_get_class)(void*) = nullptr;
bool (*il2cpp_class_is_assignable_from)(void*, void*) = nullptr;
void* (*il2cpp_runtime_invoke)(const void*, void*, void**, void**) = nullptr;

// Compile-time W^X-safe ShadowHook trampolines for tableHooks (8 slots x arities 0..6).
// AAPCS64: at most six GP words (including self), then the original hidden MethodInfo*
// in x0..x6. Integer/reference results stay in x0; void has a distinct trampoline.
// Metadata rejects byref, floating-point, value receivers/structs and generic sharing
// before reaching these addresses; no SIMD, indirect-result x8 or stack-argument ABI.
// Each Slot touches its own atomic counter so ICF never merges distinct slot addresses.
template <size_t Slot>
void* table_proxy_0(void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  table_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  void* result = SHADOWHOOK_CALL_PREV(table_proxy_0<Slot>, method);
  return epoch != 0 && active.load(std::memory_order_acquire) == epoch
      ? gtp_il2cpp_text::translate_table(result) : result;
}

template <size_t Slot>
void* table_proxy_1(uintptr_t a0, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  table_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  void* result = SHADOWHOOK_CALL_PREV(table_proxy_1<Slot>, a0, method);
  return epoch != 0 && active.load(std::memory_order_acquire) == epoch
      ? gtp_il2cpp_text::translate_table(result) : result;
}

template <size_t Slot>
void* table_proxy_2(uintptr_t a0, uintptr_t a1, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  table_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  void* result = SHADOWHOOK_CALL_PREV(table_proxy_2<Slot>, a0, a1, method);
  return epoch != 0 && active.load(std::memory_order_acquire) == epoch
      ? gtp_il2cpp_text::translate_table(result) : result;
}

template <size_t Slot>
void* table_proxy_3(uintptr_t a0, uintptr_t a1, uintptr_t a2, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  table_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  void* result = SHADOWHOOK_CALL_PREV(table_proxy_3<Slot>, a0, a1, a2, method);
  return epoch != 0 && active.load(std::memory_order_acquire) == epoch
      ? gtp_il2cpp_text::translate_table(result) : result;
}

template <size_t Slot>
void* table_proxy_4(uintptr_t a0, uintptr_t a1, uintptr_t a2, uintptr_t a3, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  table_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  void* result = SHADOWHOOK_CALL_PREV(table_proxy_4<Slot>, a0, a1, a2, a3, method);
  return epoch != 0 && active.load(std::memory_order_acquire) == epoch
      ? gtp_il2cpp_text::translate_table(result) : result;
}

template <size_t Slot>
void* table_proxy_5(uintptr_t a0, uintptr_t a1, uintptr_t a2, uintptr_t a3, uintptr_t a4,
                    void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  table_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  void* result = SHADOWHOOK_CALL_PREV(table_proxy_5<Slot>, a0, a1, a2, a3, a4, method);
  return epoch != 0 && active.load(std::memory_order_acquire) == epoch
      ? gtp_il2cpp_text::translate_table(result) : result;
}

template <size_t Slot>
void* table_proxy_6(uintptr_t a0, uintptr_t a1, uintptr_t a2, uintptr_t a3, uintptr_t a4,
                    uintptr_t a5, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  table_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  void* result = SHADOWHOOK_CALL_PREV(table_proxy_6<Slot>, a0, a1, a2, a3, a4, a5, method);
  return epoch != 0 && active.load(std::memory_order_acquire) == epoch
      ? gtp_il2cpp_text::translate_table(result) : result;
}

#define GTP_TABLE_ROW(Slot)                                                    \
  {                                                                            \
      reinterpret_cast<void*>(table_proxy_0<Slot>),                            \
      reinterpret_cast<void*>(table_proxy_1<Slot>),                            \
      reinterpret_cast<void*>(table_proxy_2<Slot>),                            \
      reinterpret_cast<void*>(table_proxy_3<Slot>),                            \
      reinterpret_cast<void*>(table_proxy_4<Slot>),                            \
      reinterpret_cast<void*>(table_proxy_5<Slot>),                            \
      reinterpret_cast<void*>(table_proxy_6<Slot>),                            \
  }

void* const kTableProxies[kMaxTableHooks][7] = {
    GTP_TABLE_ROW(0), GTP_TABLE_ROW(1), GTP_TABLE_ROW(2), GTP_TABLE_ROW(3),
    GTP_TABLE_ROW(4), GTP_TABLE_ROW(5), GTP_TABLE_ROW(6), GTP_TABLE_ROW(7),
};
#undef GTP_TABLE_ROW

// Compile-time W^X-safe ShadowHook trampolines for imageOwners (16 slots x arities 1..6 x void|word).
template <size_t Slot>
void image_void_proxy_1(void* self, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  SHADOWHOOK_CALL_PREV(image_void_proxy_1<Slot>, self, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
}

template <size_t Slot>
void image_void_proxy_2(void* self, uintptr_t a1, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  SHADOWHOOK_CALL_PREV(image_void_proxy_2<Slot>, self, a1, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
}

template <size_t Slot>
void image_void_proxy_3(void* self, uintptr_t a1, uintptr_t a2, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  SHADOWHOOK_CALL_PREV(image_void_proxy_3<Slot>, self, a1, a2, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
}

template <size_t Slot>
void image_void_proxy_4(void* self, uintptr_t a1, uintptr_t a2, uintptr_t a3, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  SHADOWHOOK_CALL_PREV(image_void_proxy_4<Slot>, self, a1, a2, a3, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
}

template <size_t Slot>
void image_void_proxy_5(void* self, uintptr_t a1, uintptr_t a2, uintptr_t a3, uintptr_t a4,
                        void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  SHADOWHOOK_CALL_PREV(image_void_proxy_5<Slot>, self, a1, a2, a3, a4, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
}

template <size_t Slot>
void image_void_proxy_6(void* self, uintptr_t a1, uintptr_t a2, uintptr_t a3, uintptr_t a4,
                        uintptr_t a5, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  SHADOWHOOK_CALL_PREV(image_void_proxy_6<Slot>, self, a1, a2, a3, a4, a5, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
}

template <size_t Slot>
uintptr_t image_word_proxy_1(void* self, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  uintptr_t result = SHADOWHOOK_CALL_PREV(image_word_proxy_1<Slot>, self, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
  return result;
}

template <size_t Slot>
uintptr_t image_word_proxy_2(void* self, uintptr_t a1, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  uintptr_t result = SHADOWHOOK_CALL_PREV(image_word_proxy_2<Slot>, self, a1, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
  return result;
}

template <size_t Slot>
uintptr_t image_word_proxy_3(void* self, uintptr_t a1, uintptr_t a2, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  uintptr_t result = SHADOWHOOK_CALL_PREV(image_word_proxy_3<Slot>, self, a1, a2, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
  return result;
}

template <size_t Slot>
uintptr_t image_word_proxy_4(void* self, uintptr_t a1, uintptr_t a2, uintptr_t a3, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  uintptr_t result = SHADOWHOOK_CALL_PREV(image_word_proxy_4<Slot>, self, a1, a2, a3, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
  return result;
}

template <size_t Slot>
uintptr_t image_word_proxy_5(void* self, uintptr_t a1, uintptr_t a2, uintptr_t a3, uintptr_t a4,
                             void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  uintptr_t result = SHADOWHOOK_CALL_PREV(image_word_proxy_5<Slot>, self, a1, a2, a3, a4, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
  return result;
}

template <size_t Slot>
uintptr_t image_word_proxy_6(void* self, uintptr_t a1, uintptr_t a2, uintptr_t a3, uintptr_t a4,
                             uintptr_t a5, void* method) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t epoch = active.load(std::memory_order_acquire);
  image_slot_calls[Slot].fetch_add(1, std::memory_order_relaxed);
  uintptr_t result =
      SHADOWHOOK_CALL_PREV(image_word_proxy_6<Slot>, self, a1, a2, a3, a4, a5, method);
  if (epoch != 0 && active.load(std::memory_order_acquire) == epoch) {
    gtp_il2cpp_images::image_owner_event(
        self, image_slot_removed[Slot].load(std::memory_order_acquire) ? 1 : 0);
  }
  return result;
}

#define GTP_IMG_VOID_ROW(Slot)                                                 \
  {                                                                            \
      reinterpret_cast<void*>(image_void_proxy_1<Slot>),                       \
      reinterpret_cast<void*>(image_void_proxy_2<Slot>),                       \
      reinterpret_cast<void*>(image_void_proxy_3<Slot>),                       \
      reinterpret_cast<void*>(image_void_proxy_4<Slot>),                       \
      reinterpret_cast<void*>(image_void_proxy_5<Slot>),                       \
      reinterpret_cast<void*>(image_void_proxy_6<Slot>),                       \
  }

#define GTP_IMG_WORD_ROW(Slot)                                                 \
  {                                                                            \
      reinterpret_cast<void*>(image_word_proxy_1<Slot>),                       \
      reinterpret_cast<void*>(image_word_proxy_2<Slot>),                       \
      reinterpret_cast<void*>(image_word_proxy_3<Slot>),                       \
      reinterpret_cast<void*>(image_word_proxy_4<Slot>),                       \
      reinterpret_cast<void*>(image_word_proxy_5<Slot>),                       \
      reinterpret_cast<void*>(image_word_proxy_6<Slot>),                       \
  }

void* const kImageVoidProxies[kMaxImageMethods][6] = {
    GTP_IMG_VOID_ROW(0),  GTP_IMG_VOID_ROW(1),  GTP_IMG_VOID_ROW(2),  GTP_IMG_VOID_ROW(3),
    GTP_IMG_VOID_ROW(4),  GTP_IMG_VOID_ROW(5),  GTP_IMG_VOID_ROW(6),  GTP_IMG_VOID_ROW(7),
    GTP_IMG_VOID_ROW(8),  GTP_IMG_VOID_ROW(9),  GTP_IMG_VOID_ROW(10), GTP_IMG_VOID_ROW(11),
    GTP_IMG_VOID_ROW(12), GTP_IMG_VOID_ROW(13), GTP_IMG_VOID_ROW(14), GTP_IMG_VOID_ROW(15),
};

void* const kImageWordProxies[kMaxImageMethods][6] = {
    GTP_IMG_WORD_ROW(0),  GTP_IMG_WORD_ROW(1),  GTP_IMG_WORD_ROW(2),  GTP_IMG_WORD_ROW(3),
    GTP_IMG_WORD_ROW(4),  GTP_IMG_WORD_ROW(5),  GTP_IMG_WORD_ROW(6),  GTP_IMG_WORD_ROW(7),
    GTP_IMG_WORD_ROW(8),  GTP_IMG_WORD_ROW(9),  GTP_IMG_WORD_ROW(10), GTP_IMG_WORD_ROW(11),
    GTP_IMG_WORD_ROW(12), GTP_IMG_WORD_ROW(13), GTP_IMG_WORD_ROW(14), GTP_IMG_WORD_ROW(15),
};
#undef GTP_IMG_VOID_ROW
#undef GTP_IMG_WORD_ROW

const ResolvedImageOwner* find_owner_for(void* obj) {
  if (!obj || !il2cpp_object_get_class || !il2cpp_class_is_assignable_from) return nullptr;
  void* actual = il2cpp_object_get_class(obj);
  if (!actual) return nullptr;
  const ResolvedImageOwner* match = nullptr;
  for (const ResolvedImageOwner& candidate : resolved_owners) {
    if (candidate.klass == actual) return &candidate;
    if (!match && il2cpp_class_is_assignable_from(candidate.klass, actual)) {
      match = &candidate;
    }
  }
  return match;
}

// Copy under the configuration lock; never hold it across managed callbacks or overlay calls.
bool owner_snapshot(void* obj, ResolvedImageOwner& snapshot,
                    void* (*&invoke)(const void*, void*, void**, void**)) {
  std::lock_guard<std::mutex> lock(config_mutex);
  if (!obj || !active.load(std::memory_order_acquire)) return false;
  const ResolvedImageOwner* owner = find_owner_for(obj);
  if (!owner) return false;
  snapshot = *owner;
  invoke = il2cpp_runtime_invoke;
  return true;
}

void* contract_address(void*, void* obj) {
  ResolvedImageOwner owner;
  void* (*invoke)(const void*, void*, void**, void**) = nullptr;
  if (!owner_snapshot(obj, owner, invoke)) return nullptr;
  if (owner.addr_is_field) {
    void* value = nullptr;
    std::memcpy(&value, static_cast<const unsigned char*>(obj) + owner.addr_field_offset, sizeof(value));
    return value;
  }
  if (!invoke || !owner.addr_method) return nullptr;
  void* exception = nullptr;
  void* value = invoke(owner.addr_method, obj, nullptr, &exception);
  return exception ? nullptr : value;
}

void* contract_images(void*, void* obj) {
  ResolvedImageOwner owner;
  void* (*invoke)(const void*, void*, void**, void**) = nullptr;
  if (!owner_snapshot(obj, owner, invoke)) return nullptr;
  if (owner.img_is_field) {
    void* value = nullptr;
    std::memcpy(&value, static_cast<const unsigned char*>(obj) + owner.img_field_offset, sizeof(value));
    return value;
  }
  if (!invoke || !owner.img_method) return nullptr;
  void* exception = nullptr;
  void* value = invoke(owner.img_method, obj, nullptr, &exception);
  return exception ? nullptr : value;
}

const gtp_image_owner_contract kDeclarativeImageOwnerContract{
    nullptr, contract_address, contract_images};

void throw_java(JNIEnv* env, const char* type, const char* message) {
  if (!env || env->ExceptionCheck()) return;
  jclass klass = env->FindClass(type);
  if (klass) {
    env->ThrowNew(klass, message);
    env->DeleteLocalRef(klass);
  }
}

bool read_ascii(JNIEnv* env, jstring value, std::string& out) {
  out.clear();
  if (!value || env->GetStringLength(value) > 256) return false;
  const char* chars = env->GetStringUTFChars(value, nullptr);
  if (!chars) return false;
  out.assign(chars);
  env->ReleaseStringUTFChars(value, chars);
  return true;
}

bool read_utf16(JNIEnv* env, jstring value, std::u16string& out) {
  out.clear();
  if (!value || env->GetStringLength(value) > static_cast<jsize>(gtp_declarative_composers::kMaxPatternUnits)) return false;
  const jchar* chars = env->GetStringChars(value, nullptr);
  if (!chars) return false;
  const jsize length = env->GetStringLength(value);
  out.assign(reinterpret_cast<const char16_t*>(chars), static_cast<size_t>(length));
  env->ReleaseStringChars(value, chars);
  return true;
}

bool valid_identifier(const std::string& value, bool allow_empty) {
  if (value.empty()) return allow_empty;
  if (value.size() > 256) return false;
  return std::all_of(value.begin(), value.end(), [](unsigned char ch) {
    return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
        || ch == '_' || ch == '.' || ch == '+' || ch == '-';
  });
}

bool valid_id(const std::string& value) {
  if (value.empty() || value.size() > 95) return false;
  return std::all_of(value.begin(), value.end(), [](unsigned char ch) {
    return ch >= 33 && ch <= 126;
  });
}

bool allowed_builtin_type(const std::string& name, bool allow_void) {
  if (allow_void && name == "System.Void") return true;
  return name == "System.Boolean" || name == "System.Byte" || name == "System.Int32"
      || name == "System.UInt32" || name == "System.Int64" || name == "System.UInt64"
      || name == "System.IntPtr" || name == "System.String" || name == "System.Object";
}

bool parse_type_ref(JNIEnv* env, jobjectArray tuple, bool allow_void, TypeRefSpec& out) {
  if (!tuple || env->GetArrayLength(tuple) != 4) return false;
  std::string parts[4];
  for (jsize i = 0; i < 4; ++i) {
    auto item = static_cast<jstring>(env->GetObjectArrayElement(tuple, i));
    bool ok = read_ascii(env, item, parts[i]);
    if (item) env->DeleteLocalRef(item);
    if (!ok || env->ExceptionCheck()) return false;
  }
  out.assembly = std::move(parts[0]);
  out.namespace_name = std::move(parts[1]);
  out.name = std::move(parts[2]);
  if (parts[3] != "0" && parts[3] != "1") return false;
  out.is_array = (parts[3] == "1");
  if (out.is_builtin()) {
    return out.namespace_name.empty() && !out.is_array
        && allowed_builtin_type(out.name, allow_void);
  }
  return valid_identifier(out.assembly, false) && valid_identifier(out.namespace_name, true)
      && valid_identifier(out.name, false);
}

bool parse_param_list(JNIEnv* env, jobjectArray list, size_t max_params,
                      std::vector<TypeRefSpec>& out) {
  out.clear();
  if (!list) return false;
  const jsize count = env->GetArrayLength(list);
  if (count < 0 || static_cast<size_t>(count) > max_params) return false;
  out.reserve(static_cast<size_t>(count));
  for (jsize i = 0; i < count; ++i) {
    auto tuple = static_cast<jobjectArray>(env->GetObjectArrayElement(list, i));
    TypeRefSpec spec;
    bool ok = parse_type_ref(env, tuple, false, spec);
    if (tuple) env->DeleteLocalRef(tuple);
    if (!ok || env->ExceptionCheck()) return false;
    out.push_back(std::move(spec));
  }
  return true;
}

bool read_text_tuple(JNIEnv* env, jobjectArray tuple, size_t limit,
                     std::vector<std::u16string>& values) {
  if (!tuple || static_cast<size_t>(env->GetArrayLength(tuple)) > limit) return false;
  const jsize count = env->GetArrayLength(tuple);
  for (jsize i = 0; i < count; ++i) {
    auto item = static_cast<jstring>(env->GetObjectArrayElement(tuple, i));
    std::u16string value;
    const bool ok = read_utf16(env, item, value);
    if (item) env->DeleteLocalRef(item);
    if (!ok || env->ExceptionCheck()) return false;
    values.push_back(std::move(value));
  }
  return true;
}

bool capture_name(std::u16string_view name) {
  const auto alpha = [](char16_t ch) { return (ch >= u'A' && ch <= u'Z') || (ch >= u'a' && ch <= u'z'); };
  if (name.empty() || name.size() > 32 || !alpha(name[0])) return false;
  for (char16_t ch : name) {
    if (!alpha(ch) && !(ch >= u'0' && ch <= u'9') && ch != u'_') return false;
  }
  return true;
}

bool template_units(std::u16string_view text, size_t& value) {
  if (text.empty() || text.size() > 4) return false;
  value = 0;
  for (char16_t ch : text) {
    if (!gtp_declarative_composers::is_ascii_digit(ch)) return false;
    value = value * 10 + static_cast<size_t>(ch - u'0');
  }
  return value >= 1 && value <= gtp_declarative_composers::kMaxTextUnits;
}

bool template_part(const std::u16string& kind, const std::u16string& value,
                   const std::vector<std::u16string>& names, gtp_declarative_composers::Part& part) {
  if (kind == u"literal") {
    part.literal = value;
    return true;
  }
  if (kind != u"capture") return false;
  const auto found = std::find(names.begin(), names.end(), value);
  if (found == names.end()) return false;
  part.capture = static_cast<int>(found - names.begin());
  return true;
}

bool parse_template(JNIEnv* env, jobjectArray input, jobjectArray output,
                    gtp_declarative_composers::ComposerRule& rule) {
  using namespace gtp_declarative_composers;
  if (!input || !output) return false;
  const jsize inputs = env->GetArrayLength(input), outputs = env->GetArrayLength(output);
  if (inputs < 1 || inputs > static_cast<jsize>(kMaxSegments)
      || outputs < 1 || outputs > static_cast<jsize>(kMaxSegments)) return false;
  std::vector<std::u16string> names;
  for (jsize i = 0; i < inputs; ++i) {
    auto row = static_cast<jobjectArray>(env->GetObjectArrayElement(input, i));
    std::vector<std::u16string> tuple;
    const bool ok = read_text_tuple(env, row, 5, tuple);
    if (row) env->DeleteLocalRef(row);
    if (!ok) return false;
    Part part;
    if (tuple.size() == 2 && tuple[0] == u"literal") {
      part.literal = std::move(tuple[1]);
    } else if (tuple.size() == 5 && tuple[0] == u"capture") {
      if (!capture_name(tuple[1]) || names.size() >= kMaxCaptures
          || std::find(names.begin(), names.end(), tuple[1]) != names.end()) return false;
      Capture capture;
      if (tuple[2] == u"utf16") capture.charset = Charset::Utf16;
      else if (tuple[2] == u"asciiDigits") capture.charset = Charset::AsciiDigits;
      else return false;
      if (!template_units(tuple[3], capture.min_units) || !template_units(tuple[4], capture.max_units)) {
        return false;
      }
      part.capture = static_cast<int>(names.size());
      names.push_back(std::move(tuple[1]));
      rule.captures.push_back(capture);
    } else return false;
    rule.input.push_back(std::move(part));
  }
  for (jsize i = 0; i < outputs; ++i) {
    auto row = static_cast<jobjectArray>(env->GetObjectArrayElement(output, i));
    std::vector<std::u16string> tuple;
    const bool ok = read_text_tuple(env, row, 2 + 2 * kMaxSegments, tuple);
    if (row) env->DeleteLocalRef(row);
    if (!ok) return false;
    OutputSegment segment;
    if (tuple.size() == 2) {
      if (!template_part(tuple[0], tuple[1], names, segment.value)) return false;
    } else if (tuple.size() >= 4 && tuple.size() % 2 == 0 && tuple[0] == u"lookup") {
      if (tuple[1] != u"0" && tuple[1] != u"1") return false;
      segment.reserve_key = tuple[1] == u"1";
      for (size_t j = 2; j < tuple.size(); j += 2) {
        Part part;
        if (!template_part(tuple[j], tuple[j + 1], names, part)) return false;
        segment.lookup.push_back(std::move(part));
      }
    } else return false;
    rule.output.push_back(std::move(segment));
  }
  return true;
}

bool hooks_installed_locked() {
  if (active.load(std::memory_order_acquire) || prepared) return true;
  for (void* stub : table_stubs) if (stub != nullptr) return true;
  for (void* stub : image_stubs) if (stub != nullptr) return true;
  return false;
}

bool unhook_stubs_locked() {
  active.store(false, std::memory_order_release);
  prepared = false;
  bool removed = true;
  const auto remove = [&](void*& stub) {
    if (stub == nullptr) return;
    const int error = shadowhook_unhook(stub);
    if (error == 0) stub = nullptr;
    else {
      removed = false;
      std::snprintf(failure_detail, sizeof(failure_detail), "unhook errno=%d", error);
    }
  };
  for (void*& stub : table_stubs) remove(stub);
  for (void*& stub : image_stubs) remove(stub);
  // Failed stubs remain owned and block reconfiguration; their proxies are pass-through.
  if (!removed) {
    status_text = "rollback-failed";
    return false;
  }
  for (auto& flag : image_slot_removed) flag.store(false, std::memory_order_release);
  resolved_tables.clear();
  resolved_owners.clear();
  resolved_image_methods.clear();
  il2cpp_object_get_class = nullptr;
  il2cpp_class_is_assignable_from = nullptr;
  il2cpp_runtime_invoke = nullptr;
  return true;
}

bool is_duplicate_pointer(const std::vector<void*>& seen, void* pointer) {
  return std::find(seen.begin(), seen.end(), pointer) != seen.end();
}

struct LocalBindings {
  std::array<std::string, kMaxBindings> names{};
  gtp_il2cpp_metadata::Api::ReferenceType refs[kMaxBindings]{};
  size_t count = 0;

  template <typename FindClass>
  bool add(const TypeRefSpec& ref,
           const gtp_il2cpp_metadata::Api& meta,
           const FindClass& find_cls,
           std::string& out_type_name) {
    out_type_name = ref.full_type_name();
    if (ref.is_builtin()) return true;
    void* klass = find_cls(ref.assembly, ref.namespace_name, ref.name);
    if (!klass) return false;
    // Non-array value-type structs are rejected to guarantee AArch64 GP-register ABI uniformity.
    if (!ref.is_array && meta.value_type(klass)) return false;
    for (size_t i = 0; i < count; ++i) {
      if (names[i] == out_type_name) {
        return refs[i].klass == klass && refs[i].array == ref.is_array;
      }
    }
    if (count >= kMaxBindings) return false;
    names[count] = out_type_name;
    refs[count] = {names[count].c_str(), klass, ref.is_array};
    ++count;
    return true;
  }

  void bind(gtp_il2cpp_metadata::Api& query) const {
    query.reference_types = refs;
    query.reference_type_count = count;
  }
};

}  // namespace

namespace gtp_declarative_hooks {

void configure_table_hooks(JNIEnv* env,
                           jobjectArray ids,
                           jobjectArray assemblies,
                           jobjectArray namespaces,
                           jobjectArray classes,
                           jobjectArray methods,
                           jbooleanArray is_static,
                           jobjectArray return_types,
                           jobjectArray param_types) {
  if (!env || env->ExceptionCheck()) return;
  std::lock_guard<std::mutex> lock(config_mutex);
  if (hooks_installed_locked()) {
    throw_java(env, "java/lang/IllegalStateException",
               "Declarative table hooks cannot be reconfigured while active");
    return;
  }
  if (!ids || !assemblies || !namespaces || !classes || !methods || !is_static
      || !return_types || !param_types) {
    throw_java(env, "java/lang/IllegalArgumentException",
               "Declarative table hook arrays must not be null");
    return;
  }
  const jsize count = env->GetArrayLength(ids);
  if (count < 0 || static_cast<size_t>(count) > kMaxTableHooks
      || count != env->GetArrayLength(assemblies) || count != env->GetArrayLength(namespaces)
      || count != env->GetArrayLength(classes) || count != env->GetArrayLength(methods)
      || count != env->GetArrayLength(is_static) || count != env->GetArrayLength(return_types)
      || count != env->GetArrayLength(param_types)) {
    throw_java(env, "java/lang/IllegalArgumentException",
               "Declarative table hook array lengths differ or exceed limit");
    return;
  }
  std::vector<jboolean> static_flags(static_cast<size_t>(count));
  if (count > 0) {
    env->GetBooleanArrayRegion(is_static, 0, count, static_flags.data());
    if (env->ExceptionCheck()) return;
  }
  std::vector<TableHookSpec> next;
  next.reserve(static_cast<size_t>(count));
  for (jsize i = 0; i < count; ++i) {
    TableHookSpec spec;
    spec.is_static = (static_flags[static_cast<size_t>(i)] == JNI_TRUE);
    auto j_id = static_cast<jstring>(env->GetObjectArrayElement(ids, i));
    auto j_asm = static_cast<jstring>(env->GetObjectArrayElement(assemblies, i));
    auto j_ns = static_cast<jstring>(env->GetObjectArrayElement(namespaces, i));
    auto j_cls = static_cast<jstring>(env->GetObjectArrayElement(classes, i));
    auto j_mth = static_cast<jstring>(env->GetObjectArrayElement(methods, i));
    auto j_ret = static_cast<jstring>(env->GetObjectArrayElement(return_types, i));
    auto j_params = static_cast<jobjectArray>(env->GetObjectArrayElement(param_types, i));
    std::string ret_type;
    bool ok = read_ascii(env, j_id, spec.id)
        && read_ascii(env, j_asm, spec.assembly)
        && read_ascii(env, j_ns, spec.namespace_name)
        && read_ascii(env, j_cls, spec.class_name)
        && read_ascii(env, j_mth, spec.method_name)
        && read_ascii(env, j_ret, ret_type)
        && parse_param_list(env, j_params,
                            spec.is_static ? kMaxStaticParams : kMaxInstanceParams,
                            spec.param_types);
    if (j_id) env->DeleteLocalRef(j_id);
    if (j_asm) env->DeleteLocalRef(j_asm);
    if (j_ns) env->DeleteLocalRef(j_ns);
    if (j_cls) env->DeleteLocalRef(j_cls);
    if (j_mth) env->DeleteLocalRef(j_mth);
    if (j_ret) env->DeleteLocalRef(j_ret);
    if (j_params) env->DeleteLocalRef(j_params);
    if (env->ExceptionCheck()) return;
    ok = ok && valid_id(spec.id) && valid_identifier(spec.assembly, false)
        && valid_identifier(spec.namespace_name, true) && valid_identifier(spec.class_name, false)
        && valid_identifier(spec.method_name, false) && ret_type == "System.String";
    for (const TableHookSpec& existing : next) {
      if (existing.id == spec.id) ok = false;
    }
    if (!ok) {
      throw_java(env, "java/lang/IllegalArgumentException",
                 "Invalid declarative table hook specification");
      return;
    }
    next.push_back(std::move(spec));
  }
  table_specs.swap(next);
}

void configure_image_owners(JNIEnv* env,
                            jobjectArray owner_ids,
                            jobjectArray owner_assemblies,
                            jobjectArray owner_namespaces,
                            jobjectArray owner_classes,
                            jintArray addr_kinds,
                            jobjectArray addr_names,
                            jintArray img_kinds,
                            jobjectArray img_names,
                            jbooleanArray img_is_array,
                            jintArray method_owner_indices,
                            jobjectArray method_names,
                            jbooleanArray method_removed,
                            jobjectArray method_return_types,
                            jobjectArray method_param_types) {
  if (!env || env->ExceptionCheck()) return;
  std::lock_guard<std::mutex> lock(config_mutex);
  if (hooks_installed_locked()) {
    throw_java(env, "java/lang/IllegalStateException",
               "Declarative image owners cannot be reconfigured while active");
    return;
  }
  if (!owner_ids || !owner_assemblies || !owner_namespaces || !owner_classes || !addr_kinds
      || !addr_names || !img_kinds || !img_names || !img_is_array || !method_owner_indices
      || !method_names || !method_removed || !method_return_types || !method_param_types) {
    throw_java(env, "java/lang/IllegalArgumentException",
               "Declarative image owner arrays must not be null");
    return;
  }
  const jsize owner_count = env->GetArrayLength(owner_ids);
  const jsize method_count = env->GetArrayLength(method_names);
  if (owner_count < 0 || static_cast<size_t>(owner_count) > kMaxImageOwners
      || method_count < 0 || static_cast<size_t>(method_count) > kMaxImageMethods
      || owner_count != env->GetArrayLength(owner_assemblies)
      || owner_count != env->GetArrayLength(owner_namespaces)
      || owner_count != env->GetArrayLength(owner_classes)
      || owner_count != env->GetArrayLength(addr_kinds)
      || owner_count != env->GetArrayLength(addr_names)
      || owner_count != env->GetArrayLength(img_kinds)
      || owner_count != env->GetArrayLength(img_names)
      || owner_count != env->GetArrayLength(img_is_array)
      || method_count != env->GetArrayLength(method_owner_indices)
      || method_count != env->GetArrayLength(method_removed)
      || method_count != env->GetArrayLength(method_return_types)
      || method_count != env->GetArrayLength(method_param_types)) {
    throw_java(env, "java/lang/IllegalArgumentException",
               "Declarative image owner array lengths differ or exceed limit");
    return;
  }
  std::vector<jint> a_kinds(static_cast<size_t>(owner_count));
  std::vector<jint> i_kinds(static_cast<size_t>(owner_count));
  std::vector<jboolean> i_arrays(static_cast<size_t>(owner_count));
  if (owner_count > 0) {
    env->GetIntArrayRegion(addr_kinds, 0, owner_count, a_kinds.data());
    env->GetIntArrayRegion(img_kinds, 0, owner_count, i_kinds.data());
    env->GetBooleanArrayRegion(img_is_array, 0, owner_count, i_arrays.data());
    if (env->ExceptionCheck()) return;
  }
  std::vector<ImageOwnerSpec> next_owners;
  next_owners.reserve(static_cast<size_t>(owner_count));
  for (jsize i = 0; i < owner_count; ++i) {
    ImageOwnerSpec spec;
    const jint ak = a_kinds[static_cast<size_t>(i)];
    const jint ik = i_kinds[static_cast<size_t>(i)];
    spec.addr_is_field = (ak == 1);
    spec.img_is_field = (ik == 1);
    spec.img_is_array = (i_arrays[static_cast<size_t>(i)] == JNI_TRUE);
    auto j_id = static_cast<jstring>(env->GetObjectArrayElement(owner_ids, i));
    auto j_asm = static_cast<jstring>(env->GetObjectArrayElement(owner_assemblies, i));
    auto j_ns = static_cast<jstring>(env->GetObjectArrayElement(owner_namespaces, i));
    auto j_cls = static_cast<jstring>(env->GetObjectArrayElement(owner_classes, i));
    auto j_addr = static_cast<jstring>(env->GetObjectArrayElement(addr_names, i));
    auto j_img = static_cast<jstring>(env->GetObjectArrayElement(img_names, i));
    bool ok = (ak == 0 || ak == 1) && (ik == 0 || ik == 1)
        && read_ascii(env, j_id, spec.id)
        && read_ascii(env, j_asm, spec.assembly)
        && read_ascii(env, j_ns, spec.namespace_name)
        && read_ascii(env, j_cls, spec.class_name)
        && read_ascii(env, j_addr, spec.addr_name)
        && read_ascii(env, j_img, spec.img_name);
    if (j_id) env->DeleteLocalRef(j_id);
    if (j_asm) env->DeleteLocalRef(j_asm);
    if (j_ns) env->DeleteLocalRef(j_ns);
    if (j_cls) env->DeleteLocalRef(j_cls);
    if (j_addr) env->DeleteLocalRef(j_addr);
    if (j_img) env->DeleteLocalRef(j_img);
    if (env->ExceptionCheck()) return;
    ok = ok && valid_id(spec.id) && valid_identifier(spec.assembly, false)
        && valid_identifier(spec.namespace_name, true) && valid_identifier(spec.class_name, false)
        && valid_identifier(spec.addr_name, false) && valid_identifier(spec.img_name, false);
    for (const ImageOwnerSpec& existing : next_owners) {
      if (existing.id == spec.id) ok = false;
    }
    if (!ok) {
      throw_java(env, "java/lang/IllegalArgumentException",
                 "Invalid declarative image owner specification");
      return;
    }
    next_owners.push_back(std::move(spec));
  }

  std::vector<jint> m_owners(static_cast<size_t>(method_count));
  std::vector<jboolean> m_removed(static_cast<size_t>(method_count));
  if (method_count > 0) {
    env->GetIntArrayRegion(method_owner_indices, 0, method_count, m_owners.data());
    env->GetBooleanArrayRegion(method_removed, 0, method_count, m_removed.data());
    if (env->ExceptionCheck()) return;
  }
  std::vector<size_t> load_counts(next_owners.size(), 0);
  std::vector<size_t> unload_counts(next_owners.size(), 0);
  std::vector<ImageOwnerMethodSpec> next_methods;
  next_methods.reserve(static_cast<size_t>(method_count));
  for (jsize i = 0; i < method_count; ++i) {
    const jint owner_idx = m_owners[static_cast<size_t>(i)];
    if (owner_idx < 0 || static_cast<size_t>(owner_idx) >= next_owners.size()) {
      throw_java(env, "java/lang/IllegalArgumentException",
                 "Declarative image owner method index out of range");
      return;
    }
    ImageOwnerMethodSpec spec;
    spec.owner_index = static_cast<size_t>(owner_idx);
    spec.removed = (m_removed[static_cast<size_t>(i)] == JNI_TRUE);
    if (spec.removed) ++unload_counts[spec.owner_index];
    else ++load_counts[spec.owner_index];
    auto j_name = static_cast<jstring>(env->GetObjectArrayElement(method_names, i));
    auto j_ret = static_cast<jobjectArray>(env->GetObjectArrayElement(method_return_types, i));
    auto j_params = static_cast<jobjectArray>(env->GetObjectArrayElement(method_param_types, i));
    bool ok = read_ascii(env, j_name, spec.name)
        && parse_type_ref(env, j_ret, true, spec.return_type)
        && parse_param_list(env, j_params, kMaxInstanceParams, spec.param_types);
    if (j_name) env->DeleteLocalRef(j_name);
    if (j_ret) env->DeleteLocalRef(j_ret);
    if (j_params) env->DeleteLocalRef(j_params);
    if (env->ExceptionCheck()) return;
    if (!ok || !valid_identifier(spec.name, false)) {
      throw_java(env, "java/lang/IllegalArgumentException",
                 "Invalid declarative image owner method specification");
      return;
    }
    next_methods.push_back(std::move(spec));
  }
  for (size_t i = 0; i < next_owners.size(); ++i) {
    if (load_counts[i] < 1 || load_counts[i] > kMaxOwnerLoadMethods
        || unload_counts[i] > kMaxOwnerUnloadMethods) {
      throw_java(env, "java/lang/IllegalArgumentException",
                 "Declarative image owner load/unload method counts out of range");
      return;
    }
  }
  owner_specs.swap(next_owners);
  image_method_specs.swap(next_methods);
}

void configure_composers(JNIEnv* env,
                         jobjectArray ids,
                         jintArray kinds,
                         jobjectArray markers,
                         jobjectArray line_prefixes,
                         jintArray max_input_units,
                         jintArray max_output_units,
                         jobjectArray template_inputs,
                         jobjectArray template_outputs) {
  if (!env || env->ExceptionCheck()) return;
  std::lock_guard<std::mutex> lock(config_mutex);
  if (hooks_installed_locked()) {
    throw_java(env, "java/lang/IllegalStateException", "Declarative composers cannot be reconfigured while active");
    return;
  }
  if (!ids || !kinds || !markers || !line_prefixes || !max_input_units || !max_output_units
      || !template_inputs || !template_outputs) {
    throw_java(env, "java/lang/IllegalArgumentException", "Declarative composer arrays must not be null");
    return;
  }
  const jsize count = env->GetArrayLength(ids);
  if (count < 0 || static_cast<size_t>(count) > gtp_declarative_composers::kMaxComposers
      || count != env->GetArrayLength(kinds) || count != env->GetArrayLength(markers)
      || count != env->GetArrayLength(line_prefixes) || count != env->GetArrayLength(max_input_units)
      || count != env->GetArrayLength(max_output_units) || count != env->GetArrayLength(template_inputs)
      || count != env->GetArrayLength(template_outputs)) {
    throw_java(env, "java/lang/IllegalArgumentException", "Declarative composer array lengths differ or exceed limit");
    return;
  }
  std::vector<jint> raw_kinds(count), raw_inputs(count), raw_outputs(count);
  if (count > 0) {
    env->GetIntArrayRegion(kinds, 0, count, raw_kinds.data());
    env->GetIntArrayRegion(max_input_units, 0, count, raw_inputs.data());
    env->GetIntArrayRegion(max_output_units, 0, count, raw_outputs.data());
    if (env->ExceptionCheck()) return;
  }
  ComposerRules next;
  next.reserve(static_cast<size_t>(count));
  for (jsize i = 0; i < count; ++i) {
    gtp_declarative_composers::ComposerRule rule;
    auto j_id = static_cast<jstring>(env->GetObjectArrayElement(ids, i));
    auto j_marker = static_cast<jstring>(env->GetObjectArrayElement(markers, i));
    auto j_lines = static_cast<jobjectArray>(env->GetObjectArrayElement(line_prefixes, i));
    auto j_input = static_cast<jobjectArray>(env->GetObjectArrayElement(template_inputs, i));
    auto j_output = static_cast<jobjectArray>(env->GetObjectArrayElement(template_outputs, i));
    bool ok = raw_kinds[i] >= 0 && raw_kinds[i] <= 2 && raw_inputs[i] >= 1 && raw_outputs[i] >= 1
        && raw_inputs[i] <= static_cast<jint>(gtp_declarative_composers::kMaxTextUnits)
        && raw_outputs[i] <= static_cast<jint>(gtp_declarative_composers::kMaxTextUnits)
        && read_ascii(env, j_id, rule.id) && valid_id(rule.id)
        && read_utf16(env, j_marker, rule.marker)
        && read_text_tuple(env, j_lines, gtp_declarative_composers::kMaxLinePrefixes, rule.line_prefixes);
    rule.kind = static_cast<gtp_declarative_composers::Kind>(raw_kinds[i]);
    rule.max_input_units = static_cast<size_t>(raw_inputs[i]);
    rule.max_output_units = static_cast<size_t>(raw_outputs[i]);
    if (ok && rule.kind == gtp_declarative_composers::Kind::SegmentedTemplate) {
      ok = rule.marker.empty() && rule.line_prefixes.empty() && parse_template(env, j_input, j_output, rule);
    } else if (ok) {
      ok = j_input && j_output && env->GetArrayLength(j_input) == 0 && env->GetArrayLength(j_output) == 0
          && (rule.kind == gtp_declarative_composers::Kind::MarkerDigitsSuffix
              ? rule.line_prefixes.empty() : rule.marker.empty());
    }
    if (j_id) env->DeleteLocalRef(j_id);
    if (j_marker) env->DeleteLocalRef(j_marker);
    if (j_lines) env->DeleteLocalRef(j_lines);
    if (j_input) env->DeleteLocalRef(j_input);
    if (j_output) env->DeleteLocalRef(j_output);
    if (env->ExceptionCheck()) return;
    for (const auto& existing : next) if (existing.id == rule.id) ok = false;
    if (!ok || !gtp_declarative_composers::valid_rule(rule)) {
      throw_java(env, "java/lang/IllegalArgumentException", "Invalid declarative text composer specification");
      return;
    }
    next.push_back(std::move(rule));
  }
  std::atomic_store(&composer_rules, std::make_shared<const ComposerRules>(std::move(next)));
}

bool prepare(void* il2cpp_handle, char* error, size_t capacity) {
  if (!error || capacity == 0) return false;
  error[0] = '\0';
  std::lock_guard<std::mutex> lock(config_mutex);
  if (hooks_installed_locked()) {
    std::snprintf(error, capacity, "status=declarative-already-active");
    return false;
  }
  failure_detail[0] = '\0';
  if (table_specs.empty() && owner_specs.empty()) {
    status_text = composer_rules->empty() ? "empty" : "composers-only";
    prepared = true;
    return true;
  }
#if !defined(__aarch64__)
  std::snprintf(error, capacity, "status=declarative-unsupported-abi");
  status_text = "failed";
  return false;
#endif
  if (!il2cpp_handle) {
    std::snprintf(failure_detail, sizeof(failure_detail), "il2cpp-handle-null");
    std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
    status_text = "failed";
    return false;
  }

  gtp_il2cpp_metadata::Api metadata;
  if (!metadata.load(il2cpp_handle)) {
    std::snprintf(failure_detail, sizeof(failure_detail), "metadata-api");
    std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
    status_text = "failed";
    return false;
  }
  auto domain_get = reinterpret_cast<void* (*)()>(shadowhook_dlsym(il2cpp_handle, "il2cpp_domain_get"));
  auto assemblies = reinterpret_cast<const void** (*)(const void*, size_t*)>(
      shadowhook_dlsym(il2cpp_handle, "il2cpp_domain_get_assemblies"));
  auto assembly_image = reinterpret_cast<void* (*)(const void*)>(
      shadowhook_dlsym(il2cpp_handle, "il2cpp_assembly_get_image"));
  auto image_name = reinterpret_cast<const char* (*)(const void*)>(
      shadowhook_dlsym(il2cpp_handle, "il2cpp_image_get_name"));
  auto class_from_name = reinterpret_cast<void* (*)(const void*, const char*, const char*)>(
      shadowhook_dlsym(il2cpp_handle, "il2cpp_class_from_name"));
  auto obj_class = reinterpret_cast<void* (*)(void*)>(
      shadowhook_dlsym(il2cpp_handle, "il2cpp_object_get_class"));
  auto assignable = reinterpret_cast<bool (*)(void*, void*)>(
      shadowhook_dlsym(il2cpp_handle, "il2cpp_class_is_assignable_from"));
  auto invoke = reinterpret_cast<void* (*)(const void*, void*, void**, void**)>(
      shadowhook_dlsym(il2cpp_handle, "il2cpp_runtime_invoke"));
  auto class_generic = reinterpret_cast<bool (*)(const void*)>(
      shadowhook_dlsym(il2cpp_handle, "il2cpp_class_is_generic"));
  auto class_inflated = reinterpret_cast<bool (*)(const void*)>(
      shadowhook_dlsym(il2cpp_handle, "il2cpp_class_is_inflated"));
  auto instance_size = reinterpret_cast<uint32_t (*)(void*)>(
      shadowhook_dlsym(il2cpp_handle, "il2cpp_class_instance_size"));
  if (!domain_get || !assemblies || !assembly_image || !image_name || !class_from_name
      || !obj_class || !assignable || !invoke || !class_generic || !class_inflated || !instance_size) {
    std::snprintf(failure_detail, sizeof(failure_detail), "runtime-symbols");
    std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
    status_text = "failed";
    return false;
  }

  const auto find_class = [&](const std::string& asm_name, const std::string& ns,
                              const std::string& cls) -> void* {
    size_t count = 0;
    const void** all = assemblies(domain_get(), &count);
    if (!all) return nullptr;
    void* found = nullptr;
    for (size_t i = 0; i < count; ++i) {
      void* img = assembly_image(all[i]);
      const char* actual = img ? image_name(img) : nullptr;
      if (!actual || std::strcmp(actual, asm_name.c_str()) != 0) continue;
      if (found) return nullptr;
      found = img;
    }
    void* klass = found ? class_from_name(found, ns.c_str(), cls.c_str()) : nullptr;
    return klass && !class_generic(klass) && !class_inflated(klass) ? klass : nullptr;
  };

  std::vector<void*> seen_pointers;
  std::vector<ResolvedTableHook> next_tables;
  next_tables.reserve(table_specs.size());

  for (const TableHookSpec& spec : table_specs) {
    void* target_class = find_class(spec.assembly, spec.namespace_name, spec.class_name);
    if (!target_class || (!spec.is_static && metadata.value_type(target_class))) {
      std::snprintf(failure_detail, sizeof(failure_detail), "table-class:%s", spec.id.c_str());
      std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
      status_text = "failed";
      return false;
    }
    LocalBindings bindings;
    std::vector<std::string> param_name_storage;
    param_name_storage.reserve(spec.param_types.size());
    for (const TypeRefSpec& p : spec.param_types) {
      std::string type_name;
      if (!bindings.add(p, metadata, find_class, type_name)) {
        std::snprintf(failure_detail, sizeof(failure_detail), "table-param:%s", spec.id.c_str());
        std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
        status_text = "failed";
        return false;
      }
      param_name_storage.push_back(std::move(type_name));
    }
    const char* param_ptrs[kMaxStaticParams]{};
    for (size_t i = 0; i < param_name_storage.size(); ++i) {
      param_ptrs[i] = param_name_storage[i].c_str();
    }
    gtp_il2cpp_metadata::Api query = metadata;
    bindings.bind(query);
    const void* method = query.find_method(
        target_class, spec.method_name.c_str(), "System.String",
        param_name_storage.empty() ? nullptr : param_ptrs, param_name_storage.size(),
        spec.is_static, false, true, false);
    void* ptr = gtp_il2cpp_metadata::method_pointer(method);
    if (!ptr) {
      std::snprintf(failure_detail, sizeof(failure_detail), "table-method:%s", spec.id.c_str());
      std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
      status_text = "failed";
      return false;
    }
    if (is_duplicate_pointer(seen_pointers, ptr)) {
      std::snprintf(failure_detail, sizeof(failure_detail), "duplicate-pointer:%s", spec.id.c_str());
      std::snprintf(error, capacity, "status=declarative-duplicate-method-pointer detail=%s",
                    failure_detail);
      status_text = "failed";
      return false;
    }
    seen_pointers.push_back(ptr);
    const size_t arity = spec.is_static ? spec.param_types.size() : (spec.param_types.size() + 1U);
    next_tables.push_back({ptr, arity});
  }

  std::vector<ResolvedImageOwner> next_owners;
  std::vector<ResolvedImageMethod> next_image_methods;
  if (!owner_specs.empty()) {
    void* unity_image_class = find_class("UnityEngine.UI.dll", "UnityEngine.UI", "Image");
    if (!unity_image_class || metadata.value_type(unity_image_class)) {
      std::snprintf(failure_detail, sizeof(failure_detail), "unity-ui-image-class");
      std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
      status_text = "failed";
      return false;
    }
    next_owners.reserve(owner_specs.size());
    for (const ImageOwnerSpec& owner : owner_specs) {
      void* owner_class = find_class(owner.assembly, owner.namespace_name, owner.class_name);
      if (!owner_class || metadata.value_type(owner_class)) {
        std::snprintf(failure_detail, sizeof(failure_detail), "owner-class:%s", owner.id.c_str());
        std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
        status_text = "failed";
        return false;
      }
      for (const ResolvedImageOwner& existing : next_owners) {
        if (assignable(existing.klass, owner_class) || assignable(owner_class, existing.klass)) {
          std::snprintf(error, capacity, "status=declarative-overlapping-owners");
          status_text = "failed";
          return false;
        }
      }
      ResolvedImageOwner resolved;
      resolved.klass = owner_class;
      resolved.addr_is_field = owner.addr_is_field;
      resolved.img_is_field = owner.img_is_field;

      gtp_il2cpp_metadata::Api query = metadata;
      const char* img_type_name = owner.img_is_array
          ? "UnityEngine.UI.Image[]" : "UnityEngine.UI.Image";
      const gtp_il2cpp_metadata::Api::ReferenceType img_binding[] = {
          {img_type_name, unity_image_class, owner.img_is_array}};
      query.bind_reference_types(img_binding);

      if (owner.addr_is_field) {
        void* field = query.instance_field(owner_class, owner.addr_name.c_str(), "System.String");
        if (!field) {
          std::snprintf(failure_detail, sizeof(failure_detail), "owner-addr-field:%s", owner.id.c_str());
          std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
          status_text = "failed";
          return false;
        }
        size_t offset = query.field_offset(field);
        if (offset < query.object_header_size() || offset > INT32_MAX
            || offset + sizeof(void*) > instance_size(owner_class)) {
          std::snprintf(failure_detail, sizeof(failure_detail), "owner-addr-offset:%s", owner.id.c_str());
          std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
          status_text = "failed";
          return false;
        }
        resolved.addr_field_offset = static_cast<int32_t>(offset);
      } else {
        resolved.addr_method = query.find_method(
            owner_class, owner.addr_name.c_str(), "System.String", nullptr, 0,
            false, true, true, false);
        if (!resolved.addr_method) {
          std::snprintf(failure_detail, sizeof(failure_detail), "owner-addr-method:%s", owner.id.c_str());
          std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
          status_text = "failed";
          return false;
        }
      }

      if (owner.img_is_field) {
        void* field = query.instance_field(owner_class, owner.img_name.c_str(), img_type_name);
        if (!field) {
          std::snprintf(failure_detail, sizeof(failure_detail), "owner-images-field:%s", owner.id.c_str());
          std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
          status_text = "failed";
          return false;
        }
        size_t offset = query.field_offset(field);
        if (offset < query.object_header_size() || offset > INT32_MAX
            || offset + sizeof(void*) > instance_size(owner_class)) {
          std::snprintf(failure_detail, sizeof(failure_detail), "owner-images-offset:%s", owner.id.c_str());
          std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
          status_text = "failed";
          return false;
        }
        resolved.img_field_offset = static_cast<int32_t>(offset);
      } else {
        resolved.img_method = query.find_method(
            owner_class, owner.img_name.c_str(), img_type_name, nullptr, 0,
            false, true, true, false);
        if (!resolved.img_method) {
          std::snprintf(failure_detail, sizeof(failure_detail), "owner-images-method:%s", owner.id.c_str());
          std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
          status_text = "failed";
          return false;
        }
      }
      next_owners.push_back(resolved);
    }

    next_image_methods.reserve(image_method_specs.size());
    for (const ImageOwnerMethodSpec& m : image_method_specs) {
      const ImageOwnerSpec& owner = owner_specs[m.owner_index];
      void* owner_class = next_owners[m.owner_index].klass;
      LocalBindings bindings;
      std::string return_name;
      if (!bindings.add(m.return_type, metadata, find_class, return_name)) {
        std::snprintf(failure_detail, sizeof(failure_detail), "owner-ret:%s:%s",
                      owner.id.c_str(), m.name.c_str());
        std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
        status_text = "failed";
        return false;
      }
      std::vector<std::string> param_name_storage;
      param_name_storage.reserve(m.param_types.size());
      for (const TypeRefSpec& p : m.param_types) {
        std::string type_name;
        if (!bindings.add(p, metadata, find_class, type_name)) {
          std::snprintf(failure_detail, sizeof(failure_detail), "owner-param:%s:%s",
                        owner.id.c_str(), m.name.c_str());
          std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
          status_text = "failed";
          return false;
        }
        param_name_storage.push_back(std::move(type_name));
      }
      const char* param_ptrs[kMaxInstanceParams]{};
      for (size_t i = 0; i < param_name_storage.size(); ++i) {
        param_ptrs[i] = param_name_storage[i].c_str();
      }
      gtp_il2cpp_metadata::Api query = metadata;
      bindings.bind(query);
      const void* method = query.find_method(
          owner_class, m.name.c_str(), return_name.c_str(),
          param_name_storage.empty() ? nullptr : param_ptrs, param_name_storage.size(),
          false, false, true, false);
      void* ptr = gtp_il2cpp_metadata::method_pointer(method);
      if (!ptr) {
        std::snprintf(failure_detail, sizeof(failure_detail), "owner-method:%s:%s",
                      owner.id.c_str(), m.name.c_str());
        std::snprintf(error, capacity, "status=declarative-resolve-failed detail=%s", failure_detail);
        status_text = "failed";
        return false;
      }
      if (is_duplicate_pointer(seen_pointers, ptr)) {
        std::snprintf(failure_detail, sizeof(failure_detail), "duplicate-pointer:%s:%s",
                      owner.id.c_str(), m.name.c_str());
        std::snprintf(error, capacity, "status=declarative-duplicate-method-pointer detail=%s",
                      failure_detail);
        status_text = "failed";
        return false;
      }
      seen_pointers.push_back(ptr);
      const bool returns_void = (m.return_type.is_builtin() && m.return_type.name == "System.Void");
      next_image_methods.push_back({ptr, m.param_types.size() + 1U, m.removed, returns_void});
    }
  }

  il2cpp_object_get_class = obj_class;
  il2cpp_class_is_assignable_from = assignable;
  il2cpp_runtime_invoke = invoke;
  resolved_tables.swap(next_tables);
  resolved_owners.swap(next_owners);
  resolved_image_methods.swap(next_image_methods);
  prepared = true;
  status_text = "prepared";
  return true;
}

bool install(char* error, size_t capacity) {
  if (!error || capacity == 0) return false;
  error[0] = '\0';
  std::lock_guard<std::mutex> lock(config_mutex);
  if (!prepared || active.load(std::memory_order_acquire)) {
    std::snprintf(error, capacity, "declarative-not-prepared-or-active");
    return false;
  }
  if (resolved_tables.empty() && resolved_image_methods.empty()) {
    status_text = composer_rules->empty() ? "empty" : "composers-only";
    active.store(++epoch_serial, std::memory_order_release);
    return true;
  }
  for (auto& counter : table_slot_calls) counter.store(0, std::memory_order_release);
  for (auto& counter : image_slot_calls) counter.store(0, std::memory_order_release);
  compose_hits.store(0, std::memory_order_release);

  for (size_t i = 0; i < resolved_tables.size(); ++i) {
    const ResolvedTableHook& hook = resolved_tables[i];
    void* proxy = kTableProxies[i][hook.arity];
    void* stub = shadowhook_hook_func_addr(hook.method_pointer, proxy, nullptr);
    if (!stub) {
      const int err = shadowhook_get_errno();
      std::snprintf(failure_detail, sizeof(failure_detail), "table-hook:%zu errno=%d", i, err);
      std::snprintf(error, capacity, "%s", failure_detail);
      if (unhook_stubs_locked()) status_text = "failed";
      return false;
    }
    table_stubs[i] = stub;
  }

  for (size_t i = 0; i < resolved_image_methods.size(); ++i) {
    const ResolvedImageMethod& hook = resolved_image_methods[i];
    image_slot_removed[i].store(hook.removed, std::memory_order_release);
    void* proxy = hook.returns_void
        ? kImageVoidProxies[i][hook.arity - 1U]
        : kImageWordProxies[i][hook.arity - 1U];
    void* stub = shadowhook_hook_func_addr(hook.method_pointer, proxy, nullptr);
    if (!stub) {
      const int err = shadowhook_get_errno();
      std::snprintf(failure_detail, sizeof(failure_detail), "image-owner-hook:%zu errno=%d", i, err);
      std::snprintf(error, capacity, "%s", failure_detail);
      if (unhook_stubs_locked()) status_text = "failed";
      return false;
    }
    image_stubs[i] = stub;
  }

  active.store(++epoch_serial, std::memory_order_release);
  status_text = "installed";
  return true;
}

void unhook() {
  std::lock_guard<std::mutex> lock(config_mutex);
  if (!unhook_stubs_locked()) return;
  if (std::strcmp(status_text, "failed") != 0) status_text = "stopped";
}

void uninstall() {
  std::lock_guard<std::mutex> lock(config_mutex);
  if (!unhook_stubs_locked()) return;
  table_specs.clear();
  owner_specs.clear();
  image_method_specs.clear();
  std::atomic_store(&composer_rules, std::make_shared<const ComposerRules>());
  for (auto& counter : table_slot_calls) counter.store(0, std::memory_order_release);
  for (auto& counter : image_slot_calls) counter.store(0, std::memory_order_release);
  compose_hits.store(0, std::memory_order_release);
  failure_detail[0] = '\0';
  status_text = "not-installed";
}

bool is_composition_key(const uint16_t* text, size_t size) {
  if (!text) return false;
  const auto rules = std::atomic_load(&composer_rules);
  return gtp_declarative_composers::is_composition_key(
      *rules, std::u16string_view(reinterpret_cast<const char16_t*>(text), size));
}

size_t compose(const uint16_t* text,
               size_t size,
               gtp_context_lookup_fn lookup,
               void* lookup_ctx,
               uint16_t* out,
               size_t capacity) {
  if (!text || !out || !lookup || capacity == 0) return 0;
  const auto rules = std::atomic_load(&composer_rules);
  const size_t written = gtp_declarative_composers::compose(
      *rules,
      std::u16string_view(reinterpret_cast<const char16_t*>(text), size),
      reinterpret_cast<char16_t*>(out),
      capacity,
      [lookup, lookup_ctx](std::u16string_view key) -> std::u16string_view {
        const gtp_u16_view found = lookup(
            lookup_ctx, reinterpret_cast<const uint16_t*>(key.data()), key.size());
        return (found.data && found.size != 0)
            ? std::u16string_view(reinterpret_cast<const char16_t*>(found.data), found.size)
            : std::u16string_view{};
      });
  if (written != 0) compose_hits.fetch_add(1, std::memory_order_relaxed);
  return written;
}

const gtp_image_owner_contract* image_owner() {
  std::lock_guard<std::mutex> lock(config_mutex);
  return resolved_owners.empty() ? nullptr : &kDeclarativeImageOwnerContract;
}

void state(char* output, size_t capacity) {
  if (!output || capacity == 0) return;
  std::lock_guard<std::mutex> lock(config_mutex);
  unsigned long long table_calls_total = 0;
  for (size_t i = 0; i < kMaxTableHooks; ++i) {
    table_calls_total += table_slot_calls[i].load(std::memory_order_acquire);
  }
  unsigned long long image_calls_total = 0;
  for (size_t i = 0; i < kMaxImageMethods; ++i) {
    image_calls_total += image_slot_calls[i].load(std::memory_order_acquire);
  }
  std::snprintf(
      output, capacity,
      "declStatus=%s declTableHooks=%zu declImageOwners=%zu declImageMethods=%zu "
      "declComposers=%zu declTableCalls=%llu declImageEvents=%llu declComposeHits=%llu "
      "declFailure=%s",
      status_text, table_specs.size(), owner_specs.size(), image_method_specs.size(),
      composer_rules->size(), table_calls_total, image_calls_total,
      compose_hits.load(std::memory_order_acquire),
      failure_detail[0] ? failure_detail : "none");
}

}  // namespace gtp_declarative_hooks
