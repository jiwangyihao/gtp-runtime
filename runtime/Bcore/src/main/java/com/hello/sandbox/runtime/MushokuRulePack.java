package com.hello.sandbox.runtime;

import android.content.Context;
import io.github.community.gtp.translation.TextRuleEngine;
import io.github.community.gtp.translation.TranslationDecision;
import io.github.community.gtp.translation.TranslationRule;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Loads one declarative, non-executable Rule Pack from the carrier assets. */
final class MushokuRulePack {
  static final String ASSET = "rulepacks/mushoku-chronicle.zh-cn.menu.json";
  private final List<TranslationRule> rules;
  private final String license;

  private MushokuRulePack(List<TranslationRule> rules, String license) {
    TextRuleEngine engine = new TextRuleEngine(rules);
    List<TranslationRule> deterministic = new ArrayList<>(rules.size());
    for (TranslationRule rule : rules) {
      TranslationDecision decision = engine.translate(rule.source());
      if (decision != null && decision.ruleId().equals(rule.id())) deterministic.add(rule);
    }
    if (deterministic.isEmpty()) throw new IllegalArgumentException("no deterministic rules");
    this.rules = Collections.unmodifiableList(deterministic);
    this.license = license;
  }

  static MushokuRulePack load(Context context) throws IOException, JSONException {
    String json;
    try (InputStream input = context.getAssets().open(ASSET)) {
      json = readUtf8(input);
    }
    JSONObject root = new JSONObject(json);
    if (root.getInt("schemaVersion") != 1) throw new JSONException("unsupported schemaVersion");
    if (!"mushoku-chronicle.zh-cn.menu".equals(root.getString("id"))) {
      throw new JSONException("unexpected rule pack id");
    }
    if (!"jp.gree_ent.mushoku".equals(root.getJSONObject("target").getString("packageName"))) {
      throw new JSONException("unexpected rule target");
    }
    JSONObject languages = root.getJSONObject("languages");
    if (!"ja-JP".equals(languages.getString("source"))
        || !"zh-CN".equals(languages.getString("target"))) {
      throw new JSONException("unexpected rule languages");
    }
    if (!"utf16-exact".equals(root.optString("matchSemantics"))) {
      throw new JSONException("unsupported match semantics");
    }
    JSONArray encoded = root.getJSONArray("rules");
    List<TranslationRule> rules = new ArrayList<>(encoded.length());
    for (int i = 0; i < encoded.length(); i++) {
      JSONObject rule = encoded.getJSONObject(i);
      TranslationRule.MatchMode mode = TranslationRule.MatchMode.parse(
          rule.optString("match", "exact"));
      if (mode != TranslationRule.MatchMode.EXACT) {
        throw new JSONException("official rule pack requires exact matching");
      }
      rules.add(new TranslationRule(
          rule.getString("id"), mode, rule.getString("source"), rule.getString("target"),
          rule.optInt("priority", 0)));
    }
    if (rules.isEmpty()) throw new JSONException("empty rule pack");
    return new MushokuRulePack(rules, root.getString("license"));
  }

  List<TranslationRule> rules() { return rules; }
  String license() { return license; }

  private static String readUtf8(InputStream input) throws IOException {
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    int count;
    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
    return output.toString("UTF-8");
  }
}
