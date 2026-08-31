package io.github.community.gtp.provider;

/** The sole caller-facing transport seam. */
public interface ProviderTransport {
  <K extends ProviderKind>
  ProviderOutcome<ProviderLease<K>, OpenFailure> open(
      GuestSessionRef sender, ProviderTarget<K> target);
}
