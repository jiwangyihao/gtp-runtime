package io.github.community.gtp.community;

import static org.junit.Assert.*;
import io.github.community.gtp.translation.TranslationRule;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class RuleFileValidatorTest {
  private static JSONObject row(String id) throws Exception {
    return new JSONObject().put("id", id).put("source", "Source " + id).put("target", "Target " + id);
  }

  private static JSONObject rules() throws Exception {
    String source = "id\tlabel\n1\tSource\n";
    return new JSONObject().put("schemaVersion", 1).put("id", "fixture-rules").put("displayName", "Fixture rules")
        .put("revision", 1).put("license", "CC0-1.0").put("matchSemantics", "utf16-exact")
        .put("target", new JSONObject().put("packageName", "example.Game"))
        .put("languages", new JSONObject().put("source", "en-US").put("target", "zh-CN"))
        .put("rules", new JSONArray().put(row("exact").put("priority", 5)))
        .put("nonstoryRules", new JSONArray().put(row("table-cell")))
        .put("contextRules", new JSONArray().put(row("context").put("ancestor", new JSONObject()
            .put("assembly", "Fixture.dll").put("namespace", "").put("class", "Panel"))))
        .put("templates", new JSONArray().put(new JSONObject().put("id", "template")
            .put("source", "{n} of {m}").put("target", "{m} total, {n} selected").put("priority", 1)))
        .put("textAssets", new JSONArray().put(new JSONObject().put("id", "table").put("address", "tables/fixture")
            .put("source", source).put("target", "id\tlabel\n1\tTarget\n").put("cellFallback", true)
            .put("sourceSha256", CommunityProtocol.sha256(source.getBytes(StandardCharsets.UTF_8)))))
        .put("terms", new JSONArray().put(new JSONObject().put("source", "Unit").put("target", "Term").put("tier", 9).put("whole", true)))
        .put("webRules", new JSONArray().put(row("web")))
        .put("textAssetVersionCode", 7).put("sourceApkSha256", CommunityProtocol.sha256(new byte[]{1, 2, 3}));
  }

  private static JSONObject pack(JSONObject rules) throws Exception {
    return new JSONObject().put("target", new JSONObject(rules.getJSONObject("target").toString()))
        .put("languages", new JSONObject(rules.getJSONObject("languages").toString()));
  }

  private static void valid(JSONObject rules) throws Exception { CommunityProtocol.validateRuleFile(rules, pack(rules)); }
  private static void invalid(JSONObject rules) {
    assertThrows(Exception.class, () -> valid(rules));
    assertThrows(Exception.class, () -> CommunityProtocol.rules(rules, "fixture"));
  }

  @Test public void validatesEverySectionWithoutMutatingAndReturnsBothExactSections() throws Exception {
    JSONObject rules = rules(); String original = rules.toString();
    valid(rules);
    List<TranslationRule> exact = CommunityProtocol.rules(rules, "pack-key");
    assertEquals(2, exact.size());
    assertEquals("pack-key:exact", exact.get(0).id());
    assertEquals("pack-key:nonstoryRules:table-cell", exact.get(1).id());
    assertEquals(5, exact.get(0).priority());
    assertEquals(0, exact.get(1).priority());
    assertEquals(original, rules.toString());
  }

  @Test public void optionalMetadataNeverCoercesNonStrings() throws Exception {
    for (String field : new String[]{"description", "homepage"}) {
      for (Object value : new Object[]{false, 42, JSONObject.NULL, new JSONObject(), new JSONArray()}) {
        invalid(rules().put(field, value));
      }
    }
    JSONObject root = rules().put("description", "");
    valid(root);
    root.put("homepage", "https://user@fixture.example/rules?token=fixture");
    valid(root);
    assertEquals("", RuleFileValidator.optionalString(new JSONObject(), "description"));
    assertEquals("", RuleFileValidator.optionalString(new JSONObject().put("description", ""), "description"));
    for (Object value : new Object[]{false, 42, JSONObject.NULL}) {
      assertThrows(Exception.class, () -> RuleFileValidator.optionalString(new JSONObject().put("description", value), "description"));
    }
    invalid(rules().put("authors", new JSONArray().put(false)));
    invalid(rules().put("authors", new JSONArray().put("\ud800")));
  }

  @Test public void rejectsUnknownSectionsAndWrongSectionTypes() throws Exception {
    for (String section : new String[]{"webImages", "script", "hooks", "unknownRules"}) invalid(rules().put(section, new JSONArray()));
    for (String section : new String[]{"rules", "nonstoryRules", "contextRules", "templates", "textAssets", "terms", "webRules"}) {
      invalid(rules().put(section, new JSONObject()));
      invalid(rules().put(section, JSONObject.NULL));
    }
  }

  @Test public void identityAndLanguagesMustMatchPackExactly() throws Exception {
    JSONObject rules = rules(), pack = pack(rules);
    pack.getJSONObject("target").put("packageName", "example.Other");
    assertThrows(Exception.class, () -> CommunityProtocol.validateRuleFile(rules, pack));
    pack.getJSONObject("target").put("packageName", "example.Game");
    pack.getJSONObject("languages").put("target", "fr-FR");
    assertThrows(Exception.class, () -> CommunityProtocol.validateRuleFile(rules, pack));
    for (String bad : new String[]{"en_US", "", "en--US", "en-a"}) {
      JSONObject invalid = rules(); invalid.getJSONObject("languages").put("source", bad); invalid(invalid);
    }
    JSONObject privateLanguage = rules();
    privateLanguage.getJSONObject("languages").put("source", "x-fixture"); valid(privateLanguage);
  }

  @Test public void allExactRulesAreCheckedIncludingLaterSupplementalRows() throws Exception {
    for (String section : new String[]{"rules", "nonstoryRules", "webRules"}) {
      JSONObject root = rules(); root.getJSONArray(section).put(row("later").put("match", "regex")); invalid(root);
      root = rules(); root.getJSONArray(section).put(row("later").put("priority", "3")); invalid(root);
      root = rules(); root.getJSONArray(section).put(row("later").put("source", 7)); invalid(root);
      root = rules(); root.getJSONArray(section).put(row("later").put("target", " ")); invalid(root);
      root = rules(); root.getJSONArray(section).put(row("later").put("priority", 1.5)); invalid(root);
    }
  }

  @Test public void idsAreUniqueAcrossSectionsAndEmptyExactArraysAreAllowed() throws Exception {
    JSONObject root = rules(); root.getJSONArray("webRules").getJSONObject(0).put("id", "exact"); invalid(root);
    root = rules(); root.put("rules", new JSONArray()).put("nonstoryRules", new JSONArray());
    valid(root); assertTrue(CommunityProtocol.rules(root, "fixture").isEmpty());
  }

  @Test public void contextSelectorsAndLengthsAreValidated() throws Exception {
    JSONObject root = rules(); root.getJSONArray("contextRules").getJSONObject(0).getJSONObject("ancestor").put("class", "*"); invalid(root);
    root = rules(); root.getJSONArray("contextRules").getJSONObject(0).getJSONObject("ancestor").put("assembly", ""); invalid(root);
    root = rules(); root.getJSONArray("contextRules").getJSONObject(0).put("source", repeat('a', 8193)); invalid(root);
    root = rules(); root.getJSONArray("contextRules").getJSONObject(0).put("id", repeat('a', 96)); invalid(root);
  }

  @Test public void templatesUseUniqueNamedSlotsAndOnlyWebScope() throws Exception {
    for (String source : new String[]{"plain", "{0}", "{n", "n}", "{n}{n}", "{n:2}", "{{n}}"}) {
      JSONObject root = rules(), template = root.getJSONArray("templates").getJSONObject(0);
      template.put("source", source).put("target", source); invalid(root);
    }
    for (String target : new String[]{"{n}", "{n}{other}", "{n}{n}{m}", "{n}{m}}"}) {
      JSONObject root = rules(); root.getJSONArray("templates").getJSONObject(0).put("target", target); invalid(root);
    }
    JSONObject root = rules(); root.getJSONArray("templates").getJSONObject(0).put("scope", "tmp"); invalid(root);
    root = rules(); root.getJSONArray("templates").getJSONObject(0).put("scope", "web"); valid(root);
  }

  @Test public void tablesVerifySourceDigestStructureAndFallbackType() throws Exception {
    JSONObject root = rules(); root.getJSONArray("textAssets").getJSONObject(0).put("sourceSha256", CommunityProtocol.sha256(new byte[0])); invalid(root);
    root = rules(); root.getJSONArray("textAssets").getJSONObject(0).put("cellFallback", "true"); invalid(root);
    root = rules(); root.getJSONArray("textAssets").getJSONObject(0).remove("address"); invalid(root);
    root = rules(); root.getJSONArray("textAssets").getJSONObject(0).put("target", "id\tlabel\n1\tTarget\textra\n"); invalid(root);
    root = rules(); root.getJSONArray("textAssets").getJSONObject(0).put("target", "id\tlabel\n"); invalid(root);
  }

  @Test public void termsAndProvenanceAreFullyValidated() throws Exception {
    for (Object tier : new Object[]{0, 10, "1", 1.0}) {
      JSONObject root = rules(); root.getJSONArray("terms").getJSONObject(0).put("tier", tier); invalid(root);
    }
    JSONObject root = rules(); root.getJSONArray("terms").getJSONObject(0).put("whole", "false"); invalid(root);
    root = rules(); root.getJSONArray("terms").getJSONObject(0).put("target", repeat('a', 257)); invalid(root);
    for (Object version : new Object[]{0, -1, "7", 7.5, true}) invalid(rules().put("textAssetVersionCode", version));
    invalid(rules().put("sourceApkSha256", "not-a-digest"));
    invalid(rules().put("sourceApkSha256", repeat('A', 64)));
    invalid(rules().put("schemaVersion", "1"));
    invalid(rules().put("revision", 0));
  }

  private static String repeat(char ch, int count) {
    char[] chars = new char[count]; java.util.Arrays.fill(chars, ch); return new String(chars);
  }
}
