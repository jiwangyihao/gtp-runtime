#!/usr/bin/env python3
"""Offline JVM behavior tests for the user table and its direct Java callers.

Run: python3 runtime/Bcore/tests/run_user_transactions.py
Requires JAVA_HOME/JDK, ANDROID_HOME (SDK 36), the listed cached artifacts and API 34 image.
No Gradle daemon, APK build, network access or connected device is used.
"""

import argparse
import hashlib
import importlib.util
import json
import os
import shutil
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile


HERE = Path(__file__).resolve().parent
BCORE = HERE.parent
STORAGE_ONLY = "--storage-only" in sys.argv[1:]
CACHE = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
FRAMEWORK = Path(os.environ.get(
    "ROBOLECTRIC_ANDROID_JAR",
    Path.home() / ".m2/repository/org/robolectric/android-all-instrumented/14-robolectric-10818077-i7/android-all-instrumented-14-robolectric-10818077-i7.jar",
))
DEPENDENCIES = [
    ("org.robolectric", module, "4.14.1") for module in (
        "annotations", "junit", "pluginapi", "resources", "sandbox", "shadowapi",
        "utils", "utils-reflector", "plugins-maven-dependency-resolver", "robolectric",
        "shadows-framework", "nativeruntime",
    )
] + [
    ("org.robolectric", "nativeruntime-dist-compat", "1.0.16"),
    ("junit", "junit", "4.13.2"),
    ("org.hamcrest", "hamcrest-core", "1.3"),
    ("javax.inject", "javax.inject", "1"),
    ("javax.annotation", "javax.annotation-api", "1.3.2"),
    ("com.google.guava", "guava", "33.4.0-jre"),
    ("com.google.guava", "failureaccess", "1.0.2"),
    ("com.google.code.findbugs", "jsr305", "3.0.2"),
    ("org.checkerframework", "checker-qual", "3.43.0"),
    ("com.google.errorprone", "error_prone_annotation", "2.34.0"),
    ("com.google.errorprone", "error_prone_annotations", "2.41.0"),
    ("com.google.auto.value", "auto-value-annotations", "1.11.0"),
    ("org.bouncycastle", "bcprov-jdk18on", "1.80.2"),
    ("org.conscrypt", "conscrypt-openjdk-uber", "2.5.2"),
    ("org.yaml", "snakeyaml", "2.3"),
    ("com.google.testparameterinjector", "test-parameter-injector", "1.18"),
    ("com.almworks.sqlite4java", "sqlite4java", "1.0.392"),
    ("com.ibm.icu", "icu4j", "75.1"),
] + [("org.ow2.asm", module, "9.9") for module in (
    "asm", "asm-commons", "asm-util", "asm-tree", "asm-analysis",
)]


def artifact(group, module, version, extension="jar"):
    matches = list((CACHE / group / module / version).glob(f"*/{module}-{version}.{extension}"))
    if len(matches) != 1:
        raise SystemExit(f"Missing/ambiguous offline artifact: {group}:{module}:{version}@{extension}")
    return matches[0]


def generate_aidl(sdk, generated):
    root = BCORE / "src/main/aidl"
    names = ("user/IBUserManagerService",)
    for name in names:
        subprocess.run([
            str(sdk / "build-tools/36.1.0/aidl"), "--lang=java", "--min_sdk_version=36",
            "--omit_invocation", "-o", str(generated),
            "-p", str(sdk / "platforms/android-36/framework.aidl"),
            "-I", str(root), "-I", str(BCORE.parent / "android-mirror/src/main/aidl"),
            str(root / "com/hello/sandbox/core/system" / (name + ".aidl")),
        ], check=True, timeout=10)
    return sorted(generated.rglob("*.java"))


def run_real_integration():
    parser = argparse.ArgumentParser(description="Actual PM/Settings and user-table integration")
    parser.add_argument("--pm-source-root", type=Path, default=BCORE.parent.parent,
        help="actual query commit checkout/archive; never a PM or Settings double")
    parser.add_argument("--build", type=Path)
    args = parser.parse_args()
    root = args.pm_source_root.resolve()
    script = root / "runtime/Bcore/tests/run_query_transactions.py"
    if not script.is_file():
        raise SystemExit("Supply --pm-source-root containing the actual query commit runner")
    relative = Path("runtime/Bcore/src/test/java/com/hello/sandbox/core/system/pm/BUserTableQueryIntegrationTest.java")
    source = BCORE.parent.parent / relative
    target = root / relative
    if source.resolve() != target.resolve():
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source, target)
    spec = importlib.util.spec_from_file_location("actual_pm_query_validation", script)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    original_run = module.run
    base = "com.hello.sandbox.core.system.pm.InstallationQueryTransactionsTest"
    integrated = "com.hello.sandbox.core.system.pm.BUserTableQueryIntegrationTest"
    def integration_run(command, timeout=30):
        command = list(command)
        if "org.junit.runner.JUnitCore" in command and base in command:
            command[command.index(base)] = integrated
        return original_run(command, timeout=timeout)
    module.run = integration_run
    build = (args.build or root / ".scratch/r130-user-combined/build").resolve()
    previous = sys.argv
    sys.argv = [str(script), "--user-source-root", str(BCORE.parent.parent), "--build", str(build)]
    try:
        module.main()
    finally:
        sys.argv = previous
    receipt_path = build / "compile-receipt.json"
    receipt = json.loads(receipt_path.read_text())
    receipt["userIntegrationTest"] = {"path": str(relative),
        "sha256": hashlib.sha256(source.read_bytes()).hexdigest(), "class": integrated}
    receipt_path.write_text(json.dumps(receipt, indent=2) + "\n")


def main():
    if not STORAGE_ONLY:
        return run_real_integration()
    if not FRAMEWORK.is_file():
        raise SystemExit(f"Missing cached Robolectric API 34 image: {FRAMEWORK}")
    sdk_root = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk_root:
        raise SystemExit("Set ANDROID_HOME to the offline Android SDK containing build-tools 36.1.0")
    sdk = Path(sdk_root)
    compile_framework = os.environ.get("ROBOLECTRIC_COMPILE_JAR",
        str(sdk / "platforms/android-36/android.jar"))
    jars = [FRAMEWORK] + [artifact(*dependency) for dependency in DEPENDENCIES]
    with tempfile.TemporaryDirectory(prefix="gtp-user-transactions-") as temporary:
        work = Path(temporary)
        classes = work / "classes"
        data = work / "data"
        classes.mkdir()
        data.mkdir()
        sdk_images = work / "sdk-images"
        sdk_images.mkdir()
        # Robolectric also resolves its compile/resource SDK, independently of @Config(sdk=34).
        for image in FRAMEWORK.parent.parent.glob("*/*.jar"):
            (sdk_images / image.name).symlink_to(image)
        for group, module, version in (
            ("androidx.test", "monitor", "1.7.2"),
            ("androidx.test.espresso", "espresso-idling-resource", "3.6.1"),
        ):
            target = work / f"{module}.jar"
            with zipfile.ZipFile(artifact(group, module, version, "aar")) as archive:
                target.write_bytes(archive.read("classes.jar"))
            jars.append(target)
        production = ("core/system/user/BUserManagerService.java", "core/system/user/BUserInfo.java",
            "core/system/user/BUserStatus.java", "core/system/ISystemService.java",
            "fake/frameworks/BUserManager.java", "utils/FileUtils.java")
        sources = [BCORE / "src/main/java/com/hello/sandbox" / name for name in production]
        common = ("com/hello/sandbox/core/env/BEnvironment.java",
            "com/hello/sandbox/core/system/ServiceManager.java",
            "com/hello/sandbox/fake/frameworks/BlackManager.java",
            "com/hello/sandbox/tests/UserTestMain.java")
        sources += [HERE / "fixtures" / name for name in common]
        sources += sorted((HERE / "storage-fixtures").rglob("*.java"))
        sources += sorted((HERE / "storage-tests").rglob("*.java"))
        test_class = "com.hello.sandbox.core.system.user.BUserTableStorageTest"
        sources += generate_aidl(sdk, work / "generated")
        sources.append(BCORE.parent / "d1-harness/src/main/java/io/github/community/gtp/d1/harness/CommunityInstrumentation.java")
        classpath = os.pathsep.join(map(str, jars))
        # Public framework subclasses must compile against uninstrumented APIs. The SDK image
        # supplies hidden PackageParser types only; runtime uses the instrumented image alone.
        compiler_jars = [FRAMEWORK] + [artifact(*dependency) for dependency in DEPENDENCIES
            if dependency[0] in ("org.robolectric", "junit", "org.hamcrest")
            and dependency[1] != "nativeruntime-dist-compat"]
        compile_classpath = os.pathsep.join(map(str, [compile_framework, *compiler_jars]))
        print("Compiling real user service, FileUtils, facade, harness and SDK-generated Binder; PM=storage double", flush=True)
        subprocess.run([
            "javac", "-J-Xmx256m", "-J-XX:ActiveProcessorCount=2", "--release", "8",
            "-proc:none", "-cp", compile_classpath,
            "-d", str(classes), *map(str, sources),
        ], check=True, timeout=40)
        print("Running offline Robolectric API 34; all writable state is temporary", flush=True)
        command = [
            "java", "-Xmx512m", "-XX:ActiveProcessorCount=2", "-Drobolectric.offline=true",
            f"-Drobolectric.dependency.dir={sdk_images}",
            f"-Djava.io.tmpdir={data}", "-cp", str(classes) + os.pathsep + classpath,
            "com.hello.sandbox.tests.UserTestMain",
            test_class,
        ]
        with subprocess.Popen(command) as process:
            try:
                result = process.wait(timeout=20)
            except subprocess.TimeoutExpired:
                try:
                    subprocess.run(["jcmd", str(process.pid), "Thread.print"], timeout=8, check=False)
                finally:
                    process.kill()
                    process.wait()
                raise
            if result:
                raise subprocess.CalledProcessError(result, command)


if __name__ == "__main__":
    main()
