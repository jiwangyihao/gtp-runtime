// SPDX-License-Identifier: GPL-3.0-only
package com.hello.sandbox.core.system.pm.installer;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** The old deleteDir count cannot distinguish a partial traversal from success. */
final class UninstallFiles {
  private UninstallFiles() {}

  static void remove(Path path) throws IOException {
    if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
      try (DirectoryStream<Path> children = Files.newDirectoryStream(path)) {
        for (Path child : children) remove(child);
      }
    }
    Files.deleteIfExists(path);
    if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException("Removal not confirmed: " + path);
    }
  }
}
