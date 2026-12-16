package io.github.community.gtp.translation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.Test;

public final class AesCbcTextAssetDecoderTest {
  private static final byte[] KEY = new byte[] {
      0x01, 0x23, 0x45, 0x67, (byte) 0x89, (byte) 0xab, (byte) 0xcd, (byte) 0xef,
      0x10, 0x32, 0x54, 0x76, (byte) 0x98, (byte) 0xba, (byte) 0xdc, (byte) 0xfe,
      0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88,
      (byte) 0x99, (byte) 0xaa, (byte) 0xbb, (byte) 0xcc, (byte) 0xdd, (byte) 0xee, (byte) 0xff, 0x00};
  private static final byte[] IV = new byte[] {
      0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77,
      (byte) 0x88, (byte) 0x99, (byte) 0xaa, (byte) 0xbb, (byte) 0xcc, (byte) 0xdd, (byte) 0xee, (byte) 0xff};
  private static final TextAssetDecoder.DecodeContext CONTEXT =
      new TextAssetDecoder.DecodeContext("game.one", "e_loading", "profile-v1");

  @Test public void decodesProfileBoundAesCbcUtf8Payload() throws Exception {
    byte[] encrypted = encrypt("id\ttext\n1\t祈願\n".getBytes(StandardCharsets.UTF_8));
    TextAssetDecoder decoder = new TextAssetDecoderRegistry(Arrays.asList(
        new AesCbcTextAssetDecoderAdapter("game-aes", "game.one", "profile-v1", KEY, IV)));

    TextAssetDecoder.DecodeResult result = decoder.decode(encrypted, CONTEXT);

    assertTrue(result.isDecoded());
    assertEquals("game-aes+aes-cbc+utf-8", result.codec());
    assertEquals("id\ttext\n1\t祈願\n", result.text());
  }

  @Test public void rejectsOpaqueCiphertextWhenProfileDoesNotMatch() throws Exception {
    byte[] encrypted = encrypt("opaque payload".getBytes(StandardCharsets.UTF_8));
    TextAssetDecoder decoder = new TextAssetDecoderRegistry(Arrays.asList(
        new AesCbcTextAssetDecoderAdapter("game-aes", "game.one", "profile-v1", KEY, IV)));
    TextAssetDecoder.DecodeContext other =
        new TextAssetDecoder.DecodeContext("game.two", "asset", "profile-v9");

    TextAssetDecoder.DecodeResult result = decoder.decode(encrypted, other);

    assertFalse(result.isDecoded());
  }

  @Test public void matchedCipherNeverFallsBackToPlaintext() {
    TextAssetDecoder decoder = new TextAssetDecoderRegistry(Arrays.asList(
        new StandardTextAssetDecoder(),
        new AesCbcTextAssetDecoderAdapter("game-aes", "game.one", "profile-v1", KEY, IV)));
    assertFalse(decoder.decode("not encrypted!!!".getBytes(StandardCharsets.UTF_8), CONTEXT).isDecoded());
  }

  private static byte[] encrypt(byte[] plaintext) throws Exception {
    Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
    cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(KEY, "AES"), new IvParameterSpec(IV));
    return cipher.doFinal(plaintext);
  }
}