package io.github.community.gtp.hook;

import io.github.community.gtp.provider.GuestSessionRef;

public interface HookRuntimeLease {
  GuestSessionRef session();
  HookRuntimeResult onLibraryReady(LibraryReady event);
  HookRuntimeResult state();
  HookRuntimeResult enable();
  HookRuntimeResult disable();
  HookRuntimeResult close();
}
