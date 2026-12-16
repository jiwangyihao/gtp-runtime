#include <jni.h>
#include "Hook/GtpDeclarativeHooks.h"
#include "Hook/GtpElfBuildId.h"
#include "Hook/GtpEngineModuleApi.h"
#include "Hook/GtpHookRuntime.h"
#include "Hook/GtpIl2CppImageOverlay.h"
#include "Hook/GtpIl2CppInitObserver.h"
#include "Hook/GtpIl2CppInspector.h"
#include "Hook/GtpIl2CppProbe.h"
#include "Hook/GtpIl2CppTextHook.h"

namespace {

constexpr const char* kEngineNativeClass = "io/github/community/gtp/engine/GtpEngineNative";

jlong engineModuleApiPointer(JNIEnv*, jclass) {
  return reinterpret_cast<jlong>(gtp_engine_modules::api());
}

jint installHookRuntimeObserver(JNIEnv*, jclass) {
  return gtp_hook_runtime::install();
}

jobjectArray drainHookRuntimeEvents(JNIEnv* env, jclass) {
  return gtp_hook_runtime::drain(env);
}

void resetHookRuntimeObserver(JNIEnv*, jclass) {
  gtp_hook_runtime::reset();
}

jstring inspectIl2CppAdapter(JNIEnv* env, jclass, jstring library_path, jstring image_name,
                             jstring namespace_name, jstring class_name, jstring method_name,
                             jint parameter_count) {
  return gtp_il2cpp::inspect(env, library_path, image_name, namespace_name, class_name,
                             method_name, parameter_count);
}

jstring readElfBuildId(JNIEnv* env, jclass, jstring library_path) {
  return gtp_elf::read_build_id(env, library_path);
}

void captureIl2CppAdapter(JNIEnv* env, jclass, jstring library_path) {
  if (library_path == nullptr) return;
  const char* path = env->GetStringUTFChars(library_path, nullptr);
  if (path == nullptr) return;
  gtp_il2cpp_probe::activate_loaded(path);
  gtp_il2cpp::capture_after_init(path);
  env->ReleaseStringUTFChars(library_path, path);
}

jstring readIl2CppProbeState(JNIEnv* env, jclass) {
  return gtp_il2cpp_probe::state(env);
}

void uninstallIl2CppProbe(JNIEnv*, jclass) {
  gtp_il2cpp_probe::uninstall();
}

jstring installIl2CppInitObserver(JNIEnv* env, jclass, jstring library_path) {
  return gtp_il2cpp_init::prepare(env, library_path);
}

jboolean isIl2CppInitialized(JNIEnv*, jclass) {
  return static_cast<jboolean>(gtp_il2cpp_init::ready());
}

jstring readIl2CppInitState(JNIEnv* env, jclass) {
  return gtp_il2cpp_init::state(env);
}

void uninstallIl2CppInitObserver(JNIEnv*, jclass) {
  gtp_il2cpp_init::uninstall();
}

void configureIl2CppTextRules(JNIEnv* env, jclass, jobjectArray sources,
                              jobjectArray targets, jobjectArray ids) {
  gtp_il2cpp_text::configure(env, sources, targets, ids);
}

void configureIl2CppTextAssets(JNIEnv* env, jclass, jobjectArray sources,
                               jobjectArray targets, jobjectArray ids, jbooleanArray cell_fallback,
                               jobjectArray entry_sources, jobjectArray entry_targets,
                               jobjectArray term_sources, jobjectArray term_targets,
                               jintArray term_tiers, jbooleanArray term_whole) {
  gtp_il2cpp_text::configure_assets(env, sources, targets, ids, cell_fallback, entry_sources,
                                    entry_targets, term_sources, term_targets, term_tiers,
                                    term_whole);
}

void configureIl2CppContextRules(JNIEnv* env, jclass, jobjectArray sources,
                                 jobjectArray targets, jobjectArray ids, jobjectArray ancestors) {
  gtp_il2cpp_text::configure_contexts(env, sources, targets, ids, ancestors);
}

void configureIl2CppImageOverlays(JNIEnv* env, jclass, jobjectArray selectors,
                                  jobjectArray layouts, jobjectArray pngs) {
  gtp_il2cpp_images::configure(env, selectors, layouts, pngs);
}

void configureDeclarativeTableHooks(JNIEnv* env, jclass, jobjectArray ids,
                                    jobjectArray assemblies, jobjectArray namespaces,
                                    jobjectArray classes, jobjectArray methods,
                                    jbooleanArray is_static, jobjectArray return_types,
                                    jobjectArray param_types) {
  gtp_declarative_hooks::configure_table_hooks(env, ids, assemblies, namespaces, classes,
                                               methods, is_static, return_types, param_types);
}

void configureDeclarativeImageOwners(JNIEnv* env, jclass, jobjectArray owner_ids,
                                     jobjectArray owner_assemblies, jobjectArray owner_namespaces,
                                     jobjectArray owner_classes, jintArray addr_kinds,
                                     jobjectArray addr_names, jintArray img_kinds,
                                     jobjectArray img_names, jbooleanArray img_is_array,
                                     jintArray method_owner_indices, jobjectArray method_names,
                                     jbooleanArray method_removed,
                                     jobjectArray method_return_types,
                                     jobjectArray method_param_types) {
  gtp_declarative_hooks::configure_image_owners(
      env, owner_ids, owner_assemblies, owner_namespaces, owner_classes, addr_kinds, addr_names,
      img_kinds, img_names, img_is_array, method_owner_indices, method_names, method_removed,
      method_return_types, method_param_types);
}

void configureDeclarativeComposers(JNIEnv* env, jclass, jobjectArray ids, jintArray kinds,
                                   jobjectArray markers, jobjectArray line_prefixes,
                                   jintArray max_input_units, jintArray max_output_units,
                                   jobjectArray template_inputs, jobjectArray template_outputs) {
  gtp_declarative_hooks::configure_composers(env, ids, kinds, markers, line_prefixes,
      max_input_units, max_output_units, template_inputs, template_outputs);
}

jstring installIl2CppTextHook(JNIEnv* env, jclass, jstring library_path,
                              jstring image_name, jstring namespace_name,
                              jstring class_name, jstring method_name,
                              jint parameter_count) {
  return gtp_il2cpp_text::install(env, library_path, image_name, namespace_name,
                                  class_name, method_name, parameter_count);
}

jobjectArray drainIl2CppTextEvents(JNIEnv* env, jclass) {
  return gtp_il2cpp_text::drain(env);
}

jstring readIl2CppTextHookState(JNIEnv* env, jclass) {
  return gtp_il2cpp_text::state(env);
}

void uninstallIl2CppTextHook(JNIEnv*, jclass) {
  gtp_il2cpp_text::uninstall();
}

JNINativeMethod gEngineMethods[] = {
    {"engineModuleApiPointer", "()J", reinterpret_cast<void*>(engineModuleApiPointer)},
    {"installHookRuntimeObserver", "()I", reinterpret_cast<void*>(installHookRuntimeObserver)},
    {"drainHookRuntimeEvents", "()[Ljava/lang/String;",
     reinterpret_cast<void*>(drainHookRuntimeEvents)},
    {"resetHookRuntimeObserver", "()V", reinterpret_cast<void*>(resetHookRuntimeObserver)},
    {"inspectIl2CppAdapter",
     "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)Ljava/lang/String;",
     reinterpret_cast<void*>(inspectIl2CppAdapter)},
    {"readElfBuildId", "(Ljava/lang/String;)Ljava/lang/String;",
     reinterpret_cast<void*>(readElfBuildId)},
    {"captureIl2CppAdapter", "(Ljava/lang/String;)V",
     reinterpret_cast<void*>(captureIl2CppAdapter)},
    {"readIl2CppProbeState", "()Ljava/lang/String;",
     reinterpret_cast<void*>(readIl2CppProbeState)},
    {"uninstallIl2CppProbe", "()V", reinterpret_cast<void*>(uninstallIl2CppProbe)},
    {"installIl2CppInitObserver", "(Ljava/lang/String;)Ljava/lang/String;",
     reinterpret_cast<void*>(installIl2CppInitObserver)},
    {"isIl2CppInitialized", "()Z", reinterpret_cast<void*>(isIl2CppInitialized)},
    {"readIl2CppInitState", "()Ljava/lang/String;",
     reinterpret_cast<void*>(readIl2CppInitState)},
    {"uninstallIl2CppInitObserver", "()V", reinterpret_cast<void*>(uninstallIl2CppInitObserver)},
    {"configureIl2CppTextRules",
     "([Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;)V",
     reinterpret_cast<void*>(configureIl2CppTextRules)},
    {"configureIl2CppTextAssets",
     "([Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[Z[Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[I[Z)V",
     reinterpret_cast<void*>(configureIl2CppTextAssets)},
    {"configureIl2CppContextRules",
     "([Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[[Ljava/lang/String;)V",
     reinterpret_cast<void*>(configureIl2CppContextRules)},
    {"configureIl2CppImageOverlays", "([[Ljava/lang/String;[[I[[B)V",
     reinterpret_cast<void*>(configureIl2CppImageOverlays)},
    {"configureDeclarativeTableHooks",
     "([Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[Z[Ljava/lang/String;[[[Ljava/lang/String;)V",
     reinterpret_cast<void*>(configureDeclarativeTableHooks)},
    {"configureDeclarativeImageOwners",
     "([Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[Ljava/lang/String;[I[Ljava/lang/String;[I[Ljava/lang/String;[Z[I[Ljava/lang/String;[Z[[Ljava/lang/String;[[[Ljava/lang/String;)V",
     reinterpret_cast<void*>(configureDeclarativeImageOwners)},
    {"configureDeclarativeComposers",
     "([Ljava/lang/String;[I[Ljava/lang/String;[[Ljava/lang/String;[I[I[[[Ljava/lang/String;[[[Ljava/lang/String;)V",
     reinterpret_cast<void*>(configureDeclarativeComposers)},
    {"installIl2CppTextHook",
     "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)Ljava/lang/String;",
     reinterpret_cast<void*>(installIl2CppTextHook)},
    {"drainIl2CppTextEvents", "()[Ljava/lang/String;",
     reinterpret_cast<void*>(drainIl2CppTextEvents)},
    {"readIl2CppTextHookState", "()Ljava/lang/String;",
     reinterpret_cast<void*>(readIl2CppTextHookState)},
    {"uninstallIl2CppTextHook", "()V", reinterpret_cast<void*>(uninstallIl2CppTextHook)},
};

}  // namespace

JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
  JNIEnv* env = nullptr;
  if (vm == nullptr
      || vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK
      || env == nullptr) {
    return JNI_EVERSION;
  }
  jclass clazz = env->FindClass(kEngineNativeClass);
  if (clazz == nullptr) return JNI_ERR;
  const jint rc = env->RegisterNatives(
      clazz, gEngineMethods,
      static_cast<jint>(sizeof(gEngineMethods) / sizeof(gEngineMethods[0])));
  env->DeleteLocalRef(clazz);
  return rc == JNI_OK ? JNI_VERSION_1_6 : JNI_ERR;
}
