#ifndef GTP_IL2CPP_PROBE_H
#define GTP_IL2CPP_PROBE_H

#include <jni.h>
namespace gtp_il2cpp_probe {
void activate_loaded(const char* library_path);
jstring state(JNIEnv* env);
void uninstall();
}
#endif
