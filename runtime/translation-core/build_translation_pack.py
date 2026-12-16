#!/usr/bin/env python3
"""将包源目录写为可复现的纯数据 ZIP；不修改源 pack.json。"""
import argparse
import hashlib
import json
from pathlib import Path
import stat
import zipfile

from validate_translation_pack import MAX_PACK, json_bytes, member_path, require, validate_contents


def build_pack(source, output):
    source, output = Path(source).resolve(), Path(output).resolve()
    require(not output.is_relative_to(source), '输出 ZIP 必须位于包源目录之外')
    members = {}
    total = 0
    for path in sorted(source.rglob('*')):
        require(not path.is_symlink(), '包源目录不能含符号链接: ' + str(path))
        if path.is_dir():
            continue
        require(path.is_file(), '包源目录只能包含普通文件')
        name = member_path(path.relative_to(source).as_posix())
        total += path.stat().st_size
        require(total <= MAX_PACK, '包源目录超过 256 MiB')
        members[name] = path.read_bytes()
    require('pack.json' in members, '包源目录缺少 pack.json')
    pack = json_bytes(members['pack.json'], 'pack.json')
    pack['files'] = {name: hashlib.sha256(data).hexdigest() for name, data in sorted(members.items()) if name != 'pack.json'}
    members['pack.json'] = (json.dumps(pack, ensure_ascii=False, indent=2, sort_keys=True,
        default=lambda value: require(False, 'pack.json 元数据不接受小数值')) + '\n').encode('utf-8')
    validate_contents(members)
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
        for name, data in sorted(members.items()):
            entry = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = (stat.S_IFREG | 0o644) << 16
            entry.compress_type = zipfile.ZIP_DEFLATED
            archive.writestr(entry, data, compresslevel=9)
    require(output.stat().st_size <= MAX_PACK, '输出 ZIP 超过 256 MiB')
    return {'id': pack['id'], 'version': pack['version'], 'sha256': hashlib.sha256(output.read_bytes()).hexdigest(),
            'byteLength': output.stat().st_size, 'members': len(members)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    try:
        print(json.dumps(build_pack(args.source, args.output), ensure_ascii=False))
    except (ValueError, OSError) as error:
        parser.exit(1, str(error) + '\n')


if __name__ == '__main__':
    main()
