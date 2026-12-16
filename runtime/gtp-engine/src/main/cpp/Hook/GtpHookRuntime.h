#ifndef GTP_HOOK_RUNTIME_NATIVE_H
#define GTP_HOOK_RUNTIME_NATIVE_H

#include <jni.h>

namespace gtp_hook_runtime {
int install();
jobjectArray drain(JNIEnv* env);
void reset();
}

#endif
