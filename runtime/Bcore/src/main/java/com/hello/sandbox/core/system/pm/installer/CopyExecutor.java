package com.hello.sandbox.core.system.pm.installer;

import com.hello.sandbox.core.system.pm.BPackageSettings;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.utils.NativeUtils;
import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;

/** Copy only into a private generation. Metadata always refers to the final, not the staging path. */
public final class CopyExecutor {
  public static void exec(BPackageSettings candidate, Path stage, Path destination, boolean materialized)
      throws IOException {
    if (candidate.installOption.isFlag(InstallOption.FLAG_SYSTEM)) return;
    Path lib = Files.createDirectory(stage.resolve("lib"));
    Path splits = Files.createDirectory(stage.resolve("splits"));
    copy(candidate.pkg.baseCodePath, stage.resolve("base.apk"), lib, materialized);
    ArrayList<String> paths = new ArrayList<>();
    for (int i = 0; i < candidate.pkg.splitCodePaths.size(); i++) {
      String name = "split-" + i + ".apk";
      copy(candidate.pkg.splitCodePaths.get(i), splits.resolve(name), lib, materialized);
      paths.add(destination.resolve("splits").resolve(name).toString());
    }
    sync(lib);
    sync(splits);
    candidate.pkg.baseCodePath = destination.resolve("base.apk").toString();
    candidate.pkg.splitCodePaths = paths;
    candidate.pkg.applicationInfo.sourceDir = candidate.pkg.baseCodePath;
    candidate.pkg.applicationInfo.publicSourceDir = candidate.pkg.baseCodePath;
    candidate.pkg.applicationInfo.nativeLibraryDir = destination.resolve("lib").toString();
    candidate.pkg.applicationInfo.splitSourceDirs = paths.isEmpty() ? null : paths.toArray(new String[0]);
    candidate.pkg.applicationInfo.splitPublicSourceDirs = candidate.pkg.applicationInfo.splitSourceDirs;
  }

  private static void copy(String source, Path target, Path lib, boolean materialized) throws IOException {
    Path input = new File(source).toPath();
    long size = Files.size(input);
    // Only the PM's own URI/cluster scratch copies can be moved. Live APKs are always copied.
    if (materialized) Files.move(input, target, StandardCopyOption.ATOMIC_MOVE);
    else Files.copy(input, target);
    if (size == 0 || Files.size(target) != size || !target.toFile().setReadOnly()) {
      throw new IOException("incomplete APK copy: " + target);
    }
    sync(target);
    NativeUtils.copyNativeLib(target.toFile(), lib.toFile());
  }

  public static void sync(Path path) throws IOException {
    try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
      channel.force(true);
    }
  }
}
