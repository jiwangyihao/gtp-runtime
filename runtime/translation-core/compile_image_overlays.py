"""Compile reviewed Unity image regions or explicit complete Sprite replacements.

Ordinary regions contain self-drawn text only. An optional, digest-checked
replacement manifest supplies reviewed PNGs without re-encoding their pixels.
Replacement artwork may retain game art: local test input is not a redistribution
license. No OCR, network translation, font bundling or game-file modification.
"""
import argparse
import hashlib
import io
import json
import re
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont
from reviewed_images import load_preview


def digest(data):
    return hashlib.sha256(data).hexdigest()


def render(block, font_path, font_index):
    width, height = block['box'][2:]
    size = block['fontSize']
    if type(size) is not int or size < 10:
        raise ValueError('fontSize must be an explicit integer >= 10')
    font = ImageFont.truetype(str(font_path), size, index=font_index)
    padding = block.get('padding', 2)
    spacing = block.get('lineSpacing', max(2, size // 6))
    if type(padding) is not int or padding < 0 or type(spacing) is not int or spacing < 0:
        raise ValueError('Invalid padding/lineSpacing')
    available = width - padding * 2
    lines = []
    # Character wrapping is deterministic for these manually reviewed CJK labels.
    # Never reduce the requested font size or discard overflowing text.
    for paragraph in block['target'].split('\n'):
        line = ''
        for character in paragraph:
            trial = line + character
            if font.getlength(trial) > available:
                if not line or font.getlength(character) > available:
                    raise ValueError('Character does not fit region')
                lines.append(line)
                line = character
            else:
                line = trial
        lines.append(line)
    metrics = [font.getbbox(line or ' ') for line in lines]
    heights = [max(1, m[3] - m[1]) for m in metrics]
    total = sum(heights) + spacing * (len(lines) - 1)
    if total > height - padding * 2:
        raise ValueError(f'Text overflow: needs {total + padding * 2}px, region height {height}px')
    image = Image.new('RGBA', (width, height), block.get('background', '#191c23'))
    draw = ImageDraw.Draw(image)
    y = (height - total) // 2
    alignment = block.get('align', 'center')
    if alignment not in ('left', 'center'):
        raise ValueError('Unsupported alignment')
    for line, bounds, line_height in zip(lines, metrics, heights):
        actual_width = bounds[2] - bounds[0]
        if actual_width > available:
            raise ValueError('Glyph bounds exceed region width')
        x = padding if alignment == 'left' else (width - actual_width) // 2
        draw.text((x - bounds[0], y - bounds[1]), line, font=font, fill=block.get('color', '#ffffff'))
        y += line_height + spacing
    output = io.BytesIO()
    image.save(output, format='PNG', optimize=False, compress_level=9)
    data = output.getvalue()
    with Image.open(io.BytesIO(data)) as check:
        if check.size != (width, height):
            raise ValueError('Encoded region dimensions differ')
    return data


def load_replacements(path, identity):
    if path is None:
        return {}
    document = json.loads(path.read_text(encoding='utf-8'))
    if document.get('schema') != 'gtp.unity-image-replacements/v1' or any(document.get(k) != v for k, v in identity.items()):
        raise ValueError('Replacement manifest identity mismatch')
    result = {}
    for item in document['images']:
        address = item['address']
        if address in result:
            raise ValueError('Duplicate replacement address: ' + address)
        file = path.parent / item['file']
        data = file.read_bytes()
        if len(data) > 8 * 1024 * 1024 or digest(data) != item['sha256']:
            raise ValueError('Replacement PNG digest/size mismatch: ' + address)
        with Image.open(io.BytesIO(data)) as image:
            if image.format != 'PNG' or image.size != (item['width'], item['height']):
                raise ValueError('Replacement PNG dimensions/format mismatch: ' + address)
            image.verify()
        result[address] = (item, data)
    return result


def compile_overlays(args):
    args.output_dir = args.pack_source / 'unity-images'
    args.manifest = args.output_dir / 'manifest.json'
    identity = ('packageName', 'versionCode', 'sourceApkSha256')
    documents = [json.loads(path.read_text(encoding='utf-8')) for path in args.translations]
    if not documents:
        raise ValueError('At least one translation corpus is required')
    translations = {key: documents[0][key] for key in identity}
    translations['images'] = []
    for document in documents:
        if document.get('schema') != 'gtp.image-text-overlays/v1':
            raise ValueError('Unsupported translation schema')
        if any(document.get(key) != translations[key] for key in identity):
            raise ValueError('Translation corpus identities differ')
        translations['images'].extend(document['images'])
    source_records = {}
    for directory in args.sources:
        manifest = json.loads((directory / 'manifest.json').read_text(encoding='utf-8'))
        if manifest.get('schema') != 'gtp.unity-image-source/v1' or manifest.get('missing'):
            raise ValueError('Unsupported or incomplete source manifest')
        if any(manifest.get(key) != translations[key] for key in identity):
            raise ValueError('Source and translation identities differ')
        for record in manifest['images']:
            if record['address'] in source_records:
                raise ValueError('Duplicate source address: ' + record['address'])
            source_records[record['address']] = (record, directory)
    addresses = [item['address'] for item in translations['images']]
    if len(set(addresses)) != len(addresses) or set(addresses) != set(source_records):
        raise ValueError('Translations must cover every source address exactly once')
    replacements = load_replacements(args.replacements, {k: translations[k] for k in identity})
    reviewed = load_preview(args.reviewed_preview) if args.reviewed_preview else None
    if reviewed is not None:
        if args.replacements:
            raise ValueError('Choose either reviewed preview or replacement manifest')
        reviewed = {key: row for key, row in reviewed.items() if row['family'] != 'web-images'}
        if set(reviewed) != set(addresses):
            raise ValueError('Reviewed Unity images must cover every source address exactly once')
        replacements = {}
        for item in translations['images']:
            row = reviewed[item['address']]
            if row['sourceSha256'] != item['sourceSha256'] or row['size'] != [item['width'], item['height']]:
                raise ValueError('Reviewed artwork belongs to a different source: ' + item['address'])
            if row['png'] is not None:
                replacements[item['address']] = ({'sourceSha256': row['sourceSha256'],
                    'width': row['size'][0], 'height': row['size'][1]}, row['png'])
            else:
                item['blocks'] = []
                item['notes'] = ['Reviewed original artwork; remove previous translation regions.']
    if not set(replacements).issubset(addresses):
        raise ValueError('Replacement address is absent from the reviewed corpus')
    if args.preview_dir and args.preview_dir.resolve().is_relative_to(args.pack_source.resolve()):
        raise ValueError('Previews must remain outside the translation pack')
    runtime = {'schema': 'gtp.unity-image-overlays/v3', **{key: translations[key] for key in identity}, 'images': []}
    generated = []
    previews = []
    generated_names, selectors = set(), set()
    for item in translations['images']:
        address = item['address']
        record, source_directory = source_records[address]
        filename = record['pngFile']
        if Path(filename).name != filename:
            raise ValueError('Source filename must be a basename')
        source_data = (source_directory / filename).read_bytes()
        if digest(source_data) != record['pngSha256'] or item['sourceSha256'] != record['pngSha256']:
            raise ValueError(f'Source digest mismatch: {address}')
        width, height = item['width'], item['height']
        with Image.open(io.BytesIO(source_data)) as original:
            if original.format != 'PNG' or original.size != (width, height) or original.size != (record['width'], record['height']):
                raise ValueError(f'Source dimensions/format mismatch: {address}')
            preview = original.convert('RGBA') if args.preview_dir else None
        name = address.rsplit('/', 1)[-1]
        if not re.fullmatch(r'[A-Za-z0-9_]+', name):
            raise ValueError('Unsafe output basename')
        kind = item.get('selector', 'resource')
        if kind == 'resource':
            selector = {'kind': 'resource', 'address': address}
            selector_key = (kind, address, width, height)
        elif kind == 'sprite':
            names = (record.get('spriteName'), record.get('textureName'))
            if any(not isinstance(value, str) or not value or len(value) > 512
                   or any(ord(ch) < 32 or ord(ch) == 127 for ch in value) for value in names):
                raise ValueError('Verified Sprite and Texture names are required: ' + address)
            selector = {'kind': 'sprite', 'name': names[0], 'texture': names[1]}
            selector_key = (kind, *names, width, height)
        else:
            raise ValueError('Unsupported image selector: ' + str(kind))
        if selector_key in selectors:
            raise ValueError('Duplicate runtime image selector: ' + address)
        selectors.add(selector_key)
        replacement = replacements.get(address)
        compiled = {'id': address, 'selector': selector, 'mode': 'replace' if replacement else 'overlay', 'sourceWidth': width, 'sourceHeight': height, 'regions': []}
        if not item['blocks'] and not item.get('notes') and not replacement:
            raise ValueError('Images without translations require an explicit review reason')
        if replacement:
            spec, data = replacement
            if spec['sourceSha256'] != item['sourceSha256'] or (spec['width'], spec['height']) != (width, height):
                raise ValueError('Replacement does not belong to this source image: ' + address)
            output_name = f'{name}.replacement.png'
            if output_name in generated_names:
                raise ValueError('Duplicate generated image basename: ' + output_name)
            generated_names.add(output_name)
            generated.append((output_name, data))
            compiled['regions'].append({'box': [0, 0, width, height], 'asset': output_name, 'sha256': digest(data)})
            if preview is not None:
                with Image.open(io.BytesIO(data)) as image:
                    preview = image.convert('RGBA')
        for index, block in enumerate([] if replacement else item['blocks']):
            if not isinstance(block.get('source'), str) or not block['source'].strip() or not isinstance(block.get('target'), str) or not block['target'].strip():
                raise ValueError(f'Empty source/target: {address} region {index}')
            box = block['box']
            if not isinstance(box, list) or len(box) != 4 or any(type(v) is not int for v in box):
                raise ValueError('Region box must contain four integers')
            x, y, w, h = box
            if min(x, y) < 0 or min(w, h) <= 0 or x + w > width or y + h > height:
                raise ValueError(f'Region outside source: {address} region {index}')
            try:
                if args.font is None:
                    raise ValueError('A font is required only when rendering text regions')
                data = render(block, args.font, args.font_index)
            except ValueError as error:
                raise ValueError(f'{address} region {index} ({block["target"]!r}): {error}') from error
            output_name = f'{name}.{index:03d}.png'
            if output_name in generated_names:
                raise ValueError('Duplicate generated image basename: ' + output_name)
            generated_names.add(output_name)
            generated.append((output_name, data))
            compiled['regions'].append({'box': box, 'asset': output_name, 'sha256': digest(data)})
            if preview is not None:
                with Image.open(io.BytesIO(data)) as overlay:
                    preview.alpha_composite(overlay, (x, y))
        runtime['images'].append(compiled)
        if preview is not None:
            previews.append((name, preview))
    # Validate the complete corpus before writing any output. Unrelated files are
    # never removed; existing assets are replaced only if this exact manifest owns them.
    owned = set()
    if args.manifest.exists():
        previous = json.loads(args.manifest.read_text(encoding='utf-8'))
        if previous.get('schema') != runtime['schema'] or any(previous.get(k) != runtime[k] for k in identity):
            raise ValueError('Refusing to replace an unrelated manifest')
        owned = {Path(r['asset']).name for i in previous['images'] for r in i['regions']}
    for name, data in generated:
        path = args.output_dir / name
        if path.exists() and name not in owned and path.read_bytes() != data:
            raise ValueError(f'Refusing to overwrite unowned asset: {name}')
    args.output_dir.mkdir(parents=True, exist_ok=True)
    for name, data in generated:
        (args.output_dir / name).write_bytes(data)
    args.manifest.parent.mkdir(parents=True, exist_ok=True)
    args.manifest.write_text(json.dumps(runtime, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    for obsolete in owned - generated_names:
        (args.output_dir / obsolete).unlink(missing_ok=True)
    if args.preview_dir:
        args.preview_dir.mkdir(parents=True, exist_ok=True)
        for name, preview in previews:
            preview.save(args.preview_dir / (name + '.preview.png'))
    font_note = digest(args.font.read_bytes()) if args.font is not None and reviewed is None else 'not used'
    print(f'Generated {len(runtime["images"])} images, {len(generated)} regions; font SHA-256 {font_note}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sources', type=Path, action='append', required=True)
    parser.add_argument('--translations', type=Path, action='append', required=True)
    parser.add_argument('--pack-source', type=Path, required=True)
    parser.add_argument('--font', type=Path)
    parser.add_argument('--font-index', type=int, default=0)
    parser.add_argument('--preview-dir', type=Path, help='Optional local-only composite preview directory outside the pack')
    parser.add_argument('--replacements', type=Path, help='Explicit reviewed PNG replacement manifest; no implicit artwork fallback')
    parser.add_argument('--reviewed-preview', type=Path, help='Complete digest-pinned reviewed preview; preserves PNG bytes and removes old regions for unchanged originals')
    compile_overlays(parser.parse_args())


if __name__ == '__main__':
    main()
