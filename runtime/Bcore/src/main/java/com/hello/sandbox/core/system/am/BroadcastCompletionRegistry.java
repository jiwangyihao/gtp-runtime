package com.hello.sandbox.core.system.am;

import android.content.BroadcastReceiver;
import com.hello.sandbox.entity.am.PendingResultData;
import java.util.HashMap;
import java.util.Map;

/** Owns host PendingResults while virtual receivers process a registered broadcast. */
public final class BroadcastCompletionRegistry {
  private static final Map<String, Entry> ENTRIES = new HashMap<>();

  private BroadcastCompletionRegistry() {}

  public static synchronized void register(
      PendingResultData data, BroadcastReceiver.PendingResult hostResult) {
    if (data == null || hostResult == null) {
      throw new IllegalArgumentException("data and hostResult must not be null");
    }
    Entry previous = ENTRIES.put(data.mBToken, new Entry(hostResult, data.mOrderedHint));
    if (previous != null) {
      previous.finishWithoutResult();
    }
  }

  public static synchronized void activate(String completionId, int receiverCount) {
    Entry entry = ENTRIES.get(completionId);
    if (entry == null) {
      return;
    }
    if (receiverCount <= 0) {
      ENTRIES.remove(completionId);
      entry.finishWithoutResult();
      return;
    }
    entry.remaining = receiverCount;
    entry.activated = true;
  }

  public static synchronized boolean complete(PendingResultData result) {
    Entry entry = ENTRIES.get(result.mBToken);
    if (entry == null || entry.finished) {
      return false;
    }
    if (!entry.activated) {
      return false;
    }
    if (--entry.remaining > 0) {
      return false;
    }
    ENTRIES.remove(result.mBToken);
    entry.finish(result);
    return true;
  }

  public static synchronized void finishUndelivered(String completionId) {
    Entry entry = ENTRIES.remove(completionId);
    if (entry != null) {
      entry.finishWithoutResult();
    }
  }

  private static final class Entry {
    private final BroadcastReceiver.PendingResult hostResult;
    private final boolean ordered;
    private int remaining;
    private boolean activated;
    private boolean finished;

    private Entry(BroadcastReceiver.PendingResult hostResult, boolean ordered) {
      this.hostResult = hostResult;
      this.ordered = ordered;
    }

    private void finish(PendingResultData result) {
      if (finished) {
        return;
      }
      finished = true;
      if (ordered) {
        hostResult.setResult(result.mResultCode, result.mResultData, result.mResultExtras);
        if (result.mAbortBroadcast) {
          hostResult.abortBroadcast();
        } else {
          hostResult.clearAbortBroadcast();
        }
      }
      hostResult.finish();
    }

    private void finishWithoutResult() {
      if (finished) {
        return;
      }
      finished = true;
      hostResult.finish();
    }
  }
}
