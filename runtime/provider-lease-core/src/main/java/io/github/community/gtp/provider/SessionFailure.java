package io.github.community.gtp.provider;

/** Failure to start or end a guest session. */
public final class SessionFailure {
  public enum Code {
    INVALID_PACKAGE,
    INVALID_USER,
    ALREADY_ENDED,
    INTERNAL
  }

  private final Code code;
  private final String message;

  public SessionFailure(Code code, String message) {
    if (code == null) throw new IllegalArgumentException("code must not be null");
    this.code = code;
    this.message = message == null ? "" : message;
  }

  public Code code() { return code; }
  public String message() { return message; }

  @Override
  public String toString() {
    return "SessionFailure{" + "code=" + code + ", message='" + message + '\'' + '}';
  }
}
