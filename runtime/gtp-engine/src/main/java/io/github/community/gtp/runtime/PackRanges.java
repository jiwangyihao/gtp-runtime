package io.github.community.gtp.runtime;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import javax.net.ssl.SSLException;

/** A ranged response is accepted only for the exact interval and size requested. */
final class PackRanges {
  private static final int PART = 2 * 1024 * 1024;
  private final GtpPackFiles.Connections connections;
  private final URL url;
  private final long size;
  private final FileChannel output;
  private final PackDownload transfer;
  private final AtomicLong next = new AtomicLong(1);
  private long received = 1;
  private volatile boolean stopped;

  PackRanges(GtpPackFiles.Connections connections, URL url, long size, FileChannel output, PackDownload transfer) {
    this.connections = connections;
    this.url = url;
    this.size = size;
    this.output = output;
    this.transfer = transfer;
  }

  static void checkRange(HttpURLConnection connection, long start, long end, long size) {
    String expected = "bytes " + start + "-" + end + "/" + size;
    long length = connection.getContentLengthLong();
    if (!expected.equals(connection.getHeaderField("Content-Range")) || length >= 0 && length != end - start + 1)
      throw new IllegalArgumentException("下载区间与译包大小不一致");
  }

  void complete() throws Exception {
    int workers = (int) Math.min(8, (size - 2) / PART + 1);
    ExecutorService executor = Executors.newFixedThreadPool(workers);
    ExecutorCompletionService<Void> results = new ExecutorCompletionService<>(executor);
    try {
      for (int i = 0; i < workers; i++) results.submit(() -> {
        ByteBuffer buffer = ByteBuffer.allocate(65536);
        for (long start; !stopped && (start = next.getAndAdd(PART)) < size;)
          copy(start, Math.min(start + PART, size) - 1, buffer);
        return null;
      });
      for (int i = 0; i < workers; i++) results.take().get();
      if (received != size || output.size() != size) throw new EOFException("下载不完整");
    } catch (ExecutionException failure) {
      Throwable cause = failure.getCause();
      if (cause instanceof Exception) throw (Exception) cause;
      throw new IllegalStateException("分段下载失败", cause);
    } finally {
      stopped = true;
      executor.shutdownNow();
      if (!executor.awaitTermination(25, TimeUnit.SECONDS)) throw new IOException("分段下载未能及时结束");
    }
  }

  private void copy(long offset, long end, ByteBuffer buffer) throws Exception {
    for (int attempt = 0; offset <= end && !stopped; attempt++) {
      transfer.check();
      HttpURLConnection connection = connections.open(url);
      try {
        transfer.attach(connection);
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(20000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept-Encoding", "identity");
        connection.setRequestProperty("Range", "bytes=" + offset + "-" + end);
        InputStream input;
        try {
          int status = connection.getResponseCode();
          if (status != 206) throw new IllegalStateException("译包区间请求失败：HTTP " + status);
          checkRange(connection, offset, end, size);
          input = connection.getInputStream();
        } catch (IOException failure) {
          retryNetwork(attempt, failure);
          continue;
        }
        try (InputStream stream = input) {
          while (!stopped && offset <= end) {
            transfer.check();
            int count;
            try {
              count = stream.read(buffer.array(), 0, (int) Math.min(buffer.capacity(), end - offset + 1));
              if (count < 0) throw new EOFException("分段传输中断");
            } catch (IOException failure) {
              retryNetwork(attempt, failure);
              break;
            }
            buffer.clear().limit(count);
            while (buffer.hasRemaining()) offset += output.write(buffer, offset);
            synchronized (this) {
              received += count;
              transfer.report(received, size);
            }
          }
          if (offset > end && stream.read() != -1) throw new IllegalArgumentException("下载区间超过声明大小");
        }
      } finally {
        transfer.detach(connection);
        connection.disconnect();
      }
    }
  }

  private void retryNetwork(int attempt, IOException failure) throws IOException {
    transfer.check();
    if (attempt >= 2 || failure instanceof SSLException) throw failure;
  }
}
