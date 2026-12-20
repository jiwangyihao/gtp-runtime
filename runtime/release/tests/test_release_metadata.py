# SPDX-License-Identifier: MPL-2.0
"""Release metadata regression tests; all generated archives stay in temporary directories."""
from contextlib import redirect_stderr
from copy import deepcopy
import hashlib
import io
import json
from pathlib import Path
import ssl
import sys
import tempfile
import unittest
from unittest.mock import patch
from urllib.parse import quote
from zipfile import BadZipFile, ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import release_metadata as metadata


OUTPUTS = ('RELEASE_ASSET_MANIFEST.json', 'RELEASE_IDENTITY.json', 'RELEASE_SBOM.spdx.json')


def encode(value):
    return (json.dumps(value, ensure_ascii=False, sort_keys=True) + '\n').encode()


def write_zip(path, members):
    with ZipFile(path, 'w') as archive:
        for name, data in members.items():
            archive.writestr(name, data)


class ReleaseMetadataTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.index_path = self.root / 'index.json'
        pem = (Path(metadata.__file__).parent / metadata.CERTIFICATE).read_bytes()
        (self.root / metadata.CERTIFICATE).write_bytes(pem)
        self.fingerprint = hashlib.sha256(ssl.PEM_cert_to_DER_cert(pem.decode('ascii'))).hexdigest()
        self.signers = f'Signer #1 certificate SHA-256 digest: {self.fingerprint}\n'
        self.badging = ("package: name='top.jwyihao.gtp.runtime' versionCode='5' versionName='0.2.2'\n"
                        "sdkVersion:'36'\ntargetSdkVersion:'36'\n")
        microg = {name: ('test fixture: ' + name).encode() for name in metadata.MICROG_HASHES}
        fixture_hashes = {name: hashlib.sha256(data).hexdigest() for name, data in microg.items()}
        hash_patch = patch.object(metadata, 'MICROG_HASHES', fixture_hashes)
        hash_patch.start()
        self.addCleanup(hash_patch.stop)
        bundle = {'source': metadata.MICROG, 'packages': [
            {'asset': name, 'sha256': fixture_hashes[name], 'packageName': Path(name).name.split('-')[0],
             'versionName': 'test-fixture', 'versionCode': 1} for name in microg]}
        self.apk_members = {'assets/' + name: data for name, data in microg.items()}
        self.apk_members.update({'assets/microg/bundle.json': encode(bundle),
                                 'lib/arm64-v8a/libshadowhook.so': b'test native library'})
        write_zip(self.root / metadata.APK, self.apk_members)
        self.apk_hashes = metadata.hashes(io.BytesIO((self.root / metadata.APK).read_bytes()))
        tool_patch = patch.object(metadata.subprocess, 'check_output', side_effect=self.android_output)
        self.tools = tool_patch.start()
        self.addCleanup(tool_patch.stop)
        self.create_pack('2026.12.18.6', 'mushoku-chronicle.zh-cn-2026.12.18.6-1.4.3.zip')

    def android_output(self, command, **kwargs):
        return {'apksigner': self.signers, 'aapt2': self.badging}[command[0]]

    def create_pack(self, version, filename, target=None):
        self.pack_path = self.root / filename
        self.translations = {'NOTICE': b'Community attribution\n', 'rules/menu.json': b'{"start":"start"}\n'}
        self.pack = {
            'schema': 'gtp.translation-pack/v1', 'schemaVersion': 1, 'id': metadata.PACK_ID,
            'version': version, 'authors': ['GTP community'], 'license': 'CC-BY-SA-4.0',
            'target': target or {'engine': 'unity-il2cpp-tmp', 'packageName': 'jp.gree_ent.mushoku',
                                'versionName': '1.4.3', 'versionCode': 1001483,
                                'signatureSha256': ['a' * 64], 'buildId': 'test-build'},
            'files': {name: hashlib.sha256(data).hexdigest() for name, data in self.translations.items()},
        }
        self.entry = {'schema': 'gtp.community-artifact/v1', 'schemaVersion': 1, 'type': 'translation-pack',
                      **{key: deepcopy(self.pack[key]) for key in ('id', 'version', 'authors', 'license')},
                      'targets': [deepcopy(self.pack['target'])],
                      'artifact': {'url': metadata.REPOSITORY + '/releases/download/pack-mushoku-' + version
                                         + '/' + quote(filename, safe='')}}
        self.index = {'schema': 'gtp.community-index/v1', 'schemaVersion': 1, 'artifacts': [self.entry]}
        self.repack()

    def save_index(self):
        self.index_path.write_bytes(encode(self.index))

    def update_digest(self):
        data = self.pack_path.read_bytes()
        self.entry['artifact'].update(sha256=hashlib.sha256(data).hexdigest(), byteLength=len(data))
        self.save_index()

    def repack(self):
        write_zip(self.pack_path, {'pack.json': encode(self.pack), **self.translations})
        self.update_digest()

    def generate(self):
        metadata.generate(self.root, self.index_path)
        return tuple(json.loads((self.root / name).read_text(encoding='utf-8')) for name in OUTPUTS)

    def assert_rejected(self, error=ValueError):
        previous = {name: ('previous metadata: ' + name).encode() for name in OUTPUTS}
        for name, data in previous.items():
            (self.root / name).write_bytes(data)
        with self.assertRaises(error):
            metadata.generate(self.root, self.index_path)
        for name, data in previous.items():
            self.assertEqual((self.root / name).read_bytes(), data)

    def assert_pack_metadata(self, manifest, document):
        pack_asset = manifest['assets'][1]
        self.assertEqual(pack_asset['path'], self.pack_path.name)
        self.assertEqual(pack_asset['url'], self.entry['artifact']['url'])
        self.assertEqual(pack_asset['sha256'], self.entry['artifact']['sha256'])
        self.assertEqual(pack_asset['size'], self.entry['artifact']['byteLength'])
        self.assertEqual(manifest['translationPack']['version'], self.entry['version'])
        self.assertEqual(manifest['translationPack']['path'], self.pack_path.name)
        pack_package = next(item for item in document['packages'] if item['SPDXID'] == 'SPDXRef-TranslationPack')
        self.assertEqual(pack_package['versionInfo'], self.entry['version'])
        self.assertEqual(pack_package['downloadLocation'], self.entry['artifact']['url'])
        self.assertEqual(pack_package['packageFileName'], self.pack_path.name)
        self.assertIn({'algorithm': 'SHA256', 'checksumValue': self.entry['artifact']['sha256']},
                      pack_package['checksums'])
        self.assertEqual(document['name'], 'GTP Runtime 0.2.2 and translation pack ' + self.entry['version'])
        with ZipFile(self.pack_path) as archive:
            expected = {name: metadata.hashes(io.BytesIO(archive.read(name))) for name in archive.namelist()}
        files = [item for item in document['files'] if item['SPDXID'].startswith('SPDXRef-TranslationPack-File-')]
        self.assertEqual({item['fileName']: item['checksums'] for item in files},
                         {'./' + name: metadata.checksums(value) for name, value in expected.items()})
        digest = ''.join(sorted(value['sha1'] for value in expected.values()))
        self.assertEqual(pack_package['packageVerificationCode']['packageVerificationCodeValue'],
                         hashlib.sha1(digest.encode('ascii'), usedforsecurity=False).hexdigest())

    def test_six_uses_pack_release_and_preserves_runtime_identity(self):
        manifest, identity, document = self.generate()
        self.assert_pack_metadata(manifest, document)
        apk = {'path': metadata.APK, 'url': metadata.DOWNLOAD + metadata.APK, **self.apk_hashes,
               'memberCount': len(self.apk_members), 'fileMemberCount': len(self.apk_members)}
        self.assertEqual(identity, {
            'schema': 'gtp.release-identity.v2', 'applicationId': 'top.jwyihao.gtp.runtime',
            'versionName': '0.2.2', 'versionCode': 5, 'minSdkVersion': 36, 'targetSdkVersion': 36,
            'abis': ['arm64-v8a'], 'canonicalChannel': metadata.RELEASE, 'artifact': apk,
            'certificate': {'path': metadata.CERTIFICATE, 'sha256': self.fingerprint,
                            'pemSha256': hashlib.sha256((self.root / metadata.CERTIFICATE).read_bytes()).hexdigest()},
        })
        self.assertEqual(manifest['assets'][0], apk)
        self.assertEqual(manifest['source'], {'repository': metadata.REPOSITORY, 'tag': 'v0.2.2',
                                              'releaseUrl': metadata.RELEASE})
        self.assertEqual(manifest['buildInputs'], metadata.INPUTS)
        self.assertEqual(manifest['microG']['source'], metadata.MICROG)
        self.assertEqual({item['artifactPath']: item['sha256'] for item in manifest['microG']['packages']},
                         {'assets/' + name: sha for name, sha in metadata.MICROG_HASHES.items()})
        self.assertEqual({item['artifactPath']: item['sha256'] for item in manifest['payload']},
                         {name: hashlib.sha256(data).hexdigest() for name, data in self.apk_members.items()})
        app = next(item for item in document['packages'] if item['SPDXID'] == 'SPDXRef-Runtime')
        self.assertEqual(app['versionInfo'], '0.2.2')
        self.assertEqual(app['downloadLocation'], apk['url'])
        self.assertEqual(app['checksums'], metadata.checksums(apk))
        self.assertEqual(self.tools.call_args_list[0].args[0],
                         ['apksigner', 'verify', '--print-certs', self.root / metadata.APK])

    def test_future_versions_targets_and_encoded_filenames_follow_index(self):
        original_identity = self.generate()[1]
        future_target = deepcopy(self.pack['target'])
        future_target.update(versionName='2.0.0', versionCode=2000000, buildId='future-build')
        for version, filename in [('2026.12.19.7', 'renamed-pack.zip'), ('2027.02.01.42', 'future 译包.zip')]:
            with self.subTest(version=version):
                self.create_pack(version, filename, future_target)
                manifest, identity, document = self.generate()
                self.assert_pack_metadata(manifest, document)
                self.assertEqual(identity, original_identity)
                self.assertEqual(manifest['translationPack']['target']['versionCode'], 2000000)
                self.assertNotIn('2026.12.16.5', json.dumps([manifest, identity, document]))

    def test_cli_accepts_explicit_index(self):
        with patch.object(sys, 'argv', ['release_metadata.py', str(self.root), '--pack-index', str(self.index_path)]):
            metadata.main()
        manifest = json.loads((self.root / OUTPUTS[0]).read_text())
        self.assertEqual(manifest['assets'][1]['url'], self.entry['artifact']['url'])
        self.assertEqual(manifest['translationPack']['version'], '2026.12.18.6')

    def test_cli_defaults_to_repository_index_not_working_directory(self):
        _, filename = metadata.load_pack_index(metadata.PACK_INDEX)
        (self.root / filename).write_bytes(self.pack_path.read_bytes())
        with patch.object(sys, 'argv', ['release_metadata.py', str(self.root)]), redirect_stderr(io.StringIO()) as errors:
            with self.assertRaises(SystemExit) as raised:
                metadata.main()
        self.assertEqual(raised.exception.code, 1)
        self.assertIn('与正式索引不符', errors.getvalue())
        self.assertFalse(any((self.root / name).exists() for name in OUTPUTS))

    def test_missing_index_does_not_fall_back(self):
        self.index_path.unlink()
        self.assert_rejected(FileNotFoundError)
        self.tools.assert_not_called()

    def test_missing_zip_does_not_fall_back(self):
        self.pack_path.unlink()
        self.assert_rejected(FileNotFoundError)
        self.tools.assert_not_called()

    def test_index_requires_unique_official_pack_and_supported_schema(self):
        original = deepcopy(self.index)
        invalid = [[], {**original, 'schema': 'wrong'}, {**original, 'schemaVersion': 2},
                   {**original, 'artifacts': []}, {**original, 'artifacts': [self.entry, self.entry]},
                   {**original, 'artifacts': [{**self.entry, 'type': 'module'}]},
                   {**original, 'artifacts': [{**self.entry, 'id': 'other.zh-cn'}]},
                   {**original, 'artifacts': [{**self.entry, 'schema': 'wrong'}]}]
        for index in invalid:
            with self.subTest(index=index):
                self.index_path.write_bytes(encode(index))
                self.assert_rejected()
        self.tools.assert_not_called()

    def test_missing_required_index_field_is_rejected(self):
        del self.entry['artifact']['sha256']
        self.save_index()
        self.assert_rejected(KeyError)

    def test_zip_hash_and_size_must_match_index(self):
        original = deepcopy(self.entry['artifact'])
        for changed in [{'sha256': '0' * 64}, {'byteLength': original['byteLength'] + 1}]:
            with self.subTest(changed=changed):
                self.entry['artifact'] = {**original, **changed}
                self.save_index()
                self.assert_rejected()
        self.tools.assert_not_called()

    def test_index_rejects_invalid_version_hash_size_and_asset_urls(self):
        original = deepcopy(self.entry)
        invalid = [{'version': ''}, {'artifact': {**original['artifact'], 'sha256': 'not-a-digest'}},
                   {'artifact': {**original['artifact'], 'byteLength': 0}}]
        for suffix in ['../escape.zip', 'tag/..%2Fescape.zip', 'tag/..%5Cescape.zip',
                       'tag/pack.zip?download=1', 'tag/pack.zip#fragment', 'tag/', 'tag/pack.apk']:
            invalid.append({'artifact': {**original['artifact'],
                                        'url': metadata.REPOSITORY + '/releases/download/' + suffix}})
        invalid.append({'artifact': {**original['artifact'], 'url': 'https://example.org/tag/pack.zip'}})
        for changes in invalid:
            with self.subTest(changes=changes):
                self.index['artifacts'] = [{**original, **changes}]
                self.save_index()
                self.assert_rejected()
        self.tools.assert_not_called()

    def test_pack_identity_and_full_target_must_match_index(self):
        original = deepcopy(self.pack)
        invalid = [{'id': 'other.zh-cn'}, {'version': '2026.12.16.5'}, {'authors': ['other']},
                   {'license': 'MIT'}, {'schema': 'wrong'},
                   {'target': {**original['target'], 'signatureSha256': ['b' * 64]}},
                   {'target': {**original['target'], 'buildId': 'wrong-build'}},
                   {'target': {**original['target'], 'versionCode': 1}}]
        for changes in invalid:
            with self.subTest(changes=changes):
                self.pack = {**original, **changes}
                self.repack()
                self.assert_rejected()
        self.tools.assert_not_called()

    def test_member_hashes_cannot_be_replaced_by_matching_zip_hash(self):
        self.translations['NOTICE'] = b'Changed content not declared in pack.json\n'
        self.repack()
        self.assert_rejected()
        self.tools.assert_not_called()

    def test_invalid_zip_with_matching_index_is_rejected(self):
        self.pack_path.write_bytes(b'not a ZIP')
        self.update_digest()
        self.assert_rejected(BadZipFile)

    def test_missing_pack_manifest_is_rejected(self):
        write_zip(self.pack_path, self.translations)
        self.update_digest()
        self.assert_rejected(KeyError)

    def test_apk_signer_check_is_still_enforced(self):
        self.signers = 'Signer #1 certificate SHA-256 digest: ' + '0' * 64 + '\n'
        self.assert_rejected()

    def test_apk_badging_checks_are_still_enforced(self):
        original = self.badging
        for badging in [original.replace("versionName='0.2.2'", "versionName='9.9.9'"),
                        original.replace("versionCode='5'", "versionCode='6'"),
                        original.replace('top.jwyihao.gtp.runtime', 'org.example.other'),
                        original.replace("sdkVersion:'36'", "sdkVersion:'35'"),
                        original.replace("targetSdkVersion:'36'", "targetSdkVersion:'35'"),
                        original + 'application-debuggable\n']:
            with self.subTest(badging=badging):
                self.badging = badging
                self.assert_rejected()

    def test_apk_abi_check_is_still_enforced(self):
        members = {name.replace('arm64-v8a', 'x86_64'): data for name, data in self.apk_members.items()}
        write_zip(self.root / metadata.APK, members)
        self.assert_rejected()


if __name__ == '__main__':
    unittest.main()
