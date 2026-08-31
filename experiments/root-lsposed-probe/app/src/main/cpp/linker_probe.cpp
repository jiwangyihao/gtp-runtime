#include <jni.h>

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

#include "shadowhook.h"

namespace {

constexpr std::size_t kEventCount = 6;
constexpr std::size_t kPathCapacity = 768;
constexpr std::size_t kEncodedCapacity = 1024;
constexpr std::uint32_t kSlotEmpty = 0;
constexpr std::uint32_t kSlotWriting = 1;
constexpr std::uint32_t kSlotReady = 2;
constexpr std::uint32_t kSlotDrained = 3;

enum class TargetLibrary : std::uint8_t {
    kUnity = 0,
    kIl2Cpp = 1,
};

enum class LoadPhase : std::uint8_t {
    kPre = 0,
    kPost = 1,
    kExisting = 2,
};

struct LinkerEvent {
    std::atomic<std::uint32_t> state{kSlotEmpty};
    TargetLibrary library{TargetLibrary::kUnity};
    LoadPhase phase{LoadPhase::kPre};
    std::uintptr_t load_address{0};
    pid_t tid{0};
    std::int64_t monotonic_ns{0};
    std::uint64_t sequence{0};
    bool path_truncated{false};
    char path[kPathCapacity]{};
};

std::array<LinkerEvent, kEventCount> g_events;
std::atomic<std::uint64_t> g_sequence{0};
std::atomic<bool> g_installed{false};
std::uintptr_t g_page_size = 4096;

const char* library_name(TargetLibrary library) {
    return library == TargetLibrary::kUnity ? "libunity.so" : "libil2cpp.so";
}

const char* phase_name(LoadPhase phase) {
    switch (phase) {
        case LoadPhase::kPre:
            return "pre";
        case LoadPhase::kPost:
            return "post";
        case LoadPhase::kExisting:
            return "existing";
    }
    return "unknown";
}

bool identify_target(const char* path, TargetLibrary* target) {
    if (path == nullptr || path[0] == '\0') {
        return false;
    }
    const char* slash = std::strrchr(path, '/');
    const char* basename = slash == nullptr ? path : slash + 1;
    if (std::strcmp(basename, "libunity.so") == 0) {
        *target = TargetLibrary::kUnity;
        return true;
    }
    if (std::strcmp(basename, "libil2cpp.so") == 0) {
        *target = TargetLibrary::kIl2Cpp;
        return true;
    }
    return false;
}

std::uintptr_t load_address(const dl_phdr_info* info) {
    std::uintptr_t minimum_vaddr = std::numeric_limits<std::uintptr_t>::max();
    for (ElfW(Half) index = 0; index < info->dlpi_phnum; ++index) {
        const ElfW(Phdr)& header = info->dlpi_phdr[index];
        if (header.p_type != PT_LOAD) {
            continue;
        }
        const std::uintptr_t aligned_vaddr =
                static_cast<std::uintptr_t>(header.p_vaddr) & ~(g_page_size - 1U);
        if (aligned_vaddr < minimum_vaddr) {
            minimum_vaddr = aligned_vaddr;
        }
    }
    if (minimum_vaddr == std::numeric_limits<std::uintptr_t>::max()) {
        minimum_vaddr = 0;
    }
    return static_cast<std::uintptr_t>(info->dlpi_addr) + minimum_vaddr;
}

void copy_path(LinkerEvent* event, const char* path) {
    std::size_t length = 0;
    while (length + 1U < kPathCapacity && path[length] != '\0') {
        event->path[length] = path[length];
        ++length;
    }
    event->path[length] = '\0';
    event->path_truncated = path[length] != '\0';
}

void record_load(const dl_phdr_info* info, LoadPhase phase) {
    TargetLibrary library;
    if (info == nullptr || !identify_target(info->dlpi_name, &library)) {
        return;
    }

    const std::size_t slot_index = static_cast<std::size_t>(library) * 3U
            + static_cast<std::size_t>(phase);
    LinkerEvent& event = g_events[slot_index];
    std::uint32_t expected = kSlotEmpty;
    if (!event.state.compare_exchange_strong(
            expected, kSlotWriting, std::memory_order_acq_rel, std::memory_order_acquire)) {
        return;
    }

    timespec timestamp{};
    clock_gettime(CLOCK_MONOTONIC, &timestamp);
    event.library = library;
    event.phase = phase;
    event.load_address = load_address(info);
    event.tid = static_cast<pid_t>(syscall(SYS_gettid));
    event.monotonic_ns = static_cast<std::int64_t>(timestamp.tv_sec) * 1'000'000'000LL
            + timestamp.tv_nsec;
    event.sequence = g_sequence.fetch_add(1, std::memory_order_relaxed) + 1U;
    copy_path(&event, info->dlpi_name);
    event.state.store(kSlotReady, std::memory_order_release);
}

void on_load_pre(dl_phdr_info* info, std::size_t, void*) {
    record_load(info, LoadPhase::kPre);
}

void on_load_post(dl_phdr_info* info, std::size_t, void*) {
    record_load(info, LoadPhase::kPost);
}

int snapshot_existing(dl_phdr_info* info, std::size_t, void*) {
    record_load(info, LoadPhase::kExisting);
    return 0;
}

std::size_t snapshot_ready(std::array<std::size_t, kEventCount>* ready) {
    std::size_t count = 0;
    for (std::size_t index = 0; index < g_events.size(); ++index) {
        if (g_events[index].state.load(std::memory_order_acquire) == kSlotReady) {
            (*ready)[count++] = index;
        }
    }
    return count;
}

void mark_drained(const std::array<std::size_t, kEventCount>& ready, std::size_t count) {
    for (std::size_t index = 0; index < count; ++index) {
        std::uint32_t expected = kSlotReady;
        g_events[ready[index]].state.compare_exchange_strong(
                expected, kSlotDrained, std::memory_order_acq_rel, std::memory_order_acquire);
    }
}

void sanitize_path(char* destination, std::size_t capacity, const LinkerEvent& event) {
    std::size_t output = 0;
    for (std::size_t input = 0; event.path[input] != '\0' && output + 1U < capacity; ++input) {
        const char value = event.path[input];
        destination[output++] = (value == '\t' || value == '\n' || value == '\r') ? '_' : value;
    }
    destination[output] = '\0';
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_io_github_community_gtp_hookprobe_NativeLinkerProbe_nativeInstall(JNIEnv*, jclass) {
    bool expected = false;
    if (!g_installed.compare_exchange_strong(expected, true, std::memory_order_acq_rel)) {
        return 0;
    }

    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size > 0 && (page_size & (page_size - 1L)) == 0) {
        g_page_size = static_cast<std::uintptr_t>(page_size);
    }

    const int init_result = shadowhook_init(SHADOWHOOK_MODE_SHARED, false);
    if (init_result != 0) {
        g_installed.store(false, std::memory_order_release);
        return 1000 + init_result;
    }
    if (shadowhook_register_dl_init_callback(on_load_pre, on_load_post, nullptr) != 0) {
        const int error_number = shadowhook_get_errno();
        g_installed.store(false, std::memory_order_release);
        return 2000 + error_number;
    }

    // This snapshot is explicitly distinguished from linker pre/post callbacks. It detects
    // libraries that loaded before observer registration without inventing callback evidence.
    dl_iterate_phdr(snapshot_existing, nullptr);
    return 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_io_github_community_gtp_hookprobe_NativeLinkerProbe_nativeVersion(JNIEnv* env, jclass) {
    return env->NewStringUTF(shadowhook_get_version());
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_io_github_community_gtp_hookprobe_NativeLinkerProbe_nativeDrainEvents(JNIEnv* env, jclass) {
    std::array<std::size_t, kEventCount> ready{};
    const std::size_t ready_count = snapshot_ready(&ready);
    jclass string_class = env->FindClass("java/lang/String");
    if (string_class == nullptr) {
        return nullptr;
    }
    jobjectArray result = env->NewObjectArray(static_cast<jsize>(ready_count), string_class, nullptr);
    env->DeleteLocalRef(string_class);
    if (result == nullptr) {
        return nullptr;
    }

    for (std::size_t output = 0; output < ready_count; ++output) {
        const LinkerEvent& event = g_events[ready[output]];
        char path[kPathCapacity];
        sanitize_path(path, sizeof(path), event);
        char encoded[kEncodedCapacity];
        std::snprintf(encoded, sizeof(encoded),
                      "%s\t%s\t%" PRIxPTR "\t%d\t%" PRId64 "\t%" PRIu64 "\t%s%s",
                      library_name(event.library), phase_name(event.phase), event.load_address,
                      event.tid, event.monotonic_ns, event.sequence, path,
                      event.path_truncated ? "[truncated]" : "");
        jstring value = env->NewStringUTF(encoded);
        if (value == nullptr) {
            return nullptr;
        }
        env->SetObjectArrayElement(result, static_cast<jsize>(output), value);
        env->DeleteLocalRef(value);
        if (env->ExceptionCheck()) {
            return nullptr;
        }
    }
    mark_drained(ready, ready_count);
    return result;
}
