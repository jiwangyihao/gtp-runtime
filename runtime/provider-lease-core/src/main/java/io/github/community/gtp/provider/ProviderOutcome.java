package io.github.community.gtp.provider;

/** Success or structured failure without default-value fallbacks. */
public final class ProviderOutcome<T, F> {
  private final T value;
  private final F failure;

  private ProviderOutcome(T value, F failure) {
    this.value = value;
    this.failure = failure;
  }

  public static <T, F> ProviderOutcome<T, F> success(T value) {
    return new ProviderOutcome<>(value, null);
  }

  public static <T, F> ProviderOutcome<T, F> failure(F failure) {
    if (failure == null) {
      throw new IllegalArgumentException("failure must not be null");
    }
    return new ProviderOutcome<>(null, failure);
  }

  public boolean isSuccess() {
    return failure == null;
  }

  public T value() {
    if (!isSuccess()) {
      throw new IllegalStateException("outcome is a failure");
    }
    return value;
  }

  public F failure() {
    if (isSuccess()) {
      throw new IllegalStateException("outcome is a success");
    }
    return failure;
  }
}
