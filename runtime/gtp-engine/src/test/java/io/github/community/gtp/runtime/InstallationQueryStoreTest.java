// SPDX-License-Identifier: GPL-3.0-only
package io.github.community.gtp.runtime;

import static org.junit.Assert.*;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Permission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class InstallationQueryStoreTest {
  @Rule public TemporaryFolder temp = new TemporaryFolder();
  private static final String PKG = "sample.game";
  private File data() { return temp.getRoot(); }
  private Path path(int user) { return InstallationQueryStore.root(data()).resolve("" + user).resolve(PKG + ".json"); }
  private void install(int user, long version) throws Exception {
    try (InstallationQueryStore.Mutation mutation = InstallationQueryStore.begin(data(), user, PKG)) {
      mutation.commit(new InstallationQueryStore.Facts(version, "v" + version, user * 100000 + 10001,
          true, Collections.singletonList(String.join("", Collections.nCopies(64, "a")))));
    }
  }
  private JSONObject query(int user) { return InstallationQueryStore.query(data(), user, PKG); }

  @Test public void realPersistedRecordsAreTupleScoped() throws Exception {
    install(0, 7); install(1, 9);
    assertEquals(7, query(0).getJSONObject("record").getLong("versionCode"));
    assertEquals(9, query(1).getJSONObject("record").getLong("versionCode"));
    assertEquals(10001, query(0).getJSONObject("record").getInt("virtualUid"));
    assertTrue(query(1).getJSONObject("record").getBoolean("officialHookEnabled"));
  }

  @Test public void missingIsUnknownAndDoesNotCreateAnyFiles() throws Exception {
    assertEquals("unknown", query(0).getString("status"));
    assertEquals("isolated_record_missing", query(0).getString("reason"));
    assertArrayEquals(new String[0], data().list());
  }

  @Test public void reservedAndInvalidUsersAreRejectedBeforeAnyPathAccess() throws Exception {
    for (int user : new int[]{2, -1, Integer.MIN_VALUE, 21474, Integer.MAX_VALUE}) {
      assertEquals("rejected", InstallationQueryStore.query(null, user, PKG).getString("status"));
    }
    for (String pkg : new String[]{"../sample.game", "sample/game", "", null}) {
      assertEquals("rejected", InstallationQueryStore.query(null, 0, pkg).getString("status"));
    }
  }

  @Test public void onlyCommittedRemovalMeansNotInstalled() throws Exception {
    install(0, 1);
    try (InstallationQueryStore.Mutation mutation = InstallationQueryStore.begin(data(), 0, PKG)) {
      mutation.commit(null);
    }
    assertEquals("not_installed", query(0).getString("status"));
    assertFalse(query(0).getJSONObject("record").getBoolean("installed"));
  }

  @Test public void writerIsBusyAndAbandonedMutationInvalidatesOldSuccess() throws Exception {
    install(0, 1);
    String generation = query(0).getJSONObject("record").getString("generation");
    try (InstallationQueryStore.Mutation mutation = InstallationQueryStore.begin(data(), 0, PKG)) {
      assertEquals("busy", query(0).getString("status"));
    }
    assertEquals("interrupted_transaction", query(0).getString("reason"));
    install(0, 2);
    assertNotEquals(generation, query(0).getJSONObject("record").getString("generation"));
    assertEquals(2, query(0).getJSONObject("record").getLong("versionCode"));
  }

  @Test public void corruptionTruncationAndOversizeAreUnknownWithoutRepair() throws Exception {
    install(0, 1);
    byte[] encoded = Files.readAllBytes(path(0));
    encoded[encoded.length - 2] ^= 1;
    for (byte[] broken : new byte[][]{encoded, new byte[]{'{', '}'}, new byte[65537]}) {
      Files.write(path(0), broken);
      assertEquals("unknown", query(0).getString("status"));
      assertArrayEquals(broken, Files.readAllBytes(path(0)));
    }
  }

  @Test public void wrongScopeAndUnsupportedVersionCannotBecomeFacts() throws Exception {
    install(0, 1);
    byte[] encoded = Files.readAllBytes(path(0));
    Files.createDirectories(path(1).getParent());
    Files.write(path(1), encoded);
    assertEquals("unknown", query(1).getString("status"));
    String row = new String(encoded, 65, encoded.length - 65, StandardCharsets.UTF_8);
    row = new JSONObject(row).put("schemaVersion", 99).toString();
    byte[] body = row.getBytes(StandardCharsets.UTF_8);
    java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
    StringBuilder hex = new StringBuilder();
    for (byte b : digest.digest(body)) hex.append(String.format("%02x", b & 255));
    Files.write(path(0), (hex + "\n" + row).getBytes(StandardCharsets.UTF_8));
    assertEquals("unknown", query(0).getString("status"));
  }

  @Test public void symlinkDoesNotReadAnotherScope() throws Exception {
    install(1, 1);
    install(0, 1);
    Files.delete(path(0));
    Files.createSymbolicLink(path(0), path(1));
    assertEquals("unknown", query(0).getString("status"));
  }

  @Test public void invalidFactsLeaveUnknownNotAFalseSuccess() throws Exception {
    try (InstallationQueryStore.Mutation mutation = InstallationQueryStore.begin(data(), 0, PKG)) {
      assertThrows(IOException.class, () -> mutation.commit(new InstallationQueryStore.Facts(
          1, "v1", 110001, true, Collections.singletonList("not-a-signature"))));
    }
    assertEquals("unknown", query(0).getString("status"));
  }

  @SuppressWarnings("removal")
  @Test public void coldReadCannotOpenSharedRegistryOtherUsersOrWrite() throws Exception {
    org.junit.Assume.assumeTrue("JDK 21/22 with -Djava.security.manager=allow required for access tracing",
        "allow".equals(System.getProperty("java.security.manager")));
    install(0, 7); install(1, 9);
    Path poison = InstallationQueryStore.root(data()).resolve("2").resolve(PKG + ".json");
    Files.createDirectories(poison.getParent());
    Files.write(poison, new byte[]{'x'});
    Path shared = data().toPath().resolve("sandbox/data/app/sample.game/package.conf");
    Files.createDirectories(shared.getParent()); Files.write(shared, new byte[]{'x'});
    byte[] before = Files.readAllBytes(path(0));
    java.nio.file.attribute.FileTime modified = Files.getLastModifiedTime(path(0));
    List<String> reads = new ArrayList<>(), denied = new ArrayList<>();
    String base = data().getAbsolutePath();
    List<String> allowed = Arrays.asList(base + "/files", InstallationQueryStore.root(data()).toString(),
        path(0).getParent().toString(), path(0).getParent().resolve(InstallationQueryStore.USER_EPOCH).toString(), path(0).toString());
    SecurityManager previous = System.getSecurityManager();
    System.setSecurityManager(new SecurityManager() {
      @Override public void checkPermission(Permission permission) {}
      @Override public void checkRead(String file) {
        if (file.startsWith(base)) {
          reads.add(file);
          if (!allowed.contains(file)) { denied.add("read:" + file); throw new SecurityException(file); }
        }
      }
      @Override public void checkWrite(String file) { if (file.startsWith(base)) { denied.add("write:" + file); throw new SecurityException(file); } }
      @Override public void checkDelete(String file) { if (file.startsWith(base)) { denied.add("delete:" + file); throw new SecurityException(file); } }
    });
    JSONObject result;
    try { result = query(0); }
    finally { System.setSecurityManager(previous); }
    assertEquals("installed", result.getString("status"));
    assertTrue(denied.toString(), denied.isEmpty());
    assertTrue(reads.contains(path(0).toString()));
    assertArrayEquals(before, Files.readAllBytes(path(0)));
    assertEquals(modified, Files.getLastModifiedTime(path(0)));
    System.out.println("COLD_READ_GUARD allowed=" + reads + " denied=" + denied);
  }

  @Test public void pathReplacementAfterOldRowReadCannotReturnOldInstalled() throws Exception {
    install(0, 1);
    JSONObject result = duringSecondPathOpen(() -> install(0, 2));
    assertEquals("busy", result.getString("status"));
    assertEquals(2, query(0).getJSONObject("record").getInt("versionCode"));
  }

  @Test public void epochChangeAfterOldRowReadCannotReturnOldInstalled() throws Exception {
    install(0, 1);
    JSONObject result = duringSecondPathOpen(() -> InstallationQueryStore.invalidateUser(data(), 0));
    assertEquals("busy", result.getString("status"));
    assertEquals("user_generation_changed", query(0).getString("reason"));
    install(0, 3);
    assertEquals(3, query(0).getJSONObject("record").getInt("versionCode"));
  }

  @Test public void lateOldWriterCannotOverwriteTheNewUserEpoch() throws Exception {
    install(0, 1);
    try (InstallationQueryStore.Mutation old = InstallationQueryStore.begin(data(), 0, PKG)) {
      InstallationQueryStore.invalidateUser(data(), 0);
      install(0, 9);
      assertThrows(IOException.class, () -> old.commit(new InstallationQueryStore.Facts(
          1, "old", 10001, true, Collections.singletonList(String.join("", Collections.nCopies(64, "a"))))));
    }
    assertEquals(9, query(0).getJSONObject("record").getInt("versionCode"));
  }

  private interface Interleaving { void run() throws Exception; }
  @SuppressWarnings("removal") private JSONObject duringSecondPathOpen(Interleaving action) throws Exception {
    org.junit.Assume.assumeTrue("allow".equals(System.getProperty("java.security.manager")));
    SecurityManager previous = System.getSecurityManager();
    int[] opens = {0};
    String record = path(0).toString();
    System.setSecurityManager(new SecurityManager() {
      @Override public void checkPermission(Permission permission) {}
      @Override public void checkRead(String file) {
        if (record.equals(file) && ++opens[0] == 2) {
          try { action.run(); } catch (Exception e) { throw new AssertionError(e); }
        }
      }
    });
    JSONObject result;
    try { result = query(0); }
    finally { System.setSecurityManager(previous); }
    assertTrue("current pathname must be reopened", opens[0] >= 2);
    return result;
  }
}
