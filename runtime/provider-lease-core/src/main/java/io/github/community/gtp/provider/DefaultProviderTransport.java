package io.github.community.gtp.provider;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** Thread-safe lease table; callers only receive opaque lease handles. */
public final class DefaultProviderTransport implements ProviderTransport {
  private final GuestSessionRegistry sessions;
  private final ProviderAdapter<SystemProviderKind> systemAdapter;
  private final ProviderAdapter<VirtualProviderKind> virtualAdapter;
  private final AtomicLong nonceSequence = new AtomicLong();
  private final AtomicLong callSequence = new AtomicLong();
  private final Map<ProviderLease<?>, LeaseState<?>> leases =
      Collections.synchronizedMap(new IdentityHashMap<ProviderLease<?>, LeaseState<?>>());
  private final Map<GuestSessionRef, Set<LeaseState<?>>> leasesBySession = new java.util.HashMap<>();

  public DefaultProviderTransport(
      GuestSessionRegistry sessions,
      ProviderAdapter<SystemProviderKind> systemAdapter,
      ProviderAdapter<VirtualProviderKind> virtualAdapter) {
    if (sessions == null || systemAdapter == null || virtualAdapter == null) {
      throw new IllegalArgumentException("transport dependencies must not be null");
    }
    this.sessions = sessions;
    this.systemAdapter = systemAdapter;
    this.virtualAdapter = virtualAdapter;
  }

  @Override
  public synchronized <K extends ProviderKind>
      ProviderOutcome<ProviderLease<K>, OpenFailure> open(
          GuestSessionRef sender, ProviderTarget<K> target) {
    if (!sessions.isActive(sender)) {
      return ProviderOutcome.failure(
          new OpenFailure(
              OpenFailure.Code.INVALID_SENDER,
              target == null ? null : target.authority(),
              "guest session is not active",
              null));
    }
    if (target == null) {
      return ProviderOutcome.failure(
          new OpenFailure(OpenFailure.Code.UNKNOWN_AUTHORITY, null, "target is null", null));
    }
    ProviderAdapter<K> adapter = adapterFor(target.kind());
    if (adapter == null) {
      return ProviderOutcome.failure(
          new OpenFailure(
              OpenFailure.Code.UNSUPPORTED_KIND,
              target.authority(),
              "unsupported provider kind",
              null));
    }
    ProviderOutcome<ProviderBinding, OpenFailure> opened = adapter.open(sender, target);
    if (!opened.isSuccess()) return ProviderOutcome.failure(opened.failure());
    ProviderBinding binding = opened.value();
    if (!binding.sender().equals(sender) || !binding.target().equals(target)) {
      adapter.close(binding);
      return ProviderOutcome.failure(
          new OpenFailure(
              OpenFailure.Code.SECURITY_REJECTED,
              target.authority(),
              "adapter returned a binding for a different sender or target",
              null));
    }
    LeaseState<K> state =
        new LeaseState<>(
            this,
            sender,
            target,
            adapter,
            binding,
            nonceSequence.incrementAndGet());
    binding.endpoint().linkToDeath(state.deathCallback);
    if (!binding.endpoint().isAlive()) {
      state.invalidate(CallFailure.Code.TRANSPORT_DEAD);
      binding.endpoint().unlinkToDeath(state.deathCallback);
      adapter.close(binding);
      return ProviderOutcome.failure(
          new OpenFailure(
              OpenFailure.Code.ENDPOINT_UNAVAILABLE,
              target.authority(),
              "endpoint died while opening lease",
              null));
    }
    leases.put(state, state);
    leasesBySession.computeIfAbsent(sender, ignored -> identitySet()).add(state);
    return ProviderOutcome.success(state);
  }

  public synchronized boolean endSession(GuestSessionRef sender) {
    if (!sessions.end(sender)) return false;
    Set<LeaseState<?>> states = leasesBySession.remove(sender);
    if (states != null) {
      for (LeaseState<?> state : states.toArray(new LeaseState<?>[0])) {
        state.invalidate(CallFailure.Code.STALE_LEASE);
      }
    }
    return true;
  }

  private synchronized void forget(LeaseState<?> state) {
    leases.remove(state);
    Set<LeaseState<?>> states = leasesBySession.get(state.sender);
    if (states != null) {
      states.remove(state);
      if (states.isEmpty()) leasesBySession.remove(state.sender);
    }
  }

  @SuppressWarnings("unchecked")
  private <K extends ProviderKind> ProviderAdapter<K> adapterFor(K kind) {
    if (kind == SystemProviderKind.INSTANCE) {
      return (ProviderAdapter<K>) systemAdapter;
    }
    if (kind == VirtualProviderKind.INSTANCE) {
      return (ProviderAdapter<K>) virtualAdapter;
    }
    return null;
  }

  private static Set<LeaseState<?>> identitySet() {
    return Collections.newSetFromMap(new IdentityHashMap<LeaseState<?>, Boolean>());
  }

  private final class LeaseState<K extends ProviderKind> implements ProviderLease<K> {
    private final DefaultProviderTransport owner;
    private final GuestSessionRef sender;
    private final ProviderTarget<K> target;
    private final ProviderAdapter<K> adapter;
    private final ProviderBinding binding;
    private final long leaseNonce;
    private final Runnable deathCallback;
    private boolean closed;
    private CallFailure.Code invalidation;

    LeaseState(
        DefaultProviderTransport owner,
        GuestSessionRef sender,
        ProviderTarget<K> target,
        ProviderAdapter<K> adapter,
        ProviderBinding binding,
        long leaseNonce) {
      this.owner = owner;
      this.sender = sender;
      this.target = target;
      this.adapter = adapter;
      this.binding = binding;
      this.leaseNonce = leaseNonce;
      this.deathCallback = () -> invalidate(CallFailure.Code.TRANSPORT_DEAD);
    }

    @Override
    public synchronized <R> ProviderOutcome<ProviderReply<R>, CallFailure> call(
        ProviderOperation<R> operation) {
      if (operation == null || operation.deliverySemantics() == null) {
        throw new IllegalArgumentException("operation and delivery semantics must not be null");
      }
      long callId = callSequence.incrementAndGet();
      CallFailure.Code unavailable = unavailableCode();
      if (unavailable != null) {
        return ProviderOutcome.failure(
            failure(
                unavailable,
                DeliveryPhase.NOT_SENT,
                operation.deliverySemantics(),
                callId,
                "lease is not current",
                null));
      }
      ProviderInvocation<R> invocation =
          new ProviderInvocation<>(
              callId, operation.parentCallId(), leaseNonce, binding, operation);
      ProviderOutcome<R, AdapterFailure> result = adapter.call(invocation);
      if (result.isSuccess()) {
        return ProviderOutcome.success(
            new ProviderReply<>(
                result.value(),
                callId,
                binding.transportGeneration(),
                binding.providerGeneration()));
      }
      AdapterFailure adapterFailure = result.failure();
      CallFailure.Code code = adapterFailure.code();
      if (operation.deliverySemantics() == DeliverySemantics.NON_IDEMPOTENT
          && adapterFailure.phase() == DeliveryPhase.POSSIBLY_DELIVERED) {
        code = CallFailure.Code.INDETERMINATE_DELIVERY;
      }
      return ProviderOutcome.failure(
          failure(
              code,
              adapterFailure.phase(),
              operation.deliverySemantics(),
              callId,
              adapterFailure.message(),
              adapterFailure.cause()));
    }

    @Override
    public synchronized ProviderOutcome<Void, CloseFailure> close() {
      if (closed) return ProviderOutcome.success(null);
      closed = true;
      binding.endpoint().unlinkToDeath(deathCallback);
      owner.forget(this);
      ProviderOutcome<Void, AdapterFailure> result = adapter.close(binding);
      if (result.isSuccess()) return ProviderOutcome.success(null);
      return ProviderOutcome.failure(
          new CloseFailure(
              target.authority(), result.failure().message(), result.failure().cause()));
    }


    synchronized void invalidate(CallFailure.Code code) {
      if (closed || invalidation != null) return;
      invalidation = code;
      binding.endpoint().unlinkToDeath(deathCallback);
      owner.forget(this);
    }

    private CallFailure.Code unavailableCode() {
      if (closed) return CallFailure.Code.CLOSED;
      if (invalidation != null) return invalidation;
      if (!sessions.isActive(sender)) return CallFailure.Code.STALE_LEASE;
      BindingStatus status = adapter.status(binding);
      if (status == BindingStatus.TRANSPORT_DEAD) return CallFailure.Code.TRANSPORT_DEAD;
      if (status == BindingStatus.PROVIDER_RESTARTED) return CallFailure.Code.PROVIDER_RESTARTED;
      return null;
    }

    private CallFailure failure(
        CallFailure.Code code,
        DeliveryPhase phase,
        DeliverySemantics semantics,
        long callId,
        String message,
        Throwable cause) {
      return new CallFailure(
          code,
          phase,
          semantics,
          callId,
          target.authority(),
          binding.transportGeneration(),
          message,
          cause);
    }
  }
}
