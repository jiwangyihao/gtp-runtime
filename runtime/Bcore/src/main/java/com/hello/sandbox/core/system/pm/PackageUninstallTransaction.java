// SPDX-License-Identifier: GPL-3.0-only
package com.hello.sandbox.core.system.pm;

import com.hello.sandbox.SandBoxCore;
import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.BProcessManagerService;
import com.hello.sandbox.core.system.pm.installer.RemoveAppExecutor;
import com.hello.sandbox.core.system.user.BUserHandle;
import com.hello.sandbox.core.system.user.BUserInfo;
import com.hello.sandbox.core.system.user.BUserManagerService;
import com.hello.sandbox.entity.pm.InstallOption;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** One writer per package under mInstallLock. The system copy is the commit point for intent;
 * the identical app-local copy binds it to this install, even for a same-version reinstall. */
final class PackageUninstallTransaction {
  private static final int MAGIC = 0x47545531; // GTU1
  private static final String SUFFIX = ".uninstall";
  final UUID id;
  private final String name;
  private String selector;
  private final boolean all, removeApp, userDeletion;
  private final TreeMap<Integer, Long> generations = new TreeMap<>();

  private PackageUninstallTransaction(UUID id, String name, boolean all, boolean removeApp, boolean userDeletion) {
    this.id = id;
    this.name = name;
    this.all = all;
    this.removeApp = removeApp;
    this.userDeletion = userDeletion;
  }

  static Path journal(String name) {
    return BEnvironment.getSystemDir().toPath().resolve(name + SUFFIX);
  }

  static boolean pending(String name) {
    if (name == null || name.isEmpty() || name.indexOf('/') >= 0 || name.equals(".") || name.equals("..")) return false;
    return !Files.notExists(journal(name), LinkOption.NOFOLLOW_LINKS);
  }

  static void collectNames(Set<String> names) throws IOException {
    Path system = BEnvironment.getSystemDir().toPath();
    if (Files.notExists(system, LinkOption.NOFOLLOW_LINKS)) return;
    try (DirectoryStream<Path> entries = Files.newDirectoryStream(system, "*" + SUFFIX)) {
      for (Path entry : entries) {
        String file = entry.getFileName().toString();
        String name = file.substring(0, file.length() - SUFFIX.length());
        if (!name.isEmpty() && !name.equals(".") && !name.equals("..")) names.add(name);
      }
    }
  }

  boolean hides(int user) { return removeApp || generations.containsKey(user); }

  private static long generation(int user) {
    BUserManagerService users = BUserManagerService.get();
    BUserInfo info = users.getUserInfo(user);
    if (info == null) info = users.getPendingUserDeletion(user);
    return info == null ? -1 : info.createTime;
  }

  static void start(BPackageManagerService pm, BPackageSettings ps, int user, boolean all,
      boolean userDeletion) {
    PackageUninstallTransaction tx = new PackageUninstallTransaction(UUID.randomUUID(), ps.pkg.packageName,
        all, all || ps.userState.size() == 1, userDeletion);
    if (all) {
      for (int id : ps.userState.keySet()) tx.generations.put(id, generation(id));
      if (ps.installOption.isFlag(InstallOption.FLAG_XPOSED)) {
        for (BUserInfo info : BUserManagerService.get().getAllUsers()) {
          tx.generations.put(info.id, info.createTime);
        }
      }
    } else {
      tx.generations.put(user, generation(user));
    }
    tx.execute(pm, ps, true);
  }

  private static String selector(String name) throws IOException {
    Path path = BEnvironment.getAppDir(name).toPath().resolve(".active");
    if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return "";
    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid generation selector");
    return BPackageSettings.sha256(Files.readAllBytes(path));
  }

  private byte[] encode() throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (DataOutputStream out = new DataOutputStream(bytes)) {
      out.writeInt(MAGIC);
      out.writeUTF(name);
      out.writeUTF(id.toString());
      out.writeBoolean(all);
      out.writeBoolean(removeApp);
      out.writeBoolean(userDeletion);
      out.writeUTF(selector(name));
      out.writeInt(generations.size());
      for (Map.Entry<Integer, Long> target : generations.entrySet()) {
        out.writeInt(target.getKey());
        out.writeLong(target.getValue());
      }
    }
    return bytes.toByteArray();
  }

  private static PackageUninstallTransaction decode(String name, byte[] bytes) throws IOException {
    try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
      if (in.readInt() != MAGIC || !name.equals(in.readUTF())) throw new IOException("Invalid uninstall identity");
      UUID id = UUID.fromString(in.readUTF());
      PackageUninstallTransaction tx = new PackageUninstallTransaction(id, name,
          in.readBoolean(), in.readBoolean(), in.readBoolean());
      tx.selector = in.readUTF();
      int count = in.readInt();
      if (count < 1 || count > in.available() / 12 || (!tx.all && count != 1)
          || (tx.all && (!tx.removeApp || tx.userDeletion))) throw new IOException("Invalid uninstall scope");
      for (int i = 0; i < count; i++) {
        if (tx.generations.put(in.readInt(), in.readLong()) != null) throw new IOException("Duplicate uninstall user");
      }
      if (in.available() != 0) throw new IOException("Unexpected uninstall suffix");
      return tx;
    }
  }

  private static void sync(Path directory) throws IOException {
    try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) { channel.force(true); }
  }

  private static void write(Path file, byte[] bytes) throws IOException {
    Files.deleteIfExists(file); // Only an uncommitted prepare can remain here.
    try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW)) {
      ByteBuffer data = ByteBuffer.wrap(bytes);
      while (data.hasRemaining()) channel.write(data);
      channel.force(true);
    }
  }

  static Path owner(String name) {
    return BEnvironment.getPackageConf(name).toPath().resolveSibling("package.conf.uninstall");
  }

  static void discardUncommitted(String name) {
    try {
      Files.deleteIfExists(owner(name));
      Path target = journal(name);
      Files.deleteIfExists(target.resolveSibling(target.getFileName() + ".next"));
    } catch (IOException | SecurityException failure) {
      com.hello.sandbox.utils.Slog.w("Uninstall", "Uncommitted intent cleanup deferred: " + failure);
    }
  }

  private void prepare(BPackageSettings ps) throws IOException {
    Path owner = owner(name);
    Path target = journal(name);
    Path next = target.resolveSibling(target.getFileName() + ".next");
    byte[] bytes = encode();
    write(owner, bytes);
    sync(owner.getParent());
    write(next, bytes);
    Files.move(next, target, StandardCopyOption.ATOMIC_MOVE);
    ps.pendingUninstall = this; // Replacement reached the pathname even if directory sync fails.
    sync(target.getParent());
  }

  private void checkGenerations() throws IOException {
    for (Map.Entry<Integer, Long> entry : generations.entrySet()) {
      int user = entry.getKey();
      long expected = entry.getValue();
      if (generation(user) != expected || (userDeletion
          && !BUserManagerService.get().matchesPendingUserDeletion(user, expected))) {
        throw new IOException("Uninstall generation no longer owns user " + user);
      }
    }
  }

  /** Never follow an old intent into a new active generation. Only the disposal of a detached
   * directory can proceed without an exact match against the current registration's owner. */
  static boolean recover(BPackageManagerService pm, String name, BPackageSettings previous)
      throws IOException {
    if (!pending(name)) return false;
    Path target = journal(name);
    if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid uninstall journal");
    byte[] bytes = Files.readAllBytes(target);
    PackageUninstallTransaction tx = decode(name, bytes);
    Path app = BEnvironment.getAppDir(name).toPath();
    if (tx.removeApp && Files.notExists(app, LinkOption.NOFOLLOW_LINKS)) {
      tx.execute(pm, null, false);
      return true;
    }
    if (!Files.isDirectory(app, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid uninstall directory");
    Path owner = owner(name);
    boolean owned = !Files.notExists(owner, LinkOption.NOFOLLOW_LINKS);
    if (owned && (!Files.isRegularFile(owner, LinkOption.NOFOLLOW_LINKS)
        || !Arrays.equals(bytes, Files.readAllBytes(owner)))) throw new IOException("Wrong uninstall owner");
    BPackageSettings ps = BPackageSettings.readPackage(name, previous);
    PackageInstallTransaction.checkGeneration(ps, previous);
    if (!tx.selector.equals(selector(name))
        || (!owned && (tx.removeApp || ps.userState.containsKey(tx.generations.firstKey())))) {
      // A new installation must not lose its data, UID, query or receive the old callback.
      if (tx.removeApp) RemoveAppExecutor.finish(tx.id);
      Files.delete(target);
      sync(target.getParent());
      return false;
    }
    if (tx.removeApp && !tx.generations.keySet().containsAll(ps.userState.keySet())) {
      throw new IOException("Uninstall does not own all package users");
    }
    ps.pendingUninstall = tx;
    synchronized (pm.mPackages) { pm.getSettings().putPackageLP(ps); }
    tx.execute(pm, ps, false);
    return true;
  }

  static final class PendingFailure extends IllegalStateException {
    PendingFailure(String name, Exception cause) { super("Cannot complete uninstall: " + name, cause); }
  }

  private void execute(BPackageManagerService pm, BPackageSettings ps, boolean prepare) {
    File dataDir = new File(SandBoxCore.getContext().getApplicationInfo().dataDir);
    try (InstallationQueryPublisher query = InstallationQueryPublisher.begin(dataDir, name,
        generations.keySet(), BUserHandle.USER_ALL)) {
      try {
        checkGenerations();
        if (prepare) prepare(ps);
        else sync(journal(name).getParent());
        if (ps == null) {
          RemoveAppExecutor.finish(id);
        } else if (removeApp || ps.userState.containsKey(generations.firstKey())) {
          if (all) BProcessManagerService.get().killAllByPackageName(name);
          else BProcessManagerService.get().killPackageAsUser(name, generations.firstKey());
          int remaining = generations.size();
          for (int user : generations.keySet()) {
            int result = BPackageInstallerService.get().uninstallPackageAsUser(ps, --remaining == 0 && removeApp, user);
            if (result != 0) throw new IOException("Unconfirmed package cleanup for user " + user);
          }
          if (!removeApp) {
            synchronized (pm.mPackages) {
              if (!ps.removeUserAndSave(generations.firstKey())) throw new IOException("Unconfirmed package registration");
            }
          }
        }
        if (removeApp) {
          pm.getSettings().removePackage(name);
        } else {
          Path owner = owner(name);
          Files.deleteIfExists(owner);
          sync(owner.getParent());
        }
        Path intent = journal(name);
        try (FileChannel directory = FileChannel.open(intent.getParent(), StandardOpenOption.READ)) {
          Files.delete(intent);
          directory.force(true);
        }
        if (!removeApp) ps.pendingUninstall = null;
        for (int user : generations.keySet()) query.publishRemoval(user);
      } catch (IOException | SecurityException failure) {
        if (prepare && ps.pendingUninstall == null) {
          query.publishIf(BUserManagerService.get()::exists, ps::getInstallation);
        }
        throw new PendingFailure(name, failure);
      }
    }
    // No registry lock or active query writer across re-entrant monitors. Never retry delivery.
    for (int user : generations.keySet()) pm.onPackageUninstalled(name, removeApp, user);
  }
}
