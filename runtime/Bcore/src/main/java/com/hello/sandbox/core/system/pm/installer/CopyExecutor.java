package com.hello.sandbox.core.system.pm.installer;

import java.io.File;
import java.io.IOException;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.pm.BPackageSettings;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.utils.FileUtils;
import com.hello.sandbox.utils.NativeUtils;

/** Created by Milk on 4/24/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug 拷贝文件相关 */
public class CopyExecutor implements Executor {

  @Override
  public int exec(BPackageSettings ps, InstallOption option, int userId) {
    try {
      if (!option.isFlag(InstallOption.FLAG_SYSTEM)) {
        NativeUtils.copyNativeLib(
            new File(ps.pkg.baseCodePath), BEnvironment.getAppLibDir(ps.pkg.packageName));
        for (String splitPath : ps.pkg.splitCodePaths) {
          NativeUtils.copyNativeLib(
              new File(splitPath), BEnvironment.getAppLibDir(ps.pkg.packageName));
        }
      }
      if (option.isFlag(InstallOption.FLAG_STORAGE)) {
        File sourceBase = new File(ps.pkg.baseCodePath);
        File storedBase = BEnvironment.getBaseApkDir(ps.pkg.packageName);
        FileUtils.copyFile(sourceBase, storedBase);
        if (!storedBase.setReadOnly()) return -1;

        java.util.ArrayList<String> storedSplits = new java.util.ArrayList<>();
        FileUtils.mkdirs(BEnvironment.getSplitApkDir(ps.pkg.packageName));
        for (int i = 0; i < ps.pkg.splitCodePaths.size(); i++) {
          File storedSplit = BEnvironment.getSplitApkFile(ps.pkg.packageName, i);
          FileUtils.copyFile(new File(ps.pkg.splitCodePaths.get(i)), storedSplit);
          if (!storedSplit.setReadOnly()) return -1;
          storedSplits.add(storedSplit.getAbsolutePath());
        }
        ps.pkg.baseCodePath = storedBase.getAbsolutePath();
        ps.pkg.splitCodePaths = storedSplits;
        ps.pkg.applicationInfo.sourceDir = ps.pkg.baseCodePath;
        ps.pkg.applicationInfo.publicSourceDir = ps.pkg.baseCodePath;
        ps.pkg.applicationInfo.splitSourceDirs =
            storedSplits.isEmpty() ? null : storedSplits.toArray(new String[0]);
        ps.pkg.applicationInfo.splitPublicSourceDirs = ps.pkg.applicationInfo.splitSourceDirs;
      }
      return 0;
    } catch (Exception e) {
      e.printStackTrace();
      return -1;
    }
  }
}
