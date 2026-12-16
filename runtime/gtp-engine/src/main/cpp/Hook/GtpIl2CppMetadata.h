#pragma once

#include <cstddef>
#include <cstdint>
#include <cstring>
#include "shadowhook.h"

namespace gtp_il2cpp_metadata {
// These queries validate managed contracts only AFTER the caller has admitted a
// supported engine C ABI. Export names/metadata versions cannot prove that ABI.
inline void* method_pointer(const void* method) {
  void* pointer = nullptr;
  // The supported engine profile places methodPointer first in MethodInfo.
  if (method != nullptr) std::memcpy(&pointer, method, sizeof(pointer));
  return pointer;
}

struct Api {
  const void* (*methods)(void*, void**) = nullptr;
  const char* (*method_name)(const void*) = nullptr;
  uint32_t (*method_flags)(const void*, uint32_t*) = nullptr;
  void* (*method_class)(const void*) = nullptr;
  bool (*method_generic)(const void*) = nullptr;
  bool (*method_inflated)(const void*) = nullptr;
  uint32_t (*param_count)(const void*) = nullptr;
  const void* (*param)(const void*, uint32_t) = nullptr;
  const void* (*return_type)(const void*) = nullptr;
  char* (*type_name)(const void*) = nullptr;
  bool (*type_byref)(const void*) = nullptr;
  int (*type_kind)(const void*) = nullptr;
  void (*free_memory)(void*) = nullptr;
  void* (*type_class)(const void*) = nullptr;
  void* (*element_class)(void*) = nullptr;
  void* (*parent)(void*) = nullptr;
  bool (*value_type)(const void*) = nullptr;
  bool (*enum_type)(const void*) = nullptr;
  const void* (*enum_base)(void*) = nullptr;
  void* (*fields)(void*, void**) = nullptr;
  const char* (*field_name)(void*) = nullptr;
  const void* (*field_type)(void*) = nullptr;
  void* (*field_parent)(void*) = nullptr;
  int (*field_flags)(void*) = nullptr;
  size_t (*field_offset)(void*) = nullptr;
  int32_t (*value_size)(void*, uint32_t*) = nullptr;
  uint32_t (*object_header_size)() = nullptr;
  void* system_string_class = nullptr;
  void* system_object_class = nullptr;
  struct ReferenceType {
    const char* name;
    void* klass;
    bool array = false; // For SZARRAY contracts, klass is the expected element class.
  };
  const ReferenceType* reference_types = nullptr;
  size_t reference_type_count = 0;

  template <size_t Count>
  void bind_reference_types(const ReferenceType (&types)[Count]) {
    // Callers retain these parse-time bindings for the entire lookup lifetime.
    reference_types = types;
    reference_type_count = Count;
  }

  bool load(void* handle) {
    if (handle == nullptr) return false;
    reference_types = nullptr;
    reference_type_count = 0;
#define GTP_METADATA_SYMBOL(member, name) \
    member = reinterpret_cast<decltype(member)>(shadowhook_dlsym(handle, name)); \
    if (member == nullptr) return false;
    GTP_METADATA_SYMBOL(methods, "il2cpp_class_get_methods")
    GTP_METADATA_SYMBOL(method_name, "il2cpp_method_get_name")
    GTP_METADATA_SYMBOL(method_flags, "il2cpp_method_get_flags")
    GTP_METADATA_SYMBOL(method_class, "il2cpp_method_get_class")
    GTP_METADATA_SYMBOL(method_generic, "il2cpp_method_is_generic")
    GTP_METADATA_SYMBOL(method_inflated, "il2cpp_method_is_inflated")
    GTP_METADATA_SYMBOL(param_count, "il2cpp_method_get_param_count")
    GTP_METADATA_SYMBOL(param, "il2cpp_method_get_param")
    GTP_METADATA_SYMBOL(return_type, "il2cpp_method_get_return_type")
    GTP_METADATA_SYMBOL(type_name, "il2cpp_type_get_name")
    GTP_METADATA_SYMBOL(type_byref, "il2cpp_type_is_byref")
    GTP_METADATA_SYMBOL(type_kind, "il2cpp_type_get_type")
    GTP_METADATA_SYMBOL(free_memory, "il2cpp_free")
    GTP_METADATA_SYMBOL(type_class, "il2cpp_class_from_type")
    GTP_METADATA_SYMBOL(element_class, "il2cpp_class_get_element_class")
    GTP_METADATA_SYMBOL(parent, "il2cpp_class_get_parent")
    GTP_METADATA_SYMBOL(value_type, "il2cpp_class_is_valuetype")
    GTP_METADATA_SYMBOL(enum_type, "il2cpp_class_is_enum")
    GTP_METADATA_SYMBOL(enum_base, "il2cpp_class_enum_basetype")
    GTP_METADATA_SYMBOL(fields, "il2cpp_class_get_fields")
    GTP_METADATA_SYMBOL(field_name, "il2cpp_field_get_name")
    GTP_METADATA_SYMBOL(field_type, "il2cpp_field_get_type")
    GTP_METADATA_SYMBOL(field_parent, "il2cpp_field_get_parent")
    GTP_METADATA_SYMBOL(field_flags, "il2cpp_field_get_flags")
    GTP_METADATA_SYMBOL(field_offset, "il2cpp_field_get_offset")
    GTP_METADATA_SYMBOL(value_size, "il2cpp_class_value_size")
    GTP_METADATA_SYMBOL(object_header_size, "il2cpp_object_header_size")
#undef GTP_METADATA_SYMBOL
    auto get_corlib = reinterpret_cast<void* (*)()>(shadowhook_dlsym(handle, "il2cpp_get_corlib"));
    auto class_from = reinterpret_cast<void* (*)(const void*, const char*, const char*)>(
        shadowhook_dlsym(handle, "il2cpp_class_from_name"));
    if (!get_corlib || !class_from) return false;
    void* core = get_corlib();
    if (!core) return false;
    system_string_class = class_from(core, "System", "String");
    system_object_class = class_from(core, "System", "Object");
    return system_string_class != nullptr && system_object_class != nullptr;
  }

  bool type_is(const void* type, const char* expected, void* expected_value = nullptr) const {
    if (type == nullptr || expected == nullptr || type_byref(type)) return false;
    char* name = type_name(type);
    bool equal = name != nullptr && std::strcmp(name, expected) == 0;
    if (!equal && name != nullptr && std::strcmp(expected, "UnityEngine.UI.Image.Type") == 0) {
      equal = std::strcmp(name, "UnityEngine.UI.Image/Type") == 0
          || std::strcmp(name, "UnityEngine.UI.Image+Type") == 0;
    }
    if (name != nullptr) free_memory(name);
    if (!equal) return false;
    // ECMA-335 primitive kinds, not names alone, define their native ABI.
    struct Primitive { const char* name; int kind; };
    constexpr Primitive primitives[] = {
        {"System.Void", 0x01}, {"System.Boolean", 0x02}, {"System.Byte", 0x05},
        {"System.Int32", 0x08}, {"System.UInt32", 0x09}, {"System.Int64", 0x0a},
        {"System.UInt64", 0x0b}, {"System.Single", 0x0c},
        {"System.String", 0x0e}, {"System.IntPtr", 0x18}, {"System.Object", 0x1c}};
    for (const Primitive& primitive : primitives) {
      if (std::strcmp(expected, primitive.name) != 0) continue;
      if (type_kind(type) != primitive.kind) return false;
      if (primitive.kind == 0x0e) return type_class(type) == system_string_class;
      if (primitive.kind == 0x1c) return type_class(type) == system_object_class;
      return true;
    }
    void* klass = type_class(type);
    if (klass == nullptr) return false;
    if (expected_value != nullptr) {
      return type_kind(type) == 0x11 && klass == expected_value && value_type(klass);
    }
    const int kind = type_kind(type);
    // Names are diagnostic selectors, not reference type identity. Bind every
    // reference to its expected assembly's actual class before any lookup.
    const ReferenceType* reference = nullptr;
    for (size_t index = 0; index < reference_type_count; ++index) {
      const ReferenceType& candidate = reference_types[index];
      if (std::strcmp(expected, candidate.name) != 0) continue;
      if (reference != nullptr) return false;
      reference = &candidate;
    }
    if (!reference || !reference->klass || value_type(klass)) return false;
    if (reference->array) return kind == 0x1d && element_class(klass) == reference->klass;
    return (kind == 0x12 || kind == 0x15) && klass == reference->klass;
  }

  template <typename TypeMatches>
  const void* find_method(void* klass, const char* name, const char* result,
                          const char* const* parameters, size_t count, bool is_static,
                          bool inherited, bool direct, bool value_receiver, TypeMatches matches) const {
    if (klass == nullptr || name == nullptr || result == nullptr
        || (count != 0 && parameters == nullptr)) return nullptr;
    for (void* declaration = klass; declaration != nullptr;
         declaration = inherited ? parent(declaration) : nullptr) {
      void* iterator = nullptr;
      const void* found = nullptr;
      bool declared = false;
      while (const void* candidate = methods(declaration, &iterator)) {
        const char* actual = method_name(candidate);
        if (actual == nullptr || std::strcmp(actual, name) != 0 || param_count(candidate) != count) continue;
        declared = true;
        if (method_class(candidate) != declaration) return nullptr;
        if (!matches(return_type(candidate), result)) continue;
        bool same = true;
        for (size_t index = 0; index < count; ++index) {
          if (!matches(param(candidate, static_cast<uint32_t>(index)), parameters[index])) {
            same = false;
            break;
          }
        }
        if (!same) continue;
        uint32_t implementation = 0;
        const uint32_t flags = method_flags(candidate, &implementation);
        if (found != nullptr || ((flags & 0x10U) != 0) != is_static
            || (flags & 0x400U) != 0 || method_generic(candidate)
            || (direct && method_inflated(candidate)) || method_pointer(candidate) == nullptr) return nullptr;
        found = candidate;
        if (!is_static && value_type(declaration) != value_receiver) return nullptr;
      }
      // Check the actual nearest declaration, never silently bypass a changed
      // override/hidden member to call a compatible-looking base implementation.
      if (declared) return found;
    }
    return nullptr;
  }

  const void* find_method(void* klass, const char* name, const char* result,
                          const char* const* parameters, size_t count, bool is_static,
                          bool inherited = false, bool direct = false, bool value_receiver = false) const {
    return find_method(klass, name, result, parameters, count, is_static, inherited, direct, value_receiver,
        [this](const void* type, const char* expected) { return type_is(type, expected); });
  }

  void* instance_field(void* klass, const char* name, const char* type) const {
    for (void* declaration = klass; declaration != nullptr; declaration = parent(declaration)) {
      void* iterator = nullptr;
      void* found = nullptr;
      while (void* candidate = fields(declaration, &iterator)) {
        const char* actual = field_name(candidate);
        if (actual == nullptr || std::strcmp(actual, name) != 0) continue;
        if (found != nullptr || field_parent(candidate) != declaration
            || (field_flags(candidate) & (0x10 | 0x40)) != 0
            || !type_is(field_type(candidate), type)) return nullptr;
        found = candidate;
      }
      if (found != nullptr) return found;
    }
    return nullptr;
  }
};
} // namespace gtp_il2cpp_metadata
