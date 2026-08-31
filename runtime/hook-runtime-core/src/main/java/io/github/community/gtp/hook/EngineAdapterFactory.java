package io.github.community.gtp.hook;

import io.github.community.gtp.provider.GuestSessionRef;

public interface EngineAdapterFactory {
  EngineAdapter create(GuestSessionRef session, EngineAdapterSpec spec);
}
