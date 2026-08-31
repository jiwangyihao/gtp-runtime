package io.github.community.gtp.provider;

/** Reply value plus the exact call and transport generation that produced it. */
public final class ProviderReply<R> {
  private final R value;
  private final long callId;
  private final long transportGeneration;
  private final long providerGeneration;

  public ProviderReply(R value, long callId, long transportGeneration, long providerGeneration) {
    this.value = value;
    this.callId = callId;
    this.transportGeneration = transportGeneration;
    this.providerGeneration = providerGeneration;
  }

  public R value() { return value; }
  public long callId() { return callId; }
  public long transportGeneration() { return transportGeneration; }
  public long providerGeneration() { return providerGeneration; }
}
