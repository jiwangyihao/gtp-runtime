// SPDX-License-Identifier: GPL-3.0-only
package com.hello.sandbox.core.system.pm;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageParser;
import android.content.pm.Signature;
import android.os.Parcel;
import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.app.configuration.ClientConfiguration;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.user.BUserHandle;
import com.hello.sandbox.core.system.user.BUserManagerService;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.entity.pm.InstallResult;
import com.hello.sandbox.entity.pm.PackageInstallRequest;
import com.hello.sandbox.entity.pm.PackageInstallation;
import com.hello.sandbox.entity.pm.XposedConfig;
import com.hello.sandbox.utils.FileUtils;
import io.github.community.gtp.runtime.InstallationQueryStore;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.Permission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

/** Actual PM, Settings, package model, installers, FileUtils and Android Parcel; no domain doubles. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class InstallationQueryTransactionsTest {
  private static final String FIXTURE = "sample.query.fixture";
  private BPackageManagerService pm;
  private Application application;
  private File dataDir;
  private File fixtureApk;
  private Signature signature;
  private final List<String> removed = new ArrayList<>();

  @Before public void setUp() throws Exception {
    org.junit.Assume.assumeTrue("run_query_transactions.py supplies the isolated fixture and JVM access tracing",
        "allow".equals(System.getProperty("java.security.manager"))
            && System.getProperty("gtp.query.fixture.apk") != null && System.getProperty("gtp.query.fixture.cert") != null);
    application = RuntimeEnvironment.getApplication();
    ReflectionHelpers.setStaticField(SandBoxCore.class, "sContext", application);
    ReflectionHelpers.setField(SandBoxCore.get(), "mClientConfiguration", new ClientConfiguration() {
      @Override public String getHostPackageName() { return application.getPackageName(); }
    });
    dataDir = new File(application.getApplicationInfo().dataDir);
    assertTrue(dataDir.getAbsolutePath().startsWith(System.getProperty("java.io.tmpdir")));
    assertTrue(BEnvironment.getVirtualRoot().getAbsolutePath().startsWith(System.getProperty("java.io.tmpdir")));
    FileUtils.deleteDir(BEnvironment.getVirtualRoot());
    FileUtils.deleteDir(InstallationQueryStore.root(dataDir).toFile());
    BEnvironment.load();
    pm = BPackageManagerService.get();
    pm.mPackages.clear();
    ReflectionHelpers.setField(BUserManagerService.get(), "mUsers", new java.util.HashMap<>());
    ReflectionHelpers.setField(BUserManagerService.get(), "mPendingDeletions", new java.util.HashMap<>());
    ReflectionHelpers.setField(BUserManagerService.get(), "mLastGeneration", 0L);
    BUserManagerService.get().systemReady();
    BUserManagerService.get().createUser(0);
    BUserManagerService.get().createUser(1);
    ReflectionHelpers.<List<PackageMonitor>>getField(pm, "mPackageMonitors").clear();
    XposedConfig config = new XposedConfig();
    ReflectionHelpers.setField(BXposedManagerService.get(), "mXposedConfig", config);
    fixtureApk = new File(System.getProperty("gtp.query.fixture.apk"));
    signature = new Signature(Files.readAllBytes(new File(System.getProperty("gtp.query.fixture.cert")).toPath()));
    PackageInfo archive = new PackageInfo();
    archive.packageName = FIXTURE;
    archive.versionCode = 17;
    archive.versionName = "1.17";
    archive.signatures = new Signature[]{signature};
    archive.applicationInfo = new ApplicationInfo();
    archive.applicationInfo.packageName = FIXTURE;
    archive.applicationInfo.sourceDir = fixtureApk.getAbsolutePath();
    archive.applicationInfo.publicSourceDir = fixtureApk.getAbsolutePath();
    shadowOf(application.getPackageManager()).setPackageArchiveInfo(fixtureApk.getAbsolutePath(), archive);
    pm.addPackageMonitor(new PackageMonitor() {
      @Override public void onPackageInstalled(String name, int user) { assertFalse(Thread.holdsLock(pm.mPackages)); }
      @Override public void onPackageUninstalled(String name, boolean all, int user) {
        assertFalse(Thread.holdsLock(pm.mPackages)); removed.add(name + ":" + user);
      }
    });
  }

  private BPackageSettings source(String name, int version, int... users) throws Exception {
    PackageParser.Package parsed = new PackageParser.Package(name);
    parsed.mVersionCode = version;
    parsed.mVersionName = "v" + version;
    parsed.applicationInfo.packageName = name;
    parsed.applicationInfo.sourceDir = fixtureApk.getAbsolutePath();
    parsed.applicationInfo.publicSourceDir = fixtureApk.getAbsolutePath();
    BPackageSettings settings = new BPackageSettings();
    settings.pkg = new BPackage(parsed);
    settings.pkg.setSignatures(new Signature[]{signature});
    settings.installOption = new InstallOption();
    settings.installOption.flags = InstallOption.FLAG_STORAGE;
    settings.pkg.installOption = settings.installOption;
    settings.pkg.mExtras = settings;
    settings.appId = 10001;
    for (int user : users) {
      BPackageUserState state = new BPackageUserState();
      state.installed = true; state.virtualUid = BUserHandle.getUid(user, settings.appId);
      state.dataDir = BEnvironment.getDataDir(name, user).getAbsolutePath();
      state.officialHookEnabled = true;
      settings.userState.put(user, state);
      Files.createDirectories(new File(state.dataDir).toPath());
      Files.write(new File(state.dataDir, "fixture-retention.marker").toPath(), new byte[]{1, 4, 9});
    }
    Files.createDirectories(BEnvironment.getAppDir(name).toPath());
    assertTrue(settings.save());
    pm.mPackages.put(name, settings);
    return settings;
  }

  private void publish(BPackageSettings settings, int user) {
    synchronized (pm.getInstallLock()) {
      try (InstallationQueryPublisher writer = InstallationQueryPublisher.begin(dataDir, settings.pkg.packageName, settings.getUserIds(), user)) {
        writer.publish(settings::getInstallation);
      }
    }
  }
  private JSONObject query(String name, int user) { return InstallationQueryStore.query(dataDir, user, name); }
  private Path view(String name, int user) { return InstallationQueryStore.root(dataDir).resolve("" + user).resolve(name + ".json"); }
  private PackageInstallRequest request() {
    PackageInstallRequest request = new PackageInstallRequest();
    request.userId = 0; request.baseCodePath = fixtureApk.getAbsolutePath();
    request.option = new InstallOption(); request.option.flags = InstallOption.FLAG_STORAGE;
    request.installationOrigin = "local-query-test-fixture";
    return request;
  }
  private BPackageSettings persisted(String name) throws Exception {
    byte[] bytes = Files.readAllBytes(BEnvironment.getPackageConf(name).toPath());
    Parcel parcel = Parcel.obtain();
    try { parcel.unmarshall(bytes, 0, bytes.length); parcel.setDataPosition(0); return new BPackageSettings(parcel); }
    finally { parcel.recycle(); }
  }

  @Test(timeout = 12000) public void heldOldReadLockDoesNotBlockRealInstallHookScanOrUninstall() throws Exception {
    BPackageSettings previous = source(FIXTURE, 5, 0);
    publish(previous, 0);
    byte[] old = Files.readAllBytes(view(FIXTURE, 0));
    try (FileChannel reader = FileChannel.open(view(FIXTURE, 0), StandardOpenOption.READ);
         FileLock held = reader.lock(0, Long.MAX_VALUE, true)) {
      InstallResult installed = pm.installPackage(request());
      assertTrue(installed.toString(), installed.success);
      assertEquals(17, persisted(FIXTURE).pkg.mVersionCode);
      assertEquals(17, query(FIXTURE, 0).getJSONObject("record").getInt("versionCode"));
      pm.setOfficialHookEnabled(FIXTURE, 0, false);
      assertFalse(persisted(FIXTURE).getInstallation(0).officialHookEnabled);
      assertFalse(query(FIXTURE, 0).getJSONObject("record").getBoolean("officialHookEnabled"));
      byte[] sourceBeforeScan = Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath());
      pm.getSettings().scanPackage();
      assertArrayEquals(sourceBeforeScan, Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath()));
      ByteBuffer retained = ByteBuffer.allocate(old.length); reader.read(retained);
      assertArrayEquals(old, retained.array());
      pm.uninstallPackageAsUser(FIXTURE, 0);
      assertFalse(pm.mPackages.containsKey(FIXTURE));
      assertEquals("not_installed", query(FIXTURE, 0).getString("status"));
    }
  }

  @Test public void reentrantRealScanDuringInstallCannotPublishTheOldVersionOrDeadlock() throws Exception {
    BPackageSettings previous = source(FIXTURE, 5, 0); publish(previous, 0);
    final boolean[] reentered = {false};
    pm.addPackageMonitor(new PackageMonitor() {
      @Override public void onPackageInstalled(String name, int user) {
        assertTrue(Thread.holdsLock(pm.getInstallLock()));
        assertEquals("busy", query(name, user).optString("status"));
        assertThrows(SecurityException.class, () -> pm.deleteUser(user));
        long activeGeneration = BUserManagerService.get().getUserInfo(user).createTime;
        assertThrows(SecurityException.class, () -> pm.cleanupDeletedUser(user, activeGeneration));
        pm.getSettings().scanPackage(name);
        assertEquals("busy", query(name, user).optString("status"));
        reentered[0] = true;
      }
      @Override public void onPackageUninstalled(String name, boolean all, int user) {}
    });
    assertTrue(pm.installPackage(request()).success);
    assertTrue(reentered[0]);
    assertEquals(17, query(FIXTURE, 0).getJSONObject("record").getInt("versionCode"));
    assertEquals(17, pm.getPackageInstallation(FIXTURE, 0).versionCode);
  }

  @Test public void hookSaveFailureRollsBackMemoryAndViewRecoversFromRealSource() throws Exception {
    BPackageSettings previous = source(FIXTURE, 5, 0); publish(previous, 0);
    Path conf = BEnvironment.getPackageConf(FIXTURE).toPath();
    byte[] before = Files.readAllBytes(conf);
    try (WriteFault fault = new WriteFault(path -> path.startsWith(conf.toString()))) {
      assertThrows(IllegalStateException.class, () -> pm.setOfficialHookEnabled(FIXTURE, 0, false));
    }
    assertTrue(pm.getPackageInstallation(FIXTURE, 0).officialHookEnabled);
    assertArrayEquals(before, Files.readAllBytes(conf));
    assertEquals("unknown", query(FIXTURE, 0).getString("status"));
    pm.getSettings().scanPackage(FIXTURE);
    assertTrue(query(FIXTURE, 0).getJSONObject("record").getBoolean("officialHookEnabled"));
    pm.setOfficialHookEnabled(FIXTURE, 0, false);
    assertFalse(persisted(FIXTURE).getInstallation(0).officialHookEnabled);
    assertFalse(query(FIXTURE, 0).getJSONObject("record").getBoolean("officialHookEnabled"));
  }

  @Test public void unavailableNeverCreatedViewDoesNotFailRealInstallation() throws Exception {
    String root = InstallationQueryStore.root(dataDir).toString();
    try (WriteFault fault = new WriteFault(path -> path.startsWith(root))) {
      InstallResult installed = pm.installPackage(request());
      assertTrue(installed.toString(), installed.success);
    }
    assertEquals(17, persisted(FIXTURE).pkg.mVersionCode);
    assertEquals("unknown", query(FIXTURE, 0).getString("status"));
    pm.setOfficialHookEnabled(FIXTURE, 0, false);
    assertEquals("installed", query(FIXTURE, 0).getString("status"));
  }

  @Test public void requiredInvalidationFailureRejectsOnlyTheChangeAndRecoveryIsExplicit() throws Exception {
    BPackageSettings previous = source(FIXTURE, 5, 0); publish(previous, 0);
    byte[] before = Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath());
    String root = InstallationQueryStore.root(dataDir).toString();
    try (WriteFault fault = new WriteFault(path -> path.startsWith(root))) {
      assertThrows(IllegalStateException.class, () -> pm.setOfficialHookEnabled(FIXTURE, 0, false));
      assertTrue(pm.getPackageInstallation(FIXTURE, 0).officialHookEnabled);
      pm.getSettings().scanPackage();
      assertTrue(pm.mPackages.containsKey(FIXTURE));
    }
    assertArrayEquals(before, Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath()));
    assertTrue(query(FIXTURE, 0).getJSONObject("record").getBoolean("officialHookEnabled"));
    assertTrue(removed.isEmpty());
    pm.setOfficialHookEnabled(FIXTURE, 0, false);
    assertFalse(query(FIXTURE, 0).getJSONObject("record").getBoolean("officialHookEnabled"));
  }

  @Test public void firstSecondaryCallbackFailureKeepsBothRealPackagesAndNeverInvokesBadCleanup() throws Exception {
    BPackageSettings first = source("a.query.callback", 3, 0); publish(first, 0);
    first.pkg.mSignatures = new Signature[]{null}; // Decodable source metadata; getInstallation callback fails.
    assertTrue(first.save());
    BPackageSettings second = source("z.query.healthy", 8, 0); publish(second, 0);
    byte[] firstBytes = Files.readAllBytes(BEnvironment.getPackageConf(first.pkg.packageName).toPath());
    byte[] secondBytes = Files.readAllBytes(BEnvironment.getPackageConf(second.pkg.packageName).toPath());
    pm.mPackages.clear();
    pm.getSettings().scanPackage();
    assertTrue(pm.mPackages.containsKey(first.pkg.packageName));
    assertTrue(pm.mPackages.containsKey(second.pkg.packageName));
    assertTrue(removed.isEmpty());
    assertArrayEquals(firstBytes, Files.readAllBytes(BEnvironment.getPackageConf(first.pkg.packageName).toPath()));
    assertArrayEquals(secondBytes, Files.readAllBytes(BEnvironment.getPackageConf(second.pkg.packageName).toPath()));
    assertTrue(new File(BEnvironment.getDataDir(first.pkg.packageName, 0), "fixture-retention.marker").isFile());
    assertEquals("unknown", query(first.pkg.packageName, 0).getString("status"));
    assertEquals(8, query(second.pkg.packageName, 0).getJSONObject("record").getInt("versionCode"));
  }

  @Test public void queryEnumerationFailureDoesNotHideAnyValidSourcePackage() throws Exception {
    BPackageSettings first = source("a.query.unavailable", 2, 0); publish(first, 0);
    BPackageSettings second = source("z.query.present", 4, 0); publish(second, 0);
    String root = InstallationQueryStore.root(dataDir).toString();
    SecurityManager old = System.getSecurityManager();
    System.setSecurityManager(new SecurityManager() {
      @Override public void checkPermission(Permission p) {}
      @Override public void checkRead(String file) { if (root.equals(file)) throw new SecurityException("fixture query listing denied"); }
    });
    try { pm.mPackages.clear(); pm.getSettings().scanPackage(); }
    finally { System.setSecurityManager(old); }
    assertTrue(pm.mPackages.containsKey(first.pkg.packageName));
    assertTrue(pm.mPackages.containsKey(second.pkg.packageName));
    assertTrue(removed.isEmpty());
    assertTrue(BEnvironment.getPackageConf(first.pkg.packageName).isFile());
    assertTrue(BEnvironment.getPackageConf(second.pkg.packageName).isFile());
  }

  @Test public void rawFalseResidueIsCleanedAfterCommittedUserRemovalButPublicUninstallStillDoesNothing() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0, 1);
    settings.userState.get(0).installed = false;
    assertTrue(settings.save());
    long generation = BUserManagerService.get().getUserInfo(0).createTime;
    Path conf = BEnvironment.getPackageConf(FIXTURE).toPath();
    byte[] before = Files.readAllBytes(conf);
    try (WriteFault fault = new WriteFault(path -> path.startsWith(conf.toString()))) {
      assertThrows(IllegalStateException.class, () -> BUserManagerService.get().deleteUser(0, generation));
    }
    assertFalse(BUserManagerService.get().exists(0));
    assertEquals(generation, BUserManagerService.get().getPendingUserDeletion(0).createTime);
    assertTrue(pm.hasUserPackages(0));
    pm.uninstallPackageAsUser(FIXTURE, 0);
    assertArrayEquals(before, Files.readAllBytes(conf));
    assertTrue(pm.hasUserPackages(0));
    BUserManagerService.get().deleteUser(0, generation);
    assertFalse(pm.hasUserPackages(0));
    assertTrue(pm.hasUserPackages(1));
    assertFalse(persisted(FIXTURE).userState.containsKey(0));
    assertTrue(persisted(FIXTURE).userState.containsKey(1));
    assertFalse(BEnvironment.getDataDir(FIXTURE, 0).exists());
  }

  @Test public void globallyProjectedModuleIsNeitherResidueNorDeletedWithoutAnExactUserKey() throws Exception {
    BPackageSettings module = source("sample.query.module", 1, BUserHandle.USER_XPOSED);
    module.installOption.flags = InstallOption.FLAG_XPOSED;
    assertTrue(module.save());
    XposedConfig config = new XposedConfig(); config.enable = true;
    config.moduleState.put(module.pkg.packageName, true);
    ReflectionHelpers.setField(BXposedManagerService.get(), "mXposedConfig", config);
    assertTrue(module.getInstalled(0));
    assertFalse(module.userState.containsKey(0));
    assertFalse(pm.hasUserPackages(0));
    BUserManagerService.get().deleteUser(0, BUserManagerService.get().getUserInfo(0).createTime);
    assertTrue(pm.mPackages.containsKey(module.pkg.packageName));
    assertTrue(BEnvironment.getPackageConf(module.pkg.packageName).isFile());
    assertTrue(module.userState.containsKey(BUserHandle.USER_XPOSED));
    assertTrue(removed.isEmpty());
  }

  @Test public void userEpochInvalidatesOrphanViewsAndRejectsLateOldPublisherAfterRealReinstall() throws Exception {
    BPackageSettings previous = source(FIXTURE, 5, 0); publish(previous, 0);
    PackageInstallation oldFacts = previous.getInstallation(0);
    long generation = BUserManagerService.get().getUserInfo(0).createTime;
    try (InstallationQueryStore.Mutation oldWriter = InstallationQueryStore.begin(dataDir, 0, FIXTURE)) {
      try (InstallationQueryStore.Mutation orphan = InstallationQueryStore.begin(dataDir, 0, "sample.orphan.record")) {
        orphan.commit(new InstallationQueryStore.Facts(1, "old", oldFacts.virtualUid, true, oldFacts.signatureSha256));
      }
      pm.invalidateUserQueryState(0); // Caller invokes this before committing a user-table change.
      assertEquals("unknown", query("sample.orphan.record", 0).getString("status"));
      BUserManagerService.get().deleteUser(0, generation);
      BUserManagerService.get().createUser(0);
      synchronized (pm.getInstallLock()) {
        assertThrows(SecurityException.class, () -> pm.cleanupDeletedUser(0, generation));
      }
      assertTrue(pm.installPackage(request()).success);
      assertThrows(java.io.IOException.class, () -> oldWriter.commit(new InstallationQueryStore.Facts(
          oldFacts.versionCode, oldFacts.versionName, oldFacts.virtualUid, oldFacts.officialHookEnabled, oldFacts.signatureSha256)));
    }
    assertEquals(17, query(FIXTURE, 0).getJSONObject("record").getInt("versionCode"));
    assertEquals("unknown", query("sample.orphan.record", 0).getString("status"));
  }

  @Test public void unreadableExistingViewCannotBeMistakenForANeverCreatedView() throws Exception {
    BPackageSettings previous = source(FIXTURE, 5, 0); publish(previous, 0);
    byte[] before = Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath());
    String root = InstallationQueryStore.root(dataDir).toString(), record = view(FIXTURE, 0).toString();
    SecurityManager old = System.getSecurityManager();
    System.setSecurityManager(new SecurityManager() {
      @Override public void checkPermission(Permission p) {}
      @Override public void checkRead(String file) { if (record.equals(file)) throw new SecurityException("fixture record unreadable"); }
      @Override public void checkWrite(String file) { if (file.startsWith(root)) throw new SecurityException("fixture view unwritable"); }
    });
    try { assertThrows(IllegalStateException.class, () -> pm.setOfficialHookEnabled(FIXTURE, 0, false)); }
    finally { System.setSecurityManager(old); }
    assertArrayEquals(before, Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath()));
    assertTrue(pm.getPackageInstallation(FIXTURE, 0).officialHookEnabled);
    assertTrue(query(FIXTURE, 0).getJSONObject("record").getBoolean("officialHookEnabled"));
  }

  @Test public void deletionSaveFailurePreservesRawResidueForAnExplicitSuccessfulRetry() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0, 1); publish(settings, 0);
    long generation = BUserManagerService.get().getUserInfo(0).createTime;
    Path conf = BEnvironment.getPackageConf(FIXTURE).toPath();
    byte[] before = Files.readAllBytes(conf);
    try (WriteFault fault = new WriteFault(path -> path.startsWith(conf.toString()))) {
      assertThrows(IllegalStateException.class, () -> BUserManagerService.get().deleteUser(0, generation));
    }
    assertTrue(pm.hasUserPackages(0));
    assertArrayEquals(before, Files.readAllBytes(conf));
    assertTrue(persisted(FIXTURE).userState.containsKey(0));
    assertEquals("unknown", query(FIXTURE, 0).getString("status"));
    pm.getSettings().scanPackage(FIXTURE);
    assertTrue(pm.hasUserPackages(0));
    BUserManagerService.get().deleteUser(0, generation);
    assertFalse(pm.hasUserPackages(0));
    assertFalse(persisted(FIXTURE).userState.containsKey(0));
    assertTrue(persisted(FIXTURE).userState.containsKey(1));
    assertTrue(new File(BEnvironment.getDataDir(FIXTURE, 1), "fixture-retention.marker").isFile());
  }

  @Test public void oldPmDeleteWireAndLockedDirectEntryAlwaysRejectWithoutSideEffects() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0); publish(settings, 0);
    byte[] sourceBefore = Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath());
    byte[] viewBefore = Files.readAllBytes(view(FIXTURE, 0));
    synchronized (pm.getInstallLock()) { assertThrows(SecurityException.class, () -> pm.deleteUser(0)); }
    Parcel input = Parcel.obtain(), reply = Parcel.obtain();
    try {
      input.writeInterfaceToken(IBPackageManagerService.DESCRIPTOR);
      input.writeInt(0);
      input.setDataPosition(0);
      final Parcel legacyInput = input, legacyReply = reply;
      assertThrows(SecurityException.class, () -> pm.onTransact(android.os.IBinder.FIRST_CALL_TRANSACTION + 23, legacyInput, legacyReply, 0));
    } finally { input.recycle(); reply.recycle(); }
    input = Parcel.obtain(); reply = Parcel.obtain();
    try {
      input.writeInterfaceToken(IBPackageManagerService.DESCRIPTOR);
      input.writeString(FIXTURE); input.writeInt(0); input.setDataPosition(0);
      assertTrue(pm.onTransact(android.os.IBinder.FIRST_CALL_TRANSACTION + 24, input, reply, 0));
      reply.setDataPosition(0); reply.readException(); assertTrue(reply.readBoolean());
    } finally { input.recycle(); reply.recycle(); }
    assertArrayEquals(sourceBefore, Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath()));
    assertArrayEquals(viewBefore, Files.readAllBytes(view(FIXTURE, 0)));
    assertTrue(removed.isEmpty());
  }

  @Test public void committedRawDeletionCannotBeRestoredByLegacyBackupOnALaterWrite() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0, 1); publish(settings, 0);
    Path conf = BEnvironment.getPackageConf(FIXTURE).toPath();
    byte[] old = Files.readAllBytes(conf);
    Files.write(conf.resolveSibling(conf.getFileName() + ".bak"), old);
    Files.write(conf.resolveSibling(conf.getFileName() + ".new"), old);
    long generation = BUserManagerService.get().getUserInfo(0).createTime;
    BUserManagerService.get().deleteUser(0, generation);
    assertFalse(Files.exists(conf.resolveSibling(conf.getFileName() + ".bak")));
    assertFalse(Files.exists(conf.resolveSibling(conf.getFileName() + ".new")));
    android.util.AtomicFile legacy = new android.util.AtomicFile(conf.toFile());
    java.io.FileOutputStream unfinished = legacy.startWrite();
    try { assertFalse(persisted(FIXTURE).userState.containsKey(0)); }
    finally { legacy.failWrite(unfinished); }
    pm.getSettings().scanPackage();
    assertFalse(pm.hasUserPackages(0));
    assertTrue(pm.hasUserPackages(1));
  }
  @Test public void silentLegacyFinishFailureCannotPublishAnUnpersistedHookFlag() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0); publish(settings, 0);
    byte[] before = Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath());
    try (RenameFault fault = new RenameFault(BEnvironment.getPackageConf(FIXTURE).toPath())) {
      assertThrows(IllegalStateException.class, () -> pm.setOfficialHookEnabled(FIXTURE, 0, false));
      assertTrue("the actual finish/rename boundary must be exercised", fault.swapped);
    }
    assertArrayEquals(before, Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath()));
    assertTrue(pm.getPackageInstallation(FIXTURE, 0).officialHookEnabled);
    assertEquals("unknown", query(FIXTURE, 0).getString("status"));
    pm.setOfficialHookEnabled(FIXTURE, 0, false);
    assertFalse(persisted(FIXTURE).getInstallation(0).officialHookEnabled);
  }

  @Test public void checkedUserCleanupRenameFailureKeepsThePendingCredentialUntilRetry() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0, 1); publish(settings, 0);
    long generation = BUserManagerService.get().getUserInfo(0).createTime;
    try (RenameFault fault = new RenameFault(BEnvironment.getPackageConf(FIXTURE).toPath())) {
      assertThrows(IllegalStateException.class, () -> BUserManagerService.get().deleteUser(0, generation));
      assertTrue(fault.swapped);
    }
    assertTrue(pm.hasUserPackages(0));
    assertTrue(persisted(FIXTURE).userState.containsKey(0));
    assertEquals(generation, BUserManagerService.get().getPendingUserDeletion(0).createTime);
    assertThrows(IllegalStateException.class, () -> BUserManagerService.get().createUser(0));
    BUserManagerService.get().deleteUser(0, generation);
    assertNull(BUserManagerService.get().getPendingUserDeletion(0));
    assertFalse(persisted(FIXTURE).userState.containsKey(0));
  }

  @Test public void postReplacementDurabilityFailureKeepsNewRawStateAndRetainsPendingCredential() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0, 1); publish(settings, 0);
    long generation = BUserManagerService.get().getUserInfo(0).createTime;
    String parent = BEnvironment.getPackageConf(FIXTURE).getParent();
    boolean[] injected = {false};
    SecurityManager previous = System.getSecurityManager();
    System.setSecurityManager(new SecurityManager() {
      @Override public void checkPermission(Permission p) {}
      @Override public void checkRead(String file) {
        if (parent.equals(file) && !injected[0]) {
          boolean replacementReachedPath;
          try { replacementReachedPath = !persisted(FIXTURE).userState.containsKey(0); }
          catch (Exception e) { throw new AssertionError(e); }
          if (replacementReachedPath) { injected[0] = true; throw new SecurityException("fixture directory durability unconfirmed"); }
        }
      }
    });
    try { assertThrows(IllegalStateException.class, () -> BUserManagerService.get().deleteUser(0, generation)); }
    finally { System.setSecurityManager(previous); }
    assertTrue(injected[0]);
    assertFalse(persisted(FIXTURE).userState.containsKey(0));
    assertFalse(pm.hasUserPackages(0));
    assertEquals(generation, BUserManagerService.get().getPendingUserDeletion(0).createTime);
    assertThrows(IllegalStateException.class, () -> BUserManagerService.get().createUser(0));
    BUserManagerService.get().deleteUser(0, generation);
    assertNull(BUserManagerService.get().getPendingUserDeletion(0));
    assertTrue(persisted(FIXTURE).userState.containsKey(1));
  }

  /** Makes the real OS rename fail against a non-empty directory; it does not replace AtomicFile. */
  @SuppressWarnings("removal") private static final class RenameFault implements AutoCloseable {
    private final SecurityManager previous = System.getSecurityManager();
    private final Path target, saved;
    private boolean swapped;
    RenameFault(Path target) {
      this.target = target;
      this.saved = target.resolveSibling(target.getFileName() + ".fixture-previous");
      System.setSecurityManager(new SecurityManager() {
        @Override public void checkPermission(Permission p) {}
        @Override public void checkWrite(String file) {
          if (!swapped && target.toString().equals(file)) {
            swapped = true;
            try {
              Files.move(target, saved);
              Files.createDirectory(target);
              Files.write(target.resolve("fixture-nonempty"), new byte[]{1});
            } catch (java.io.IOException e) { throw new AssertionError(e); }
          }
        }
      });
    }
    @Override public void close() throws Exception {
      System.setSecurityManager(previous);
      if (swapped) {
        Files.deleteIfExists(target.resolve("fixture-nonempty")); Files.delete(target);
        Files.move(saved, target);
        Files.deleteIfExists(target.resolveSibling(target.getFileName() + ".new"));
      }
    }
  }


  @SuppressWarnings("removal") private static final class WriteFault implements AutoCloseable {
    private final SecurityManager previous = System.getSecurityManager();
    WriteFault(Predicate<String> denied) {
      assertEquals("allow", System.getProperty("java.security.manager"));
      System.setSecurityManager(new SecurityManager() {
        @Override public void checkPermission(Permission p) {}
        @Override public void checkWrite(String file) { if (denied.test(file)) throw new SecurityException("fixture write denied"); }
      });
    }
    @Override public void close() { System.setSecurityManager(previous); }
  }
}
