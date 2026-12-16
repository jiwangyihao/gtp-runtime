#include "GtpHookRuntime.h"
#include "GtpLibraryIdentity.h"

#include <link.h>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>
#include <array>
#include <atomic>
#include <cinttypes>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <limits>
#include <mutex>
#include "shadowhook.h"
#include "GtpIl2CppInitObserver.h"

namespace {
constexpr size_t kEventCount = 64;
constexpr size_t kPathCapacity = gtp_library::kPathCapacity;
constexpr uint32_t kEmpty = 0;
constexpr uint32_t kWriting = 1;
constexpr uint32_t kReady = 2;

enum class TargetLibrary : uint8_t { Unity = 0, Il2Cpp = 1 };
enum class LoadPhase : uint8_t { Pre = 0, Post = 1, Existing = 2 };

struct Event {
  std::atomic<uint32_t> state{kEmpty};
  TargetLibrary library{TargetLibrary::Unity};
  LoadPhase phase{LoadPhase::Pre};
  uintptr_t base{0};
  pid_t tid{0};
  int64_t monotonic_ns{0};
  uint64_t sequence{0};
  char path[kPathCapacity]{};
};

std::array<Event, kEventCount> events;
std::atomic<uint64_t> sequence{0};
std::atomic<bool> installed{false};
std::atomic<pid_t> owner_process{0};
std::mutex event_mutex;
std::mutex lifecycle_mutex;
uintptr_t page_size = 4096;

bool identify(const char* path, TargetLibrary* target) {
  if (path == nullptr || path[0] == '\0') return false;
  const char* slash = std::strrchr(path, '/');
  const char* name = slash == nullptr ? path : slash + 1;
  if (std::strcmp(name, "libunity.so") == 0) {
    *target = TargetLibrary::Unity;
    return true;
  }
  if (std::strcmp(name, "libil2cpp.so") == 0) {
    *target = TargetLibrary::Il2Cpp;
    return true;
  }
  return false;
}

uintptr_t load_address(const dl_phdr_info* info) {
  uintptr_t minimum = std::numeric_limits<uintptr_t>::max();
  for (ElfW(Half) index = 0; index < info->dlpi_phnum; ++index) {
    const ElfW(Phdr)& header = info->dlpi_phdr[index];
    if (header.p_type != PT_LOAD || header.p_memsz == 0) continue;
    uintptr_t value = static_cast<uintptr_t>(header.p_vaddr) & ~(page_size - 1U);
    if (value < minimum) minimum = value;
  }
  return static_cast<uintptr_t>(info->dlpi_addr)
      + (minimum == std::numeric_limits<uintptr_t>::max() ? 0 : minimum);
}

void record(const dl_phdr_info* info, LoadPhase phase) {
  TargetLibrary library;
  if (info == nullptr || !identify(info->dlpi_name, &library)
      || std::strlen(info->dlpi_name) >= kPathCapacity) return;
  gtp_library::Identity identity;
  int error = 0;
  const uintptr_t base = load_address(info);
  if (!gtp_library::identify(info->dlpi_name, identity, error)
      || !gtp_library::maps_to(reinterpret_cast<const void*>(base), identity, error)) return;
  std::lock_guard<std::mutex> lock(event_mutex);
  if (!installed.load(std::memory_order_acquire)) return;
  Event* available = nullptr;
  for (Event& candidate : events) {
    if (candidate.state.load(std::memory_order_relaxed) == kEmpty) {
      available = &candidate;
      break;
    }
  }
  if (!available) return;
  Event& event = *available;
  event.state.store(kWriting, std::memory_order_relaxed);
  timespec time{};
  clock_gettime(CLOCK_MONOTONIC, &time);
  event.library = library;
  event.phase = phase;
  event.base = base;
  event.tid = static_cast<pid_t>(syscall(SYS_gettid));
  event.monotonic_ns = static_cast<int64_t>(time.tv_sec) * 1000000000LL + time.tv_nsec;
  event.sequence = sequence.fetch_add(1, std::memory_order_relaxed) + 1U;
  std::strncpy(event.path, info->dlpi_name, kPathCapacity - 1U);
  event.path[kPathCapacity - 1U] = '\0';
  event.state.store(kReady, std::memory_order_release);
}

void on_pre(dl_phdr_info* info, size_t, void*) { record(info, LoadPhase::Pre); }
void on_post(dl_phdr_info* info, size_t, void*) {
  TargetLibrary library;
  if (info != nullptr && identify(info->dlpi_name, &library)
      && library == TargetLibrary::Il2Cpp) {
    gtp_il2cpp_init::activate_loaded(info->dlpi_name);
  }
  record(info, LoadPhase::Post);
}
int on_existing(dl_phdr_info* info, size_t, void*) {
  TargetLibrary library;
  if (info && identify(info->dlpi_name, &library) && library == TargetLibrary::Il2Cpp) {
    gtp_il2cpp_init::activate_loaded(info->dlpi_name, true);
  }
  record(info, LoadPhase::Existing);
  return 0;
}

const char* library_name(TargetLibrary value) {
  return value == TargetLibrary::Unity ? "UNITY" : "IL2CPP";
}
const char* phase_name(LoadPhase value) {
  return value == LoadPhase::Pre ? "PRE" : value == LoadPhase::Post ? "POST" : "EXISTING";
}
}

namespace gtp_hook_runtime {
int install() {
  std::lock_guard<std::mutex> lock(lifecycle_mutex);
  if (owner_process.load(std::memory_order_acquire) != 0
      && owner_process.load(std::memory_order_relaxed) != getpid()) return 3001;
  bool expected = false;
  if (!installed.compare_exchange_strong(expected, true, std::memory_order_acq_rel)) return 0;
  owner_process.store(getpid(), std::memory_order_release);
  long actual_page_size = sysconf(_SC_PAGESIZE);
  if (actual_page_size > 0 && (actual_page_size & (actual_page_size - 1L)) == 0) {
    page_size = static_cast<uintptr_t>(actual_page_size);
  }
  int result = shadowhook_init(SHADOWHOOK_MODE_SHARED, false);
  if (result != 0) { installed.store(false, std::memory_order_release); return 1000 + result; }
  if (shadowhook_register_dl_init_callback(on_pre, on_post, nullptr) != 0) {
    result = shadowhook_get_errno();
    installed.store(false, std::memory_order_release);
    return 2000 + result;
  }
  dl_iterate_phdr(on_existing, nullptr);
  return 0;
}

jobjectArray drain(JNIEnv* env) {
  std::lock_guard<std::mutex> lock(event_mutex);
  std::array<size_t, kEventCount> ready{};
  size_t count = 0;
  for (size_t index = 0; owner_process.load(std::memory_order_acquire) == getpid() && index < events.size(); ++index) {
    if (events[index].state.load(std::memory_order_acquire) == kReady) ready[count++] = index;
  }
  jclass string_class = env->FindClass("java/lang/String");
  if (string_class == nullptr) return nullptr;
  jobjectArray result = env->NewObjectArray(static_cast<jsize>(count), string_class, nullptr);
  env->DeleteLocalRef(string_class);
  if (result == nullptr) return nullptr;
  for (size_t output = 0; output < count; ++output) {
    Event& event = events[ready[output]];
    char encoded[kPathCapacity + 256];
    std::snprintf(encoded, sizeof(encoded), "%s\t%s\t%" PRIxPTR "\t%d\t%" PRId64 "\t%" PRIu64 "\t%s",
                  library_name(event.library), phase_name(event.phase), event.base, event.tid,
                  event.monotonic_ns, event.sequence, event.path);
    jstring value = env->NewStringUTF(encoded);
    if (value == nullptr) return nullptr;
    env->SetObjectArrayElement(result, static_cast<jsize>(output), value);
    env->DeleteLocalRef(value);
    if (env->ExceptionCheck()) return nullptr;
  }
  for (size_t output = 0; output < count; ++output) {
    events[ready[output]].state.store(kEmpty, std::memory_order_release);
  }
  return result;
}

void reset() {
  std::lock_guard<std::mutex> lifecycle_lock(lifecycle_mutex);
  if (installed.exchange(false, std::memory_order_acq_rel)) {
    shadowhook_unregister_dl_init_callback(on_pre, on_post, nullptr);
  }
  std::lock_guard<std::mutex> event_lock(event_mutex);
  for (Event& event : events) {
    event.path[0] = '\0';
    event.state.store(kEmpty, std::memory_order_release);
  }
  sequence.store(0, std::memory_order_release);
}
}
