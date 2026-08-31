#ifndef GTP_IL2CPP_TEXT_HOOK_H
#define GTP_IL2CPP_TEXT_HOOK_H

#include <jni.h>

namespace gtp_il2cpp_text {
void configure(JNIEnv* env, jobjectArray sources, jobjectArray targets, jobjectArray ids);
jstring install(JNIEnv* env, jstring library_path, jstring image_name, jstring namespace_name,
                jstring class_name, jstring method_name, jint parameter_count);
jobjectArray drain(JNIEnv* env);
jstring state(JNIEnv* env);
void uninstall();
}

#endif
