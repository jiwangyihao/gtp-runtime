#include "../../main/cpp/Hook/GtpDeclarativeComposers.h"

#include <cassert>
#include <cstdio>
#include <map>
#include <string>
#include <string_view>
#include <vector>
#include <utility>

namespace gtp_test { extern bool forbid_allocations; }

namespace {

using gtp_declarative_composers::ComposerRule;
using gtp_declarative_composers::Kind;
using gtp_declarative_composers::Charset;
using gtp_declarative_composers::Part;
using gtp_declarative_composers::OutputSegment;

Part literal(std::u16string value) { return {std::move(value), -1}; }
Part capture(int index) { return {{}, index}; }
OutputSegment emit(Part value) { return {std::move(value), {}}; }
OutputSegment lookup(std::vector<Part> parts) { return {{}, std::move(parts)}; }

ComposerRule cargo_template() {
  ComposerRule rule;
  rule.id = "cargo";
  rule.kind = Kind::SegmentedTemplate;
  rule.max_input_units = 48;
  rule.max_output_units = 80;
  rule.captures = {{Charset::Utf16, 1, 12}, {Charset::AsciiDigits, 1, 4}};
  rule.input = {literal(u"Cargo["), capture(0), literal(u"]="), capture(1), literal(u"kg")};
  rule.output = {emit(capture(1)), emit(literal(u" kilograms of ")),
                 lookup({literal(u"item:"), capture(0)}), emit(literal(u"!"))};
  return rule;
}

std::u16string run_compose(const std::vector<ComposerRule>& rules,
                           std::u16string_view input,
                           const std::map<std::u16string, std::u16string>& dict,
                           size_t capacity = 256) {
  std::vector<char16_t> out(capacity, u'\x7f');
  size_t written = gtp_declarative_composers::compose(
      rules, input, out.data(), capacity,
      [&dict](std::u16string_view key) -> std::u16string_view {
        auto it = dict.find(std::u16string(key));
        return it == dict.end() ? std::u16string_view{} : std::u16string_view(it->second);
      });
  return std::u16string(out.data(), written);
}

void test_validation() {
  ComposerRule ok_marker;
  ok_marker.id = "marker-rule";
  ok_marker.kind = Kind::MarkerDigitsSuffix;
  ok_marker.marker = u"<gap>Rk.";
  assert(gtp_declarative_composers::valid_rule(ok_marker));

  ComposerRule bad_marker = ok_marker;
  bad_marker.marker.clear();
  assert(!gtp_declarative_composers::valid_rule(bad_marker));

  ComposerRule bad_surrogate = ok_marker;
  bad_surrogate.marker = std::u16string(1, static_cast<char16_t>(0xD800));
  assert(!gtp_declarative_composers::valid_rule(bad_surrogate));

  ComposerRule rule = cargo_template();
  assert(gtp_declarative_composers::valid_rule(rule));
  auto invalid = rule;
  invalid.input[2] = capture(1);  // Adjacent variable captures would require backtracking.
  assert(!gtp_declarative_composers::valid_rule(invalid));
  invalid = rule;
  invalid.input[4] = literal(u"2kg");
  assert(!gtp_declarative_composers::valid_rule(invalid));
  invalid = rule;
  invalid.output[2].lookup[1] = capture(2);
  assert(!gtp_declarative_composers::valid_rule(invalid));
  invalid = rule;
  invalid.output[2].lookup.push_back(capture(0));
  assert(!gtp_declarative_composers::valid_rule(invalid));
  invalid = rule;
  invalid.captures[0].max_units = 257;
  invalid.max_input_units = 512;
  assert(!gtp_declarative_composers::valid_rule(invalid)); // key > 256 units
  invalid = rule;
  invalid.max_input_units = 8;
  assert(!gtp_declarative_composers::valid_rule(invalid));
  invalid = rule;
  invalid.captures[0].min_units = 0;
  assert(!gtp_declarative_composers::valid_rule(invalid));
  invalid = rule;
  invalid.max_output_units = 8193;
  assert(!gtp_declarative_composers::valid_rule(invalid));

  ComposerRule ok_multi;
  ok_multi.id = "multi-rule";
  ok_multi.kind = Kind::MultilineLinePrefix;
  ok_multi.line_prefixes = {u"- ", u"TAG "};
  assert(gtp_declarative_composers::valid_rule(ok_multi));

  ComposerRule bad_multi = ok_multi;
  bad_multi.line_prefixes = {u"bad\nline"};
  assert(!gtp_declarative_composers::valid_rule(bad_multi));

  ComposerRule empty_multi = ok_multi;
  empty_multi.line_prefixes.clear();
  assert(!gtp_declarative_composers::valid_rule(empty_multi));
}

void test_marker_digits_suffix() {
  ComposerRule rule;
  rule.id = "rank-label";
  rule.kind = Kind::MarkerDigitsSuffix;
  rule.marker = u"<space=0.5em>Rk.";
  std::vector<ComposerRule> rules{rule};

  assert(gtp_declarative_composers::is_composition_key(rules, u"Alpha<space=0.5em>Rk."));
  assert(gtp_declarative_composers::is_composition_key(rules, u"<space=0.5em>Rk."));
  assert(!gtp_declarative_composers::is_composition_key(rules, u"Alpha<space=0.5em>Rk.12"));
  assert(!gtp_declarative_composers::is_composition_key(rules, u"Alpha"));

  std::map<std::u16string, std::u16string> dict{
      {u"Alpha<space=0.5em>Rk.", u"TranslatedAlpha<space=0.5em>Rk."},
      {u"Sur\U0001F600<space=0.5em>Rk.", u"Out\U0001F680<space=0.5em>Rk."},
  };

  // Standard match preserving multi-digit suffix verbatim (including leading zero).
  assert(run_compose(rules, u"Alpha<space=0.5em>Rk.042", dict)
         == u"TranslatedAlpha<space=0.5em>Rk.042");

  // Surrogate pair preserved bit-for-bit.
  assert(run_compose(rules, u"Sur\U0001F600<space=0.5em>Rk.7", dict)
         == u"Out\U0001F680<space=0.5em>Rk.7");

  // Edge cases that must not match: no digits, no prefix before marker, trailing non-digit.
  assert(run_compose(rules, u"Alpha<space=0.5em>Rk.", dict).empty());
  assert(run_compose(rules, u"<space=0.5em>Rk.9", dict).empty());
  assert(run_compose(rules, u"Alpha<space=0.5em>Rk.9a", dict).empty());
  assert(run_compose(rules, u"Unknown<space=0.5em>Rk.5", dict).empty());

  // Capacity boundary: strict `< capacity` parity with legacy composers.
  const std::u16string expected = u"TranslatedAlpha<space=0.5em>Rk.042";
  assert(run_compose(rules, u"Alpha<space=0.5em>Rk.042", dict, expected.size()).empty());
  assert(run_compose(rules, u"Alpha<space=0.5em>Rk.042", dict, expected.size() + 1) == expected);
}

void test_segmented_templates() {
  const ComposerRule rule = cargo_template();
  std::vector<ComposerRule> rules{rule};
  std::map<std::u16string, std::u16string> dict{{u"item:ore", u"iron"},
      {u"item:\U0001F680", u"\U0001F30D cargo"}};
  assert(!gtp_declarative_composers::is_composition_key(rules, u"item:ore"));
  assert(!gtp_declarative_composers::is_composition_key(rules, u"item:\U0001F680"));
  assert(!gtp_declarative_composers::is_composition_key(rules, u"item:"));
  assert(!gtp_declarative_composers::is_composition_key(rules, u"Cargo[ore]=12kg"));
  assert(run_compose(rules, u"Cargo[ore]=0012kg", dict) == u"0012 kilograms of iron!");
  assert(run_compose(rules, u"Cargo[\U0001F680]=7kg", dict) == u"7 kilograms of \U0001F30D cargo!");
  for (const auto input : {u"Cargo[unknown]=1kg", u"Cargo[]=1kg", u"Cargo[ore]=kg",
       u"Cargo[ore]=１２kg", u"Cargo[ore]=12345kg", u"Cargo[ore]=1kg!",
       u"Cargo[ore]noise]=1kg", u"Cargo[1234567890123]=1kg"}) {
    assert(run_compose(rules, input, dict).empty());
  }
  const std::u16string expected = u"12 kilograms of iron!";
  assert(run_compose(rules, u"Cargo[ore]=12kg", dict, expected.size()).empty());
  assert(run_compose(rules, u"Cargo[ore]=12kg", dict, expected.size() + 1) == expected);
  auto short_output = rule;
  short_output.max_output_units = expected.size() - 1;
  assert(run_compose({short_output}, u"Cargo[ore]=12kg", dict).empty());
  short_output.max_output_units = expected.size();
  assert(run_compose({short_output}, u"Cargo[ore]=12kg", dict) == expected);

  // Capture-only rendering supports a different order, duplicated values, and arbitrary literals.
  auto alternate = rule;
  alternate.output = {emit(literal(u"[")), emit(capture(0)), emit(literal(u"/")),
                      emit(capture(1)), emit(literal(u"/")), emit(capture(0)), emit(literal(u"]"))};
  assert(run_compose({alternate}, u"Cargo[ore]=007kg", {}) == u"[ore/007/ore]");
  assert(run_compose({rule, alternate}, u"Cargo[unknown]=1kg", dict) == u"[unknown/1/unknown]");
  assert(run_compose({alternate, rule}, u"Cargo[ore]=1kg", dict) == u"[ore/1/ore]");
  assert(run_compose({short_output, alternate}, u"Cargo[ore]=1234kg", dict).empty());

  // Every required lookup must resolve; an earlier prefix is never partially committed.
  auto two_lookups = rule;
  two_lookups.output = {lookup({literal(u"item:"), capture(0)}), emit(literal(u" + ")),
                       lookup({literal(u"item:missing")})};
  char16_t untouched[80];
  std::fill(std::begin(untouched), std::end(untouched), u'~');
  const auto dictionary = [&](std::u16string_view key) -> std::u16string_view {
    for (const auto& entry : dict) if (entry.first == key) return entry.second;
    return {};
  };
  assert(gtp_declarative_composers::compose({two_lookups}, u"Cargo[ore]=1kg", untouched, 80, dictionary) == 0);
  for (char16_t unit : untouched) assert(unit == u'~');
  dict[u"item:missing"] = u"second";
  assert(run_compose({two_lookups}, u"Cargo[ore]=1kg", dict) == u"iron + second");

  // Fixed-width UTF-16 captures never split a pair, even if each half would match a slot.
  ComposerRule pairs;
  pairs.id = "pairs";
  pairs.kind = Kind::SegmentedTemplate;
  pairs.captures = {{Charset::Utf16, 2, 2}, {Charset::Utf16, 1, 1}};
  pairs.input = {capture(0), capture(1)};
  pairs.output = {emit(capture(1)), emit(capture(0))};
  assert(gtp_declarative_composers::valid_rule(pairs));
  assert(run_compose({pairs}, u"\U0001F680x", {}) == u"x\U0001F680");
  pairs.captures = {{Charset::Utf16, 1, 1}, {Charset::Utf16, 2, 2}};
  assert(run_compose({pairs}, u"\U0001F680x", {}).empty());
  assert(run_compose(rules, std::u16string(1, 0xD800), dict).empty());
  dict[u"item:ore"] = std::u16string(1, 0xDC00);
  assert(run_compose(rules, u"Cargo[ore]=1kg", dict).empty());

  // Inclusive input/output bounds, with one extra caller-owned unit required by the ABI.
  ComposerRule bound;
  bound.id = "bounded";
  bound.kind = Kind::SegmentedTemplate;
  bound.captures = {{Charset::Utf16, 1, 8192}};
  bound.input = {capture(0)};
  bound.output = {emit(capture(0))};
  const std::u16string maximum(8192, u'x');
  assert(gtp_declarative_composers::valid_rule(bound));
  assert(run_compose({bound}, maximum, {}, 8193) == maximum);
  assert(run_compose({bound}, maximum, {}, 8192).empty());
  assert(run_compose({bound}, maximum + u"x", {}, 8194).empty());
}

void test_multiline_line_prefix() {
  ComposerRule rule;
  rule.id = "list-lines";
  rule.kind = Kind::MultilineLinePrefix;
  rule.line_prefixes = {u"\u30fb", u"EMOTE "};
  std::vector<ComposerRule> rules{rule};

  // Multiline prefix rules never claim is_composition_key.
  assert(!gtp_declarative_composers::is_composition_key(rules, u"\u30fbItemA"));
  assert(!gtp_declarative_composers::is_composition_key(rules, u"EMOTE Hi"));

  std::map<std::u16string, std::u16string> dict{
      {u"\u30fbItemA", u"\u30fbTranslatedItemA"},
      {u"\u30fbSame", u"\u30fbSame"},
      {u"EMOTE Wave", u"EMOTE Greeting\U0001F44B"},
      {u"PlainLine", u"MUST_NOT_TRANSLATE"},
  };

  // Mixed LF + CRLF + plain line + unknown bullet + identity replacement.
  const std::u16string input =
      u"PlainLine\r\n"
      u"\u30fbUnknown\n"
      u"\u30fbItemA\r\n"
      u"\u30fbSame\n"
      u"EMOTE Wave";
  const std::u16string expected =
      u"PlainLine\r\n"
      u"\u30fbUnknown\n"
      u"\u30fbTranslatedItemA\r\n"
      u"\u30fbSame\n"
      u"EMOTE Greeting\U0001F44B";
  assert(run_compose(rules, input, dict) == expected);

  // No replacement performed (identity or non-candidate) => returns 0.
  assert(run_compose(rules, u"PlainLine\n\u30fbSame\r\n\u30fbUnknown", dict).empty());

  // Trailing newline preserved byte-for-byte.
  assert(run_compose(rules, u"\u30fbItemA\r\n", dict) == u"\u30fbTranslatedItemA\r\n");

  // Capacity checks: input >= capacity OR output >= capacity => returns 0 (never partial).
  assert(run_compose(rules, input, dict, input.size()).empty());
  assert(run_compose(rules, input, dict, expected.size()).empty());
  assert(run_compose(rules, input, dict, expected.size() + 1) == expected);

  // Null output or zero capacity safely returns 0.
  assert(gtp_declarative_composers::compose(
      rules, input, nullptr, 256,
      [](std::u16string_view) { return std::u16string_view{}; }) == 0);
}

void test_combined_rules_order() {
  ComposerRule r1;
  r1.id = "r1";
  r1.kind = Kind::MarkerDigitsSuffix;
  r1.marker = u" Lv.";

  ComposerRule r2 = cargo_template();
  r2.id = "r2";

  ComposerRule r3;
  r3.id = "r3";
  r3.kind = Kind::MultilineLinePrefix;
  r3.line_prefixes = {u"* "};

  std::vector<ComposerRule> rules{r1, r2, r3};
  std::map<std::u16string, std::u16string> dict{
      {u"Strike Lv.", u"HeavyStrike Lv."},
      {u"item:ore", u"iron"},
      {u"* Note Lv.3", u"* Translated Note Lv.3"},
  };

  assert(run_compose(rules, u"Strike Lv.10", dict) == u"HeavyStrike Lv.10");
  assert(run_compose(rules, u"Cargo[ore]=5kg", dict) == u"5 kilograms of iron!");
  // Even though line ends with " Lv.3", r1 lookup misses and r3 matches the bullet line!
  assert(run_compose(rules, u"* Note Lv.3", dict) == u"* Translated Note Lv.3");
}

void test_literal_and_delimiter_edges() {
  ComposerRule rule = cargo_template();
  // A later delimiter could produce a dictionary hit, but the first one must decide the match.
  const std::map<std::u16string, std::u16string> dictionary{{u"item:a]=b", u"joined"}};
  assert(run_compose({rule}, u"Cargo[a]=b]=1kg", dictionary).empty());
  rule.captures.clear();
  rule.input = {literal(u" "), literal(u"\U0001F680"), literal(u" ")};
  rule.output = {emit(literal(u" ")), emit(literal(u"target")), emit(literal(u"\t"))};
  assert(gtp_declarative_composers::valid_rule(rule));
  assert(run_compose({rule}, u" \U0001F680 ", {}) == u" target\t");
  assert(run_compose({rule}, u"\U0001F680", {}).empty());
  rule.input[0].literal.clear();
  assert(!gtp_declarative_composers::valid_rule(rule));
}

void test_lookup_does_not_reserve_unrelated_context_text() {
  ComposerRule rule;
  rule.id = "context-key-isolation";
  rule.kind = Kind::SegmentedTemplate;
  rule.max_input_units = 46;
  rule.max_output_units = 80;
  rule.captures = {{Charset::Utf16, 1, 40}};
  rule.input = {literal(u"Cargo:"), capture(0)};
  rule.output = {lookup({capture(0)})};
  assert(gtp_declarative_composers::valid_rule(rule));
  const std::map<std::u16string, std::u16string> context{{u"Settings", u"Options"},
                                                       {u"item:Settings", u"Item options"}};
  // TextHook bypasses context rules only for exclusive composition keys. A legal
  // capture-only lookup must not steal the standalone Settings context translation.
  assert(!gtp_declarative_composers::is_composition_key({rule}, u"Settings"));
  assert(run_compose({rule}, u"Settings", context).empty());
  assert(run_compose({rule}, u"Cargo:Settings", context) == u"Options");

  rule.output[0].reserve_key = true;
  assert(!gtp_declarative_composers::valid_rule(rule)); // A wildcard cannot be reserved.
  rule.output[0] = lookup({literal(u"item:"), capture(0)});
  assert(gtp_declarative_composers::valid_rule(rule));
  assert(!gtp_declarative_composers::is_composition_key({rule}, u"item:Settings"));
  assert(run_compose({rule}, u"Cargo:Settings", context) == u"Item options");
  rule.output[0].reserve_key = true;
  assert(gtp_declarative_composers::valid_rule(rule));
  assert(gtp_declarative_composers::is_composition_key({rule}, u"item:Settings"));
  assert(!gtp_declarative_composers::is_composition_key({rule}, u"Settings"));
  assert(run_compose({rule}, u"Cargo:Settings", context) == u"Item options");
}

void test_allocation_free_hot_path() {
  const std::vector<ComposerRule> rules{cargo_template()};
  char16_t output[80];
  const auto lookup_value = [](std::u16string_view key) -> std::u16string_view {
    return key == u"item:ore" ? std::u16string_view(u"iron") : std::u16string_view{};
  };
  gtp_test::forbid_allocations = true;
  const size_t size = gtp_declarative_composers::compose(
      rules, u"Cargo[ore]=0012kg", output, 80, lookup_value);
  const bool key = gtp_declarative_composers::is_composition_key(rules, u"item:ore");
  gtp_test::forbid_allocations = false;
  assert(!key && std::u16string_view(output, size) == u"0012 kilograms of iron!");
}

}  // namespace

int main() {
  test_validation();
  test_marker_digits_suffix();
  test_segmented_templates();
  test_literal_and_delimiter_edges();
  test_lookup_does_not_reserve_unrelated_context_text();
  test_allocation_free_hot_path();
  test_multiline_line_prefix();
  test_combined_rules_order();
  std::printf("GtpDeclarativeComposersTest: ALL PASSED\n");
  return 0;
}
