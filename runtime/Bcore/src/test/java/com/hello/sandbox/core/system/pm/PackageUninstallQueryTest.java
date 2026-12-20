// SPDX-License-Identifier: GPL-3.0-only
package com.hello.sandbox.core.system.pm;

import static org.junit.Assert.*;

import android.app.Application;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.pm.installer.RemoveAppExecutor;
import com.hello.sandbox.core.system.user.BUserManagerService;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.entity.pm.InstallResult;
import com.hello.sandbox.entity.pm.PackageInstallRequest;
import io.github.community.gtp.runtime.InstallationQueryStore;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Permission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TestName;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Real APK, PM, installer, user table and disk-backed query views. Faults are OS operations only. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class PackageUninstallQueryTest {
  private static final String NAME = "sample.query.fixture";
  private final List<String> callbacks = new ArrayList<>();
  private BPackageManagerService pm;
  private BUserManagerService users;
  private File dataDir;
  private Path journal, app;
  @Rule public TestName test = new TestName();

  private final PackageMonitor monitor = new PackageMonitor() {
    @Override public void onPackageInstalled(String name, int user) {}
    @Override public void onPackageUninstalled(String name, boolean all, int user) {
      assertFalse(Thread.holdsLock(pm.mPackages));
      assertTrue(Thread.holdsLock(pm.getInstallLock()));
      assertEquals(NAME, name);
      assertFalse(Files.exists(journal));
      assertFalse(pm.isInstalled(name, user));
      callbacks.add(user + ":" + all);
    }
  };

  @Before public void setup() throws Exception {
    new InstallationQueryTransactionsTest().setUp();
    pm = BPackageManagerService.get();
    users = BUserManagerService.get();
    dataDir = new File(RuntimeEnvironment.getApplication().getApplicationInfo().dataDir);
    journal = PackageUninstallTransaction.journal(NAME);
    app = BEnvironment.getAppDir(NAME).toPath();
    pm.addPackageMonitor(monitor);
    System.out.println("UNINSTALL_CASE " + test.getMethodName());
  }

  @org.junit.After public void cleanExternalFixture() {
    if (pm == null) return;
    for (int user : new int[]{0, 1}) {
      File directory = BEnvironment.getExternalUserDir(user);
      assertTrue(directory.toPath().startsWith(System.getProperty("java.io.tmpdir")));
      com.hello.sandbox.utils.FileUtils.deleteDir(directory);
      assertFalse(directory.exists());
    }
  }

  private void restart() {
    pm = BPackageManagerService.sService = new BPackageManagerService();
    pm.addPackageMonitor(monitor);
    users.systemReady();
    pm.systemReady();
  }

  private InstallResult install(int user) {
    PackageInstallRequest request = new PackageInstallRequest(user,
        System.getProperty("gtp.query.fixture.apk"), InstallOption.installByStorage());
    request.installationOrigin = "user-" + user;
    return pm.installPackage(request);
  }

  private Path[] seed(int user) throws Exception {
    InstallResult result = install(user);
    assertTrue(result.msg, result.success);
    Path[] markers = {BEnvironment.getDataDir(NAME, user).toPath().resolve("ce-marker"),
        BEnvironment.getDeDataDir(NAME, user).toPath().resolve("de-marker"),
        BEnvironment.getExternalDataDir(NAME, user).toPath().resolve("external-marker")};
    for (Path marker : markers) {
      assertTrue(marker.toString(), marker.startsWith(System.getProperty("java.io.tmpdir")));
      Files.createDirectories(marker.getParent());
      Files.write(marker, new byte[]{(byte) (user + 1)});
    }
    assertEquals("installed", query(user));
    return markers;
  }

  private String query(int user) {
    return InstallationQueryStore.query(dataDir, user, NAME).optString("status");
  }

  private static void intact(Path[] paths, int user) throws Exception {
    for (Path path : paths) assertArrayEquals(new byte[]{(byte) (user + 1)}, Files.readAllBytes(path));
  }

  private static void gone(Path[] paths) {
    for (Path path : paths) assertTrue(path.toString(), Files.notExists(path.getParent()));
  }

  private void pending() {
    assertTrue(Files.isRegularFile(journal));
    assertEquals("unknown", query(0));
    assertTrue(callbacks.toString(), callbacks.isEmpty());
    assertThrows(IllegalStateException.class, () -> pm.getSettings().requireReadableLP(NAME));
  }

  private void masked() {
    pending();
    assertFalse(pm.isInstalled(NAME, 0));
    assertNull(pm.getPackageInstallation(NAME, 0));
    assertNull(pm.getApplicationInfo(NAME, 0, 0));
    assertTrue(pm.getInstalledPackagesAsUser(0).isEmpty());
  }

  @Test public void deOnlyResidueBlocksCreationAndImplicitInstall() throws Exception {
    users.deleteUser(0, users.getUserInfo(0).createTime);
    Path root = BEnvironment.getDeDataDir(NAME, 0).toPath().getParent();
    Files.createDirectories(root);
    assertThrows(IllegalStateException.class, () -> users.createUser(0));
    Path orphan = Files.write(root.resolve("orphan"), new byte[]{42});
    assertThrows(IllegalStateException.class, () -> users.createUser(0));
    assertFalse(install(0).success);
    assertFalse(users.exists(0));
    assertFalse(pm.hasUserPackages(0));
    assertArrayEquals(new byte[]{42}, Files.readAllBytes(orphan));
  }

  @Test public void deRootFailureRetainsTicketAndRetryProtectsOtherAndRecreatedUsers() throws Exception {
    Path[] other = seed(1);
    Path root = seed(0)[1].getParent().getParent();
    long generation = users.getUserInfo(0).createTime;
    Path orphan = Files.createDirectories(root.resolve("unregistered/nested")).resolve("save");
    Files.write(orphan, new byte[]{42});
    try (Fault ignored = Fault.delete(orphan)) {
      assertThrows(SecurityException.class, () -> users.deleteUser(0, generation));
    }
    users.systemReady();
    assertTrue(users.matchesPendingUserDeletion(0, generation));
    assertThrows(IllegalStateException.class, () -> users.createUser(0));
    assertThrows(IllegalStateException.class, () -> users.deleteUser(0, generation + 1));
    assertTrue(Files.exists(orphan));
    intact(other, 1);
    users.deleteUser(0, generation);
    assertTrue(Files.notExists(root));
    assertNull(users.getPendingUserDeletion(0));
    assertTrue(users.createUser(0).createTime > generation);
    Path[] fresh = seed(0);
    assertThrows(IllegalStateException.class, () -> users.deleteUser(0, generation));
    synchronized (pm.getInstallLock()) {
      assertThrows(SecurityException.class, () -> pm.cleanupDeletedUser(0, generation));
    }
    intact(fresh, 0);
    intact(other, 1);
  }

  @Test public void linkedDeRootCannotRedirectPackageCleanupToAnotherUser() throws Exception {
    Path[] other = seed(1);
    Path marker = seed(0)[1];
    Path root = marker.getParent().getParent();
    Files.move(root, root.resolveSibling("detached"));
    Files.createSymbolicLink(root, other[1].getParent().getParent());
    users.deleteUser(0, users.getUserInfo(0).createTime);
    assertTrue(Files.notExists(root, java.nio.file.LinkOption.NOFOLLOW_LINKS));
    intact(other, 1);
  }

  @Test public void ownerOrJournalFailureLeavesAllDataAndColdInstallUsable() throws Exception {
    Path[] files = seed(0);
    Path owner = PackageUninstallTransaction.owner(NAME);
    byte[] before = Files.readAllBytes(BEnvironment.getPackageConf(NAME).toPath());
    for (Path denied : new Path[]{owner, journal}) {
      try (Fault ignored = Fault.write(path -> path.equals(denied.toString()))) {
        assertThrows(IllegalStateException.class, () -> pm.uninstallPackageAsUser(NAME, 0));
      }
      assertEquals(denied.equals(journal), Files.isRegularFile(owner));
      assertFalse(Files.exists(journal));
      intact(files, 0);
      assertArrayEquals(before, Files.readAllBytes(BEnvironment.getPackageConf(NAME).toPath()));
      assertEquals("installed", query(0));
      assertTrue(pm.isInstalled(NAME, 0));
      restart();
      assertTrue(pm.isInstalled(NAME, 0));
      assertFalse(Files.exists(owner));
      assertTrue(callbacks.isEmpty());
    }
    assertTrue(install(0).success);
    intact(files, 0);
  }

  @Test public void partialDeleteMasksOnlyThatUserAndBootCompletesOnce() throws Exception {
    Path[] zero = seed(0), one = seed(1);
    pm.setOfficialHookEnabled(NAME, 1, false);
    int uid = pm.getPackageInstallation(NAME, 1).virtualUid;
    Path apk = new File(pm.getPackageInstallation(NAME, 1).baseCodePath).toPath();
    byte[] before = Files.readAllBytes(apk);
    try (Fault ignored = Fault.delete(zero[1])) {
      assertThrows(IllegalStateException.class, () -> pm.uninstallPackageAsUser(NAME, 0));
      assertFalse(Files.exists(zero[0]));
      assertTrue(Files.exists(zero[1]));
      assertTrue(Files.exists(zero[2]));
      masked();
      pm.getSettings().scanPackage(NAME);
      masked();
      assertFalse(install(0).success);
      assertFalse(install(1).success);
      assertThrows(IllegalStateException.class, () -> pm.clearPackage(NAME, 0));
      assertEquals("installed", query(1));
      assertTrue(pm.isInstalled(NAME, 1));
      intact(one, 1);
    }
    restart();
    gone(zero);
    intact(one, 1);
    assertArrayEquals(before, Files.readAllBytes(apk));
    assertEquals(uid, pm.getPackageInstallation(NAME, 1).virtualUid);
    assertEquals("user-1", pm.getPackageInstallation(NAME, 1).installationOrigin);
    assertFalse(pm.getPackageInstallation(NAME, 1).officialHookEnabled);
    assertFalse(BPackageSettings.readPackage(NAME, null).userState.containsKey(0));
    assertEquals("not_installed", query(0));
    assertEquals("installed", query(1));
    pm.uninstallPackageAsUser(NAME, 0);
    restart();
    assertEquals(Collections.singletonList("0:false"), callbacks);
  }

  @Test public void registrationRenameFailureDoesNotResurrectDeletedDataOrDoubleNotify() throws Exception {
    Path[] zero = seed(0), one = seed(1);
    Path conf = BEnvironment.getPackageConf(NAME).toPath();
    byte[] before = Files.readAllBytes(conf);
    try (Fault ignored = Fault.write(path -> path.equals(conf.toString()))) {
      assertThrows(IllegalStateException.class, () -> pm.uninstallPackageAsUser(NAME, 0));
      gone(zero);
      assertArrayEquals(before, Files.readAllBytes(conf));
      masked();
      restart();
      masked();
      intact(one, 1);
    }
    pm.getSettings().scanPackage(NAME);
    assertFalse(BPackageSettings.readPackage(NAME, null).userState.containsKey(0));
    assertEquals("not_installed", query(0));
    assertEquals("installed", query(1));
    restart();
    assertEquals(Collections.singletonList("0:false"), callbacks);
  }

  @Test public void postCommitJournalCleanupIsRetryableWithoutDeletingDataTwice() throws Exception {
    seed(0);
    Path[] one = seed(1);
    try (Fault ignored = Fault.delete(journal)) {
      assertThrows(IllegalStateException.class, () -> pm.uninstallPackageAsUser(NAME, 0));
      assertFalse(BPackageSettings.readPackage(NAME, null).userState.containsKey(0));
      masked();
    }
    Path later = Files.createDirectories(BEnvironment.getDataDir(NAME, 0).toPath()).resolve("after-commit");
    Files.write(later, new byte[]{7});
    pm.uninstallPackageAsUser(NAME, 0);
    assertArrayEquals(new byte[]{7}, Files.readAllBytes(later));
    intact(one, 1);
    restart();
    assertEquals("not_installed", query(0));
    assertEquals(Collections.singletonList("0:false"), callbacks);
  }

  @Test public void lastUserBootRetryNeedsNeitherSelectorNorPartiallyDeletedRegistration() throws Exception {
    Path[] zero = seed(0);
    Path generation = BEnvironment.getPackageGenerationDir(NAME).toPath();
    assertNotEquals(app, generation);
    Files.write(generation.resolve("payload.fragment"), new byte[]{9});
    Path detached;
    try (Fault ignored = new Fault(false, path -> path.endsWith("/payload.fragment"))) {
      assertThrows(IllegalStateException.class, () -> pm.uninstallPackageAsUser(NAME, 0));
      masked();
      gone(zero);
      assertFalse(Files.exists(app));
      detached = RemoveAppExecutor.detached(pm.getBPackageSetting(NAME).pendingUninstall.id);
      Path partial = detached.resolve(generation.getFileName());
      assertTrue(Files.isRegularFile(partial.resolve("payload.fragment")));
      Files.deleteIfExists(detached.resolve(".active"));
      Files.deleteIfExists(partial.resolve("package.conf"));
      restart();
      pending();
      assertFalse(install(0).success);
      assertTrue(Files.isDirectory(detached));
    }
    restart();
    assertFalse(Files.exists(detached));
    assertFalse(Files.exists(journal));
    assertEquals("not_installed", query(0));
    assertFalse(pm.isInstalled(NAME, 0));
    restart();
    assertEquals(Collections.singletonList("0:true"), callbacks);
    seed(0);
    assertTrue(pm.isInstalled(NAME, 0));
  }

  @Test public void sameRootSelectorSwitchCannotAuthorizeOldDataDeletion() throws Exception {
    Path[] original = seed(0);
    Path active = BEnvironment.getPackageGenerationDir(NAME).toPath();
    try (Fault ignored = Fault.delete(original[0])) {
      assertThrows(IllegalStateException.class, () -> pm.uninstallPackageAsUser(NAME, 0));
    }
    masked();
    assertFalse(install(0).success);
    byte[] stale = Files.readAllBytes(journal);
    Files.delete(journal);
    restart();
    assertTrue(install(0).success);
    Path next = BEnvironment.getPackageGenerationDir(NAME).toPath();
    assertNotEquals(active, next);
    // Even if both copies of the old intent reappear, they do not own this generation.
    Files.write(PackageUninstallTransaction.owner(NAME), stale);
    Files.write(journal, stale);
    Files.write(original[0], new byte[]{42});
    restart();
    assertArrayEquals(new byte[]{42}, Files.readAllBytes(original[0]));
    assertTrue(Files.exists(next.resolve("package.conf")));
    assertTrue(pm.isInstalled(NAME, 0));
    assertEquals("installed", query(0));
    assertFalse(Files.exists(journal));
    assertTrue(callbacks.isEmpty());
  }

  @Test public void staleJournalAfterRealReinstallCannotRemoveSameVersionNewGeneration() throws Exception {
    Path[] original = seed(0);
    try (Fault ignored = Fault.delete(original[1])) {
      assertThrows(IllegalStateException.class, () -> pm.uninstallPackageAsUser(NAME, 0));
    }
    byte[] stale = Files.readAllBytes(journal);
    pm.getSettings().scanPackage();
    assertEquals(Collections.singletonList("0:true"), callbacks);
    Path[] fresh = seed(0);
    int uid = pm.getPackageInstallation(NAME, 0).virtualUid;
    Files.write(journal, stale);
    restart();
    intact(fresh, 0);
    assertEquals(uid, pm.getPackageInstallation(NAME, 0).virtualUid);
    assertEquals("installed", query(0));
    assertFalse(Files.exists(journal));
    assertEquals(Collections.singletonList("0:true"), callbacks);
  }

  @Test public void bootFinishesUserDeletionAfterInterruptedPackageRemoval() throws Exception {
    Path[] zero = seed(0), one = seed(1);
    long generation = users.getUserInfo(0).createTime;
    try (Fault ignored = Fault.delete(zero[2])) {
      assertThrows(IllegalStateException.class, () -> users.deleteUser(0, generation));
      assertTrue(users.matchesPendingUserDeletion(0, generation));
      assertThrows(IllegalStateException.class, () -> users.createUser(0));
      pending();
      restart();
      assertTrue(users.matchesPendingUserDeletion(0, generation));
      assertThrows(IllegalStateException.class, () -> users.createUser(0));
      pending();
      intact(one, 1);
    }
    restart();
    assertNull(users.getPendingUserDeletion(0));
    assertFalse(BEnvironment.getUserDir(0).exists());
    assertFalse(BEnvironment.getExternalUserDir(0).exists());
    assertFalse(pm.hasUserPackages(0));
    gone(zero);
    intact(one, 1);
    assertTrue(users.createUser(0).createTime > generation);
    Path[] fresh = seed(0);
    assertThrows(IllegalStateException.class, () -> users.deleteUser(0, generation));
    restart();
    intact(fresh, 0);
    assertEquals(Collections.singletonList("0:false"), callbacks);
  }

  @Test public void uncommittedReceiptCannotDeleteAnInstalledUserAtBoot() throws Exception {
    Path[] zero = seed(0), one = seed(1);
    long generation = users.getUserInfo(0).createTime;
    Path table = BEnvironment.getUserInfoConf().toPath();
    byte[] committed = Files.readAllBytes(table);
    try (Fault ignored = Fault.write(PackageUninstallTransaction.owner(NAME).toString()::equals)) {
      assertThrows(IllegalStateException.class, () -> users.deleteUser(0, generation));
    }
    assertTrue(users.matchesPendingUserDeletion(0, generation));
    // Reconstruct the instant before atomic replacement, using a real serialized receipt.
    Path staged = table.resolveSibling(table.getFileName() + ".new");
    Files.move(table, staged);
    Files.write(table, committed);
    restart();
    assertEquals(generation, users.getUserInfo(0).createTime);
    assertNull(users.getPendingUserDeletion(0));
    assertTrue(pm.isInstalled(NAME, 0));
    assertEquals("installed", query(0));
    assertEquals("installed", query(1));
    intact(zero, 0);
    intact(one, 1);
    assertFalse(Files.exists(journal));
    assertTrue(callbacks.isEmpty());
  }

  @Test public void bootRetriesCommittedUserWithoutPackageJournalAfterRegistryScan() throws Exception {
    Path[] zero = seed(0), one = seed(1);
    long generation = users.getUserInfo(0).createTime;
    Path owner = PackageUninstallTransaction.owner(NAME);
    try (Fault ignored = Fault.write(owner.toString()::equals)) {
      assertThrows(IllegalStateException.class, () -> users.deleteUser(0, generation));
    }
    assertFalse(Files.exists(journal));
    assertTrue(users.matchesPendingUserDeletion(0, generation));
    assertThrows(IllegalStateException.class, () -> users.deleteUser(0, users.getUserInfo(1).createTime));
    Path epoch = InstallationQueryStore.root(dataDir).resolve("0").resolve(InstallationQueryStore.USER_EPOCH);
    try (Fault ignored = Fault.write(epoch.toString()::equals)) {
      restart();
      assertTrue(users.matchesPendingUserDeletion(0, generation));
      assertTrue(pm.hasUserPackages(0));
      assertFalse(pm.isInstalled(NAME, 0));
      assertEquals("unknown", query(0));
      assertEquals("installed", query(1));
      assertTrue(callbacks.isEmpty());
      pm.getSettings().scanPackage(NAME);
      assertEquals("unknown", query(0));
      assertTrue(install(1).success);
      assertEquals("installed", query(1));
      assertEquals("unknown", query(0));
      intact(zero, 0);
      intact(one, 1);
    }
    restart();
    assertNull(users.getPendingUserDeletion(0));
    assertFalse(pm.hasUserPackages(0));
    assertFalse(BPackageSettings.readPackage(NAME, null).userState.containsKey(0));
    gone(zero);
    intact(one, 1);
    assertEquals(Collections.singletonList("0:false"), callbacks);
  }

  @Test public void oneBlockedUserDirectoryDoesNotStrandOtherReceiptsOrRepeatCallbacks() throws Exception {
    Path[] zero = seed(0), one = seed(1);
    long generation = users.getUserInfo(0).createTime;
    Path blocked = BEnvironment.getExternalUserDir(0).toPath().resolve("remaining");
    Files.write(blocked, new byte[]{7});
    try (Fault ignored = Fault.delete(blocked)) {
      assertThrows(SecurityException.class, () -> users.deleteUser(0, generation));
    }
    gone(zero);
    assertFalse(Files.exists(journal));
    long other = users.createUser(3).createTime;
    Path leftover = BEnvironment.getUserDir(3).toPath().resolve("remaining");
    Files.createDirectories(leftover.getParent());
    Files.write(leftover, new byte[]{8});
    try (Fault ignored = Fault.delete(leftover)) {
      assertThrows(SecurityException.class, () -> users.deleteUser(3, other));
    }
    try (Fault ignored = Fault.delete(blocked)) {
      restart();
      assertTrue(users.matchesPendingUserDeletion(0, generation));
      assertThrows(IllegalStateException.class, () -> users.createUser(0));
      assertArrayEquals(new byte[]{7}, Files.readAllBytes(blocked));
      assertNull(users.getPendingUserDeletion(3));
      assertFalse(Files.exists(leftover.getParent()));
      intact(one, 1);
    }
    restart();
    assertNull(users.getPendingUserDeletion(0));
    assertFalse(Files.exists(blocked.getParent()));
    assertEquals(Collections.singletonList("0:false"), callbacks);
    intact(one, 1);
  }

  @Test public void fullUninstallChecksEveryUserBeforeRemovingSharedApk() throws Exception {
    Path[] zero = seed(0), one = seed(1);
    try (Fault ignored = Fault.delete(one[2])) {
      assertThrows(IllegalStateException.class, () -> pm.uninstallPackage(NAME));
      gone(zero);
      assertTrue(Files.exists(one[2]));
      assertTrue(BEnvironment.getPackageConf(NAME).isFile());
      masked();
      assertEquals("unknown", query(1));
      assertFalse(pm.isInstalled(NAME, 1));
    }
    pm.uninstallPackage(NAME);
    gone(one);
    assertFalse(Files.exists(app));
    assertEquals("not_installed", query(0));
    assertEquals("not_installed", query(1));
    restart();
    assertEquals(Arrays.asList("0:true", "1:true"), callbacks);
  }

  @Test public void clearRemainsInstalledAndExplicitFullUninstallNotifiesBothUsers() throws Exception {
    Path[] zero = seed(0), one = seed(1);
    try (Fault ignored = Fault.delete(zero[0])) {
      assertThrows(IllegalStateException.class, () -> pm.clearPackage(NAME, 0));
    }
    pm.clearPackage(NAME, 0);
    for (Path marker : zero) assertFalse(Files.exists(marker));
    assertTrue(Files.isDirectory(zero[0].getParent()));
    assertTrue(Files.isDirectory(zero[1].getParent()));
    assertFalse(Files.exists(journal));
    assertTrue(pm.isInstalled(NAME, 0));
    assertEquals("installed", query(0));
    assertTrue(callbacks.isEmpty());
    intact(one, 1);
    pm.uninstallPackage(NAME);
    pm.uninstallPackage(NAME);
    gone(zero);
    gone(one);
    assertFalse(Files.exists(app));
    assertEquals(Arrays.asList("0:true", "1:true"), callbacks);
  }

  @Test public void failedUidReleaseIsNotASuccessAndColdRetryNotifiesOnce() throws Exception {
    Path[] zero = seed(0);
    String uid = BEnvironment.getUidConf().getAbsolutePath();
    try (Fault ignored = Fault.write(path -> path.startsWith(uid))) {
      assertThrows(IllegalStateException.class, () -> pm.uninstallPackageAsUser(NAME, 0));
      gone(zero);
      assertFalse(Files.exists(app));
      pending();
    }
    restart();
    assertFalse(pm.isInstalled(NAME, 0));
    assertEquals("not_installed", query(0));
    assertEquals(Collections.singletonList("0:true"), callbacks);
  }

  @SuppressWarnings("removal")
  private static final class Fault extends SecurityManager implements AutoCloseable {
    private final SecurityManager previous = System.getSecurityManager();
    private final boolean write;
    private final Predicate<String> match;
    private boolean fired;

    Fault(boolean write, Predicate<String> match) {
      this.write = write;
      this.match = match;
      System.setSecurityManager(this);
    }

    static Fault write(Predicate<String> match) { return new Fault(true, match); }
    static Fault delete(Path path) { return new Fault(false, path.toString()::equals); }
    @Override public void checkPermission(Permission permission) {}
    @Override public void checkWrite(String path) { if (write) deny(path); }
    @Override public void checkDelete(String path) { if (!write) deny(path); }
    private void deny(String path) {
      if (match.test(path)) {
        fired = true;
        throw new SecurityException("fixture denied: " + path);
      }
    }
    @Override public void close() {
      System.setSecurityManager(previous);
      assertTrue("real OS boundary was not exercised", fired);
    }
  }
}
