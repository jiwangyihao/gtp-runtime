package io.github.community.gtp.provider;

/** One immutable operation submitted through a Provider lease. */
public interface ProviderOperation<R> {
  String name();

  DeliverySemantics deliverySemantics();

  /** Explicit parent call id for callbacks or re-entrant work; zero means a root call. */
  default long parentCallId() {
    return 0L;
  }
}
