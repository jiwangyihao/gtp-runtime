package io.github.community.gtp.provider;

/** Failure while closing a lease. */
public final class CloseFailure {
  private final String authority;
  private final String message;
  private final Throwable cause;

  public CloseFailure(String authority, String message, Throwable cause) {
    this.authority = authority;
    this.message = message == null ? "" : message;
    this.cause = cause;
  }

  public String authority() { return authority; }
  public String message() { return message; }
  public Throwable cause() { return cause; }
}
