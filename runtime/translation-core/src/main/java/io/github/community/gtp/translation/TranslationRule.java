package io.github.community.gtp.translation;

import java.util.Locale;
import java.util.Objects;

/** Immutable, non-executable text mapping supplied by a reviewed Rule Pack. */
public final class TranslationRule {
  public enum MatchMode {
    EXACT,
    NORMALIZED;

    public static MatchMode parse(String value) {
      return valueOf(value.toUpperCase(Locale.ROOT));
    }
  }

  private final String id;
  private final MatchMode mode;
  private final String source;
  private final String normalizedSource;
  private final String target;
  private final int priority;

  public TranslationRule(String id, MatchMode mode, String source, String target, int priority) {
    this.id = requireText(id, "id");
    this.mode = Objects.requireNonNull(mode, "mode");
    this.source = requireText(source, "source");
    this.normalizedSource = TextNormalizer.normalize(source);
    this.target = requireText(target, "target");
    this.priority = priority;
  }

  public String id() { return id; }
  public MatchMode mode() { return mode; }
  public String source() { return source; }
  public String normalizedSource() { return normalizedSource; }
  public String target() { return target; }
  public int priority() { return priority; }

  private static String requireText(String value, String name) {
    Objects.requireNonNull(value, name);
    if (value.trim().isEmpty()) throw new IllegalArgumentException(name + " must not be blank");
    return value;
  }
}
