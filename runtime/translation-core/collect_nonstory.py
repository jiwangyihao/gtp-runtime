#!/usr/bin/env python3
"""按 Addressables 日文地址收集非剧情原文；不修改游戏或解码结果。"""
import argparse
import base64
import csv
import hashlib
import io
import json
from pathlib import Path
import struct
import zipfile



def language_addresses(catalog):
    keys = base64.b64decode(catalog['m_KeyDataString'])
    buckets = base64.b64decode(catalog['m_BucketDataString'])
    entries = base64.b64decode(catalog['m_EntryDataString'])
    entry_count = struct.unpack_from('<i', entries)[0]
    addresses, offset = {}, 4
    for _ in range(struct.unpack_from('<i', buckets)[0]):
        key_offset, count = struct.unpack_from('<ii', buckets, offset)
        offset += 8
        indexes = struct.unpack_from('<' + 'i' * count, buckets, offset)
        offset += count * 4
        kind = keys[key_offset]
        if kind not in (0, 1):
            continue
        size = struct.unpack_from('<i', keys, key_offset + 1)[0]
        name = keys[key_offset + 5:key_offset + 5 + size].decode(
            'ascii' if kind == 0 else 'utf-16-le')
        if not name.startswith('Language/'):
            continue
        for index in indexes:
            if not 0 <= index < entry_count:
                raise ValueError('Addressables entry 超出范围')
            row = struct.unpack_from('<7i', entries, 4 + 28 * index)
            internal_id = catalog['m_InternalIds'][row[0]]
            if internal_id in addresses and addresses[internal_id] != name:
                raise ValueError('语言地址冲突: ' + internal_id)
            addresses[internal_id] = name
    if offset != len(buckets):
        raise ValueError('Addressables bucket 未完整解析')
    return addresses


def _ja_assets(manifest, extracted, addresses):
    """Japanese tables of one decoded manifest, keyed by family, with text digests verified."""
    tables = {}
    for asset in manifest['assets']:
        paths = [addresses[p] for p in asset['containerPaths']
                 if addresses.get(p, '').startswith('Language/ja/')]
        if not paths:
            continue
        family = asset['name']
        if family in tables:
            raise ValueError('日文资源族重复: ' + family)
        data = (extracted / asset['textFile']).read_bytes()
        if hashlib.sha256(data).hexdigest() != asset['textSha256']:
            raise ValueError('解码正文摘要不匹配: ' + family)
        tables[family] = {'family': family, 'address': paths[0], 'sha256': asset['textSha256'],
                          'text': data.decode('utf-8')}
    return tables


def japanese_tables(apk, extracted, overlay=None):
    """APK Japanese tables, replaced family by family by a verified server-delivered overlay.

    The overlay is an extract_text_assets.py --server-bundle output: its own Addressables
    catalog must map every decoded table to Language/ja/, so other bundles never qualify.
    """
    manifest = json.loads((extracted / 'manifest.json').read_text(encoding='utf-8'))
    with apk.open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    if digest != manifest['apkSha256']:
        raise ValueError('APK 与解码清单来源不一致')
    with zipfile.ZipFile(apk) as archive:
        catalog = json.loads(archive.read('assets/aa/catalog.json'))
    tables = _ja_assets(manifest, extracted, language_addresses(catalog))
    for table in tables.values():
        table['origin'] = 'apk'
    meta = {'packageName': manifest['packageName'], 'apkSha256': digest,
            'catalogBuildHash': catalog['m_BuildResultHash'], 'overlay': None}
    if overlay is None:
        return tables, meta
    manifest_bytes = (overlay / 'manifest.json').read_bytes()
    server = json.loads(manifest_bytes)
    if server.get('source') != 'server-cache' or server['packageName'] != manifest['packageName']:
        raise ValueError('服务器资源表覆盖来源或目标包不一致')
    if server['rejected'] != 0 or server['processExit'] != 0:
        raise ValueError('服务器资源表未完整解码')
    catalog_bytes = (overlay / server['catalogFile']).read_bytes()
    if hashlib.sha256(catalog_bytes).hexdigest() != server['serverCatalogSha256']:
        raise ValueError('服务器资源目录摘要不匹配')
    server_catalog = json.loads(catalog_bytes)
    replaced = _ja_assets(server, overlay, language_addresses(server_catalog))
    if len(replaced) != len(server['assets']):
        raise ValueError('服务器资源包含非日文语言表，不是日文语言包')
    for family, table in replaced.items():
        table['origin'] = 'server'
        tables[family] = table
    meta['overlay'] = {'manifestSha256': hashlib.sha256(manifest_bytes).hexdigest(),
                       'serverBundleSha256': server['serverBundleSha256'],
                       'catalogBuildHash': server_catalog['m_BuildResultHash'],
                       'families': sorted(replaced)}
    return tables, meta


def collect(apk, extracted, policy, overlay=None):
    tables, meta = japanese_tables(apk, extracted, overlay)
    inventory, records = [], []
    for family, table in tables.items():
        rows = list(csv.reader(io.StringIO(table['text']), delimiter='\t', quoting=csv.QUOTE_NONE))
        headers = rows[0]
        category = ('story' if family in policy['storyFamilies']
                    else 'technical' if family in policy['technicalFamilies']
                    else policy.get('familyCategories', {}).get(family, 'nonstory'))
        inventory.append({'family': family, 'address': table['address'],
                          'sha256': table['sha256'], 'rows': len(rows)-1,
                          'category': category, 'origin': table['origin']})
        for row in rows[1:]:
            if len(row) != len(headers):
                raise ValueError('TSV 列数不一致: ' + family)
            for column, source in zip(headers[1:], row[1:]):
                if not source.strip():
                    continue
                actual = category
                for condition in policy.get('rowCategories', []):
                    if condition['family'] != family:
                        continue
                    if 'rows' in condition and row[0] not in condition['rows']:
                        continue
                    if 'minimumRow' in condition and int(row[0]) < condition['minimumRow']:
                        continue
                    actual = condition['category']
                records.append({'key': family + ':' + row[0] + ':' + column,
                                'family': family, 'row': row[0], 'column': column,
                                'source': source, 'category': actual})
    return {'schema': 'gtp.nonstory-corpus/v1', 'packageName': meta['packageName'],
            'apkSha256': meta['apkSha256'], 'catalogBuildHash': meta['catalogBuildHash'],
            'overlay': meta['overlay'], 'inventory': inventory, 'records': records}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk', type=Path, required=True)
    parser.add_argument('--extracted', type=Path, required=True)
    parser.add_argument('--policy', type=Path, required=True)
    parser.add_argument('--overlay', type=Path, help='extract_text_assets.py --server-bundle 的输出目录')
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    corpus = collect(args.apk, args.extracted,
                     json.loads(args.policy.read_text(encoding='utf-8')), args.overlay)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open('x', encoding='utf-8', newline='\n') as stream:
        json.dump(corpus, stream, ensure_ascii=False, indent=2)
        stream.write('\n')
    counts = {}
    for record in corpus['records']:
        counts[record['category']] = counts.get(record['category'], 0) + 1
    print(json.dumps({'families': len(corpus['inventory']), 'records': counts,
                      'output': str(args.output)}, ensure_ascii=False))


if __name__ == '__main__':
    main()
