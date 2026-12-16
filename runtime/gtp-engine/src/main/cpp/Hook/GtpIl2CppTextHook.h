#ifndef GTP_IL2CPP_TEXT_HOOK_H
#define GTP_IL2CPP_TEXT_HOOK_H

#include <jni.h>

namespace gtp_il2cpp_text {
void configure(JNIEnv* env, jobjectArray sources, jobjectArray targets, jobjectArray ids);
void configure_assets(JNIEnv* env, jobjectArray sources, jobjectArray targets, jobjectArray ids,
                      jbooleanArray cell_fallback, jobjectArray entry_sources,
                      jobjectArray entry_targets, jobjectArray term_sources,
                      jobjectArray term_targets, jintArray term_tiers, jbooleanArray term_whole);
void configure_contexts(JNIEnv* env, jobjectArray sources, jobjectArray targets,
                        jobjectArray ids, jobjectArray ancestors);
// 模块提供明文；表格匹配、计数和事件仍由引擎统一处理。
void* translate_table(void* il2cpp_string);
jstring install(JNIEnv* env, jstring library_path, jstring image_name, jstring namespace_name,
                jstring class_name, jstring method_name, jint parameter_count);
jobjectArray drain(JNIEnv* env);
jstring state(JNIEnv* env);
void uninstall();
}

#endif
