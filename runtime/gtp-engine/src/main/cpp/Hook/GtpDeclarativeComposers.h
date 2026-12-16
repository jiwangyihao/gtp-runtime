#pragma once

#include <algorithm>
#include <array>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <string>
#include <string_view>
#include <vector>

namespace gtp_declarative_composers {

inline constexpr size_t kMaxComposers = 16;
inline constexpr size_t kMaxLinePrefixes = 16;
inline constexpr size_t kMaxPatternUnits = 256;
inline constexpr size_t kMaxTextUnits = 8192;
inline constexpr size_t kMaxSegments = 16;
inline constexpr size_t kMaxCaptures = 8;
inline constexpr size_t kMaxIdBytes = 95;

enum class Kind : int32_t { MarkerDigitsSuffix = 0, SegmentedTemplate = 1, MultilineLinePrefix = 2 };
enum class Charset { Utf16, AsciiDigits };

struct Capture {
  Charset charset = Charset::Utf16;
  size_t min_units = 1;
  size_t max_units = 1;
};

// A negative capture index denotes a literal; all indices are resolved at configuration time.
struct Part {
  std::u16string literal;
  int capture = -1;
};

struct OutputSegment {
  Part value;
  std::vector<Part> lookup;  // Nonempty => required dictionary lookup of this bounded key.
  bool reserve_key = false;  // Explicit exclusive standalone key, never implied by lookup.
};

struct ComposerRule {
  std::string id;
  Kind kind = Kind::MarkerDigitsSuffix;
  std::u16string marker;
  std::vector<std::u16string> line_prefixes;
  size_t max_input_units = kMaxTextUnits;
  size_t max_output_units = kMaxTextUnits;
  std::vector<Capture> captures;
  std::vector<Part> input;
  std::vector<OutputSegment> output;
};

constexpr bool is_ascii_digit(char16_t ch) {
  return ch >= u'0' && ch <= u'9';
}

inline bool has_lone_surrogate(std::u16string_view text) {
  for (size_t i = 0; i < text.size(); ++i) {
    const char16_t ch = text[i];
    if (ch >= 0xD800u && ch <= 0xDBFFu) {
      if (i + 1 >= text.size()) return true;
      const char16_t low = text[i + 1];
      if (low < 0xDC00u || low > 0xDFFFu) return true;
      ++i;
    } else if (ch >= 0xDC00u && ch <= 0xDFFFu) {
      return true;
    }
  }
  return false;
}

inline bool valid_parts(const std::vector<Part>& parts, const std::vector<Capture>& captures,
                        size_t limit, bool require_all) {
  if (parts.empty() || parts.size() > kMaxSegments) return false;
  unsigned seen = 0;
  size_t maximum = 0;
  for (size_t i = 0; i < parts.size(); ++i) {
    const Part& part = parts[i];
    if (part.capture < 0) {
      if (part.capture != -1 || part.literal.empty() || part.literal.size() > kMaxPatternUnits
          || has_lone_surrogate(part.literal)) return false;
      maximum += part.literal.size();
    } else {
      const size_t slot = static_cast<size_t>(part.capture);
      if (slot >= captures.size() || !part.literal.empty() || (seen & (1U << slot))) return false;
      seen |= 1U << slot;
      const Capture& capture = captures[slot];
      maximum += capture.max_units;
      // Variable captures are deterministic: digits are greedy; text stops at the first
      // following literal (or end). No adjacent variable capture, search or backtracking.
      if (capture.min_units != capture.max_units && i + 1 < parts.size()) {
        const Part& next = parts[i + 1];
        if (next.capture >= 0 || next.literal.empty()
            || (capture.charset == Charset::AsciiDigits && is_ascii_digit(next.literal[0]))) {
          return false;
        }
      }
    }
    if (maximum > limit) return false;
  }
  return !require_all || seen == ((1U << captures.size()) - 1U);
}

inline bool valid_rule(const ComposerRule& rule) {
  if (rule.id.empty() || rule.id.size() > kMaxIdBytes) return false;
  for (unsigned char ch : rule.id) if (ch < 33 || ch > 126) return false;
  switch (rule.kind) {
    case Kind::MarkerDigitsSuffix:
      return !rule.marker.empty() && rule.marker.size() <= kMaxPatternUnits
          && !has_lone_surrogate(rule.marker);
    case Kind::SegmentedTemplate:
      if (rule.max_input_units < 1 || rule.max_input_units > kMaxTextUnits
          || rule.max_output_units < 1 || rule.max_output_units > kMaxTextUnits
          || rule.captures.size() > kMaxCaptures || rule.output.empty()
          || rule.output.size() > kMaxSegments) return false;
      for (const Capture& capture : rule.captures) {
        if (capture.min_units < 1 || capture.min_units > capture.max_units
            || capture.max_units > rule.max_input_units
            || (capture.charset != Charset::Utf16 && capture.charset != Charset::AsciiDigits)) {
          return false;
        }
      }
      if (!valid_parts(rule.input, rule.captures, rule.max_input_units, true)) return false;
      for (const OutputSegment& segment : rule.output) {
        if (segment.reserve_key && segment.lookup.empty()) return false;
        if (!segment.lookup.empty()) {
          if (!valid_parts(segment.lookup, rule.captures, kMaxPatternUnits, false)) return false;
          if (segment.reserve_key && std::none_of(segment.lookup.begin(), segment.lookup.end(),
              [](const Part& part) { return part.capture < 0; })) return false;
        } else if (segment.value.capture >= 0) {
          if (static_cast<size_t>(segment.value.capture) >= rule.captures.size()
              || !segment.value.literal.empty()) return false;
        } else if (segment.value.capture != -1 || segment.value.literal.empty()
                   || segment.value.literal.size() > kMaxPatternUnits
                   || has_lone_surrogate(segment.value.literal)) return false;
      }
      return true;
    case Kind::MultilineLinePrefix:
      if (rule.line_prefixes.empty() || rule.line_prefixes.size() > kMaxLinePrefixes) return false;
      for (size_t i = 0; i < rule.line_prefixes.size(); ++i) {
        const std::u16string& item = rule.line_prefixes[i];
        if (item.empty() || item.size() > kMaxPatternUnits || has_lone_surrogate(item)
            || item.find(u'\r') != std::u16string::npos || item.find(u'\n') != std::u16string::npos) {
          return false;
        }
        for (size_t j = 0; j < i; ++j) if (rule.line_prefixes[j] == item) return false;
      }
      return true;
  }
  return false;
}

constexpr size_t marker_digits_prefix_size(std::u16string_view text, std::u16string_view marker) {
  if (marker.empty()) return 0;
  size_t prefix = text.size();
  while (prefix != 0 && is_ascii_digit(text[prefix - 1])) --prefix;
  if (prefix == text.size() || prefix <= marker.size()) return 0;
  return text.substr(prefix - marker.size(), marker.size()) == marker ? prefix : 0;
}

using CaptureViews = std::array<std::u16string_view, kMaxCaptures>;

inline bool unit_boundary(std::u16string_view text, size_t position) {
  return position == 0 || position == text.size()
      || !(text[position] >= 0xDC00u && text[position] <= 0xDFFFu);
}

inline bool match_parts(const std::vector<Part>& parts, const std::vector<Capture>& captures,
                        std::u16string_view text, CaptureViews& values) {
  size_t cursor = 0;
  for (size_t i = 0; i < parts.size(); ++i) {
    const Part& part = parts[i];
    if (part.capture < 0) {
      if (text.substr(cursor, part.literal.size()) != std::u16string_view(part.literal)) return false;
      cursor += part.literal.size();
      continue;
    }
    const Capture& capture = captures[static_cast<size_t>(part.capture)];
    size_t count = capture.min_units;
    if (capture.min_units != capture.max_units) {
      if (capture.charset == Charset::AsciiDigits) {
        count = 0;
        while (count < capture.max_units && cursor + count < text.size()
               && is_ascii_digit(text[cursor + count])) ++count;
      } else {
        size_t end = text.size();
        if (i + 1 < parts.size()) {
          end = text.find(parts[i + 1].literal, cursor);
          if (end == std::u16string_view::npos) return false;
        }
        count = end - cursor;
      }
    }
    if (count < capture.min_units || count > capture.max_units || count > text.size() - cursor
        || !unit_boundary(text, cursor + count)) return false;
    const std::u16string_view value = text.substr(cursor, count);
    if (capture.charset == Charset::AsciiDigits) {
      for (char16_t ch : value) if (!is_ascii_digit(ch)) return false;
    }
    values[static_cast<size_t>(part.capture)] = value;
    cursor += count;
  }
  return cursor == text.size();
}

inline bool is_composition_key(const std::vector<ComposerRule>& rules, std::u16string_view text) {
  if (text.empty() || text.size() > kMaxTextUnits || rules.size() > kMaxComposers
      || has_lone_surrogate(text)) return false;
  for (const ComposerRule& rule : rules) {
    if (rule.kind == Kind::MarkerDigitsSuffix) {
      if (text.size() >= rule.marker.size()
          && text.substr(text.size() - rule.marker.size()) == std::u16string_view(rule.marker)) return true;
    } else if (rule.kind == Kind::SegmentedTemplate && text.size() <= kMaxPatternUnits) {
      for (const OutputSegment& segment : rule.output) {
        CaptureViews unused{};
        if (segment.reserve_key && match_parts(segment.lookup, rule.captures, text, unused)) {
          return true;
        }
      }
    }
  }
  return false;
}

inline std::u16string_view part_value(const Part& part, const CaptureViews& captures) {
  return part.capture < 0 ? std::u16string_view(part.literal)
      : captures[static_cast<size_t>(part.capture)];
}

enum class Attempt { Miss, Ready, Overflow };

template <typename Lookup>
Attempt compose_template(const ComposerRule& rule, std::u16string_view text, char16_t* output,
                         size_t capacity, Lookup&& lookup, size_t& written) {
  if (text.size() > rule.max_input_units) return Attempt::Miss;
  CaptureViews captures{};
  if (!match_parts(rule.input, rule.captures, text, captures)) return Attempt::Miss;
  std::array<std::u16string_view, kMaxSegments> pieces{};
  size_t total = 0;
  bool overflow = false;
  for (size_t i = 0; i < rule.output.size(); ++i) {
    const OutputSegment& segment = rule.output[i];
    std::u16string_view value;
    if (segment.lookup.empty()) {
      value = part_value(segment.value, captures);
    } else {
      std::array<char16_t, kMaxPatternUnits> key;
      if (segment.lookup.size() == 1) {
        value = lookup(part_value(segment.lookup[0], captures));
      } else {
        size_t size = 0;
        for (const Part& part : segment.lookup) {
          const std::u16string_view item = part_value(part, captures);
          std::memcpy(key.data() + size, item.data(), item.size() * sizeof(char16_t));
          size += item.size();
        }
        value = lookup(std::u16string_view(key.data(), size));
      }
      if (value.empty() || value.size() > kMaxTextUnits || has_lone_surrogate(value)) return Attempt::Miss;
    }
    pieces[i] = value;
    total += value.size();
    overflow |= total > rule.max_output_units || total >= capacity;
  }
  // A complete higher-priority candidate never falls through merely because its buffer is small.
  if (overflow) return Attempt::Overflow;
  written = 0;
  for (size_t i = 0; i < rule.output.size(); ++i) {
    const auto value = pieces[i];
    std::memcpy(output + written, value.data(), value.size() * sizeof(char16_t));
    written += value.size();
  }
  return Attempt::Ready;
}

template <typename Lookup>
size_t compose_multiline_prefix(std::u16string_view text,
                                const std::vector<std::u16string>& prefixes,
                                char16_t* output,
                                size_t capacity,
                                Lookup&& lookup) {
  if (output == nullptr || text.size() >= capacity) return 0;
  size_t cursor = 0;
  size_t written = 0;
  bool changed = false;
  while (cursor < text.size()) {
    size_t end = text.find(u'\n', cursor);
    if (end == std::u16string_view::npos) end = text.size();
    size_t content_end = end;
    if (content_end > cursor && text[content_end - 1] == u'\r') --content_end;
    const std::u16string_view line = text.substr(cursor, content_end - cursor);
    bool candidate = false;
    if (!line.empty()) {
      for (const std::u16string& pref : prefixes) {
        if (line.size() >= pref.size()
            && line.substr(0, pref.size()) == std::u16string_view(pref)) {
          candidate = true;
          break;
        }
      }
    }
    const std::u16string_view replacement = candidate ? lookup(line) : std::u16string_view{};
    const bool replace = !replacement.empty() && replacement.size() <= kMaxTextUnits
        && !has_lone_surrogate(replacement) && replacement != line;
    if (replace && !changed) {
      if (cursor != 0) std::memcpy(output, text.data(), cursor * sizeof(char16_t));
      written = cursor;
      changed = true;
    }
    const size_t next = end < text.size() ? end + 1 : end;
    if (changed) {
      const std::u16string_view value = replace ? replacement : line;
      const size_t separator = next - content_end;
      if (value.size() >= capacity - written
          || separator >= capacity - written - value.size()) {
        return 0;
      }
      if (!value.empty()) {
        std::memcpy(output + written, value.data(), value.size() * sizeof(char16_t));
      }
      written += value.size();
      if (separator != 0) {
        std::memcpy(output + written, text.data() + content_end, separator * sizeof(char16_t));
      }
      written += separator;
    }
    cursor = next;
  }
  return changed ? written : 0;
}

template <typename Lookup>
size_t compose(const std::vector<ComposerRule>& rules,
               std::u16string_view text,
               char16_t* output,
               size_t capacity,
               Lookup&& lookup) {
  if (output == nullptr || capacity == 0 || text.empty() || text.size() > kMaxTextUnits
      || rules.size() > kMaxComposers || has_lone_surrogate(text)) return 0;
  capacity = std::min(capacity, kMaxTextUnits + 1);
  for (const ComposerRule& rule : rules) {
    if (rule.kind == Kind::MarkerDigitsSuffix) {
      const size_t prefix = marker_digits_prefix_size(text, rule.marker);
      if (prefix == 0) continue;
      const std::u16string_view target = lookup(text.substr(0, prefix));
      if (target.empty() || target.size() > kMaxTextUnits || has_lone_surrogate(target)) continue;
      const std::u16string_view tail = text.substr(prefix);
      if (target.size() >= capacity || tail.size() >= capacity - target.size()) return 0;
      std::memcpy(output, target.data(), target.size() * sizeof(char16_t));
      std::memcpy(output + target.size(), tail.data(), tail.size() * sizeof(char16_t));
      return target.size() + tail.size();
    }
    if (rule.kind == Kind::SegmentedTemplate) {
      size_t written = 0;
      const Attempt attempt = compose_template(rule, text, output, capacity, lookup, written);
      if (attempt == Attempt::Ready) return written;
      if (attempt == Attempt::Overflow) return 0;
    }
    if (rule.kind == Kind::MultilineLinePrefix) {
      const size_t written = compose_multiline_prefix(text, rule.line_prefixes, output, capacity, lookup);
      if (written != 0) return written;
    }
  }
  return 0;
}

}  // namespace gtp_declarative_composers
