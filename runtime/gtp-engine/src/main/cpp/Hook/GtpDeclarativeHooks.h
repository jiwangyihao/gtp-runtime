#pragma once

#include <gtp/engine_api.h>
#include <jni.h>
#include <cstddef>
#include <cstdint>

namespace gtp_declarative_hooks {

void configure_table_hooks(JNIEnv* env,
                           jobjectArray ids,
                           jobjectArray assemblies,
                           jobjectArray namespaces,
                           jobjectArray classes,
                           jobjectArray methods,
                           jbooleanArray is_static,
                           jobjectArray return_types,
                           jobjectArray param_types);

void configure_image_owners(JNIEnv* env,
                            jobjectArray owner_ids,
                            jobjectArray owner_assemblies,
                            jobjectArray owner_namespaces,
                            jobjectArray owner_classes,
                            jintArray addr_kinds,
                            jobjectArray addr_names,
                            jintArray img_kinds,
                            jobjectArray img_names,
                            jbooleanArray img_is_array,
                            jintArray method_owner_indices,
                            jobjectArray method_names,
                            jbooleanArray method_removed,
                            jobjectArray method_return_types,
                            jobjectArray method_param_types);

void configure_composers(JNIEnv* env,
                         jobjectArray ids,
                         jintArray kinds,
                         jobjectArray markers,
                         jobjectArray line_prefixes,
                         jintArray max_input_units,
                         jintArray max_output_units,
                         jobjectArray template_inputs,
                         jobjectArray template_outputs);

bool prepare(void* il2cpp_handle, char* error, size_t capacity);
bool install(char* error, size_t capacity);
void unhook();
void uninstall();

bool is_composition_key(const uint16_t* text, size_t size);
size_t compose(const uint16_t* text,
               size_t size,
               gtp_context_lookup_fn lookup,
               void* lookup_ctx,
               uint16_t* out,
               size_t capacity);
const gtp_image_owner_contract* image_owner();
void state(char* output, size_t capacity);

}  // namespace gtp_declarative_hooks
