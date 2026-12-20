package com.hello.sandbox.core.system.user;

import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.ISystemService;
import com.hello.sandbox.core.system.pm.BPackageManagerService;
import com.hello.sandbox.utils.FileUtils;

/** Created by Milk on 4/22/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class BUserManagerService extends IBUserManagerService.Stub implements ISystemService {
  private static final int FILE_MAGIC = 0x47545055;
  private static final int FILE_VERSION = 1;
  private static final int FILE_END = 0x55505447;
  private static final BUserManagerService sService = new BUserManagerService();
  private HashMap<Integer, BUserInfo> mUsers = new HashMap<>();
  private HashMap<Integer, Long> mPendingDeletions = new HashMap<>();
  private enum TableState { UNINITIALIZED, READY, RECOVERY_REQUIRED }
  private long mLastGeneration;
  private String mStorePath;
  private TableState mTableState = TableState.UNINITIALIZED;
  private final HashSet<Integer> mActiveDeletions = new HashSet<>();
  private final Object mUserLock = new Object();

  public static BUserManagerService get() {
    return sService;
  }

  @Override
  public void systemReady() {
    synchronized (BPackageManagerService.get().getInstallLock()) {
      scanUserL();
    }
  }

  /** Java-only boot step. The PM must finish loading the package registry before cleanup. */
  public void retryPendingDeletions() {
    if (!Thread.holdsLock(BPackageManagerService.get().getInstallLock())) {
      throw new IllegalStateException("User recovery requires the install lock");
    }
    final Map<Integer, Long> pending;
    synchronized (mUserLock) {
      requireReadyLocked();
      if (mPendingDeletions.isEmpty()) return;
      // Commits replace the map, so callbacks and completed deletions cannot change this snapshot.
      pending = mPendingDeletions;
    }
    for (Map.Entry<Integer, Long> receipt : pending.entrySet()) {
      try {
        deleteUser(receipt.getKey(), receipt.getValue());
      } catch (RemoteException | RuntimeException failure) {
        // A failed cleanup is local to this receipt. An unconfirmed table replacement is not.
        synchronized (mUserLock) {
          if (mTableState != TableState.READY) {
            throw new IllegalStateException("Cannot confirm user table during recovery", failure);
          }
        }
        Log.w("BUserManagerService", "User deletion deferred: " + receipt.getKey(), failure);
      }
    }
  }

  @Override
  public BUserInfo getUserInfo(int userId) {
    synchronized (mUserLock) {
      requireReadableLocked();
      return copyUserInfo(mUsers.get(userId));
    }
  }

  @Override
  public BUserInfo getPendingUserDeletion(int userId) {
    synchronized (mUserLock) {
      requireReadableLocked();
      Long generation = mPendingDeletions.get(userId);
      if (generation == null) return null;
      BUserInfo receipt = new BUserInfo();
      receipt.id = userId;
      receipt.createTime = generation;
      receipt.status = BUserStatus.DISABLE;
      return receipt;
    }
  }

  @Override
  public boolean exists(int userId) {
    synchronized (mUserLock) {
      requireReadableLocked();
      return mUsers.containsKey(userId);
    }
  }

  @Override
  public BUserInfo createUser(int userId) throws RemoteException {
    BPackageManagerService packages = BPackageManagerService.get();
    synchronized (packages.getInstallLock()) {
      final BUserInfo existing;
      synchronized (mUserLock) {
        requireReadyLocked();
        if (mActiveDeletions.contains(userId)) throw new IllegalStateException("User deletion is in progress");
        existing = mUsers.get(userId);
        if (existing != null && existing.createTime > 0) return copyUserInfo(existing);
        if (mPendingDeletions.containsKey(userId)) {
          throw new IllegalStateException("Virtual user deletion is incomplete: " + userId);
        }
      }
      // Only this mutating transaction can migrate a legacy zero generation. Cold reads never do.
      if (existing == null && (packages.hasUserPackages(userId)
          || hasUserData(BEnvironment.getUserDir(userId))
          || !Files.notExists(BEnvironment.getDeUserDir(userId).toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
          || hasUserData(BEnvironment.getExternalUserDir(userId)))) {
        throw new IllegalStateException("Unowned virtual user residue: " + userId);
      }
      packages.invalidateUserQueryState(userId);
      synchronized (mUserLock) {
        long generation = Math.addExact(mLastGeneration, 1);
        BUserInfo user = existing == null ? new BUserInfo() : copyUserInfo(existing);
        user.id = userId;
        if (existing == null) user.status = BUserStatus.ENABLE;
        user.createTime = generation;
        HashMap<Integer, BUserInfo> candidate = new HashMap<>(mUsers);
        candidate.put(userId, user);
        persistAndPublishLocked(candidate, mPendingDeletions, generation);
        return copyUserInfo(user);
      }
    }
  }

  @Override
  public List<BUserInfo> getUsers() {
    synchronized (mUserLock) {
      requireReadableLocked();
      ArrayList<BUserInfo> users = new ArrayList<>();
      for (BUserInfo user : mUsers.values()) {
        if (user.id >= 0) users.add(copyUserInfo(user));
      }
      return users;
    }
  }

  public List<BUserInfo> getAllUsers() {
    synchronized (mUserLock) {
      requireReadableLocked();
      ArrayList<BUserInfo> users = new ArrayList<>(mUsers.size());
      for (BUserInfo user : mUsers.values()) users.add(copyUserInfo(user));
      return users;
    }
  }

  @Override
  public void deleteUser(int userId, long expectedCreateTime) throws RemoteException {
    if (userId < 0 || expectedCreateTime <= 0) {
      throw new IllegalArgumentException("A normal user and positive creation generation are required");
    }
    BPackageManagerService packages = BPackageManagerService.get();
    synchronized (packages.getInstallLock()) {
      final boolean begin;
      synchronized (mUserLock) {
        requireReadyLocked();
        BUserInfo user = mUsers.get(userId);
        Long pending = mPendingDeletions.get(userId);
        if (user == null && pending == null) return;
        long generation = user == null ? pending : user.createTime;
        if (generation != expectedCreateTime) {
          throw new IllegalStateException("Stale virtual user deletion: " + userId);
        }
        if (!mActiveDeletions.add(userId)) {
          throw new IllegalStateException("User deletion is already in progress: " + userId);
        }
        begin = user != null;
      }
      try {
        // This invalidates views, not source packages or directories, even if the write fails.
        packages.invalidateUserQueryState(userId);
        synchronized (mUserLock) {
          if (begin) {
            HashMap<Integer, BUserInfo> candidate = new HashMap<>(mUsers);
            candidate.remove(userId);
            HashMap<Integer, Long> receipts = new HashMap<>(mPendingDeletions);
            receipts.put(userId, expectedCreateTime);
            persistAndPublishLocked(candidate, receipts, mLastGeneration);
          }
        }
        // The private in-progress lease prevents same-thread callbacks from finalizing/recreating
        // this ID underneath this cleanup. No user lock crosses PM or directory cleanup.
        packages.cleanupDeletedUser(userId, expectedCreateTime);
        deleteUserDir(BEnvironment.getUserDir(userId));
        deleteUserDir(BEnvironment.getDeUserDir(userId));
        deleteUserDir(BEnvironment.getExternalUserDir(userId));
        synchronized (mUserLock) {
          HashMap<Integer, Long> completed = new HashMap<>(mPendingDeletions);
          completed.remove(userId);
          persistAndPublishLocked(mUsers, completed, mLastGeneration);
        }
      } finally {
        synchronized (mUserLock) { mActiveDeletions.remove(userId); }
      }
    }
  }

  /** Non-Binder capability check; callers must also hold the package install lock. */
  public boolean matchesPendingUserDeletion(int userId, long expectedCreateTime) {
    synchronized (mUserLock) {
      Long generation = mPendingDeletions.get(userId);
      return mTableState == TableState.READY && userId >= 0 && expectedCreateTime > 0 && !mUsers.containsKey(userId)
          && generation != null && generation == expectedCreateTime;
    }
  }

  private void requireReadableLocked() {
    if (mTableState == TableState.RECOVERY_REQUIRED) {
      throw new IllegalStateException("User table requires confirmed recovery");
    }
  }

  private void requireReadyLocked() {
    if (mTableState != TableState.READY) {
      throw new IllegalStateException("User table has not been recovered");
    }
  }

  private static BUserInfo copyUserInfo(BUserInfo user) {
    if (user == null) return null;
    BUserInfo copy = new BUserInfo();
    copy.id = user.id;
    copy.status = user.status;
    copy.name = user.name;
    copy.createTime = user.createTime;
    return copy;
  }

  private static boolean hasUserData(File directory) {
    if (!directory.exists()) return false;
    String[] children = directory.list();
    if (children == null) {
      throw new IllegalStateException("Cannot inspect virtual user directory: " + directory);
    }
    return children.length != 0;
  }

  private static void deleteUserDir(File directory) {
    FileUtils.deleteDir(directory);
    if (!Files.notExists(directory.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
      throw new IllegalStateException("Cannot remove virtual user directory: " + directory);
    }
  }

  private static void syncDirectory(File directory) throws IOException {
    try (FileChannel channel = FileChannel.open(directory.toPath(), StandardOpenOption.READ)) {
      channel.force(true);
    }
  }

  private void persistAndPublishLocked(HashMap<Integer, BUserInfo> users,
      HashMap<Integer, Long> deletions, long lastGeneration) {
    Parcel parcel = Parcel.obtain();
    File file = BEnvironment.getUserInfoConf();
    File directory = file.getParentFile();
    String storePath = file.getAbsolutePath();
    File pending = new File(file.getPath() + ".new");
    boolean replaced = false;
    try {
      parcel.writeInt(FILE_MAGIC);
      parcel.writeInt(FILE_VERSION);
      parcel.writeLong(lastGeneration);
      parcel.writeTypedList(new ArrayList<>(users.values()));
      parcel.writeInt(deletions.size());
      for (Map.Entry<Integer, Long> deletion : deletions.entrySet()) {
        parcel.writeInt(deletion.getKey());
        parcel.writeLong(deletion.getValue());
      }
      parcel.writeInt(FILE_END);
      Files.createDirectories(directory.toPath());
      try (FileOutputStream output = new FileOutputStream(pending)) {
        FileUtils.writeParcelToOutput(parcel, output);
        output.getFD().sync();
      }
      // No acknowledged versioned commit may later resurrect a legacy AtomicFile backup.
      if (Files.deleteIfExists(new File(file.getPath() + ".bak").toPath())) syncDirectory(directory);
      Files.move(pending.toPath(), file.toPath(),
          StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      replaced = true;
      // Replacement is the commit point. A later directory-sync error is NOT rollback.
      mTableState = TableState.RECOVERY_REQUIRED;
      mUsers = users;
      mPendingDeletions = deletions;
      mLastGeneration = lastGeneration;
      mStorePath = storePath;
      syncDirectory(directory);
      mTableState = TableState.READY;
    } catch (IOException | RuntimeException e) {
      if (replaced) {
        throw new IllegalStateException("User table replaced; directory durability is unconfirmed", e);
      }
      try {
        Files.deleteIfExists(pending.toPath());
      } catch (IOException cleanup) { e.addSuppressed(cleanup); }
      throw new IllegalStateException("Cannot persist virtual user table", e);
    } finally { parcel.recycle(); }
  }

  private static HashMap<Integer, BUserInfo> readUsers(Parcel parcel) throws IOException {
    if (parcel.dataAvail() < 4) throw new IOException("Missing virtual user list");
    int count = parcel.readInt();
    if (count < 0 || count > parcel.dataAvail() / 24) {
      throw new IOException("Invalid virtual user count");
    }
    HashMap<Integer, BUserInfo> loaded = new HashMap<>();
    for (int i = 0; i < count; i++) {
      BUserInfo user = parcel.readTypedObject(BUserInfo.CREATOR);
      if (user == null || user.createTime < 0 || loaded.put(user.id, user) != null) {
        throw new IOException("Invalid or duplicate virtual user");
      }
    }
    return loaded;
  }

  private static final class UserTable {
    final HashMap<Integer, BUserInfo> users;
    final HashMap<Integer, Long> deletions;
    final long lastGeneration;
    final boolean versioned;
    UserTable(HashMap<Integer, BUserInfo> users, HashMap<Integer, Long> deletions,
        long lastGeneration, boolean versioned) {
      this.users = users;
      this.deletions = deletions;
      this.lastGeneration = lastGeneration;
      this.versioned = versioned;
    }
  }

  private static final class InvalidUserTable extends IOException {
    final boolean versioned;
    InvalidUserTable(boolean versioned, Exception cause) {
      super("Invalid virtual user table", cause);
      this.versioned = versioned;
    }
  }

  private static UserTable readTable(File file) throws IOException {
    byte[] bytes = FileUtils.toByteArray(file);
    Parcel parcel = Parcel.obtain();
    boolean versioned = false;
    try {
      if (bytes.length < 4) throw new IOException("Truncated user table");
      parcel.unmarshall(bytes, 0, bytes.length);
      parcel.setDataPosition(0);
      if (parcel.dataSize() < 4) throw new IOException("Truncated user parcel");
      versioned = parcel.readInt() == FILE_MAGIC;
      HashMap<Integer, BUserInfo> loaded;
      HashMap<Integer, Long> deletions = new HashMap<>();
      long lastGeneration = 0;
      if (versioned) {
        if (parcel.dataSize() < 28 || parcel.readInt() != FILE_VERSION) {
          throw new IOException("Invalid virtual user table version");
        }
        lastGeneration = parcel.readLong();
        if (lastGeneration < 0) throw new IOException("Invalid user generation counter");
        loaded = readUsers(parcel);
        if (parcel.dataAvail() < 8) throw new IOException("Missing deletion metadata");
        int count = parcel.readInt();
        if (count < 0 || count > (parcel.dataAvail() - 4) / 12) {
          throw new IOException("Invalid deletion receipt count");
        }
        for (int i = 0; i < count; i++) {
          int id = parcel.readInt();
          long generation = parcel.readLong();
          if (id < 0 || generation <= 0 || generation > lastGeneration
              || loaded.containsKey(id) || deletions.put(id, generation) != null) {
            throw new IOException("Invalid deletion receipt");
          }
        }
        if (parcel.dataAvail() != 4 || parcel.readInt() != FILE_END) {
          throw new IOException("Invalid or truncated user table footer");
        }
        for (BUserInfo user : loaded.values()) {
          if (user.createTime > lastGeneration) throw new IOException("Invalid user generation");
        }
      } else {
        parcel.setDataPosition(0);
        loaded = readUsers(parcel);
        if (parcel.dataAvail() != 0) throw new IOException("Unexpected legacy user table suffix");
        for (BUserInfo user : loaded.values()) lastGeneration = Math.max(lastGeneration, user.createTime);
      }
      return new UserTable(loaded, deletions, lastGeneration, versioned);
    } catch (IOException | RuntimeException e) {
      throw new InvalidUserTable(versioned, e);
    } finally { parcel.recycle(); }
  }

  private void scanUserL() {
    synchronized (mUserLock) {
      if (!mActiveDeletions.isEmpty()) throw new IllegalStateException("Cannot reload during deletion");
      try {
        File file = BEnvironment.getUserInfoConf();
        File backup = new File(file.getPath() + ".bak");
        UserTable primary = null;
        InvalidUserTable primaryFailure = null;
        if (file.exists()) {
          try { primary = readTable(file); }
          catch (InvalidUserTable e) {
            if (e.versioned) throw e; // Never downgrade damaged new-format state to a legacy backup.
            primaryFailure = e;
          }
        }
        boolean restore = false;
        UserTable table;
        if (primary != null && primary.versioned) {
          table = primary; // Checked modern replacement, not an unfinished legacy AtomicFile write.
        } else if (backup.exists()) {
          table = readTable(backup); // Validate before touching the primary, including legacy recovery.
          // An empty backup cannot establish that the damaged primary had no users or receipts.
          if (primaryFailure != null && table.users.isEmpty() && table.deletions.isEmpty()) {
            throw primaryFailure;
          }
          restore = true;
        } else if (primaryFailure != null) {
          throw primaryFailure;
        } else {
          table = primary == null
              ? new UserTable(new HashMap<>(), new HashMap<>(), 0, false) : primary;
        }
        String storePath = file.getAbsolutePath();
        if (storePath.equals(mStorePath) && table.lastGeneration < mLastGeneration) {
          throw new IOException("Virtual user generation counter would roll back");
        }
        if (restore) Files.move(backup.toPath(), file.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        mTableState = TableState.RECOVERY_REQUIRED;
        mUsers = table.users;
        mPendingDeletions = table.deletions;
        mLastGeneration = table.lastGeneration;
        mStorePath = storePath;
        if (table.versioned) Files.deleteIfExists(backup.toPath());
        Files.deleteIfExists(new File(file.getPath() + ".new").toPath());
        if (file.exists()) syncDirectory(file.getParentFile());
        mTableState = TableState.READY;
      } catch (IOException | RuntimeException e) {
        mTableState = TableState.RECOVERY_REQUIRED;
        throw new IllegalStateException("Cannot recover virtual user table", e);
      }
    }
  }
}
