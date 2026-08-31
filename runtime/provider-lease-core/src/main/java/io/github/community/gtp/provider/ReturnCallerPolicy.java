package io.github.community.gtp.provider;

/** How the receiving adapter exposes caller semantics to the Provider implementation. */
public enum ReturnCallerPolicy {
  KERNEL_CALLER,
  VERIFIED_GUEST_PRINCIPAL
}
