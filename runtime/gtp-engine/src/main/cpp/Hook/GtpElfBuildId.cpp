#include "GtpElfBuildId.h"
#include "GtpElfBuildIdParser.h"
#include "GtpLibraryIdentity.h"

#include <elf.h>
#include <fcntl.h>
#include <link.h>
#include <limits>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <cstdio>
#include <cstring>

namespace {
struct LoadedBuildId {
  gtp_library::Identity identity;
  char encoded[129]{};
  bool found = false;
};

int loaded_build_id(dl_phdr_info* info, size_t, void* opaque) {
  auto& result = *static_cast<LoadedBuildId*>(opaque);
  gtp_library::Identity identity;
  int error = 0;
  if (!gtp_library::identify(info->dlpi_name, identity, error)
      || !gtp_library::same(identity, result.identity)) return 0;
  for (ElfW(Half) i = 0; i < info->dlpi_phnum; ++i) {
    const auto& note = info->dlpi_phdr[i];
    if (note.p_type != PT_NOTE || note.p_memsz == 0) continue;
    bool readable = false;
    for (ElfW(Half) j = 0; j < info->dlpi_phnum; ++j) {
      const auto& load = info->dlpi_phdr[j];
      if (load.p_type == PT_LOAD && (load.p_flags & PF_R) && note.p_vaddr >= load.p_vaddr
          && gtp_elf::fits(note.p_vaddr - load.p_vaddr, note.p_memsz, load.p_memsz)) {
        readable = true;
        break;
      }
    }
    if (!readable || note.p_vaddr > std::numeric_limits<uintptr_t>::max() - info->dlpi_addr) continue;
    const auto* bytes = reinterpret_cast<const unsigned char*>(info->dlpi_addr + note.p_vaddr);
    if (!gtp_library::maps_to(bytes, result.identity, error)) continue;
    if (gtp_elf::note_build_id(bytes, note.p_memsz, result.encoded)) {
      result.found = true;
      return 1;
    }
  }
  return 0;
}
}

namespace gtp_elf {
jstring read_build_id(JNIEnv* env, jstring library_path) {
  if (library_path == nullptr) return nullptr;
  const char* path = env->GetStringUTFChars(library_path, nullptr);
  if (path == nullptr) return nullptr;
  LoadedBuildId loaded;
  int error = 0;
  if (!gtp_library::identify(path, loaded.identity, error)) {
    env->ReleaseStringUTFChars(library_path, path);
    return nullptr;
  }
  if (std::strstr(path, "!/") != nullptr) {
    // Java inspects the ZIP member before loading. Native fallback reads only an
    // already mapped member with the same complete identity; never dlopen it.
    dl_iterate_phdr(loaded_build_id, &loaded);
    env->ReleaseStringUTFChars(library_path, path);
    return loaded.found ? env->NewStringUTF(loaded.encoded) : nullptr;
  }
  int fd = open(path, O_RDONLY | O_CLOEXEC);
  env->ReleaseStringUTFChars(library_path, path);
  if (fd < 0) return nullptr;
  struct stat status{};
  if (fstat(fd, &status) != 0 || !S_ISREG(status.st_mode)
      || status.st_size < static_cast<off_t>(sizeof(Elf64_Ehdr))
      || static_cast<uint64_t>(status.st_size) > std::numeric_limits<size_t>::max()) {
    close(fd); return nullptr;
  }
  void* mapping = mmap(nullptr, status.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
  close(fd);
  if (mapping == MAP_FAILED) return nullptr;
  const auto* bytes = reinterpret_cast<const unsigned char*>(mapping);
  char encoded[129]{};
  jstring result = file_build_id(bytes, static_cast<size_t>(status.st_size), encoded)
      ? env->NewStringUTF(encoded) : nullptr;
  munmap(mapping, status.st_size);
  return result;
}
}
