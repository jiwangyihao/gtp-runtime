#!/usr/bin/env python3
"""从术语表与审校语料生成资源表回退用的分层词条，并用语料反例剔除易错译的词。

运行时只在资源表单元格没有逐格审校译文、也没有整格词条时使用这些词条：
按层级从高到低、同层从长到短替换，已替换区间不再参与匹配。

层级：
  1 术语表：维护者词表与界面固定术语，人工审定，不自动剔除，只报告反例；
  2 专有名词：名称类资源表的整格审校译文；
  3 其他审校短语：其余整格审校译文。
第 2、3 层候选若在更长的审校原文中出现，而这些原文的审校译文多数不含该候选译文，
说明该词在不同语境下译法不同（如「ダウン」既是“倒地”也是“降低”），不进入词层。
"""
import argparse
from collections import defaultdict
import json
from pathlib import Path
import re

TIER_GLOSSARY, TIER_NAMES, TIER_PHRASES = 1, 2, 3
MARKUP = re.compile(r'<[^>]*>|\{\{[^{}]*\}\}|\{[^{}]*\}')
JAPANESE = re.compile(r'[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uff66-\uff9f]')
MAX_DERIVED_LENGTH = 24
# A derived term survives when at least this share of longer reviewed sources that contain it
# also contain its translation.
AGREEMENT = 0.8


def katakana_letter(ch):
    return '\u30a1' <= ch <= '\u30fa' or ch in '\u30fc\u30fd\u30fe' or '\uff66' <= ch <= '\uff9f'


def word_class(ch):
    """Characters that continue one word: katakana runs, digit runs and Latin letter runs."""
    if katakana_letter(ch):
        return 'kana'
    if ch.isascii() and ch.isdigit():
        return 'digit'
    if ch.isascii() and ch.isalpha():
        return 'latin'
    return None


def boundary_ok(term, text, start):
    """A term edge must not continue a longer katakana, digit or Latin word in the text
    (クエスト never matches inside リクエスト, 1章 never inside 11章)."""
    end = start + len(term)
    first, last = word_class(term[0]), word_class(term[-1])
    if first and start > 0 and word_class(text[start - 1]) == first:
        return False
    return not (last and end < len(text) and word_class(text[end]) == last)


def occurs(term, text):
    start = text.find(term)
    while start >= 0:
        if boundary_ok(term, text, start):
            return True
        start = text.find(term, start + 1)
    return False


def substring_candidate(source):
    return (len(source) >= 2 and JAPANESE.search(source) is not None
            and not any(ch in source for ch in '<>{}\n\t'))


def reviewed_entries(translations, policy):
    """Unique whole-cell translations of the corpus, with the families that use them."""
    result = {}
    for entry in translations['entries']:
        targets = {ref.get('target', entry['target']) for ref in entry['references']} or {entry['target']}
        if len(targets) != 1:
            continue  # coordinate-specific meanings never become context-free terms
        result[entry['source']] = {
            'target': next(iter(targets)),
            'name': bool(entry['references']) and all(
                ref['family'] in policy['nameFamilies'] and ref['column'] in policy['nameColumns']
                for ref in entry['references'])}
    return result


def evidence(candidates, entries):
    """For each candidate source: (longer reviewed sources containing it, those agreeing)."""
    lengths = sorted({len(source) for source in candidates})
    uses, agree = defaultdict(int), defaultdict(int)
    for source, entry in entries.items():
        found = set()
        for start in range(len(source)):
            for length in lengths:
                piece = source[start:start + length]
                if len(piece) < length:
                    break
                if piece != source and piece in candidates and boundary_ok(piece, source, start):
                    found.add(piece)
        for piece in found:
            uses[piece] += 1
            agree[piece] += candidates[piece] in entry['target']
    return uses, agree


def build_terms(glossary, translations, policy):
    if glossary.get('schema') != 'gtp.glossary/v1':
        raise ValueError('不支持的术语表格式')
    if glossary['packageName'] != translations['packageName']:
        raise ValueError('术语表目标包不一致')
    terms, curated = [], {}
    for term in glossary['terms']:
        source, target = term['source'], term['target']
        if not source or not target or source in curated:
            raise ValueError('术语表词条为空或重复: ' + source)
        curated[source] = target
        row = {'source': source, 'target': target, 'tier': TIER_GLOSSARY}
        if term.get('wholeCellOnly'):
            row['whole'] = True
        terms.append(row)
    entries = reviewed_entries(translations, policy)
    derived = {source: entry['target'] for source, entry in entries.items()
               if source not in curated and source != entry['target']
               and substring_candidate(source) and len(source) <= MAX_DERIVED_LENGTH}
    uses, agree = evidence({**derived, **curated}, entries)
    rejected = []
    for source, target in sorted(derived.items()):
        if uses[source] and agree[source] < AGREEMENT * uses[source]:
            rejected.append({'source': source, 'target': target,
                             'longerSources': uses[source], 'agreeing': agree[source]})
            continue
        terms.append({'source': source, 'target': target,
                      'tier': TIER_NAMES if entries[source]['name'] else TIER_PHRASES})
    glossary_conflicts = [
        {'source': source, 'target': target, 'longerSources': uses[source], 'agreeing': agree[source]}
        for source, target in sorted(curated.items()) if agree[source] < uses[source]]
    terms.sort(key=lambda row: (row['tier'], row['source']))
    report = {'tiers': {str(tier): sum(row['tier'] == tier for row in terms)
                        for tier in (TIER_GLOSSARY, TIER_NAMES, TIER_PHRASES)},
              'rejectedDerived': rejected, 'glossaryConflicts': glossary_conflicts}
    return terms, report


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--glossary', type=Path, required=True)
    parser.add_argument('--translations', type=Path, required=True)
    parser.add_argument('--policy', type=Path, required=True)
    parser.add_argument('--report', type=Path, required=True)
    args = parser.parse_args()
    terms, report = build_terms(json.loads(args.glossary.read_text(encoding='utf-8')),
                                json.loads(args.translations.read_text(encoding='utf-8')),
                                json.loads(args.policy.read_text(encoding='utf-8')))
    args.report.write_text(json.dumps(report, ensure_ascii=False, indent=1) + '\n', encoding='utf-8')
    print(json.dumps({'terms': len(terms), 'tiers': report['tiers'],
                      'rejectedDerived': len(report['rejectedDerived']),
                      'glossaryConflicts': len(report['glossaryConflicts'])}, ensure_ascii=False))


if __name__ == '__main__':
    main()
