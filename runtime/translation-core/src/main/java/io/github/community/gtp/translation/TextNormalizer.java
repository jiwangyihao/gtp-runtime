package io.github.community.gtp.translation;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** Shared normalization used by the deterministic official Rule Pack path. */
public final class TextNormalizer {
  private static final Pattern WHITESPACE = Pattern.compile("\\s+");

  private TextNormalizer() {}

  public static String normalize(String value) {
    if (value == null) return "";
    String compatibility = Normalizer.normalize(value, Normalizer.Form.NFKC);
    return WHITESPACE.matcher(compatibility.trim()).replaceAll(" ");
  }
}
