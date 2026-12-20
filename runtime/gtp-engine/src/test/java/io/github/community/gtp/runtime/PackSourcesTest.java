package io.github.community.gtp.runtime;

import static org.junit.Assert.*;

import io.github.community.gtp.community.CommunityProtocol;
import io.github.community.gtp.community.TranslationPack;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.net.ssl.SSLHandshakeException;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PackSourcesTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();
  private static final String OFFICIAL = "official-samples";
  private static final String RELEASE = "https://github.com/jiwangyihao/gtp-runtime/releases/latest/download/index.json";
  private static final String MIRROR = "https://mirror.example/prefix/";
  private static final String CUSTOM = "https://packs.example/catalog/index.json";
  private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
  private File directory, cache;
  private PackStoreState state;
  private ServerSocket server;
  private final ExecutorService listener = Executors.newSingleThreadExecutor();
  private Future<?> serving;
  private volatile CountDownLatch waiting, release;
  private GtpPackFiles files;
  private PackSources sources;
  private volatile byte[] index, archive;
  private volatile String redirect;
  private volatile int status = 200;
  private volatile boolean chunked;
  private volatile boolean ranges, wrongRange, interruptFirst;
  private final List<Integer> offsets = Collections.synchronizedList(new ArrayList<>());
  private JSONObject artifact, target;

  private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }

  private void respond(Socket socket) throws Exception {
    socket.setSoTimeout(5000);
    BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
    String path = input.readLine().split(" ")[1];
    String range = null;
    for (String line; !(line = input.readLine()).isEmpty();)
      if (line.regionMatches(true, 0, "Range: bytes=", 0, 13)) range = line.substring(13);
    OutputStream output = socket.getOutputStream();
    if (path.equals("/redirect")) {
      output.write(bytes("HTTP/1.1 302 Found\r\nLocation: " + redirect + "\r\nContent-Length: 0\r\n\r\n"));
      return;
    }
    boolean asset = path.equals("/asset");
    if (asset && waiting != null) {
      waiting.countDown();
      assertTrue(release.await(10, TimeUnit.SECONDS));
      waiting = null;
      return; // cancellation disconnected this request before response headers
    }
    byte[] data = asset ? archive : index;
    if (asset && ranges && range != null) {
      String[] parts = range.split("-");
      int from = Integer.parseInt(parts[0]), to = Integer.parseInt(parts[1]);
      offsets.add(from);
      int length = to - from + 1;
      output.write(bytes("HTTP/1.1 206 Partial Content\r\nConnection: close\r\nContent-Range: bytes " +
          (wrongRange ? from + 1 : from) + "-" + to + "/" + data.length + "\r\nContent-Length: " + length + "\r\n\r\n"));
      output.write(data, from, interruptFirst && from == 1 ? 32768 : length);
      return;
    }
    if (!asset && status != 200) {
      output.write(bytes("HTTP/1.1 " + status + " Not Found\r\nContent-Length: 0\r\n\r\n"));
      return;
    }
    String length = asset && chunked ? "Transfer-Encoding: chunked" : "Content-Length: " + data.length;
    output.write(bytes("HTTP/1.1 200 OK\r\nConnection: close\r\n" + length + "\r\n\r\n"));
    if (asset && chunked) output.write(bytes(Integer.toHexString(data.length) + "\r\n"));
    output.write(data);
    if (asset && chunked) output.write(bytes("\r\n0\r\n\r\n"));
  }

  // Request construction and redirect decisions use the real HTTPS URLs. Only the last network
  // hop is routed to loopback, without replacing JVM-wide URL handlers or TLS configuration.
  private HttpURLConnection local(String path) throws IOException {
    return (HttpURLConnection) new URL("http", "127.0.0.1", server.getLocalPort(), path).openConnection();
  }

  @Before public void start() throws Exception {
    directory = temporary.newFolder();
    cache = temporary.newFolder();
    state = new PackStoreState(directory);
    server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
    serving = listener.submit(() -> {
      while (!server.isClosed()) {
        Socket socket;
        try { socket = server.accept(); }
        catch (IOException failure) { if (server.isClosed()) break; throw failure; }
        try (Socket request = socket) { respond(request); }
      }
      return null;
    });
    files = new GtpPackFiles(url -> {
      requests.add(url.toString());
      String path = url.getPath();
      return local(path.endsWith("index.json") ? "/index" : path.endsWith("redirect") ? "/redirect" : "/asset");
    });
    sources = new PackSources(state, files);
  }

  @After public void close() throws Exception {
    if (server != null) server.close();
    listener.shutdown();
    if (serving != null) serving.get(5, TimeUnit.SECONDS);
    GtpPackFiles.remove(directory);
  }

  private void pack(String version) throws Exception {
    JSONObject languages = new JSONObject().put("source", "en-US").put("target", "zh-CN");
    target = new JSONObject().put("engine", "unity-il2cpp-tmp").put("packageName", "example.Game")
        .put("versionCode", 7).put("signatureSha256", new JSONArray().put(CommunityProtocol.sha256(bytes("signer"))));
    byte[] rules = bytes(new JSONObject().put("schemaVersion", 1).put("id", "example.rules")
        .put("displayName", "Example").put("revision", 1).put("license", "CC0-1.0")
        .put("target", new JSONObject().put("packageName", "example.Game")).put("matchSemantics", "utf16-exact")
        .put("languages", languages).put("rules", new JSONArray().put(new JSONObject().put("id", "line")
            .put("source", "Original").put("target", "Translated"))).toString());
    JSONObject manifest = new JSONObject().put("schema", "gtp.translation-pack/v1").put("schemaVersion", 1)
        .put("id", "example.pack").put("version", version).put("displayName", "Example").put("license", "CC0-1.0")
        .put("authors", new JSONArray().put("Example author")).put("target", target).put("languages", languages)
        .put("rules", new JSONArray().put("rules.json"))
        .put("files", new JSONObject().put("rules.json", CommunityProtocol.sha256(rules)));
    ByteArrayOutputStream data = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(data)) {
      zip.putNextEntry(new ZipEntry("pack.json"));
      zip.write(bytes(manifest.toString()));
      zip.closeEntry();
      zip.putNextEntry(new ZipEntry("rules.json"));
      zip.write(rules);
      zip.closeEntry();
    }
    archive = data.toByteArray();
    artifact = new JSONObject().put("schema", "gtp.community-artifact/v1").put("schemaVersion", 1)
        .put("id", "example.pack").put("type", "translation-pack").put("version", version).put("name", "Example")
        .put("license", "CC0-1.0").put("authors", manifest.getJSONArray("authors")).put("targets", new JSONArray().put(target))
        .put("artifact", new JSONObject().put("url", "data/pack.zip").put("byteLength", archive.length)
            .put("sha256", CommunityProtocol.sha256(archive)));
  }

  private JSONObject refresh(String mirror) throws Exception {
    index = bytes(new JSONObject().put("schema", "gtp.community-index/v1").put("schemaVersion", 1)
        .put("id", "example").put("name", "Example").put("artifacts", new JSONArray().put(artifact)).toString());
    sources.refresh(OFFICIAL, mirror);
    return state.access(t -> GtpPackStore.source(t.state, OFFICIAL).getJSONArray("cache").getJSONObject(0));
  }

  private String install(String key, String mirror, PackDownload download) throws Exception {
    return sources.install(key, mirror, download, false, cache,
        (t, file, entry, name) -> GtpPackStore.storeArtifact(t, file, entry, name, directory, null));
  }

  @Test public void officialRangesResumeOnlyTheMissingBytesAndRemainInOrder() throws Exception {
    archive = new byte[4 * 1024 * 1024 + 91];
    new java.util.Random(7).nextBytes(archive);
    String url = "https://github.com/jiwangyihao/gtp-runtime/releases/download/v1.0/sample.zip";
    File file = temporary.newFile();
    List<Long> counts = new ArrayList<>();
    ranges = interruptFirst = true;
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
      files.download(url, "", archive.length, archive.length, out, new PackDownload((n, t) -> counts.add(n)));
    }
    assertArrayEquals(archive, Files.readAllBytes(file.toPath()));
    assertTrue(offsets.contains(32769));
    for (int i = 1; i < counts.size(); i++) assertTrue(counts.get(i) > counts.get(i - 1));
    assertEquals(archive.length, counts.get(counts.size() - 1).longValue());
    wrongRange = true;
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
      assertThrows(IllegalArgumentException.class, () ->
          files.download(url, "", archive.length, archive.length, out, new PackDownload((n,t) -> fail())));
      assertEquals(0, file.length());
    }
    ranges = false;
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
      files.download(url, "", archive.length, archive.length, out, new PackDownload((n,t) -> assertEquals(archive.length,t)));
    }
    assertArrayEquals(archive, Files.readAllBytes(file.toPath()));
  }

  @Test public void mirrorKeepsNestedSchemeAndCannotReceivePrivateUrls() throws Exception {
    assertEquals(MIRROR, GtpPackStore.validateMirrorPrefix(" https://mirror.example/prefix "));
    assertEquals(MIRROR + CUSTOM, GtpPackFiles.transportUrl(CUSTOM, MIRROR).toString());
    for (String invalid : Arrays.asList("http://host/", "//host", "https:///", "https://host:65536/",
        "https://user@host/", "https://host/?q=1", "https://host/#fragment", "https://host\\other/"))
      assertThrows(IllegalArgumentException.class, () -> GtpPackStore.validateMirrorPrefix(invalid));
    for (String address : Arrays.asList("https://user@host/file", "https://host/file?private")) {
      assertThrows(IllegalArgumentException.class, () -> files.index(address, MIRROR));
      assertEquals(address, GtpPackFiles.transportUrl(address, "").toString());
    }
    assertTrue(requests.isEmpty());
  }

  @Test public void onlyUnreachableOfficialReleaseFallsBackToRaw() throws Exception {
    index = bytes("malformed index");
    GtpPackFiles unreachable = new GtpPackFiles(url -> {
      requests.add(url.toString());
      if (url.toString().equals(RELEASE)) throw new UnknownHostException();
      return local("/index");
    });
    assertArrayEquals(index, unreachable.index(GtpPackStore.OFFICIAL_INDEX, ""));
    assertEquals(Arrays.asList(RELEASE, GtpPackStore.OFFICIAL_INDEX), requests);
    requests.clear();
    assertThrows(IllegalStateException.class, () -> sources.refresh(OFFICIAL, ""));
    status = 404;
    assertThrows(IllegalStateException.class, () -> sources.refresh(OFFICIAL, ""));
    assertEquals(Arrays.asList(RELEASE, RELEASE), requests);
    requests.clear();
    GtpPackFiles tls = new GtpPackFiles(url -> { requests.add(url.toString()); throw new SSLHandshakeException("TLS"); });
    assertThrows(SSLHandshakeException.class, () -> tls.index(GtpPackStore.OFFICIAL_INDEX, ""));
    assertThrows(IllegalStateException.class, () -> files.index(CUSTOM, ""));
    assertEquals(Arrays.asList(RELEASE, CUSTOM), requests);
  }

  @Test public void officialFallbackUsesExactReleaseAssetAndNeverChangesThePin() throws Exception {
    pack("1");
    String url = "https://github.com/jiwangyihao/gtp-runtime/releases/download/v1.0/pack.zip";
    String sha = CommunityProtocol.sha256(archive);
    JSONObject asset = new JSONObject().put("id", 42).put("browser_download_url", url)
        .put("digest", "sha256:" + sha).put("size", archive.length);
    JSONObject release = new JSONObject().put("tag_name", "v1.0").put("assets", new JSONArray().put(asset));
    index = bytes(release.toString());
    GtpPackFiles client = new GtpPackFiles(u -> {
      requests.add(u.toString());
      if (u.toString().equals(url)) throw new UnknownHostException();
      if (u.getPath().endsWith("/releases/tags/v1.0")) return local("/index");
      if (u.getPath().endsWith("/releases/assets/42")) return local("/asset");
      throw new AssertionError(u);
    });
    File file = temporary.newFile();
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
      assertThrows(UnknownHostException.class, () -> client.artifact(url, "", 8192, archive.length, out, null, false, sha));
      assertEquals(1, requests.size());
      assertThrows(IllegalArgumentException.class, () -> client.artifact(url, "", 8192, archive.length, out, null, true, "different"));
      assertEquals(0, file.length());
      PackDownload cancelled = new PackDownload((n, total) -> fail("unexpected progress"));
      cancelled.cancel();
      assertThrows(CancellationException.class, () -> client.artifact(url, "", 8192, archive.length, out, cancelled, true, sha));
      client.artifact(url, "", 8192, archive.length, out,
          new PackDownload((n, total) -> assertEquals(archive.length, total)), true, sha);
    }
    assertArrayEquals(archive, Files.readAllBytes(file.toPath()));
  }

  @Test public void redirectsCannotDowngradeOrRewrapASignedDestination() throws Exception {
    String url = "https://example.org/redirect";
    archive = bytes("zip bytes");
    redirect = "https://cdn.example/file?signature=example";
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    files.download(url, MIRROR, 32, -1, out, null);
    assertEquals(Arrays.asList(MIRROR + url, redirect), requests);
    assertArrayEquals(archive, out.toByteArray());
    for (String unsafe : Arrays.asList("http://host/file", "https://user@host/file", "https://host/file#fragment")) {
      requests.clear();
      redirect = unsafe;
      assertThrows(IllegalArgumentException.class, () -> files.download(url, "", 32, -1, out, null));
      assertEquals(Collections.singletonList(url), requests);
    }
    redirect = "/redirect";
    assertThrows(IllegalStateException.class, () -> files.download(url, "", 32, -1, out, null));
  }

  @Test public void unknownAndDeclaredLengthsAreBoundedEvenWithoutContentLength() throws Exception {
    archive = bytes("chunked");
    chunked = true;
    List<Long> progress = new ArrayList<>();
    PackDownload download = new PackDownload((received, total) -> {
      assertTrue(total <= 0);
      progress.add(received);
    });
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    files.download(CUSTOM + "/pack", "", archive.length, -1, out, download);
    assertArrayEquals(archive, out.toByteArray());
    assertEquals(0L, progress.get(0).longValue());
    assertEquals(archive.length, progress.get(progress.size() - 1).longValue());
    for (long declared : new long[]{archive.length - 1, archive.length + 1})
      assertThrows(IllegalArgumentException.class, () -> files.download(CUSTOM + "/pack", "", 32, declared, out, null));
    assertThrows(IllegalArgumentException.class, () -> files.download(CUSTOM + "/pack", "", 4, -1, out, null));
    chunked = false;
    assertThrows(IllegalArgumentException.class, () -> files.download(CUSTOM + "/pack", "", 32, 3, out, null));
  }

  @Test public void invalidLengthRetainsLastGoodCacheAndNeverStartsAnArtifactRequest() throws Exception {
    pack("1");
    JSONObject good = refresh("");
    for (Object length : Arrays.asList(0, -1, "123", 3.5, JSONObject.NULL, TranslationPack.MAX_PACK_BYTES + 1)) {
      artifact.getJSONObject("artifact").put("byteLength", length);
      assertThrows(IllegalStateException.class, () -> refresh(""));
    }
    state.access(t -> {
      JSONObject current = GtpPackStore.source(t.state, OFFICIAL);
      assertFalse(current.getString("lastError").isEmpty());
      assertEquals(good.getString("key"), current.getJSONArray("cache").getJSONObject(0).getString("key"));
      return null;
    });
    assertTrue(requests.stream().allMatch(RELEASE::equals));
  }

  @Test public void sameKeyBadUrlKeepsLastGoodDownloadAcrossReopenAndRecovery() throws Exception {
    pack("1");
    JSONObject good = refresh("");
    String key = good.getString("key");
    JSONObject previous = state.access(t -> t.state);
    // The URL is not part of the key. A key-only check misses a broken download.
    for (String port : Arrays.asList(":65536", ":0", ":")) {
      requests.clear();
      artifact.getJSONObject("artifact").put("url", "https://packs.example" + port + "/pack.zip");
      assertThrows(IllegalStateException.class, () -> refresh(""));
      assertEquals(Collections.singletonList(RELEASE), requests);
      state = new PackStoreState(directory);
      sources = new PackSources(state, files);
      JSONObject retained = state.access(t -> t.state);
      JSONObject source = GtpPackStore.source(retained, OFFICIAL);
      assertFalse(source.getString("lastError").isEmpty());
      source.put("lastError", "");
      assertTrue(previous.similar(retained));
    }
    requests.clear();
    assertEquals(key, install(key, "", null));
    assertEquals(Collections.singletonList(good.getString("url")), requests);
    JSONObject pin = new PackStoreState(directory).access(t -> t.state.getJSONArray("installed").getJSONObject(0));
    assertEquals("1", StoredTranslationPacks.open(new File(directory, "packs"), pin).manifest().getString("version"));

    pack("2");
    artifact.getJSONObject("artifact").put("url", "https://packs.example:65535/new.zip").remove("byteLength");
    JSONObject updated = refresh("");
    assertNotEquals(key, updated.getString("key"));
    JSONObject recovered = state.access(t -> t.state);
    JSONObject current = GtpPackStore.source(recovered, OFFICIAL);
    assertEquals("", current.getString("lastError"));
    assertNotEquals(GtpPackStore.source(previous, OFFICIAL).getString("cacheRevision"), current.getString("cacheRevision"));
    assertTrue(pin.similar(recovered.getJSONArray("installed").getJSONObject(0)));
    assertEquals(updated.getString("key"), install(updated.getString("key"), "", null));
  }

  @Test public void invalidTrailingModuleLengthRejectsTheEntireRefresh() throws Exception {
    pack("1");
    JSONObject good = refresh("");
    JSONObject candidate = CommunityProtocol.json(index).put("name", "Broken");
    JSONObject module = new JSONObject(artifact.toString()).put("type", "module");
    module.getJSONObject("artifact").put("byteLength", 0);
    candidate.getJSONArray("artifacts").put(module);
    index = bytes(candidate.toString());
    assertThrows(IllegalStateException.class, () -> sources.refresh(OFFICIAL, ""));
    JSONObject retained = state.access(t -> GtpPackStore.source(t.state, OFFICIAL));
    assertEquals("Example", retained.getString("name"));
    assertTrue(new JSONArray().put(good).similar(retained.getJSONArray("cache")));
  }

  @Test public void mirrorUsesOriginalBaseAndVerificationPreservesLocalIdentityAndBothSelections() throws Exception {
    pack("1");
    File input = temporary.newFile();
    Files.write(input.toPath(), archive);
    String local = state.access(t -> GtpPackStore.storeArtifact(t, input,
        new JSONObject().put("sourceId", "local-file").put("sourceName", "Local"), "pack.zip", directory, null));
    state.access(t -> {
      JSONObject assignment = new JSONObject().put("packageName", "example.Game").put("userId", 2)
          .put("enabled", true).put("packKeys", new JSONArray().put(local));
      t.state.getJSONArray("assignments").put(assignment);
      t.state.put("directAssignments", new JSONArray().put(assignment));
      t.save();
      return null;
    });
    JSONObject cached = refresh(MIRROR);
    String original = new URL(new URL(GtpPackStore.OFFICIAL_INDEX), "data/pack.zip").toString();
    assertEquals(original, cached.getString("url"));
    assertTrue(cached.getString("sourceName").contains("镜像"));
    assertNotEquals(local, cached.getString("key"));
    List<Long> received = new ArrayList<>();
    PackDownload task = new PackDownload((count, total) -> {
      assertEquals(count < 0 ? -1L : archive.length, total);
      received.add(count);
    });
    chunked = true;
    assertEquals(local, install(cached.getString("key"), MIRROR, task));
    assertFalse(task.cancel());
    assertEquals(Arrays.asList(MIRROR + GtpPackStore.OFFICIAL_INDEX, MIRROR + original), requests);
    assertEquals(archive.length, received.get(received.size() - 2).longValue());
    assertEquals(-1L, received.get(received.size() - 1).longValue());
    assertEquals(1, (int) state.access(t -> t.state.getJSONArray("installed").length()));
    pack("2");
    String updated = refresh("").getString("key");
    assertEquals(updated, install(updated, "", new PackDownload((n, size) -> assertTrue(n <= size))));
    state.access(t -> {
      assertEquals(2, t.state.getJSONArray("installed").length());
      for (String assignments : Arrays.asList("assignments", "directAssignments"))
        assertEquals(local, t.state.getJSONArray(assignments).getJSONObject(0).getJSONArray("packKeys").getString(0));
      assertEquals(GtpPackStore.OFFICIAL_INDEX, GtpPackStore.source(t.state, OFFICIAL).getString("url"));
      return null;
    });
    assertArrayEquals(new String[0], cache.list());
  }

  @Test public void mismatchedTargetVersionOrDigestCannotLeavePublishedFiles() throws Exception {
    pack("1");
    target.put("versionCode", 8);
    String wrongTarget = refresh("").getString("key");
    assertThrows(IllegalArgumentException.class, () -> install(wrongTarget, "", null));
    target.put("versionCode", 7);
    artifact.put("version", "2");
    String wrongVersion = refresh("").getString("key");
    assertThrows(IllegalArgumentException.class, () -> install(wrongVersion, "", null));
    artifact.put("version", "1").getJSONObject("artifact").put("sha256", CommunityProtocol.sha256(bytes("different")));
    String wrongDigest = refresh("").getString("key");
    assertThrows(IllegalArgumentException.class, () -> install(wrongDigest, "", null));
    assertArrayEquals(new String[0], cache.list());
    assertArrayEquals(new String[0], new File(directory, "packs").list());
    assertEquals(0, (int) state.access(t -> t.state.getJSONArray("installed").length()));
  }

  @Test public void disabledRemovedAndExecutableEntriesCannotStartTranslationDownloads() throws Exception {
    pack("1");
    String key = refresh("").getString("key");
    artifact.put("type", "module");
    String module = refresh("").getString("key");
    requests.clear();
    assertThrows(IllegalArgumentException.class, () -> install(key, "", null));
    assertThrows(IllegalArgumentException.class, () -> install(module, "", null));
    artifact.put("type", "translation-pack");
    refresh("");
    state.access(t -> { GtpPackStore.source(t.state, OFFICIAL).put("enabled", false); t.save(); return null; });
    assertThrows(IllegalArgumentException.class, () -> install(key, "", null));
    assertThrows(IllegalStateException.class, () -> sources.refresh(OFFICIAL, ""));
    assertEquals(Collections.singletonList(RELEASE), requests);
  }

  @Test public void cacheChangeDuringDownloadPreventsPublicationAndCleansTemporaryFile() throws Exception {
    pack("1");
    String key = refresh("").getString("key");
    PackDownload transfer = new PackDownload((received, total) -> {
      if (received == 0) {
        try { refresh(""); } catch (Exception e) { throw new AssertionError(e); }
      }
    });
    assertThrows(IllegalStateException.class, () -> install(key, "", transfer));
    assertArrayEquals(new String[0], cache.list());
    assertEquals(0, (int) state.access(t -> t.state.getJSONArray("installed").length()));
  }

  @Test public void cancellationWinsBeforeStartWhileBlockedAndAtLastByteButNotVerification() throws Exception {
    pack("1");
    String key = refresh("").getString("key");
    PackDownload before = new PackDownload((n, size) -> fail("cancelled before start"));
    assertTrue(before.cancel());
    assertFalse(before.cancel());
    assertThrows(CancellationException.class, () -> install(key, "", before));
    release = new CountDownLatch(1);
    CountDownLatch blocked = waiting = new CountDownLatch(1);
    ExecutorService workers = Executors.newFixedThreadPool(2);
    try {
      PackDownload active = new PackDownload((n, size) -> fail("cancelled before headers"));
      Future<String> worker = workers.submit(() -> install(key, "", active));
      assertTrue(blocked.await(5, TimeUnit.SECONDS));
      assertTrue(workers.submit(active::cancel).get(2, TimeUnit.SECONDS));
      // The socket must unblock before the server sends anything, not merely notice a flag later.
      ExecutionException error = assertThrows(ExecutionException.class, () -> worker.get(2, TimeUnit.SECONDS));
      assertTrue(error.getCause() instanceof CancellationException);
    } finally {
      release.countDown();
      workers.shutdownNow();
      assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS));
    }
    PackDownload[] job = new PackDownload[1];
    job[0] = new PackDownload((n, size) -> { if (n == archive.length) assertTrue(job[0].cancel()); });
    assertThrows(CancellationException.class, () -> install(key, "", job[0]));
    assertEquals(0, (int) state.access(t -> t.state.getJSONArray("installed").length()));
    assertArrayEquals(new String[0], cache.list());
    job[0] = new PackDownload((n, size) -> { if (n < 0) assertFalse(job[0].cancel()); });
    assertEquals(key, install(key, "", job[0]));
  }
}
