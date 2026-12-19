package com.hello.sandbox.core.system.pm;

import android.os.Parcel;
import android.os.Parcelable;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.UUID;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.user.BUserHandle;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.entity.pm.PackageInstallRequest;
import com.hello.sandbox.entity.pm.PackageInstallation;
import java.security.MessageDigest;
import com.hello.sandbox.utils.CloseUtils;
import com.hello.sandbox.utils.FileUtils;

/** Created by Milk on 4/21/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class BPackageSettings implements Parcelable {
  private static final int PARCEL_MAGIC = 0x47545049;
  private static final int PARCEL_VERSION = 3;
  public BPackage pkg;
  public int appId;
  public InstallOption installOption;
  public Map<Integer, BPackageUserState> userState = new HashMap<>();
  // The raw user row remains available for credential checks, not for launching a partial install.
  volatile PackageUninstallTransaction pendingUninstall;
  private Map<Integer, String> installationOrigins = new HashMap<>();
  static final BPackageUserState DEFAULT_USER_STATE = new BPackageUserState();

  public BPackageSettings() {}

  public List<BPackageUserState> getUserState() {
    return new ArrayList<>(userState.values());
  }

  public List<Integer> getUserIds() {
    return new ArrayList<>(userState.keySet());
  }

  void copyUserStateFrom(BPackageSettings source) {
    for (Map.Entry<Integer, BPackageUserState> entry : source.userState.entrySet()) {
      userState.put(entry.getKey(), new BPackageUserState(entry.getValue()));
    }
    installationOrigins.putAll(source.installationOrigins);
  }

  public void setInstalled(boolean inst, int userId) {
    modifyUserState(userId).installed = inst;
  }

  public boolean getInstalled(int userId) {
    return readUserState(userId).installed;
  }

  public boolean getStopped(int userId) {
    return readUserState(userId).stopped;
  }

  public void setStopped(boolean stop, int userId) {
    modifyUserState(userId).stopped = stop;
  }

  public boolean getHidden(int userId) {
    return readUserState(userId).hidden;
  }

  public void setHidden(boolean hidden, int userId) {
    modifyUserState(userId).hidden = hidden;
  }

  public void setOfficialHookEnabled(boolean enabled, int userId) {
    modifyUserState(userId).officialHookEnabled = enabled;
  }

  boolean persistOfficialHookEnabled(boolean enabled, int userId) {
    BPackageUserState previous = userState.get(userId);
    boolean previousFlag = previous != null && previous.officialHookEnabled;
    setOfficialHookEnabled(enabled, userId);
    if (saveConfirmed()) return true;
    if (previous == null) userState.remove(userId);
    else previous.officialHookEnabled = previousFlag;
    return false;
  }

  public void recordInstallation(PackageInstallRequest request, int userId) {
    BPackageUserState state = modifyUserState(userId);
    state.installed = true;
    state.stopped = true;
    state.virtualUid =
        userId >= 0 ? BUserHandle.getUid(userId, appId) : appId;
    state.initiatingPackageName = request.initiatingPackageName;
    state.originatingPackageName = request.originatingPackageName;
    state.installingPackageName = request.installingPackageName;
    state.dataDir = BEnvironment.getDataDir(pkg.packageName, userId).getAbsolutePath();
    state.nativeLibraryDir = resolveNativeLibraryDir();
    state.resourcePath = pkg.baseCodePath;
    state.gameProfileRef = request.gameProfileRef;
    installationOrigins.put(userId, request.installationOrigin);
  }
  public void refreshCodePaths() {
    for (BPackageUserState state : userState.values()) {
      if (!state.installed) continue;
      state.resourcePath = pkg.baseCodePath;
      state.nativeLibraryDir = resolveNativeLibraryDir();
    }
  }

  private String resolveNativeLibraryDir() {
    String systemNativeLibraryDir =
        pkg.applicationInfo == null ? null : pkg.applicationInfo.nativeLibraryDir;
    if (installOption.isFlag(InstallOption.FLAG_SYSTEM) && systemNativeLibraryDir != null) {
      return systemNativeLibraryDir;
    }
    return new File(new File(pkg.baseCodePath).getParentFile(), "lib").getAbsolutePath();
  }

  public PackageInstallation getInstallation(int userId) {
    BPackageUserState state = readUserState(userId);
    if (!state.installed) {
      return null;
    }
    PackageInstallation installation = new PackageInstallation();
    installation.userId = userId;
    installation.packageName = pkg.packageName;
    installation.versionCode = pkg.mVersionCode;
    installation.versionName = pkg.mVersionName;
    if (pkg.mSignatures != null) {
      for (android.content.pm.Signature signature : pkg.mSignatures) {
        installation.signatureSha256.add(sha256(signature.toByteArray()));
      }
    }
    installation.baseCodePath = pkg.baseCodePath;
    installation.splitNames.addAll(pkg.splitNames);
    installation.splitCodePaths.addAll(pkg.splitCodePaths);
    installation.initiatingPackageName = state.initiatingPackageName;
    installation.originatingPackageName = state.originatingPackageName;
    installation.installingPackageName = state.installingPackageName;
    installation.virtualUid = state.virtualUid;
    installation.dataDir = state.dataDir;
    installation.nativeLibraryDir = state.nativeLibraryDir;
    installation.resourcePath = state.resourcePath;
    installation.gameProfileRef = state.gameProfileRef;
    installation.installFlags = installOption.flags;
    installation.officialHookEnabled = state.officialHookEnabled;
    installation.installationOrigin = installationOrigins.get(userId);
    return installation;
  }

  static String sha256(byte[] value) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(value);
      StringBuilder result = new StringBuilder(digest.length * 2);
      for (byte b : digest) {
        result.append(String.format(java.util.Locale.ROOT, "%02x", b & 0xff));
      }
      return result.toString();
    } catch (Exception e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  public void removeUser(int userId) {
    userState.remove(userId);
    installationOrigins.remove(userId);
  }

  boolean removeUserAndSave(int userId) {
    BPackageUserState previous = userState.get(userId);
    boolean hadOrigin = installationOrigins.containsKey(userId);
    String origin = installationOrigins.get(userId);
    removeUser(userId);
    UserDeletionSaveResult result = saveUserDeletionChecked();
    if (result == UserDeletionSaveResult.CONFIRMED) return true;
    // Keep raw ownership aligned with a replacement that already reached the pathname.
    if (result == UserDeletionSaveResult.REPLACED_UNCONFIRMED) return false;
    if (previous != null) userState.put(userId, previous);
    if (hadOrigin) installationOrigins.put(userId, origin);
    return false;
  }

  public BPackageUserState readUserState(int userId) {
    PackageUninstallTransaction removal = pendingUninstall;
    if (removal != null && removal.hides(userId)) return new BPackageUserState();
    BPackageUserState state = userState.get(userId);
    if (state == null) {
      state = new BPackageUserState();
    }
    state = new BPackageUserState(state);
    // xp模块所有用户可见、如果开启的话
    if (installOption.isFlag(InstallOption.FLAG_XPOSED)
        && BXposedManagerService.get().isModuleEnable(pkg.packageName)
        && BXposedManagerService.get().isXPEnable()) {
      state.installed = true;
    }
    if (userId == BUserHandle.USER_ALL) {
      state.installed = true;
    }
    return state;
  }

  private BPackageUserState modifyUserState(int userId) {
    BPackageUserState state = userState.get(userId);
    if (state == null) {
      state = new BPackageUserState();
      userState.put(userId, state);
    }
    return state;
  }

  static BPackageSettings readPackage(String name, BPackageSettings previous) throws IOException {
    File file = BEnvironment.getPackageConf(name);
    Path base = file.toPath();
    Path backup = base.resolveSibling(file.getName() + ".bak");
    Path pending = base.resolveSibling(file.getName() + ".new");
    boolean legacy = !Files.notExists(backup, LinkOption.NOFOLLOW_LINKS);
    Path committed = legacy ? backup : base;
    if (!Files.isRegularFile(committed, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException("missing or invalid committed package file");
    }
    AtomicFile atomic = new AtomicFile(file);
    if (!legacy && Files.notExists(pending, LinkOption.NOFOLLOW_LINKS)) {
      return decodePackage(atomic.readFully(), name, previous);
    }
    // openRead restores .bak over the base and discards .new. Validate before either
    // destructive recovery step, then verify that AtomicFile actually completed it.
    byte[] expected = Files.readAllBytes(committed);
    BPackageSettings settings = decodePackage(expected, name, previous);
    if (!Arrays.equals(expected, atomic.readFully())
        || !Files.notExists(backup, LinkOption.NOFOLLOW_LINKS)
        || !Files.notExists(pending, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException("unconfirmed atomic package recovery");
    }
    return settings;
  }

  private static BPackageSettings decodePackage(byte[] bytes, String name, BPackageSettings previous)
      throws IOException {
    Parcel parcel = Parcel.obtain();
    try {
      try {
        parcel.unmarshall(bytes, 0, bytes.length);
      } catch (Error decodingFailure) {
        // Some Parcel implementations wrap a corrupt input stream in an Error.
        if (!(decodingFailure.getCause() instanceof IOException)) throw decodingFailure;
        throw new IOException("unreadable package parcel", decodingFailure);
      }
      parcel.setDataPosition(0);
      BPackageSettings settings = new BPackageSettings(parcel);
      BPackage pkg = settings.pkg;
      if (parcel.dataAvail() != 0 || pkg == null || !name.equals(pkg.packageName)
          || pkg.applicationInfo == null || !name.equals(pkg.applicationInfo.packageName)
          || settings.installOption == null || pkg.installOption == null
          || pkg.installOption.flags != settings.installOption.flags
          || pkg.baseCodePath == null || pkg.baseCodePath.isEmpty()
          || pkg.splitNames == null || pkg.splitCodePaths == null
          || settings.appId < android.os.Process.FIRST_APPLICATION_UID
          || settings.appId >= BUserHandle.PER_USER_RANGE
          || (previous != null && previous.appId != settings.appId) || settings.userState.isEmpty()) {
        throw new IOException("invalid package registration or identity");
      }
      if (pkg.mSignatures != null) {
        for (android.content.pm.Signature signature : pkg.mSignatures) {
          if (signature == null) throw new IOException("null package signature");
        }
      }
      for (Map.Entry<Integer, BPackageUserState> entry : settings.userState.entrySet()) {
        int user = entry.getKey();
        BPackageUserState state = entry.getValue();
        int uid = user < 0 ? settings.appId : BUserHandle.getUid(user, settings.appId);
        if (state.installed && state.virtualUid != uid) throw new IOException("invalid virtual UID");
      }
      pkg.mExtras = settings;
      return settings;
    } finally { parcel.recycle(); }
  }

  private byte[] encodedSettings() {
    Parcel parcel = Parcel.obtain();
    try { writeToParcel(parcel, 0); return parcel.marshall(); }
    finally { parcel.recycle(); }
  }

  /** Validate the actual staged bytes with the same decoder used after a restart. */
  void writeInstallCandidate(Path file) throws IOException {
    byte[] expected = encodedSettings();
    Files.write(file, expected, StandardOpenOption.CREATE_NEW, StandardOpenOption.SYNC);
    byte[] stored = Files.readAllBytes(file);
    if (!Arrays.equals(expected, stored)) throw new IOException("incomplete package registration");
    decodePackage(stored, pkg.packageName, this);
  }

  /** Legacy AtomicFile may log a failed finish without throwing. Do not publish unconfirmed bytes. */
  boolean saveConfirmed() {
    try {
      byte[] expected = encodedSettings();
      if (!save()) return false;
      Path target = BEnvironment.getPackageConf(pkg.packageName).toPath();
      if (Files.exists(target.resolveSibling(target.getFileName() + ".bak"))
          || Files.exists(target.resolveSibling(target.getFileName() + ".new"))
          || !Arrays.equals(expected, Files.readAllBytes(target))) return false;
      try (FileChannel file = FileChannel.open(target, StandardOpenOption.READ)) { file.force(true); }
      try (FileChannel directory = FileChannel.open(target.getParent(), StandardOpenOption.READ)) { directory.force(true); }
      return true;
    } catch (IOException | RuntimeException e) { e.printStackTrace(); return false; }
  }

  private enum UserDeletionSaveResult { NOT_REPLACED, REPLACED_UNCONFIRMED, CONFIRMED }

  /** A failed rename is distinct from a completed replacement awaiting directory sync. */
  private UserDeletionSaveResult saveUserDeletionChecked() {
    Path target = BEnvironment.getPackageConf(pkg.packageName).toPath();
    Path temporary = target.resolveSibling(target.getFileName() + ".next-" + UUID.randomUUID());
    boolean replaced = false;
    try {
      byte[] bytes = encodedSettings();
      try (FileChannel file = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) file.write(buffer);
        file.force(true);
      }
      Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      replaced = true;
      // A later legacy AtomicFile write must not restore a pre-deletion source record.
      Files.deleteIfExists(target.resolveSibling(target.getFileName() + ".bak"));
      Files.deleteIfExists(target.resolveSibling(target.getFileName() + ".new"));
      try (FileChannel directory = FileChannel.open(target.getParent(), StandardOpenOption.READ)) { directory.force(true); }
      return UserDeletionSaveResult.CONFIRMED;
    } catch (IOException | RuntimeException e) {
      e.printStackTrace();
      return replaced ? UserDeletionSaveResult.REPLACED_UNCONFIRMED : UserDeletionSaveResult.NOT_REPLACED;
    }
    finally {
      try { Files.deleteIfExists(temporary); }
      catch (IOException | RuntimeException e) { e.printStackTrace(); }
    }
  }

  public boolean save() {
    synchronized (this) {
      Parcel parcel = Parcel.obtain();
      AtomicFile atomicFile = new AtomicFile(BEnvironment.getPackageConf(pkg.packageName));
      FileOutputStream fileOutputStream = null;
      try {
        writeToParcel(parcel, 0);
        parcel.setDataPosition(0);
        fileOutputStream = atomicFile.startWrite();
        FileUtils.writeParcelToOutput(parcel, fileOutputStream);
        atomicFile.finishWrite(fileOutputStream);
        return true;
      } catch (Throwable e) {
        e.printStackTrace();
        atomicFile.failWrite(fileOutputStream);
        return false;
      } finally {
        parcel.recycle();
        CloseUtils.close(fileOutputStream);
      }
    }
  }

  @Override
  public int describeContents() {
    return 0;
  }

  @Override
  public void writeToParcel(Parcel dest, int flags) {
    dest.writeInt(PARCEL_MAGIC);
    dest.writeInt(PARCEL_VERSION);
    dest.writeParcelable(this.pkg, flags);
    dest.writeInt(this.appId);
    dest.writeParcelable(this.installOption, flags);
    dest.writeInt(this.userState.size());
    for (Map.Entry<Integer, BPackageUserState> entry : this.userState.entrySet()) {
      dest.writeValue(entry.getKey());
      dest.writeParcelable(entry.getValue(), flags);
    }
    dest.writeInt(this.userState.size());
    for (Map.Entry<Integer, BPackageUserState> entry : this.userState.entrySet()) {
      dest.writeInt(entry.getKey());
      dest.writeByte(entry.getValue().officialHookEnabled ? (byte) 1 : (byte) 0);
    }
    dest.writeInt(this.installationOrigins.size());
    for (Map.Entry<Integer, String> entry : this.installationOrigins.entrySet()) {
      dest.writeInt(entry.getKey());
      dest.writeString(entry.getValue());
    }
  }

  protected BPackageSettings(Parcel in) {
    int magic = in.readInt();
    int version = in.readInt();
    if (magic != PARCEL_MAGIC || version < 1 || version > PARCEL_VERSION) {
      throw new IllegalStateException("Unsupported package settings format: " + version);
    }
    this.pkg = in.readParcelable(BPackage.class.getClassLoader());
    this.appId = in.readInt();
    this.installOption = in.readParcelable(InstallOption.class.getClassLoader());
    int userStateSize = BPackage.readCount(in);
    for (int i = 0; i < userStateSize; i++) {
      Integer key = (Integer) in.readValue(Integer.class.getClassLoader());
      BPackageUserState value = in.readParcelable(BPackageUserState.class.getClassLoader());
      if (key == null || value == null || userState.containsKey(key)) {
        throw new IllegalStateException("invalid package user state");
      }
      this.userState.put(key, value);
    }
    if (version >= 2) {
      int hookStateSize = BPackage.readCount(in);
      if (hookStateSize != userStateSize || hookStateSize > in.dataAvail() / 8) {
        throw new IllegalStateException("incomplete package hook states");
      }
      HashSet<Integer> remaining = new HashSet<>(userState.keySet());
      for (int i = 0; i < hookStateSize; i++) {
        int userId = in.readInt();
        byte enabled = in.readByte();
        if (!remaining.remove(userId) || (enabled != 0 && enabled != 1)) {
          throw new IllegalStateException("invalid package hook state");
        }
        userState.get(userId).officialHookEnabled = enabled != 0;
      }
    }
    if (version >= 3) {
      int originSize = BPackage.readCount(in);
      if (originSize > userStateSize) throw new IllegalStateException("invalid installation origin count");
      for (int i = 0; i < originSize; i++) {
        if (in.dataAvail() < 8) throw new IllegalStateException("truncated installation origin");
        int userId = in.readInt();
        if (!userState.containsKey(userId) || installationOrigins.containsKey(userId)) {
          throw new IllegalStateException("invalid installation origin user");
        }
        installationOrigins.put(userId, in.readString());
      }
    }
  }

  public static final Creator<BPackageSettings> CREATOR =
      new Creator<BPackageSettings>() {
        @Override
        public BPackageSettings createFromParcel(Parcel source) {
          return new BPackageSettings(source);
        }

        @Override
        public BPackageSettings[] newArray(int size) {
          return new BPackageSettings[size];
        }
      };
}
