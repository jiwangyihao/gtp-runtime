package io.github.community.gtp.hook;

public final class HookRuntimeResult {
  private final HookRuntimeStatus status;
  private final HookRuntimeFailure failure;
  private final HookRuntimeLease lease;

  private HookRuntimeResult(HookRuntimeStatus status, HookRuntimeFailure failure, HookRuntimeLease lease) {
    this.status = status;
    this.failure = failure;
    this.lease = lease;
  }

  public static HookRuntimeResult success(HookRuntimeStatus status, HookRuntimeLease lease) {
    return new HookRuntimeResult(status, null, lease);
  }

  public static HookRuntimeResult failure(HookRuntimeStatus status, HookRuntimeFailure failure) {
    return new HookRuntimeResult(status, failure, null);
  }

  public HookRuntimeStatus status() { return status; }
  public HookRuntimeFailure failure() { return failure; }
  public HookRuntimeLease lease() { return lease; }
  public boolean isSuccess() { return failure == null; }
}
