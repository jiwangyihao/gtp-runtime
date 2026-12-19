package com.hello.sandbox.core.system.pm.installer;

import com.hello.sandbox.core.env.BEnvironment;
import com.hello.sandbox.core.system.pm.BPackageSettings;
import com.hello.sandbox.entity.pm.InstallOption;
import com.hello.sandbox.utils.Slog;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Created by Milk on 4/27/21. * ∧＿∧ (`･ω･∥ 丶　つ０ しーＪ 此处无Bug */
public class RemoveAppExecutor implements Executor {

  private final UUID id;

  public RemoveAppExecutor(UUID id) { this.id = id; }

  public static Path detached(UUID id) {
    return BEnvironment.getSystemDir().toPath().resolve("uninstall-" + id);
  }

  private static void sync(Path directory) throws IOException {
    try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) { channel.force(true); }
  }

  /** After detachment neither a selector nor even a readable package.conf is needed for retry. */
  public static void finish(UUID id) throws IOException {
    Path path = detached(id);
    sync(BEnvironment.getAppRootDir().toPath());
    sync(path.getParent());
    UninstallFiles.remove(path);
    sync(path.getParent());
  }

  @Override
  public int exec(BPackageSettings ps, InstallOption option, int userId) {
    Path app = BEnvironment.getAppDir(ps.pkg.packageName).toPath();
    Path path = detached(id);
    try {
      if (!Files.isDirectory(app, LinkOption.NOFOLLOW_LINKS)
          || !Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return -1;
      // Move the stable root, including .active, every generation and the owner, in one operation.
      Files.move(app, path, StandardCopyOption.ATOMIC_MOVE);
      finish(id);
      return Files.notExists(app, LinkOption.NOFOLLOW_LINKS) ? 0 : -1;
    } catch (IOException | SecurityException failure) {
      Slog.w("RemoveAppExecutor", "Package removal failed: " + failure);
      return -1;
    }
  }
}
