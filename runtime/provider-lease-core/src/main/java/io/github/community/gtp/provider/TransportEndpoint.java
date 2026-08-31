package io.github.community.gtp.provider;

/** Adapter-owned transport handle; Android adapters wrap one concrete Binder. */
public interface TransportEndpoint {
  String id();

  boolean isAlive();

  void linkToDeath(Runnable callback);

  void unlinkToDeath(Runnable callback);
}
