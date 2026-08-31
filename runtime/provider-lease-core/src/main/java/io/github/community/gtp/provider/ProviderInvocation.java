package io.github.community.gtp.provider;

/** Sealed per-call identity and lineage generated inside the lease module. */
public final class ProviderInvocation<R> {
  private final long callId;
  private final long parentCallId;
  private final long leaseNonce;
  private final ProviderBinding binding;
  private final ProviderOperation<R> operation;

  ProviderInvocation(
      long callId,
      long parentCallId,
      long leaseNonce,
      ProviderBinding binding,
      ProviderOperation<R> operation) {
    this.callId = callId;
    this.parentCallId = parentCallId;
    this.leaseNonce = leaseNonce;
    this.binding = binding;
    this.operation = operation;
  }

  public long callId() { return callId; }
  public long parentCallId() { return parentCallId; }
  public long leaseNonce() { return leaseNonce; }
  public ProviderBinding binding() { return binding; }
  public ProviderOperation<R> operation() { return operation; }
}
