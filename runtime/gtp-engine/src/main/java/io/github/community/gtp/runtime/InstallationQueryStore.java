// SPDX-License-Identifier: GPL-3.0-only
package io.github.community.gtp.runtime;

import io.github.community.gtp.community.CommunityProtocol;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Isolated persisted installation facts, not the shared registry or a live PM query. */
public final class InstallationQueryStore {
  public static final String DIRECTORY = "gtp-installation-query-v1";
  public static final int MAX_USER_ID = 21473;
  private static final int MAX_BYTES = 65536;
  public static final String USER_EPOCH = ".user-epoch";
  private static final Set<Mutation> OWNED = ConcurrentHashMap.newKeySet();
  private static final ReentrantLock PROBES = new ReentrantLock();
  private InstallationQueryStore() {}

  public static boolean allowedUser(int userId) {
    return userId >= 0 && userId <= MAX_USER_ID && userId != 2;
  }

  public static void validateScope(int userId, String packageName) {
    if (!allowedUser(userId)) throw new IllegalArgumentException("explicit non-2 virtualUserId required");
    if (packageName == null || packageName.length() > 255) throw new IllegalArgumentException("invalid packageName");
    CommunityProtocol.validatePackage(packageName);
  }

  public static Path root(File privateDataDir) {
    return privateDataDir.toPath().resolve("files").resolve(DIRECTORY);
  }

  private static Path record(File privateDataDir, int userId, String packageName) throws IOException {
    validateScope(userId, packageName); // Must precede even path metadata reads.
    Path root = root(privateDataDir);
    Path user = root.resolve(Integer.toString(userId));
    // No directory listing, symlink traversal, registry fallback, mkdir or recovery on reads.
    for (Path dir : new Path[]{root.getParent(), root, user}) {
      if (Files.isSymbolicLink(dir)) throw new IOException("symbolic link in query path");
    }
    return user.resolve(packageName + ".json");
  }

  public static JSONObject query(File privateDataDir, int userId, String packageName) {
    try {
      validateScope(userId, packageName);
    } catch (IllegalArgumentException e) {
      return result("rejected", "invalid_scope", userId, packageName, null);
    }
    try {
      Path path = record(privateDataDir, userId, packageName);
      String epoch = readEpoch(path.getParent());
      byte[] encoded = read(path, MAX_BYTES);
      if (encoded.length < 67 || encoded[64] != '\n' || !digest(encoded, 65, encoded.length - 65).equals(
          new String(encoded, 0, 64, StandardCharsets.US_ASCII))) throw new IOException("record checksum mismatch");
      JSONObject row = new JSONObject(new String(encoded, 65, encoded.length - 65, StandardCharsets.UTF_8));
      if (integer(row, "schemaVersion") != 2 || integer(row, "userId") != userId
          || !packageName.equals(row.get("packageName"))) throw new IOException("unsupported or wrong scope");
      String generation = row.getString("generation");
      if (!UUID.fromString(generation).toString().equals(generation)) {
        throw new IOException("invalid generation");
      }
      if (!epoch.equals(row.getString("userEpoch"))) return result("unknown", "user_generation_changed", userId, packageName, null);
      boolean committed = flag(row, "committed");
      boolean active = flag(row, "active");
      if (committed && active) throw new IOException("committed writer still active");
      boolean installed = committed && flag(row, "installed");
      if (installed) validateFacts(row, userId);
      // A v2 removal is exactly the seven envelope fields plus installed=false, never install data.
      else if (committed && row.length() != 8) throw new IOException("invalid removal record");
      // The committed row becomes visible before close releases the writer lease.
      boolean liveWriter = writerAlive(path, generation);
      // A reader holds no lock. Reopen the current pathname to detect replacement of its old FD.
      byte[] currentHeader = readHeader(path);
      boolean sameHeader = true;
      for (int i = 0; i < 65; i++) if (encoded[i] != currentHeader[i]) { sameHeader = false; break; }
      if (!sameHeader || !epoch.equals(readEpoch(path.getParent()))) {
        return result("busy", "record_changed", userId, packageName, null);
      }
      if (liveWriter) return result("busy", "transaction_in_progress", userId, packageName, null);
      if (!committed) return result("unknown", "interrupted_transaction", userId, packageName, null);
      return result(installed ? "installed" : "not_installed", "committed_record", userId, packageName, row);
    } catch (NoSuchFileException e) {
      return result("unknown", "isolated_record_missing", userId, packageName, null);
    } catch (IOException | JSONException | IllegalArgumentException | SecurityException e) {
      return result("unknown", "isolated_record_unreadable", userId, packageName, null);
    }
  }

  private static Path leasePath(Path record, String generation) {
    return record.resolveSibling(record.getFileName() + "." + generation + ".lease");
  }

  private static Object leaseKey(Path path) throws IOException {
    BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    if (attributes.isSymbolicLink()) throw new IOException("symbolic writer lease");
    return attributes.fileKey(); // Optional: some providers only expose identity via isSameFile.
  }

  private static boolean writerAlive(Path record, String generation) throws IOException {
    Path path = leasePath(record, generation);
    if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return false;
    // Even closing a second descriptor after a failed tryLock drops our process's fcntl
    // lock. Check the inode, not the spelling or generation (including during reclamation).
    boolean probing = PROBES.tryLock();
    try {
      if (!OWNED.isEmpty()) {
        Object key = leaseKey(path);
        for (Mutation writer : OWNED) {
          if (!writer.ownership.isValid()) continue;
          if (key != null && writer.leaseKey != null ? key.equals(writer.leaseKey)
              : Files.isSameFile(path, writer.leasePath)) return true;
        }
      }
      // A local owner can answer even while another reader is probing an unrelated lease.
      if (!probing) throw new IOException("writer lease probe indeterminate");
      try (FileChannel lease = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
        try (FileLock probe = lease.tryLock(0, Long.MAX_VALUE, true)) { return probe == null; }
        catch (OverlappingFileLockException indeterminate) { throw new IOException("writer lease probe overlaps", indeterminate); }
      }
    } catch (NoSuchFileException interrupted) { return false; }
    finally { if (probing) PROBES.unlock(); }
  }

  private static String previousGeneration(Path path, int userId, String packageName) {
    try {
      byte[] bytes = read(path, MAX_BYTES);
      if (bytes.length < 67 || bytes[64] != '\n' || !digest(bytes, 65, bytes.length - 65).equals(
          new String(bytes, 0, 64, StandardCharsets.US_ASCII))) return null;
      JSONObject row = new JSONObject(new String(bytes, 65, bytes.length - 65, StandardCharsets.UTF_8));
      String generation = row.getString("generation");
      return row.getInt("userId") == userId && packageName.equals(row.getString("packageName"))
          && UUID.fromString(generation).toString().equals(generation) ? generation : null;
    } catch (IOException | JSONException | IllegalArgumentException | SecurityException ignored) { return null; }
  }

  private static void reclaimLeases(Path record, String currentGeneration) {
    String prefix = record.getFileName() + ".";
    try (java.nio.file.DirectoryStream<Path> leases = Files.newDirectoryStream(record.getParent(), prefix + "*.lease")) {
      for (Path lease : leases) {
        String name = lease.getFileName().toString();
        String generation = name.substring(prefix.length(), name.length() - ".lease".length());
        try {
          if (!generation.equals(currentGeneration) && UUID.fromString(generation).toString().equals(generation)
              && !writerAlive(record, generation)) Files.deleteIfExists(lease);
        } catch (IOException | RuntimeException unavailable) { /* Optional reclamation does not affect source commit. */ }
      }
    } catch (IOException | RuntimeException unavailable) { /* No cross-user scan or read-side recovery. */ }
  }

  private static byte[] read(Path path, int limit) throws IOException {
    try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
      long size = channel.size();
      if (size < 1 || size > limit) throw new IOException("invalid record size");
      ByteBuffer buffer = ByteBuffer.allocate((int) size);
      while (buffer.hasRemaining()) if (channel.read(buffer) < 0) throw new IOException("truncated record");
      if (channel.size() != size) throw new IOException("record changed");
      return buffer.array();
    }
  }

  private static byte[] readHeader(Path path) throws IOException {
    try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
      ByteBuffer header = ByteBuffer.allocate(65);
      while (header.hasRemaining()) if (channel.read(header) < 0) throw new IOException("truncated header");
      return header.array();
    }
  }

  private static String readEpoch(Path userDirectory) throws IOException {
    String epoch = new String(read(userDirectory.resolve(USER_EPOCH), 36), StandardCharsets.US_ASCII);
    try {
      if (!UUID.fromString(epoch).toString().equals(epoch)) throw new IllegalArgumentException("invalid epoch");
      return epoch;
    } catch (IllegalArgumentException e) { throw new IOException("invalid user epoch", e); }
  }

  // JSONObject's typed accessors coerce strings and truncate numbers, even for identity fields.
  private static long integer(JSONObject row, String key) throws JSONException, IOException {
    Object value = row.get(key);
    if (!(value instanceof Integer || value instanceof Long)) throw new IOException("invalid integer: " + key);
    return ((Number) value).longValue();
  }

  private static boolean flag(JSONObject row, String key) throws JSONException, IOException {
    Object value = row.get(key);
    if (!(value instanceof Boolean)) throw new IOException("invalid flag: " + key);
    return (Boolean) value;
  }

  private static void validateFacts(JSONObject row, int userId) throws JSONException, IOException {
    long uid = integer(row, "virtualUid");
    if (integer(row, "versionCode") < 0 || uid < 0 || uid > Integer.MAX_VALUE || uid / 100000 != userId
        || !(row.get("versionName") instanceof String)) throw new IOException("invalid installation facts");
    flag(row, "officialHookEnabled");
    JSONArray signatures = row.getJSONArray("signatureSha256");
    if (signatures.length() == 0 || signatures.length() > 32) throw new IOException("missing signing identity");
    for (int i = 0; i < signatures.length(); i++) {
      if (!signatures.getString(i).matches("[0-9a-f]{64}")) throw new IOException("invalid signing identity");
    }
  }

  public static JSONObject result(String status, String reason, int userId, String packageName, JSONObject record) {
    try {
      JSONObject result = new JSONObject().put("schema", "gtp.installation-query/v1")
          .put("status", status).put("reason", reason).put("virtualUserId", userId)
          .put("packageName", packageName == null ? JSONObject.NULL : packageName)
          .put("runtimeState", "not_queried").put("translationPacks", "not_queried");
      if (record != null) result.put("record", record);
      return result;
    } catch (JSONException e) { throw new IllegalStateException(e); }
  }
  private static String digest(byte[] bytes, int offset, int length) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(bytes, offset, length);
      StringBuilder hex = new StringBuilder(64);
      for (byte value : digest.digest()) hex.append(Character.forDigit((value >> 4) & 15, 16)).append(Character.forDigit(value & 15, 16));
      return hex.toString();
    } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
  }


  /** Primary writers must serialize on the PM install lock. Readers never acquire that lock. */
  public static Mutation begin(File privateDataDir, int userId, String packageName) throws IOException {
    Path path = record(privateDataDir, userId, packageName);
    Files.createDirectories(path.getParent());
    String epoch;
    try { epoch = readEpoch(path.getParent()); }
    catch (NoSuchFileException missing) {
      epoch = UUID.randomUUID().toString();
      replace(path.getParent().resolve(USER_EPOCH), epoch.getBytes(StandardCharsets.US_ASCII));
    }
    Mutation mutation = new Mutation(path, userId, packageName, epoch);
    OWNED.add(mutation);
    try {
      mutation.write(mutation.envelope(false, true));
      reclaimLeases(path, mutation.generation);
      return mutation;
    } catch (IOException | RuntimeException failedInvalidation) {
      mutation.release();
      throw failedInvalidation;
    }
  }

  /** Normal user deletion invalidates every old tuple, including orphan records and tombstones. */
  public static void invalidateUser(File privateDataDir, int userId) throws IOException {
    if (!allowedUser(userId)) return;
    Path user = root(privateDataDir).resolve(Integer.toString(userId));
    Path root = root(privateDataDir);
    if (Files.isSymbolicLink(root.getParent()) || Files.isSymbolicLink(root) || Files.isSymbolicLink(user)) {
      throw new IOException("symbolic query directory");
    }
    if (Files.isDirectory(user, LinkOption.NOFOLLOW_LINKS)) {
      replace(user.resolve(USER_EPOCH), UUID.randomUUID().toString().getBytes(StandardCharsets.US_ASCII));
    }
  }

  private static void replace(Path target, byte[] bytes) throws IOException {
    Path temporary = target.resolveSibling(".next-" + UUID.randomUUID());
    try {
      try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) channel.write(buffer);
        channel.force(true);
      }
      Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      try (FileChannel directory = FileChannel.open(target.getParent(), StandardOpenOption.READ)) { directory.force(true); }
    } finally { Files.deleteIfExists(temporary); }
  }

  public static final class Facts {
    public final long versionCode;
    public final String versionName;
    public final int virtualUid;
    public final boolean officialHookEnabled;
    public final List<String> signatureSha256;
    public Facts(long versionCode, String versionName, int virtualUid, boolean officialHookEnabled, List<String> signatures) {
      this.versionCode = versionCode;
      this.versionName = versionName == null ? "" : versionName;
      this.virtualUid = virtualUid;
      this.officialHookEnabled = officialHookEnabled;
      this.signatureSha256 = signatures;
    }
  }

  public static final class Mutation implements AutoCloseable {
    private final Path path;
    private final int userId;
    private final String packageName;
    private final String epoch;
    private final String generation = UUID.randomUUID().toString();
    private boolean committed;
    private final Path leasePath;
    private final Object leaseKey;
    private final FileChannel lease;
    private final FileLock ownership;
    private Mutation(Path path, int userId, String packageName, String epoch) throws IOException {
      this.path = path; this.userId = userId; this.packageName = packageName; this.epoch = epoch;
      this.leasePath = leasePath(path, generation);
      this.lease = FileChannel.open(leasePath, StandardOpenOption.CREATE_NEW, StandardOpenOption.READ,
          StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
      try {
        this.leaseKey = leaseKey(leasePath);
        this.ownership = lease.tryLock();
        if (ownership == null) throw new IOException("cannot own newly created writer lease");
      } catch (IOException | RuntimeException failedLease) {
        lease.close();
        Files.deleteIfExists(leasePath);
        throw failedLease;
      }
    }
    private JSONObject envelope(boolean committed, boolean active) {
      try {
        return new JSONObject().put("schemaVersion", 2).put("userId", userId).put("packageName", packageName)
            .put("generation", generation).put("userEpoch", epoch).put("committed", committed).put("active", active);
      } catch (JSONException e) { throw new IllegalStateException(e); }
    }
    /** null means a successfully persisted removal, not an absent legacy record. */
    public void commit(Facts facts) throws IOException {
      try {
        if (!epoch.equals(readEpoch(path.getParent())) || !generation.equals(previousGeneration(path, userId, packageName))) {
          throw new IOException("writer generation superseded during mutation");
        }
        JSONObject row = envelope(true, false).put("installed", facts != null);
        if (facts != null) {
          row.put("versionCode", facts.versionCode).put("versionName", facts.versionName)
              .put("virtualUid", facts.virtualUid).put("officialHookEnabled", facts.officialHookEnabled)
              .put("signatureSha256", new JSONArray(facts.signatureSha256));
          validateFacts(row, userId);
        }
        write(row);
        committed = true;
      } catch (JSONException e) { throw new IOException(e); }
    }
    private void write(JSONObject row) throws IOException {
      byte[] bytes = row.toString().getBytes(StandardCharsets.UTF_8);
      if (bytes.length > MAX_BYTES - 65) throw new IOException("installation query record too large");
      byte[] header = (digest(bytes, 0, bytes.length) + "\n").getBytes(StandardCharsets.US_ASCII);
      ByteBuffer encoded = ByteBuffer.allocate(header.length + bytes.length);
      encoded.put(header).put(bytes);
      replace(path, encoded.array());
    }
    private void release() throws IOException {
      try { ownership.close(); }
      finally {
        try { lease.close(); }
        finally {
          OWNED.remove(this);
          Files.deleteIfExists(leasePath);
        }
      }
    }
    @Override public void close() throws IOException {
      try {
        if (!committed && epoch.equals(readEpoch(path.getParent())) && generation.equals(previousGeneration(path, userId, packageName))) {
          write(envelope(false, false));
        }
      } finally { release(); }
    }
  }
}
