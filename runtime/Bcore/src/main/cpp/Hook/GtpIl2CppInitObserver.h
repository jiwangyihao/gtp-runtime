#ifndef GTP_IL2CPP_INIT_OBSERVER_H
#define GTP_IL2CPP_INIT_OBSERVER_H

#include <jni.h>
namespace gtp_il2cpp_init {
jstring prepare(JNIEnv* env, jstring library_path);
void activate_loaded(const char* library_path);
jstring state(JNIEnv* env);
bool ready();
void uninstall();
}
#endif
