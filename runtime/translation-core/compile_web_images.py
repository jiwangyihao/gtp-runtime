"""将审校网页译图写入翻译包，保留 PNG 字节与摘要，不内嵌字体。"""
import argparse
import hashlib
import json
from pathlib import Path
from urllib.parse import urlsplit
from reviewed_images import load_preview


def compile_images(preview, rules, pack_source):
    reviewed = {key: row for key, row in load_preview(preview).items() if row['family'] == 'web-images'}
    output_dir = pack_source / 'web-images'
    manifest_path = output_dir / 'manifest.json'
    if manifest_path.exists():
        old_urls = {row['imgUrl'] for row in json.loads(manifest_path.read_text(encoding='utf-8'))['images']}
        if not old_urls.issubset(reviewed):
            raise ValueError('Reviewed web inventory omits existing image definitions')
    generated = {}
    definitions = []
    for url, row in reviewed.items():
        parsed = urlsplit(url)
        if parsed.scheme != 'https' or not parsed.hostname or parsed.username or parsed.password:
            raise ValueError('Invalid source image URL: ' + url)
        if row['png'] is None:
            continue
        name = row['sha256'] + '.png'
        generated[name] = row['png']
        definitions.append({'imgUrl': url, 'width': row['size'][0], 'height': row['size'][1],
            'asset': name, 'sha256': row['sha256'],
            'byteLength': len(row['png']), 'sourceSha256': row['sourceSha256']})
    manifest = {'schema': 'gtp.web-image-assets/v1', 'versionCode': rules['textAssetVersionCode'],
                'sourceApkSha256': rules['sourceApkSha256'], 'images': definitions}
    owned = set()
    if manifest_path.exists():
        old = json.loads(manifest_path.read_text(encoding='utf-8'))
        if any(old.get(k) != manifest[k] for k in ('schema', 'versionCode', 'sourceApkSha256')):
            raise ValueError('Refusing to replace unrelated web image assets')
        owned = {Path(row['asset']).name for row in old['images']}
    for name, data in generated.items():
        file = output_dir / name
        if file.exists() and name not in owned and file.read_bytes() != data:
            raise ValueError('Refusing to overwrite unowned web artwork')
    output_dir.mkdir(parents=True, exist_ok=True)
    for name, data in generated.items():
        (output_dir / name).write_bytes(data)
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
    for name in owned - set(generated):
        (output_dir / name).unlink()
    return {'reviewed': len(reviewed), 'embedded': len(definitions),
            'preservedOriginals': len(reviewed)-len(definitions),
            'pngBytes': sum(len(data) for data in generated.values()), 'fontFilesEmbedded': False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reviewed-preview', type=Path, required=True)
    parser.add_argument('--rulepack', type=Path, required=True)
    parser.add_argument('--pack-source', type=Path, required=True)
    parser.add_argument('--report', type=Path, required=True)
    args = parser.parse_args()
    pack = json.loads(args.rulepack.read_text(encoding='utf-8'))
    report = compile_images(args.reviewed_preview, pack, args.pack_source)
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
    print(json.dumps(report, ensure_ascii=False))


if __name__ == '__main__':
    main()
