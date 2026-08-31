package io.github.community.gtp.provider;

/** Adapter-level failure before the transport module adds lease and lineage context. */
public final class AdapterFailure {
  private final CallFailure.Code code;
  private final DeliveryPhase phase;
  private final String message;
  private final Throwable cause;

  public AdapterFailure(CallFailure.Code code, DeliveryPhase phase, String message, Throwable cause) {
    if (code == null || phase == null) {
      throw new IllegalArgumentException("code and phase must not be null");
    }
    this.code = code;
    this.phase = phase;
    this.message = message == null ? "" : message;
    this.cause = cause;
  }

  public CallFailure.Code code() { return code; }
  public DeliveryPhase phase() { return phase; }
  public String message() { return message; }
  public Throwable cause() { return cause; }
}
