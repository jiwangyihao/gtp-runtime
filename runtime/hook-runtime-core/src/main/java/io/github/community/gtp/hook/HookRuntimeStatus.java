package io.github.community.gtp.hook;

public enum HookRuntimeStatus {
  OPENED,
  REUSED,
  WAITING_FOR_LIBRARY,
  READY,
  DUPLICATE,
  DISABLED,
  CLOSED,
  REJECTED,
  FAILED
}
