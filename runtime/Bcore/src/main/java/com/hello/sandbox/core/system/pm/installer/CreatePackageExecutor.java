package com.hello.sandbox.core.system.pm.installer;

import com.hello.sandbox.core.env.BEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** The registry enumerates data/app; an incomplete install must never be an entry in it. */
public final class CreatePackageExecutor {
  public static Path exec(String id) throws IOException {
    Path root = BEnvironment.getAppRootDir().toPath();
    Files.createDirectories(root);
    return Files.createDirectory(root.resolveSibling(".install-" + id));
  }
}
