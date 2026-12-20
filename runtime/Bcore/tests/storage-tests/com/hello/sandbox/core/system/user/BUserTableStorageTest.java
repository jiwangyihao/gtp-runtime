package com.hello.sandbox.core.system.user;

import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

import android.os.IBinder;
import android.os.Parcel;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.pm.BPackageManagerService;
import com.hello.sandbox.fake.frameworks.BlackManager;
import com.hello.sandbox.fake.frameworks.BUserManager;
import com.hello.sandbox.utils.FileUtils;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.*;
import org.robolectric.shadow.api.Shadow;

/** Real user service, file I/O and SDK-generated AIDL; package cleanup is an explicit double. */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 34, shadows = BUserTableStorageTest.WriteFault.class)
public class BUserTableStorageTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();
  private BUserManagerService users;
  private BPackageManagerService backend;
  private File file;

  @Before public void setUp() throws Exception {
    BEnvironment.root = temporary.newFolder("storage");
    file = new File(BEnvironment.root, "user.conf");
    BEnvironment.userInfo = file;
    backend = BPackageManagerService.get();
    backend.reset();
    WriteFault.reset();
    users = BUserManagerService.get();
    users.systemReady();
    BlackManager.service = users;
  }

  @After public void clearFault() { WriteFault.reset(); }

  @Test public void createRestartAndDefensiveSnapshotsPreserveTheCommittedGeneration() throws Exception {
    BUserInfo created = users.createUser(41);
    long generation = created.createTime;
    assertTrue(generation > 0);
    created.createTime = 9999;
    users.getUserInfo(41).id = 99;
    users.getAllUsers().get(0).createTime = 9998;
    assertEquals(generation, users.getUserInfo(41).createTime);
    users.systemReady();
    assertEquals(generation, users.getUsers().get(0).createTime);
    assertNull(users.getPendingUserDeletion(41));
  }

  @Test public void legacyZeroStaysReadOnlyUntilMigrationSuccessfullyCommits() throws Exception {
    BUserInfo legacy = new BUserInfo();
    legacy.id = 41; legacy.status = BUserStatus.ENABLE; legacy.name = "旧记录";
    Parcel parcel = Parcel.obtain();
    try {
      parcel.writeTypedList(Collections.singletonList(legacy));
      FileUtils.writeParcelToFile(parcel, file);
    } finally { parcel.recycle(); }
    users.systemReady();
    byte[] original = Files.readAllBytes(file.toPath());
    WriteFault.failure = true;
    assertEquals(0, users.getUserInfo(41).createTime);
    assertEquals(0, users.getUsers().get(0).createTime);
    assertThrows(IllegalArgumentException.class, () -> users.deleteUser(41, 0));
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, 1));
    assertThrows(IllegalStateException.class, () -> users.createUser(41));
    assertArrayEquals(original, Files.readAllBytes(file.toPath()));
    assertEquals(0, users.getUserInfo(41).createTime);
    assertEquals(0, backend.cleanups);
    WriteFault.reset();
    BUserInfo migrated = users.createUser(41);
    assertTrue(migrated.createTime > 0);
    assertEquals("旧记录", migrated.name);
    users.systemReady();
    assertEquals(migrated.createTime, users.getUserInfo(41).createTime);
    users.deleteUser(41, migrated.createTime);
    assertFalse(users.exists(41));
  }

  @Test public void initialWriteSyncAndAtomicMoveFailuresPreserveOldDiskAndMemory() throws Exception {
    long generation = seed();
    byte[] original = Files.readAllBytes(file.toPath());
    for (int fault = 0; fault < 3; fault++) {
      WriteFault.reset();
      if (fault == 0) WriteFault.failure = true;
      if (fault == 1) WriteFault.closeBeforeSync = true;
      if (fault == 2) {
        Path blocked = temporary.newFolder("blocked").toPath();
        Files.write(blocked.resolve("block"), new byte[] {1});
        BEnvironment.userInfo = new File(file.getPath()) {
          @Override public Path toPath() { return blocked; }
        };
      }
      assertThrows(IllegalStateException.class, () -> users.createUser(43));
      assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
      assertArrayEquals(original, Files.readAllBytes(file.toPath()));
      assertEquals(generation, users.getUserInfo(41).createTime);
      assertFalse(users.exists(43));
      assertNull(users.getPendingUserDeletion(41));
      assertEquals(0, backend.cleanups);
      assertTrue(marker().exists());
      assertFalse(new File(file + ".new").exists());
      BEnvironment.userInfo = file;
    }
  }

  @Test public void completionWriteFailureRetainsTheCommittedReceiptAndBlocksReuse() throws Exception {
    long generation = seed();
    WriteFault.writes = 0; WriteFault.failure = true; WriteFault.failOnWrite = 2;
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
    assertFalse(users.exists(41));
    assertFalse(marker().exists());
    assertEquals(generation, users.getPendingUserDeletion(41).createTime);
    assertEquals(1, backend.cleanups);
    WriteFault.reset();
    users.systemReady();
    assertThrows(IllegalStateException.class, () -> users.createUser(41));
    users.deleteUser(41, generation);
    assertNull(users.getPendingUserDeletion(41));
    assertTrue(users.createUser(41).createTime > generation);
  }

  @Test public void completionAtomicMoveFailureDoesNotReportTheFirstCommitAsRolledBack() throws Exception {
    long generation = seed();
    Path blocked = temporary.newFolder("completion").toPath();
    Files.write(blocked.resolve("block"), new byte[] {1});
    BEnvironment.userInfo = new File(file.getPath()) {
      int commits;
      @Override public Path toPath() { return ++commits == 2 ? blocked : file.toPath(); }
    };
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
    BEnvironment.userInfo = file;
    assertFalse(users.exists(41));
    assertFalse(marker().exists());
    users.systemReady();
    assertEquals(generation, users.getPendingUserDeletion(41).createTime);
    users.deleteUser(41, generation);
    assertNull(users.getPendingUserDeletion(41));
  }

  @Test public void cleanupFailureRestartAndOldFacadeTicketRespectTheSameReceipt() throws Exception {
    long generation = seed();
    backend.onCleanup = () -> { throw new IllegalStateException("backend cleanup failed"); };
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
    assertTrue(marker().exists());
    assertTrue(users.matchesPendingUserDeletion(41, generation));
    users.getPendingUserDeletion(41).createTime = Long.MAX_VALUE;
    users.systemReady();
    assertEquals(generation, users.getPendingUserDeletion(41).createTime);
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation + 1));
    assertThrows(IllegalStateException.class, () -> users.createUser(41));
    backend.onCleanup = null;
    users.deleteUser(41, generation);
    long fresh = users.createUser(41).createTime;
    Files.createDirectories(marker().getParentFile().toPath());
    Files.write(marker().toPath(), new byte[] {4, 5, 6});
    assertThrows(IllegalStateException.class, () -> BUserManager.get().deleteUser(41, generation));
    assertEquals(fresh, users.getUserInfo(41).createTime);
    assertArrayEquals(new byte[] {4, 5, 6}, Files.readAllBytes(marker().toPath()));
  }

  @Test public void unownedMissingIdsAndSpecialIdsNeverGrantCleanupAuthority() throws Exception {
    long generation = users.createUser(43).createTime;
    byte[] original = Files.readAllBytes(file.toPath());
    backend.residues.add(41);
    Files.createDirectories(marker().getParentFile().toPath());
    Files.write(marker().toPath(), new byte[] {7});
    users.deleteUser(41, generation);
    assertEquals(0, backend.cleanups);
    assertTrue(marker().exists());
    assertTrue(backend.residues.contains(41));
    for (int id : new int[] {-1, -2, -4}) {
      assertThrows(IllegalArgumentException.class, () -> users.deleteUser(id, generation));
    }
    for (long invalid : new long[] {0, -1, Long.MIN_VALUE}) {
      assertThrows(IllegalArgumentException.class, () -> users.deleteUser(43, invalid));
    }
    assertArrayEquals(original, Files.readAllBytes(file.toPath()));
    assertThrows(IllegalStateException.class, () -> users.createUser(41));
  }

  @Test public void truncatedOrInvalidEnvelopeNeverFallsBackToLegacyOrForgetsTheReceipt() throws Exception {
    long generation = seed();
    backend.onCleanup = () -> { throw new IllegalStateException("stop"); };
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
    byte[] good = Files.readAllBytes(file.toPath());
    Parcel original = Parcel.obtain();
    try {
      original.unmarshall(good, 0, good.length);
      for (int prefix : new int[] {0, 4, 8, 16, 20, 24, original.dataSize() - 4}) {
        Parcel shorter = Parcel.obtain();
        try { shorter.appendFrom(original, 0, prefix); Files.write(file.toPath(), shorter.marshall()); }
        finally { shorter.recycle(); }
        assertThrows(IllegalStateException.class, users::systemReady);
        assertFalse(users.matchesPendingUserDeletion(41, generation));
        assertThrows(IllegalStateException.class, () -> users.getPendingUserDeletion(41));
      }
      original.setDataPosition(original.dataSize() - 4);
      original.writeInt(-1);
      Files.write(file.toPath(), original.marshall());
      assertThrows(IllegalStateException.class, users::systemReady);
      assertFalse(users.matchesPendingUserDeletion(41, generation));
      assertThrows(IllegalStateException.class, () -> users.getPendingUserDeletion(41));
    } finally { original.recycle(); }
    Files.write(file.toPath(), good);
    users.systemReady();
    backend.onCleanup = null;
    users.deleteUser(41, generation);
    assertTrue(users.createUser(41).createTime > generation);
  }

  @Test public void actualGeneratedBinderKeepsNumbersAndRejectsTheLegacySingleArgumentFrame() throws Exception {
    Parcel created = transaction(3, data -> data.writeInt(41));
    long generation;
    try { generation = created.readTypedObject(BUserInfo.CREATOR).createTime; }
    finally { created.recycle(); }
    Parcel info = transaction(1, data -> data.writeInt(41));
    try { assertEquals(generation, info.readTypedObject(BUserInfo.CREATOR).createTime); }
    finally { info.recycle(); }
    Parcel exists = transaction(2, data -> data.writeInt(41));
    try { assertTrue(exists.readBoolean()); } finally { exists.recycle(); }
    Parcel list = transaction(4, data -> {});
    try { assertEquals(41, list.createTypedArrayList(BUserInfo.CREATOR).get(0).id); }
    finally { list.recycle(); }
    byte[] original = Files.readAllBytes(file.toPath());
    assertThrows(RuntimeException.class, () -> transaction(5, data -> data.writeInt(41)));
    assertArrayEquals(original, Files.readAllBytes(file.toPath()));
    assertEquals(0, backend.cleanups);
    Parcel deleted = transaction(5, data -> { data.writeInt(41); data.writeLong(generation); });
    deleted.recycle();
    Parcel receipt = transaction(6, data -> data.writeInt(41));
    try { assertNull(receipt.readTypedObject(BUserInfo.CREATOR)); } finally { receipt.recycle(); }
    assertFalse(users.exists(41));
  }

  @Test public void delayedOldCleanupTicketCannotCrossRecreation() throws Exception {
    long generation = seed();
    backend.onCleanup = () -> { throw new IllegalStateException("stop"); };
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
    backend.onCleanup = null;
    ExecutorService executor = Executors.newSingleThreadExecutor();
    CountDownLatch submitted = new CountDownLatch(1);
    Future<?> delayed;
    long fresh;
    try {
      synchronized (backend.getInstallLock()) {
        delayed = executor.submit(() -> { submitted.countDown(); users.deleteUser(41, generation); return null; });
        assertTrue(submitted.await(3, TimeUnit.SECONDS));
        users.deleteUser(41, generation);
        fresh = users.createUser(41).createTime;
      }
      assertTrue(assertThrows(ExecutionException.class, () -> delayed.get(3, TimeUnit.SECONDS))
          .getCause() instanceof IllegalStateException);
      assertEquals(fresh, users.getUserInfo(41).createTime);
    } finally { executor.shutdownNow(); assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS)); }
  }

  @Test public void sameThreadCleanupCannotFinalizeOrRecreateTheOuterDeletion() throws Exception {
    long generation = seed();
    boolean[] entered = {false};
    backend.onCleanup = () -> {
      if (entered[0]) return;
      entered[0] = true;
      assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
      assertThrows(IllegalStateException.class, () -> users.createUser(41));
      assertThrows(IllegalStateException.class, users::systemReady);
      assertTrue(users.matchesPendingUserDeletion(41, generation));
    };
    users.deleteUser(41, generation);
    assertEquals(1, backend.cleanups);
    assertNull(users.getPendingUserDeletion(41));
    assertFalse(marker().exists());
    assertTrue(users.createUser(41).createTime > generation);
  }

  @Test public void validModernPrimaryWinsOverLegacyCorruptAndOlderModernBackups() throws Exception {
    long generation = seed();
    byte[] active = Files.readAllBytes(file.toPath());
    BUserInfo legacy = users.getUserInfo(41);
    legacy.createTime = 0;
    Parcel old = Parcel.obtain();
    byte[] legacyBytes;
    try { old.writeTypedList(Collections.singletonList(legacy)); legacyBytes = old.marshall(); }
    finally { old.recycle(); }
    backend.onCleanup = () -> { throw new IllegalStateException("stop"); };
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
    byte[] committed = Files.readAllBytes(file.toPath());
    for (byte[] backup : new byte[][] {legacyBytes, new byte[] {1, 2, 3}, active}) {
      Files.write(new File(file + ".bak").toPath(), backup);
      users.systemReady();
      assertArrayEquals(committed, Files.readAllBytes(file.toPath()));
      assertTrue(users.matchesPendingUserDeletion(41, generation));
      assertFalse(users.exists(41));
      assertFalse(new File(file + ".bak").exists());
    }
    backend.onCleanup = null;
    users.deleteUser(41, generation);
  }

  @Test public void corruptRecordsCannotBeReplacedByAnEmptyBackup() throws Exception {
    BUserInfo user = new BUserInfo();
    user.id = 41;
    user.status = BUserStatus.ENABLE;
    Path backup = new File(file + ".bak").toPath();
    Parcel parcel = Parcel.obtain();
    byte[] corrupt, empty;
    try {
      parcel.writeTypedList(Collections.<BUserInfo>emptyList());
      empty = parcel.marshall();
      parcel.setDataPosition(0);
      parcel.writeTypedList(Arrays.asList(user, user));
      corrupt = parcel.marshall();
    } finally { parcel.recycle(); }
    Files.write(file.toPath(), corrupt);
    assertThrows(IllegalStateException.class, users::systemReady);
    assertArrayEquals(corrupt, Files.readAllBytes(file.toPath()));
    Files.write(backup, empty);
    assertThrows(IllegalStateException.class, users::systemReady);
    assertThrows(IllegalStateException.class, users::getUsers);
    assertThrows(IllegalStateException.class, () -> users.createUser(43));
    assertArrayEquals(corrupt, Files.readAllBytes(file.toPath()));
    assertArrayEquals(empty, Files.readAllBytes(backup));
    Files.delete(file.toPath());
    users.systemReady();
    assertTrue(users.getAllUsers().isEmpty());
    assertArrayEquals(empty, Files.readAllBytes(file.toPath()));
  }

  @Test public void backupWithOnlyADeletionReceiptStillRecoversACorruptPrimary() throws Exception {
    long generation = seed();
    backend.onCleanup = () -> { throw new IllegalStateException("stop"); };
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
    byte[] committed = Files.readAllBytes(file.toPath());
    Files.move(file.toPath(), new File(file + ".bak").toPath());
    Files.write(file.toPath(), new byte[] {1, 2, 3});
    users.systemReady();
    assertTrue(users.matchesPendingUserDeletion(41, generation));
    assertThrows(IllegalStateException.class, () -> users.createUser(41));
    assertArrayEquals(committed, Files.readAllBytes(file.toPath()));
  }

  @Test public void legacyAtomicFileBackupIsValidatedBeforeLegitimateRecovery() throws Exception {
    BUserInfo legacy = new BUserInfo();
    legacy.id = 41; legacy.status = BUserStatus.ENABLE; legacy.name = "backup";
    Parcel parcel = Parcel.obtain();
    byte[] bytes;
    try { parcel.writeTypedList(Collections.singletonList(legacy)); bytes = parcel.marshall(); }
    finally { parcel.recycle(); }
    Files.write(new File(file + ".bak").toPath(), bytes);
    Files.write(file.toPath(), new byte[] {1, 2, 3});
    users.systemReady();
    assertEquals("backup", users.getUserInfo(41).name);
    assertEquals(0, users.getUserInfo(41).createTime);
    assertArrayEquals(bytes, Files.readAllBytes(file.toPath()));
    assertTrue(users.createUser(41).createTime > 0);
  }

  @Test public void confirmedGenerationCannotBeRewoundByAnOlderPrimary() throws Exception {
    long old = seed();
    byte[] previous = Files.readAllBytes(file.toPath());
    users.deleteUser(41, old);
    long current = users.createUser(41).createTime;
    byte[] confirmed = Files.readAllBytes(file.toPath());
    Files.write(file.toPath(), previous);
    assertThrows(IllegalStateException.class, users::systemReady);
    assertThrows(IllegalStateException.class, () -> users.createUser(43));
    Files.write(file.toPath(), confirmed);
    users.systemReady();
    assertEquals(current, users.getUserInfo(41).createTime);
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, old));
  }

  @Test public void postReplacementDirectorySyncFailureNeverPretendsToRollBackEitherPhase()
      throws Exception {
    for (int failedSync : new int[] {2, 4}) {
      long generation = seed();
      int cleanupsBefore = backend.cleanups;
      Path missing = new File(BEnvironment.root, "missing-sync-directory").toPath();
      File directory = new File(file.getParent()) {
        int calls;
        @Override public Path toPath() { return ++calls == failedSync ? missing : super.toPath(); }
      };
      BEnvironment.userInfo = new File(file.getPath()) {
        @Override public File getParentFile() { return directory; }
      };
      IllegalStateException error = assertThrows(IllegalStateException.class,
          () -> users.deleteUser(41, generation));
      assertTrue(error.getMessage(), error.getMessage().contains("replaced"));
      assertFalse(users.matchesPendingUserDeletion(41, generation));
      assertThrows(IllegalStateException.class, () -> users.getUserInfo(41));
      assertThrows(IllegalStateException.class, () -> users.createUser(41));
      assertEquals(cleanupsBefore + (failedSync == 2 ? 0 : 1), backend.cleanups);
      BEnvironment.userInfo = file;
      users.systemReady();
      assertFalse(users.exists(41));
      assertEquals(failedSync == 2, users.getPendingUserDeletion(41) != null);
      users.deleteUser(41, generation);
      assertFalse(marker().exists());
      assertNull(users.getPendingUserDeletion(41));
      assertTrue(users.createUser(41).createTime > generation);
    }
  }

  @Test public void repeatedOperationsDoNotRewriteOrCleanAnotherIncarnation() throws Exception {
    long generation = seed();
    byte[] original = Files.readAllBytes(file.toPath());
    WriteFault.failure = true;
    assertEquals(generation, users.createUser(41).createTime);
    assertArrayEquals(original, Files.readAllBytes(file.toPath()));
    WriteFault.reset();
    users.deleteUser(41, generation);
    byte[] deleted = Files.readAllBytes(file.toPath());
    WriteFault.failure = true;
    users.deleteUser(41, generation);
    assertArrayEquals(deleted, Files.readAllBytes(file.toPath()));
    assertEquals(1, backend.cleanups);
    assertThrows(IllegalStateException.class, () -> users.createUser(41));
    assertNull(users.getUserInfo(41));
  }

  @Test public void concurrentReadersNeverObserveAnUncommittedFailedCandidate() throws Exception {
    seed();
    byte[] original = Files.readAllBytes(file.toPath());
    CountDownLatch writing = new CountDownLatch(1), release = new CountDownLatch(1), reading = new CountDownLatch(4);
    ExecutorService pool = Executors.newFixedThreadPool(5);
    WriteFault.failure = true;
    WriteFault.afterWrite = () -> { writing.countDown(); await(release); };
    Future<?> writer = pool.submit(() -> { users.createUser(43); return null; });
    try {
      await(writing);
      Future<Boolean> exists = pool.submit(() -> { reading.countDown(); return users.exists(43); });
      Future<BUserInfo> info = pool.submit(() -> { reading.countDown(); return users.getUserInfo(43); });
      Future<List<BUserInfo>> all = pool.submit(() -> { reading.countDown(); return users.getAllUsers(); });
      Future<List<BUserInfo>> listed = pool.submit(() -> { reading.countDown(); return users.getUsers(); });
      await(reading);
      assertArrayEquals(original, Files.readAllBytes(file.toPath()));
      release.countDown();
      assertTrue(assertThrows(ExecutionException.class, () -> writer.get(3, TimeUnit.SECONDS))
          .getCause() instanceof IllegalStateException);
      assertFalse(exists.get(3, TimeUnit.SECONDS));
      assertNull(info.get(3, TimeUnit.SECONDS));
      assertEquals(41, all.get(3, TimeUnit.SECONDS).get(0).id);
      assertEquals(41, listed.get(3, TimeUnit.SECONDS).get(0).id);
      assertEquals(0, backend.cleanups);
      assertTrue(marker().exists());
    } finally {
      release.countDown(); pool.shutdownNow(); assertTrue(pool.awaitTermination(3, TimeUnit.SECONDS));
    }
  }

  @Test public void legacyTypedListFieldsRemainIntactAcrossTheNextVersionedTransaction() throws Exception {
    BUserInfo legacy = new BUserInfo();
    legacy.id = 41; legacy.name = "既存の空間 / 原有空间";
    legacy.status = BUserStatus.DISABLE; legacy.createTime = 1234567890123L;
    Parcel parcel = Parcel.obtain();
    try { parcel.writeTypedList(Collections.singletonList(legacy)); FileUtils.writeParcelToFile(parcel, file); }
    finally { parcel.recycle(); }
    users.systemReady();
    users.createUser(43);
    users.systemReady();
    BUserInfo restored = users.getUserInfo(41);
    assertEquals(legacy.name, restored.name);
    assertEquals(legacy.createTime, restored.createTime);
    assertEquals(BUserStatus.DISABLE, restored.status);
    assertTrue(users.getUserInfo(43).createTime > legacy.createTime);
  }

  @Test public void migratingOneLegacyUserPreservesEveryOtherIdentityById() throws Exception {
    BUserInfo active = legacyUser(42, "既存の空間", BUserStatus.ENABLE, 4294967311L);
    BUserInfo target = legacyUser(5, "保留名称 𠮷", BUserStatus.DISABLE, 0);
    BUserInfo pending = legacyUser(0, null, null, 0);
    BUserInfo peer = legacyUser(17, "", BUserStatus.DISABLE, active.createTime);
    Parcel parcel = Parcel.obtain();
    try {
      parcel.writeTypedList(Arrays.asList(active, target, pending, peer));
      FileUtils.writeParcelToFile(parcel, file);
    } finally { parcel.recycle(); }
    byte[] original = Files.readAllBytes(file.toPath());
    users.systemReady();
    assertIdentities(active, target, pending, peer);
    assertArrayEquals(original, Files.readAllBytes(file.toPath()));
    long generation = users.createUser(target.id).createTime;
    assertTrue(generation > active.createTime);
    target.createTime = generation;
    assertIdentities(active, target, pending, peer);
    users.systemReady();
    assertIdentities(active, target, pending, peer);
    assertEquals(generation, users.createUser(target.id).createTime);
  }

  private static BUserInfo legacyUser(int id, String name, BUserStatus status, long generation) {
    BUserInfo user = new BUserInfo();
    user.id = id;
    user.name = name;
    user.status = status;
    user.createTime = generation;
    return user;
  }

  private void assertIdentities(BUserInfo... expected) {
    assertEquals(expected.length, users.getAllUsers().size());
    for (BUserInfo original : expected) {
      BUserInfo actual = users.getUserInfo(original.id);
      assertNotNull(actual);
      assertEquals(original.id, actual.id);
      assertEquals(original.name, actual.name);
      assertEquals(original.status, actual.status);
      assertEquals(original.createTime, actual.createTime);
    }
  }

  @Test public void missingOrNegativeLegacyGenerationCannotBecomeANewIdentity() throws Exception {
    BUserInfo first = legacyUser(41, "原有空间", BUserStatus.ENABLE, 1234);
    // The name alone makes this entry longer than the minimum even without its final long.
    BUserInfo last = legacyUser(3, "末条记录不能静默重建", BUserStatus.DISABLE, 5678);
    for (int cut : new int[] {Long.BYTES, 0}) {
      Parcel parcel = Parcel.obtain(), input = Parcel.obtain();
      try {
        if (cut == 0) last.createTime = -7;
        parcel.writeTypedList(Arrays.asList(first, last));
        input.appendFrom(parcel, 0, parcel.dataSize() - cut);
        FileUtils.writeParcelToFile(input, file);
      } finally { input.recycle(); parcel.recycle(); }
      byte[] original = Files.readAllBytes(file.toPath());
      assertThrows(IllegalStateException.class, users::systemReady);
      assertThrows(IllegalStateException.class, users::getAllUsers);
      assertThrows(IllegalStateException.class, () -> users.createUser(last.id));
      assertArrayEquals(original, Files.readAllBytes(file.toPath()));
    }
  }

  @Test public void directoryCleanupErrorsKeepAuthorityUntilBothOwnedDirectoriesAreGone() throws Exception {
    for (boolean external : new boolean[] {false, true}) {
      long generation = seed();
      File externalSave = new File(BEnvironment.getExternalUserDir(41), "save");
      Files.createDirectories(externalSave.getParentFile().toPath());
      Files.write(externalSave.toPath(), new byte[] {7, 8});
      WriteFault.deniedDirectory = external ? BEnvironment.getExternalUserDir(41) : BEnvironment.getUserDir(41);
      assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
      assertEquals(generation, users.getPendingUserDeletion(41).createTime);
      assertTrue(external ? externalSave.exists() : marker().exists());
      assertThrows(IllegalStateException.class, () -> users.createUser(41));
      users.systemReady();
      assertEquals(generation, users.getPendingUserDeletion(41).createTime);
      WriteFault.deniedDirectory = null;
      users.deleteUser(41, generation);
      assertFalse(marker().exists()); assertFalse(externalSave.exists());
      assertNull(users.getPendingUserDeletion(41));
      assertTrue(users.createUser(41).createTime > generation);
    }
  }

  @Test @LooperMode(LooperMode.Mode.LEGACY)
  public void creationCounterSurvivesVirtualClockRollbackAndReload() throws Exception {
    org.robolectric.shadows.ShadowSystemClock.setNanoTime(10_000_000_000L);
    long clock = org.robolectric.shadows.ShadowSystemClock.nanoTime();
    long generation = seed();
    users.deleteUser(41, generation);
    org.robolectric.shadows.ShadowSystemClock.setNanoTime(1_000_000L);
    assertTrue(org.robolectric.shadows.ShadowSystemClock.nanoTime() < clock);
    users.systemReady();
    long fresh = users.createUser(41).createTime;
    assertTrue(fresh > generation);
    assertThrows(IllegalStateException.class, () -> users.deleteUser(41, generation));
    assertEquals(fresh, users.getUserInfo(41).createTime);
  }

  private static void await(CountDownLatch latch) {
    try { assertTrue(latch.await(3, TimeUnit.SECONDS)); }
    catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
  }

  private long seed() throws Exception {
    long generation = users.createUser(41).createTime;
    Files.createDirectories(marker().getParentFile().toPath());
    Files.write(marker().toPath(), new byte[] {1, 2, 3});
    return generation;
  }
  private File marker() { return new File(BEnvironment.getUserDir(41), "save"); }
  private Parcel transaction(int code, java.util.function.Consumer<Parcel> arguments) throws Exception {
    Parcel data = Parcel.obtain(), reply = Parcel.obtain();
    try {
      data.writeInterfaceToken("com.hello.sandbox.core.system.user.IBUserManagerService");
      arguments.accept(data);
      assertTrue(users.asBinder().transact(code, data, reply, 0));
      reply.readException();
      return reply;
    } catch (Exception e) { reply.recycle(); throw e; }
    finally { data.recycle(); }
  }

  @Implements(value = FileUtils.class, isInAndroidSdk = false)
  public static class WriteFault {
    static boolean failure, closeBeforeSync;
    static int writes, failOnWrite;
    static Runnable afterWrite;
    static File deniedDirectory;
    static void reset() { failure = false; closeBeforeSync = false; writes = 0; failOnWrite = 0; afterWrite = null; deniedDirectory = null; }
    @Implementation protected static int deleteDir(File directory) {
      if (directory.equals(deniedDirectory)) return 0;
      return Shadow.directlyOn(FileUtils.class, "deleteDir", from(File.class, directory));
    }
    @Implementation protected static void writeParcelToOutput(Parcel parcel, FileOutputStream output)
        throws IOException {
      Shadow.directlyOn(FileUtils.class, "writeParcelToOutput", from(Parcel.class, parcel), from(FileOutputStream.class, output));
      writes++;
      if (afterWrite != null) afterWrite.run();
      if (closeBeforeSync) output.close();
      if (failure && (failOnWrite == 0 || writes == failOnWrite)) throw new IOException("injected write failure");
    }
  }
}
