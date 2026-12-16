#include "GtpEngineModuleApi.h"
#include "GtpIl2CppImageOverlay.h"
#include "GtpIl2CppMetadata.h"
#include "GtpIl2CppTextHook.h"
#include "GtpIl2CppInitObserver.h"
#include "GtpLibraryIdentity.h"

#include <array>
#include <atomic>
#include <climits>
#include <cstring>
#include <mutex>
#include "shadowhook.h"

namespace {
constexpr size_t kMaxRegistrations = 16;
constexpr size_t kMaxBindings = 32;
struct ReadyCallback { gtp_ready_fn fn; void* user; };
std::mutex registration_mutex;
std::array<ReadyCallback, kMaxRegistrations> callbacks{};
std::array<gtp_text_composer, kMaxRegistrations> composers{};
size_t callback_count = 0, composer_count = 0;
gtp_image_owner_contract owner{};
bool registration_closed = false;
std::atomic<bool> ready{false};
void* il2cpp_handle = nullptr;
gtp_library::Identity module_identity;
gtp_il2cpp_metadata::Api metadata;
void* (*domain_get)() = nullptr;
const void** (*assemblies)(const void*, size_t*) = nullptr;
void* (*assembly_image)(const void*) = nullptr;
const char* (*image_name)(const void*) = nullptr;
void* (*class_from_name)(const void*, const char*, const char*) = nullptr;

int on_ready(gtp_ready_fn fn, void* user) {
  std::lock_guard<std::mutex> lock(registration_mutex);
  if (registration_closed) return GTP_ERR_STATE;
  if (!fn) return GTP_ERR_ARGUMENT;
  if (callback_count == callbacks.size()) return GTP_ERR_CAPACITY;
  callbacks[callback_count++] = {fn, user};
  return GTP_OK;
}
int register_composer(const gtp_text_composer* composer) {
  std::lock_guard<std::mutex> lock(registration_mutex);
  if (registration_closed) return GTP_ERR_STATE;
  if (!composer || !composer->is_composition_key || !composer->compose) return GTP_ERR_ARGUMENT;
  if (composer_count == composers.size()) return GTP_ERR_CAPACITY;
  composers[composer_count++] = *composer;
  return GTP_OK;
}
int register_owner(const gtp_image_owner_contract* contract) {
  std::lock_guard<std::mutex> lock(registration_mutex);
  if (registration_closed) return GTP_ERR_STATE;
  if (!contract || !contract->address || !contract->images) return GTP_ERR_ARGUMENT;
  if (owner.address) return GTP_ERR_CAPACITY;
  owner = *contract;
  return GTP_OK;
}
void* symbol(const char* name) {
  return ready.load(std::memory_order_acquire) && module_identity.process == getpid() && name
      ? shadowhook_dlsym(il2cpp_handle, name) : nullptr;
}
void* find_class(const char* assembly, const char* ns, const char* name) {
  if (!ready.load(std::memory_order_acquire) || module_identity.process != getpid()
      || !assembly || !ns || !name) return nullptr;
  size_t count = 0;
  const void** all = assemblies(domain_get(), &count);
  if (!all) return nullptr;
  void* found = nullptr;
  for (size_t i = 0; i < count; ++i) {
    void* image = assembly_image(all[i]);
    const char* actual = image ? image_name(image) : nullptr;
    if (!actual || std::strcmp(actual, assembly) != 0) continue;
    if (found) return nullptr;
    found = image;
  }
  return found ? class_from_name(found, ns, name) : nullptr;
}
// 每次调用的绑定放在栈上；共享元数据表不被改写，可并发解析。
bool bind_types(gtp_il2cpp_metadata::Api& query,
                gtp_il2cpp_metadata::Api::ReferenceType* types,
                const gtp_type_binding* bindings, size_t count) {
  if (count > kMaxBindings || (count && !bindings)) return false;
  for (size_t i = 0; i < count; ++i) {
    if (!bindings[i].type_name || !bindings[i].klass) return false;
    types[i] = {bindings[i].type_name, bindings[i].klass, bindings[i].array != 0};
  }
  query.reference_types = types;
  query.reference_type_count = count;
  return true;
}
const void* find_method(void* klass, const char* name, const char* result,
                        const char* const* parameters, size_t count, int is_static,
                        const gtp_type_binding* bindings, size_t binding_count) {
  if (!ready.load(std::memory_order_acquire) || module_identity.process != getpid()
      || count > UINT32_MAX || (count && !parameters)) return nullptr;
  for (size_t i = 0; i < count; ++i) if (!parameters[i]) return nullptr;
  auto query = metadata;
  gtp_il2cpp_metadata::Api::ReferenceType types[kMaxBindings];
  if (!bind_types(query, types, bindings, binding_count)) return nullptr;
  // 不回退父类，不直接调用共享泛型或值类型接收者。
  return query.find_method(klass, name, result, parameters, count, is_static != 0,
                           false, true, false);
}
void* method_pointer(const void* method) {
  return ready.load(std::memory_order_acquire) && module_identity.process == getpid()
      ? gtp_il2cpp_metadata::method_pointer(method) : nullptr;
}
int32_t instance_field_offset(void* klass, const char* name, const char* type,
                              const gtp_type_binding* bindings, size_t binding_count) {
  if (!ready.load(std::memory_order_acquire) || module_identity.process != getpid() || !klass || !name || !type
      || metadata.value_type(klass)) return -1;
  auto query = metadata;
  gtp_il2cpp_metadata::Api::ReferenceType types[kMaxBindings];
  if (!bind_types(query, types, bindings, binding_count)) return -1;
  void* field = query.instance_field(klass, name, type);
  if (!field) return -1;
  size_t offset = query.field_offset(field);
  return offset >= query.object_header_size() && offset <= INT32_MAX
      ? static_cast<int32_t>(offset) : -1;
}
void* hook(void* target, void* proxy) {
  if (!ready.load(std::memory_order_acquire) || module_identity.process != getpid() || !target || !proxy) return nullptr;
  return shadowhook_hook_func_addr(target, proxy, nullptr);
}
const gtp_engine_api_v1 engine_api = {
    GTP_ENGINE_API_VERSION, sizeof(gtp_engine_api_v1),
    on_ready, register_composer, register_owner,
    symbol, find_class, find_method, method_pointer, instance_field_offset,
    hook, shadowhook_unhook, shadowhook_get_prev_func, shadowhook_pop_stack,
    gtp_il2cpp_text::translate_table, gtp_il2cpp_images::image_owner_event};
} // namespace

namespace gtp_engine_modules {
const gtp_engine_api_v1* api() { return &engine_api; }

bool prepare(void* handle, const char* path) {
  if (!gtp_il2cpp_init::ready_for(path)) return false;
  std::lock_guard<std::mutex> lock(registration_mutex);
  gtp_library::Identity identity;
  int error = 0;
  if (!gtp_library::identify(path, identity, error)) return false;
  if (il2cpp_handle) return gtp_library::same(module_identity, identity);
  if (!handle || !gtp_library::owns_address(
          shadowhook_dlsym(handle, "il2cpp_domain_get_assemblies"), identity, error)
      || !metadata.load(handle)) return false;
#define LOAD(member, name) \
  member = reinterpret_cast<decltype(member)>(shadowhook_dlsym(handle, name)); \
  if (!member) return false;
  LOAD(domain_get, "il2cpp_domain_get")
  LOAD(assemblies, "il2cpp_domain_get_assemblies")
  LOAD(assembly_image, "il2cpp_assembly_get_image")
  LOAD(image_name, "il2cpp_image_get_name")
  LOAD(class_from_name, "il2cpp_class_from_name")
#undef LOAD
  il2cpp_handle = shadowhook_dlopen(path);
  if (!il2cpp_handle) return false;
  if (!gtp_library::owns_address(shadowhook_dlsym(il2cpp_handle, "il2cpp_domain_get_assemblies"), identity, error)) {
    shadowhook_dlclose(il2cpp_handle);
    il2cpp_handle = nullptr;
    return false;
  }
  module_identity = identity;
  registration_closed = true;
  return true;
}
void notify_ready() {
  // Hook 安装入口串行执行；回调可调用解析/Hook API，但不可再注册。
  if (!il2cpp_handle || module_identity.process != getpid()) return;
  if (ready.exchange(true, std::memory_order_acq_rel)) return;
  for (size_t i = 0; i < callback_count; ++i) callbacks[i].fn(callbacks[i].user, il2cpp_handle);
}
bool is_composition_key(const uint16_t* text, size_t size) {
  for (size_t i = 0; i < composer_count; ++i) {
    if (composers[i].is_composition_key(composers[i].user, text, size)) return true;
  }
  return false;
}
size_t compose(const uint16_t* text, size_t size, gtp_context_lookup_fn lookup,
               void* lookup_ctx, uint16_t* out, size_t capacity) {
  for (size_t i = 0; i < composer_count; ++i) {
    size_t written = composers[i].compose(composers[i].user, text, size, lookup, lookup_ctx, out, capacity);
    if (written != 0) return written <= capacity ? written : 0;
  }
  return 0;
}
const gtp_image_owner_contract* image_owner() { return owner.address ? &owner : nullptr; }
} // namespace gtp_engine_modules
