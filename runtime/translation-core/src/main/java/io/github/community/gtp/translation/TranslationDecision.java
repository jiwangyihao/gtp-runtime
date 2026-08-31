package io.github.community.gtp.translation;

import java.util.Objects;

/** Result of one deterministic mapping decision; null means unknown or conflicted. */
public final class TranslationDecision {
  private final String ruleId;
  private final String source;
  private final String target;

  public TranslationDecision(String ruleId, String source, String target) {
    this.ruleId = Objects.requireNonNull(ruleId, "ruleId");
    this.source = Objects.requireNonNull(source, "source");
    this.target = Objects.requireNonNull(target, "target");
  }

  public String ruleId() { return ruleId; }
  public String source() { return source; }
  public String target() { return target; }
}
