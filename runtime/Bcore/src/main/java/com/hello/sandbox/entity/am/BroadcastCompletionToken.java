package com.hello.sandbox.entity.am;

import android.os.Binder;

/** Opaque token used to return a virtual broadcast completion through the ActivityManager hook. */
public final class BroadcastCompletionToken extends Binder {
  private final String completionId;

  public BroadcastCompletionToken(String completionId) {
    if (completionId == null || completionId.isEmpty()) {
      throw new IllegalArgumentException("completionId must not be empty");
    }
    this.completionId = completionId;
  }

  public String completionId() {
    return completionId;
  }
}
