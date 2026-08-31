// SPDX-License-Identifier: GPL-3.0-only
// Copyright (c) GTP contributors

#include "elf_img.h"

#include "log.h"
#include "shadowhook.h"

namespace pine {

ElfImg::ElfImg(const char* elf, bool warn_if_unavailable)
        : elf_(elf), warn_if_unavailable_(warn_if_unavailable) {
    if (elf_ == nullptr || elf_[0] == '\0') {
        if (warn_if_unavailable_) LOGE("Cannot open an empty ELF name");
        return;
    }

    // shadowhook_dlopen resolves only an ELF already loaded in this process.
    // That matches Pine's address contract: an on-disk symbol is unusable
    // without a live module load address. xDL handles basename, absolute-path,
    // linker namespace, APEX, .dynsym, .symtab and .gnu_debugdata lookup.
    handle_ = shadowhook_dlopen(elf_);
    if (handle_ == nullptr && warn_if_unavailable_) {
        LOGE("Loaded ELF %s is unavailable", elf_);
    }
}

ElfImg::~ElfImg() {
    if (handle_ != nullptr) shadowhook_dlclose(handle_);
}

void* ElfImg::GetSymbolAddress(const char* name, bool warn_if_missing) const {
    if (handle_ == nullptr || name == nullptr || name[0] == '\0') {
        if (warn_if_missing && warn_if_unavailable_) {
            LOGE("Cannot resolve symbol %s in unavailable ELF %s",
                 name == nullptr ? "<null>" : name,
                 elf_ == nullptr ? "<null>" : elf_);
        }
        return nullptr;
    }

    void* address = shadowhook_dlsym(handle_, name);
    if (address == nullptr && warn_if_missing) {
        LOGE("Symbol %s not found in ELF %s", name, elf_);
    }
    return address;
}

}  // namespace pine
