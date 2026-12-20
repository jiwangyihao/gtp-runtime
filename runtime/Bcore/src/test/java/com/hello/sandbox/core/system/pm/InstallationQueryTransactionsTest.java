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
import com.hello.sandbox.core.system.BProcessManagerService;
import com.hello.sandbox.core.system.ProcessRecord;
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
import java.util.Map;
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
    startPm();
    ReflectionHelpers.setField(BUserManagerService.get(), "mUsers", new java.util.HashMap<>());
    ReflectionHelpers.setField(BUserManagerService.get(), "mPendingDeletions", new java.util.HashMap<>());
    ReflectionHelpers.setField(BUserManagerService.get(), "mLastGeneration", 0L);
    BUserManagerService.get().systemReady();
    BUserManagerService.get().createUser(0);
    BUserManagerService.get().createUser(1);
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
  }

  private void startPm() {
    pm = BPackageManagerService.sService = new BPackageManagerService();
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

  @Test public void nullSignatureIsQuarantinedBeforePublicationAndLaterPackagesStillLoad() throws Exception {
    BPackageSettings first = source("a.query.callback", 3, 0); publish(first, 0);
    first.pkg.mSignatures = new Signature[]{null};
    assertTrue(first.save());
    BPackageSettings second = source("z.query.healthy", 8, 0); publish(second, 0);
    byte[] firstBytes = Files.readAllBytes(BEnvironment.getPackageConf(first.pkg.packageName).toPath());
    byte[] secondBytes = Files.readAllBytes(BEnvironment.getPackageConf(second.pkg.packageName).toPath());
    pm.mPackages.clear();
    pm.getSettings().scanPackage();
    assertFalse(pm.mPackages.containsKey(first.pkg.packageName));
    assertThrows(IllegalStateException.class, () -> pm.getPackageInstallation(first.pkg.packageName, 0));
    assertTrue(pm.mPackages.containsKey(second.pkg.packageName));
    assertTrue(removed.isEmpty());
    assertArrayEquals(firstBytes, Files.readAllBytes(BEnvironment.getPackageConf(first.pkg.packageName).toPath()));
    assertArrayEquals(secondBytes, Files.readAllBytes(BEnvironment.getPackageConf(second.pkg.packageName).toPath()));
    assertTrue(new File(BEnvironment.getDataDir(first.pkg.packageName, 0), "fixture-retention.marker").isFile());
    assertEquals("unknown", query(first.pkg.packageName, 0).getString("status"));
    assertEquals(8, query(second.pkg.packageName, 0).getJSONObject("record").getInt("versionCode"));
  }

  private static byte[] encode(BPackageSettings settings) {
    Parcel parcel = Parcel.obtain();
    try { settings.writeToParcel(parcel, 0); return parcel.marshall(); }
    finally { parcel.recycle(); }
  }

  private static Path marker(String name, int user) {
    return new File(BEnvironment.getDataDir(name, user), "fixture-retention.marker").toPath();
  }

  private void assertRetained(String name, byte[] bytes) throws Exception {
    assertArrayEquals(bytes, Files.readAllBytes(BEnvironment.getPackageConf(name).toPath()));
    for (int user : new int[]{0, 1}) {
      assertArrayEquals(new byte[]{1, 4, 9}, Files.readAllBytes(marker(name, user)));
      assertEquals("unknown", query(name, user).getString("status"));
    }
    assertTrue(removed.toString(), removed.isEmpty());
  }

  /** Populate the real process tables; PID zero never sends a signal to the host. */
  private List<ProcessRecord> trackProcesses(BPackageSettings settings) {
    BProcessManagerService processes = BProcessManagerService.get();
    List<ProcessRecord> pids = ReflectionHelpers.getField(processes, "mPidsSelfLocked");
    Map<Integer, Map<String, ProcessRecord>> byUid = ReflectionHelpers.getField(processes, "mProcessMap");
    for (int user : settings.getUserIds()) {
      ProcessRecord process = new ProcessRecord(settings.pkg.applicationInfo, settings.pkg.packageName);
      process.buid = settings.getInstallation(user).virtualUid;
      process.userId = user;
      byUid.put(process.buid, Collections.singletonMap(process.processName, process));
      pids.add(process);
    }
    return pids;
  }

  @SuppressWarnings("removal")
  @Test public void transientReadFaultKeepsBothLiveUsersUntilRescanUpgradeAndExplicitRemoval() throws Exception {
    BPackageSettings last = source(FIXTURE, 5, 0, 1);
    last.setOfficialHookEnabled(false, 1);
    last.setHidden(true, 1);
    last.setStopped(false, 0);
    assertTrue(last.save());
    publish(last, 0);
    List<ProcessRecord> pids = trackProcesses(last);
    Path conf = BEnvironment.getPackageConf(FIXTURE).toPath();
    Path base = BEnvironment.getBaseApkDir(FIXTURE).toPath();
    Path split = BEnvironment.getSplitApkFile(FIXTURE, 0).toPath();
    Files.createDirectories(split.getParent());
    Files.write(base, new byte[]{7}); Files.write(split, new byte[]{8});
    byte[] before = Files.readAllBytes(conf);
    boolean[] injected = {false};
    SecurityManager previous = System.getSecurityManager();
    System.setSecurityManager(new SecurityManager() {
      @Override public void checkPermission(Permission permission) {}
      @Override public void checkRead(String file) {
        if (!conf.toString().equals(file)) return;
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
          if (frame.getClassName().equals("java.io.FileInputStream")) {
            injected[0] = true;
            throw new SecurityException("fixture package read temporarily denied");
          }
        }
      }
    });
    try { pm.getSettings().scanPackage(FIXTURE); }
    finally { System.setSecurityManager(previous); }
    assertTrue(injected[0]);
    assertSame(last, pm.getBPackageSetting(FIXTURE));
    assertTrue(pm.isInstalled(FIXTURE, 1));
    assertEquals(110001, pm.getPackageInstallation(FIXTURE, 1).virtualUid);
    assertFalse(pm.installPackage(request()).success);
    assertThrows(IllegalStateException.class, () -> pm.setOfficialHookEnabled(FIXTURE, 1, true));
    assertThrows(IllegalStateException.class, () -> pm.uninstallPackageAsUser(FIXTURE, 1));
    assertThrows(IllegalStateException.class, () -> pm.uninstallPackage(FIXTURE));
    assertThrows(IllegalStateException.class, () -> pm.clearPackage(FIXTURE, 1));
    assertRetained(FIXTURE, before);
    assertArrayEquals(new byte[]{7}, Files.readAllBytes(base));
    assertArrayEquals(new byte[]{8}, Files.readAllBytes(split));
    assertEquals(2, pids.size());
    for (int user : new int[]{0, 1}) {
      assertNotNull(BProcessManagerService.get().findProcessRecord(FIXTURE, FIXTURE, user));
    }
    pm.getSettings().scanPackage();
    assertEquals(5, query(FIXTURE, 1).getJSONObject("record").getInt("versionCode"));
    assertFalse(pm.getBPackageSetting(FIXTURE).getStopped(0));
    assertTrue(pm.getBPackageSetting(FIXTURE).getHidden(1));
    assertEquals(2, pids.size());
    assertTrue(pm.installPackage(request()).success);
    assertTrue(pids.isEmpty());
    assertEquals(17, query(FIXTURE, 1).getJSONObject("record").getInt("versionCode"));
    assertEquals(110001, persisted(FIXTURE).getInstallation(1).virtualUid);
    assertFalse(persisted(FIXTURE).getInstallation(1).officialHookEnabled);
    trackProcesses(pm.getBPackageSetting(FIXTURE));
    pm.uninstallPackageAsUser(FIXTURE, 0);
    assertEquals(1, pids.size()); assertEquals(1, pids.get(0).userId);
    assertFalse(Files.exists(marker(FIXTURE, 0))); assertTrue(Files.exists(marker(FIXTURE, 1)));
    assertEquals("not_installed", query(FIXTURE, 0).getString("status"));
    assertTrue(pm.isInstalled(FIXTURE, 1));
    pm.uninstallPackage(FIXTURE);
    assertTrue(pids.isEmpty());
    assertEquals(Arrays.asList(FIXTURE + ":0", FIXTURE + ":1"), removed);
    assertFalse(Files.exists(conf.getParent())); assertFalse(Files.exists(marker(FIXTURE, 1)));
    assertEquals("not_installed", query(FIXTURE, 1).getString("status"));
    System.out.println("SCAN_IO hot users=0,1 retained; recovered upgrade=17 removals=" + removed);
  }

  @Test public void truncatedColdSourceCannotBeOverwrittenOrAuthorizeUserCleanup() throws Exception {
    assertTrue(pm.installPackage(request()).success);
    PackageInstallRequest other = request(); other.userId = 1;
    assertTrue(pm.installPackage(other).success);
    int appId = pm.getAppId(FIXTURE);
    for (int user : new int[]{0, 1}) Files.write(marker(FIXTURE, user), new byte[]{1, 4, 9});
    Path conf = BEnvironment.getPackageConf(FIXTURE).toPath();
    byte[] original = Files.readAllBytes(conf);
    byte[] uidBytes = Files.readAllBytes(BEnvironment.getUidConf().toPath());
    byte[] truncated = Arrays.copyOf(original, original.length / 2);
    Files.write(conf, truncated);
    BPackageSettings next = source("z.query.healthy", 4, 0); publish(next, 0);
    next.pkg.mVersionCode = 9; assertTrue(next.save());
    startPm();
    pm.systemReady();
    assertNull(pm.getBPackageSetting(FIXTURE));
    assertThrows(IllegalStateException.class, () -> pm.isInstalled(FIXTURE, 0));
    assertThrows(IllegalStateException.class, () -> pm.getPackageInstallation(FIXTURE, 1));
    assertEquals(9, pm.getPackageInstallation(next.pkg.packageName, 0).versionCode);
    assertEquals(9, query(next.pkg.packageName, 0).getJSONObject("record").getInt("versionCode"));
    assertFalse(pm.installPackage(request()).success);
    assertArrayEquals(uidBytes, Files.readAllBytes(BEnvironment.getUidConf().toPath()));
    assertRetained(FIXTURE, truncated);
    BUserManagerService users = BUserManagerService.get();
    long ticket = users.getUserInfo(1).createTime;
    assertThrows(IllegalStateException.class, () -> users.deleteUser(1, ticket));
    assertTrue(users.matchesPendingUserDeletion(1, ticket));
    assertRetained(FIXTURE, truncated);
    Files.write(conf, original);
    pm.getSettings().scanPackage(FIXTURE);
    assertEquals(appId, pm.getAppId(FIXTURE));
    assertEquals(17, query(FIXTURE, 0).getJSONObject("record").getInt("versionCode"));
    assertEquals(BUserHandle.getUid(1, appId), persisted(FIXTURE).getInstallation(1).virtualUid);
    users.deleteUser(1, ticket);
    assertNull(users.getPendingUserDeletion(1));
    assertFalse(persisted(FIXTURE).userState.containsKey(1));
    assertTrue(Files.exists(marker(FIXTURE, 0)));
    assertEquals(Collections.singletonList(FIXTURE + ":1"), removed);
    System.out.println("SCAN_COLD truncated retained; next=9 recoveredAppId=" + appId + " deletionRetry=" + removed);
  }

  @Test public void malformedOrMisplacedParcelCannotReplaceTheLastGoodRegistration() throws Exception {
    BPackageSettings last = source(FIXTURE, 5, 0, 1); publish(last, 0);
    BPackageSettings other = source("z.query.different", 12, 0); publish(other, 0);
    Path conf = BEnvironment.getPackageConf(FIXTURE).toPath();
    byte[] original = Files.readAllBytes(conf);
    List<byte[]> broken = new ArrayList<>();
    broken.add(encode(other));
    BPackageSettings candidate = persisted(FIXTURE);
    candidate.pkg.applicationInfo.packageName = other.pkg.packageName; broken.add(encode(candidate));
    candidate = persisted(FIXTURE); candidate.installOption = null; broken.add(encode(candidate));
    candidate = persisted(FIXTURE); candidate.userState.get(1).virtualUid = 10001; broken.add(encode(candidate));
    Parcel invalid = Parcel.obtain();
    try {
      invalid.writeInt(0); invalid.writeInt(3); broken.add(invalid.marshall());
      invalid.setDataSize(0); invalid.setDataPosition(0);
      last.writeToParcel(invalid, 0); invalid.writeInt(42); broken.add(invalid.marshall());
      // Drop the suffix and the required V3 origin count, leaving a valid Parcel envelope.
      invalid.setDataSize(invalid.dataSize() - 8);
      broken.add(invalid.marshall());
      invalid.setDataPosition(invalid.dataSize());
      invalid.writeInt(Integer.MAX_VALUE); broken.add(invalid.marshall());
    } finally { invalid.recycle(); }
    for (byte[] bytes : broken) {
      Files.write(conf, bytes);
      pm.getSettings().scanPackage(FIXTURE);
      assertSame(last, pm.getBPackageSetting(FIXTURE));
      assertSame(other, pm.getBPackageSetting(other.pkg.packageName));
      assertEquals(12, query(other.pkg.packageName, 0).getJSONObject("record").getInt("versionCode"));
      assertRetained(FIXTURE, bytes);
      Files.write(conf, original);
      pm.getSettings().scanPackage(FIXTURE);
      last = pm.getBPackageSetting(FIXTURE);
      assertEquals(5, query(FIXTURE, 1).getJSONObject("record").getInt("versionCode"));
    }
    System.out.println("SCAN_INVALID rejected=" + broken.size() + " recoveredEach=true");
  }

  @Test public void legacyBackupWinsAndInterruptedWritesAreNeverPublished() throws Exception {
    BPackageSettings previous = source(FIXTURE, 5, 0, 1); publish(previous, 0);
    Path conf = BEnvironment.getPackageConf(FIXTURE).toPath();
    Path bak = conf.resolveSibling("package.conf.bak"), pending = conf.resolveSibling("package.conf.new");
    byte[] committed = Files.readAllBytes(conf);
    BPackageSettings candidate = persisted(FIXTURE); candidate.pkg.mVersionCode = 19;
    byte[] unfinished = encode(candidate);
    Files.move(conf, bak);
    Files.write(conf, unfinished); Files.write(pending, unfinished);
    startPm(); pm.systemReady();
    assertArrayEquals(committed, Files.readAllBytes(conf));
    assertFalse(Files.exists(bak)); assertFalse(Files.exists(pending));
    assertEquals(5, pm.getPackageInstallation(FIXTURE, 1).versionCode);
    Files.move(conf, bak);
    pm.getSettings().scanPackage(FIXTURE);
    assertArrayEquals(committed, Files.readAllBytes(conf));
    Files.write(pending, unfinished);
    pm.getSettings().scanPackage(FIXTURE);
    assertEquals(5, query(FIXTURE, 0).getJSONObject("record").getInt("versionCode"));
    assertFalse(Files.exists(pending));
    Files.write(bak, Arrays.copyOf(committed, 7));
    pm.getSettings().scanPackage(FIXTURE);
    assertRetained(FIXTURE, committed);
    assertArrayEquals(Arrays.copyOf(committed, 7), Files.readAllBytes(bak));
    Files.delete(bak); Files.delete(conf); Files.write(pending, unfinished);
    startPm(); pm.systemReady();
    assertNull(pm.getBPackageSetting(FIXTURE));
    assertFalse(pm.installPackage(request()).success);
    assertFalse(Files.exists(conf)); assertArrayEquals(unfinished, Files.readAllBytes(pending));
    assertEquals("unknown", query(FIXTURE, 1).getString("status"));
    Files.write(conf, committed);
    pm.getSettings().scanPackage(FIXTURE);
    assertFalse(Files.exists(pending));
    assertEquals(5, query(FIXTURE, 1).getJSONObject("record").getInt("versionCode"));
    assertTrue(removed.isEmpty());
    System.out.println("SCAN_ATOMIC legacyOnly+legacyOverBase+baseWithPending=5 pendingOnly=unknown badBackup=retained");
  }

  @Test public void failedReentrantScanCannotLetOuterInstallCertifyStaleFacts() throws Exception {
    BPackageSettings previous = source(FIXTURE, 5, 0, 1); publish(previous, 0);
    pm.addPackageMonitor(new PackageMonitor() {
      @Override public void onPackageInstalled(String name, int user) {
        Path conf = BEnvironment.getPackageConf(name).toPath();
        Path saved = conf.resolveSibling("temporarily-unavailable");
        try {
          Files.move(conf, saved);
          try { pm.getSettings().scanPackage(name); }
          finally { Files.move(saved, conf); }
        } catch (java.io.IOException e) { throw new AssertionError(e); }
      }
      @Override public void onPackageUninstalled(String name, boolean all, int user) {}
    });
    assertTrue(pm.installPackage(request()).success);
    assertEquals(17, persisted(FIXTURE).pkg.mVersionCode);
    assertEquals("unknown", query(FIXTURE, 0).getString("status"));
    assertEquals("unknown", query(FIXTURE, 1).getString("status"));
    assertTrue(removed.isEmpty());
    pm.getSettings().scanPackage();
    assertEquals(17, query(FIXTURE, 1).getJSONObject("record").getInt("versionCode"));
  }

  @Test public void unrelatedInstallPreservesTheColdUnreadablePackagesUidReservation() throws Exception {
    String name = "a.query.reserved";
    BPackageSettings original = source(name, 6, 0, 1);
    original.appId = 0;
    assertTrue(pm.getSettings().registerAppIdLPw(original));
    assertEquals(10001, original.appId);
    publish(original, 0);
    Path conf = BEnvironment.getPackageConf(name).toPath();
    Path saved = conf.resolveSibling("package.conf.held");
    Files.move(conf, saved);
    startPm(); pm.systemReady();
    assertThrows(IllegalStateException.class, () -> pm.getPackageInstallation(name, 0));
    assertTrue(pm.installPackage(request()).success);
    assertNotEquals(original.appId, pm.getAppId(FIXTURE));
    assertTrue(Files.exists(saved));
    Parcel ids = Parcel.obtain();
    try {
      byte[] bytes = Files.readAllBytes(BEnvironment.getUidConf().toPath());
      ids.unmarshall(bytes, 0, bytes.length); ids.setDataPosition(0);
      ids.readInt();
      Map<?, ?> reserved = ids.readHashMap(getClass().getClassLoader());
      assertEquals(original.appId - android.os.Process.FIRST_APPLICATION_UID, reserved.get(name));
    } finally { ids.recycle(); }
    Files.move(saved, conf);
    pm.getSettings().scanPackage(name);
    assertEquals(110001, pm.getPackageInstallation(name, 1).virtualUid);
    assertEquals(17, pm.getPackageInstallation(FIXTURE, 0).versionCode);
    assertTrue(removed.isEmpty());
  }

  @Test public void wrongSystemReplacementCannotStopTheRegisteredPackageOrAllocateTheOtherIdentity() throws Exception {
    String name = "sample.query.system";
    BPackageSettings last = source(name, 5, 0, 1);
    last.installOption.flags = InstallOption.FLAG_SYSTEM;
    last.pkg.baseCodePath = new File(dataDir, "old-system-base.apk").getAbsolutePath();
    assertTrue(last.save()); publish(last, 0);
    byte[] before = Files.readAllBytes(BEnvironment.getPackageConf(name).toPath());
    PackageInfo changed = new PackageInfo();
    changed.packageName = name;
    changed.applicationInfo = new ApplicationInfo(last.pkg.applicationInfo);
    changed.applicationInfo.sourceDir = fixtureApk.getAbsolutePath(); // Parses as FIXTURE, not name.
    shadowOf(application.getPackageManager()).installPackage(changed);
    List<ProcessRecord> pids = trackProcesses(last);
    try {
      pm.getSettings().scanPackage(name);
      assertSame(last, pm.getBPackageSetting(name));
      assertNull(pm.getBPackageSetting(FIXTURE));
      assertRetained(name, before);
      assertEquals(2, pids.size());
      assertFalse(BEnvironment.getUidConf().exists());
    } finally {
      pids.clear();
      ReflectionHelpers.<Map<?, ?>>getField(BProcessManagerService.get(), "mProcessMap").clear();
    }
  }

  @Test public void secondaryFactRejectionDoesNotQuarantineAnOtherwiseValidRegistration() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0); publish(settings, 0);
    settings.pkg.setSignatures(new Signature[0]);
    assertTrue(settings.save());
    startPm(); pm.systemReady();
    assertTrue(pm.isInstalled(FIXTURE, 0));
    assertEquals("unknown", query(FIXTURE, 0).getString("status"));
    assertTrue(removed.isEmpty());
    assertTrue(pm.installPackage(request()).success);
    assertEquals(17, query(FIXTURE, 0).getJSONObject("record").getInt("versionCode"));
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
  @Test public void hookRenameFailureCannotPublishAnUnpersistedFlag() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0); publish(settings, 0);
    byte[] before = Files.readAllBytes(BEnvironment.getPackageConf(FIXTURE).toPath());
    try (RenameFault fault = new RenameFault(BEnvironment.getPackageConf(FIXTURE).toPath())) {
      assertThrows(IllegalStateException.class, () -> pm.setOfficialHookEnabled(FIXTURE, 0, false));
      assertTrue("the actual rename boundary must be exercised", fault.swapped);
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

  @Test public void postReplacementHookSyncFailureDoesNotReportRollbackOrPublishSuccess() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0, 1);
    publish(settings, 0);
    for (boolean enabled : new boolean[] {false, true}) {
      assertDirectorySyncFailure(row -> row.getInstallation(0).officialHookEnabled == enabled,
          () -> pm.setOfficialHookEnabled(FIXTURE, 0, enabled));
      assertEquals(enabled, persisted(FIXTURE).getInstallation(0).officialHookEnabled);
      assertEquals(enabled, pm.getPackageInstallation(FIXTURE, 0).officialHookEnabled);
      assertEquals("unknown", query(FIXTURE, 0).getString("status"));
      assertTrue(pm.getPackageInstallation(FIXTURE, 1).officialHookEnabled);
      assertTrue(query(FIXTURE, 1).getJSONObject("record").getBoolean("officialHookEnabled"));
      pm.getSettings().scanPackage(FIXTURE);
      assertEquals(enabled, query(FIXTURE, 0).getJSONObject("record").getBoolean("officialHookEnabled"));
    }
  }

  @Test public void postReplacementDurabilityFailureKeepsNewRawStateAndRetainsPendingCredential() throws Exception {
    BPackageSettings settings = source(FIXTURE, 5, 0, 1); publish(settings, 0);
    long generation = BUserManagerService.get().getUserInfo(0).createTime;
    assertDirectorySyncFailure(row -> !row.userState.containsKey(0),
        () -> BUserManagerService.get().deleteUser(0, generation));
    assertFalse(persisted(FIXTURE).userState.containsKey(0));
    assertFalse(pm.hasUserPackages(0));
    assertEquals(generation, BUserManagerService.get().getPendingUserDeletion(0).createTime);
    assertThrows(IllegalStateException.class, () -> BUserManagerService.get().createUser(0));
    BUserManagerService.get().deleteUser(0, generation);
    assertNull(BUserManagerService.get().getPendingUserDeletion(0));
    assertTrue(persisted(FIXTURE).userState.containsKey(1));
  }

  @SuppressWarnings("removal")
  private void assertDirectorySyncFailure(Predicate<BPackageSettings> replaced,
      org.junit.function.ThrowingRunnable action) {
    String parent = BEnvironment.getPackageConf(FIXTURE).getParent();
    boolean[] injected = {false};
    SecurityManager previous = System.getSecurityManager();
    System.setSecurityManager(new SecurityManager() {
      @Override public void checkPermission(Permission p) {}
      @Override public void checkRead(String file) {
        if (parent.equals(file) && !injected[0]) {
          boolean replacementReachedPath;
          try { replacementReachedPath = replaced.test(persisted(FIXTURE)); }
          catch (Exception e) { throw new AssertionError(e); }
          if (replacementReachedPath) { injected[0] = true; throw new SecurityException("fixture directory durability unconfirmed"); }
        }
      }
    });
    try { assertThrows(IllegalStateException.class, action); }
    finally { System.setSecurityManager(previous); }
    assertTrue(injected[0]);
  }

  /** Makes the real OS rename fail against a non-empty directory. */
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
