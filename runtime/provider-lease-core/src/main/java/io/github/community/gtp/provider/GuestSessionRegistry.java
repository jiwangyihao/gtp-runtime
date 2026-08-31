package io.github.community.gtp.provider;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Issues and retires guest process references; callers cannot choose generation values. */
public final class GuestSessionRegistry {
  private static final class Key {
    final int userId;
    final String packageName;
    final String processName;

    Key(int userId, String packageName, String processName) {
      this.userId = userId;
      this.packageName = packageName;
      this.processName = processName;
    }

    @Override
    public boolean equals(Object other) {
      if (!(other instanceof Key)) return false;
      Key that = (Key) other;
      return userId == that.userId
          && packageName.equals(that.packageName)
          && processName.equals(that.processName);
    }

    @Override
    public int hashCode() {
      int result = 31 * userId + packageName.hashCode();
      return 31 * result + processName.hashCode();
    }
  }

  private final Map<Key, GuestSessionRef> active = new HashMap<>();
  private final AtomicLong sequence = new AtomicLong();

  public synchronized ProviderOutcome<GuestSessionRef, SessionFailure> start(
      int virtualUserId, String packageName) {
    return start(virtualUserId, packageName, packageName);
  }

  public synchronized ProviderOutcome<GuestSessionRef, SessionFailure> start(
      int virtualUserId, String packageName, String processName) {
    return startWithGeneration(
        virtualUserId, packageName, processName, sequence.incrementAndGet());
  }

  /** Imports a generation signed by the process manager; older generations cannot replace newer ones. */
  public synchronized ProviderOutcome<GuestSessionRef, SessionFailure> startWithGeneration(
      int virtualUserId, String packageName, String processName, long generation) {
    SessionFailure validation = validate(virtualUserId, packageName, processName, generation);
    if (validation != null) return ProviderOutcome.failure(validation);
    Key key = new Key(virtualUserId, packageName, processName);
    GuestSessionRef current = active.get(key);
    if (current != null && current.processGeneration() > generation) {
      return ProviderOutcome.failure(
          new SessionFailure(
              SessionFailure.Code.ALREADY_ENDED,
              "cannot replace a newer process generation"));
    }
    sequence.accumulateAndGet(generation, Math::max);
    GuestSessionRef ref =
        new GuestSessionRef(
            virtualUserId, packageName, processName, "guest-" + generation, generation);
    active.put(key, ref);
    return ProviderOutcome.success(ref);
  }

  public synchronized boolean isActive(GuestSessionRef ref) {
    if (ref == null) return false;
    return ref.equals(active.get(keyOf(ref)));
  }

  public synchronized boolean end(GuestSessionRef ref) {
    if (ref == null) return false;
    Key key = keyOf(ref);
    GuestSessionRef current = active.get(key);
    if (!ref.equals(current)) return false;
    active.remove(key);
    return true;
  }

  private static SessionFailure validate(
      int virtualUserId, String packageName, String processName, long generation) {
    if (virtualUserId < 0) {
      return new SessionFailure(
          SessionFailure.Code.INVALID_USER, "virtualUserId must be non-negative");
    }
    if (packageName == null || packageName.trim().isEmpty()) {
      return new SessionFailure(
          SessionFailure.Code.INVALID_PACKAGE, "packageName must not be blank");
    }
    if (processName == null || processName.trim().isEmpty()) {
      return new SessionFailure(
          SessionFailure.Code.INVALID_PACKAGE, "processName must not be blank");
    }
    if (generation <= 0) {
      return new SessionFailure(
          SessionFailure.Code.INVALID_PACKAGE, "generation must be positive");
    }
    return null;
  }

  private static Key keyOf(GuestSessionRef ref) {
    return new Key(ref.virtualUserId(), ref.packageName(), ref.processName());
  }
}
