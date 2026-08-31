package io.github.community.gtp.binding;

/** Structured failure for opening or entering a service binding lease. */
public final class BindingFailure {
  public enum Code {
    INVALID_SESSION,
    KERNEL_IDENTITY_MISMATCH,
    TRANSPORT_DEAD,
    CLOSED
  }

  private final Code code;
  private final String message;

  public BindingFailure(Code code, String message) {
    if (code == null) throw new IllegalArgumentException("code must not be null");
    this.code = code;
    this.message = message == null ? "" : message;
  }

  public Code code() { return code; }
  public String message() { return message; }

  @Override public String toString() {
    return "BindingFailure{" + "code=" + code + ", message='" + message + "'}";
  }
}
