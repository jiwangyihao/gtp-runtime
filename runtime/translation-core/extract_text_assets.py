#!/usr/bin/env python3
"""从原始 Unity APK 提取 TextAsset，批量调用 translation-core 的公共 Java decoder。"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def extract(args: argparse.Namespace) -> int:
    import UnityPy

    profile_bytes = args.profile.read_bytes()
    profile = json.loads(profile_bytes)
    if profile.get('schema') != 'gtp.text-asset-codec/v1':
        raise ValueError('不支持的资源 codec 配置')
    for key in ('id', 'packageName', 'codec', 'bundleMember'):
        if not isinstance(profile.get(key), str) or not profile[key]:
            raise ValueError(f'配置缺少 {key}')
    if not args.jar.is_file():
        raise ValueError('请先运行 :translation-core:jar，或用 --jar 指定已构建的公共模块')
    if args.output.exists() and any(args.output.iterdir()):
        raise ValueError('输出目录必须为空，避免混入旧版本结果')
    args.output.mkdir(parents=True, exist_ok=True)
    if args.apk is not None:
        with args.apk.open('rb') as source:
            apk_hash = hashlib.file_digest(source, 'sha256').hexdigest()
        with zipfile.ZipFile(args.apk) as apk:
            bundle = apk.read(profile['bundleMember'])
        origin = {'apkSha256': apk_hash, 'bundleMember': profile['bundleMember'],
                  'knownVersion': profile.get('verifiedApks', {}).get(apk_hash)}
    else:
        # Server-delivered language bundle from the Unity cache plus the catalog that
        # references it; the catalog is kept next to the result so collect can map addresses.
        bundle = args.server_bundle.read_bytes()
        catalog = args.server_catalog.read_bytes()
        (args.output / 'catalog.json').write_bytes(catalog)
        origin = {'source': 'server-cache', 'serverBundleSha256': sha256(bundle),
                  'serverCatalogSha256': sha256(catalog), 'catalogFile': 'catalog.json'}
    environment = UnityPy.load(bundle)
    locations: dict[tuple[str, int], list[str]] = {}
    for path, reference in environment.container.items():
        obj = reference.deref()
        locations.setdefault((obj.assets_file.name, obj.path_id), []).append(path)
    manifest = {
        'schema': 'gtp.text-asset-extraction/v1',
        'packageName': profile['packageName'], 'profileRef': profile['id'],
        'codec': profile['codec'], **origin,
        'profileSha256': sha256(profile_bytes), 'bundleSha256': sha256(bundle),
        'decoder': 'translation-core', 'decoderJarSha256': sha256(args.jar.read_bytes()),
        'assets': [],
    }
    properties = {'packageName': profile['packageName'], 'profileRef': profile['id'], 'codec': profile['codec']}
    if profile['codec'] == 'aes-cbc-utf8':
        properties.update(keyHex=profile['keyHex'], ivHex=profile['ivHex'])
    for value in properties.values():
        if not isinstance(value, str) or not value.isascii() or any(c in value for c in '\r\n\\'):
            raise ValueError('decoder 配置标识和算法参数必须是不含换行/反斜杠的 ASCII')
    with tempfile.TemporaryDirectory(prefix='gtp-textasset-') as temporary:
        temp = Path(temporary)
        raw_dir = temp / 'raw'
        raw_dir.mkdir()
        config = temp / 'profile.properties'
        for obj in environment.objects:
            if obj.type.name != 'TextAsset':
                continue
            asset = obj.read()
            payload = asset.m_Script
            raw = payload.encode('utf-8', 'surrogateescape') if isinstance(payload, str) else bytes(payload)
            stem = f'{len(manifest["assets"]):04d}_{obj.path_id}.bin'
            (raw_dir / stem).write_bytes(raw)
            properties['asset.' + stem] = asset.m_Name
            manifest['assets'].append({
                'name': asset.m_Name, 'pathId': obj.path_id,
                'assetsFile': obj.assets_file.name,
                'containerPaths': sorted(locations.get((obj.assets_file.name, obj.path_id), [])),
                'payloadBytes': len(raw), 'payloadSha256': sha256(raw), 'file': stem,
            })
        def escape(value: str) -> str:
            return value.replace('\\', '\\\\').replace('\r', '\\r').replace('\n', '\\n').replace('\t', '\\t').replace(' ', '\\ ')
        config.write_text(''.join(f'{key}={escape(value)}\n' for key, value in properties.items()), encoding='utf-8')
        decoded_dir = args.output / 'text'
        run = subprocess.run([args.java, '-cp', str(args.jar.resolve()),
            'io.github.community.gtp.translation.TextAssetDecoderCli', str(config),
            str(raw_dir), str(decoded_dir)], capture_output=True, text=True, encoding='utf-8', timeout=300)
        print(run.stdout, end='')
        if run.stderr:
            print(run.stderr, end='')
        for row in manifest['assets']:
            text_file = decoded_dir / (row['file'] + '.txt')
            error_file = decoded_dir / (row['file'] + '.error')
            if text_file.is_file():
                decoded = text_file.read_bytes()
                row.update(status='decoded', textFile=str(text_file.relative_to(args.output)).replace('\\', '/'),
                           textSha256=sha256(decoded), textBytes=len(decoded))
            else:
                row.update(status='rejected', reason=error_file.read_text(encoding='utf-8') if error_file.is_file()
                           else f'Java decoder exit={run.returncode}; no result')
        manifest['decoded'] = sum(row['status'] == 'decoded' for row in manifest['assets'])
        manifest['rejected'] = len(manifest['assets']) - manifest['decoded']
        manifest['processExit'] = run.returncode
    (args.output / 'manifest.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(f'结果清单: {args.output / "manifest.json"}')
    return 0 if run.returncode == 0 and manifest['decoded'] > 0 and manifest['rejected'] == 0 else 2


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument('--apk', type=Path)
    source.add_argument('--server-bundle', type=Path, help='Unity 缓存中的服务器资源包 __data')
    parser.add_argument('--server-catalog', type=Path, help='引用该资源包的 Addressables 目录 JSON')
    parser.add_argument('--profile', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--jar', type=Path, default=Path(__file__).parent / 'build/libs/translation-core.jar')
    java_home = os.environ.get('JAVA_HOME')
    parser.add_argument('--java', default=str(Path(java_home) / 'bin/java') if java_home else (shutil.which('java') or 'java'))
    args = parser.parse_args()
    if (args.server_bundle is None) != (args.server_catalog is None):
        parser.error('--server-bundle 与 --server-catalog 必须同时提供')
    try:
        return extract(args)
    except (ValueError, KeyError, OSError, zipfile.BadZipFile, subprocess.TimeoutExpired) as error:
        parser.exit(2, f'资源提取失败: {error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
