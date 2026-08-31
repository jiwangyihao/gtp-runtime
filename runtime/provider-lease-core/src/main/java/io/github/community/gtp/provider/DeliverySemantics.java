package io.github.community.gtp.provider;

/** Whether retrying an operation could duplicate an externally visible effect. */
public enum DeliverySemantics {
  IDEMPOTENT,
  NON_IDEMPOTENT
}
