#pragma once

#include <jni.h>
#include <cstddef>

// Owned overlays or admitted Sprite replacements; original Texture bytes are untouched.
namespace gtp_il2cpp_images {
// All three arrays are required, including for the empty configuration. Throws
// IllegalArgumentException on invalid data, IllegalStateException while active.
// Selectors are String[4]: [resource,id,address,empty] or [sprite,id,name,texture].
// Each layout is [sourceWidth, sourceHeight, x, y, width, height, mode], top-left pixels.
void configure(JNIEnv* env, jobjectArray selectors, jobjectArray layouts, jobjectArray pngs);
// Resolve all managed contracts before installing any image hooks.
bool prepare(void* il2cpp_handle, char* error, size_t capacity);
bool install(char* error, size_t capacity);
void image_owner_event(void* owner, int removed);
// Thread-safe request. Unity cleanup runs on the next main-thread Canvas callback;
// state reports cleanupPending until that callback has released owned objects.
void uninstall();
void state(char* output, size_t capacity);
}
