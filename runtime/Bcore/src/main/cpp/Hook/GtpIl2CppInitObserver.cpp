#include "GtpIl2CppInitObserver.h"

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <sys/syscall.h>
#include <unistd.h>
#include "shadowhook.h"

namespace {
using init_utf8_t = int (*)(const char*);
using init_utf16_t = int (*)(const uint16_t*);

std::atomic<bool> initialized{false};
std::atomic<unsigned long long> utf8_calls{0};
std::atomic<unsigned long long> utf16_calls{0};
std::atomic<unsigned long long> successful_calls{0};
std::atomic<pid_t> last_tid{0};
void* utf8_stub = nullptr;
void* utf16_stub = nullptr;
constexpr size_t kPathCapacity = 768;
char observed_library_path[kPathCapacity]{};

void record_result(int result) {
  if (result == 0) return;
  initialized.store(true, std::memory_order_release);
  successful_calls.fetch_add(1, std::memory_order_relaxed);
  last_tid.store(static_cast<pid_t>(syscall(SYS_gettid)), std::memory_order_relaxed);
}

int proxy_utf8(const char* domain_name) {
  SHADOWHOOK_STACK_SCOPE();
  utf8_calls.fetch_add(1, std::memory_order_relaxed);
  int result = SHADOWHOOK_CALL_PREV(proxy_utf8, domain_name);
  record_result(result);
  return result;
}

int proxy_utf16(const uint16_t* domain_name) {
  SHADOWHOOK_STACK_SCOPE();
  utf16_calls.fetch_add(1, std::memory_order_relaxed);
  int result = SHADOWHOOK_CALL_PREV(proxy_utf16, domain_name);
  record_result(result);
  return result;
}

void reset_state() {
  initialized.store(false, std::memory_order_release);
  utf8_calls.store(0, std::memory_order_release);
  utf16_calls.store(0, std::memory_order_release);
  successful_calls.store(0, std::memory_order_release);
  last_tid.store(0, std::memory_order_release);
  observed_library_path[0] = '\0';
}
}

namespace gtp_il2cpp_init {
jstring prepare(JNIEnv* env, jstring library_path) {
  if (utf8_stub != nullptr || utf16_stub != nullptr) {
    return env->NewStringUTF("status=reused symbols=il2cpp_init,il2cpp_init_utf16");
  }
  reset_state();
  const char* path = env->GetStringUTFChars(library_path, nullptr);
  if (path != nullptr) {
    std::strncpy(observed_library_path, path, kPathCapacity - 1U);
    observed_library_path[kPathCapacity - 1U] = '\0';
  }
  env->ReleaseStringUTFChars(library_path, path);
  return env->NewStringUTF("status=prepared symbols=il2cpp_init,il2cpp_init_utf16");
}

void activate_loaded(const char* library_path) {
  if (utf8_stub != nullptr || utf16_stub != nullptr) return;
  if (library_path != nullptr && library_path[0] != '\0') {
    std::strncpy(observed_library_path, library_path, kPathCapacity - 1U);
    observed_library_path[kPathCapacity - 1U] = '\0';
  }
  utf8_stub = shadowhook_hook_sym_name(
      observed_library_path, "il2cpp_init", reinterpret_cast<void*>(proxy_utf8), nullptr);
  utf16_stub = shadowhook_hook_sym_name(
      observed_library_path, "il2cpp_init_utf16", reinterpret_cast<void*>(proxy_utf16), nullptr);
  if (utf8_stub == nullptr || utf16_stub == nullptr) {
    if (utf8_stub != nullptr) shadowhook_unhook(utf8_stub);
    if (utf16_stub != nullptr) shadowhook_unhook(utf16_stub);
    utf8_stub = nullptr;
    utf16_stub = nullptr;
  }
}

jstring state(JNIEnv* env) {
  char message[256];
  std::snprintf(message, sizeof(message),
                "status=%s utf8Calls=%llu utf16Calls=%llu successfulCalls=%llu lastTid=%d",
                ready() ? "ready" : (utf8_stub != nullptr ? "waiting" : "disabled"),
                utf8_calls.load(std::memory_order_acquire),
                utf16_calls.load(std::memory_order_acquire),
                successful_calls.load(std::memory_order_acquire),
                last_tid.load(std::memory_order_acquire));
  return env->NewStringUTF(message);
}

bool ready() {
  return initialized.load(std::memory_order_acquire);
}

void uninstall() {
  if (utf8_stub != nullptr) shadowhook_unhook(utf8_stub);
  if (utf16_stub != nullptr) shadowhook_unhook(utf16_stub);
  utf8_stub = nullptr;
  utf16_stub = nullptr;
  reset_state();
}
}
