package io.github.community.gtp.translation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.Test;

public final class StandardTextAssetDecoderTest {
  private final TextAssetDecoder decoder = new StandardTextAssetDecoder();
  private final TextAssetDecoder.DecodeContext context =
      new TextAssetDecoder.DecodeContext("test.game", "e_loading", "profile-v1");

  @Test public void decodesStrictUtf8() {
    TextAssetDecoder.DecodeResult result = decoder.decode("Now Loading...".getBytes(StandardCharsets.UTF_8), context);
    assertTrue(result.isDecoded());
    assertEquals("utf-8", result.codec());
    assertEquals("Now Loading...", result.text());
  }

  @Test public void rejectsOpaqueBinaryInsteadOfGuessing() {
    TextAssetDecoder.DecodeResult result = decoder.decode(new byte[] {(byte) 0xed, (byte) 0xb3, (byte) 0x8b, 0x00, 0x01}, context);
    assertFalse(result.isDecoded());
    assertEquals("no-verified-standard-text-codec", result.reason());
  }

  @Test public void rejectsBomlessBinaryEvenWhenItFormsPrintableUtf16() {
    byte[] payload = {(byte) 0x81, 0x4e, (byte) 0x82, 0x4e};
    assertFalse(decoder.decode(payload, context).isDecoded());
  }
}
