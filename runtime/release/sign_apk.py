#!/usr/bin/env python3
"""通过仓库外固定配置签名；绝不生成密钥或打印口令。"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import ssl
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
CERTIFICATE = Path(__file__).with_name('gtp-runtime-release-cert.pem')
DEFAULT_CONFIG = Path.home() / '.gtp-runtime-release' / 'signing.json'


def invoke(arguments: list[str]) -> str:
    result = subprocess.run(arguments, capture_output=True, text=True, encoding='utf-8',
                            errors='replace', timeout=120)
    if result.returncode:
        raise RuntimeError(result.stderr.strip() or result.stdout.strip())
    return result.stdout


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def load_config(path: Path) -> dict:
    config = json.loads(path.read_text(encoding='utf-8'))
    if config.get('schema') != 'gtp.signing-config.v1':
        raise ValueError('不支持的签名配置 schema')
    for key in ('keystore', 'passwordFile', 'alias', 'certificateSha256',
                'javaHome', 'sdkRoot', 'buildToolsVersion'):
        if not isinstance(config.get(key), str) or not config[key]:
            raise ValueError(f'缺少签名配置项：{key}')
    for key in ('keystore', 'passwordFile'):
        location = Path(config[key]).expanduser().resolve()
        if not location.is_file():
            raise FileNotFoundError(f'签名材料不存在：{key}')
        if location.is_relative_to(ROOT.parent):
            raise ValueError('私钥与口令必须位于仓库之外')
        config[key] = str(location)
    if config['keystore'] == config['passwordFile']:
        raise ValueError('私钥与口令必须分文件保存')
    return config


def tools(config: dict) -> tuple[Path, Path, Path]:
    suffix = '.exe' if os.name == 'nt' else ''
    java = Path(config['javaHome']) / 'bin' / ('java' + suffix)
    keytool = java.with_name('keytool' + suffix)
    apksigner = Path(config['sdkRoot']) / 'build-tools' / config['buildToolsVersion'] / 'lib' / 'apksigner.jar'
    for tool in (java, keytool, apksigner):
        if not tool.is_file():
            raise FileNotFoundError(f'缺少签名工具：{tool}')
    return java, keytool, apksigner


def check_identity(config: dict, keytool: Path) -> str:
    pem = invoke([str(keytool), '-exportcert', '-rfc', '-keystore', config['keystore'],
                  '-storetype', 'PKCS12', '-storepass:file', config['passwordFile'],
                  '-alias', config['alias']])
    match = re.search(r'-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----', pem, re.S)
    if not match:
        raise ValueError('无法从指定 alias 导出证书')
    actual = hashlib.sha256(ssl.PEM_cert_to_DER_cert(match.group())).hexdigest()
    pinned = hashlib.sha256(ssl.PEM_cert_to_DER_cert(CERTIFICATE.read_text(encoding='ascii'))).hexdigest()
    if actual != config['certificateSha256'].lower() or actual != pinned:
        raise ValueError('签名身份不匹配：私钥、配置与仓库公开证书必须三方一致')
    return actual


def verify_apk(java: Path, signer: Path, apk: Path, expected: str) -> str:
    output = invoke([str(java), '-jar', str(signer), 'verify', '--verbose', '--print-certs', str(apk)])
    certificates = re.findall(r'Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)', output)
    if certificates != [expected]:
        raise ValueError('APK 签名证书或签名者数量不匹配')
    return output


def verify_payload(unsigned: Path, signed: Path) -> int:
    with zipfile.ZipFile(unsigned) as source, zipfile.ZipFile(signed) as target:
        names = source.namelist()
        if len(names) != len(set(names)) or names != target.namelist():
            raise ValueError('签名前后 ZIP 成员不一致或包含重名成员')
        for name in names:
            with source.open(name) as before, target.open(name) as after:
                while True:
                    left, right = before.read(1024 * 1024), after.read(1024 * 1024)
                    if left != right:
                        raise ValueError(f'签名改变了 ZIP 成员：{name}')
                    if not left:
                        break
        return len(names)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('operation', choices=('check', 'sign', 'verify'))
    parser.add_argument('--config', type=Path, default=Path(os.environ.get('GTP_SIGNING_CONFIG', str(DEFAULT_CONFIG))))
    parser.add_argument('--sdk-root', type=Path, help='使用指定 Android SDK，构建工具版本仍由签名配置锁定')
    parser.add_argument('--input', type=Path)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    try:
        config = load_config(args.config)
        if args.sdk_root is not None:
            config['sdkRoot'] = str(args.sdk_root.resolve())
        java, keytool, signer = tools(config)
        fingerprint = check_identity(config, keytool)
        if args.operation == 'check':
            print(json.dumps({'status': 'passed', 'certificateSha256': fingerprint,
                              'config': str(args.config), 'privateKeyInRepository': False}, ensure_ascii=False))
            return 0
        if args.input is None or not args.input.is_file():
            raise ValueError('必须指定存在的 --input APK')
        if args.operation == 'verify':
            print(verify_apk(java, signer, args.input, fingerprint))
            return 0
        if args.output is None or args.output.resolve() == args.input.resolve():
            raise ValueError('签名必须指定不同于输入的 --output 路径')
        args.output.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix='gtp-sign-', dir=args.output.parent) as temp:
            candidate = Path(temp) / 'signed.apk'
            invoke([str(java), '-jar', str(signer), 'sign', '--ks', config['keystore'],
                    '--ks-type', 'PKCS12', '--ks-key-alias', config['alias'],
                    '--ks-pass', 'file:' + config['passwordFile'],
                    '--v1-signing-enabled', 'false', '--v2-signing-enabled', 'false',
                    '--v3-signing-enabled', 'true', '--v4-signing-enabled', 'false',
                    '--out', str(candidate), str(args.input)])
            verification = verify_apk(java, signer, candidate, fingerprint)
            members = verify_payload(args.input, candidate)
            sha256 = file_sha256(candidate)
            size = candidate.stat().st_size
            os.replace(candidate, args.output)
        print(verification)
        print(json.dumps({'status': 'passed', 'path': str(args.output), 'sha256': sha256,
                          'bytes': size, 'memberCount': members, 'samePayloadAsUnsigned': True,
                          'certificateSha256': fingerprint}, ensure_ascii=False))
        return 0
    except (OSError, ValueError, RuntimeError, subprocess.TimeoutExpired, zipfile.BadZipFile) as error:
        parser.exit(1, f'签名失败：{error}\n')


if __name__ == '__main__':
    raise SystemExit(main())
