#!/usr/bin/env python3
"""Offline real-source compilation and query transaction regressions. No Gradle, device or network."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
import shutil
import zipfile

HERE = Path(__file__).resolve().parent
RUNTIME = HERE.parents[1]
ROOT = RUNTIME.parent
CACHE = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
SDK = Path(os.environ.get("ANDROID_HOME", os.environ.get("ANDROID_SDK_ROOT", Path.home() / "Android/Sdk")))
FRAMEWORK = Path(os.environ.get("ROBOLECTRIC_ANDROID_JAR", Path.home() / ".m2/repository/org/robolectric/android-all-instrumented/14-robolectric-10818077-i7/android-all-instrumented-14-robolectric-10818077-i7.jar"))
MODULES = ["Bcore", "Bcore/black-fake", "Bcore/black-hook", "Bcore/pine-core", "Bcore/pine-xposed", "Bcore/pine-xposed-res", "android-mirror", "gtp-engine", "community-core", "hook-runtime-core", "provider-lease-core", "translation-core"]
USER_FILES = ["runtime/Bcore/src/main/java/com/hello/sandbox/" + name for name in (
    "core/system/user/BUserManagerService.java", "core/system/user/BUserInfo.java", "core/system/user/BUserStatus.java",
    "fake/frameworks/BUserManager.java", "SandBoxCore.java",
)] + ["runtime/Bcore/src/main/aidl/com/hello/sandbox/core/system/user/" + name for name in ("IBUserManagerService.aidl", "BUserInfo.aidl")]
DEPENDENCIES = [("org.robolectric", m, "4.14.1") for m in ("annotations", "junit", "pluginapi", "resources", "sandbox", "shadowapi", "utils", "utils-reflector", "plugins-maven-dependency-resolver", "robolectric", "shadows-framework", "nativeruntime")] + [
    ("org.robolectric", "nativeruntime-dist-compat", "1.0.16"),
    ("junit", "junit", "4.13.2"), ("org.hamcrest", "hamcrest-core", "1.3"),
    ("javax.inject", "javax.inject", "1"), ("javax.annotation", "javax.annotation-api", "1.3.2"),
    ("com.google.guava", "guava", "33.4.0-jre"), ("com.google.guava", "failureaccess", "1.0.2"),
    ("com.google.code.findbugs", "jsr305", "3.0.2"), ("org.checkerframework", "checker-qual", "3.43.0"),
    ("com.google.errorprone", "error_prone_annotation", "2.34.0"), ("com.google.errorprone", "error_prone_annotations", "2.41.0"),
    ("com.google.auto.value", "auto-value-annotations", "1.11.0"), ("org.bouncycastle", "bcprov-jdk18on", "1.80.2"),
    ("org.conscrypt", "conscrypt-openjdk-uber", "2.5.2"), ("org.yaml", "snakeyaml", "2.3"),
    ("com.google.testparameterinjector", "test-parameter-injector", "1.18"),
    ("com.almworks.sqlite4java", "sqlite4java", "1.0.392"), ("com.ibm.icu", "icu4j", "75.1"),
    ("org.json", "json", "20240303"), ("androidx.annotation", "annotation-jvm", "1.9.1"),
    ("com.github.CodingGay.BlackReflection", "core", "1.1.2"),
] + [("org.ow2.asm", m, "9.9") for m in ("asm", "asm-commons", "asm-util", "asm-tree", "asm-analysis")]


def artifact(group, module, version, extension="jar"):
    files = list((CACHE / group / module / version).glob(f"*/{module}-{version}.{extension}"))
    if len(files) != 1:
        raise RuntimeError(f"missing or ambiguous pinned cache artifact {group}:{module}:{version}@{extension}")
    return files[0]


def run(args, timeout=30):
    started = time.monotonic()
    print("RUN", *map(str, args[:7]), flush=True)
    command = list(map(str, args))
    with subprocess.Popen(command, cwd=ROOT) as process:
        try:
            code = process.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            try:
                if command[0] in ("java", "javac"):
                    subprocess.run(["jcmd", str(process.pid), "Thread.print"], timeout=5, check=False)
            finally:
                process.kill()
                process.wait()
            raise
        if code: raise subprocess.CalledProcessError(code, command)
    print(f"STAGE_SECONDS={time.monotonic()-started:.3f}", flush=True)


def extract_aar(path, work, resource_only_ok=False):
    target = work / (path.stem + "-classes.jar")
    with zipfile.ZipFile(path) as archive:
        if resource_only_ok and "classes.jar" not in archive.namelist():
            print("RESOURCE_ONLY_AAR", path, flush=True)
            return None
        target.write_bytes(archive.read("classes.jar"))
    return target


def kotlin_library(group, module, version, work):
    files = list((CACHE / group / module / version).glob("*/*.aar"))
    if len(files) != 1: raise RuntimeError(f"missing or ambiguous Kotlin AAR {group}:{module}:{version}")
    return extract_aar(files[0], work)


def compile_host_kotlin(work, base_classpath, jars):
    import xml.etree.ElementTree as ET
    generated = work / "host-generated"
    generated.mkdir(exist_ok=True)
    resource_zip = work / "resources/host.zip"
    run([SDK / "build-tools/36.1.0/aapt2", "compile", "--dir", RUNTIME / "app/src/main/res", "-o", resource_zip])
    manifest = ET.parse(RUNTIME / "app/src/main/AndroidManifest.xml")
    manifest.getroot().set("package", "com.rosan.installer")
    resource_manifest = work / "resources/HostManifest.xml"
    manifest.write(resource_manifest, encoding="utf-8")
    run([SDK / "build-tools/36.1.0/aapt2", "link", "--static-lib", "--merge-only", "--manifest", resource_manifest,
         "-I", SDK / "platforms/android-37.0/android.jar", "--min-sdk-version", "36", "--target-sdk-version", "36",
         "--java", generated, "--custom-package", "com.rosan.installer",
         "-o", work / "resources/host.ap_", resource_zip])
    props = dict(line.split("=", 1) for line in (RUNTIME / "app/gradle.properties").read_text().splitlines() if "=" in line)
    config = generated / "com/rosan/installer/BuildConfig.java"
    config.write_text("package com.rosan.installer; public final class BuildConfig { public static final int VERSION_CODE = "
                      + props["app_versionCode"] + "; public static final String VERSION_NAME = "
                      + json.dumps(props["app_versionName"]) + "; }\n")
    kotlin_jars = [artifact("org.jetbrains.kotlin", "kotlin-stdlib", "2.4.20"),
                   artifact("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm", "1.11.0"),
                   artifact("org.jetbrains.kotlinx", "kotlinx-serialization-core-jvm", "1.11.0"),
                   artifact("org.jetbrains", "annotations", "26.0.2"),
                   artifact("com.android.tools.build", "apksig", "9.4.1")]
    for group, module, version in [("androidx.compose.runtime", "runtime-android", "1.13.0-alpha01"),
                                  ("androidx.lifecycle", "lifecycle-viewmodel-android", "2.11.0"),
                                  ("androidx.core", "core-ktx", "1.19.0")]:
        kotlin_jars.append(kotlin_library(group, module, version, work))
    # Production Kotlin needs the public SDK and business bytecode, not Robolectric's SDK implementation.
    business = [Path(entry) for entry in base_classpath.split(os.pathsep) if Path(entry).is_dir()]
    android_support = [path for path in jars if "/androidx." in str(path) or path.name.startswith(
        ("core-", "lifecycle-", "savedstate-", "collection-", "activity-", "fragment-", "annotation-"))]
    kotlin_cp = os.pathsep.join(map(str, dict.fromkeys([work / "classes", *business, SDK / "platforms/android-37.0/android.jar", *kotlin_jars, *android_support])))
    test_cp = kotlin_cp + os.pathsep + os.pathsep.join(entry for entry in base_classpath.split(os.pathsep)
        if "android-all" not in entry and not entry.endswith("/android.jar"))
    pre_java = list(generated.rglob("*.java")) + [RUNTIME / "app/src/main/java/io/github/community/gtp/xposed/GtpXposedStatus.java",
                 RUNTIME / "hidden-api/src/main/java/android/content/res/ApkAssets.java"]
    run(["javac", "-J-XX:ActiveProcessorCount=2", "-proc:none", "--release", "21", "-cp", kotlin_cp, "-d", work / "classes", *pre_java])
    host = RUNTIME / "app/src/main/kotlin/com/rosan/installer"
    kotlin_sources = [host / "ui/gtp" / name for name in ("GtpHostRepository.kt", "GtpHostViewModel.kt", "GtpHostModels.kt", "GtpOnlineState.kt", "GtpHostConfiguration.kt", "GtpMicrogBootstrap.kt")]
    kotlin_sources += [host / "domain/settings/repository/AppSettingsRepository.kt"]
    kotlin_sources += sorted((host / "domain/settings/model/preferences").rglob("*.kt"))
    kotlin_sources += [host / "domain/settings/model" / name for name in ("app/NamedPackage.kt", "app/SharedUid.kt", "config/Authorization.kt", "config/InstallModes.kt")]
    kotlin_tests = [RUNTIME / "app/src/test/kotlin/com/rosan/installer/ui/gtp/GtpHostInstallationQueryTest.kt"]
    compiler_jars = [artifact("org.jetbrains.kotlin", module, "2.4.20") for module in ("kotlin-compiler-embeddable", "kotlin-stdlib", "kotlin-script-runtime", "kotlin-daemon-embeddable")]
    compiler_jars += [artifact("org.jetbrains.kotlin", "kotlin-reflect", "1.6.10"), artifact("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm", "1.11.0"), artifact("org.jetbrains", "annotations", "26.0.2")]
    print("REAL_KOTLIN_PRODUCTION_SOURCES", len(kotlin_sources), "compiler=2.4.20 JVM=21 NO_HOST_DOUBLES", flush=True)
    compiler_command = ["java", "-Xmx768m", "-XX:ActiveProcessorCount=2", "-XX:TieredStopAtLevel=1", "-cp", os.pathsep.join(map(str, compiler_jars)),
                        "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect", "-jvm-target", "21"]
    run([*compiler_command, "-module-name", "gtp-query-settings", "-classpath", kotlin_cp,
         "-d", work / "classes", *kotlin_sources[6:]], timeout=60)
    run([*compiler_command, "-module-name", "gtp-query-host", "-classpath", kotlin_cp,
         "-d", work / "classes", *kotlin_sources[:6]], timeout=120)
    run([*compiler_command, "-module-name", "gtp-query-host-tests", "-Xfriend-paths=" + str(work / "classes"),
         "-classpath", test_cp, "-d", work / "classes", *kotlin_tests], timeout=90)
    activity_sources = [RUNTIME / "app/src/main/java/io/github/community/gtp/host/GtpInstallationQueryActivity.java",
                        RUNTIME / "app/src/test/java/io/github/community/gtp/host/GtpInstallationQueryActivityTest.java"]
    run(["javac", "-J-XX:ActiveProcessorCount=2", "-proc:none", "--release", "21", "-cp", test_cp + os.pathsep + str(FRAMEWORK), "-d", work / "classes", *activity_sources])
    jars[:0] = kotlin_jars
    return kotlin_sources + pre_java + activity_sources, kotlin_tests


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--build", type=Path, default=ROOT / ".scratch/r130-query/build")
    parser.add_argument("--compile-only", action="store_true")
    parser.add_argument("--user-source-root", type=Path, default=ROOT, help="actual user-table source worktree/root, never interface doubles")
    args = parser.parse_args()
    work = args.build.resolve()
    for name in ("generated", "host-generated", "classes"):
        directory = work / name
        if directory.is_dir(): shutil.rmtree(directory)
    for name in ("classes", "generated", "resources", "tools", "data"):
        (work / name).mkdir(parents=True, exist_ok=True)
    jars = [artifact(*dependency) for dependency in DEPENDENCIES]
    for group, module, version in [("androidx.test", "monitor", "1.7.2"), ("androidx.test.espresso", "espresso-idling-resource", "3.6.1"), ("androidx.appcompat", "appcompat", "1.2.0"), ("com.bytedance.android", "shadowhook", "1.1.1"), ("org.lsposed.hiddenapibypass", "hiddenapibypass", "6.1")]:
        jars.append(extract_aar(artifact(group, module, version, "aar"), work))
    overlay = work / "user-source"
    overrides = {}
    for relative in USER_FILES:
        actual = args.user_source_root.resolve() / relative
        copied = overlay / relative
        copied.parent.mkdir(parents=True, exist_ok=True)
        copied.write_bytes(actual.read_bytes())
        overrides[relative] = copied
    print("ACTUAL_USER_SOURCE_ROOT", args.user_source_root.resolve(), flush=True)
    # Real cached AndroidX bytecode is used for the retained UI superclass dependencies.
    # This is a compile classpath, not an AndroidX resource/manifest or app-assembly claim.
    for group in ("androidx.activity", "androidx.fragment", "androidx.core", "androidx.lifecycle", "androidx.savedstate", "androidx.collection", "androidx.arch.core", "androidx.customview", "androidx.loader"):
        parent = CACHE / group
        if not parent.is_dir():
            continue
        for module in sorted(parent.iterdir()):
            candidates = sorted(module.glob("*/*/*.jar")) + sorted(module.glob("*/*/*.aar"))
            if candidates:
                selected = max(candidates, key=lambda p: p.stat().st_mtime_ns)
                bytecode = extract_aar(selected, work, resource_only_ok=True) if selected.suffix == ".aar" else selected
                if bytecode is not None: jars.append(bytecode)
    cp = os.pathsep.join(map(str, [SDK / "platforms/android-36/android.jar", FRAMEWORK, *jars]))
    runtime_cp = os.pathsep.join(map(str, [work / "classes", *jars, FRAMEWORK]))
    generated = work / "generated"
    aidl_root = work / "aidl-input"
    aidl_inputs = []
    for module in ("android-mirror", "Bcore"):
        source_root = RUNTIME / module / "src/main/aidl"
        for source in source_root.rglob("*.aidl"):
            actual = overrides.get(str(source.relative_to(ROOT)), source)
            combined = aidl_root / source.relative_to(source_root)
            combined.parent.mkdir(parents=True, exist_ok=True)
            combined.write_bytes(actual.read_bytes())
            aidl_inputs.append(combined)
    run([SDK / "build-tools/36.1.0/aidl", "--lang=java", "--min_sdk_version=36", "--omit_invocation", "-o", generated, "-p", SDK / "platforms/android-36/framework.aidl", "-I", aidl_root, *aidl_inputs])
    # Static merge emits the complete R surface without resolving appcompat/theme dependencies.
    # This is real AAPT2 generation, not an app resource link or merged-manifest acceptance.
    resources = RUNTIME / "Bcore/src/main/res"
    resource_zip = work / "resources/bcore.zip"
    run([SDK / "build-tools/36.1.0/aapt2", "compile", "--dir", resources, "-o", resource_zip])
    import xml.etree.ElementTree as ET
    manifest_tree = ET.parse(RUNTIME / "Bcore/src/main/AndroidManifest.xml")
    manifest_tree.getroot().set("package", "com.hello.sandbox")
    resource_manifest = work / "resources/AndroidManifest.xml"
    manifest_tree.write(resource_manifest, encoding="utf-8")
    run([SDK / "build-tools/36.1.0/aapt2", "link", "--static-lib", "--merge-only", "--manifest", resource_manifest,
         "-I", SDK / "platforms/android-36/android.jar", "--java", generated, "--custom-package", "com.hello.sandbox",
         "-o", work / "resources/bcore.ap_", resource_zip])
    config = generated / "com/hello/sandbox/BuildConfig.java"
    config.parent.mkdir(parents=True, exist_ok=True)
    config.write_text("package com.hello.sandbox; public final class BuildConfig { public static final boolean DEBUG = true; }\n")
    sources = [p for module in MODULES for p in (RUNTIME / module / "src/main/java").rglob("*.java")]
    sources += list((RUNTIME / "Bcore/pine-xposed/src/main/apacheCommonsLang").rglob("*.java"))
    sources = [overrides.get(str(p.relative_to(ROOT)), p) for p in sources]
    sources += list(generated.rglob("*.java"))
    sources += [RUNTIME / "hidden-api/src/main/java/android/app/IBinderSession.java"]
    sources += [RUNTIME / "app/src/main/java/io/github/community/gtp/host/ContainerProcesses.java"]
    tests = [p for p in (RUNTIME / "Bcore/src/test/java").rglob("*Query*Test.java")]
    tests += [RUNTIME / "gtp-engine/src/test/java/io/github/community/gtp/runtime" / name for name in ("InstallationQueryStoreTest.java", "InstallationQueryWriterProcess.java")]
    processor = artifact("com.github.CodingGay.BlackReflection", "compiler", "1.1.2")
    processor_cp = os.pathsep.join(map(str, [processor, artifact("com.github.CodingGay.BlackReflection", "core", "1.1.2"), artifact("com.squareup", "javapoet", "1.13.0")]))
    print("REAL_PRODUCTION_SOURCE_COUNT", len(sources), "NO_DOMAIN_DOUBLES", flush=True)
    run(["javac", "-J-Xmx512m", "-J-XX:ActiveProcessorCount=2", "-J-XX:TieredStopAtLevel=1", "--release", "8", "-encoding", "UTF-8", "-cp", cp, "-processorpath", processor_cp, "-s", generated, "-d", work / "classes", *sources, *tests], timeout=35)
    host_sources, kotlin_tests = compile_host_kotlin(work, cp, jars)
    sources += host_sources
    runtime_cp = os.pathsep.join(map(str, [work / "classes", *jars, FRAMEWORK]))
    receipt = {"productionSources": {str(p.relative_to(ROOT)): hashlib.sha256(p.read_bytes()).hexdigest() for p in sources if p.is_relative_to(RUNTIME)}, "kotlinTests": {str(p.relative_to(ROOT)): hashlib.sha256(p.read_bytes()).hexdigest() for p in kotlin_tests}, "userSourceRoot": str(args.user_source_root.resolve()), "userSourceSnapshot": {relative: hashlib.sha256(copied.read_bytes()).hexdigest() for relative, copied in overrides.items()}, "compileClasspath": [str(p) for p in [SDK / "platforms/android-36/android.jar", FRAMEWORK, *jars]], "generatedAidlInputs": [str(p.relative_to(ROOT)) for p in aidl_inputs]}
    (work / "compile-receipt.json").write_text(json.dumps(receipt, indent=2) + "\n")
    print("REAL_PM_SETTINGS_TYPECHECK_OK", flush=True)
    fixture = work / "fixture.apk"
    certificate = work / "fixture-cert.der"
    if not fixture.is_file():
        unsigned = work / "fixture-unsigned.apk"
        key = work / "fixture-test-only.jks"
        run([SDK / "build-tools/36.1.0/aapt2", "link", "--manifest", HERE / "query-fixture/AndroidManifest.xml", "-I", SDK / "platforms/android-36/android.jar", "-o", unsigned])
        run(["keytool", "-J-XX:ActiveProcessorCount=2", "-J-XX:TieredStopAtLevel=1", "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048", "-validity", "365", "-dname", "CN=Local Query Test Fixture", "-keystore", key, "-storepass", "fixture-only", "-keypass", "fixture-only", "-noprompt"])
        run([SDK / "build-tools/36.1.0/apksigner", "sign", "--ks", key, "--ks-key-alias", "fixture", "--ks-pass", "pass:fixture-only", "--key-pass", "pass:fixture-only", "--out", fixture, unsigned])
        run(["keytool", "-J-XX:ActiveProcessorCount=2", "-exportcert", "-alias", "fixture", "-keystore", key, "-storepass", "fixture-only", "-file", certificate])
    if not args.compile_only:
        sdk_cache = work / "sdk-images"
        sdk_cache.mkdir(exist_ok=True)
        api29 = Path.home() / ".m2/repository/org/robolectric/android-all-instrumented/10-robolectric-5803371-i7/android-all-instrumented-10-robolectric-5803371-i7.jar"
        api35 = Path.home() / ".m2/repository/org/robolectric/android-all-instrumented/15-robolectric-12650502-i7/android-all-instrumented-15-robolectric-12650502-i7.jar"
        for image in (FRAMEWORK, api29, api35):
            if not image.is_file(): raise RuntimeError("missing offline SDK image: " + str(image))
            linked = sdk_cache / image.name
            if not linked.exists(): linked.symlink_to(image)
        run(["java", "-Xmx512m", "-XX:ActiveProcessorCount=2", "-XX:TieredStopAtLevel=1", "-Djava.security.manager=allow", "-Drobolectric.offline=true", "-Drobolectric.dependency.dir=" + str(sdk_cache), "-Djava.io.tmpdir=" + str(work / "data"), "-Dgtp.query.fixture.apk=" + str(fixture), "-Dgtp.query.fixture.cert=" + str(certificate), "-cp", runtime_cp, "org.junit.runner.JUnitCore", "io.github.community.gtp.runtime.InstallationQueryStoreTest", "com.hello.sandbox.core.system.pm.InstallationQueryPublisherTest", "com.hello.sandbox.core.system.pm.InstallationQueryTransactionsTest", "com.rosan.installer.ui.gtp.GtpHostInstallationQueryTest", "io.github.community.gtp.host.GtpInstallationQueryActivityTest"], timeout=90)

if __name__ == "__main__":
    main()
