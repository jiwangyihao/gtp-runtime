package io.github.community.gtp.runtime;

import io.github.community.gtp.community.CommunityProtocol;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.json.JSONArray;
import org.json.JSONObject;

/** The one on-disk configuration, serialized across both threads and host processes. */
final class PackStoreState {
  private static final Object PROCESS_LOCK = new Object();
  private static final String SAMPLE_SOURCE_ID = "official-samples";
  static final String SAMPLE_SOURCE_URL =
      "https://raw.githubusercontent.com/jiwangyihao/gtp-runtime/main/packs/index.json";
  private final File directory;
  private final File configuration;

  interface Operation<T> { T run(Transaction transaction) throws Exception; }
  interface FailureCleanup { void run() throws Exception; }

  final class Transaction {
    final JSONObject state;
    boolean saved;
    private Transaction(JSONObject state) { this.state = state; }
    void save() throws Exception { write(state); saved = true; }
  }

  PackStoreState(File directory) {
    this.directory = directory;
    configuration = new File(directory, "configuration-v2.json");
  }

  <T> T access(Operation<T> operation) throws Exception { return access(operation, null); }

  <T> T access(Operation<T> operation, FailureCleanup cleanup) throws Exception {
    synchronized (PROCESS_LOCK) {
      if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory())
        throw new IllegalStateException("无法创建社区配置目录");
      try (RandomAccessFile lockFile = new RandomAccessFile(new File(directory, "configuration.lock"), "rw");
          FileLock lock = lockFile.getChannel().lock()) {
        try {
          return operation.run(new Transaction(readState()));
        } catch (Exception error) {
          if (cleanup != null) {
            try { cleanup.run(); } catch (Exception failure) { error.addSuppressed(failure); }
          }
          throw error;
        }
      }
    }
  }

  private JSONObject readState() throws Exception {
    File input = existing(configuration);
    boolean changed = input == null;
    if (input == null) input = existing(new File(directory, "configuration-v1.json"));
    JSONObject state = input == null ? CommunityProtocol.emptyState() : read(input);
    if ("gtp.community-configuration/v1".equals(state.optString("schema"))) {
      state = CommunityProtocol.migrateState(state);
      changed = true;
    } else {
      CommunityProtocol.schema(state, "gtp.community-configuration/v2");
    }
    state.getJSONArray("sources");
    state.getJSONArray("installed");
    state.getJSONArray("assignments");
    if (!state.optBoolean("sampleSourceConfigured")) {
      JSONArray sources = state.getJSONArray("sources");
      boolean present = false;
      for (int i = 0; i < sources.length(); i++) {
        JSONObject source = sources.getJSONObject(i);
        if (SAMPLE_SOURCE_ID.equals(source.optString("id"))
            || SAMPLE_SOURCE_URL.equals(source.optString("url"))) present = true;
      }
      if (!present) sources.put(new JSONObject().put("id", SAMPLE_SOURCE_ID).put("name", "官方示例来源")
          .put("url", SAMPLE_SOURCE_URL).put("enabled", true).put("cache", new JSONArray())
          .put("lastSuccess", 0).put("lastError", ""));
      state.put("sampleSourceConfigured", true);
      changed = true;
    }
    // Legacy AtomicFile backups take precedence over the interrupted main write.
    if (input != null && input.getName().endsWith(".bak")) changed = true;
    if (changed) write(state);
    return state;
  }

  private static File existing(File file) {
    File backup = new File(file.getPath() + ".bak");
    return backup.isFile() ? backup : file.isFile() ? file : null;
  }

  private static JSONObject read(File file) throws Exception {
    if (file.length() > CommunityProtocol.MAX_JSON_BYTES)
      throw new IllegalArgumentException("社区配置超过允许大小");
    try (FileInputStream input = new FileInputStream(file)) {
      return CommunityProtocol.json(GtpPackFiles.read(input, CommunityProtocol.MAX_JSON_BYTES));
    }
  }

  private void write(JSONObject state) throws Exception {
    byte[] bytes = state.toString().getBytes(StandardCharsets.UTF_8);
    if (bytes.length > CommunityProtocol.MAX_JSON_BYTES)
      throw new IllegalArgumentException("社区配置超过允许大小");
    File temporary = File.createTempFile("configuration-", ".tmp", directory);
    try {
      try (FileOutputStream output = new FileOutputStream(temporary)) {
        output.write(bytes);
        output.getFD().sync();
      }
      Files.move(temporary.toPath(), configuration.toPath(),
          StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      Files.deleteIfExists(new File(configuration.getPath() + ".bak").toPath());
    } finally {
      Files.deleteIfExists(temporary.toPath());
    }
  }
}
