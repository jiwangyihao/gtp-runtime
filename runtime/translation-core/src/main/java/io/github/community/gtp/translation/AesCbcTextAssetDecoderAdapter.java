package io.github.community.gtp.translation;

import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Profile-bound AES-CBC/PKCS7 adapter for encrypted UTF-8 TextAsset payloads.
 *
 * The key and IV are supplied by the owning Game Profile; this module does not infer them
 * from ciphertext. Java names the AES PKCS7-compatible padding mode PKCS5Padding.
 */
public final class AesCbcTextAssetDecoderAdapter implements TextAssetDecoderAdapter {
  private final String adapterId;
  private final String packageName;
  private final String profileRef;
  private final SecretKeySpec key;
  private final IvParameterSpec iv;
  private final StandardTextAssetDecoder textDecoder = new StandardTextAssetDecoder();

  public AesCbcTextAssetDecoderAdapter(
      String adapterId, String packageName, String profileRef, byte[] key, byte[] iv) {
    this.adapterId = TextAssetDecoder.requireText(adapterId, "adapterId");
    this.packageName = TextAssetDecoder.requireText(packageName, "packageName");
    this.profileRef = TextAssetDecoder.requireText(profileRef, "profileRef");
    if (key == null || (key.length != 16 && key.length != 24 && key.length != 32)) {
      throw new IllegalArgumentException("AES key must be 128, 192, or 256 bits");
    }
    if (iv == null || iv.length != 16) throw new IllegalArgumentException("AES IV must be 128 bits");
    this.key = new SecretKeySpec(key, "AES");
    this.iv = new IvParameterSpec(iv);
  }

  @Override public String id() { return adapterId; }

  @Override public boolean supports(DecodeContext context) {
    return context != null
        && packageName.equals(context.packageName())
        && profileRef.equals(context.profileRef());
  }

  @Override public DecodeResult decode(byte[] payload, DecodeContext context) {
    if (!supports(context)) return DecodeResult.rejected(adapterId + "-not-applicable");
    if (payload == null || payload.length == 0) return DecodeResult.rejected("empty-payload");
    if ((payload.length & 15) != 0) return DecodeResult.rejected(adapterId + "-ciphertext-not-block-aligned");
    if (payload.length > 16 * 1024 * 1024) return DecodeResult.rejected(adapterId + "-payload-too-large");
    try {
      Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
      cipher.init(Cipher.DECRYPT_MODE, key, iv);
      DecodeResult text = textDecoder.decode(cipher.doFinal(payload), context);
      return text.isDecoded() && "utf-8".equals(text.codec())
          ? DecodeResult.decoded(adapterId + "+aes-cbc+utf-8", text.text())
          : DecodeResult.rejected(adapterId + "-plaintext-not-utf8-text");
    } catch (GeneralSecurityException error) {
      return DecodeResult.rejected(adapterId + "-decrypt-failed:" + error.getClass().getSimpleName());
    }
  }

}
