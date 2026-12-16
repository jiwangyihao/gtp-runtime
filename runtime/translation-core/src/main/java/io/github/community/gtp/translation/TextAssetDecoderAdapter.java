package io.github.community.gtp.translation;

/** A profile-aware decoder selected by a registry at a stable text seam. */
public interface TextAssetDecoderAdapter extends TextAssetDecoder {
  /** Stable provenance identifier included in successful codec names and diagnostics. */
  String id();

  /** Returns whether this adapter owns the supplied game/profile context. */
  boolean supports(DecodeContext context);
}
