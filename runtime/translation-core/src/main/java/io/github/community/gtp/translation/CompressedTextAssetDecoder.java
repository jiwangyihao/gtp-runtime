package io.github.community.gtp.translation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/** Compressed payload adapters shared by all engines and game versions. */
public final class CompressedTextAssetDecoder implements TextAssetDecoder {
  private static final int MAX_OUTPUT_BYTES = 16 * 1024 * 1024;
  private final StandardTextAssetDecoder textDecoder = new StandardTextAssetDecoder();

  @Override public DecodeResult decode(byte[] payload, DecodeContext context) {
    if (payload == null || payload.length == 0) return DecodeResult.rejected("empty-payload");
    if (isGzip(payload)) return decodeStream(payload, true, "gzip", context);
    if (isZlib(payload)) return decodeStream(payload, false, "zlib", context);
    if (isLz4Frame(payload)) {
      try {
        return decoded(Lz4FrameDecoder.decode(payload), "lz4-frame", context);
      } catch (IllegalArgumentException error) {
        return DecodeResult.rejected("lz4-frame-invalid:" + error.getMessage());
      }
    }
    return DecodeResult.rejected("no-supported-compression-frame");
  }

  private DecodeResult decodeStream(byte[] payload, boolean gzip, String codec, DecodeContext context) {
    try (ByteArrayInputStream input = new ByteArrayInputStream(payload);
         java.io.InputStream stream = gzip ? new GZIPInputStream(input) : new InflaterInputStream(input);
         ByteArrayOutputStream output = new ByteArrayOutputStream()) {
      byte[] buffer = new byte[8192];
      int count;
      while ((count = stream.read(buffer)) != -1) {
        if (output.size() > MAX_OUTPUT_BYTES - count) {
          return DecodeResult.rejected(codec + "-output-too-large");
        }
        output.write(buffer, 0, count);
      }
      return decoded(output.toByteArray(), codec, context);
    } catch (IOException error) {
      return DecodeResult.rejected(codec + "-invalid:" + error.getClass().getSimpleName());
    }
  }

  private DecodeResult decoded(byte[] unpacked, String codec, DecodeContext context) {
    DecodeResult result = textDecoder.decode(unpacked, context);
    return result.isDecoded()
        ? DecodeResult.decoded(codec + "+" + result.codec(), result.text())
        : DecodeResult.rejected(codec + "+" + result.reason());
  }

  private static boolean isGzip(byte[] payload) {
    return payload.length >= 2 && (payload[0] & 0xff) == 0x1f && (payload[1] & 0xff) == 0x8b;
  }

  private static boolean isZlib(byte[] payload) {
    if (payload.length < 2) return false;
    int cmf = payload[0] & 0xff;
    int flg = payload[1] & 0xff;
    return (cmf & 0x0f) == 8 && (cmf >>> 4) <= 7 && ((cmf << 8) + flg) % 31 == 0;
  }

  private static boolean isLz4Frame(byte[] payload) {
    return payload.length >= 4 && (payload[0] & 0xff) == 0x04
        && (payload[1] & 0xff) == 0x22 && (payload[2] & 0xff) == 0x4d
        && (payload[3] & 0xff) == 0x18;
  }


}
