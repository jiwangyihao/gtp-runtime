package io.github.community.gtp.provider;

/** Failure while opening a Provider transport lease. */
public final class OpenFailure {
  public enum Code {
    INVALID_SENDER,
    UNKNOWN_AUTHORITY,
    UNSUPPORTED_KIND,
    ENDPOINT_UNAVAILABLE,
    GENERATION_UNAVAILABLE,
    SECURITY_REJECTED,
    INTERNAL
  }

  private final Code code;
  private final String authority;
  private final String message;
  private final Throwable cause;

  public OpenFailure(Code code, String authority, String message, Throwable cause) {
    if (code == null) throw new IllegalArgumentException("code must not be null");
    this.code = code;
    this.authority = authority;
    this.message = message == null ? "" : message;
    this.cause = cause;
  }

  public Code code() { return code; }
  public String authority() { return authority; }
  public String message() { return message; }
  public Throwable cause() { return cause; }

  @Override
  public String toString() {
    return "OpenFailure{" + "code=" + code + ", authority='" + authority + '\'' + ", message='" + message + '\'' + '}';
  }
}
