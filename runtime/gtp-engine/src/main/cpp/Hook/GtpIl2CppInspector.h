#ifndef GTP_IL2CPP_INSPECTOR_H
#define GTP_IL2CPP_INSPECTOR_H

#include <jni.h>

namespace gtp_il2cpp {
void reset_capture();
void capture_after_init(const char* library_path);
jstring inspect(JNIEnv* env, jstring library_path, jstring image_name, jstring namespace_name,
                jstring class_name, jstring method_name, jint parameter_count);
}

#endif
