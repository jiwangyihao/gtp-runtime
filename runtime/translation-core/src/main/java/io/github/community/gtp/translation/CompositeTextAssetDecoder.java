package io.github.community.gtp.translation;

import java.util.Arrays;
import java.util.List;

/** Ordered codec pipeline shared by all Engine Adapters. */
public final class CompositeTextAssetDecoder implements TextAssetDecoder {
  private final TextAssetDecoderRegistry registry;

  public CompositeTextAssetDecoder() {
    this(Arrays.asList(new StandardTextAssetDecoder(), new CompressedTextAssetDecoder()));
  }

  public CompositeTextAssetDecoder(List<? extends TextAssetDecoder> decoders) {
    this.registry = new TextAssetDecoderRegistry(decoders);
  }

  @Override public DecodeResult decode(byte[] payload, DecodeContext context) {
    return registry.decode(payload, context);
  }
}
