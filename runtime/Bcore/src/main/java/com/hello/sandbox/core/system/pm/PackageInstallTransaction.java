// SPDX-License-Identifier: GPL-3.0-only
package com.hello.sandbox.core.system.pm;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.pm.installer.CopyExecutor;
import com.hello.sandbox.core.system.pm.installer.CreatePackageExecutor;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.entity.pm.PackageInstallRequest;
import com.hello.sandbox.utils.Slog;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;

/** One writer under mInstallLock. The selector, never directory enumeration, decides the winner. */
final class PackageInstallTransaction implements AutoCloseable {
  private static final String TAG = "PackageInstall";
  private static final String GENERATION = ".generation-";
  private final String id = UUID.randomUUID().toString();
  private final Path stage, root, payload, destination;
  private final Path previous;
  private boolean moved, published;

  PackageInstallTransaction(String name, BPackageSettings installed) throws IOException {
    if (PackageUninstallTransaction.pending(name)) throw new IOException("package removal pending");
    root = BEnvironment.getAppDir(name).toPath();
    if (installed == null) {
      if (!Files.notExists(root, NOFOLLOW_LINKS)) throw new IOException("unscanned package directory");
      previous = null;
    } else {
      if (!Files.isDirectory(root, NOFOLLOW_LINKS)) throw new IOException("invalid package directory");
      previous = BEnvironment.getPackageGenerationDir(name).toPath();
      checkGeneration(BPackageSettings.readPackage(name, installed), installed);
    }
    stage = CreatePackageExecutor.exec(id);
    payload = stage.resolve(GENERATION + id);
    destination = root.resolve(payload.getFileName());
  }

  void prepare(BPackageSettings candidate, PackageInstallRequest request, boolean materialized)
      throws IOException {
    Files.createDirectory(payload);
    CopyExecutor.exec(candidate, payload, destination, materialized);
    if (request != null) {
      int user = request.userId;
      boolean installed = candidate.getInstalled(user);
      candidate.recordInstallation(request, user);
      if (!installed) candidate.setOfficialHookEnabled(true, user);
    }
    candidate.refreshCodePaths();
    candidate.writeInstallCandidate(payload.resolve("package.conf"));
    CopyExecutor.sync(payload);
    Files.write(stage.resolve(".active"), id.getBytes(StandardCharsets.US_ASCII),
        StandardOpenOption.CREATE_NEW, StandardOpenOption.SYNC);
    if (previous != null && !previous.equals(root)) {
      Files.copy(root.resolve(".active"), stage.resolve(".rollback"));
      CopyExecutor.sync(stage.resolve(".rollback"));
    }
    CopyExecutor.sync(stage);
    if (previous != null) {
      // This directory is still invisible: the old selector and all its files are untouched.
      Files.move(payload, destination, ATOMIC_MOVE);
      moved = true;
      CopyExecutor.sync(root);
    }
  }

  /** The only live namespace operation. A first install publishes its entire directory at once. */
  void publish() throws IOException {
    if (previous == null) Files.move(stage, root, ATOMIC_MOVE);
    else Files.move(stage.resolve(".active"), root.resolve(".active"), ATOMIC_MOVE, REPLACE_EXISTING);
    published = true;
    try {
      CopyExecutor.sync(previous == null ? root.getParent() : root);
    } catch (IOException | RuntimeException failure) {
      // Keep both generations if the filesystem cannot confirm even the rollback.
      try {
        if (previous == null) Files.move(root, stage, ATOMIC_MOVE);
        else if (previous.equals(root)) Files.delete(root.resolve(".active"));
        else Files.move(stage.resolve(".rollback"), root.resolve(".active"), ATOMIC_MOVE, REPLACE_EXISTING);
        published = false;
        CopyExecutor.sync(previous == null ? root.getParent() : root);
      } catch (IOException | RuntimeException rollback) {
        moved = false;
        failure.addSuppressed(rollback);
      }
      throw failure;
    }
  }

  boolean isPublished() { return published; }

  @Override public void close() {
    if (moved && !published) discard(destination);
    discard(stage);
  }

  static void checkGeneration(BPackageSettings loaded, BPackageSettings prior) throws IOException {
    String name = loaded.pkg.packageName;
    Path root = BEnvironment.getAppDir(name).toPath();
    Path active = BEnvironment.getPackageGenerationDir(name).toPath();
    // A failed publish and rollback can leave a readable rename. Confirm it before either
    // scan path installs the record: first installs rename root, upgrades replace .active.
    if (prior == null && !root.equals(active)) CopyExecutor.sync(root.getParent());
    CopyExecutor.sync(root);
    if (root.equals(active)) {
      if (prior != null && prior.pkg.baseCodePath.startsWith(root.resolve(GENERATION).toString())) {
        throw new IOException("missing selector for active generation");
      }
      return;
    }
    if (loaded.installOption.isFlag(InstallOption.FLAG_SYSTEM)) return;
    checkApk(active.resolve("base.apk"), loaded.pkg.baseCodePath);
    for (int i = 0; i < loaded.pkg.splitCodePaths.size(); i++) {
      checkApk(active.resolve("splits").resolve("split-" + i + ".apk"), loaded.pkg.splitCodePaths.get(i));
    }
    if (!Files.isDirectory(active.resolve("lib"), NOFOLLOW_LINKS)) throw new IOException("missing native directory");
  }

  private static void checkApk(Path path, String registered) throws IOException {
    if (!path.toString().equals(registered) || !Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.size(path) == 0) {
      throw new IOException("missing or misplaced generation APK");
    }
  }

  /** Reclaim only owned names, after reading a confirmed registration. Never promote a leftover. */
  static void recover(String name) {
    try {
      if (PackageUninstallTransaction.pending(name)) return;
      Path root = BEnvironment.getAppDir(name).toPath();
      Path active = BEnvironment.getPackageGenerationDir(name).toPath();
      discardSiblings(root, GENERATION, active);
      if (!root.equals(active) && Files.notExists(root.resolve("package.conf.uninstall"), NOFOLLOW_LINKS)) {
        // The first upgrade from the flat layout leaves these in place until the switch is durable.
        for (String entry : new String[]{"package.conf", "base.apk", "splits", "lib"}) {
          discard(root.resolve(entry));
        }
      }
    } catch (RuntimeException failure) {
      Slog.w(TAG, "generation cleanup deferred: " + failure);
    }
  }

  static void discardInterruptedStages() {
    discardSiblings(BEnvironment.getAppRootDir().toPath().getParent(), ".install-", null);
  }

  private static void discardSiblings(Path parent, String prefix, Path active) {
    if (Files.notExists(parent, NOFOLLOW_LINKS)) return;
    try (DirectoryStream<Path> entries = Files.newDirectoryStream(parent, prefix + "*")) {
      for (Path entry : entries) {
        String suffix = entry.getFileName().toString().substring(prefix.length());
        if (!entry.equals(active) && suffix.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
          if (Files.notExists(entry.resolve("package.conf.uninstall"), NOFOLLOW_LINKS)) discard(entry);
        }
      }
    } catch (IOException | RuntimeException failure) {
      Slog.w(TAG, "stage enumeration deferred: " + failure);
    }
  }

  private static void discard(Path path) {
    try {
      if (Files.notExists(path, NOFOLLOW_LINKS)) return;
      Files.walkFileTree(path, new SimpleFileVisitor<Path>() {
        @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
          Files.delete(file);
          return FileVisitResult.CONTINUE;
        }
        @Override public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
          if (failure != null) throw failure;
          Files.delete(dir);
          return FileVisitResult.CONTINUE;
        }
      });
    } catch (IOException | RuntimeException failure) {
      Slog.w(TAG, "cleanup deferred: " + failure);
    }
  }
}
