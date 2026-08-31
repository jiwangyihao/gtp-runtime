package io.github.community.gtp.provider;

/** Failure of a call made through a Provider lease. */
public final class CallFailure {
  public enum Code {
    CLOSED,
    STALE_LEASE,
    TRANSPORT_DEAD,
    PROVIDER_RESTARTED,
    WRONG_ENDPOINT,
    SECURITY_REJECTED,
    REMOTE_ERROR,
    INTERNAL,
    INDETERMINATE_DELIVERY
  }

  private final Code code;
  private final DeliveryPhase phase;
  private final DeliverySemantics semantics;
  private final long callId;
  private final String authority;
  private final long transportGeneration;
  private final String message;
  private final Throwable cause;

  public CallFailure(
      Code code,
      DeliveryPhase phase,
      DeliverySemantics semantics,
      long callId,
      String authority,
      long transportGeneration,
      String message,
      Throwable cause) {
    if (code == null) throw new IllegalArgumentException("code must not be null");
    if (phase == null) throw new IllegalArgumentException("phase must not be null");
    if (semantics == null) throw new IllegalArgumentException("semantics must not be null");
    this.code = code;
    this.phase = phase;
    this.semantics = semantics;
    this.callId = callId;
    this.authority = authority;
    this.transportGeneration = transportGeneration;
    this.message = message == null ? "" : message;
    this.cause = cause;
  }

  public Code code() { return code; }
  public DeliveryPhase phase() { return phase; }
  public DeliverySemantics semantics() { return semantics; }
  public long callId() { return callId; }
  public String authority() { return authority; }
  public long transportGeneration() { return transportGeneration; }
  public String message() { return message; }
  public Throwable cause() { return cause; }

  @Override
  public String toString() {
    return "CallFailure{" + "code=" + code + ", phase=" + phase + ", semantics=" + semantics + ", callId=" + callId + ", authority='" + authority + '\'' + ", transportGeneration=" + transportGeneration + ", message='" + message + '\'' + '}';
  }
}
