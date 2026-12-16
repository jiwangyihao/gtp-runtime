"""Behavioral checks for tiered fallback terms derived from the glossary and reviewed corpus."""
from pathlib import Path
import sys
import unittest
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import glossary_terms


def entry(source, target, family='ui_text', column='text', **override):
    reference = {'family': family, 'row': '1', 'column': column, **override}
    return {'id': source, 'source': source, 'target': target, 'references': [reference]}


class GlossaryTermTests(unittest.TestCase):
    def build(self, glossary_terms_list, entries):
        glossary = {'schema': 'gtp.glossary/v1', 'packageName': 'game', 'terms': glossary_terms_list}
        corpus = {'packageName': 'game', 'entries': entries}
        policy = {'nameFamilies': ['status_name', 'effect_name'], 'nameColumns': ['text', 'name']}
        terms, report = glossary_terms.build_terms(glossary, corpus, policy)
        return {row['source']: row for row in terms}, report

    def test_context_dependent_word_is_not_a_fallback_term(self):
        terms, report = self.build([], [
            entry('ダウン', '倒地', family='status_name'),
            entry('攻撃力を50%ダウン', '攻击力降低50%'),
            entry('防御力を50%ダウン', '防御力降低50%'),
            entry('攻撃力ダウン', '攻击力降低', family='effect_name')])
        self.assertNotIn('ダウン', terms)
        self.assertEqual(terms['攻撃力ダウン']['tier'], glossary_terms.TIER_NAMES)
        self.assertEqual(report['rejectedDerived'][0]['source'], 'ダウン')

    def test_glossary_outranks_and_is_reported_not_dropped(self):
        terms, report = self.build(
            [{'source': 'ステータス', 'target': '属性'},
             {'source': 'ジンクス', 'target': '吉克', 'wholeCellOnly': True}],
            [entry('ステータス', '能力值'), entry('敵ステータスへ', '查看敌人状态'),
             entry('ギースのジンクス', '基斯的迷信')])
        self.assertEqual(terms['ステータス'], {'source': 'ステータス', 'target': '属性',
                                               'tier': glossary_terms.TIER_GLOSSARY})
        self.assertTrue(terms['ジンクス']['whole'])
        self.assertEqual({c['source'] for c in report['glossaryConflicts']}, {'ステータス', 'ジンクス'})

    def test_word_boundaries_and_coordinate_specific_meanings(self):
        self.assertFalse(glossary_terms.occurs('クエスト', 'リクエスト'))
        self.assertFalse(glossary_terms.occurs('1章', '11章'))
        self.assertTrue(glossary_terms.occurs('クエスト', '強化クエスト'))
        mixed = entry('メイン', '主线')
        mixed['references'].append({'family': 'ui_text', 'row': '334', 'column': 'text', 'target': '主力'})
        terms, _ = self.build([], [mixed])
        self.assertNotIn('メイン', terms)


if __name__ == '__main__':
    unittest.main()
