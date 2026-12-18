// SPDX-License-Identifier: GPL-3.0-only
package com.hello.sandbox.core.system.pm;

import static org.junit.Assert.*;
import android.app.Application;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.configuration.ClientConfiguration;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.user.BUserInfo;
import com.hello.sandbox.core.system.user.BUserManagerService;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.entity.pm.InstallResult;
import com.hello.sandbox.entity.pm.PackageInstallRequest;
import com.hello.sandbox.utils.FileUtils;
import java.io.File;
import java.nio.file.Files;
import java.security.Permission;
import java.util.Collections;
import org.junit.Before;
import org.junit.Test;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.util.ReflectionHelpers;

/** Actual PM/Settings/installer/context suite plus the user-table callback and commit boundaries. */
public class BUserTableQueryIntegrationTest extends InstallationQueryTransactionsTest {
  @Override @Before public void setUp() throws Exception {
    org.junit.Assume.assumeTrue("real-source runner supplies the isolated fixture",
        "allow".equals(System.getProperty("java.security.manager"))
            && System.getProperty("gtp.query.fixture.apk") != null);
    // The pinned base fixture predates the fail-closed user-table lifecycle. Boot the real service
    // against its fresh test store; do not replace it or any PM/Settings implementation.
    Application app = RuntimeEnvironment.getApplication();
    ReflectionHelpers.setStaticField(SandBoxCore.class, "sContext", app);
    ReflectionHelpers.setField(SandBoxCore.get(), "mClientConfiguration", new ClientConfiguration() {
      @Override public String getHostPackageName() { return app.getPackageName(); }
    });
    assertTrue(BEnvironment.getVirtualRoot().getAbsolutePath().startsWith(System.getProperty("java.io.tmpdir")));
    FileUtils.deleteDir(BEnvironment.getVirtualRoot());
    BEnvironment.load();
    BUserManagerService users = BUserManagerService.get();
    ReflectionHelpers.setField(users, "mLastGeneration", 0L);
    users.systemReady();
    super.setUp();
  }

  @Test public void realCleanupCallbackCannotFinalizeAndRecreateTheOuterUser() throws Exception {
    BUserManagerService users = BUserManagerService.get();
    BPackageManagerService pm = BPackageManagerService.get();
    long generation = users.createUser(41).createTime;
    String pkg = install(pm, 41);
    boolean[] called = {false};
    PackageMonitor monitor = new PackageMonitor() {
      @Override public void onPackageInstalled(String name, int id) {}
      @Override public void onPackageUninstalled(String name, boolean all, int id) {
        if (id != 41 || called[0]) return;
        called[0] = true;
        assertTrue(users.matchesPendingUserDeletion(41, generation));
        assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
        assertThrows(IllegalStateException.class, () -> users.createUser(41));
      }
    };
    pm.addPackageMonitor(monitor);
    try {
      users.deleteUser(41, generation);
      assertTrue(called[0]);
      assertFalse(users.exists(41));
      assertNull(users.getPendingUserDeletion(41));
      assertFalse(pm.hasUserPackages(41));
      assertFalse(BEnvironment.getUserDir(41).exists());
      assertTrue(users.createUser(41).createTime > generation);
      assertNull(pm.getPackageInstallation(pkg, 41));
    } finally { pm.removePackageMonitor(monitor); }
  }

  @SuppressWarnings("removal")
  @Test public void realUserTableDirectorySyncFailureKeepsCommittedStateAndRequiresRecovery()
      throws Exception {
    BUserManagerService users = BUserManagerService.get();
    BPackageManagerService pm = BPackageManagerService.get();
    for (int failAtReplacement : new int[] {1, 2}) {
      long generation = users.createUser(41).createTime;
      String pkg = install(pm, 41);
      String target = BEnvironment.getUserInfoConf().getAbsolutePath();
      String directory = BEnvironment.getUserInfoConf().getParentFile().getAbsolutePath();
      Thread caller = Thread.currentThread();
      boolean[] armed = {false}, injected = {false};
      int[] replacements = {0};
      SecurityManager previous = System.getSecurityManager();
      System.setSecurityManager(new SecurityManager() {
        @Override public void checkPermission(Permission permission) {}
        @Override public void checkWrite(String path) {
          if (Thread.currentThread() == caller && target.equals(path)) {
            armed[0] = ++replacements[0] == failAtReplacement;
          }
        }
        @Override public void checkRead(String path) {
          if (Thread.currentThread() == caller && directory.equals(path) && armed[0]) {
            armed[0] = false;
            injected[0] = true;
            throw new SecurityException("fixture post-replacement directory sync denied");
          }
        }
      });
      try {
        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> users.deleteUser(41, generation));
        assertTrue(error.getMessage(), error.getMessage().contains("replaced"));
      } finally { System.setSecurityManager(previous); }
      assertTrue(injected[0]);
      assertFalse(users.matchesPendingUserDeletion(41, generation));
      assertThrows(IllegalStateException.class, () -> users.getUserInfo(41));
      assertThrows(IllegalStateException.class, () -> users.createUser(41));
      if (failAtReplacement == 1) assertTrue(pm.getBPackageSetting(pkg).userState.containsKey(41));
      users.systemReady();
      assertFalse(users.exists(41));
      assertEquals(failAtReplacement == 1, users.getPendingUserDeletion(41) != null);
      users.deleteUser(41, generation);
      assertFalse(pm.hasUserPackages(41));
      assertFalse(BEnvironment.getUserDir(41).exists());
      assertTrue(users.createUser(41).createTime > generation);
      assertNull(pm.getPackageInstallation(pkg, 41));
    }
  }

  @Test public void realPendingDeletionCannotBeLostToStaleOrBrokenBackup() throws Exception {
    BUserManagerService users = BUserManagerService.get();
    BPackageManagerService pm = BPackageManagerService.get();
    BUserInfo original = users.createUser(41);
    long generation = original.createTime;
    install(pm, 41);
    PackageMonitor stop = new PackageMonitor() {
      @Override public void onPackageInstalled(String name, int id) {}
      @Override public void onPackageUninstalled(String name, boolean all, int id) {
        if (id == 41) throw new IllegalStateException("fixture callback interruption");
      }
    };
    pm.addPackageMonitor(stop);
    try { assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation)); }
    finally { pm.removePackageMonitor(stop); }
    File file = BEnvironment.getUserInfoConf();
    byte[] committed = Files.readAllBytes(file.toPath());
    original.createTime = 0;
    android.os.Parcel old = android.os.Parcel.obtain();
    byte[] legacy;
    try { old.writeTypedList(Collections.singletonList(original)); legacy = old.marshall(); }
    finally { old.recycle(); }
    for (byte[] backup : new byte[][] {legacy, new byte[] {1, 2, 3}}) {
      Files.write(new File(file + ".bak").toPath(), backup);
      users.systemReady();
      assertArrayEquals(committed, Files.readAllBytes(file.toPath()));
      assertTrue(users.matchesPendingUserDeletion(41, generation));
      assertFalse(users.exists(41));
    }
    users.deleteUser(41, generation);
    assertNull(users.getPendingUserDeletion(41));
    assertTrue(users.createUser(41).createTime > generation);
  }

  private static String install(BPackageManagerService pm, int user) {
    InstallResult installed = pm.installPackage(new PackageInstallRequest(user,
        System.getProperty("gtp.query.fixture.apk"), InstallOption.installByStorage()));
    assertTrue(installed.msg, installed.success);
    return installed.packageName;
  }
}
