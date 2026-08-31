// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) GTP contributors

#ifndef PINE_ELF_IMG_H
#define PINE_ELF_IMG_H

namespace pine {

// Resolves symbols from an ELF that is already loaded in the current process.
// The implementation delegates namespace-safe .dynsym/.symtab lookup to the
// pinned MIT-licensed ShadowHook/xDL dependency.
class ElfImg final {
public:
    explicit ElfImg(const char* elf, bool warn_if_unavailable = true);
    ~ElfImg();

    void* GetSymbolAddress(const char* name, bool warn_if_missing = true) const;

    ElfImg(const ElfImg&) = delete;
    ElfImg& operator=(const ElfImg&) = delete;

private:
    const char* elf_ = nullptr;
    void* handle_ = nullptr;
    bool warn_if_unavailable_ = true;
};

}  // namespace pine

#endif  // PINE_ELF_IMG_H
