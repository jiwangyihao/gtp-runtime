"""Read digest-pinned artwork without importing local renderers or font files."""
import hashlib
import io
import json
from pathlib import Path
from PIL import Image



def relocated_path(value, base):
    """审校清单使用相对自身目录的路径；外部原图可使用绝对路径。"""
    path = Path(value)
    if not path.is_absolute():
        path = base / path
    path = path.resolve()
    if not path.is_file():
        raise ValueError('Reviewed input is missing: ' + str(path))
    return path


def checked_png(path, expected, dimensions):
    data = path.read_bytes()
    if len(data) > 8 * 1024 * 1024 or hashlib.sha256(data).hexdigest() != expected:
        raise ValueError('Reviewed PNG digest/size mismatch: ' + str(path))
    with Image.open(io.BytesIO(data)) as image:
        if image.format != 'PNG' or list(image.size) != dimensions:
            raise ValueError('Reviewed PNG dimensions/format mismatch: ' + str(path))
        image.verify()
    return data


def load_preview(path):
    document = json.loads(path.read_text(encoding='utf-8'))
    if document.get('schema') != 'gtp.full-source-style-preview/v1':
        raise ValueError('Unsupported reviewed preview schema')
    inventory_path = relocated_path(document['sourceInventory'], path.parent)
    inventory_bytes = inventory_path.read_bytes()
    if hashlib.sha256(inventory_bytes).hexdigest() != document['sourceInventorySha256']:
        raise ValueError('Reviewed source inventory digest mismatch')
    inventory = json.loads(inventory_bytes)
    originals = {r['id']: r for r in inventory['records']}
    if len(originals) != len(inventory['records']):
        raise ValueError('Duplicate source inventory ID')
    result = {}
    for row in document['records']:
        key = row['id']
        if key in result or key not in originals:
            raise ValueError('Duplicate or unknown reviewed ID: ' + key)
        original = originals[key]
        for field in ('family', 'sourceSha256', 'size'):
            if row[field] != original[field]:
                raise ValueError('Reviewed source changed: ' + key + ' / ' + field)
        if row['state'] not in ('translate', 'unchanged', 'accepted'):
            raise ValueError('Unsupported reviewed state: ' + key)
        source = relocated_path(row['source'], path.parent)
        if source != relocated_path(original['source'], inventory_path.parent):
            raise ValueError('Reviewed source path changed: ' + key)
        checked_png(source, row['sourceSha256'], row['size'])
        output = relocated_path(row['output'], path.parent)
        png = checked_png(output, row['sha256'], row['size'])
        if row['state'] == 'unchanged' and row['sha256'] != row['sourceSha256']:
            raise ValueError('Preserved artwork is not the original: ' + key)
        result[key] = {**row, 'sourcePath': source, 'outputPath': output,
                       'png': png if row['state'] != 'unchanged' else None}
    if set(result) != set(originals):
        raise ValueError('Reviewed preview does not cover the source inventory')
    return result
