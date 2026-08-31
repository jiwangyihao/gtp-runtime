#include "GtpElfBuildId.h"

#include <elf.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <cstdio>
#include <cstring>

namespace {
size_t align4(size_t value) { return (value + 3U) & ~size_t(3U); }
}

namespace gtp_elf {
jstring read_build_id(JNIEnv* env, jstring library_path) {
  if (library_path == nullptr) return nullptr;
  const char* path = env->GetStringUTFChars(library_path, nullptr);
  int fd = open(path, O_RDONLY | O_CLOEXEC);
  env->ReleaseStringUTFChars(library_path, path);
  if (fd < 0) return nullptr;
  struct stat status{};
  if (fstat(fd, &status) != 0 || status.st_size < static_cast<off_t>(sizeof(Elf64_Ehdr))) {
    close(fd); return nullptr;
  }
  void* mapping = mmap(nullptr, status.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
  close(fd);
  if (mapping == MAP_FAILED) return nullptr;
  const auto* bytes = reinterpret_cast<const unsigned char*>(mapping);
  const auto* header = reinterpret_cast<const Elf64_Ehdr*>(bytes);
  jstring result = nullptr;
  if (std::memcmp(header->e_ident, ELFMAG, SELFMAG) == 0 && header->e_ident[EI_CLASS] == ELFCLASS64
      && header->e_phoff + header->e_phnum * sizeof(Elf64_Phdr) <= static_cast<size_t>(status.st_size)) {
    const auto* programs = reinterpret_cast<const Elf64_Phdr*>(bytes + header->e_phoff);
    for (Elf64_Half index = 0; index < header->e_phnum && result == nullptr; ++index) {
      const Elf64_Phdr& program = programs[index];
      if (program.p_type != PT_NOTE || program.p_offset + program.p_filesz > static_cast<size_t>(status.st_size)) continue;
      size_t cursor = program.p_offset;
      size_t end = program.p_offset + program.p_filesz;
      while (cursor + sizeof(Elf64_Nhdr) <= end) {
        const auto* note = reinterpret_cast<const Elf64_Nhdr*>(bytes + cursor);
        cursor += sizeof(Elf64_Nhdr);
        if (cursor + align4(note->n_namesz) + align4(note->n_descsz) > end) break;
        const char* name = reinterpret_cast<const char*>(bytes + cursor);
        cursor += align4(note->n_namesz);
        const unsigned char* description = bytes + cursor;
        cursor += align4(note->n_descsz);
        if (note->n_type != NT_GNU_BUILD_ID || note->n_namesz < 3 || std::memcmp(name, "GNU", 3) != 0) continue;
        char encoded[129]{};
        if (note->n_descsz * 2U >= sizeof(encoded)) break;
        for (Elf64_Word byte = 0; byte < note->n_descsz; ++byte) {
          std::snprintf(encoded + byte * 2U, 3, "%02x", description[byte]);
        }
        result = env->NewStringUTF(encoded);
        break;
      }
    }
  }
  munmap(mapping, status.st_size);
  return result;
}
}
