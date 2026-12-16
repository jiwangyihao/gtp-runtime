package io.github.community.gtp.translation;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Conservative built-in adapters for payloads whose encoding is self-evident. */
public final class StandardTextAssetDecoder implements TextAssetDecoder {
  @Override public DecodeResult decode(byte[] payload, DecodeContext context) {
    if (payload == null || payload.length == 0) return DecodeResult.rejected("empty-payload");
    if (payload.length >= 2) {
      if (payload[0] == (byte) 0xff && payload[1] == (byte) 0xfe) {
        return strict(payload, 2, StandardCharsets.UTF_16LE, "utf-16le");
      }
      if (payload[0] == (byte) 0xfe && payload[1] == (byte) 0xff) {
        return strict(payload, 2, StandardCharsets.UTF_16BE, "utf-16be");
      }
    }
    int offset = payload.length >= 3 && payload[0] == (byte) 0xef
        && payload[1] == (byte) 0xbb && payload[2] == (byte) 0xbf ? 3 : 0;
    return strict(payload, offset, StandardCharsets.UTF_8, "utf-8");
  }

  private static DecodeResult strict(byte[] payload, int offset,
      java.nio.charset.Charset charset, String name) {
    try {
      String text = charset.newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(payload, offset, payload.length - offset)).toString();
      if (!isPlausible(text)) return DecodeResult.rejected(name + "-non-text");
      return DecodeResult.decoded(name, text);
    } catch (CharacterCodingException error) {
      return DecodeResult.rejected("no-verified-standard-text-codec");
    }
  }

  private static boolean isPlausible(String text) {
    if (text.trim().isEmpty()) return false;
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (ch != '\n' && ch != '\r' && ch != '\t' && Character.isISOControl(ch)) return false;
      if (ch == '\ufffe' || ch == '\uffff') return false;
    }
    return true;
  }
}
