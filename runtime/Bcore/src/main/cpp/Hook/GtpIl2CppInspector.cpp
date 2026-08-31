#include "GtpIl2CppInspector.h"

#include "shadowhook.h"
#include <cstddef>
#include <cstdio>
#include <atomic>
#include <cstring>

namespace {
using domain_get_assemblies_t = const void** (*)(const void*, size_t*);
using assembly_get_image_t = void* (*)(const void*);
using image_get_name_t = const char* (*)(const void*);
using class_from_name_t = void* (*)(const void*, const char*, const char*);
using class_get_name_t = const char* (*)(const void*);
using class_get_namespace_t = const char* (*)(const void*);
using class_get_method_from_name_t = const void* (*)(void*, const char*, int);
using method_get_name_t = const char* (*)(const void*);
using method_get_param_count_t = unsigned int (*)(const void*);
using method_get_param_t = const void* (*)(const void*, unsigned int);
using type_get_name_t = char* (*)(const void*);
using il2cpp_free_t = void (*)(void*);

constexpr const char* kImage = "Unity.TextMeshPro.dll";
constexpr const char* kNamespace = "TMPro";
constexpr const char* kClass = "TMP_Text";
constexpr const char* kMethod = "set_text";
constexpr int kParameterCount = 1;
constexpr uint32_t kCaptureEmpty = 0;
constexpr uint32_t kCaptureWriting = 1;
constexpr uint32_t kCaptureReady = 2;

std::atomic<uint32_t> capture_state{kCaptureEmpty};
char capture_result[1024]{};

const char* utf(JNIEnv* env, jstring value) {
  return value == nullptr ? nullptr : env->GetStringUTFChars(value, nullptr);
}
void release(JNIEnv* env, jstring value, const char* chars) {
  if (value != nullptr && chars != nullptr) env->ReleaseStringUTFChars(value, chars);
}

template <typename T>
T symbol(void* handle, const char* name) {
  return reinterpret_cast<T>(shadowhook_dlsym(handle, name));
}
}

namespace gtp_il2cpp {
void reset_capture() {
  capture_result[0] = '\0';
  capture_state.store(kCaptureEmpty, std::memory_order_release);
}

void capture_after_init(const char* library_path) {
  uint32_t expected = kCaptureEmpty;
  if (!capture_state.compare_exchange_strong(
          expected, kCaptureWriting, std::memory_order_acq_rel)) return;

  void* handle = nullptr;
  char* parameter_name = nullptr;
  do {
    if (library_path == nullptr || library_path[0] == '\0') {
      std::snprintf(capture_result, sizeof(capture_result), "status=library-path-missing");
      break;
    }
    handle = shadowhook_dlopen(library_path);
    if (handle == nullptr) {
      int error = shadowhook_get_errno();
      std::snprintf(capture_result, sizeof(capture_result),
                    "status=library-unavailable errno=%d error=%s", error,
                    shadowhook_to_errmsg(error));
      break;
    }

    auto domain_get_assemblies =
        symbol<domain_get_assemblies_t>(handle, "il2cpp_domain_get_assemblies");
    auto assembly_get_image = symbol<assembly_get_image_t>(handle, "il2cpp_assembly_get_image");
    auto image_get_name = symbol<image_get_name_t>(handle, "il2cpp_image_get_name");
    auto class_from_name = symbol<class_from_name_t>(handle, "il2cpp_class_from_name");
    auto class_get_name = symbol<class_get_name_t>(handle, "il2cpp_class_get_name");
    auto class_get_namespace =
        symbol<class_get_namespace_t>(handle, "il2cpp_class_get_namespace");
    auto class_get_method =
        symbol<class_get_method_from_name_t>(handle, "il2cpp_class_get_method_from_name");
    auto method_get_name = symbol<method_get_name_t>(handle, "il2cpp_method_get_name");
    auto method_get_param_count =
        symbol<method_get_param_count_t>(handle, "il2cpp_method_get_param_count");
    auto method_get_param = symbol<method_get_param_t>(handle, "il2cpp_method_get_param");
    auto type_get_name = symbol<type_get_name_t>(handle, "il2cpp_type_get_name");
    auto il2cpp_free = symbol<il2cpp_free_t>(handle, "il2cpp_free");
    if (!domain_get_assemblies || !assembly_get_image || !image_get_name
        || !class_from_name || !class_get_name || !class_get_namespace || !class_get_method
        || !method_get_name || !method_get_param_count || !method_get_param
        || !type_get_name || !il2cpp_free) {
      std::snprintf(capture_result, sizeof(capture_result), "status=api-missing");
      break;
    }

    size_t count = 0;
    const void** assemblies = domain_get_assemblies(nullptr, &count);
    if (assemblies == nullptr || count == 0) {
      std::snprintf(capture_result, sizeof(capture_result),
                    "status=runtime-not-ready assemblies=%zu", count);
      break;
    }
    void* image = nullptr;
    for (size_t index = 0; index < count; ++index) {
      void* candidate = assembly_get_image(assemblies[index]);
      const char* name = candidate == nullptr ? nullptr : image_get_name(candidate);
      if (name != nullptr && std::strcmp(name, kImage) == 0) {
        image = candidate;
        break;
      }
    }
    if (image == nullptr) {
      std::snprintf(capture_result, sizeof(capture_result),
                    "status=image-missing image=%s assemblies=%zu", kImage, count);
      break;
    }
    void* klass = class_from_name(image, kNamespace, kClass);
    if (klass == nullptr) {
      std::snprintf(capture_result, sizeof(capture_result),
                    "status=class-missing namespace=%s class=%s", kNamespace, kClass);
      break;
    }
    const void* method = class_get_method(klass, kMethod, kParameterCount);
    if (method == nullptr) {
      std::snprintf(capture_result, sizeof(capture_result),
                    "status=method-missing method=%s params=%d", kMethod, kParameterCount);
      break;
    }
    unsigned int actual_count = method_get_param_count(method);
    const char* actual_name = method_get_name(method);
    const void* parameter = actual_count == 0 ? nullptr : method_get_param(method, 0);
    parameter_name = parameter == nullptr ? nullptr : type_get_name(parameter);
    std::snprintf(capture_result, sizeof(capture_result),
                  "status=ok image=%s namespace=%s class=%s method=%s params=%u param0=%s address=%p",
                  kImage, class_get_namespace(klass), class_get_name(klass), actual_name,
                  actual_count, parameter_name == nullptr ? "" : parameter_name, method);
    if (parameter_name != nullptr) {
      il2cpp_free(parameter_name);
      parameter_name = nullptr;
    }
  } while (false);

  if (handle != nullptr) shadowhook_dlclose(handle);
  if (capture_result[0] == '\0') {
    std::snprintf(capture_result, sizeof(capture_result), "status=capture-failed");
  }
  capture_state.store(kCaptureReady, std::memory_order_release);
}

jstring inspect(JNIEnv* env, jstring library_path, jstring image_name, jstring namespace_name,
                jstring class_name, jstring method_name, jint parameter_count) {
  const char* path = utf(env, library_path);
  const char* expected_image = utf(env, image_name);
  const char* expected_namespace = utf(env, namespace_name);
  const char* expected_class = utf(env, class_name);
  const char* expected_method = utf(env, method_name);
  char result[1024]{};

  bool selector_matches = expected_image != nullptr && expected_namespace != nullptr
      && expected_class != nullptr && expected_method != nullptr
      && std::strcmp(expected_image, kImage) == 0
      && std::strcmp(expected_namespace, kNamespace) == 0
      && std::strcmp(expected_class, kClass) == 0
      && std::strcmp(expected_method, kMethod) == 0
      && parameter_count == kParameterCount;
  if (!selector_matches) {
    std::snprintf(result, sizeof(result), "status=selector-mismatch");
  } else {
    uint32_t state = capture_state.load(std::memory_order_acquire);
    if (state == kCaptureReady) {
      std::snprintf(result, sizeof(result), "%s", capture_result);
    } else {
      std::snprintf(result, sizeof(result), "status=%s",
                    state == kCaptureWriting ? "capture-in-progress" : "capture-pending");
    }
  }

  release(env, library_path, path);
  release(env, image_name, expected_image);
  release(env, namespace_name, expected_namespace);
  release(env, class_name, expected_class);
  release(env, method_name, expected_method);
  return env->NewStringUTF(result);
}
}
