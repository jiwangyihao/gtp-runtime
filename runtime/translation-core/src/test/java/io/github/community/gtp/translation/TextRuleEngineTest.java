package io.github.community.gtp.translation;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public final class TextRuleEngineTest {
  private List<TranslationRule> rules() {
    return Arrays.asList(
        new TranslationRule("exact", TranslationRule.MatchMode.EXACT, "メニュー", "菜单", 10),
        new TranslationRule("normalized", TranslationRule.MatchMode.NORMALIZED, "ストーリー", "剧情", 20),
        new TranslationRule("low", TranslationRule.MatchMode.EXACT, "戻る", "返回", 1));
  }

  @Test public void exactAndNormalizedRulesAreDeterministic() {
    TextRuleEngine engine = new TextRuleEngine(rules());
    assertEquals("菜单", engine.translate("メニュー").target());
    assertEquals("剧情", engine.translate("  ストーリー  ").target());
  }

  @Test public void unknownTextIsNotChanged() {
    assertNull(new TextRuleEngine(rules()).translate("未登録"));
  }

  @Test public void EqualPriorityConflictIsRejected() {
    TextRuleEngine engine = new TextRuleEngine(Arrays.asList(
        new TranslationRule("a", TranslationRule.MatchMode.EXACT, "同じ", "一", 5),
        new TranslationRule("b", TranslationRule.MatchMode.EXACT, "同じ", "二", 5)));
    assertNull(engine.translate("同じ"));
  }
}
