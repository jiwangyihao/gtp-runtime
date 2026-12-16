#!/usr/bin/env python3
"""将审校词库编译为资源表（运行时按单元格匹配）与非剧情文本的精确匹配规则，不改动游戏资源。"""
import argparse
from collections import Counter
import hashlib
import json
from html.parser import HTMLParser
from pathlib import Path
import re

from collect_nonstory import collect, japanese_tables
from glossary_terms import build_terms

PLACEHOLDER = re.compile(r'\{\d+(?:,[^}:]+)?(?::[^}]+)?\}')
TAG = re.compile(r'</?[A-Za-z][A-Za-z0-9-]*(?=[\s=/>])[^>]*>')


class VisibleTextNodes(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.parts = []
        self.ignored = 0

    def handle_starttag(self, tag, attrs):
        if tag in ('script', 'style'):
            self.ignored += 1

    def handle_endtag(self, tag):
        if tag in ('script', 'style'):
            self.ignored = max(0, self.ignored - 1)

    def handle_data(self, value):
        if not self.ignored and value.strip():
            self.parts.append(value.strip())


def web_field_rules(entries, policy):
    result = {}
    for entry in entries:
        web_refs = [ref for ref in entry['references'] if ref['family'] in policy['webFamilies']]
        if not web_refs:
            continue
        targets = {checked_target(entry['source'], ref.get('target', entry['target']),
                                  entry['id']) for ref in web_refs}
        if len(targets) != 1:
            raise ValueError('帮助网页同文异译，不能生成无上下文规则: ' + entry['id'])
        source, target = VisibleTextNodes(), VisibleTextNodes()
        source.feed(entry['source']); source.close()
        target.feed(next(iter(targets))); target.close()
        if len(source.parts) != len(target.parts):
            raise ValueError('帮助 HTML 文本节点数量不一致: ' + entry['id'])
        for before, after in zip(source.parts, target.parts):
            prior = result.get(before)
            if prior is not None and prior['target'] != after:
                raise ValueError('帮助网页同文异译: ' + before)
            result[before] = {'id': 'asset.web.' + hashlib.sha256(before.encode('utf-8')).hexdigest()[:20],
                              'source': before, 'target': after, 'match': 'exact', 'priority': 50}
    return result


def compile_web_rules(entries, documents, policy):
    """从表格网页字段与完整外部网页语料重建规则，不沿用旧生成段。"""
    result = web_field_rules(entries, policy)
    for document in documents:
        if document['schema'] != 'gtp.web-translations/v1':
            raise ValueError('不支持的网页译文格式')
        seen_sources = set()
        for entry in document['translations']:
            source, target = entry['source'], entry['target']
            if source in seen_sources:
                raise ValueError('重复网页原文')
            seen_sources.add(source)
            if not source.strip() or not target.strip():
                raise ValueError('空网页译文')
            prior = result.get(source)
            if prior is not None and prior['target'] != target:
                raise ValueError('网页译文语境冲突: ' + source)
            result[source] = {'id': entry['id'], 'source': source,
                              'target': target, 'match': 'exact', 'priority': 50}
    return list(result.values())


def checked_target(source, target, key):
    if not isinstance(target, str) or not target.strip():
        raise ValueError('缺少有效译文: ' + key)
    if Counter(PLACEHOLDER.findall(source)) != Counter(PLACEHOLDER.findall(target)):
        raise ValueError('占位符不一致: ' + key)
    if TAG.findall(source) != TAG.findall(target):
        raise ValueError('标签或属性不一致: ' + key)
    if '\t' in target or '\r' in target or '\n' in target:
        raise ValueError('字段译文不能改变 TSV 行列结构: ' + key)
    return target


def replace_table(source, family, replacements):
    """保留原始 BOM、换行和未翻译字段；只替换有坐标及原文证据的单元格。"""
    lines = source.splitlines(keepends=True)
    if not lines:
        raise ValueError('空资源表: ' + family)
    header = lines[0].rstrip('\r\n').lstrip('\ufeff').split('\t')
    result = [lines[0]]
    applied = set()
    for line in lines[1:]:
        body = line.rstrip('\r\n')
        ending = line[len(body):]
        if not body:
            result.append(line)
            continue
        cells = body.split('\t')
        if len(cells) != len(header):
            raise ValueError('TSV 列数不一致: ' + family)
        for i in range(1, len(cells)):
            key = family + ':' + cells[0] + ':' + header[i]
            entry = replacements.get(key)
            if entry is None:
                continue
            if cells[i] != entry['source']:
                raise ValueError('资源字段原文不一致: ' + key)
            cells[i] = checked_target(cells[i], entry['target'], key)
            if key in applied:
                raise ValueError('重复资源坐标: ' + key)
            applied.add(key)
        result.append('\t'.join(cells) + ending)
    return ''.join(result), applied


def checked_ancestors(ref, coordinate):
    selectors = ref.get('renderAncestors', [])
    if not isinstance(selectors, list) or len(selectors) > 8:
        raise ValueError('渲染上下文必须是最多八个组件选择器: ' + coordinate)
    fields = ('assembly', 'namespace', 'class')
    for selector in selectors:
        if not isinstance(selector, dict) or set(selector) != set(fields):
            raise ValueError('渲染组件选择器字段不完整: ' + coordinate)
        for field in fields:
            value = selector[field]
            if not isinstance(value, str) or len(value) > 256 or not (
                    (field == 'namespace' and value == '')
                    or re.fullmatch(r'[A-Za-z0-9_.+-]+', value)):
                raise ValueError('渲染组件选择器格式无效: ' + coordinate)
    return selectors


def composed_rules(entry, target, policy, result):
    """编译包策略声明的坐标词缀/固定映射，不在工具中识别游戏组件。"""
    for spec in policy.get('composedRules', []):
        if not any(all(ref.get(k) == value for k, value in spec['match'].items())
                   for ref in entry['references']):
            continue
        for field, actual in (('requireSource', entry['source']), ('requireTarget', target)):
            if field in spec and spec[field] != actual:
                raise ValueError('拼接规则模板变化，需重新审校: ' + spec['id'])
        if 'pairs' in spec:
            pairs = spec['pairs']
        elif spec.get('key') == 'target':
            # 运行时显示的是已翻译的表文，再由代码拼上固定日文前缀；键须用译文，前缀单独映射。
            pairs = [{'source': spec['sourcePrefix'] + target, 'target': spec['targetPrefix'] + target}]
        elif entry['source'] != target:
            prefix, suffix = spec.get('prefix', ''), spec.get('suffix', '')
            pairs = [{'source': prefix + entry['source'] + suffix, 'target': prefix + target + suffix}]
        else:
            continue
        ancestor = spec['ancestor']
        selector = tuple(ancestor[field] for field in ('assembly', 'namespace', 'class'))
        for index, pair in enumerate(pairs):
            key = (pair['source'], *selector)
            previous = result.get(key)
            if previous is not None and previous['target'] != pair['target']:
                raise ValueError('拼接上下文存在冲突译文: ' + entry['id'])
            result[key] = {'id': 'ctx.' + spec['id'] + '.' + entry['id'] + '.' + str(index),
                           **pair, 'ancestor': ancestor}


def compile_pack(apk, extracted, translations, base_rules, policy, web=None, overlay=None,
                 glossary=None):
    corpus = collect(apk, extracted, policy, overlay)
    if translations['schema'] != 'gtp.translation-corpus/v1':
        raise ValueError('不支持的译文语料格式')
    if translations['sourceApkSha256'] != corpus['apkSha256']:
        raise ValueError('译文与 APK 来源不一致')
    if translations['packageName'] != corpus['packageName']:
        raise ValueError('译文目标包不一致')
    if translations.get('serverOverlaySha256') != (corpus['overlay'] or {}).get('manifestSha256'):
        raise ValueError('译文与服务器资源表覆盖层来源不一致')
    expected = {r['key']: r for r in corpus['records'] if r['category'] == 'nonstory'}
    forbidden_sources = {r['source'] for r in corpus['records'] if r['category'] != 'nonstory'}
    replacements, ids, render_rules, ambiguous_sources = {}, set(), [], []
    contextual_fields = 0
    context_rules = {}
    for entry in translations['entries']:
        if entry['id'] in ids:
            raise ValueError('重复译文 ID: ' + entry['id'])
        ids.add(entry['id'])
        if hashlib.sha256(entry['source'].encode('utf-8')).hexdigest()[:20] != entry['id']:
            raise ValueError('译文 ID 与原文不一致: ' + entry['id'])
        checked_target(entry['source'], entry['target'], entry['id'])
        reference_targets = set()
        for ref in entry['references']:
            key = ref['family'] + ':' + ref['row'] + ':' + ref['column']
            record = expected.get(key)
            if record is None or record['source'] != entry['source']:
                raise ValueError('非剧情坐标或原文不一致: ' + key)
            if key in replacements:
                raise ValueError('重复译文坐标: ' + key)
            target = checked_target(entry['source'], ref.get('target', entry['target']), key)
            replacements[key] = {'source': entry['source'], 'target': target}
            reference_targets.add(target)
            contextual_fields += target != entry['target']
            ancestors = checked_ancestors(ref, key)
            render_source = ref.get('renderSource', entry['source'])
            if not isinstance(render_source, str) or not render_source.strip() or len(render_source) > 256:
                if 'renderSource' in ref:
                    raise ValueError('显式渲染原文无效: ' + key)
            if 'renderSource' in ref:
                if not ancestors:
                    raise ValueError('渲染原文异体必须限定组件: ' + key)
                checked_target(render_source, target, key)
            for ancestor in ancestors:
                # A reviewed nonstory coordinate plus an explicit UI ancestor is
                # scoped; protected text still never gets a global fallback.
                selector = tuple(ancestor[field] for field in ('assembly', 'namespace', 'class'))
                context_key = (render_source, *selector)
                previous = context_rules.get(context_key)
                if previous is not None and previous['target'] != target:
                    raise ValueError('同一渲染上下文存在冲突译文: ' + key)
                context_rules[context_key] = {
                    'id': 'ctx.' + entry['id'] + '.' + hashlib.sha256(
                        ('|'.join(selector)).encode('utf-8')).hexdigest()[:16],
                    'source': render_source, 'target': target, 'ancestor': ancestor}
        if len(reference_targets) > 1:
            # Coordinates and explicit UI components preserve each meaning.
            # Never choose a global replacement by entry order or priority.
            ambiguous_sources.append(entry['source'])
            continue
        render_target = next(iter(reference_targets), entry['target'])
        composed_rules(entry, render_target, policy, context_rules)
        if entry['source'] not in forbidden_sources and entry['source'] != render_target:
            render_rules.append({'id': 'ui.' + entry['id'], 'match': 'exact',
                                 'source': entry['source'], 'target': render_target, 'priority': 50})
    if len(context_rules) > 512:
        raise ValueError('渲染上下文规则数量超限')
    missing = set(expected) - set(replacements)
    if missing:
        raise ValueError('非剧情译文缺失: ' + ', '.join(sorted(missing)[:20]))
    tables, _ = japanese_tables(apk, extracted, overlay)
    # Tables that also hold story, technical or unreviewed-mixed cells keep row-level matching
    # only: new rows there must never be partially translated by entries or terms.
    protected_families = {r['family'] for r in corpus['records'] if r['category'] != 'nonstory'}
    assets, applied = [], set()
    for family, table in tables.items():
        source = table['text']
        target, matched = replace_table(source, family, replacements)
        applied.update(matched)
        if target != source:
            assets.append({'id': family, 'address': table['address'],
                           'sourceSha256': hashlib.sha256(source.encode('utf-8')).hexdigest(),
                           'cellFallback': family not in protected_families,
                           'source': source, 'target': target})
    if applied != set(expected):
        raise ValueError('资源表未覆盖全部已审校坐标')
    generated = {'nonstoryRules', 'textAssets', 'textAssetVersionCode', 'terms',
                 'webRules', 'sourceApkSha256', 'contextRules'}
    pack = {key: value for key, value in base_rules.items() if key not in generated}
    pack.update({'revision': 3, 'textAssetVersionCode': translations['versionCode'],
                 'sourceApkSha256': corpus['apkSha256'], 'nonstoryRules': render_rules,
                 'textAssets': assets, 'contextRules': list(context_rules.values())})
    terms, term_report = build_terms(glossary, translations, policy) if glossary is not None else ([], None)
    pack['terms'] = terms
    pack['webRules'] = compile_web_rules(translations['entries'], web or [], policy)
    report = {'schema': 'gtp.nonstory-compilation/v1', 'sourceApkSha256': corpus['apkSha256'],
              'serverOverlay': corpus['overlay'],
              'fallbackTerms': None if term_report is None else {
                  'tiers': term_report['tiers'], 'rejectedDerived': len(term_report['rejectedDerived']),
                  'glossaryConflicts': term_report['glossaryConflicts']},
              'uniqueTranslations': len(ids), 'coveredFields': len(applied),
              'changedFields': sum(row['source'] != row['target'] for row in replacements.values()),
              'changedTextAssets': len(assets), 'renderFallbackRules': len(render_rules),
              'contextualFields': contextual_fields,
              'ambiguousRenderSourcesExcluded': len(ambiguous_sources),
              'contextualRenderRules': len(context_rules),
              'webRules': len(pack.get('webRules', [])),
              'excludedRecords': dict(Counter(r['category'] for r in corpus['records']
                                              if r['category'] != 'nonstory')),
              'untranslatedNonstoryFields': 0, 'runtimeVerified': False}
    return pack, report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('apk', 'extracted', 'translations', 'base-rules', 'policy', 'pack-source', 'report'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--web', type=Path, action='append', default=[])
    parser.add_argument('--overlay', type=Path, help='服务器下发日文资源表（extract_text_assets.py --server-bundle 输出）')
    parser.add_argument('--glossary', type=Path, required=True, help='分层回退术语表 gtp.glossary/v1')
    parser.add_argument('--reviewed-preview', type=Path)
    args = parser.parse_args()
    translations = json.loads(args.translations.read_text(encoding='utf-8'))
    base_rules = json.loads(args.base_rules.read_text(encoding='utf-8'))
    web = [json.loads(path.read_text(encoding='utf-8')) for path in args.web]
    policy = json.loads(args.policy.read_text(encoding='utf-8'))
    glossary = json.loads(args.glossary.read_text(encoding='utf-8'))
    pack, report = compile_pack(args.apk, args.extracted, translations, base_rules, policy, web,
                                args.overlay, glossary)
    if args.reviewed_preview:
        from compile_web_images import compile_images
        report['reviewedWebImages'] = compile_images(args.reviewed_preview, pack, args.pack_source)
    encoded = json.dumps(pack, ensure_ascii=False, indent=2) + '\n'
    if len(encoded.encode('utf-8')) > 16 * 1024 * 1024:
        raise ValueError('规则包超过运行时 16 MiB 上限')
    output = args.pack_source / 'rules/menu.json'
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(encoded, encoding='utf-8', newline='\n')
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n',
                           encoding='utf-8', newline='\n')
    print(json.dumps(report, ensure_ascii=False))


if __name__ == '__main__':
    main()
