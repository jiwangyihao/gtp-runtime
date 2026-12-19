package com.hello.sandbox.core.system.pm;

import java.util.ArrayList;
import java.util.List;
import com.hello.sandbox.core.system.ISystemService;
import java.io.IOException;
import com.hello.sandbox.entity.pm.PackageInstallRequest;
import com.hello.sandbox.core.system.pm.installer.CreateUserExecutor;
import com.hello.sandbox.core.system.pm.installer.Executor;
import com.hello.sandbox.core.system.pm.installer.RemoveAppExecutor;
import com.hello.sandbox.core.system.pm.installer.RemoveUserExecutor;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.utils.Slog;

/** Created by Milk on 4/21/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class BPackageInstallerService extends IBPackageInstallerService.Stub
    implements ISystemService {
  private static final BPackageInstallerService sService = new BPackageInstallerService();

  public static BPackageInstallerService get() {
    return sService;
  }

  public static final String TAG = "BPackageInstallerService";

  @Override
  public int installPackageAsUser(BPackageSettings ps, int userId) {
    return BPackageManagerService.get().installFromInstaller(ps, userId);
  }

  PackageInstallTransaction prepareInstall(BPackageSettings candidate, BPackageSettings previous,
      PackageInstallRequest request, boolean materialized) throws IOException {
    PackageInstallTransaction transaction =
        new PackageInstallTransaction(candidate.pkg.packageName, previous);
    try {
      transaction.prepare(candidate, request, materialized);
      return transaction;
    } catch (IOException | RuntimeException failure) {
      transaction.close();
      throw failure;
    }
  }

  int prepareUser(BPackageSettings candidate, int userId) {
    return new CreateUserExecutor().exec(candidate, candidate.installOption, userId);
  }

  @Override
  public int uninstallPackageAsUser(BPackageSettings ps, boolean removeApp, int userId) {
    if (ps.pendingUninstall == null || !ps.pendingUninstall.hides(userId)) return -1;
    List<Executor> executors = new ArrayList<>();
    // 移除用户相关目录
    executors.add(new RemoveUserExecutor());
    if (removeApp) {
      // 移除App
      executors.add(new RemoveAppExecutor(ps.pendingUninstall.id));
    }
    InstallOption option = ps.installOption;
    for (Executor executor : executors) {
      int exec = executor.exec(ps, option, userId);
      Slog.d(
          TAG, "uninstallPackageAsUser: " + executor.getClass().getSimpleName() + " exec: " + exec);
      if (exec != 0) {
        return exec;
      }
    }
    return 0;
  }

  @Override
  public int clearPackage(BPackageSettings ps, int userId) {
    List<Executor> executors = new ArrayList<>();
    // 移除用户相关目录
    executors.add(new RemoveUserExecutor());
    // 创建用户环境相关操作
    executors.add(new CreateUserExecutor());
    InstallOption option = ps.installOption;
    for (Executor executor : executors) {
      int exec = executor.exec(ps, option, userId);
      Slog.d(
          TAG, "uninstallPackageAsUser: " + executor.getClass().getSimpleName() + " exec: " + exec);
      if (exec != 0) {
        return exec;
      }
    }
    return 0;
  }

  @Override
  public int updatePackage(BPackageSettings ps) {
    return BPackageManagerService.get().installFromInstaller(ps, null);
  }

  @Override
  public void systemReady() {}
}
