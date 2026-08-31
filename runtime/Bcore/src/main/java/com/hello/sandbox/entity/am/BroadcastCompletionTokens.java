package com.hello.sandbox.entity.am;

import android.os.IBinder;
import java.util.IdentityHashMap;
import java.util.Map;

/** Guest-process registry for completion tokens created by virtual broadcast dispatch. */
public final class BroadcastCompletionTokens {
  private static final Map<IBinder, Entry> TOKENS = new IdentityHashMap<>();

  private BroadcastCompletionTokens() {}

  public static synchronized void register(IBinder token, String completionId) {
    if (token == null || completionId == null) {
      return;
    }
    Entry entry = TOKENS.get(token);
    if (entry == null) {
      TOKENS.put(token, new Entry(completionId));
    } else if (entry.completionId.equals(completionId)) {
      entry.remaining++;
    } else {
      throw new IllegalStateException("Broadcast token reused for a different completion");
    }
  }

  public static synchronized String consume(IBinder token) {
    Entry entry = token == null ? null : TOKENS.get(token);
    if (entry == null) {
      return null;
    }
    if (--entry.remaining == 0) {
      TOKENS.remove(token);
    }
    return entry.completionId;
  }

  private static final class Entry {
    private final String completionId;
    private int remaining = 1;

    private Entry(String completionId) {
      this.completionId = completionId;
    }
  }
}
