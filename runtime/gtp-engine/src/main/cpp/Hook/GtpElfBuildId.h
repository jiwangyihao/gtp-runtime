#ifndef GTP_ELF_BUILD_ID_H
#define GTP_ELF_BUILD_ID_H

#include <jni.h>
namespace gtp_elf {
jstring read_build_id(JNIEnv* env, jstring library_path);
}
#endif
