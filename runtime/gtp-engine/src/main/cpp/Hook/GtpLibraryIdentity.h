#pragma once

#include <cerrno>
#include <cinttypes>
#include <cstdio>
#include <dlfcn.h>
#include <cstddef>
#include <cstring>
#include <sys/stat.h>
#include <sys/sysmacros.h>
#include <unistd.h>

namespace gtp_library {
constexpr size_t kPathCapacity = 4096;
constexpr size_t kEntryCapacity = 256;

struct Identity {
  dev_t device{};
  ino_t inode{};
  off_t size{};
  timespec modified{}, changed{};
  pid_t process{};
  char entry[kEntryCapacity]{};
  bool valid = false;
};

// APK members are identified by BOTH the backing inode and the complete entry.
// A denied stat is a failed identity check, never permission to match a basename.
inline bool identify(const char* path, Identity& identity, int& error) {
  identity = {};
  error = 0;
  if (!path || path[0] != '/' || std::strlen(path) >= kPathCapacity) {
    error = EINVAL;
    return false;
  }
  char archive[kPathCapacity];
  const char* backing = path;
  const char* separator = std::strstr(path, "!/");
  if (separator) {
    const size_t length = static_cast<size_t>(separator - path);
    const char* entry = separator + 2;
    const size_t entry_length = std::strlen(entry);
    if (length == 0 || entry_length == 0 || entry_length >= kEntryCapacity
        || entry[0] == '/' || std::strstr(entry, "!/") != nullptr) {
      error = EINVAL;
      return false;
    }
    std::memcpy(archive, path, length);
    archive[length] = '\0';
    std::memcpy(identity.entry, entry, entry_length + 1);
    backing = archive;
  }
  struct stat status{};
  if (stat(backing, &status) != 0) { error = errno; return false; }
  if (!S_ISREG(status.st_mode)) { error = EINVAL; return false; }
  identity.device = status.st_dev;
  identity.inode = status.st_ino;
  identity.size = status.st_size;
  identity.modified = status.st_mtim;
  identity.changed = status.st_ctim;
  identity.process = getpid();
  identity.valid = true;
  return true;
}

inline bool same(const Identity& first, const Identity& second) {
  return first.valid && second.valid && first.process == getpid()
      && first.process == second.process && first.device == second.device
      && first.inode == second.inode && first.size == second.size
      && first.modified.tv_sec == second.modified.tv_sec
      && first.modified.tv_nsec == second.modified.tv_nsec
      && first.changed.tv_sec == second.changed.tv_sec
      && first.changed.tv_nsec == second.changed.tv_nsec
      && std::strcmp(first.entry, second.entry) == 0;
}
// dlpi_name/dli_fname can outlive a renamed/replaced file. Check the mapping's
// actual backing inode as well; inability to read maps never grants admission.
inline bool maps_to(const void* address, const Identity& identity, int& error) {
  error = 0;
  if (!address || !identity.valid || identity.process != getpid()) { error = EINVAL; return false; }
  FILE* maps = std::fopen("/proc/self/maps", "re");
  if (!maps) { error = errno; return false; }
  char line[512];
  bool matches = false;
  const uintptr_t target = reinterpret_cast<uintptr_t>(address);
  while (std::fgets(line, sizeof(line), maps)) {
    uintptr_t start = 0, end = 0;
    unsigned long long offset = 0, inode = 0;
    unsigned int device_major = 0, device_minor = 0;
    char permissions[5]{};
    if (std::sscanf(line, "%" SCNxPTR "-%" SCNxPTR " %4s %llx %x:%x %llu",
        &start, &end, permissions, &offset, &device_major, &device_minor, &inode) != 7) continue;
    if (target < start || target >= end) continue;
    matches = inode == static_cast<unsigned long long>(identity.inode)
        && device_major == major(identity.device) && device_minor == minor(identity.device);
    break;
  }
  if (std::ferror(maps)) error = errno ? errno : EIO;
  std::fclose(maps);
  return matches && error == 0;
}

inline bool owns_address(const void* address, const Identity& expected, int& error) {
  Dl_info info{};
  Identity actual;
  return address && dladdr(address, &info) && identify(info.dli_fname, actual, error)
      && same(expected, actual) && maps_to(address, expected, error);
}
} // namespace gtp_library