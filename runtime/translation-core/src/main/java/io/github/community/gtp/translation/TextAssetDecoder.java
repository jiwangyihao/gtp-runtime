package io.github.community.gtp.translation;

import java.util.Objects;

/**
 * Engine-independent conversion seam for opaque text payloads.
 * Implementations must either return a verified text value or an explicit rejection;
 * callers must never treat a guessed decode as a translation rule.
 */
public interface TextAssetDecoder {
  DecodeResult decode(byte[] payload, DecodeContext context);

  final class DecodeContext {
    private final String packageName;
    private final String assetName;
    private final String profileRef;

    public DecodeContext(String packageName, String assetName, String profileRef) {
      this.packageName = requireText(packageName, "packageName");
      this.assetName = requireText(assetName, "assetName");
      this.profileRef = requireText(profileRef, "profileRef");
    }

    public String packageName() { return packageName; }
    public String assetName() { return assetName; }
    public String profileRef() { return profileRef; }
  }

  final class DecodeResult {
    public enum Status { DECODED, REJECTED }

    private final Status status;
    private final String codec;
    private final String text;
    private final String reason;

    private DecodeResult(Status status, String codec, String text, String reason) {
      this.status = Objects.requireNonNull(status, "status");
      this.codec = codec;
      this.text = text;
      this.reason = reason;
    }

    public static DecodeResult decoded(String codec, String text) {
      return new DecodeResult(Status.DECODED, requireText(codec, "codec"),
          requireText(text, "text"), null);
    }

    public static DecodeResult rejected(String reason) {
      return new DecodeResult(Status.REJECTED, null, null, requireText(reason, "reason"));
    }

    public Status status() { return status; }
    public String codec() { return codec; }
    public String text() { return text; }
    public String reason() { return reason; }
    public boolean isDecoded() { return status == Status.DECODED; }
  }

  static String requireText(String value, String name) {
    if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException(name + " must not be blank");
    return value;
  }
}
