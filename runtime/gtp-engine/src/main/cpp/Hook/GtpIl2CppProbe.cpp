#include "GtpIl2CppProbe.h"
#include "GtpIl2CppInitObserver.h"
#include "GtpLibraryIdentity.h"
#include <dlfcn.h>
#include <mutex>

#include <atomic>
#include <cstddef>
#include <cstdio>
#include <sys/syscall.h>
#include <unistd.h>
#include "shadowhook.h"

namespace {
using domain_get_assemblies_t = const void** (*)(const void*, size_t*);
std::atomic<unsigned long long> calls{0};
std::atomic<unsigned long long> exits{0};
std::atomic<unsigned int> max_depth{0};
std::atomic<pid_t> last_tid{0};
thread_local unsigned int depth = 0;
void* hook_stub = nullptr;
std::mutex probe_mutex;
gtp_library::Identity probe_identity;

const void** proxy(const void* domain, size_t* count) {
  SHADOWHOOK_STACK_SCOPE();
  unsigned int current = ++depth;
  unsigned int observed = max_depth.load(std::memory_order_relaxed);
  while (current > observed && !max_depth.compare_exchange_weak(observed, current)) {}
  calls.fetch_add(1, std::memory_order_relaxed);
  last_tid.store(static_cast<pid_t>(syscall(SYS_gettid)), std::memory_order_relaxed);
  const void** result = SHADOWHOOK_CALL_PREV(proxy, domain, count);
  exits.fetch_add(1, std::memory_order_relaxed);
  --depth;
  return result;
}

}
namespace gtp_il2cpp_probe {
void activate_loaded(const char* library_path) {
  if (!gtp_il2cpp_init::ready_for(library_path)) return;
  std::lock_guard<std::mutex> lock(probe_mutex);
  if (hook_stub != nullptr) return;
  int error = 0;
  if (!gtp_library::identify(library_path, probe_identity, error)) return;
  void* handle = shadowhook_dlopen(library_path);
  if (!handle) return;
  void* address = shadowhook_dlsym(handle, "il2cpp_domain_get_assemblies");
  const bool owns = gtp_library::owns_address(address, probe_identity, error);
  calls.store(0, std::memory_order_release);
  exits.store(0, std::memory_order_release);
  max_depth.store(0, std::memory_order_release);
  last_tid.store(0, std::memory_order_release);
  if (owns) hook_stub = shadowhook_hook_func_addr(address, reinterpret_cast<void*>(proxy), nullptr);
  shadowhook_dlclose(handle);
}

jstring state(JNIEnv* env) {
  std::lock_guard<std::mutex> lock(probe_mutex);
  char message[256];
  std::snprintf(message, sizeof(message),
                "status=%s calls=%llu exits=%llu maxDepth=%u currentDepth=%u lastTid=%d",
                hook_stub == nullptr || probe_identity.process != getpid() ? "disabled" : "installed",
                calls.load(std::memory_order_acquire),
                exits.load(std::memory_order_acquire),
                max_depth.load(std::memory_order_acquire), depth,
                last_tid.load(std::memory_order_acquire));
  return env->NewStringUTF(message);
}

void uninstall() {
  std::lock_guard<std::mutex> lock(probe_mutex);
  if (hook_stub != nullptr && shadowhook_unhook(hook_stub) != 0) return;
  hook_stub = nullptr;
  probe_identity = {};
  calls.store(0, std::memory_order_release);
  exits.store(0, std::memory_order_release);
  max_depth.store(0, std::memory_order_release);
  last_tid.store(0, std::memory_order_release);
  depth = 0;
}
}
