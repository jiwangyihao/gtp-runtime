#include "GtpIl2CppInitObserver.h"
#include "GtpLibraryIdentity.h"

#include <atomic>
#include <cerrno>
#include <cstdint>
#include <dlfcn.h>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>
#include "shadowhook.h"

namespace {
std::atomic<uint64_t> initialized_generation{0};
std::atomic<bool> observing{false};
std::atomic<pid_t> admitted_process{0};
std::atomic<uint64_t> generation{0};
std::atomic<unsigned long long> utf8_calls{0};
std::atomic<unsigned long long> utf16_calls{0};
std::atomic<unsigned long long> successful_calls{0};
std::atomic<pid_t> last_tid{0};
void* utf8_stub = nullptr;
void* utf16_stub = nullptr;
constexpr size_t kPathCapacity = gtp_library::kPathCapacity;
using FileIdentity = gtp_library::Identity;
std::mutex observer_mutex;
bool prepared = false;
FileIdentity prepared_identity, loaded_identity;
char prepared_library_path[kPathCapacity]{};
char loaded_library_path[kPathCapacity]{};
const char* diagnostic_phase = "none";
const char* diagnostic = "unprepared";
int path_error = 0;
int utf8_hook_error = 0;
int utf16_hook_error = 0;

bool read_identity(const char* path, FileIdentity& identity) {
  if (gtp_library::identify(path, identity, path_error)) return true;
  diagnostic = path_error == EINVAL ? "path-invalid" : "stat-failed";
  return false;
}

bool same_file(const FileIdentity& first, const FileIdentity& second) {
  return gtp_library::same(first, second);
}

void* owned_symbol(void* handle, const char* name) {
  void* address = shadowhook_dlsym(handle, name);
  if (!gtp_library::owns_address(address, prepared_identity, path_error)) return nullptr;
  return address;
}

void record_result(int result, uint64_t call_generation) {
  if (result == 0 || !observing.load(std::memory_order_acquire)
      || admitted_process.load(std::memory_order_acquire) != getpid()
      || call_generation != generation.load(std::memory_order_acquire)) return;
  initialized_generation.store(call_generation, std::memory_order_release);
  successful_calls.fetch_add(1, std::memory_order_relaxed);
  last_tid.store(static_cast<pid_t>(syscall(SYS_gettid)), std::memory_order_relaxed);
}

int proxy_utf8(const char* domain_name) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t call_generation = generation.load(std::memory_order_acquire);
  utf8_calls.fetch_add(1, std::memory_order_relaxed);
  int result = SHADOWHOOK_CALL_PREV(proxy_utf8, domain_name);
  record_result(result, call_generation);
  return result;
}

int proxy_utf16(const uint16_t* domain_name) {
  SHADOWHOOK_STACK_SCOPE();
  const uint64_t call_generation = generation.load(std::memory_order_acquire);
  utf16_calls.fetch_add(1, std::memory_order_relaxed);
  int result = SHADOWHOOK_CALL_PREV(proxy_utf16, domain_name);
  record_result(result, call_generation);
  return result;
}

void reset_state() {
  observing.store(false, std::memory_order_release);
  admitted_process.store(0, std::memory_order_release);
  generation.fetch_add(1, std::memory_order_acq_rel);
  initialized_generation.store(0, std::memory_order_release);
  utf8_calls.store(0, std::memory_order_release);
  utf16_calls.store(0, std::memory_order_release);
  successful_calls.store(0, std::memory_order_release);
  last_tid.store(0, std::memory_order_release);
  prepared = false;
  prepared_identity = {};
  loaded_identity = {};
  prepared_library_path[0] = '\0';
  loaded_library_path[0] = '\0';
  diagnostic_phase = "none";
  diagnostic = "unprepared";
  path_error = 0;
  utf8_hook_error = 0;
  utf16_hook_error = 0;
}
}

namespace gtp_il2cpp_init {
jstring prepare(JNIEnv* env, jstring library_path) {
  std::lock_guard<std::mutex> lock(observer_mutex);
  const bool hooked = utf8_stub != nullptr || utf16_stub != nullptr;
  if (!hooked) reset_state();
  diagnostic_phase = "prepare";
  path_error = 0;
  if (library_path == nullptr) {
    diagnostic = "path-missing";
    return env->NewStringUTF("status=library-path-missing");
  }
  const char* path = env->GetStringUTFChars(library_path, nullptr);
  if (path == nullptr) { diagnostic = "string-unavailable"; return nullptr; }
  const size_t length = std::strlen(path);
  const char* status = "library-path-invalid";
  diagnostic = "path-invalid";
  if (length != 0 && length < kPathCapacity) {
    FileIdentity candidate;
    if (!read_identity(path, candidate)) {
      status = "library-identity-unavailable";
    } else if (hooked) {
      if (prepared && observing.load(std::memory_order_acquire)
          && same_file(candidate, prepared_identity)) {
        status = "reused";
        diagnostic = "same-file";
      } else {
        status = "library-identity-mismatch";
        diagnostic = "identity-mismatch";
      }
    } else {
      std::memcpy(prepared_library_path, path, length + 1U);
      prepared_identity = candidate;
      prepared = true;
      admitted_process.store(getpid(), std::memory_order_release);
      status = "prepared";
      diagnostic = "file-bound";
    }
  }
  env->ReleaseStringUTFChars(library_path, path);
  char message[320];
  std::snprintf(message, sizeof(message),
                "status=%s symbols=il2cpp_init,il2cpp_init_utf16 diagnostic=%s pathErrno=%d device=%llu inode=%llu",
                status, diagnostic, path_error,
                static_cast<unsigned long long>(prepared_identity.device),
                static_cast<unsigned long long>(prepared_identity.inode));
  return env->NewStringUTF(message);
}

void activate_loaded(const char* library_path, bool existing) {
  std::lock_guard<std::mutex> lock(observer_mutex);
  if (utf8_stub != nullptr || utf16_stub != nullptr) return;
  diagnostic_phase = "load";
  path_error = 0;
  utf8_hook_error = 0;
  utf16_hook_error = 0;
  loaded_identity = {};
  loaded_library_path[0] = '\0';
  const size_t length = library_path == nullptr ? 0 : std::strlen(library_path);
  if (length == 0 || length >= kPathCapacity) { diagnostic = "path-invalid"; return; }
  std::memcpy(loaded_library_path, library_path, length + 1U);
  if (!prepared) { diagnostic = "unprepared"; return; }
  if (!read_identity(loaded_library_path, loaded_identity)) return;
  if (!same_file(prepared_identity, loaded_identity)) { diagnostic = "identity-mismatch"; return; }
  // prepare must follow the Java engine/ELF/metadata and installed-artifact gate.
  // Same-file aliases (/data/user/0 versus /data/data) are valid; another inode,
  // even at the approved path or with the same basename, never grants admission.
  // Metadata is not ready here and cannot establish the int-returning init ABI.
  void* handle = shadowhook_dlopen(loaded_library_path);
  if (!handle) { diagnostic = "loaded-library-unavailable"; return; }
  void* utf8 = owned_symbol(handle, "il2cpp_init");
  void* utf16 = owned_symbol(handle, "il2cpp_init_utf16");
  if (!utf8 || !utf16 || utf8 == utf16) {
    shadowhook_dlclose(handle);
    diagnostic = "init-symbol-identity-mismatch";
    return;
  }
  utf8_stub = shadowhook_hook_func_addr(utf8, reinterpret_cast<void*>(proxy_utf8), nullptr);
  if (utf8_stub == nullptr) utf8_hook_error = shadowhook_get_errno();
  utf16_stub = shadowhook_hook_func_addr(utf16, reinterpret_cast<void*>(proxy_utf16), nullptr);
  if (utf16_stub == nullptr) utf16_hook_error = shadowhook_get_errno();
  shadowhook_dlclose(handle);
  if (utf8_stub == nullptr || utf16_stub == nullptr) {
    diagnostic = utf8_stub == nullptr
        ? (utf16_stub == nullptr ? "hook-both-failed" : "hook-utf8-failed") : "hook-utf16-failed";
    if (utf8_stub != nullptr && shadowhook_unhook(utf8_stub) == 0) utf8_stub = nullptr;
    if (utf16_stub != nullptr && shadowhook_unhook(utf16_stub) == 0) utf16_stub = nullptr;
  } else {
    observing.store(true, std::memory_order_release);
    diagnostic = existing ? "existing-library-init-completion-unobserved" : "hooks-installed";
  }
}

jstring state(JNIEnv* env) {
  std::lock_guard<std::mutex> lock(observer_mutex);
  char message[2U * kPathCapacity + 768U];
  std::snprintf(message, sizeof(message),
                "status=%s utf8Calls=%llu utf16Calls=%llu successfulCalls=%llu lastTid=%d phase=%s diagnostic=%s pathErrno=%d utf8HookErrno=%d utf16HookErrno=%d prepared=%d expectedDev=%llu expectedIno=%llu loadedDev=%llu loadedIno=%llu preparedPath=%s loadedPath=%s",
                ready() ? "ready" : (observing.load(std::memory_order_acquire) ? "waiting" : "disabled"),
                utf8_calls.load(std::memory_order_acquire),
                utf16_calls.load(std::memory_order_acquire),
                successful_calls.load(std::memory_order_acquire),
                last_tid.load(std::memory_order_acquire), diagnostic_phase, diagnostic,
                path_error, utf8_hook_error, utf16_hook_error, prepared ? 1 : 0,
                static_cast<unsigned long long>(prepared_identity.device),
                static_cast<unsigned long long>(prepared_identity.inode),
                static_cast<unsigned long long>(loaded_identity.device),
                static_cast<unsigned long long>(loaded_identity.inode),
                prepared_library_path, loaded_library_path);
  return env->NewStringUTF(message);
}

bool ready() {
  return admitted_process.load(std::memory_order_acquire) == getpid()
      && observing.load(std::memory_order_acquire)
      && initialized_generation.load(std::memory_order_acquire) == generation.load(std::memory_order_acquire);
}

bool ready_for(const char* path) {
  std::lock_guard<std::mutex> lock(observer_mutex);
  FileIdentity candidate;
  int error = 0;
  return ready() && gtp_library::identify(path, candidate, error)
      && same_file(prepared_identity, candidate) && same_file(loaded_identity, candidate);
}

void uninstall() {
  std::lock_guard<std::mutex> lock(observer_mutex);
  observing.store(false, std::memory_order_release);
  generation.fetch_add(1, std::memory_order_acq_rel);
  if (utf8_stub != nullptr && shadowhook_unhook(utf8_stub) == 0) utf8_stub = nullptr;
  if (utf16_stub != nullptr && shadowhook_unhook(utf16_stub) == 0) utf16_stub = nullptr;
  if (utf8_stub || utf16_stub) {
    initialized_generation.store(0, std::memory_order_release);
    diagnostic = "unhook-failed";
  } else {
    reset_state();
  }
}
}
