package io.github.community.gtp.provider;

/** Adapter-facing operation with an immutable payload. */
public interface ProviderRequest<R> extends ProviderOperation<R> {
  Object payload();
}
