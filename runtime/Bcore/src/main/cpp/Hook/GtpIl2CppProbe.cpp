#include "GtpIl2CppProbe.h"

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
domain_get_assemblies_t original = nullptr;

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
  if (hook_stub != nullptr || library_path == nullptr || library_path[0] == '\0') return;
  hook_stub = shadowhook_hook_sym_name(
      library_path, "il2cpp_domain_get_assemblies",
      reinterpret_cast<void*>(proxy), reinterpret_cast<void**>(&original));
  if (hook_stub == nullptr) return;
  calls.store(0, std::memory_order_release);
  exits.store(0, std::memory_order_release);
  max_depth.store(0, std::memory_order_release);
  last_tid.store(0, std::memory_order_release);
}

jstring state(JNIEnv* env) {
  char message[256];
  std::snprintf(message, sizeof(message),
                "status=%s calls=%llu exits=%llu maxDepth=%u currentDepth=%u lastTid=%d",
                hook_stub == nullptr ? "disabled" : "installed",
                calls.load(std::memory_order_acquire),
                exits.load(std::memory_order_acquire),
                max_depth.load(std::memory_order_acquire), depth,
                last_tid.load(std::memory_order_acquire));
  return env->NewStringUTF(message);
}

void uninstall() {
  if (hook_stub != nullptr) shadowhook_unhook(hook_stub);
  hook_stub = nullptr;
  original = nullptr;
  calls.store(0, std::memory_order_release);
  exits.store(0, std::memory_order_release);
  max_depth.store(0, std::memory_order_release);
  last_tid.store(0, std::memory_order_release);
  depth = 0;
}
}
