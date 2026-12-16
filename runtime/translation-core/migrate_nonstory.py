#!/usr/bin/env python3
"""按新版实际非剧情坐标迁移人工译文，输出 corpus 与差异报告，不编译 rulepack。

用法（路径相对于仓库根目录）：
  python runtime/translation-core/migrate_nonstory.py \
    --apk BASE_APK --extracted DECODED_DIR --policy POLICY_JSON \
    --previous PREVIOUS_CORPUS_JSON --reviewed REVIEWED_CORPUS_JSON \
    --output NEW_CORPUS_JSON --report MIGRATION_REPORT_JSON

输出必须尚不存在。reviewed 文件仅列出新版新增原文的逐条人工译文，并绑定
新版 APK 摘要、包名和 versionCode。既有原文只按完整原文复用；references
始终重建自 collect 的新版 nonstory 记录。只有坐标和原文均未变时，才保留
旧引用的 target/renderSource/renderAncestors。上下文发生变化或同文异译
无法确定时拒绝自动迁移，绝不猜测新 UI 组件或沿用失效坐标。

此工具不生成全局回退规则；compile_nonstory 仍负责剔除受保护同文及歧义
原文。网页外部公告与图片资产不属于迁移范围，旧 corpus 和解码证据只读。
"""
import argparse
from collections import Counter, defaultdict
from copy import deepcopy
import hashlib
import json
from pathlib import Path
import re

from collect_nonstory import collect
from compile_nonstory import checked_target

COORDINATE_FIELDS = ('family', 'row', 'column')
NAMED_PLACEHOLDER = re.compile(r'\{\{[^{}]+\}\}')


def coordinate(ref):
    return ':'.join(ref[field] for field in COORDINATE_FIELDS)


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def unique_sources(entries):
    result = {}
    for entry in entries:
        source = entry['source']
        if source in result:
            raise ValueError('重复原文: ' + source)
        result[source] = entry
    return result


def migrate(corpus, previous, reviewed):
    if previous['schema'] != 'gtp.translation-corpus/v1':
        raise ValueError('不支持的旧译文格式')
    if reviewed['schema'] != 'gtp.translation-review/v1':
        raise ValueError('不支持的新增译文格式')
    if not (corpus['packageName'] == previous['packageName'] == reviewed['packageName']):
        raise ValueError('迁移目标包不一致')
    if corpus['apkSha256'] != reviewed['sourceApkSha256']:
        raise ValueError('新增译文与 APK 来源不一致')
    if not isinstance(reviewed['versionCode'], int) or reviewed['versionCode'] <= 0:
        raise ValueError('新增译文缺少有效 versionCode')
    overlay = (corpus.get('overlay') or {}).get('manifestSha256')
    if reviewed.get('serverOverlaySha256') != overlay:
        raise ValueError('新增译文与服务器资源表覆盖层来源不一致')

    old_sources = unique_sources(previous['entries'])
    reviews = unique_sources(reviewed['entries'])
    records = [record for record in corpus['records'] if record['category'] == 'nonstory']
    new_coordinates = {}
    new_sources = defaultdict(list)
    for record in records:
        key = coordinate(record)
        if key in new_coordinates:
            raise ValueError('新版非剧情坐标重复: ' + key)
        new_coordinates[key] = record
        new_sources[record['source']].append(record)
    added_sources = set(new_sources) - set(old_sources)
    if set(reviews) != added_sources:
        raise ValueError('新增人工译文必须恰好覆盖新增原文: ' + json.dumps({
            'missing': sorted(added_sources - set(reviews)),
            'unexpected': sorted(set(reviews) - added_sources)}, ensure_ascii=False))
    for source, entry in reviews.items():
        target = checked_target(source, entry['target'], source)
        if source == target:
            raise ValueError('新增原文不能充当译文: ' + source)
        if Counter(NAMED_PLACEHOLDER.findall(source)) != Counter(NAMED_PLACEHOLDER.findall(target)):
            raise ValueError('双大括号常量不一致: ' + source)

    old_coordinates, old_targets = {}, {}
    preserved_scopes = []
    for source, entry in old_sources.items():
        old_targets[source] = {ref.get('target', entry['target']) for ref in entry['references']}
        for ref in entry['references']:
            key = coordinate(ref)
            if key in old_coordinates:
                raise ValueError('旧译文坐标重复: ' + key)
            old_coordinates[key] = (entry, ref)
            if set(ref) - set(COORDINATE_FIELDS):
                current = new_coordinates.get(key)
                if current is None or current['source'] != source:
                    raise ValueError('带上下文限定的坐标发生变化，需人工审校: ' + key)
                preserved_scopes.append({'source': source, 'target': entry['target'],
                                         'reference': deepcopy(ref)})

    entries, final_coordinates = [], {}
    for source in sorted(new_sources):
        old_entry = old_sources.get(source)
        entry = ({key: deepcopy(value) for key, value in old_entry.items() if key != 'references'}
                 if old_entry is not None else {
                     'id': hashlib.sha256(source.encode('utf-8')).hexdigest()[:20],
                     'source': source, 'target': reviews[source]['target']})
        references = []
        for record in new_sources[source]:
            key = coordinate(record)
            prior = old_coordinates.get(key)
            if prior is not None and prior[0]['source'] == source:
                ref = deepcopy(prior[1])
            else:
                if old_entry is not None and old_targets[source] != {old_entry['target']}:
                    raise ValueError('同文异译的新坐标必须单独人工审校: ' + key)
                ref = {field: record[field] for field in COORDINATE_FIELDS}
            references.append(ref)
            final_coordinates[key] = (entry, ref)
        entry['references'] = references
        entries.append(entry)

    shared = set(old_sources) & set(new_sources)
    context_changes = []
    for source in sorted(shared):
        before = {coordinate(ref) for ref in old_sources[source]['references']}
        after = {coordinate(record) for record in new_sources[source]}
        if before != after:
            context_changes.append({'source': source, 'target': old_sources[source]['target'],
                                    'addedCoordinates': sorted(after - before),
                                    'removedCoordinates': sorted(before - after)})
    source_changes = []
    for key in sorted(set(old_coordinates) & set(new_coordinates)):
        old_entry, old_ref = old_coordinates[key]
        new_entry, new_ref = final_coordinates[key]
        source = new_entry['source']
        if source == old_entry['source']:
            continue
        source_changes.append({
            'coordinate': key, 'oldSource': old_entry['source'],
            'oldTarget': old_ref.get('target', old_entry['target']), 'newSource': source,
            'newTarget': new_ref.get('target', new_entry['target']),
            'migrationBasis': 'reviewed-new-source' if source in reviews else 'exact-source-reuse',
            'reviewId': new_entry['id'],
            'reuseFromCoordinates': sorted(coordinate(ref) for ref in old_sources[source]['references'])
                                   if source in old_sources else []})

    forbidden = {record['source'] for record in corpus['records'] if record['category'] != 'nonstory'}
    ambiguous = [entry['source'] for entry in entries
                 if len({ref.get('target', entry['target']) for ref in entry['references']}) > 1]
    unchanged_identity = [entry for entry in entries if entry['source'] == entry['target']]
    inherited_identity_coordinates = [
        {'coordinate': key, 'source': entry['source']}
        for key, (entry, ref) in sorted(final_coordinates.items())
        if key not in old_coordinates and entry['source'] == ref.get('target', entry['target'])]
    report = {
        'schema': 'gtp.translation-migration-report/v1',
        'scope': {
            'included': 'collect_nonstory.collect category=nonstory only; includes UI, names, descriptions, help and myroom conversation selection titles',
            'excluded': ['story dialogue', 'myroom dialogue and choices', 'loading character biographies',
                         'technical fields', 'mixed-review interaction dialogue',
                         'external web notices', 'image assets', 'compiled rulepack'],
            'globalFallbackPolicy': 'No rules emitted here. compile_nonstory excludes protected-source overlaps and ambiguous targets from nonstoryRules.'},
        'counts': {
            'previousUniqueSources': len(old_sources), 'newUniqueSources': len(new_sources),
            'reusedSources': len(shared), 'addedSources': len(added_sources),
            'deletedSources': len(set(old_sources) - set(new_sources)),
            'sourcesWithChangedCoordinates': len(context_changes),
            'previousCoordinates': len(old_coordinates), 'newCoordinates': len(new_coordinates),
            'addedCoordinates': len(set(new_coordinates) - set(old_coordinates)),
            'deletedCoordinates': len(set(old_coordinates) - set(new_coordinates)),
            'changedSourceAtCoordinate': len(source_changes),
            'manuallyTranslatedNewSources': len(reviews),
            'manuallyTranslatedNewSourceCoordinates': sum(len(new_sources[source]) for source in reviews),
            'newIdentityOrEmptyTargets': 0,
            'preservedScopedReferences': len(preserved_scopes),
            'protectedSourceOverlaps': len(set(new_sources) & forbidden),
            'ambiguousSources': len(ambiguous),
            'inheritedIdentitySources': len(unchanged_identity),
            'categories': dict(sorted(Counter(record['category'] for record in corpus['records']).items()))},
        'reviewNotes': reviewed.get('reviewNotes', []),
        'addedSources': [{'id': entry['id'], 'source': entry['source'], 'target': entry['target'],
                          'coordinates': [coordinate(ref) for ref in entry['references']]}
                         for entry in entries if entry['source'] in reviews],
        'deletedSources': sorted(set(old_sources) - set(new_sources)),
        'coordinateContextChanges': context_changes,
        'sourceChangesAtCoordinates': source_changes,
        'preservedScopedReferences': preserved_scopes,
        'protectedSourceOverlaps': sorted(set(new_sources) & forbidden),
        'ambiguousSources': ambiguous,
        'inheritedIdentityNote': 'Previously reviewed identical Chinese terms, symbols and numeric formats are retained; none are new-source fallback translations.',
        'inheritedIdentityAtAddedCoordinates': inherited_identity_coordinates,
        'verification': {
            'performed': ['collect source APK/catalog/decoded-text digest checks',
                          'generation requires an exact new-source review set',
                          'new-target numeric placeholders, named constants and rich-text tag preservation'],
            'notRun': ['compile_nonstory', 'compiled rulepack output', 'build', 'tests', 'lint',
                       'formatter', 'device acceptance']}}
    translated = {'schema': 'gtp.translation-corpus/v1', 'packageName': corpus['packageName'],
                  'versionCode': reviewed['versionCode'], 'sourceApkSha256': corpus['apkSha256'],
                  **({'serverOverlaySha256': overlay} if overlay else {}),
                  'entries': entries}
    return translated, report


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--extracted', type=Path, required=True)
    parser.add_argument('--overlay', type=Path, help='服务器下发日文资源表（extract_text_assets.py --server-bundle 输出）')
    parser.add_argument('--policy', type=Path, required=True)
    parser.add_argument('--previous', type=Path, required=True)
    parser.add_argument('--reviewed', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--report', type=Path, required=True)
    args = parser.parse_args()
    if args.output.resolve() == args.report.resolve():
        raise ValueError('corpus 与报告必须使用不同路径')
    for path in (args.output, args.report):
        if path.exists():
            raise FileExistsError('不覆盖已有证据: ' + str(path))
    corpus = collect(args.apk, args.extracted,
                     json.loads(args.policy.read_text(encoding='utf-8')), args.overlay)
    previous = json.loads(args.previous.read_text(encoding='utf-8'))
    reviewed = json.loads(args.reviewed.read_text(encoding='utf-8'))
    translated, report = migrate(corpus, previous, reviewed)
    manifest_path = args.extracted / 'manifest.json'
    manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
    report['inputs'] = {
        'apk': str(args.apk), 'apkSha256': corpus['apkSha256'],
        'catalogBuildHash': corpus['catalogBuildHash'], 'serverOverlay': corpus['overlay'],
        'previousCorpus': str(args.previous), 'previousCorpusSha256': digest(args.previous),
        'reviewedTranslations': str(args.reviewed), 'reviewedTranslationsSha256': digest(args.reviewed),
        'decodedManifest': str(manifest_path), 'decodedManifestSha256': digest(manifest_path),
        'migrationScriptSha256': digest(Path(__file__))}
    report['decoderEvidence'] = {
        key: manifest[key] for key in ('decoded', 'rejected', 'processExit', 'profileSha256',
                                      'knownVersion', 'decoderJarSha256')}
    serialized = json.dumps(translated, ensure_ascii=False, indent=2) + '\n'
    report['output'] = {'corpus': str(args.output),
                        'sha256': hashlib.sha256(serialized.encode('utf-8')).hexdigest(),
                        'versionCode': translated['versionCode']}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.report.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open('x', encoding='utf-8', newline='\n') as stream:
        stream.write(serialized)
    with args.report.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(report, stream, ensure_ascii=False, indent=2)
        stream.write('\n')
    print(json.dumps({'counts': report['counts'], 'output': report['output'],
                      'report': str(args.report)}, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
