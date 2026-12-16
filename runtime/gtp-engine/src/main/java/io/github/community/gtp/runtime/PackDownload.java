package io.github.community.gtp.runtime;

import java.net.HttpURLConnection;
import java.util.HashSet;
import java.util.Set;
import java.util.Objects;
import java.util.concurrent.CancellationException;

/** One transfer. Progress notifications are serialized and run outside the cancellation lock. */
public final class PackDownload {
  public interface Progress {
    void onProgress(long received, long total);
  }

  private enum State { READY, DOWNLOADING, CANCELLED, FINISHED }
  private final Progress progress;
  private State state = State.READY;
  private final Set<HttpURLConnection> connections = new HashSet<>();

  public PackDownload(Progress progress) {
    this.progress = Objects.requireNonNull(progress);
  }

  /** A successful cancellation wins even if closing the socket causes an I/O error. */
  public boolean cancel() {
    HttpURLConnection[] active;
    synchronized (this) {
      if (state == State.CANCELLED || state == State.FINISHED) return false;
      state = State.CANCELLED;
      active = connections.toArray(new HttpURLConnection[0]);
    }
    if (active.length > 0) {
      // Android's disconnect can wait for socket I/O. Never run it on the caller's UI thread.
      Thread abort = new Thread(() -> {
        for (HttpURLConnection connection : active) connection.disconnect();
      }, "gtp-download-cancel");
      abort.setDaemon(true);
      abort.start();
    }
    return true;
  }

  synchronized void begin() {
    check();
    if (state != State.READY) throw new IllegalStateException("请为每次下载创建新的下载任务");
    state = State.DOWNLOADING;
  }

  synchronized void check() {
    if (state == State.CANCELLED) throw new CancellationException("下载已取消");
  }

  synchronized void attach(HttpURLConnection active) {
    check();
    connections.add(active);
  }

  synchronized void detach(HttpURLConnection active) {
    connections.remove(active);
  }

  void report(long received, long total) {
    check();
    progress.onProgress(received, total);
    check();
  }

  synchronized void finish() {
    check();
    state = State.FINISHED;
  }

  void verifying() {
    finish();
    progress.onProgress(-1L, -1L);
  }
}
