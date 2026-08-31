package io.github.community.gtp.translation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Small deterministic matcher; unknown and conflicting text is deliberately not changed. */
public final class TextRuleEngine {
  private final List<TranslationRule> rules;

  public TextRuleEngine(List<TranslationRule> rules) {
    Objects.requireNonNull(rules, "rules");
    if (rules.isEmpty()) throw new IllegalArgumentException("rules must not be empty");
    this.rules = Collections.unmodifiableList(new ArrayList<>(rules));
  }

  public List<TranslationRule> rules() { return rules; }

  public TranslationDecision translate(String source) {
    if (source == null || source.isEmpty()) return null;
    Candidate exact = best(source, source, TranslationRule.MatchMode.EXACT);
    Candidate normalized = best(source, TextNormalizer.normalize(source), TranslationRule.MatchMode.NORMALIZED);
    Candidate chosen;
    if (exact == null) chosen = normalized;
    else if (normalized == null) chosen = exact;
    else if (normalized.rule.priority() > exact.rule.priority()) chosen = normalized;
    else if (normalized.rule.priority() < exact.rule.priority()) chosen = exact;
    else if (exact.rule.target().equals(normalized.rule.target())) chosen = exact;
    else return null;
    return chosen == null ? null : new TranslationDecision(
        chosen.rule.id(), source, chosen.rule.target());
  }

  private Candidate best(String original, String key, TranslationRule.MatchMode mode) {
    TranslationRule best = null;
    for (TranslationRule rule : rules) {
      if (rule.mode() != mode) continue;
      String expected = mode == TranslationRule.MatchMode.EXACT
          ? rule.source() : rule.normalizedSource();
      if (!expected.equals(key)) continue;
      if (best == null || rule.priority() > best.priority()) best = rule;
      else if (rule.priority() == best.priority() && !rule.target().equals(best.target())) return null;
    }
    return best == null ? null : new Candidate(best, original);
  }

  private static final class Candidate {
    final TranslationRule rule;
    final String source;
    Candidate(TranslationRule rule, String source) {
      this.rule = rule;
      this.source = source;
    }
  }
}
