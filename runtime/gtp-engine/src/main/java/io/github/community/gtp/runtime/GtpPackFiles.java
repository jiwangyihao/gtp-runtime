package io.github.community.gtp.runtime;

import io.github.community.gtp.community.CommunityProtocol;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded artifact I/O shared by the data store and optional executable adapters. */
public final class GtpPackFiles {
  private static final String RELEASE_INDEX =
      "https://github.com/jiwangyihao/gtp-runtime/releases/latest/download/index.json";
  private static final String API = "https://api.github.com/repos/jiwangyihao/gtp-runtime/";
  private static final String CONTENTS = API + "contents/packs/index.json?ref=main";
  private static final Pattern OFFICIAL_ZIP = Pattern.compile(
      "https://github\\.com/jiwangyihao/gtp-runtime/releases/download/(v[0-9]+(?:\\.[0-9]+)+)/[A-Za-z0-9_.-]+\\.zip");
  static final GtpPackFiles HTTPS = new GtpPackFiles(url -> (HttpURLConnection) url.openConnection());

  interface Connections { HttpURLConnection open(URL url) throws IOException; }
  private final Connections connections;

  GtpPackFiles(Connections connections) { this.connections = connections; }

  static byte[] read(InputStream input, int limit) throws Exception {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    byte[] buffer = new byte[16384];
    int count;
    while ((count = input.read(buffer)) != -1) {
      if (output.size() > limit - count) throw new IllegalArgumentException("内容超过允许大小: " + limit);
      output.write(buffer, 0, count);
    }
    return output.toByteArray();
  }

  // URI.normalize() would fold the inner https:// of a mirrored request to https:/.
  private static URI https(String address) {
    try {
      URI uri = new URI(address);
      if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
          && uri.getRawFragment() == null && uri.getPort() != 0 && uri.getPort() <= 65535
          && !uri.getRawAuthority().endsWith(":")) return uri;
    } catch (URISyntaxException invalid) {
      // A parser exception would include the entire subscription URL.
    }
    throw new IllegalArgumentException("请输入完整的 HTTPS 地址，不允许片段或无效端口");
  }

  static String mirrorPrefix(String value) {
    String prefix = value.trim();
    if (prefix.isEmpty()) return "";
    URI uri = https(prefix);
    if (uri.getRawUserInfo() != null || uri.getRawQuery() != null)
      throw new IllegalArgumentException("镜像前缀不能包含用户信息或查询参数");
    return prefix.endsWith("/") ? prefix : prefix + "/";
  }

  static URL transportUrl(String address, String mirror) throws IOException {
    URI original = https(address);
    String prefix = mirrorPrefix(mirror);
    if (prefix.isEmpty()) return original.toURL();
    if (original.getRawUserInfo() != null || original.getRawQuery() != null)
      throw new IllegalArgumentException("带用户信息或查询参数的地址不能通过镜像下载");
    return https(prefix + address).toURL();
  }

  private static URL redirect(URL base, String location) throws IOException {
    if (location == null || location.trim().isEmpty()) throw new IllegalArgumentException("重定向缺少地址");
    URI next = https(new URL(base, location).toExternalForm());
    if (next.getRawUserInfo() != null) throw new IllegalArgumentException("重定向不允许用户信息");
    // Release assets redirect to signed HTTPS URLs. Never forward these to a mirror.
    return next.toURL();
  }

  byte[] index(String address, String mirror) throws Exception {
    String prefix = mirrorPrefix(mirror);
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    if (prefix.isEmpty() && GtpPackStore.OFFICIAL_INDEX.equals(address)) {
      try {
        download(RELEASE_INDEX, "", CommunityProtocol.MAX_JSON_BYTES, -1, output, null);
        return output.toByteArray();
      } catch (UnknownHostException | SocketException | SocketTimeoutException unreachable) {
        // HTTP, TLS and validation failures are not permission to try a second index.
        output.reset();
        try {
          download(address, "", CommunityProtocol.MAX_JSON_BYTES, -1, output, null);
        } catch (UnknownHostException | SocketException | SocketTimeoutException rawUnavailable) {
          output.reset();
          download(CONTENTS, "", CommunityProtocol.MAX_JSON_BYTES, -1, output, null);
        }
        return output.toByteArray();
      }
    }
    download(address, prefix, CommunityProtocol.MAX_JSON_BYTES, -1, output, null);
    return output.toByteArray();
  }

  // Resolve only a named asset of our own release. The index remains the authority for its SHA.
  void artifact(String address, String mirror, int limit, long size, FileOutputStream output,
      PackDownload transfer, boolean official, String sha) throws Exception {
    try {
      download(address, mirror, limit, size, output, transfer);
    } catch (UnknownHostException | SocketException | SocketTimeoutException unreachable) {
      Matcher match = OFFICIAL_ZIP.matcher(address);
      if (!official || !mirror.isEmpty() || !match.matches() || output.getChannel().position() != 0) throw unreachable;
      if (transfer != null) transfer.check();
      ByteArrayOutputStream info = new ByteArrayOutputStream();
      String tag = match.group(1);
      download(API + "releases/tags/" + tag, "", CommunityProtocol.MAX_JSON_BYTES, -1, info, transfer);
      JSONObject release = new JSONObject(info.toString("UTF-8"));
      if (!tag.equals(release.getString("tag_name"))) throw new IllegalArgumentException("官方版本不匹配");
      JSONArray assets = release.getJSONArray("assets");
      for (int i = 0; i < assets.length(); i++) {
        JSONObject asset = assets.getJSONObject(i);
        if (!address.equals(asset.getString("browser_download_url"))) continue;
        if (!("sha256:" + sha).equals(asset.getString("digest")) || size > 0 && size != asset.getLong("size"))
          throw new IllegalArgumentException("官方文件与译包索引的 SHA-256 或大小不一致");
        download(API + "releases/assets/" + asset.getLong("id"), "", limit, size, output, transfer);
        return;
      }
      throw new IllegalArgumentException("未找到对应版本的官方译包");
    }
  }

  void download(String address, String mirror, int limit, long declared, OutputStream output,
      PackDownload download) throws Exception {
    URL url = transportUrl(address, mirror);
    boolean probe = download != null && output instanceof FileOutputStream && declared >= 4 * 1024 * 1024L
        && declared <= limit && (OFFICIAL_ZIP.matcher(address).matches() || address.startsWith(API + "releases/assets/"));
    boolean metadata = address.startsWith(API + "releases/tags/") && mirror.isEmpty();
    boolean fastConnect = mirror.isEmpty() && (address.equals(RELEASE_INDEX)
        || address.equals(GtpPackStore.OFFICIAL_INDEX) || OFFICIAL_ZIP.matcher(address).matches());
    for (int redirects = 0; redirects < 6; redirects++) {
      if (download != null) download.check();
      HttpURLConnection connection = connections.open(url);
      try {
        connection.setConnectTimeout(fastConnect && redirects == 0 ? 5000 : 15000);
        connection.setReadTimeout(20000);
        connection.setInstanceFollowRedirects(false);
        if (probe) connection.setRequestProperty("Range", "bytes=0-0");
        connection.setRequestProperty("Accept-Encoding", "identity");
        if (redirects == 0 && mirror.isEmpty()) {
          if (address.startsWith(API + "releases/assets/")) connection.setRequestProperty("Accept", "application/octet-stream");
          if (address.equals(CONTENTS)) connection.setRequestProperty("Accept", "application/vnd.github.raw+json");
        }
        if (download != null) download.attach(connection);
        int status = connection.getResponseCode();
        if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
          url = redirect(url, connection.getHeaderField("Location"));
          continue;
        }
        if (probe && status == 206) {
          PackRanges.checkRange(connection, 0, 0, declared);
          try (InputStream input = connection.getInputStream()) {
            int first = input.read();
            if (first < 0 || input.read() != -1) throw new IllegalArgumentException("文件首段长度不符");
            output.write(first);
          }
          download.report(1, declared);
          new PackRanges(connections, url, declared, ((FileOutputStream) output).getChannel(), download).complete();
          return;
        }
        if (status != 200) throw new IllegalStateException("来源 HTTP 错误: " + status);
        long length = connection.getContentLengthLong();
        if (length > limit || declared > limit) throw new IllegalArgumentException("下载内容过大");
        if (declared > 0 && length >= 0 && declared != length)
          throw new IllegalArgumentException("下载大小与来源声明不一致");
        long total = declared > 0 ? declared : length;
        if (download != null && !metadata) download.report(0, total);
        try (InputStream input = connection.getInputStream()) {
          byte[] buffer = new byte[65536];
          long received = 0;
          for (int count; (count = input.read(buffer)) != -1;) {
            if (download != null) download.check();
            received += count;
            if (received > limit) throw new IllegalArgumentException("下载内容过大");
            if (total >= 0 && received > total) throw new IllegalArgumentException("下载内容超过声明大小");
            output.write(buffer, 0, count);
            if (download != null && !metadata) download.report(received, total);
          }
          if (total >= 0 && received != total) throw new IllegalArgumentException("下载不完整，大小与声明不一致");
          return;
        }
      } finally {
        if (download != null) download.detach(connection);
        connection.disconnect();
      }
    }
    throw new IllegalStateException("来源重定向次数过多");
  }

  public static String sha256(File file) throws Exception {
    try (InputStream input = new FileInputStream(file)) { return sha256(input, Long.MAX_VALUE); }
  }

  static String sha256(InputStream input, long limit) throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    byte[] buffer = new byte[65536];
    for (int count; (count = input.read(buffer)) != -1;) {
      if (count > limit) throw new IllegalArgumentException("制品超过允许大小");
      digest.update(buffer, 0, count);
      limit -= count;
    }
    byte[] hash = digest.digest();
    char[] digits = "0123456789abcdef".toCharArray(), value = new char[hash.length * 2];
    for (int i = 0; i < hash.length; i++) {
      value[i * 2] = digits[(hash[i] & 255) >>> 4];
      value[i * 2 + 1] = digits[hash[i] & 15];
    }
    return new String(value);
  }

  static void remove(File file) throws Exception {
    if (!file.exists() && !Files.isSymbolicLink(file.toPath())) return;
    if (file.isDirectory() && !Files.isSymbolicLink(file.toPath())) {
      if (!file.setWritable(true, true)) throw new IllegalStateException("无法删除制品缓存目录");
      File[] children = file.listFiles();
      if (children == null) throw new IllegalStateException("无法读取制品缓存目录");
      for (File child : children) remove(child);
    }
    if (!file.delete()) throw new IllegalStateException("制品已移除，缓存文件删除失败");
  }
}
