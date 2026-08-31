package io.github.community.gtp.hook;

public final class HookRuntimeFailure {
  private final HookRuntimeFailureCode code;
  private final String message;

  public HookRuntimeFailure(HookRuntimeFailureCode code, String message) {
    if (code == null) throw new IllegalArgumentException("code must not be null");
    this.code = code;
    this.message = message == null ? "" : message;
  }

  public HookRuntimeFailureCode code() { return code; }
  public String message() { return message; }

  @Override
  public String toString() {
    return "HookRuntimeFailure{" + code + ":" + message + "}";
  }
}
