package io.github.community.gtp.runtime;

import static org.junit.Assert.*;

import io.github.community.gtp.community.CommunityProtocol;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PackStoreStateTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  private static JSONObject state() throws Exception {
    return CommunityProtocol.emptyState().put("sampleSourceConfigured", true);
  }

  private static void save(File directory, String name, JSONObject state) throws Exception {
    Files.write(new File(directory, name).toPath(), state.toString().getBytes(StandardCharsets.UTF_8));
  }

  @Test public void readsPreserveSpaceTwoAssignmentsAndDoNotRewriteExistingConfiguration() throws Exception {
    File directory = temporary.newFolder();
    JSONObject initial = state().put("directAssignments", new JSONArray().put(new JSONObject()
        .put("packageName", "example.Direct").put("enabled", false).put("packKeys", new JSONArray().put("direct-pin"))));
    initial.getJSONArray("assignments").put(new JSONObject().put("userId", 2).put("packageName", "example.Virtual")
        .put("packKeys", new JSONArray().put("space-two-pin")));
    initial.getJSONArray("sources").put(new JSONObject().put("id", "local-source").put("cache", new JSONArray().put("cached-pin")));
    save(directory, "configuration-v2.json", initial);
    File file = new File(directory, "configuration-v2.json");
    FileTime originalTime = FileTime.fromMillis(123456000);
    Files.setLastModifiedTime(file.toPath(), originalTime);
    byte[] originalBytes = Files.readAllBytes(file.toPath());
    for (int i = 0; i < 3; i++) {
      new PackStoreState(directory).access(transaction -> {
        assertEquals("space-two-pin", transaction.state.getJSONArray("assignments").getJSONObject(0).getJSONArray("packKeys").getString(0));
        assertEquals(2, transaction.state.getJSONArray("assignments").getJSONObject(0).getInt("userId"));
        assertFalse(transaction.state.getJSONArray("directAssignments").getJSONObject(0).getBoolean("enabled"));
        return null;
      });
    }
    assertEquals(originalTime, Files.getLastModifiedTime(file.toPath()));
    assertArrayEquals(originalBytes, Files.readAllBytes(file.toPath()));
  }

  @Test public void v1MigrationPreservesModulePinsPendingSpaceTwoScopesAndArtifactBytes() throws Exception {
    File directory = temporary.newFolder();
    File artifacts = new File(directory, "artifacts");
    assertTrue(artifacts.mkdir());
    byte[] bytes = "original executable bytes".getBytes(StandardCharsets.UTF_8);
    String sha = CommunityProtocol.sha256(bytes);
    File artifact = new File(artifacts, sha + ".apk");
    Files.write(artifact.toPath(), bytes);
    JSONObject initial = state().put("schema", "gtp.community-configuration/v1").put("schemaVersion", 1);
    JSONObject pin = new JSONObject().put("type", "module").put("key", "module-pin").put("file", artifact.getName()).put("sha256", sha);
    initial.getJSONArray("installed").put(pin);
    initial.getJSONObject("pendingModuleScopes").put("example.Module", new JSONArray().put("2:example.Virtual"));
    save(directory, "configuration-v1.json", initial);
    new PackStoreState(directory).access(transaction -> {
      assertEquals("gtp.community-configuration/v2", transaction.state.getString("schema"));
      assertEquals("module-pin", transaction.state.getJSONArray("installed").getJSONObject(0).getString("key"));
      assertEquals(artifact.getName(), transaction.state.getJSONArray("installed").getJSONObject(0).getString("file"));
      assertEquals("2:example.Virtual", transaction.state.getJSONObject("pendingModuleScopes").getJSONArray("example.Module").getString(0));
      return null;
    });
    assertArrayEquals(bytes, Files.readAllBytes(artifact.toPath()));
    assertTrue(new File(directory, "configuration-v2.json").isFile());
    assertTrue(new File(directory, "configuration-v1.json").isFile());
  }

  @Test public void interruptedLegacyAtomicWriteRecoversBackupBeforeFurtherUpdates() throws Exception {
    File directory = temporary.newFolder();
    JSONObject prior = state().put("directAssignments", new JSONArray().put(new JSONObject()
        .put("packageName", "example.Game").put("enabled", false).put("packKeys", new JSONArray().put("pinned"))));
    save(directory, "configuration-v2.json.bak", prior);
    Files.write(new File(directory, "configuration-v2.json").toPath(), "broken".getBytes(StandardCharsets.UTF_8));
    PackStoreState store = new PackStoreState(directory);
    store.access(transaction -> {
      transaction.state.getJSONArray("assignments").put(new JSONObject().put("userId", 2).put("packageName", "example.Virtual"));
      transaction.save();
      return null;
    });
    new PackStoreState(directory).access(transaction -> {
      assertEquals("pinned", transaction.state.getJSONArray("directAssignments").getJSONObject(0).getJSONArray("packKeys").getString(0));
      assertEquals("example.Virtual", transaction.state.getJSONArray("assignments").getJSONObject(0).getString("packageName"));
      return null;
    });
    assertFalse(new File(directory, "configuration-v2.json.bak").exists());
  }

  @Test public void failedMutationDoesNotPublishPartialSelections() throws Exception {
    File directory = temporary.newFolder();
    save(directory, "configuration-v2.json", state());
    byte[] before = Files.readAllBytes(new File(directory, "configuration-v2.json").toPath());
    PackStoreState store = new PackStoreState(directory);
    assertThrows(IllegalArgumentException.class, () -> store.access(transaction -> {
      transaction.state.put("directAssignments", new JSONArray().put(new JSONObject().put("packageName", "example.Game")));
      throw new IllegalArgumentException("validation failed");
    }));
    assertArrayEquals(before, Files.readAllBytes(new File(directory, "configuration-v2.json").toPath()));
  }

  @Test public void failureCleanupAlsoHoldsLockWhenConfigurationCannotBeRead() throws Exception {
    File directory = temporary.newFolder();
    Files.write(new File(directory, "configuration-v2.json").toPath(), "{}".getBytes(StandardCharsets.UTF_8));
    boolean[] cleaned = {false};
    assertThrows(Exception.class, () -> new PackStoreState(directory).access(transaction -> null, () -> {
      try (RandomAccessFile file = new RandomAccessFile(new File(directory, "configuration.lock"), "rw")) {
        assertThrows(OverlappingFileLockException.class, () -> file.getChannel().tryLock());
      }
      cleaned[0] = true;
    }));
    assertTrue(cleaned[0]);
    assertEquals("{}", new String(Files.readAllBytes(new File(directory, "configuration-v2.json").toPath()), StandardCharsets.UTF_8));
  }

  @Test public void concurrentProcessesKeepBothVirtualAndDirectSelections() throws Exception {
    File directory = temporary.newFolder();
    save(directory, "configuration-v2.json", state());
    CountDownLatch locked = new CountDownLatch(1), release = new CountDownLatch(1);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    Process child = null;
    Future<?> writer = executor.submit(() -> {
      try {
        new PackStoreState(directory).access(transaction -> {
          transaction.state.getJSONArray("assignments").put(new JSONObject()
              .put("userId", 2).put("packageName", "example.Virtual").put("packKeys", new JSONArray().put("virtual-pin")));
          locked.countDown();
          if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("release timed out");
          transaction.save();
          return null;
        });
      } catch (Exception error) {
        throw new RuntimeException(error);
      }
    });
    try {
      assertTrue(locked.await(5, TimeUnit.SECONDS));
      child = new ProcessBuilder(new File(System.getProperty("java.home"), "bin/java").getPath(),
          "-cp", workerClasspath(), ConcurrentWriter.class.getName(), directory.getPath()).redirectErrorStream(true).start();
      try (BufferedReader output = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8))) {
        assertEquals("BLOCKED", output.readLine());
        release.countDown();
        assertTrue(child.waitFor(5, TimeUnit.SECONDS));
        assertEquals(0, child.exitValue());
      }
      writer.get(5, TimeUnit.SECONDS);
      new PackStoreState(directory).access(transaction -> {
        JSONObject virtual = transaction.state.getJSONArray("assignments").getJSONObject(0);
        assertEquals(2, virtual.getInt("userId"));
        assertEquals("virtual-pin", virtual.getJSONArray("packKeys").getString(0));
        JSONObject direct = transaction.state.getJSONArray("directAssignments").getJSONObject(0);
        assertEquals("example.Direct", direct.getString("packageName"));
        assertEquals("direct-pin", direct.getJSONArray("packKeys").getString(0));
        return null;
      });
    } finally {
      release.countDown();
      if (child != null && child.isAlive()) child.destroyForcibly();
      executor.shutdownNow();
      assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
    }
  }

  private static String workerClasspath() throws Exception {
    Set<String> paths = new LinkedHashSet<>();
    for (Class<?> type : new Class<?>[]{ConcurrentWriter.class, PackStoreState.class, CommunityProtocol.class,
        JSONObject.class, Class.forName("io.github.community.gtp.translation.TranslationRule"), org.junit.Assert.class})
      paths.add(new File(type.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath());
    return String.join(File.pathSeparator, paths);
  }

  /** Separate JVM proves the lock is an OS lock, not just a process-local monitor. */
  public static final class ConcurrentWriter {
    public static void main(String[] args) throws Exception {
      File directory = new File(args[0]);
      try (RandomAccessFile file = new RandomAccessFile(new File(directory, "configuration.lock"), "rw")) {
        FileLock lock = file.getChannel().tryLock();
        if (lock != null) {
          lock.release();
          throw new IllegalStateException("configuration transaction was not locked");
        }
      }
      System.out.println("BLOCKED");
      System.out.flush();
      new PackStoreState(directory).access(transaction -> {
        transaction.state.put("directAssignments", new JSONArray().put(new JSONObject()
            .put("packageName", "example.Direct").put("enabled", false).put("packKeys", new JSONArray().put("direct-pin"))));
        transaction.save();
        return null;
      });
    }
  }
}
