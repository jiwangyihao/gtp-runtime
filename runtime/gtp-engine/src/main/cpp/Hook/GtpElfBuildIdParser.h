#pragma once

#include <cstddef>
#include <cstdint>
#include <cstring>

namespace gtp_elf {
inline uint16_t u16(const unsigned char* bytes) {
  return static_cast<uint16_t>(bytes[0]) | static_cast<uint16_t>(bytes[1]) << 8;
}
inline uint32_t u32(const unsigned char* bytes) {
  return static_cast<uint32_t>(u16(bytes)) | static_cast<uint32_t>(u16(bytes + 2)) << 16;
}
inline uint64_t u64(const unsigned char* bytes) {
  return static_cast<uint64_t>(u32(bytes)) | static_cast<uint64_t>(u32(bytes + 4)) << 32;
}
inline bool fits(uint64_t offset, uint64_t length, uint64_t size) {
  return offset <= size && length <= size - offset;
}

inline bool note_build_id(const unsigned char* bytes, size_t size, char (&out)[129]) {
  size_t cursor = 0;
  while (fits(cursor, 12, size)) {
    const uint32_t name_size = u32(bytes + cursor);
    const uint32_t value_size = u32(bytes + cursor + 4);
    const uint32_t type = u32(bytes + cursor + 8);
    cursor += 12;
    const uint64_t name_aligned = (static_cast<uint64_t>(name_size) + 3) & ~uint64_t(3);
    const uint64_t value_aligned = (static_cast<uint64_t>(value_size) + 3) & ~uint64_t(3);
    if (!fits(cursor, name_aligned + value_aligned, size)) return false;
    const unsigned char* name = bytes + cursor;
    cursor += static_cast<size_t>(name_aligned);
    const unsigned char* value = bytes + cursor;
    cursor += static_cast<size_t>(value_aligned);
    if (type != 3 || name_size != 4 || std::memcmp(name, "GNU\0", 4) != 0
        || value_size == 0 || value_size > 64) continue;
    constexpr char hex[] = "0123456789abcdef";
    for (uint32_t i = 0; i < value_size; ++i) {
      out[i * 2] = hex[value[i] >> 4];
      out[i * 2 + 1] = hex[value[i] & 15];
    }
    out[value_size * 2] = '\0';
    return true;
  }
  return false;
}

inline bool file_build_id(const unsigned char* bytes, size_t size, char (&out)[129]) {
  if (size < 64 || std::memcmp(bytes, "\177ELF", 4) != 0 || bytes[4] != 2
      || bytes[5] != 1 || bytes[6] != 1 || u16(bytes + 16) != 3
      || u16(bytes + 18) != 183 || u16(bytes + 54) != 56) return false;
  const uint64_t offset = u64(bytes + 32);
  const uint16_t count = u16(bytes + 56);
  if (offset < 64 || !fits(offset, static_cast<uint64_t>(count) * 56, size)) return false;
  for (uint16_t i = 0; i < count; ++i) {
    const unsigned char* program = bytes + offset + static_cast<size_t>(i) * 56;
    if (u32(program) != 4) continue;
    const uint64_t start = u64(program + 8);
    const uint64_t length = u64(program + 32);
    if (!fits(start, length, size)) continue;
    if (note_build_id(bytes + start, static_cast<size_t>(length), out)) return true;
  }
  return false;
}
} // namespace gtp_elf
