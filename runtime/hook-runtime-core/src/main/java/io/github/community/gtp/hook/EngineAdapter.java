package io.github.community.gtp.hook;

public interface EngineAdapter {
  /** Called exactly once after both fixed libraries have passed identity checks. */
  void onReady(EngineAdapterSpec spec, LibraryReady unity, LibraryReady il2cpp) throws Exception;

  /** Called on disable, close, generation replacement, or process stop. */
  void onStop();
}
