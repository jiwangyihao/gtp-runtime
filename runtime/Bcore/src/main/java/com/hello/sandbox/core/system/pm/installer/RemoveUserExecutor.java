package com.hello.sandbox.core.system.pm.installer;

import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.pm.BPackageSettings;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.utils.Slog;
import java.io.IOException;

/** Created by Milk on 4/24/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug 创建用户相关 */
public class RemoveUserExecutor implements Executor {

  @Override
  public int exec(BPackageSettings ps, InstallOption option, int userId) {
    String packageName = ps.pkg.packageName;
    try {
      UninstallFiles.remove(BEnvironment.getDataDir(packageName, userId).toPath());
      UninstallFiles.remove(BEnvironment.getDeDataDir(packageName, userId).toPath());
      UninstallFiles.remove(BEnvironment.getExternalDataDir(packageName, userId).toPath());
      return 0;
    } catch (IOException | SecurityException failure) {
      Slog.w("RemoveUserExecutor", "User data removal failed: " + failure);
      return -1;
    }
  }
}
