package io.github.community.gtp.runtime;

import io.github.community.gtp.community.CommunityProtocol;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;

/** Bounded artifact I/O shared by the data store and optional executable adapters. */
public final class GtpPackFiles {
  private GtpPackFiles() {}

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

  static byte[] download(String address, int limit) throws Exception {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    download(address, limit, output);
    return output.toByteArray();
  }

  static void download(String address, int limit, OutputStream output) throws Exception {
    String url = CommunityProtocol.https(address);
    for (int redirects = 0; redirects < 6; redirects++) {
      HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
      connection.setConnectTimeout(15000);
      connection.setReadTimeout(20000);
      connection.setInstanceFollowRedirects(false);
      connection.setRequestProperty("Accept-Encoding", "identity");
      try {
        int status = connection.getResponseCode();
        if (status >= 300 && status <= 399) {
          String location = connection.getHeaderField("Location");
          if (location == null) throw new IllegalArgumentException("重定向缺少Location");
          url = CommunityProtocol.https(new URL(new URL(url), location).toString());
          continue;
        }
        if (status != 200) throw new IllegalStateException("来源HTTP错误: " + status);
        if (connection.getContentLengthLong() > limit) throw new IllegalArgumentException("下载内容过大");
        try (InputStream input = connection.getInputStream()) {
          byte[] buffer = new byte[65536];
          int total = 0, count;
          while ((count = input.read(buffer)) != -1) {
            if (total > limit - count) throw new IllegalArgumentException("下载内容过大");
            output.write(buffer, 0, count);
            total += count;
          }
          return;
        }
      } finally {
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
