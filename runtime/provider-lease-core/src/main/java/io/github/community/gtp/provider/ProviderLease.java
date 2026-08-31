package io.github.community.gtp.provider;

/** A lease is the only caller-facing handle for a Provider transport session. */
public interface ProviderLease<K extends ProviderKind> {
  <R> ProviderOutcome<ProviderReply<R>, CallFailure> call(ProviderOperation<R> operation);

  ProviderOutcome<Void, CloseFailure> close();
}
