package io.github.community.gtp.hook;

/** Counts only polls made while the guest Activity can advance its lifecycle. */
public final class ActivePollBudget {
  private int remaining;

  public ActivePollBudget(int maximumActivePolls) {
    if (maximumActivePolls <= 0) {
      throw new IllegalArgumentException("maximumActivePolls must be positive");
    }
    remaining = maximumActivePolls;
  }

  public synchronized void record(boolean activityResumed) {
    if (activityResumed && remaining > 0) remaining--;
  }

  public synchronized boolean exhausted() {
    return remaining == 0;
  }

  public synchronized int remaining() {
    return remaining;
  }
}
