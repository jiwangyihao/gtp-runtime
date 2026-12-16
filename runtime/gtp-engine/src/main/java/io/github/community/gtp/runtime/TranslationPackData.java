package io.github.community.gtp.runtime;

import io.github.community.gtp.community.TranslationPack;
import io.github.community.gtp.hook.GameAdapterProfile;

/** A verified pack and its install-matched profile for one translation session. */
public final class TranslationPackData {
  public final String key;
  public final TranslationPack pack;
  public final GameAdapterProfile profile;

  private TranslationPackData(String key, TranslationPack pack, GameAdapterProfile profile) {
    this.key = key;
    this.pack = pack;
    this.profile = profile;
  }

  public static TranslationPackData of(String key, TranslationPack pack, GameAdapterProfile profile) {
    return new TranslationPackData(key, pack, profile);
  }
}
