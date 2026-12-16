package io.github.community.gtp.translation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.zip.GZIPOutputStream;
import org.junit.Test;

public final class CompositeTextAssetDecoderTest {
  private static final TextAssetDecoder.DecodeContext CONTEXT =
      new TextAssetDecoder.DecodeContext("test.game", "asset", "profile");

  @Test public void decodesGzipUtf8ThroughSharedPipeline() throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
      gzip.write("shared codec".getBytes("UTF-8"));
    }
    TextAssetDecoder.DecodeResult result = new CompositeTextAssetDecoder().decode(bytes.toByteArray(), CONTEXT);
    assertTrue(result.isDecoded());
    assertEquals("gzip+utf-8", result.codec());
    assertEquals("shared codec", result.text());
  }

  @Test public void rejectsLz4FrameWithCorruptedHeaderChecksum() {
    byte[] frame = {0x04, 0x22, 0x4d, 0x18, 0x60, 0x40, (byte) 0x82,
        5, 0, 0, (byte) 0x80, 'h', 'e', 'l', 'l', 'o', 0, 0, 0, 0};
    TextAssetDecoder decoder = new CompositeTextAssetDecoder();
    assertEquals("hello", decoder.decode(frame, CONTEXT).text());
    frame[6] ^= 1;
    assertEquals(TextAssetDecoder.DecodeResult.Status.REJECTED,
        decoder.decode(frame, CONTEXT).status());
  }

  @Test public void rejectsEncryptedLookingPayloadWithoutGuessing() {
    byte[] payload = new byte[4096];
    for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i * 73 + 11);
    TextAssetDecoder.DecodeResult result = new CompositeTextAssetDecoder().decode(payload, CONTEXT);
    assertTrue(result.status() == TextAssetDecoder.DecodeResult.Status.REJECTED);
  }
}
