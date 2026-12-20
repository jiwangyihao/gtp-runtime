// SPDX-License-Identifier: GPL-3.0-only
package com.hello.sandbox.core.system.pm;

import com.hello.sandbox.entity.pm.PackageInstallation;
import io.github.community.gtp.runtime.InstallationQueryStore;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

/** Writer-only adapter. All source mutations are serialized by the PM install lock. */
public final class InstallationQueryPublisher implements AutoCloseable {
  private static final ThreadLocal<Set<String>> ACTIVE = ThreadLocal.withInitial(HashSet::new);
  private final Map<Integer, InstallationQueryStore.Mutation> mutations = new TreeMap<>();
  private final Set<Integer> priorRemovals = new HashSet<>();
  private final String packageName;
  private final String ownerKey;
  private final boolean owner;
  private InstallationQueryPublisher(File dataDir, String packageName, boolean owner) {
    this.packageName = packageName;
    this.ownerKey = key(dataDir, packageName);
    this.owner = owner;
  }

  private static String key(File dataDir, String pkg) { return InstallationQueryStore.root(dataDir).toAbsolutePath().normalize() + ":" + pkg; }
  public static boolean isActive(File dataDir, String pkg) { return ACTIVE.get().contains(key(dataDir, pkg)); }

  public static InstallationQueryPublisher begin(File dataDir, String pkg, Collection<Integer> users, int newUser) {
    TreeSet<Integer> scopes = new TreeSet<>();
    for (int user : users) if (InstallationQueryStore.allowedUser(user)) scopes.add(user);
    if (InstallationQueryStore.allowedUser(newUser)) scopes.add(newUser);
    return open(dataDir, pkg, scopes);
  }

  /** Reload never backfills legacy tuples and never opens a second mutation during an outer install. */
  public static InstallationQueryPublisher existing(File dataDir, String pkg) {
    if (isActive(dataDir, pkg)) return new InstallationQueryPublisher(dataDir, pkg, false);
    TreeSet<Integer> scopes = new TreeSet<>();
    Path root = InstallationQueryStore.root(dataDir);
    if (Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
      try (java.nio.file.DirectoryStream<Path> dirs = Files.newDirectoryStream(root)) {
        for (Path dir : dirs) {
          String name = dir.getFileName().toString();
          if (!name.matches("0|[1-9][0-9]{0,4}")) continue;
          int user = Integer.parseInt(name);
          if (!InstallationQueryStore.allowedUser(user)) continue;
          if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) continue;
          if (Files.exists(dir.resolve(pkg + ".json"), LinkOption.NOFOLLOW_LINKS)) scopes.add(user);
        }
      } catch (IOException | RuntimeException e) { throw new InvalidationException("cannot enumerate existing query views", e); }
    }
    return open(dataDir, pkg, scopes);
  }

  private static InstallationQueryPublisher open(File dataDir, String pkg, Collection<Integer> scopes) {
    if (isActive(dataDir, pkg)) return new InstallationQueryPublisher(dataDir, pkg, false);
    InstallationQueryPublisher publisher = new InstallationQueryPublisher(dataDir, pkg, true);
    ACTIVE.get().add(publisher.ownerKey);
    try {
      for (int user : scopes) {
        org.json.JSONObject observation = InstallationQueryStore.query(dataDir, user, pkg);
        String status = observation.optString("status"), reason = observation.optString("reason");
        if ("not_installed".equals(status)) publisher.priorRemovals.add(user);
        // An unreadable record may hide an old success. Only a proven unusable view is optional.
        boolean oldKnownFact = !("unknown".equals(status) && ("isolated_record_missing".equals(reason)
            || "user_generation_changed".equals(reason) || "interrupted_transaction".equals(reason)));
        try { publisher.mutations.put(user, InstallationQueryStore.begin(dataDir, user, pkg)); }
        catch (IOException | RuntimeException e) {
          if (oldKnownFact) throw new InvalidationException("cannot invalidate known query fact before changing source", e);
          report("query view unavailable for previously unknown tuple", e);
        }
      }
      return publisher;
    } catch (RuntimeException e) {
      publisher.close();
      throw e;
    }
  }

  public void publish(IntFunction<PackageInstallation> installations) {
    publishIf(user -> true, installations);
  }

  /** Skipped views close uncommitted: neither an installation nor a confirmed removal. */
  void publishIf(IntPredicate visible, IntFunction<PackageInstallation> installations) {
    for (int user : mutations.keySet()) {
      try {
        if (visible.test(user)) publish(user, installations.apply(user));
      }
      catch (RuntimeException e) { report("installation query callback failed", e); }
    }
  }

  public boolean publish(int user, PackageInstallation installation) {
    // A missing source row can preserve a verified tombstone, never create one.
    if (installation == null && !priorRemovals.contains(user)) return false;
    return commit(user, installation);
  }

  boolean publishRemoval(int user) {
    return commit(user, null);
  }

  private boolean commit(int user, PackageInstallation installation) {
    InstallationQueryStore.Mutation mutation = mutations.get(user);
    if (mutation == null) return false;
    try {
      if (installation != null && (installation.userId != user || !packageName.equals(installation.packageName))) {
        throw new IllegalArgumentException("wrong query scope");
      }
      mutation.commit(installation == null ? null : new InstallationQueryStore.Facts(
          installation.versionCode, installation.versionName, installation.virtualUid,
          installation.officialHookEnabled, installation.signatureSha256));
      return true;
    } catch (IOException | RuntimeException e) {
      report("installation query commit unavailable", e);
      return false;
    }
  }

  private static void report(String message, Exception e) { System.err.println(message + ": " + e.getClass().getSimpleName()); }

  @Override public void close() {
    try {
      for (InstallationQueryStore.Mutation mutation : mutations.values()) {
        try { mutation.close(); }
        catch (IOException | RuntimeException e) { report("installation query close failed", e); }
      }
    } finally { if (owner) ACTIVE.get().remove(ownerKey); }
  }

  public static final class InvalidationException extends IllegalStateException {
    private InvalidationException(String message, Exception cause) { super(message, cause); }
  }
}
