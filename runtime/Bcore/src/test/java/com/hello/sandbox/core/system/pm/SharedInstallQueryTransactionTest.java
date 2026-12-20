// SPDX-License-Identifier: GPL-3.0-only
package com.hello.sandbox.core.system.pm;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.BProcessManagerService;
import com.hello.sandbox.core.system.ProcessRecord;
import com.hello.sandbox.core.system.pm.installer.CreatePackageExecutor;
import com.hello.sandbox.core.system.user.BUserHandle;
import com.hello.sandbox.core.system.user.BUserManagerService;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.entity.pm.InstallResult;
import com.hello.sandbox.entity.pm.PackageInstallRequest;
import com.hello.sandbox.entity.pm.PackageInstallation;
import io.github.community.gtp.runtime.InstallationQueryStore;
import java.io.File;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.Permission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class SharedInstallQueryTransactionTest {
  private static final String PKG = "sample.query.fixture";
  private BPackageManagerService pm;
  private File data;
  private Path root, original, upgrade, split;
  private List<ProcessRecord> processes;
  private Map<Integer, Map<String, ProcessRecord>> byUid;
  private final List<String> callbacks = new ArrayList<>();

  @Before public void setUp() throws Exception {
    org.junit.Assume.assumeNotNull(System.getProperty("gtp.install.base"));
    new BUserTableQueryIntegrationTest().setUp();
    pm = BPackageManagerService.get();
    data = new File(RuntimeEnvironment.getApplication().getApplicationInfo().dataDir);
    root = BEnvironment.getAppDir(PKG).toPath();
    original = Paths.get(System.getProperty("gtp.query.fixture.apk"));
    upgrade = Paths.get(System.getProperty("gtp.install.base"));
    split = Paths.get(System.getProperty("gtp.install.split"));
    archive(upgrade, 18);
    processes = ReflectionHelpers.getField(BProcessManagerService.get(), "mPidsSelfLocked");
    byUid = ReflectionHelpers.getField(BProcessManagerService.get(), "mProcessMap");
    monitor();
  }

  @After public void clearProcesses() {
    if (processes != null) processes.clear();
    if (byUid != null) byUid.clear();
  }

  // Supply the same Android archive metadata as the fixture signer, including for a live source.
  private void archive(Path path, int version) throws Exception {
    PackageInfo info = new PackageInfo();
    info.packageName = PKG;
    info.versionCode = version;
    info.versionName = "1." + version;
    info.applicationInfo = new ApplicationInfo();
    info.applicationInfo.packageName = PKG;
    info.applicationInfo.sourceDir = path.toString();
    info.applicationInfo.publicSourceDir = path.toString();
    info.signatures = new Signature[]{new Signature(Files.readAllBytes(Paths.get(System.getProperty("gtp.query.fixture.cert"))))};
    shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).setPackageArchiveInfo(path.toString(), info);
  }

  private void monitor() {
    pm.addPackageMonitor(new PackageMonitor() {
      @Override public void onPackageInstalled(String name, int user) {
        assertEquals(PKG, name);
        assertTrue(Thread.holdsLock(pm.getInstallLock()));
        assertFalse(Thread.holdsLock(pm.mPackages));
        assertEquals("busy", query(user).optString("status"));
        assertTrue(processes.isEmpty());
        PackageInstallation installed = pm.getPackageInstallation(name, user);
        assertTrue(new File(installed.baseCodePath).isFile());
        assertTrue(BEnvironment.getPackageConf(name).isFile());
        callbacks.add(user + ":" + installed.versionCode);
      }
      @Override public void onPackageUninstalled(String name, boolean all, int user) { fail("unexpected removal"); }
    });
  }

  private void restart() {
    pm = BPackageManagerService.sService = new BPackageManagerService();
    BUserManagerService.get().systemReady();
    monitor();
    pm.systemReady();
  }

  private JSONObject query(int user) { return InstallationQueryStore.query(data, user, PKG); }
  private Path conf() { return BEnvironment.getPackageConf(PKG).toPath(); }
  private Path marker(int user) { return BEnvironment.getDataLibDir(PKG, user).toPath().resolve("save"); }
  private PackageInstallRequest request(int user, boolean newer) {
    PackageInstallRequest request = new PackageInstallRequest(user, (newer ? upgrade : original).toString(),
        InstallOption.installByStorage()).setInstallationOrigin("source-" + user).setGameProfileRef("profile-" + user);
    if (newer) request.splitCodePaths.add(split.toString());
    return request;
  }

  private void install(PackageInstallRequest request) {
    InstallResult result = pm.installPackage(request);
    assertTrue(result.msg, result.success);
  }

  private void pair() throws Exception {
    install(request(0, false));
    pm.setOfficialHookEnabled(PKG, 0, false);
    Files.createDirectories(marker(0).getParent());
    Files.write(marker(0), new byte[]{7, 0});
    PackageInstallRequest add = request(1, false);
    add.baseCodePath = pm.getPackageInstallation(PKG, 0).baseCodePath;
    archive(Paths.get(add.baseCodePath), 17);
    install(add);
    Files.createDirectories(marker(1).getParent());
    Files.write(marker(1), new byte[]{7, 1});
    assertEquals(Arrays.asList("0:17", "1:17"), callbacks);
    callbacks.clear();
    assertPair(17);
  }

  private void track() {
    for (int user = 0; user < 2; user++) {
      ProcessRecord process = new ProcessRecord(pm.getBPackageSetting(PKG).pkg.applicationInfo, PKG);
      process.userId = user;
      process.buid = pm.getPackageInstallation(PKG, user).virtualUid;
      processes.add(process); // PID zero: never signal the test host.
      byUid.put(process.buid, Collections.singletonMap(PKG, process));
    }
  }

  private void assertPair(int version) throws Exception {
    BPackageSettings disk = BPackageSettings.readPackage(PKG, null);
    assertEquals(10001, disk.appId);
    for (int user = 0; user < 2; user++) {
      PackageInstallation state = pm.getPackageInstallation(PKG, user);
      JSONObject fact = query(user).getJSONObject("record");
      assertEquals(version, state.versionCode);
      assertEquals(version, disk.getInstallation(user).versionCode);
      assertEquals(version, fact.getInt("versionCode"));
      assertEquals(BUserHandle.getUid(user, disk.appId), state.virtualUid);
      assertEquals(state.virtualUid, fact.getInt("virtualUid"));
      assertEquals(user == 1, fact.getBoolean("officialHookEnabled"));
      assertEquals(user == 1, state.officialHookEnabled);
      assertEquals("source-" + user, state.installationOrigin);
      assertEquals("profile-" + user, state.gameProfileRef);
      assertArrayEquals(new byte[]{7, (byte)user}, Files.readAllBytes(marker(user)));
      assertEquals(BEnvironment.getBaseApkDir(PKG).toString(), state.baseCodePath);
      assertEquals(state.baseCodePath, state.resourcePath);
      assertEquals(state.baseCodePath, pm.getApplicationInfo(PKG, 0, user).sourceDir);
      assertEquals(BEnvironment.getAppLibDir(PKG).toString(), state.nativeLibraryDir);
      assertEquals(state.nativeLibraryDir, pm.getApplicationInfo(PKG, 0, user).nativeLibraryDir);
      assertArrayEquals(Files.readAllBytes(version == 17 ? original : upgrade), Files.readAllBytes(Paths.get(state.baseCodePath)));
      if (version == 18) {
        assertEquals(Collections.singletonList(BEnvironment.getSplitApkFile(PKG, 0).toString()), state.splitCodePaths);
        assertArrayEquals(Files.readAllBytes(split), Files.readAllBytes(Paths.get(state.splitCodePaths.get(0))));
        for (String apk : new String[]{"upgrade-base", "upgrade-split"}) {
          assertArrayEquals(("native fixture: " + apk).getBytes(StandardCharsets.UTF_8),
              Files.readAllBytes(Paths.get(state.nativeLibraryDir, "lib" + apk + ".so")));
        }
      } else assertTrue(state.splitCodePaths.isEmpty());
    }
  }

  @SuppressWarnings("removal")
  private void reject(PackageInstallRequest request, Predicate<String> deny) {
    SecurityManager before = System.getSecurityManager();
    boolean[] denied = {false};
    System.setSecurityManager(new SecurityManager() {
      @Override public void checkPermission(Permission permission) {}
      @Override public void checkWrite(String path) {
        if (!denied[0] && deny.test(path)) {
          denied[0] = true;
          throw new SecurityException("injected install write failure: " + path);
        }
      }
    });
    try { assertFalse(pm.installPackage(request).success); }
    finally { System.setSecurityManager(before); }
    assertTrue("expected filesystem fault was not reached", denied[0]);
  }

  @Test public void copyNativeRegistrationAndSwitchFailuresRetainBothUsersAndRunningProcesses() throws Exception {
    pair();
    track();
    BPackageSettings live = pm.getBPackageSetting(PKG);
    byte[] bytes = Files.readAllBytes(conf());
    byte[] uid = Files.readAllBytes(BEnvironment.getUidConf().toPath());
    byte[] selector = Files.readAllBytes(root.resolve(".active"));
    for (String edge : Arrays.asList("/base.apk", "/splits/split-0.apk", "/lib/libupgrade-split.so", "/package.conf", "/.active")) {
      reject(request(0, true), path -> edge.equals("/.active") ? path.equals(root + edge)
          : path.contains("/.install-") && path.endsWith(edge));
      assertSame(live, pm.getBPackageSetting(PKG));
      assertArrayEquals(bytes, Files.readAllBytes(conf()));
      assertArrayEquals(uid, Files.readAllBytes(BEnvironment.getUidConf().toPath()));
      assertArrayEquals(selector, Files.readAllBytes(root.resolve(".active")));
      assertTrue(callbacks.isEmpty());
      assertEquals(2, processes.size());
      assertPair(17);
      System.out.println("RETAINED version=17 users=0,1 processes=2 callbacks=0 fault=" + edge);
    }
    clearProcesses();
    restart();
    assertPair(17);
    assertTrue(callbacks.isEmpty());
  }

  @Test public void upgradeSplitAndInstallerUpdateFromLiveSourceRefreshAllPaths() throws Exception {
    pair();
    track();
    Path old = conf().getParent();
    install(request(0, true));
    assertEquals(Collections.singletonList("0:18"), callbacks);
    assertFalse(Files.exists(old));
    assertPair(18);
    archive(BEnvironment.getBaseApkDir(PKG).toPath(), 18);
    callbacks.clear();
    BPackageSettings live = pm.getBPackageSetting(PKG);
    assertEquals(0, BPackageInstallerService.get().updatePackage(live));
    assertEquals(2, callbacks.size());
    assertTrue(callbacks.containsAll(Arrays.asList("0:18", "1:18")));
    assertPair(18);
    callbacks.clear();
    restart();
    assertPair(18);
    assertTrue(callbacks.isEmpty());
    System.out.println("UPGRADE 17->18 base+split+native live-source update users=0,1 restart=18");
  }

  @Test public void failedNewInstallAndAddDoNotAllocateOrPublishBeforeRegistration() throws Exception {
    reject(request(0, false), path -> path.contains("/.install-") && path.endsWith("/package.conf"));
    assertFalse(Files.exists(root));
    assertFalse(BEnvironment.getUidConf().exists());
    assertNull(pm.getPackageInstallation(PKG, 0));
    assertEquals("unknown", query(0).getString("status"));
    assertTrue(callbacks.isEmpty());
    Path stage = CreatePackageExecutor.exec(UUID.randomUUID().toString());
    Files.write(stage.resolve("package.conf"), new byte[]{1, 2});
    restart();
    assertFalse(Files.exists(stage));
    assertFalse(pm.hasUserPackages(0));
    install(request(0, false));
    assertEquals(10001, pm.getAppId(PKG));
    Path old = conf();
    byte[] bytes = Files.readAllBytes(old);
    reject(request(41, false), path -> path.contains("/.install-") && path.endsWith("/package.conf"));
    assertFalse(BUserManagerService.get().exists(41));
    assertArrayEquals(bytes, Files.readAllBytes(old));
    assertEquals(17, query(0).getJSONObject("record").getInt("versionCode"));
    assertEquals(Collections.singletonList("0:17"), callbacks);
    archive(BEnvironment.getBaseApkDir(PKG).toPath(), 17);
    assertEquals(0, BPackageInstallerService.get().installPackageAsUser(pm.getBPackageSetting(PKG), 41));
    assertEquals(Arrays.asList("0:17", "41:17"), callbacks);
    restart();
    assertEquals(BUserHandle.getUid(41, 10001), pm.getPackageInstallation(PKG, 41).virtualUid);
    assertEquals(17, query(41).getJSONObject("record").getInt("versionCode"));
    System.out.println("FRESH staged crash ignored; failed registration did not allocate UID/user; retry user=41");
  }

  @Test public void unconfirmedFirstInstallStaysUnknownUntilParentSync() throws Exception {
    checkUnconfirmedInstall(false);
  }

  @Test public void unconfirmedUpgradeAndNewUserStayUnknownUntilSelectorSync() throws Exception {
    checkUnconfirmedInstall(true);
  }

  @SuppressWarnings("removal")
  private void checkUnconfirmedInstall(boolean upgrade) throws Exception {
    if (upgrade) install(request(0, false));
    callbacks.clear();
    Path old = upgrade ? conf() : null;
    int user = upgrade ? 1 : 0;
    String target = (upgrade ? root.resolve(".active") : root).toString();
    String directory = (upgrade ? root : root.getParent()).toString();
    Thread writer = Thread.currentThread();
    class PublishFault extends SecurityManager {
      boolean switched, syncDenied, rollbackDenied;
      @Override public void checkPermission(Permission permission) {}
      @Override public void checkWrite(String path) {
        if (Thread.currentThread() != writer || !target.equals(path)) return;
        if (syncDenied) {
          rollbackDenied = true;
          throw new SecurityException("rollback rename denied");
        }
        switched = true;
      }
      @Override public void checkRead(String path) {
        if (Thread.currentThread() != writer || !switched || !directory.equals(path)) return;
        // Deny opening the directory for sync, not listing it or reading the selected files.
        for (Class<?> frame : getClassContext()) if (frame == FileChannel.class) {
          syncDenied = true;
          throw new SecurityException("directory sync denied");
        }
      }
    }
    SecurityManager previous = System.getSecurityManager();
    PublishFault fault = new PublishFault();
    System.setSecurityManager(fault);
    try {
      assertFalse(pm.installPackage(request(user, upgrade)).success);
      assertTrue(fault.rollbackDenied);
      assertEquals("unknown", query(user).getString("status"));
      pm.getSettings().scanPackage(PKG);
      assertEquals("unknown", query(user).getString("status"));
      if (upgrade) {
        assertEquals(17, pm.getPackageInstallation(PKG, 0).versionCode);
        assertNull(pm.getPackageInstallation(PKG, user));
        assertEquals("unknown", query(0).getString("status"));
      }
      restart();
      assertThrows(IllegalStateException.class, () -> pm.getPackageInstallation(PKG, user));
      for (int id = 0; id <= user; id++) assertEquals("unknown", query(id).getString("status"));
      if (upgrade) assertTrue(Files.isRegularFile(old));
    } finally { System.setSecurityManager(previous); }

    pm.getSettings().scanPackage(PKG);
    for (int id = 0; id <= user; id++) {
      assertEquals(upgrade ? 18 : 17, pm.getPackageInstallation(PKG, id).versionCode);
      assertEquals(upgrade ? 18 : 17, query(id).getJSONObject("record").getInt("versionCode"));
    }
    if (upgrade) assertFalse(Files.exists(old));
    assertTrue(callbacks.isEmpty());
  }

  @Test public void restartOnEitherSideOfSelectorUsesOnlyTheCommittedGeneration() throws Exception {
    pair();
    Path initial = conf().getParent();
    for (boolean switched : new boolean[]{false, true}) {
      Path prepared;
      synchronized (pm.getInstallLock()) {
        BPackageSettings candidate = BPackageSettings.readPackage(PKG, null);
        candidate.pkg.mVersionCode = 18;
        candidate.pkg.mVersionName = "1.18";
        candidate.pkg.baseCodePath = upgrade.toString();
        candidate.pkg.splitCodePaths.add(split.toString());
        candidate.pkg.splitNames.add("config.fixture");
        // Abandon the actual writer without close/cleanup, as at PM process death.
        PackageInstallTransaction transaction = BPackageInstallerService.get()
            .prepareInstall(candidate, pm.getBPackageSetting(PKG), request(0, true), false);
        prepared = Paths.get(candidate.pkg.baseCodePath).getParent();
        assertTrue(Files.isRegularFile(prepared.resolve("package.conf")));
        assertEquals(initial, conf().getParent());
        try (InstallationQueryPublisher ignored = InstallationQueryPublisher.begin(data, PKG, candidate.getUserIds(), 0)) {
          if (switched) transaction.publish();
        }
      }
      assertTrue(Files.isRegularFile(initial.resolve("base.apk")));
      restart();
      assertPair(switched ? 18 : 17);
      assertEquals(switched ? prepared : initial, conf().getParent());
      assertFalse(Files.exists(switched ? initial : prepared));
      assertTrue(callbacks.isEmpty());
      System.out.println("RESTART selectorSwitched=" + switched + " version=" + (switched ? 18 : 17));
    }
  }

  @Test public void flatMigrationAndOwnerOnlyRecoveryDoNotDiscardUninstallEvidence() throws Exception {
    install(request(0, false));
    BPackageSettings flat = BPackageSettings.readPackage(PKG, null);
    Path generation = conf().getParent();
    Files.move(generation.resolve("base.apk"), root.resolve("base.apk"));
    Files.move(generation.resolve("lib"), root.resolve("lib"));
    Files.delete(root.resolve(".active"));
    flat.pkg.baseCodePath = root.resolve("base.apk").toString();
    flat.refreshCodePaths();
    assertTrue(flat.save());
    restart();
    assertEquals(root.resolve("package.conf"), conf());
    callbacks.clear();
    Path owner = root.resolve("package.conf.uninstall");
    Files.write(owner, new byte[]{5});
    Path journal = BEnvironment.getSystemDir().toPath().resolve(PKG + ".uninstall");
    Files.write(journal, new byte[]{1});
    assertFalse(pm.installPackage(request(0, true)).success);
    assertTrue(callbacks.isEmpty());
    assertArrayEquals(Files.readAllBytes(original), Files.readAllBytes(root.resolve("base.apk")));
    Files.delete(journal);
    install(request(0, true));
    assertEquals(18, query(0).getJSONObject("record").getInt("versionCode"));
    assertTrue(Files.isRegularFile(root.resolve("package.conf")));
    assertArrayEquals(new byte[]{5}, Files.readAllBytes(owner));
    Path v18 = conf().getParent();
    Files.write(v18.resolve("package.conf.uninstall"), new byte[]{6});
    install(request(0, true));
    restart();
    assertArrayEquals(new byte[]{6}, Files.readAllBytes(v18.resolve("package.conf.uninstall")));
    assertTrue(Files.isRegularFile(v18.resolve("base.apk")));
    assertEquals(18, pm.getPackageInstallation(PKG, 0).versionCode);
    Files.delete(owner);
    Files.delete(v18.resolve("package.conf.uninstall"));
    pm.getSettings().scanPackage(PKG);
    assertFalse(Files.exists(root.resolve("package.conf")));
    assertFalse(Files.exists(v18));
    assertTrue(Files.isRegularFile(conf()));
    System.out.println("LEGACY flat->generation pending blocked; owner-only retained until released");
  }

  @Test public void invalidSelectorCannotFallBackToAnOldOrPreparedGeneration() throws Exception {
    pair();
    Path selector = root.resolve(".active");
    byte[] current = Files.readAllBytes(selector);
    Files.write(selector, "not-a-generation".getBytes(StandardCharsets.US_ASCII));
    pm.getSettings().scanPackage();
    assertEquals(17, pm.getPackageInstallation(PKG, 1).versionCode);
    assertFalse(pm.installPackage(request(0, true)).success);
    assertEquals("unknown", query(0).getString("status"));
    restart();
    assertThrows(IllegalStateException.class, () -> pm.getPackageInstallation(PKG, 0));
    assertFalse(pm.installPackage(request(0, false)).success);
    Files.write(selector, current);
    pm.getSettings().scanPackage();
    assertPair(17);
    assertTrue(callbacks.isEmpty());
  }
}
