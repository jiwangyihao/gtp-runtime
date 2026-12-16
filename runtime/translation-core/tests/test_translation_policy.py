"""游戏策略是数据；工具只解释坐标选择、分类、词缀与固定映射。"""
import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from collect_nonstory import collect
from compile_nonstory import composed_rules, compile_web_rules, web_field_rules
from compile_web_images import compile_images
from test_translation_pack import png


class PolicyTests(unittest.TestCase):
    def test_collection_categories_are_driven_only_by_policy(self):
        tables = {}
        for family in ('story', 'tech', 'mixed', 'labels'):
            text = 'id\ttext\n1\t原文\n100\t他の文\n'
            tables[family] = {'text': text, 'address': family, 'sha256': hashlib.sha256(text.encode()).hexdigest(), 'origin': 'test'}
        meta = {'packageName': 'org.example.game', 'apkSha256': '0' * 64, 'catalogBuildHash': 'test', 'overlay': None}
        policy = {'storyFamilies': ['story'], 'technicalFamilies': ['tech'], 'familyCategories': {'mixed': 'mixed-review'},
                  'rowCategories': [{'family': 'mixed', 'rows': ['1'], 'category': 'nonstory'},
                                    {'family': 'labels', 'minimumRow': 100, 'category': 'story'}]}
        with patch('collect_nonstory.japanese_tables', return_value=(tables, meta)):
            records = collect(None, None, policy)['records']
        actual = {(r['family'], r['row']): r['category'] for r in records}
        self.assertEqual(actual[('mixed', '1')], 'nonstory')
        self.assertEqual(actual[('mixed', '100')], 'mixed-review')
        self.assertEqual(actual[('labels', '1')], 'nonstory')
        self.assertEqual(actual[('labels', '100')], 'story')
        self.assertEqual(actual[('story', '1')], 'story')
        self.assertEqual(actual[('tech', '100')], 'technical')

    def test_composed_rules_support_prefix_suffix_and_fixed_pairs(self):
        ancestor = {'assembly': 'Game.dll', 'namespace': 'Ui', 'class': 'Panel'}
        entry = {'id': 'example', 'source': '原文', 'references': [{'family': 'names', 'column': 'text', 'row': '1'}]}
        policy = {'composedRules': [
            {'id': 'prefix', 'match': {'family': 'names'}, 'prefix': '・', 'ancestor': ancestor},
            {'id': 'suffix', 'match': {'family': 'names', 'column': 'text'}, 'suffix': ' Lv.', 'ancestor': ancestor},
            {'id': 'fixed', 'match': {'family': 'names', 'row': '1'}, 'requireSource': '原文', 'requireTarget': '译文',
             'pairs': [{'source': '曜日', 'target': '星期'}], 'ancestor': ancestor}]}
        rules = {}
        composed_rules(entry, '译文', policy, rules)
        self.assertEqual({r['source']: r['target'] for r in rules.values()}, {'・原文': '・译文', '原文 Lv.': '译文 Lv.', '曜日': '星期'})
        with self.assertRaises(ValueError):
            composed_rules(entry, '变动', policy, {})
        collision = {**policy['composedRules'][0], 'pairs': [{'source': '・原文', 'target': '冲突'}]}
        with self.assertRaises(ValueError):
            composed_rules(entry, '译文', {'composedRules': [collision]}, rules)
        result = {}
        composed_rules({**entry, 'references': [{'family': 'other'}]}, '译文', policy, result)
        self.assertFalse(result)

    def test_web_families_do_not_leak_into_unselected_policy(self):
        entries = [{'id': 'a', 'source': '<b>原文</b>', 'target': '<b>译文</b>', 'references': [{'family': 'help'}]}]
        self.assertEqual(web_field_rules(entries, {'webFamilies': []}), {})
        self.assertEqual(web_field_rules(entries, {'webFamilies': ['help']})['原文']['target'], '译文')

    def test_web_rebuild_merges_all_documents_and_rejects_conflicts(self):
        def document(source, target):
            return {'schema': 'gtp.web-translations/v1',
                    'translations': [{'id': source, 'source': source, 'target': target}]}
        earlier = document('旧网页', '旧译文')
        update = document('新网页', '新译文')
        policy = {'webFamilies': []}
        rules = compile_web_rules([], [earlier, update], policy)
        self.assertEqual({(r['source'], r['target']) for r in rules},
                         {('旧网页', '旧译文'), ('新网页', '新译文')})
        with self.assertRaisesRegex(ValueError, '语境冲突'):
            compile_web_rules([], [earlier, document('旧网页', '冲突')], policy)
        earlier['translations'] *= 2
        with self.assertRaisesRegex(ValueError, '重复网页'):
            compile_web_rules([], [earlier], policy)

    def test_web_compiler_preserves_png_and_keeps_rules_separate(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            data = png()
            sha = hashlib.sha256(data).hexdigest()
            url = 'https://cdn.example.org/image.png'
            record = {'family': 'web-images', 'png': data, 'size': [2, 3], 'sha256': sha, 'sourceSha256': 'a' * 64}
            rules = {'textAssetVersionCode': 1, 'sourceApkSha256': 'b' * 64}
            with patch('compile_web_images.load_preview', return_value={url: record}):
                report = compile_images(root / 'preview.json', rules, root / 'pack')
            self.assertEqual(report['embedded'], 1)
            self.assertNotIn('webImages', rules)
            manifest = json.loads((root / 'pack/web-images/manifest.json').read_text())
            image = manifest['images'][0]
            self.assertEqual(image['asset'], sha + '.png')
            self.assertEqual((root / 'pack/web-images' / image['asset']).read_bytes(), data)


if __name__ == '__main__':
    unittest.main()
