#!/usr/bin/env python3
# SPDX-License-Identifier: MPL-2.0
# This Source Code Form is subject to the terms of the Mozilla Public
# License, v. 2.0. If a copy of the MPL was not distributed with this
# file, You can obtain one at https://mozilla.org/MPL/2.0/.
"""从 GTP Runtime 发布目录生成清单、签名身份及 SPDX 2.3 SBOM。需要 apksigner 和 aapt2。"""

import argparse
from datetime import datetime, timezone
import hashlib
import io
import json
from pathlib import Path
import re
import ssl
import subprocess
from urllib.parse import unquote, urlsplit
from uuid import uuid4
from zipfile import BadZipFile, ZipFile


REPOSITORY = 'https://github.com/jiwangyihao/gtp-runtime'
VERSION = '0.2.1'
TAG = f'v{VERSION}'
RELEASE = f'{REPOSITORY}/releases/tag/{TAG}'
DOWNLOAD = f'{REPOSITORY}/releases/download/{TAG}/'
APP_ID = 'top.jwyihao.gtp.runtime'
CODE = 4
SDK = 36
ABI = 'arm64-v8a'
APK = f'gtp-runtime-{VERSION}-{ABI}.apk'
CERTIFICATE = 'gtp-runtime-release-cert.pem'
# Official translation entry in packs/index.json.
PACK_ID = 'mushoku-chronicle.zh-cn'
PACK_INDEX = Path(__file__).resolve().parents[2] / 'packs' / 'index.json'
GPL = 'GPL-3.0-only'
CC = 'CC-BY-SA-4.0'
UNKNOWN = 'NOASSERTION'

# Source and build inputs, not a claim about classes retained by the optimizer.
# Pins: runtime/UPSTREAM.json, vendor/miuix/UPSTREAM.json, app/build.gradle and NOTICE.
INPUTS = {
    'Sandbox': {
        'name': 'Monster-GM/sandbox', 'homepage': 'https://github.com/Monster-GM/sandbox',
        'revision': '0a4d3d437bcac0775d416cc1c9c8ba66017bebe5',
        'tree': '923dd2175acee9642b71f335061273d22680e8a4', 'license': GPL,
    },
    'Miuix': {
        'name': 'Miuix', 'homepage': 'https://github.com/compose-miuix-ui/miuix',
        'version': '0.9.4', 'revision': '39c40f99844227b853f0049a0933b1f3ae6c00ba',
        'url': 'https://github.com/compose-miuix-ui/miuix/archive/refs/tags/v0.9.4.tar.gz',
        'sha256': '1903d3f7549a324253fea89ef9efb4ba905e41378fe267541f3ac433a847ca9d',
        'license': 'Apache-2.0',
    },
    'InstallerX': {
        'name': 'InstallerX Revived UI', 'homepage': 'https://github.com/wxxsfxyzm/InstallerX-Revived',
        'version': '26.09.8ede272', 'revision': '8ede27250d04b73631b59464724c240378406cdd',
        'license': GPL,
    },
    'ShadowHook': {
        'name': 'com.bytedance.android:shadowhook', 'version': '1.1.1',
        'homepage': 'https://github.com/bytedance/android-inline-hook', 'license': 'MIT',
    },
    'Libcxx': {
        'name': 'Android NDK libc++', 'version': '29.0.13846066',
        'homepage': 'https://developer.android.com/ndk', 'license': 'Apache-2.0 WITH LLVM-exception',
    },
    'HiddenApiBypass': {
        'name': 'org.lsposed.hiddenapibypass:hiddenapibypass', 'version': '6.1',
        'homepage': 'https://github.com/LSPosed/AndroidHiddenApiBypass', 'license': 'Apache-2.0',
    },
    'MaterialKolor': {
        'name': 'com.materialkolor:material-kolor', 'version': '5.0.1',
        'homepage': 'https://github.com/jordond/MaterialKolor', 'license': 'MIT',
    },
}

# app/build.gradle and app/src/main/assets/microg/bundle.json
MICROG = {
    'repository': 'https://github.com/microg/GmsCore.git', 'tag': 'v0.3.15.250932',
    'commit': '352f2d72fa52c6c3c4fdd79d575a071a0da72ad1', 'license': 'Apache-2.0',
}
MICROG_HASHES = {
    'microg/com.google.android.gms-250932030.apk': '52597e77fd25fdd347574d0457ed1936a4b9561cf4c8d34e7ac8dd8191dfd4b9',
    'microg/com.android.vending-84022630.apk': 'a973e0235a2829773a4faf36d235d5f703d1c04a2adff674ebaa535a2e78f937',
}
APK_LICENSES = {
    f'lib/{ABI}/libshadowhook.so': INPUTS['ShadowHook']['license'],
    f'lib/{ABI}/libshadowhook_nothing.so': INPUTS['ShadowHook']['license'],
    f'lib/{ABI}/libc++_shared.so': INPUTS['Libcxx']['license'],
    'assets/web/question/feedback.html': GPL,
    'assets/web/question/index.html': GPL,
    'assets/web/user-protocol/index.html': GPL,
    'assets/web/user-protocol/protocol.html': GPL,
    **{'assets/' + path: MICROG['license'] for path in MICROG_HASHES},
}


def verify_apk(path, fingerprint):
    output = subprocess.check_output(['apksigner', 'verify', '--print-certs', path], text=True)
    signers = re.findall(r'^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)$', output, re.M)
    if [value.lower() for value in signers] != [fingerprint]:
        raise ValueError('APK 签名与发布证书不一致')
    badging = subprocess.check_output(['aapt2', 'dump', 'badging', path], text=True)
    expected = (f"package: name='{APP_ID}' versionCode='{CODE}' versionName='{VERSION}'",
                f"targetSdkVersion:'{SDK}'")
    minimum = re.search(r"^(?:minSdkVersion|sdkVersion):'(\d+)'", badging, re.M)
    if (not minimum or int(minimum[1]) != SDK or not all(field in badging for field in expected)
            or 'application-debuggable' in badging):
        raise ValueError('APK 包名、版本、SDK 或发布类型不符')


def hashes(stream):
    sha256 = hashlib.sha256()
    sha1 = hashlib.sha1(usedforsecurity=False)  # SPDX 2.3 file verification
    size = 0
    while block := stream.read(1024 * 1024):
        size += len(block)
        sha256.update(block)
        sha1.update(block)
    return {'size': size, 'sha256': sha256.hexdigest(), 'sha1': sha1.hexdigest()}


def load_pack_index(path):
    index = json.loads(path.read_text(encoding='utf-8'))
    if (not isinstance(index, dict) or index.get('schema') != 'gtp.community-index/v1'
            or index.get('schemaVersion') != 1 or not isinstance(index.get('artifacts'), list)):
        raise ValueError('译包索引 schema 不符')
    entries = [entry for entry in index['artifacts'] if isinstance(entry, dict)
               and entry.get('type') == 'translation-pack' and entry.get('id') == PACK_ID]
    if len(entries) != 1:
        raise ValueError('正式索引必须包含唯一的 ' + PACK_ID + ' 译包')
    entry = entries[0]
    if entry.get('schema') != 'gtp.community-artifact/v1' or entry.get('schemaVersion') != 1:
        raise ValueError('译包条目 schema 不符')
    artifact = entry['artifact']
    location = urlsplit(artifact['url'])
    base = REPOSITORY + '/releases/download/'
    release = artifact['url'].removeprefix(base).split('/')
    filename = unquote(release[-1])
    if (not artifact['url'].startswith(base) or len(release) != 2 or unquote(release[0]) in ('', '.', '..')
            or location.query or location.fragment or not filename.endswith('.zip')
            or Path(filename).name != filename or '\\' in filename):
        raise ValueError('译包 URL 必须指向本仓库 Release 的 ZIP 文件')
    if (not isinstance(entry['version'], str) or not entry['version']
            or re.fullmatch(r'[0-9a-f]{64}', artifact['sha256']) is None
            or type(artifact['byteLength']) is not int or artifact['byteLength'] <= 0):
        raise ValueError('译包索引版本、SHA-256 或大小无效')
    return entry, filename


def inspect_archive(path, index, licenses, url, expected=None):
    members = {}
    with path.open('rb') as source:
        asset = {'path': path.name, 'url': url, **hashes(source)}
        if expected is not None and (asset['sha256'] != expected['sha256']
                                     or asset['size'] != expected['byteLength']):
            raise ValueError('译包 ZIP 的 SHA-256 或大小与正式索引不符')
        with ZipFile(source) as archive:
            asset['memberCount'] = len(archive.infolist())
            raw = archive.read(index)
            metadata = json.loads(raw)
            for entry in sorted(archive.infolist(), key=lambda info: info.filename):
                if entry.is_dir():
                    continue
                name = entry.filename
                if name in members or '\\' in name or any(part in ('', '.', '..') for part in name.split('/')):
                    raise ValueError(f'{path.name} 包含重复或非规范成员路径')
                with io.BytesIO(raw) if name == index else archive.open(entry) as stream:
                    members[name] = {**hashes(stream), 'license': licenses.get(name, UNKNOWN)}
    asset['fileMemberCount'] = len(members)
    return asset, members, metadata


def embedded_packages(bundle, members):
    packages = bundle['packages']
    declared = {item['asset']: item['sha256'] for item in packages}
    if bundle['source'] != MICROG or declared != MICROG_HASHES or len(packages) != len(declared):
        raise ValueError('microG 清单与固定上游不一致')
    base = MICROG['repository'].removesuffix('.git') + '/releases/download/' + MICROG['tag']
    result = []
    for item in packages:
        name = 'assets/' + item['asset']
        if members[name]['sha256'] != item['sha256']:
            raise ValueError(f'{name} 与上游 SHA-256 不一致')
        result.append({'artifactPath': name, 'url': f'{base}/{Path(name).name}', **members[name],
                       'packageName': item['packageName'], 'versionCode': item['versionCode'],
                       'versionName': item['versionName']})
    return result


def translation_identity(pack, members, entry, filename):
    target = pack['target']
    if any(pack[key] != entry[key] for key in ('id', 'version', 'authors', 'license')):
        raise ValueError('译包 ID、版本、署名或许可与正式索引不符')
    if (pack['schema'] != 'gtp.translation-pack/v1' or pack['schemaVersion'] != 1
            or pack['license'] != CC or target not in entry['targets']):
        raise ValueError('译包 schema、许可或目标游戏与正式索引不符')
    if pack['files'] != {name: entry['sha256'] for name, entry in members.items() if name != 'pack.json'}:
        raise ValueError('译包成员与 pack.json 的 SHA-256 清单不一致')
    return {'id': pack['id'], 'version': pack['version'], 'path': filename,
            'target': {key: target[key] for key in ('packageName', 'versionName', 'versionCode') if key in target},
            'communityTranslations': {'license': pack['license'], 'attribution': ', '.join(pack['authors'])}}


def checksums(entry):
    return [{'algorithm': key.upper(), 'checksumValue': entry[key]} for key in ('sha1', 'sha256') if key in entry]


def package(identifier, name, version, url, license_id):
    return {'SPDXID': identifier, 'name': name, 'versionInfo': version, 'downloadLocation': url,
            'filesAnalyzed': False, 'licenseDeclared': license_id, 'licenseConcluded': UNKNOWN,
            'copyrightText': UNKNOWN}


def relationship(subject, kind, target):
    return {'spdxElementId': subject, 'relationshipType': kind, 'relatedSpdxElement': target}


def sbom(created, apk, payload, embedded, pack, translations, translation):
    app_id = 'SPDXRef-Runtime'
    data_id = 'SPDXRef-TranslationPack'
    app = package(app_id, 'GTP Runtime', VERSION, apk['url'], GPL)
    app.update(primaryPackagePurpose='APPLICATION', licenseConcluded=GPL)
    credit = translation['communityTranslations']
    data = package(data_id, translation['id'], translation['version'], pack['url'], credit['license'])
    data.update(primaryPackagePurpose='ARCHIVE', licenseComments=(
        f"{credit['license']} applies to the community translations by {credit['attribution']}, "
        'not to the original game text or artwork. See the translation pack NOTICE.'))
    packages = [app, data]
    files = []
    relationships = []
    for parent, asset, members in ((app, apk, payload), (data, pack, translations)):
        # SPDX 2.3 §7.9: concatenate the sorted hex SHA-1 values, without separators.
        digest = ''.join(sorted(entry['sha1'] for entry in members.values()))
        code = hashlib.sha1(digest.encode('ascii'), usedforsecurity=False).hexdigest()
        parent.update(packageFileName=asset['path'], checksums=checksums(asset), filesAnalyzed=True,
                      packageVerificationCode={'packageVerificationCodeValue': code},
                      licenseInfoFromFiles=[UNKNOWN])
        for number, (name, entry) in enumerate(members.items(), 1):
            file_id = f"{parent['SPDXID']}-File-{number}"
            files.append({'SPDXID': file_id, 'fileName': './' + name, 'checksums': checksums(entry),
                          'licenseConcluded': entry['license'], 'licenseInfoInFiles': [UNKNOWN],
                          'copyrightText': UNKNOWN})
            relationships.append(relationship(parent['SPDXID'], 'CONTAINS', file_id))
    for item in embedded:
        identifier = 'SPDXRef-' + item['packageName']
        component = package(identifier, item['packageName'], item['versionName'], item['url'], item['license'])
        component.update(packageFileName=Path(item['artifactPath']).name, checksums=checksums(item),
                         copyrightText='Copyright 2013-2025 microG Project Team.')
        packages.append(component)
        relationships.append(relationship(app_id, 'CONTAINS', identifier))
    for key, source in INPUTS.items():
        identifier = 'SPDXRef-Input-' + key
        version = source.get('version') or source['revision']
        component = package(identifier, source['name'], version, source.get('url', UNKNOWN), source['license'])
        component['homepage'] = source['homepage']
        if 'revision' in source:
            component['sourceInfo'] = source['homepage'] + '/tree/' + source['revision']
        if 'sha256' in source:
            component['checksums'] = checksums(source)
        packages.append(component)
        relationships.append(relationship(identifier, 'BUILD_DEPENDENCY_OF', app_id))
    return {
        'spdxVersion': 'SPDX-2.3', 'dataLicense': 'CC0-1.0', 'SPDXID': 'SPDXRef-DOCUMENT',
        'name': f"GTP Runtime {VERSION} and translation pack {translation['version']}",
        'documentNamespace': f'{REPOSITORY}/spdx/{TAG}/{uuid4()}',
        'creationInfo': {'created': created, 'creators': [f'Tool: release_metadata.py-{VERSION}']},
        'documentDescribes': [app_id, data_id], 'packages': packages, 'files': files,
        'relationships': relationships,
    }


def generate(directory, pack_index=PACK_INDEX):
    entry, filename = load_pack_index(pack_index)
    pack, translations, metadata = inspect_archive(
        directory / filename, 'pack.json', {}, entry['artifact']['url'], entry['artifact'])
    translation = translation_identity(metadata, translations, entry, filename)
    pem = (directory / CERTIFICATE).read_bytes()
    der = ssl.PEM_cert_to_DER_cert(pem.decode('ascii'))
    fingerprint = hashlib.sha256(der).hexdigest()
    certificate = {'path': CERTIFICATE, 'url': DOWNLOAD + CERTIFICATE,
                   'size': len(pem), 'sha256': hashlib.sha256(pem).hexdigest()}
    verify_apk(directory / APK, fingerprint)
    apk, payload, bundle = inspect_archive(
        directory / APK, 'assets/microg/bundle.json', APK_LICENSES, DOWNLOAD + APK)
    abis = {name.split('/')[1] for name in payload if name.startswith('lib/') and name.endswith('.so')}
    if abis != {ABI}:
        raise ValueError('APK 原生库 ABI 不符')
    embedded = embedded_packages(bundle, payload)
    created = datetime.now(timezone.utc).strftime('%Y-%m-%dT%H:%M:%SZ')
    identity = {
        'schema': 'gtp.release-identity.v2', 'applicationId': APP_ID, 'versionName': VERSION,
        'versionCode': CODE, 'minSdkVersion': SDK, 'targetSdkVersion': SDK, 'abis': sorted(abis),
        'canonicalChannel': RELEASE, 'artifact': apk,
        'certificate': {'path': CERTIFICATE, 'sha256': fingerprint, 'pemSha256': certificate['sha256']},
    }
    manifest = {
        'schema': 'gtp.release-asset-manifest.v2', 'generatedAt': created,
        'source': {'repository': REPOSITORY, 'tag': TAG, 'releaseUrl': RELEASE},
        'assets': [apk, pack, certificate], 'runtimeLicense': GPL, 'certificateSha256': fingerprint,
        'translationPack': translation, 'buildInputs': INPUTS,
        'microG': {'source': MICROG, 'packages': embedded},
        'payload': [{'artifactPath': name, **entry} for name, entry in payload.items()],
    }
    document = sbom(created, apk, payload, embedded, pack, translations, translation)
    for name, value in [('RELEASE_ASSET_MANIFEST.json', manifest), ('RELEASE_IDENTITY.json', identity),
                        ('RELEASE_SBOM.spdx.json', document)]:
        with (directory / name).open('w', encoding='utf-8', newline='\n') as output:
            json.dump(value, output, ensure_ascii=False, indent=2)
            output.write('\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', type=Path, help='包含正式 APK、译包 ZIP 和公开证书 PEM 的目录')
    parser.add_argument('--pack-index', type=Path, default=PACK_INDEX,
                        help='受信社区索引，默认使用源码仓 packs/index.json；版本、文件名、URL 和摘要均取自该索引')
    args = parser.parse_args()
    try:
        generate(args.directory, args.pack_index)
    except (OSError, ValueError, KeyError, BadZipFile, subprocess.CalledProcessError) as error:
        parser.exit(1, f'{error}\n')


if __name__ == '__main__':
    main()
