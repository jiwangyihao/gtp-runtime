#!/usr/bin/env python3
"""从实际翻译 ZIP / 模块 APK 摘要生成 GitHub Release 社区来源索引。"""
import argparse
import hashlib
import json
from pathlib import Path
from urllib.parse import quote
import zipfile

from validate_translation_pack import PACKAGE, digest, require, validate_pack


def make_index(pack_zip, release_tag, repository, module=None):
    report = validate_pack(pack_zip)
    with zipfile.ZipFile(pack_zip) as archive:
        pack = json.loads(archive.read('pack.json'))
    require(len(repository.split('/')) == 2 and all(part and all(c.isalnum() or c in '-_.' for c in part)
                                                   for part in repository.split('/')), 'GitHub repository 无效')
    require(bool(release_tag.strip()), 'Release tag 不能为空')
    base = 'https://github.com/' + repository + '/releases/download/' + quote(release_tag, safe='') + '/'
    def artifact(kind, identity, name, version, license_id, authors, filename, sha, byte_length=None):
        require(Path(filename).name == filename and filename not in ('', '.', '..') and '\\' not in filename,
                'Release asset 必须是文件名')
        payload = {'url': base + quote(filename, safe=''), 'sha256': digest(sha, 'artifact')}
        if byte_length is not None:
            payload['byteLength'] = byte_length
        return {'schema': 'gtp.community-artifact/v1', 'schemaVersion': 1, 'type': kind,
                'id': identity, 'name': name, 'version': version, 'description': pack.get('description', ''),
                'license': license_id, 'authors': authors, 'homepage': pack.get('homepage', ''),
                'targets': [pack['target']], 'artifact': payload}
    entries = [artifact('translation-pack', pack['id'], pack['displayName'], pack['version'], pack['license'],
                        pack['authors'], Path(pack_zip).name, report['sha256'], report['byteLength'])]
    entries[0]['web'] = pack.get('web', {'origins': []})
    entries[0]['modules'] = pack.get('modules', [])
    if 'engineHooks' in pack:
        entries[0]['engineHooks'] = pack['engineHooks']
    if module is not None:
        require(PACKAGE.fullmatch(module['package']) is not None, '模块包名无效')
        require(bool(module['version']), '模块版本不能为空')
        sha, size = module.get('sha256'), None
        if module.get('path') is not None:
            data = Path(module['path']).read_bytes()
            require(zipfile.is_zipfile(module['path']), '模块 APK 不是 ZIP')
            actual = hashlib.sha256(data).hexdigest()
            require(sha is None or sha == actual, '模块 APK 摘要不符')
            sha, size = actual, len(data)
        entry = artifact('module', module['package'], module.get('name') or module['package'], module['version'],
                         module.get('license', 'GPL-3.0-only'), pack['authors'], module['asset'], sha, size)
        entry['packageName'] = module['package']
        if module.get('signerSha256'):
            entry['signingCertificateSha256'] = digest(module['signerSha256'], 'module signer')
        entries.append(entry)
    return {'schema': 'gtp.community-index/v1', 'schemaVersion': 1, 'id': 'gtp-official-examples',
            'name': '官方示例来源', 'artifacts': entries}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('pack_zip', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--release-tag', required=True)
    parser.add_argument('--repository', default='jiwangyihao/gtp-runtime')
    parser.add_argument('--module-apk', type=Path)
    parser.add_argument('--module-sha256')
    parser.add_argument('--module-asset')
    parser.add_argument('--module-package')
    parser.add_argument('--module-version')
    parser.add_argument('--module-name')
    parser.add_argument('--module-license', default='GPL-3.0-only')
    parser.add_argument('--module-signer-sha256')
    args = parser.parse_args()
    module = None
    if any((args.module_apk, args.module_sha256, args.module_package, args.module_version,
            args.module_asset, args.module_name, args.module_signer_sha256)):
        if not (args.module_apk or args.module_sha256) or not args.module_package or not args.module_version:
            parser.error('模块需要 --module-apk 或 --module-sha256，以及 --module-package/--module-version')
        asset = args.module_asset or (args.module_apk.name if args.module_apk else None)
        if not asset:
            parser.error('只有摘要时还须指定 --module-asset')
        module = {'path': args.module_apk, 'sha256': args.module_sha256, 'asset': asset, 'package': args.module_package,
                  'version': args.module_version, 'name': args.module_name, 'license': args.module_license,
                  'signerSha256': args.module_signer_sha256}
    try:
        index = make_index(args.pack_zip, args.release_tag, args.repository, module)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(index, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        print(json.dumps({'output': str(args.output), 'artifacts': len(index['artifacts'])}))
    except (ValueError, OSError, zipfile.BadZipFile) as error:
        parser.exit(1, str(error) + '\n')


if __name__ == '__main__':
    main()
