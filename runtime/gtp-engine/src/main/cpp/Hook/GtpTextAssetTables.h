#pragma once

#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <deque>
#include <memory>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace gtp_text_assets {

// Decoded master-data tables are TSV: an "id\t..." header followed by one row per id.
// A reviewed table rule is an original table plus its translation with the same shape.
// Matching is per cell, so a server update that adds or edits rows keeps every unchanged
// cell translated instead of turning the whole table back to the original language.
struct Counts {
  size_t row_cells = 0;    // same id/column as the reviewed table and the original is unchanged
  size_t entry_cells = 0;  // whole cell equals one unambiguous reviewed entry elsewhere
  size_t term_cells = 0;   // no whole-cell translation; known terms replaced inside the cell
  size_t kept_cells = 0;   // nonempty cell without any reviewed translation; left as original
  bool changed = false;
};

enum class AddResult { kAdded, kDuplicate, kInvalid, kConflict };

class Catalog {
 public:
  // Rejects any shape mismatch so a malformed rule never applies partially. Identical
  // definitions collapse into one; the same original with another translation conflicts.
  // Without `cell_fallback` (tables that also hold story or technical cells) only unchanged
  // reviewed cells are translated; entries and terms never touch new rows there.
  AddResult add_table(std::string id, std::u16string source, std::u16string target,
                      bool cell_fallback) {
    for (const auto& existing : tables_) {
      if (existing->source == source) {
        if (existing->target != target) return AddResult::kConflict;
        existing->cell_fallback = existing->cell_fallback && cell_fallback;
        return AddResult::kDuplicate;
      }
    }
    auto table = std::make_unique<Table>();
    table->id = std::move(id);
    table->source = std::move(source);
    table->target = std::move(target);
    table->cell_fallback = cell_fallback;
    const std::vector<std::u16string_view> source_lines = split(table->source, u'\n');
    const std::vector<std::u16string_view> target_lines = split(table->target, u'\n');
    if (table->id.empty() || source_lines.size() < 2 || source_lines.size() != target_lines.size()
        || source_lines[0] != target_lines[0]) {
      return AddResult::kInvalid;
    }
    const std::vector<std::u16string_view> header = split(source_lines[0], u'\t');
    if (header.size() < 2 || header[0] != u"id") return AddResult::kInvalid;
    table->header = source_lines[0];
    table->columns = header.size();
    table->local.resize(table->columns);
    for (size_t line = 1; line < source_lines.size(); ++line) {
      const std::vector<std::u16string_view> from = split(source_lines[line], u'\t');
      const std::vector<std::u16string_view> to = split(target_lines[line], u'\t');
      if (from.size() != table->columns || to.size() != table->columns || from[0].empty()
          || from[0] != to[0] || !table->rows.emplace(from[0], line - 1).second) {
        return AddResult::kInvalid;
      }
      table->source_cells.insert(table->source_cells.end(), from.begin(), from.end());
      table->target_cells.insert(table->target_cells.end(), to.begin(), to.end());
    }
    const auto index = static_cast<uint32_t>(tables_.size());
    for (size_t line = 1; line < source_lines.size(); ++line) {
      // Rows with only an id and empty cells also occur in other language variants of the
      // same table; they carry no identity.
      if (!has_content(source_lines[line])) continue;
      ++table->content_rows;
      std::vector<uint32_t>& owners = lines_[source_lines[line]];
      if (owners.empty() || owners.back() != index) owners.push_back(index);
    }
    for (size_t row = 0; row < table->rows.size(); ++row) {
      for (size_t column = 1; column < table->columns; ++column) {
        const std::u16string_view from = table->source_cells[row * table->columns + column];
        const std::u16string_view to = table->target_cells[row * table->columns + column];
        if (from.empty()) continue;
        remember(table->local[column], from, to);
        remember(cells_, from, to);
      }
    }
    tables_.push_back(std::move(table));
    return AddResult::kAdded;
  }

  // Reviewed exact display text from the built-in pack, usable as a whole-cell entry.
  void add_entry(std::u16string source, std::u16string target) {
    if (source.empty()) return;
    const std::u16string_view from = entry_storage_.emplace_back(std::move(source));
    const std::u16string_view to = entry_storage_.emplace_back(std::move(target));
    remember(entries_, from, to);
  }

  bool empty() const { return tables_.empty(); }
  size_t size() const { return tables_.size(); }
  size_t entry_count() const { return entries_.size(); }

  // Fallback term for cells without a whole-cell translation. Lower tier numbers win; within a
  // tier longer terms win. `whole` terms only replace a cell they equal (homographs).
  void add_term(std::u16string source, std::u16string target, int tier, bool whole) {
    if (source.empty() || target.empty()) return;
    auto position = tiers_.begin();
    while (position != tiers_.end() && position->number < tier) ++position;
    if (position == tiers_.end() || position->number != tier) {
      position = tiers_.insert(position, Tier{});
      position->number = tier;
    }
    const std::u16string_view from = entry_storage_.emplace_back(std::move(source));
    const std::u16string_view to = entry_storage_.emplace_back(std::move(target));
    if (whole) {
      remember(position->whole, from, to);
      return;
    }
    remember(position->terms, from, to);
    auto length = position->lengths.begin();
    while (length != position->lengths.end() && *length > from.size()) ++length;
    if (length == position->lengths.end() || *length != from.size()) {
      position->lengths.insert(length, from.size());
    }
    ++term_count_;
  }

  size_t term_count() const { return term_count_; }

  void clear() {
    tables_.clear();
    lines_.clear();
    cells_.clear();
    entries_.clear();
    tiers_.clear();
    term_count_ = 0;
    entry_storage_.clear();
  }

  // Returns the reviewed table id when `text` is identified as one of the reviewed tables.
  // `output` is only meaningful when counts.changed is true.
  const std::string* translate(std::u16string_view text, std::u16string& output,
                               Counts& counts) const {
    counts = Counts{};
    const std::vector<std::u16string_view> lines = split(text, u'\n');
    if (lines.size() < 2) return nullptr;
    const Table* table = identify(lines);
    if (table == nullptr) return nullptr;
    output.clear();
    output.reserve(text.size() + text.size() / 2);
    output.append(lines[0]);
    std::u16string scratch;
    for (size_t line = 1; line < lines.size(); ++line) {
      output.push_back(u'\n');
      const std::vector<std::u16string_view> cells = split(lines[line], u'\t');
      if (cells.size() != table->columns) {
        output.append(lines[line]);
        continue;
      }
      const auto row = table->rows.find(cells[0]);
      output.append(cells[0]);
      for (size_t column = 1; column < cells.size(); ++column) {
        output.push_back(u'\t');
        const std::u16string_view value = cells[column];
        std::u16string_view translated = value;
        if (row != table->rows.end()
            && table->source_cells[row->second * table->columns + column] == value) {
          translated = table->target_cells[row->second * table->columns + column];
          if (!value.empty()) ++counts.row_cells;
        } else if (!value.empty() && table->cell_fallback) {
          if (entry(*table, column, value, translated, scratch)) {
            ++counts.entry_cells;
          } else if (compose(value, scratch)) {
            translated = scratch;
            ++counts.term_cells;
          } else {
            ++counts.kept_cells;
          }
        } else if (!value.empty()) {
          ++counts.kept_cells;
        }
        if (translated != value) counts.changed = true;
        output.append(translated);
      }
    }
    return &table->id;
  }

 private:
  struct Entry {
    std::u16string_view target;
    bool ambiguous = false;
  };
  using Dictionary = std::unordered_map<std::u16string_view, Entry>;

  struct Table {
    std::string id;
    std::u16string source, target;  // owned; every view below points into these strings
    std::u16string_view header;
    size_t columns = 0;
    std::unordered_map<std::u16string_view, size_t> rows;
    std::vector<std::u16string_view> source_cells, target_cells;  // row * columns + column
    std::vector<Dictionary> local;  // per column of this table
    size_t content_rows = 0;        // rows with at least one nonempty cell besides the id
    bool cell_fallback = false;     // entries and terms may translate new or changed cells
  };

  static std::vector<std::u16string_view> split(std::u16string_view text, char16_t delimiter) {
    std::vector<std::u16string_view> parts;
    size_t start = 0;
    while (true) {
      const size_t end = text.find(delimiter, start);
      if (end == std::u16string_view::npos) {
        parts.push_back(text.substr(start));
        return parts;
      }
      parts.push_back(text.substr(start, end - start));
      start = end + 1;
    }
  }

  static void remember(Dictionary& dictionary, std::u16string_view source,
                       std::u16string_view target) {
    const auto inserted = dictionary.emplace(source, Entry{target, false});
    if (!inserted.second && inserted.first->second.target != target) {
      inserted.first->second.ambiguous = true;
    }
  }

  static const Entry* lookup(const Dictionary& dictionary, std::u16string_view value) {
    const auto found = dictionary.find(value);
    return found == dictionary.end() ? nullptr : &found->second;
  }

  static std::u16string replace_all(std::u16string_view text, std::u16string_view from,
                                    std::u16string_view to) {
    std::u16string result;
    size_t start = 0;
    while (true) {
      const size_t found = text.find(from, start);
      if (found == std::u16string_view::npos) break;
      result.append(text.substr(start, found - start));
      result.append(to);
      start = found + from.size();
    }
    result.append(text.substr(start));
    return result;
  }

  static bool has_content(std::u16string_view row) {
    const size_t id_end = row.find(u'\t');
    return id_end != std::u16string_view::npos
        && row.find_first_not_of(u'\t', id_end) != std::u16string_view::npos;
  }

  // The reviewed table with the most identical rows under the same header. A tie, or a
  // match on no more than half of the smaller table's rows with content, is not a confident
  // identification.
  const Table* identify(const std::vector<std::u16string_view>& lines) const {
    std::unordered_map<uint32_t, size_t> scores;
    size_t content_rows = 0;
    for (size_t line = 1; line < lines.size(); ++line) {
      if (!has_content(lines[line])) continue;
      ++content_rows;
      const auto found = lines_.find(lines[line]);
      if (found == lines_.end()) continue;
      for (uint32_t index : found->second) {
        if (tables_[index]->header == lines[0]) ++scores[index];
      }
    }
    const Table* best = nullptr;
    size_t best_score = 0;
    bool tie = false;
    for (const auto& score : scores) {
      if (score.second > best_score) {
        best = tables_[score.first].get();
        best_score = score.second;
        tie = false;
      } else if (score.second == best_score) {
        tie = true;
      }
    }
    if (best == nullptr || tie) return nullptr;
    const size_t smaller = content_rows < best->content_rows ? content_rows : best->content_rows;
    return best_score * 2 > smaller ? best : nullptr;
  }

  // Whole-cell entry: the same column of this table first, then every reviewed table, then
  // built-in display rules. An ambiguous source means the translation depends on context.
  bool entry(const Table& table, size_t column, std::u16string_view value,
             std::u16string_view& translated, std::u16string& scratch) const {
    for (const Dictionary* dictionary : {&table.local[column], &cells_, &entries_}) {
      const Entry* found = lookup(*dictionary, value);
      if (found == nullptr) continue;
      if (found->ambiguous) return false;
      translated = found->target;
      return true;
    }
    // Display rules store the line break that tables encode as <br>.
    if (value.find(u"<br>") == std::u16string_view::npos) return false;
    const std::u16string display = replace_all(value, u"<br>", u"\n");
    const Entry* found = lookup(entries_, display);
    if (found == nullptr || found->ambiguous) return false;
    scratch = replace_all(found->target, u"\n", u"<br>");
    translated = scratch;
    return true;
  }

  struct Tier {
    int number = 0;
    Dictionary terms;             // replaced inside a cell
    Dictionary whole;             // homographs: only a cell equal to the term
    std::vector<size_t> lengths;  // distinct lengths of `terms`, longest first
  };

  // ASCII digit and Latin letter runs are single words: a term edge never splits one (1章 does
  // not match inside 11章). Katakana compounds are checked after selection, see compose().
  static int word_class(char16_t ch) {
    if (ch >= u'0' && ch <= u'9') return 2;
    return (ch >= u'A' && ch <= u'Z') || (ch >= u'a' && ch <= u'z') ? 3 : 0;
  }

  static bool katakana(char16_t ch) {
    return (ch >= u'\u30a1' && ch <= u'\u30fa') || (ch >= u'\u30fc' && ch <= u'\u30fe')
        || (ch >= u'\uff66' && ch <= u'\uff9f');
  }

  static bool boundary_ok(std::u16string_view text, size_t start, size_t length) {
    const size_t end = start + length;
    const int first = word_class(text[start]), last = word_class(text[end - 1]);
    if (first != 0 && start > 0 && word_class(text[start - 1]) == first) return false;
    return !(last != 0 && end < text.size() && word_class(text[end]) == last);
  }

  // Rich-text tags and {placeholders} never take part in a replaced term.
  static void protect_markup(std::u16string_view text, std::vector<bool>& claimed) {
    for (size_t start = 0; start < text.size(); ++start) {
      if (text[start] != u'<' && text[start] != u'{') continue;
      const std::u16string_view close = text[start] == u'<' ? std::u16string_view(u">")
          : start + 1 < text.size() && text[start + 1] == u'{' ? std::u16string_view(u"}}")
          : std::u16string_view(u"}");
      const size_t end = text.find(close, start + 1);
      if (end == std::u16string_view::npos) continue;
      for (size_t i = start; i < end + close.size(); ++i) claimed[i] = true;
      start = end + close.size() - 1;
    }
  }

  // Tiered longest-first replacement for a cell without a whole-cell translation: each tier,
  // from the highest priority, claims still-free spans from its longest matches down. Claimed
  // spans are never scanned again, so replaced text is never retranslated.
  bool compose(std::u16string_view value, std::u16string& output) const {
    if (tiers_.empty()) return false;
    for (const Tier& tier : tiers_) {
      const Entry* found = lookup(tier.whole, value);
      if (found != nullptr && !found->ambiguous) {
        output.assign(found->target);
        return true;
      }
    }
    struct Span {
      size_t start, length;
      std::u16string_view target;
    };
    std::vector<bool> markup(value.size(), false);
    protect_markup(value, markup);
    // An edge inside a katakana word is valid only where another chosen term meets it, so a
    // compound is fully segmented (ステータス|ダウン耐性) while a fragment of an unknown word is
    // rejected (クエスト inside リクエスト, ホーム inside マイホーム). Rejected fragments are banned
    // and selection reruns, letting a lower tier's whole compound take the span
    // (ガチャチケット instead of the fragment ガチャ).
    std::vector<std::pair<size_t, size_t>> banned;
    std::vector<Span> chosen;
    while (true) {
      std::vector<bool> claimed = markup;
      chosen.clear();
      for (const Tier& tier : tiers_) {
        for (size_t length : tier.lengths) {
          for (size_t start = 0; start + length <= value.size(); ++start) {
            const Entry* term = lookup(tier.terms, value.substr(start, length));
            if (term == nullptr || term->ambiguous || !boundary_ok(value, start, length)
                || std::find(banned.begin(), banned.end(), std::make_pair(start, length))
                    != banned.end()) {
              continue;
            }
            bool free = true;
            for (size_t i = start; i < start + length && free; ++i) free = !claimed[i];
            if (!free) continue;
            for (size_t i = start; i < start + length; ++i) claimed[i] = true;
            chosen.push_back(Span{start, length, term->target});
          }
        }
      }
      const auto meets = [&chosen](size_t position, bool ending) {
        return std::any_of(chosen.begin(), chosen.end(), [&](const Span& other) {
          return ending ? other.start + other.length == position : other.start == position;
        });
      };
      const size_t before = banned.size();
      for (const Span& span : chosen) {
        const size_t start = span.start, end = start + span.length;
        const bool left = start > 0 && katakana(value[start - 1]) && katakana(value[start]);
        const bool right = end < value.size() && katakana(value[end - 1]) && katakana(value[end]);
        if ((left && !meets(start, true)) || (right && !meets(end, false))) {
          banned.emplace_back(start, span.length);
        }
      }
      if (banned.size() == before) break;
    }
    if (chosen.empty()) return false;
    std::sort(chosen.begin(), chosen.end(),
              [](const Span& left, const Span& right) { return left.start < right.start; });
    output.clear();
    size_t position = 0;
    for (const Span& span : chosen) {
      output.append(value.substr(position, span.start - position));
      output.append(span.target);
      position = span.start + span.length;
    }
    output.append(value.substr(position));
    return true;
  }

  std::vector<std::unique_ptr<Table>> tables_;
  std::unordered_map<std::u16string_view, std::vector<uint32_t>> lines_;
  Dictionary cells_;
  Dictionary entries_;
  std::vector<Tier> tiers_;
  size_t term_count_ = 0;
  std::deque<std::u16string> entry_storage_;
};

}  // namespace gtp_text_assets
