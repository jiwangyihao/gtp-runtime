package io.github.community.gtp.binding;

import io.github.community.gtp.provider.GuestSessionRef;
import io.github.community.gtp.provider.GuestSessionRegistry;
import io.github.community.gtp.provider.KernelIdentity;
import io.github.community.gtp.provider.ProviderOutcome;
import java.util.concurrent.atomic.AtomicBoolean;

/** Linear lease for one service Binder transport and one sender process generation. */
public final class BindingLease {
  private final GuestSessionRegistry sessions;
  private final GuestSessionRef sender;
  private final String targetPackage;
  private final String targetService;
  private final KernelIdentity senderKernelIdentity;
  private final long targetGeneration;
  private final AtomicBoolean alive;
  private final AtomicBoolean closed = new AtomicBoolean();

  public BindingLease(
      GuestSessionRegistry sessions,
      GuestSessionRef sender,
      String targetPackage,
      String targetService,
      KernelIdentity senderKernelIdentity,
      long targetGeneration,
      AtomicBoolean alive) {
    if (sessions == null || sender == null || senderKernelIdentity == null || alive == null) {
      throw new IllegalArgumentException("binding fields must not be null");
    }
    if (targetPackage == null || targetPackage.trim().isEmpty()
        || targetService == null || targetService.trim().isEmpty()) {
      throw new IllegalArgumentException("target must not be blank");
    }
    if (targetGeneration <= 0) throw new IllegalArgumentException("generation must be positive");
    this.sessions = sessions;
    this.sender = sender;
    this.targetPackage = targetPackage;
    this.targetService = targetService;
    this.senderKernelIdentity = senderKernelIdentity;
    this.targetGeneration = targetGeneration;
    this.alive = alive;
  }

  public ProviderOutcome<Scope, BindingFailure> enter(KernelIdentity actualCaller) {
    if (closed.get()) return failure(BindingFailure.Code.CLOSED, "lease is closed");
    if (!sessions.isActive(sender)) {
      return failure(BindingFailure.Code.INVALID_SESSION, "sender generation is stale");
    }
    if (!alive.get()) return failure(BindingFailure.Code.TRANSPORT_DEAD, "binder is dead");
    if (senderKernelIdentity.uid() != actualCaller.uid()
        || (actualCaller.pid() != KernelIdentity.INVALID_PID
            && senderKernelIdentity.pid() != actualCaller.pid())) {
      return failure(
          BindingFailure.Code.KERNEL_IDENTITY_MISMATCH,
          "actual caller " + actualCaller + " does not match " + senderKernelIdentity);
    }
    return ProviderOutcome.success(new Scope(sender, actualCaller));
  }

  public void close() { closed.set(true); }
  public GuestSessionRef sender() { return sender; }
  public String targetPackage() { return targetPackage; }
  public String targetService() { return targetService; }
  public long targetGeneration() { return targetGeneration; }
  public boolean isClosed() { return closed.get(); }

  private <T> ProviderOutcome<T, BindingFailure> failure(
      BindingFailure.Code code, String message) {
    return ProviderOutcome.failure(new BindingFailure(code, message));
  }

  /** Immutable proof used only while one incoming Binder transaction executes. */
  public static final class Scope implements AutoCloseable {
    private final GuestSessionRef sender;
    private final KernelIdentity actualCaller;
    private boolean closed;

    private Scope(GuestSessionRef sender, KernelIdentity actualCaller) {
      this.sender = sender;
      this.actualCaller = actualCaller;
    }

    public GuestSessionRef sender() {
      if (closed) throw new IllegalStateException("scope is closed");
      return sender;
    }

    public KernelIdentity actualCaller() {
      if (closed) throw new IllegalStateException("scope is closed");
      return actualCaller;
    }

    @Override public void close() { closed = true; }
  }
}
