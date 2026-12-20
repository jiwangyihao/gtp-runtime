// SPDX-License-Identifier: GPL-3.0-only
package com.hello.sandbox.core.system.pm;

import static org.junit.Assert.*;
import com.hello.sandbox.entity.pm.PackageInstallation;
import io.github.community.gtp.runtime.InstallationQueryStore;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class InstallationQueryPublisherTest {
  @Rule public TemporaryFolder temp = new TemporaryFolder();
  private static final String PKG = "sample.game";
  private PackageInstallation installation(int user, int version, boolean hook) {
    PackageInstallation record = new PackageInstallation();
    record.packageName = PKG; record.userId = user; record.versionCode = version;
    record.versionName = "1." + version; record.virtualUid = user * 100000 + 10001;
    record.officialHookEnabled = hook;
    record.signatureSha256.add(String.join("", Collections.nCopies(64, "b")));
    return record;
  }
  private JSONObject query(int user) { return InstallationQueryStore.query(temp.getRoot(), user, PKG); }

  @Test public void normalTransactionPublishesRealPackageInstallationRecordsAndSkips2() throws Exception {
    try (InstallationQueryPublisher publisher = InstallationQueryPublisher.begin(temp.getRoot(), PKG, Arrays.asList(0, 1, 2), 0)) {
      assertEquals("busy", query(0).getString("status"));
      publisher.publish(user -> { assertNotEquals(2, user); return installation(user, 7 + user, true); });
    }
    assertEquals(7, query(0).getJSONObject("record").getInt("versionCode"));
    assertEquals(8, query(1).getJSONObject("record").getInt("versionCode"));
    assertFalse(Files.exists(InstallationQueryStore.root(temp.getRoot()).resolve("2")));
  }

  @Test public void hookUpdateAndSuccessfulRemovalArePersisted() throws Exception {
    for (boolean hook : new boolean[]{true, false}) {
      try (InstallationQueryPublisher publisher = InstallationQueryPublisher.begin(temp.getRoot(), PKG, Collections.emptyList(), 1)) {
        publisher.publish(1, installation(1, 9, hook));
      }
      assertEquals(hook, query(1).getJSONObject("record").getBoolean("officialHookEnabled"));
    }
    try (InstallationQueryPublisher publisher = InstallationQueryPublisher.begin(temp.getRoot(), PKG, Collections.singletonList(1), 1)) {
      assertTrue(publisher.publishRemoval(1));
    }
    assertEquals("not_installed", query(1).getString("status"));
  }

  @Test public void missingSourceCannotInventOrReviveARemoval() throws Exception {
    try (InstallationQueryPublisher publisher = InstallationQueryPublisher.begin(temp.getRoot(), PKG, Arrays.asList(0, 1), 3)) {
      assertTrue(publisher.publish(0, installation(0, 7, true)));
      assertTrue(publisher.publishRemoval(1));
      // User 3's transaction is interrupted before it can publish any fact.
    }
    try (InstallationQueryPublisher publisher = InstallationQueryPublisher.existing(temp.getRoot(), PKG)) {
      publisher.publish(user -> null);
    }
    assertEquals("unknown", query(0).getString("status"));
    assertEquals("not_installed", query(1).getString("status"));
    assertEquals("unknown", query(3).getString("status"));
    InstallationQueryStore.invalidateUser(temp.getRoot(), 1);
    try (InstallationQueryPublisher publisher = InstallationQueryPublisher.existing(temp.getRoot(), PKG)) {
      publisher.publish(user -> null);
    }
    assertEquals("unknown", query(1).getString("status"));
  }

  @Test public void reloadCannotBackfillLegacySharedMetadata() throws Exception {
    try (InstallationQueryPublisher publisher = InstallationQueryPublisher.existing(temp.getRoot(), PKG)) {
      publisher.publish(user -> { throw new AssertionError("legacy must not be read"); });
    }
    assertEquals("unknown", query(0).getString("status"));
    assertArrayEquals(new String[0], temp.getRoot().list());
  }

  @Test public void reloadUpdatesOnlyAlreadyMaintainedNon2Views() throws Exception {
    try (InstallationQueryPublisher publisher = InstallationQueryPublisher.begin(temp.getRoot(), PKG, Collections.emptyList(), 0)) {
      publisher.publish(0, installation(0, 1, true));
    }
    try (InstallationQueryPublisher publisher = InstallationQueryPublisher.existing(temp.getRoot(), PKG)) {
      publisher.publish(user -> { assertEquals(0, user); return installation(user, 2, false); });
    }
    assertEquals(2, query(0).getJSONObject("record").getInt("versionCode"));
    assertEquals("unknown", query(1).getString("status"));
  }

  @Test public void failedSourceTransactionDoesNotResurrectOldSuccess() throws Exception {
    try (InstallationQueryPublisher publisher = InstallationQueryPublisher.begin(temp.getRoot(), PKG, Collections.emptyList(), 0)) {
      publisher.publish(0, installation(0, 1, true));
    }
    try (InstallationQueryPublisher ignored = InstallationQueryPublisher.begin(temp.getRoot(), PKG, Collections.singletonList(0), 0)) {}
    assertEquals("interrupted_transaction", query(0).getString("reason"));
  }

  @Test public void wrongTupleCannotBePublished() throws Exception {
    try (InstallationQueryPublisher publisher = InstallationQueryPublisher.begin(temp.getRoot(), PKG, Collections.emptyList(), 0)) {
      PackageInstallation wrong = installation(0, 1, true); wrong.packageName = "other.game";
      assertFalse(publisher.publish(0, wrong));
    }
    assertEquals("unknown", query(0).getString("status"));
  }
}
