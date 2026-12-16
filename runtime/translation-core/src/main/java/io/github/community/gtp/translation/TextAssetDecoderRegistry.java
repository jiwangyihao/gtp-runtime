package io.github.community.gtp.translation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Selects one owning profile adapter; a rejected ciphertext never falls back to plain text. */
public final class TextAssetDecoderRegistry implements TextAssetDecoder {
  private final List<TextAssetDecoder> decoders;

  public TextAssetDecoderRegistry(List<? extends TextAssetDecoder> decoders) {
    if (decoders == null) throw new NullPointerException("decoders");
    List<TextAssetDecoder> copy = new ArrayList<>(decoders.size());
    for (TextAssetDecoder decoder : decoders) {
      if (decoder == null) throw new NullPointerException("decoder");
      copy.add(decoder);
    }
    this.decoders = Collections.unmodifiableList(copy);
  }

  @Override public DecodeResult decode(byte[] payload, DecodeContext context) {
    if (payload == null || payload.length == 0) return DecodeResult.rejected("empty-payload");
    TextAssetDecoderAdapter selected = null;
    for (TextAssetDecoder decoder : decoders) {
      if (decoder instanceof TextAssetDecoderAdapter
          && ((TextAssetDecoderAdapter) decoder).supports(context)) {
        if (selected != null) return DecodeResult.rejected("ambiguous-profile-decoder");
        selected = (TextAssetDecoderAdapter) decoder;
      }
    }
    if (selected != null) return selected.decode(payload, context);
    StringBuilder reasons = new StringBuilder();
    for (TextAssetDecoder decoder : decoders) {
      if (decoder instanceof TextAssetDecoderAdapter) continue;
      DecodeResult result = decoder.decode(payload, context);
      if (result.isDecoded()) return result;
      appendReason(reasons, result.reason());
    }
    return DecodeResult.rejected("fallback-rejected:" + reasons);
  }

  private static void appendReason(StringBuilder reasons, String reason) {
    if (reasons.length() > 0) reasons.append(';');
    reasons.append(reason);
  }
}
