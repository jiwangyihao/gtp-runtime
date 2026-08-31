package io.github.community.gtp.hook;

import io.github.community.gtp.provider.GuestSessionRef;

public interface HookRuntime {
  HookRuntimeResult open(
      GuestSessionRef session, EngineTargetIdentity target, EngineAdapterSpec spec);
  HookRuntimeResult stop(GuestSessionRef session);
}
