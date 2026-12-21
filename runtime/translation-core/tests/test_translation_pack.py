"""翻译包构建/校验：正常数据与拒绝边界，所有测试使用合成资料。"""
from copy import deepcopy
import hashlib
import io
import json
from pathlib import Path
import stat
import struct
import sys
import tempfile
import unittest
from unittest.mock import patch
import warnings
import zipfile
import zlib

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from build_translation_pack import build_pack
from make_community_index import make_index
import validate_translation_pack as validator


def encode(value):
    return (json.dumps(value, ensure_ascii=False, sort_keys=True) + '\n').encode()


def png(width=2, height=3):
    def chunk(kind, data):
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data) & 0xffffffff)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 6, 0, 0, 0)) + chunk(
        b'IDAT', zlib.compress((b'\0' + b'\xff\x00\x00\xff' * width) * height)) + chunk(b'IEND', b'')


class TranslationPackTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.pack = {'schema': 'gtp.translation-pack/v1', 'schemaVersion': 1,
                     'id': 'example.zh-cn', 'version': '1', 'displayName': '示例', 'license': 'CC-BY-SA-4.0',
                     'authors': ['Test authors'], 'target': {'packageName': 'org.example.game',
                     'signatureSha256': ['a' * 64], 'engine': 'unity-il2cpp-tmp'},
                     'languages': {'source': 'ja-JP', 'target': 'zh-CN'}, 'rules': ['rules/menu.json'],
                     'unityImages': 'unity-images/manifest.json', 'webImages': 'web-images/manifest.json',
                     'web': {'origins': [{'origin': 'https://example.org', 'pathPrefix': '/help/'}]},
                     'modules': [{'package': 'org.example.module', 'provides': ['tables']}]}
        self.rules = {'schemaVersion': 1, 'id': 'example.rules', 'displayName': '示例规则', 'revision': 1,
                      'license': 'CC-BY-SA-4.0', 'target': {'packageName': 'org.example.game'},
                      'languages': self.pack['languages'], 'matchSemantics': 'utf16-exact',
                      'rules': [{'id': 'ui', 'source': '開始', 'target': '开始'}],
                      'templates': [{'id': 'votes', 'source': '{n}票 / {m}人', 'target': '{m} 人 / {n} 票'}],
                      'contextRules': [{'id': 'ctx', 'source': '項目', 'target': '项目',
                                       'ancestor': {'assembly': 'Game.dll', 'namespace': '', 'class': 'Panel'}}],
                      'terms': [{'source': '剣', 'target': '剑', 'tier': 9, 'whole': True}],
                      'textAssets': [{'id': 'table', 'address': 'Tables/Labels', 'source': 'id\ttext\n1\t開始\n',
                                      'target': 'id\ttext\n1\t开始\n', 'cellFallback': False,
                                      'sourceSha256': hashlib.sha256('id\ttext\n1\t開始\n'.encode()).hexdigest()}]}
        image = png()
        self.sha = hashlib.sha256(image).hexdigest()
        self.unity = {'schema': 'gtp.unity-image-overlays/v3', 'packageName': 'org.example.game', 'versionCode': 1,
                      'sourceApkSha256': 'b' * 64, 'images': [{'id': 'image', 'mode': 'replace',
                      'selector': {'kind': 'sprite', 'name': 'Banner', 'texture': 'Atlas'},
                      'sourceWidth': 2, 'sourceHeight': 3, 'regions': [
                          {'box': [0, 0, 2, 3], 'asset': 'banner.png', 'sha256': self.sha}]}]}
        self.web = {'schema': 'gtp.web-image-assets/v1', 'versionCode': 1, 'sourceApkSha256': 'b' * 64,
                    'images': [{'imgUrl': 'https://cdn.example.org/image.png', 'width': 2, 'height': 3,
                    'asset': 'banner.png', 'sha256': self.sha, 'sourceSha256': 'c' * 64, 'byteLength': len(image)}]}
        self.data = {'unity-images/banner.png': image, 'web-images/banner.png': image, 'NOTICE': b'Test attribution\n'}

    def members(self):
        members = {**self.data, 'rules/menu.json': encode(self.rules),
                   'unity-images/manifest.json': encode(self.unity), 'web-images/manifest.json': encode(self.web)}
        self.pack['files'] = {name: hashlib.sha256(data).hexdigest() for name, data in members.items()}
        return {'pack.json': encode(self.pack), **members}

    def archive(self, members=None, entries=()):
        path = self.root / 'pack.zip'
        with warnings.catch_warnings():
            warnings.simplefilter('ignore', UserWarning)
            with zipfile.ZipFile(path, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
                for name, data in (members or self.members()).items():
                    archive.writestr(name, data)
                for name, data in entries:
                    archive.writestr(name, data)
        return path

    def valid(self):
        return validator.validate_pack(self.archive())

    def rejects(self):
        with self.assertRaises(ValueError):
            self.valid()

    def test_complete_pack_and_source_pin(self):
        report = self.valid()
        validator.validate_pack(self.root / 'pack.zip', report['sha256'], self.pack['id'], self.pack['version'])
        for kwargs in ({'expected_sha256': '0' * 64}, {'expected_id': 'other'}, {'expected_version': '2'}):
            with self.assertRaises(ValueError):
                validator.validate_pack(self.root / 'pack.zip', **kwargs)
        self.assertEqual(report['members'], 7)

    def test_builder_is_deterministic_and_does_not_rewrite_source(self):
        source = self.root / 'source'
        members = self.members()
        for name, data in reversed(list(members.items())):
            file = source / name
            file.parent.mkdir(parents=True, exist_ok=True)
            file.write_bytes(data)
        first, second = self.root / 'a.zip', self.root / 'b.zip'
        build_pack(source, first)
        build_pack(source, second)
        self.assertEqual(first.read_bytes(), second.read_bytes())
        self.assertEqual((source / 'pack.json').read_bytes(), members['pack.json'])
        with zipfile.ZipFile(first) as archive:
            self.assertEqual(archive.namelist(), sorted(members))
            for entry in archive.infolist():
                self.assertEqual(entry.date_time, (1980, 1, 1, 0, 0, 0))
                self.assertEqual(entry.external_attr >> 16, stat.S_IFREG | 0o644)
        with self.assertRaises(ValueError):
            build_pack(source, source / 'bad.zip')
        (source / 'linked.png').symlink_to(source / 'unity-images/banner.png')
        with self.assertRaises(ValueError):
            build_pack(source, second)

    def test_paths_and_duplicate_zip_members(self):
        for name in ('../a.json', '/a.json', 'a\\b.json', 'C:/a.json', 'a//b.json', './a.json', 'a/../b.json', 'a\x00.json'):
            with self.subTest(name=name), self.assertRaises(ValueError):
                validator.member_path(name)
        with self.assertRaises(ValueError):
            validator.validate_pack(self.archive(entries=[('pack.json', b'{}')]))
        for mode in (stat.S_IFLNK | 0o777, stat.S_IFREG | 0o755, stat.S_IFIFO | 0o644):
            entry = zipfile.ZipInfo('bad.json')
            entry.external_attr = mode << 16
            with self.subTest(mode=mode), self.assertRaises(ValueError):
                validator.validate_pack(self.archive(entries=[(entry, b'{}')]))

    def test_digest_inventory_is_exact(self):
        for mutation in ('missing', 'extra', 'wrong'):
            members = self.members()
            pack = json.loads(members['pack.json'])
            if mutation == 'missing':
                del pack['files']['NOTICE']
            elif mutation == 'extra':
                pack['files']['nonexistent.json'] = 'a' * 64
            else:
                pack['files']['NOTICE'] = 'a' * 64
            members['pack.json'] = encode(pack)
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                validator.validate_pack(self.archive(members))

    def test_json_duplicate_keys_and_nonfinite_numbers(self):
        for data in (b'{"x":1,"x":2}', b'{"x":NaN}', b'{"x":Infinity}', b'\xff'):
            with self.subTest(data=data), self.assertRaises(ValueError):
                validator.json_bytes(data, 'test')

    def test_member_budgets(self):
        members = self.members()
        for key, limit in (('MAX_PACK', 1), ('MAX_JSON', 16), ('MAX_PNG', 16)):
            with self.subTest(key=key), patch.object(validator, key, limit), self.assertRaises(ValueError):
                validator.validate_pack(self.archive(members))
        with patch.object(validator, 'MAX_PACK', sum(map(len, members.values())) - 1), self.assertRaises(ValueError):
            validator.validate_contents(members)

    def test_no_executable_or_unknown_members(self):
        for name, data in [('code.so', b'ELF'), ('script.js', b'alert(1)'), ('dex.json', b'dex\n'), ('script.txt', b'#!/bin/sh')]:
            self.data[name] = data
            with self.subTest(name=name):
                self.rejects()
            del self.data[name]

    def test_identity_and_languages(self):
        for field, value in [('engine', 'unknown'), ('signatureSha256', ['A' * 64]), ('versionCode', True), ('packageName', 'bad')]:
            target = deepcopy(self.pack['target'])
            self.pack['target'][field] = value
            with self.subTest(field=field):
                self.rejects()
            self.pack['target'] = target
        self.rules['target']['packageName'] = 'org.other.game'
        self.rejects()
        for value in ('ja-JP', 'zh-Hans-CN', 'en-US-u-ca-gregory', 'x-private', 'i-klingon',
                      'sl-rozaj-biske-1994', 'en-u-ca-u-nu', 'sl-rozaj-rozaj', 'abcde-fgh'):
            self.assertTrue(validator.valid_language(value), value)
        for value in ('a', 'en_', 'en-abcdefghi', 'en-x', 'en-9-foobar', chr(0x212a) * 2):
            self.assertFalse(validator.valid_language(value), value)

    def test_unknown_rule_section_or_row_fields_rejected(self):
        self.rules['scripts'] = []
        self.rejects()
        del self.rules['scripts']
        self.rules['rules'][0]['regex'] = '.*'
        self.rejects()

    def test_rule_values_checked(self):
        for section, field, bad in [('rules', 'match', 'regex'), ('rules', 'priority', True),
                                    ('terms', 'tier', 0), ('terms', 'whole', 1), ('contextRules', 'ancestor', {}),
                                    ('textAssets', 'sourceSha256', '0' * 64), ('textAssets', 'cellFallback', 'true'),
                                    ('textAssets', 'target', 'one-column')]:
            original = deepcopy(self.rules[section][0])
            self.rules[section][0][field] = bad
            with self.subTest(section=section, field=field):
                self.rejects()
            self.rules[section][0] = original
        self.rules['webRules'] = [dict(self.rules['rules'][0])]
        self.rejects()

    def test_templates_only_named_ascii_digit_slots(self):
        template = deepcopy(self.rules['templates'][0])
        for changes in ({'scope': 'ui'}, {'source': '{0}'}, {'target': '{other}'}, {'source': '{n}{n}'},
                        {'source': '{数}'}, {'target': '{m} {{n}}'}, {'priority': '1'}):
            self.rules['templates'][0] = {**template, **changes}
            with self.subTest(changes=changes):
                self.rejects()
        self.rules['templates'][0] = {**template, 'priority': 3, 'scope': 'web'}
        self.valid()

    def test_web_origins_are_https_exact_origins(self):
        for origin in ('http://example.org', 'https://*.example.org', 'https://user@example.org',
                       'https://example.org/path', 'https://example.org?q=a', 'https://example.org/#x',
                       'https://example.org:bad', 'https://example.org\n', 'https://example.org\\evil'):
            self.pack['web']['origins'][0]['origin'] = origin
            with self.subTest(origin=origin):
                self.rejects()
        self.pack['web']['origins'][0]['origin'] = 'https://example.org'
        for prefix in ('*', '//evil', '/a/../b', '/%2e%2e/b', '/a?b', '/a\\b'):
            self.pack['web']['origins'][0]['pathPrefix'] = prefix
            with self.subTest(prefix=prefix):
                self.rejects()

    def test_manifest_relative_paths_dimensions_and_digests(self):
        original = deepcopy(self.unity)
        for changes in ({'asset': '../web-images/banner.png'}, {'asset': 'translation/unity-images/banner.png'},
                        {'sha256': '0' * 64}, {'box': [0, 0, 3, 3]}):
            self.unity = deepcopy(original)
            self.unity['images'][0]['regions'][0].update(changes)
            with self.subTest(changes=changes):
                self.rejects()
        self.unity = original
        self.web['images'][0]['byteLength'] += 1
        self.rejects()
        self.web['images'][0]['byteLength'] -= 1
        self.web['images'][0]['width'] += 1
        self.rejects()

    def test_web_image_count(self):
        row = self.web['images'][0]
        self.web['images'] = [dict(row, imgUrl=f'https://cdn.example.org/{i}.png') for i in range(128)]
        self.valid()
        self.web['images'].append(row)
        with self.assertRaisesRegex(ValueError, '网页图片数量超限'):
            self.valid()

    def test_web_image_dimensions_and_pixels(self):
        for width, height in ((8192, 1024), (8193, 1), (1, 8193), (4096, 2049)):
            with self.subTest(width=width, height=height):
                data = png(width, height)
                self.data['web-images/banner.png'] = data
                self.web['images'][0].update(width=width, height=height, byteLength=len(data),
                                             sha256=hashlib.sha256(data).hexdigest())
                if (width, height) == (8192, 1024):
                    self.valid()
                else:
                    self.rejects()

    def test_web_image_byte_limits_count_each_url(self):
        image = png()
        for length in (8 * 1024 * 1024, 8 * 1024 * 1024 + 1):
            padding = b'tEXtNote\0'.ljust(length - len(image) - 8, b'x')
            chunk = struct.pack('>I', len(padding) - 4) + padding + struct.pack('>I', zlib.crc32(padding))
            data = image[:-12] + chunk + image[-12:]
            self.data['web-images/banner.png'] = data
            row = self.web['images'][0]
            row.update(byteLength=length, sha256=hashlib.sha256(data).hexdigest())
            self.web['images'] = [row]
            if length > 8 * 1024 * 1024:
                self.rejects()
                continue
            self.web['images'].append(dict(row, imgUrl='https://cdn.example.org/second.png'))
            self.valid()
            self.web['images'].append(dict(row, imgUrl='https://cdn.example.org/third.png'))
            with self.assertRaisesRegex(ValueError, '网页图片总大小超限'):
                self.valid()

    def test_manifest_applicability_and_selector_checked(self):
        self.unity['images'][0]['selector']['kind'] = 'hook'
        self.rejects()
        self.unity['images'][0]['selector'] = {'kind': 'resource', 'address': 'Images/Banner'}
        self.valid()
        del self.unity['sourceApkSha256']
        self.rejects()

    def test_png_crc_and_missing_end_rejected(self):
        for data in (b'not a png', png()[:-1], png() + b'extra', png()[:20] + b'\xff' + png()[21:]):
            with self.subTest(length=len(data)), self.assertRaises(ValueError):
                validator.png_size(data, 'test')

    def test_release_index_contains_installation_metadata(self):
        archive = self.archive()
        module = {'package': 'org.example.module', 'version': '2', 'asset': 'module.apk', 'sha256': 'e' * 64}
        index = make_index(archive, 'sample-v1', 'owner/repository', module)
        self.assertEqual([a['type'] for a in index['artifacts']], ['translation-pack', 'module'])
        entry = index['artifacts'][0]
        self.assertEqual(entry['targets'], [self.pack['target']])
        self.assertEqual(entry['web'], self.pack['web'])
        self.assertEqual(entry['modules'], self.pack['modules'])
        self.assertEqual(entry['artifact']['url'], 'https://github.com/owner/repository/releases/download/sample-v1/pack.zip')
        self.assertEqual(index['artifacts'][1]['artifact']['sha256'], 'e' * 64)
        module['path'] = archive
        with self.assertRaises(ValueError):
            make_index(archive, 'sample-v1', 'owner/repository', module)

    def test_context_and_term_runtime_capacities(self):
        context = deepcopy(self.rules['contextRules'][0])
        for key, value in (('id', 'i' * 96), ('source', '源' * 8193), ('target', chr(0x10000) * 4097)):
            self.rules['contextRules'][0] = {**context, key: value}
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, '长度超限'):
                self.valid()
        self.rules['contextRules'][0] = deepcopy(context)
        self.rules['contextRules'][0]['source'] = '源' * 8192
        self.rules['contextRules'][0]['id'] = 'i' * 95
        self.valid()
        self.rules['contextRules'] = [{**context, 'id': str(i)} for i in range(513)]
        with self.assertRaisesRegex(ValueError, '数量超限'):
            self.valid()
        self.rules['contextRules'] = [context]
        for value in ('invalid/type', 'a' * 257):
            self.rules['contextRules'][0]['ancestor']['class'] = value
            self.rejects()
        self.rules['contextRules'] = []
        self.rules['terms'][0]['source'] = '字' * 257
        with self.assertRaisesRegex(ValueError, '长度超限'):
            self.valid()
        self.rules['terms'][0]['source'] = '字' * 256
        self.valid()
        self.rules['terms'][0]['source'] = '字'
        self.rules['terms'] *= 50001
        with self.assertRaisesRegex(ValueError, '数量超限'):
            self.valid()

    def test_unity_runtime_capacities(self):
        original = deepcopy(self.unity['images'][0])
        self.unity['images'] *= 257
        with self.assertRaisesRegex(ValueError, '图片数量超限'):
            self.valid()
        self.unity['images'] = [deepcopy(original)]
        image = self.unity['images'][0]
        image.update(mode='overlay', regions=[], sourceWidth=8192)
        self.valid()
        image['sourceWidth'] = 8193
        with self.assertRaisesRegex(ValueError, '原图尺寸超限'):
            self.valid()
        image.update(sourceWidth=2, regions=original['regions'] * 2048)
        self.valid()
        image['regions'].append(original['regions'][0])
        with self.assertRaisesRegex(ValueError, '区域总数超限'):
            self.valid()
        image.update(sourceWidth=4096, sourceHeight=2049, regions=[{
            **original['regions'][0], 'box': [0, 0, 4096, 2049]}])
        with self.assertRaisesRegex(ValueError, '单区域像素数超限'):
            self.valid()

    def test_zip_local_header_must_agree_with_directory(self):
        path = self.archive()
        original = path.read_bytes()
        for offset in (6, 8, 14, 18, 22, 30):
            changed = bytearray(original)
            changed[offset] ^= 1
            path.write_bytes(changed)
            with self.subTest(offset=offset), self.assertRaises((ValueError, zipfile.BadZipFile)):
                validator.validate_pack(path)
        for changed in (b'unlisted prefix' + original, original + b'unlisted suffix'):
            path.write_bytes(changed)
            with self.assertRaises(ValueError):
                validator.validate_pack(path)

    def test_zip_unlisted_local_member_is_rejected(self):
        path = self.archive()
        data = path.read_bytes()
        name, payload = b'hidden.json', b'{}'
        hidden = struct.pack('<IHHHHHIIIHH', 0x04034b50, 20, 0, 0, 0, 0,
                             zlib.crc32(payload), len(payload), len(payload), len(name), 0) + name + payload
        with zipfile.ZipFile(path) as archive:
            directory = archive.start_dir
            count = len(archive.infolist())
        changed = bytearray(hidden + data)
        position = directory + len(hidden)
        for _ in range(count):
            local = struct.unpack_from('<I', changed, position + 42)[0]
            struct.pack_into('<I', changed, position + 42, local + len(hidden))
            lengths = struct.unpack_from('<HHH', changed, position + 28)
            position += 46 + sum(lengths)
        struct.pack_into('<I', changed, position + 16, directory + len(hidden))
        path.write_bytes(changed)
        with self.assertRaisesRegex(ValueError, '未列出的本地'):
            validator.validate_pack(path)

    def test_streamed_zip_and_forced_zip64_members_are_supported(self):
        class Streaming(io.BytesIO):
            def seek(self, *args):
                raise io.UnsupportedOperation('stream')

        for zip64 in (False, True):
            stream = Streaming()
            with zipfile.ZipFile(stream, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
                for name, data in self.members().items():
                    with archive.open(name, 'w', force_zip64=zip64) as output:
                        output.write(data)
            path = self.root / 'stream.zip'
            path.write_bytes(stream.getvalue())
            with self.subTest(zip64=zip64):
                validator.validate_pack(path)

    def test_json_requires_objects_and_valid_unicode_everywhere(self):
        for data in (b'[]', b'null', b'1', b'"text"', br'{"nested":["\ud800"]}',
                     br'{"nested":{"\udc00":0}}', br'{"extra":"a\ud800z"}'):
            with self.subTest(data=data), self.assertRaises(ValueError):
                validator.json_bytes(data, 'test')
        value = validator.json_bytes(br'{"key":"\ud800\udc00"}', 'test')
        self.assertEqual(value['key'], chr(0x10000))
        self.data['extra.json'] = br'{"unused":{"nested":"\ud800"}}'
        self.rejects()
        self.data['extra.json'] = b'[]'
        self.rejects()

    def test_json_depth_and_number_bounds(self):
        validator.json_bytes(b'{"x":' * 128 + b'0' + b'}' * 128, 'test')
        with self.assertRaisesRegex(ValueError, '嵌套'):
            validator.json_bytes(b'{"x":' * 129 + b'0' + b'}' * 129, 'test')
        for token in (b'9223372036854775807', b'-9223372036854775808', b'0.' + b'1' * 62, b'1e999'):
            with self.subTest(token=token):
                validator.json_bytes(b'{"number":' + token + b'}', 'test')
        for token in (b'9223372036854775808', b'-9223372036854775809', b'0.' + b'1' * 63,
                      b'1e2147483648', b'1e-2147483648', b'9' * 1000000):
            with self.subTest(length=len(token)), self.assertRaises(ValueError):
                validator.json_bytes(b'{"number":' + token + b'}', 'test')
        self.rules['revision'] = 1.0
        self.rejects()

    def test_pack_metadata_types_uniqueness_and_homepage(self):
        original = deepcopy(self.pack)
        for field, value in (('authors', ['same', 'same']), ('authors', [1]), ('authors', []),
                             ('homepage', 1), ('homepage', 'http://example.org'), ('homepage', 'https://example.org/#'),
                             ('homepage', 'https://user@example.org'), ('description', {})):
            self.pack = deepcopy(original)
            self.pack[field] = value
            with self.subTest(field=field, value=value):
                self.rejects()
        self.pack = deepcopy(original)
        self.pack.update(homepage='', description='')
        self.valid()
        self.pack['target']['signatureSha256'] *= 2
        self.rejects()
        self.pack = deepcopy(original)
        self.pack['modules'][0]['provides'] *= 2
        self.rejects()
        self.pack = deepcopy(original)
        self.pack['web'] = {}
        self.rejects()

    def test_rule_metadata_and_homepage_follow_host_contract(self):
        original = deepcopy(self.rules)
        for field, value in (('authors', ['same', 'same']), ('authors', [False]), ('homepage', ''),
                             ('homepage', 'https://example.org/#fragment'), ('description', []),
                             ('target', {**self.rules['target'], 'engine': 'unity-il2cpp-tmp'})):
            self.rules = deepcopy(original)
            self.rules[field] = value
            with self.subTest(field=field):
                self.rejects()
        self.rules = original
        # 规则文件沿用 CommunityProtocol.https：trim、大小写 scheme、凭据、非默认端口可接受。
        self.rules.update(authors=[], description='', homepage=' HTTPS://user@example.org:65536/a?b ')
        self.valid()
        self.pack['authors'] = ['\u3000']
        self.valid()  # Java String.trim 只去除 U+0000..U+0020。

    def test_license_text_is_not_an_executable_script(self):
        for data in (b'#!/bin/sh\nexit 0', b'normal\x00text', b'\xff'):
            self.data['NOTICE'] = data
            self.rejects()

    def test_url_and_prefix_syntax_matches_host_uri(self):
        for url in ('https://example.org/#', 'https://example.org/a#x', 'https://example.org/%',
                    'https://example.org/%xz', 'https://example.org/a b', 'https://example.org/[bad]',
                    'https://example.org/{bad}', 'https://bad_host.example', 'https://example.123',
                    'https://example.org:0', 'https://example.org:65536', 'HTTPS://example.org',
                    'https://example.org/\x85', 'https://example.org/\xa0'):
            with self.subTest(url=url), self.assertRaises(ValueError):
                validator.https(url, 'test')
        for url in ('https://localhost:', 'https://127.000.0.1', 'https://[::1]:443/path',
                    'https://[::ffff:127.000.0.1]/path', 'https://example.org./路径?test=[]', 'https://example.org/%FF'):
            with self.subTest(url=url):
                validator.https(url, 'test')
        for prefix in ('/bad%', '/bad%0', '/bad%xz', '/\x85', '/%C2%85', '/%1f', '/[bad]', '/%E3%80%80'):
            self.pack['web']['origins'][0]['pathPrefix'] = prefix
            with self.subTest(prefix=prefix):
                self.rejects()
        self.pack['web']['origins'][0]['pathPrefix'] = '/%C2%A0'
        self.valid()  # URI 转义后的 NBSP 不属于 Character.isWhitespace。
        self.web['images'][0]['imgUrl'] += '#fragment'
        self.rejects()

    def test_member_control_characters_and_path_collisions(self):
        for name in ('data/\x85.json', 'data/\x9f.json'):
            with self.subTest(name=name), self.assertRaises(ValueError):
                validator.member_path(name)
        self.data['NOTICE/extra.json'] = b'{}'
        with self.assertRaisesRegex(ValueError, '同时被用作目录'):
            self.valid()
        del self.data['NOTICE/extra.json']
        self.data['.json'] = b'{}'
        self.data['data/%zz.json'] = b'{}'
        self.valid()  # ZIP 文件名不是 URI，百分号不解码。

    def test_zip_encryption_flags_dos_directory_and_methods(self):
        path = self.archive()
        original = path.read_bytes()
        with zipfile.ZipFile(path) as archive:
            directory = archive.start_dir
        for flag in (1, 64, 8192):
            changed = bytearray(original)
            struct.pack_into('<H', changed, 6, flag)
            struct.pack_into('<H', changed, directory + 8, flag)
            path.write_bytes(changed)
            with self.subTest(flag=flag), self.assertRaisesRegex(ValueError, '加密'):
                validator.validate_pack(path)
        changed = bytearray(original)
        attributes = struct.unpack_from('<I', changed, directory + 38)[0]
        struct.pack_into('<I', changed, directory + 38, attributes | 16)
        path.write_bytes(changed)
        with self.assertRaisesRegex(ValueError, '目录属性'):
            validator.validate_pack(path)
        for method in (zipfile.ZIP_BZIP2, zipfile.ZIP_LZMA):
            changed = bytearray(original)
            struct.pack_into('<H', changed, 8, method)
            struct.pack_into('<H', changed, directory + 10, method)
            path.write_bytes(changed)
            with self.subTest(method=method), self.assertRaisesRegex(ValueError, '压缩方式'):
                validator.validate_pack(path)

    def test_nonstreamed_zip64_local_sizes_are_checked(self):
        path = self.root / 'zip64.zip'
        with zipfile.ZipFile(path, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
            for name, data in self.members().items():
                with archive.open(name, 'w', force_zip64=True) as output:
                    output.write(data)
        original = path.read_bytes()
        validator.validate_pack(path)
        extra = 30 + struct.unpack_from('<H', original, 26)[0]
        for offset in (extra, extra + 4, extra + 12):
            changed = bytearray(original)
            changed[offset] ^= 1
            path.write_bytes(changed)
            with self.subTest(offset=offset), self.assertRaises(ValueError):
                validator.validate_pack(path)

    def test_png_dimensions_fit_signed_java_int(self):
        changed = bytearray(png())
        struct.pack_into('>I', changed, 16, 2147483648)
        struct.pack_into('>I', changed, 29, zlib.crc32(changed[12:29]) & 0xffffffff)
        with self.assertRaisesRegex(ValueError, 'IHDR'):
            validator.png_size(changed, 'test')

    def test_engine_hooks_schema_valid_and_invalid_cases(self):
        valid_hooks = {
            'tableHooks': [{
                'id': 'fixture-table',
                'assembly': 'Example.Data.dll',
                'namespace': 'Example.Data',
                'class': 'TableLoader',
                'method': 'Decode',
                'static': True,
                'returnType': 'System.String',
                'paramTypes': [
                    {'assembly': 'mscorlib.dll', 'namespace': 'System', 'class': 'Byte', 'array': True},
                    'System.Int64',
                ],
            }],
            'imageOwners': [{
                'id': 'fixture-owner',
                'assembly': 'Assembly-CSharp.dll',
                'namespace': 'Example.Ui',
                'class': 'BannerHolder',
                'addressSource': {'kind': 'method', 'name': 'get_Address', 'returnType': 'System.String'},
                'imagesSource': {
                    'kind': 'field',
                    'name': 'slots',
                    'type': {'assembly': 'UnityEngine.UI.dll', 'namespace': 'UnityEngine.UI',
                             'class': 'Image', 'array': True},
                },
                'loadMethods': [{
                    'name': 'Apply',
                    'returnType': 'System.Void',
                    'paramTypes': [{'assembly': 'UnityEngine.CoreModule.dll',
                                    'namespace': 'UnityEngine', 'class': 'Sprite'}],
                }],
                'unloadMethods': [{
                    'name': 'Clear',
                    'returnType': 'System.Void',
                    'paramTypes': [],
                }],
            }],
            'textComposers': [
                {'id': 'rank-marker', 'kind': 'markerDigitsSuffix', 'marker': '<gap>Rk.'},
                {'id': 'cargo', 'kind': 'segmentedTemplate',
                 'maxInputUnits': 48, 'maxOutputUnits': 80,
                 'input': [{'literal': 'Cargo['},
                           {'capture': 'item', 'charset': 'utf16', 'minUnits': 1, 'maxUnits': 12},
                           {'literal': ']='},
                           {'capture': 'mass', 'charset': 'asciiDigits', 'minUnits': 1, 'maxUnits': 4},
                           {'literal': 'kg'}],
                 'output': [{'capture': 'mass'}, {'literal': ' kilograms of '},
                            {'lookup': [{'literal': 'item:'}, {'capture': 'item'}]}]},
                {'id': 'bullet-list', 'kind': 'multilineLinePrefix', 'prefixes': ['* ', 'TAG ']},
            ],
        }
        self.pack['engineHooks'] = deepcopy(valid_hooks)
        self.valid()

        # Single Image + method imagesSource + field addressSource also valid.
        self.pack['engineHooks']['imageOwners'][0]['addressSource'] = {
            'kind': 'field', 'name': 'addr', 'type': 'System.String'
        }
        self.pack['engineHooks']['imageOwners'][0]['imagesSource'] = {
            'kind': 'method', 'name': 'GetImage',
            'returnType': {'assembly': 'UnityEngine.UI.dll', 'namespace': 'UnityEngine.UI',
                           'class': 'Image', 'array': False},
        }
        self.valid()

        # Invalid cases: float TypeRef, wrong returnType, arity > 5 for instance, bad imagesSource,
        # newline prefixes, ambiguous templates, excessive hooks, and unknown fields.
        mutations = [
            lambda h: h['tableHooks'][0]['paramTypes'].append('System.Single'),
            lambda h: h['tableHooks'][0]['paramTypes'].append('System.Double'),
            lambda h: h['tableHooks'][0].update({'returnType': 'System.Void'}),
            lambda h: h['tableHooks'][0].update({'static': False, 'paramTypes': ['System.Int32'] * 6}),
            lambda h: h['tableHooks'].extend(
                [dict(h['tableHooks'][0], id=f't{i}') for i in range(8)]),
            lambda h: h['imageOwners'][0]['imagesSource']['type'].update({'class': 'Sprite'}),
            lambda h: h['imageOwners'][0]['loadMethods'].clear(),
            lambda h: h['textComposers'][1]['input'][1].update({'minUnits': 0}),
            lambda h: h['textComposers'][1]['input'][1].update({'maxUnits': 0}),
            lambda h: h['textComposers'][1]['input'][1].update({'minUnits': True}),
            lambda h: h['textComposers'][1]['input'][1].update({'charset': 'regex'}),
            lambda h: h['textComposers'][1]['input'].__setitem__(2, {'capture': 'x', 'charset': 'utf16', 'minUnits': 1, 'maxUnits': 1}),
            lambda h: h['textComposers'][1]['input'][4].update({'literal': '2kg'}),
            lambda h: h['textComposers'][1]['input'][3].update({'capture': 'item'}),
            lambda h: h['textComposers'][1]['output'][0].update({'capture': 'missing'}),
            lambda h: h['textComposers'][1]['output'][2]['lookup'].append({'capture': 'item'}),
            lambda h: h['textComposers'][1].update({'maxInputUnits': 8193}),
            lambda h: h['textComposers'][1].update({'maxOutputUnits': 0}),
            lambda h: h['textComposers'][1]['output'][0].update({'literal': 'conflicting-kind'}),
            lambda h: h['tableHooks'][0]['paramTypes'].append('System.Int32&'),
            lambda h: h['tableHooks'][0]['paramTypes'].append({'assembly': 'Example.dll', 'namespace': '', 'class': 'Box`1'}),
            lambda h: h['imageOwners'][0]['loadMethods'][0].update({'returnType': 'System.Double'}),
            lambda h: h['textComposers'][2]['prefixes'].append('bad\nline'),
            lambda h: h.update({'unexpected': []}),
        ]
        for idx, mutate in enumerate(mutations):
            self.pack['engineHooks'] = deepcopy(valid_hooks)
            mutate(self.pack['engineHooks'])
            with self.subTest(case=idx):
                self.rejects()

    def test_template_key_reservation_requires_explicit_boolean_and_anchor(self):
        template = {'id': 'context-key-isolation', 'kind': 'segmentedTemplate',
                    'maxInputUnits': 46, 'maxOutputUnits': 80,
                    'input': [{'literal': 'Cargo:'},
                              {'capture': 'item', 'charset': 'utf16', 'minUnits': 1, 'maxUnits': 40}],
                    'output': [{'lookup': [{'capture': 'item'}]}]}
        self.pack['engineHooks'] = {'textComposers': [template]}
        self.valid()
        lookup = template['output'][0]
        lookup['reserveKey'] = True
        self.rejects()
        lookup['lookup'].insert(0, {'literal': 'item:'})
        self.valid()
        for invalid in ('true', 1, None):
            lookup['reserveKey'] = invalid
            self.rejects()
        lookup['reserveKey'] = False
        self.valid()

    def test_segmented_template_whitespace_literals(self):
        template = {'id': 'space', 'kind': 'segmentedTemplate',
                    'maxInputUnits': 3, 'maxOutputUnits': 3,
                    'input': [{'literal': ' '}, {'capture': 'pair', 'charset': 'utf16', 'minUnits': 2, 'maxUnits': 2}],
                    'output': [{'capture': 'pair'}, {'literal': '\n'}]}
        self.pack['engineHooks'] = {'textComposers': [template]}
        self.valid()
        template['input'][0]['literal'] = ''
        self.rejects()

    def test_segmented_template_limits_count_utf16_units(self):
        template = {'id': 'units', 'kind': 'segmentedTemplate',
                    'maxInputUnits': 2, 'maxOutputUnits': 2,
                    'input': [{'literal': '\U0001f680'}], 'output': [{'literal': '\U0001f30d'}]}
        self.pack['engineHooks'] = {'textComposers': [template]}
        self.valid()
        template['maxInputUnits'] = 1
        self.rejects()
        template['maxInputUnits'] = 512
        template['input'] = [{'capture': 'item', 'charset': 'utf16', 'minUnits': 1, 'maxUnits': 257}]
        template['output'] = [{'lookup': [{'capture': 'item'}]}]
        self.rejects()


if __name__ == '__main__':
    unittest.main()
