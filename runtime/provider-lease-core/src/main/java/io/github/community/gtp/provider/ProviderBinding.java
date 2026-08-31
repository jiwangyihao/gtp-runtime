package io.github.community.gtp.provider;

/** Immutable transport binding observed at lease creation. */
public final class ProviderBinding {
  private final ProviderTarget<?> target;
  private final GuestSessionRef sender;
  private final KernelIdentity senderKernel;
  private final KernelIdentity receiverKernel;
  private final long providerGeneration;
  private final long transportGeneration;
  private final ProjectionPolicy projectionPolicy;
  private final ReturnCallerPolicy returnCallerPolicy;
  private final TransportEndpoint endpoint;

  public ProviderBinding(
      ProviderTarget<?> target,
      GuestSessionRef sender,
      KernelIdentity senderKernel,
      KernelIdentity receiverKernel,
      long providerGeneration,
      long transportGeneration,
      ProjectionPolicy projectionPolicy,
      ReturnCallerPolicy returnCallerPolicy,
      TransportEndpoint endpoint) {
    if (target == null || sender == null || senderKernel == null || receiverKernel == null) {
      throw new IllegalArgumentException("binding identity fields must not be null");
    }
    if (providerGeneration <= 0 || transportGeneration <= 0) {
      throw new IllegalArgumentException("generations must be positive");
    }
    if (projectionPolicy == null || returnCallerPolicy == null || endpoint == null) {
      throw new IllegalArgumentException("policies and endpoint must not be null");
    }
    this.target = target;
    this.sender = sender;
    this.senderKernel = senderKernel;
    this.receiverKernel = receiverKernel;
    this.providerGeneration = providerGeneration;
    this.transportGeneration = transportGeneration;
    this.projectionPolicy = projectionPolicy;
    this.returnCallerPolicy = returnCallerPolicy;
    this.endpoint = endpoint;
  }

  public ProviderTarget<?> target() { return target; }
  public GuestSessionRef sender() { return sender; }
  public KernelIdentity senderKernel() { return senderKernel; }
  public KernelIdentity receiverKernel() { return receiverKernel; }
  public long providerGeneration() { return providerGeneration; }
  public long transportGeneration() { return transportGeneration; }
  public ProjectionPolicy projectionPolicy() { return projectionPolicy; }
  public ReturnCallerPolicy returnCallerPolicy() { return returnCallerPolicy; }
  public TransportEndpoint endpoint() { return endpoint; }
}
