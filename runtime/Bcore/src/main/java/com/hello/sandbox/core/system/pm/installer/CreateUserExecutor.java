package com.hello.sandbox.core.system.pm.installer;

import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.pm.BPackageSettings;
import com.hello.sandbox.entity.pm.InstallOption;
import java.io.IOException;
import java.nio.file.Files;

/** Existing data, including a user's lib directory, does not belong to the code generation. */
public class CreateUserExecutor implements Executor {
  @Override
  public int exec(BPackageSettings ps, InstallOption option, int userId) {
    String name = ps.pkg.packageName;
    try {
      Files.createDirectories(BEnvironment.getDataCacheDir(name, userId).toPath());
      Files.createDirectories(BEnvironment.getDataFilesDir(name, userId).toPath());
      Files.createDirectories(BEnvironment.getDataDatabasesDir(name, userId).toPath());
      Files.createDirectories(BEnvironment.getDeDataDir(name, userId).toPath());
      return 0;
    } catch (IOException | SecurityException failure) {
      return -1;
    }
  }
}
