package io.github.community.gtp.provider;

/** Current status of the exact endpoint generation bound to a lease. */
public enum BindingStatus {
  CURRENT,
  TRANSPORT_DEAD,
  PROVIDER_RESTARTED
}
