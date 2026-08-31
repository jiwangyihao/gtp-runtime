package io.github.community.gtp.provider;

/** A typed adapter can only open and execute one Provider kind. */
public interface ProviderAdapter<K extends ProviderKind> {
  K kind();

  ProviderOutcome<ProviderBinding, OpenFailure> open(
      GuestSessionRef sender, ProviderTarget<K> target);

  <R> ProviderOutcome<R, AdapterFailure> call(ProviderInvocation<R> invocation);

  ProviderOutcome<Void, AdapterFailure> close(ProviderBinding binding);

  BindingStatus status(ProviderBinding binding);
}
