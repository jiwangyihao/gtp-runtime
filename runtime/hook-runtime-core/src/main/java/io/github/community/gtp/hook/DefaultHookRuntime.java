package io.github.community.gtp.hook;

import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.GuestSessionRegistry;
import java.util.HashMap;
import java.util.Map;

/**
 * Small, substrate-neutral state machine. It owns generation checks and adapter lifecycle;
 * Android/Pine/ShadowHook adapters only feed immutable events through this seam.
 */
public final class DefaultHookRuntime implements HookRuntime {
  private static final class Key {
    final int userId;
    final String packageName;
    final String processName;

    Key(GuestSessionRef session) {
      userId = session.virtualUserId();
      packageName = session.packageName();
      processName = session.processName();
    }

    @Override public boolean equals(Object other) {
      if (!(other instanceof Key)) return false;
      Key that = (Key) other;
      return userId == that.userId
          && packageName.equals(that.packageName)
          && processName.equals(that.processName);
    }

    @Override public int hashCode() {
      int result = 31 * userId + packageName.hashCode();
      return 31 * result + processName.hashCode();
    }
  }

  private final GuestSessionRegistry sessions;
  private final EngineAdapterFactory factory;
  private final Map<Key, Lease> active = new HashMap<>();

  public DefaultHookRuntime(GuestSessionRegistry sessions, EngineAdapterFactory factory) {
    if (sessions == null) throw new IllegalArgumentException("sessions must not be null");
    if (factory == null) throw new IllegalArgumentException("factory must not be null");
    this.sessions = sessions;
    this.factory = factory;
  }

  @Override
  public synchronized HookRuntimeResult open(
      GuestSessionRef session, EngineTargetIdentity target, EngineAdapterSpec spec) {
    if (session == null || target == null || spec == null) {
      return failure(HookRuntimeStatus.REJECTED, HookRuntimeFailureCode.INVALID_SESSION, "session/target/spec required");
    }
    if (!sessions.isActive(session)) {
      return failure(HookRuntimeStatus.REJECTED, HookRuntimeFailureCode.SESSION_NOT_ACTIVE, "session is not active");
    }
    if (!spec.matchesSession(session) || !spec.matchesTarget(target)) {
      return failure(HookRuntimeStatus.REJECTED, HookRuntimeFailureCode.PACKAGE_MISMATCH, "adapter target identity does not match session/install record");
    }
    Key key = new Key(session);
    Lease current = active.get(key);
    if (current != null) {
      if (current.session.processGeneration() == session.processGeneration()) {
        return HookRuntimeResult.success(HookRuntimeStatus.REUSED, current);
      }
      if (current.session.processGeneration() > session.processGeneration()) {
        return failure(HookRuntimeStatus.REJECTED, HookRuntimeFailureCode.STALE_GENERATION, "older generation cannot replace active lease");
      }
      current.closeInternal();
    }
    Lease lease = new Lease(session, spec, factory.create(session, spec));
    active.put(key, lease);
    return HookRuntimeResult.success(HookRuntimeStatus.OPENED, lease);
  }

  @Override
  public synchronized HookRuntimeResult stop(GuestSessionRef session) {
    if (session == null) {
      return failure(HookRuntimeStatus.REJECTED, HookRuntimeFailureCode.INVALID_SESSION, "session required");
    }
    Lease lease = active.remove(new Key(session));
    if (lease == null || !lease.session.equals(session)) {
      return failure(HookRuntimeStatus.REJECTED, HookRuntimeFailureCode.STALE_GENERATION, "no matching active lease");
    }
    lease.closeInternal();
    return HookRuntimeResult.success(HookRuntimeStatus.CLOSED, null);
  }

  private static HookRuntimeResult failure(HookRuntimeStatus status, HookRuntimeFailureCode code, String message) {
    return HookRuntimeResult.failure(status, new HookRuntimeFailure(code, message));
  }

  private final class Lease implements HookRuntimeLease {
    private final GuestSessionRef session;
    private final EngineAdapterSpec spec;
    private final EngineAdapter adapter;
    private final Map<LibraryKind, LibraryReady> ready = new HashMap<>();
    private boolean enabled = true;
    private boolean closed;
    private boolean adapterReady;
    private HookRuntimeFailure failure;

    Lease(GuestSessionRef session, EngineAdapterSpec spec, EngineAdapter adapter) {
      if (adapter == null) throw new IllegalArgumentException("adapter factory returned null");
      this.session = session;
      this.spec = spec;
      this.adapter = adapter;
    }

    @Override public GuestSessionRef session() { return session; }

    @Override public synchronized HookRuntimeResult onLibraryReady(LibraryReady event) {
      if (closed) return failure(HookRuntimeStatus.CLOSED, HookRuntimeFailureCode.CLOSED, "lease closed");
      if (!enabled) return failure(HookRuntimeStatus.DISABLED, HookRuntimeFailureCode.DISABLED, "lease disabled");
      if (!session.equals(event == null ? null : event.session())) {
        return failure(HookRuntimeStatus.REJECTED, HookRuntimeFailureCode.STALE_GENERATION, "event session does not match lease");
      }
      if (!spec.matchesLibrary(event)) {
        HookRuntimeFailureCode code = spec.buildId(event.kind()).equalsIgnoreCase(event.buildId())
            ? HookRuntimeFailureCode.ARTIFACT_MISMATCH : HookRuntimeFailureCode.BUILD_MISMATCH;
        failure = new HookRuntimeFailure(code, "library identity rejected");
        return HookRuntimeResult.failure(HookRuntimeStatus.REJECTED, failure);
      }
      LibraryReady previous = ready.get(event.kind());
      if (previous != null) {
        boolean same = previous.buildId().equalsIgnoreCase(event.buildId())
            && previous.sha256().equalsIgnoreCase(event.sha256())
            && previous.baseAddress() == event.baseAddress();
        return same
            ? HookRuntimeResult.success(adapterReady ? HookRuntimeStatus.READY : HookRuntimeStatus.DUPLICATE, this)
            : failure(HookRuntimeStatus.REJECTED, HookRuntimeFailureCode.ARTIFACT_MISMATCH, "library identity changed");
      }
      ready.put(event.kind(), event);
      if (!ready.containsKey(LibraryKind.UNITY) || !ready.containsKey(LibraryKind.IL2CPP)) {
        return HookRuntimeResult.success(HookRuntimeStatus.WAITING_FOR_LIBRARY, this);
      }
      try {
        adapter.onReady(spec, ready.get(LibraryKind.UNITY), ready.get(LibraryKind.IL2CPP));
        adapterReady = true;
        return HookRuntimeResult.success(HookRuntimeStatus.READY, this);
      } catch (Exception error) {
        failure = new HookRuntimeFailure(HookRuntimeFailureCode.ADAPTER_FAILURE, error.toString());
        return HookRuntimeResult.failure(HookRuntimeStatus.FAILED, failure);
      }
    }

    @Override public synchronized HookRuntimeResult state() {
      if (closed) return HookRuntimeResult.success(HookRuntimeStatus.CLOSED, this);
      if (failure != null) return HookRuntimeResult.failure(HookRuntimeStatus.FAILED, failure);
      if (!enabled) return HookRuntimeResult.success(HookRuntimeStatus.DISABLED, this);
      return HookRuntimeResult.success(adapterReady ? HookRuntimeStatus.READY : HookRuntimeStatus.WAITING_FOR_LIBRARY, this);
    }

    @Override public synchronized HookRuntimeResult enable() {
      if (closed) return failure(HookRuntimeStatus.CLOSED, HookRuntimeFailureCode.CLOSED, "lease closed");
      enabled = true;
      return state();
    }

    @Override public synchronized HookRuntimeResult disable() {
      if (closed) return failure(HookRuntimeStatus.CLOSED, HookRuntimeFailureCode.CLOSED, "lease closed");
      enabled = false;
      adapter.onStop();
      adapterReady = false;
      return HookRuntimeResult.success(HookRuntimeStatus.DISABLED, this);
    }

    @Override public synchronized HookRuntimeResult close() {
      if (closed) return HookRuntimeResult.success(HookRuntimeStatus.CLOSED, this);
      closeInternal();
      active.remove(new Key(session));
      return HookRuntimeResult.success(HookRuntimeStatus.CLOSED, null);
    }

    synchronized void closeInternal() {
      if (closed) return;
      closed = true;
      adapter.onStop();
      ready.clear();
      adapterReady = false;
    }
  }
}
