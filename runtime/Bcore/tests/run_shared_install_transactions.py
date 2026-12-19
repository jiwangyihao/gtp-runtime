#!/usr/bin/env python3
"""Run the shared-install cases on the offline run_user_transactions.py --build output."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import zipfile

from run_query_transactions import SDK, run


def fixture(work, split):
    tools = SDK / "build-tools/36.1.0"
    name = "upgrade-split" if split else "upgrade-base"
    manifest = work / (name + "-manifest") / "AndroidManifest.xml"
    manifest.parent.mkdir(exist_ok=True)
    attribute = ' split="config.fixture"' if split else ''
    manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android"
        package="sample.query.fixture" android:versionCode="18" android:versionName="1.18"{attribute}>
        <uses-sdk android:minSdkVersion="28" android:targetSdkVersion="28"/>
        <application android:hasCode="false" android:label="Shared installation fixture"/>
        </manifest>''')
    unsigned = work / (name + "-unsigned.apk")
    run([tools / "aapt2", "link", "--manifest", manifest, "-I", SDK / "platforms/android-36/android.jar",
         "-o", unsigned])
    with zipfile.ZipFile(unsigned, "a") as apk:
        for abi in ("arm64-v8a", "armeabi-v7a", "armeabi", "x86", "x86_64"):
            apk.writestr(f"lib/{abi}/lib{name}.so", f"native fixture: {name}")
    output = work / (name + ".apk")
    # Use the same ephemeral test identity as the runner's v17 APK, never a project signing key.
    subprocess.run([tools / "apksigner", "sign", "--ks", work / "fixture-test-only.jks",
                    "--ks-key-alias", "fixture", "--ks-pass", "pass:fixture-only",
                    "--key-pass", "pass:fixture-only", "--out", output, unsigned], check=True, timeout=15)
    return output


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--build", type=Path, required=True)
    work = parser.parse_args().build.resolve()
    receipt = json.loads((work / "compile-receipt.json").read_text())
    _, framework, *jars = receipt["compileClasspath"]
    classpath = os.pathsep.join([str(work / "classes"), *jars, framework])
    run(["java", "-Xmx512m", "-XX:ActiveProcessorCount=2", "-XX:TieredStopAtLevel=1",
         "-Djava.security.manager=allow", "-Drobolectric.offline=true",
         f"-Drobolectric.dependency.dir={work / 'sdk-images'}", f"-Djava.io.tmpdir={work / 'data'}",
         f"-Dgtp.query.fixture.apk={work / 'fixture.apk'}", f"-Dgtp.query.fixture.cert={work / 'fixture-cert.der'}",
         f"-Dgtp.install.base={fixture(work, False)}", f"-Dgtp.install.split={fixture(work, True)}",
         "-cp", classpath, "org.junit.runner.JUnitCore",
         "com.hello.sandbox.core.system.pm.SharedInstallQueryTransactionTest",
         "com.hello.sandbox.core.system.pm.PackageUninstallQueryTest"], timeout=45)


if __name__ == "__main__":
    main()
