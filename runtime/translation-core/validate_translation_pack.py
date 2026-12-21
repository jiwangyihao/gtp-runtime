#!/usr/bin/env python3
"""校验纯数据翻译包：路径、预算、摘要、身份、规则和图片清单。"""
import argparse
from collections import Counter
from decimal import Decimal, InvalidOperation
import hashlib
import io
import ipaddress
import json
from pathlib import Path, PurePosixPath
import re
import stat
import struct
import unicodedata
from urllib.parse import unquote
import zipfile
import zlib

MAX_PACK = 256 * 1024 * 1024
MAX_JSON = 16 * 1024 * 1024
MAX_PNG = 8 * 1024 * 1024
JAVA_TRIM = ''.join(map(chr, range(33)))
URI_UNRESERVED = frozenset("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-!.~*'()")
SHA256 = re.compile(r'[0-9a-f]{64}')
PACKAGE = re.compile(r'[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)+')
LANGUAGE = re.compile(
    r'[a-z]{2,8}(?:-[a-z]{3}){0,3}'
    r'(?:-[a-z]{4})?(?:-(?:[a-z]{2}|[0-9]{3}))?'
    r'(?:-(?:[a-z0-9]{5,8}|[0-9][a-z0-9]{3}))*'
    r'(?:-[a-wy-z](?:-[a-z0-9]{2,8})+)*(?:-x(?:-[a-z0-9]{1,8})+)?')
GRANDFATHERED = set(('en-gb-oed i-ami i-bnn i-default i-enochian i-hak i-klingon i-lux i-mingo '
                     'i-navajo i-pwn i-tao i-tay i-tsu sgn-be-fr sgn-be-nl sgn-ch-de art-lojban '
                     'cel-gaulish no-bok no-nyn zh-guoyu zh-hakka zh-min zh-min-nan zh-xiang').split())
SLOT = re.compile(r'\{([A-Za-z_][A-Za-z0-9_]*)\}')
RULE_FIELDS = {'schemaVersion', 'id', 'displayName', 'revision', 'license', 'authors', 'homepage',
               'description', 'target', 'languages', 'matchSemantics', 'rules', 'nonstoryRules',
               'contextRules', 'templates', 'textAssets', 'terms', 'webRules',
               'textAssetVersionCode', 'sourceApkSha256'}


def valid_language(value):
    """与宿主 Locale.Builder 一致：识别 grandfathered；重复 variant/extension 不另行拒绝。"""
    if not isinstance(value, str) or not value.isascii():
        return False
    value = value.lower()
    return bool(value in GRANDFATHERED or re.fullmatch(r'x(?:-[a-z0-9]{1,8})+', value)
                or LANGUAGE.fullmatch(value))


def require(condition, message):
    if not condition:
        raise ValueError(message)


def obj(value, label):
    require(isinstance(value, dict), label + ' 必须是对象')
    return value


def array(value, label):
    require(isinstance(value, list), label + ' 必须是数组')
    return value


def text(value, label, empty=False):
    require(isinstance(value, str) and (empty or bool(value.strip(JAVA_TRIM))), label + ' 必须是字符串')
    require(not any(0xd800 <= ord(c) <= 0xdfff for c in value), label + ' 含孤立代理项')
    return value


def integer(value, label, minimum=1, maximum=2147483647):
    require(type(value) is int and minimum <= value <= maximum, label + ' 整数无效')
    return value


def bounded_text(value, label, maximum, empty=False):
    value = text(value, label, empty=empty)
    require(len(value.encode('utf-16-le')) // 2 <= maximum, label + ' UTF-16 长度超限')
    return value


def strings(value, label, nonempty=False):
    rows = array(value, label)
    require(not nonempty or rows, label + ' 不能为空')
    seen = set()
    for row in rows:
        text(row, label + '[]')
        require(row not in seen, label + ' 包含重复值')
        seen.add(row)
    return rows


def iso_control(char):
    return ord(char) < 32 or 127 <= ord(char) <= 159


def java_whitespace(char):
    return (char in '\t\n\v\f\r\x1c\x1d\x1e\x1f'
            or (unicodedata.category(char) in ('Zs', 'Zl', 'Zp') and char not in '\xa0\u2007\u202f'))


def digest(value, label):
    require(isinstance(value, str) and SHA256.fullmatch(value) is not None, label + ' SHA-256 无效')
    return value


def fields(value, allowed, label):
    obj(value, label)
    require(not set(value) - set(allowed), label + ' 含未知字段: ' + ', '.join(sorted(set(value) - set(allowed))))


def member_path(value):
    text(value, '成员路径')
    require(not value.startswith('/') and '\\' not in value and ':' not in value
            and not any(iso_control(c) for c in value)
            and all(part not in ('', '.', '..') for part in value.split('/')), '不安全成员路径: ' + value)
    return value


def json_bytes(data, label):
    require(len(data) <= MAX_JSON, label + ' 超过 JSON 16 MiB 上限')

    def unique(pairs):
        result = {}
        for key, value in pairs:
            text(key, label + ' JSON key', empty=True)
            require(key not in result, label + ' JSON 重复键: ' + key)
            result[key] = value
        return result

    def number(token):
        require(len(token) <= 64, label + ' JSON 数字长度超限')
        if not any(c in token for c in '.eE'):
            value = int(token)
            require(-(1 << 63) <= value < (1 << 63), label + ' JSON 整数超出 signed long')
            return value
        parts = re.split('[eE]', token)
        exponent = int(parts[1]) if len(parts) == 2 else 0
        scale = (len(parts[0].split('.')[1]) if '.' in parts[0] else 0) - exponent
        require(-(1 << 31) <= exponent < (1 << 31) and -(1 << 31) <= scale < (1 << 31),
                label + ' JSON 小数指数或 scale 超出 BigDecimal')
        return Decimal(token)

    try:
        document = json.loads(data.decode('utf-8'), object_pairs_hook=unique,
                              parse_int=number, parse_float=number,
                              parse_constant=lambda value: (_ for _ in ()).throw(ValueError('非法 JSON 常量: ' + value)))
    except (UnicodeError, json.JSONDecodeError, InvalidOperation, RecursionError) as error:
        raise ValueError(label + ' 非法 UTF-8 JSON 或嵌套过深') from error
    obj(document, label)
    pending = [(document, 0)]
    while pending:
        value, depth = pending.pop()
        require(depth <= 128, label + ' JSON 嵌套超过 128 层')
        if isinstance(value, str):
            text(value, label + ' JSON string', empty=True)
        elif isinstance(value, dict):
            pending.extend((child, depth + 1) for child in value.values())
        elif isinstance(value, list):
            pending.extend((child, depth + 1) for child in value)
    return document


def uri_component(value, reserved, label):
    """java.net.URI 的可见 Unicode、ASCII 组件字符与百分号转义规则。"""
    require(re.search(r'%(?![0-9A-Fa-f]{2})', value) is None, label + ' 非法百分号编码')
    unescaped = re.sub(r'%[0-9A-Fa-f]{2}', '', value)
    allowed = URI_UNRESERVED | set(reserved)
    require(all(c in allowed if ord(c) < 128 else
                not iso_control(c) and unicodedata.category(c) not in ('Zs', 'Zl', 'Zp')
                for c in unescaped), label + ' URI 包含非法字符')


def ipv4(value):
    parts = value.split('.')
    return (len(parts) == 4 and all(re.fullmatch(r'[0-9]+', part)
            and len(part.lstrip('0')) <= 3 and int(part.lstrip('0') or '0') <= 255 for part in parts))


def https(value, label, origin=False, source_url=False):
    text(value, label)
    if source_url:
        value = value.strip(JAVA_TRIM)
    match = re.fullmatch(r'([A-Za-z][A-Za-z0-9+.-]*)://([^/?#]*)([^?#]*)(?:\?([^#]*))?(?:#(.*))?', value, re.DOTALL)
    require(match is not None, label + ' 必须是完整 HTTPS URL')
    scheme, authority, path, query, fragment = match.groups()
    require((scheme.lower() if source_url else scheme) == 'https' and fragment is None,
            label + ' scheme 或 fragment 无效')
    if not source_url:
        require('*' not in value and '\\' not in value and '%' not in authority and '@' not in authority,
                label + ' URL 不允许凭据、通配符或转义 authority')
    require(authority.count('@') <= 1, label + ' authority 无效')
    if '@' in authority:
        userinfo, authority = authority.split('@')
        uri_component(userinfo, ';:&=+$,', label)
    if authority.startswith('['):
        closing = authority.find(']')
        require(closing > 1, label + ' IPv6 host 无效')
        address, remainder = authority[1:closing], authority[closing + 1:]
        require(not remainder or remainder.startswith(':'), label + ' 端口无效')
        host, separator, scope = address.partition('%')
        require(not separator or re.fullmatch(r'[A-Za-z0-9_.]+', scope), label + ' IPv6 scope 无效')
        # java.net.URI 的 IPv4 尾段允许前导零；ipaddress 使用标准化的十进制尾段。
        if '.' in host:
            head, _, tail = host.rpartition(':')
            require(ipv4(tail), label + ' IPv4 尾段无效')
            host = head + ':' + '.'.join(str(int(part.lstrip('0') or '0')) for part in tail.split('.'))
        try:
            ipaddress.IPv6Address(host)
        except ValueError as error:
            raise ValueError(label + ' IPv6 host 无效') from error
        port_text = remainder[1:] if remainder else ''
    else:
        host, separator, port_text = authority.partition(':')
        require(bool(host), label + ' host 为空')
        if not ipv4(host):
            labels = host[:-1].split('.') if host.endswith('.') else host.split('.')
            require(all(re.fullmatch(r'[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?', part) for part in labels)
                    and (len(labels) == 1 or re.match('[A-Za-z]', labels[-1])), label + ' host 无效')
    if port_text:
        normalized = port_text.lstrip('0') or '0'
        require(re.fullmatch(r'[0-9]+', port_text) and len(normalized) <= 10, label + ' 端口无效')
        port = int(normalized)
        require(port <= 2147483647 and (source_url or 1 <= port <= 65535), label + ' 端口无效')
    uri_component(path, ':@&=+$,;/', label + ' path')
    if query is not None:
        uri_component(query, ';/?:@&=+$,[]', label + ' query')
    require(not origin or (not path and query is None), label + ' 必须是 origin，不含路径或查询')


def png_size(data, label):
    require(len(data) <= MAX_PNG, label + ' 超过 PNG 8 MiB 上限')
    require(data.startswith(b'\x89PNG\r\n\x1a\n'), label + ' 不是 PNG')
    offset, size, idat, ended = 8, None, False, False
    while offset + 12 <= len(data):
        count = struct.unpack_from('>I', data, offset)[0]
        kind = data[offset+4:offset+8]
        end = offset + 12 + count
        require(end <= len(data), label + ' PNG 块越界')
        payload = data[offset+8:end-4]
        require(zlib.crc32(data[offset+4:end-4]) & 0xffffffff == struct.unpack_from('>I', data, end-4)[0],
                label + ' PNG CRC 不符')
        if size is None:
            require(kind == b'IHDR' and count == 13, label + ' 缺少 IHDR')
            width, height, depth, color, compression, filtering, interlace = struct.unpack('>IIBBBBB', payload)
            require(0 < width <= 2147483647 and 0 < height <= 2147483647
                    and compression == filtering == 0 and interlace in (0, 1)
                    and color in (0, 2, 3, 4, 6)
                    and depth in ({0: (1, 2, 4, 8, 16), 2: (8, 16), 3: (1, 2, 4, 8), 4: (8, 16), 6: (8, 16)}[color]),
                    label + ' IHDR 无效')
            size = (width, height)
        else:
            require(kind != b'IHDR', label + ' 重复 IHDR')
        idat |= kind == b'IDAT'
        if kind == b'IEND':
            require(count == 0 and end == len(data), label + ' IEND/尾随数据无效')
            ended = True
            break
        offset = end
    require(size is not None and idat and ended, label + ' PNG 不完整')
    return size


def applicability(value, required=False):
    for key in ('versionCode', 'sourceApkSha256'):
        if required or key in value:
            (integer if key == 'versionCode' else digest)(value.get(key), key)


def validate_rules(rules, pack):
    fields(rules, RULE_FIELDS, '规则文件')
    require(type(rules.get('schemaVersion')) is int and rules['schemaVersion'] == 1
            and rules.get('matchSemantics') == 'utf16-exact', '规则版本或匹配语义无效')
    for key in ('id', 'displayName', 'license'):
        text(rules.get(key), key)
    integer(rules.get('revision'), 'revision')
    if 'description' in rules:
        text(rules['description'], 'description', empty=True)
    if 'authors' in rules:
        strings(rules['authors'], 'authors')
    if 'homepage' in rules:
        https(rules['homepage'], 'homepage', source_url=True)
    fields(rules.get('target'), {'packageName'}, '规则 target')
    require(obj(rules.get('target'), '规则 target').get('packageName') == pack['target']['packageName'], '规则目标不一致')
    require(rules.get('languages') == pack['languages'], '规则语言不一致')
    if 'textAssetVersionCode' in rules:
        integer(rules['textAssetVersionCode'], 'textAssetVersionCode')
    if 'sourceApkSha256' in rules:
        digest(rules['sourceApkSha256'], 'sourceApkSha256')
    array(rules.get('rules'), 'rules')
    ids = set()
    for section in ('rules', 'nonstoryRules', 'webRules', 'contextRules', 'templates', 'textAssets', 'terms'):
        keys = {'source', 'target'}
        if section != 'terms':
            keys.add('id')
        keys |= {'rules': {'match', 'priority'}, 'nonstoryRules': {'match', 'priority'},
                 'webRules': {'match', 'priority'}, 'contextRules': {'ancestor'}, 'templates': {'scope', 'priority'},
                 'textAssets': {'address', 'sourceSha256', 'cellFallback'}, 'terms': {'tier', 'whole'}}[section]
        rows = array(rules.get(section, []), section)
        if section in ('contextRules', 'terms'):
            require(len(rows) <= (512 if section == 'contextRules' else 50000), section + ' 数量超限')
        for row in rows:
            fields(row, keys, section)
            source, target = text(row.get('source'), section + '.source'), text(row.get('target'), section + '.target')
            if section != 'terms':
                identity = text(row.get('id'), section + '.id')
                require(identity not in ids, '重复规则 ID: ' + identity)
                ids.add(identity)
            if section in ('rules', 'nonstoryRules', 'webRules'):
                require(row.get('match', 'exact') == 'exact', '只支持 exact 规则')
                integer(row.get('priority', 0), 'priority', -2147483648)
            elif section == 'contextRules':
                bounded_text(identity, 'contextRules.id', 95)
                bounded_text(source, 'contextRules.source', 8192)
                bounded_text(target, 'contextRules.target', 8192)
                ancestor = row.get('ancestor')
                fields(ancestor, {'assembly', 'namespace', 'class'}, 'ancestor')
                for key in ('assembly', 'namespace', 'class'):
                    value = bounded_text(ancestor.get(key), 'ancestor.' + key, 256, empty=key == 'namespace')
                    require((key == 'namespace' and value == '') or re.fullmatch(r'[A-Za-z0-9_.+-]+', value),
                            '组件选择器无效')
            elif section == 'templates':
                require(row.get('scope', 'web') == 'web', 'templates 仅支持 web')
                integer(row.get('priority', 0), '模板 priority', -2147483648)
                before, after = SLOT.findall(source), SLOT.findall(target)
                require(before and len(before) == len(set(before)) and Counter(before) == Counter(after), '模板数字槽不一致或重复')
                require(not any(c in SLOT.sub('', source) + SLOT.sub('', target) for c in '{}'), '模板槽语法无效')
            elif section == 'textAssets':
                text(row.get('address'), 'textAssets.address')
                require(digest(row.get('sourceSha256'), 'textAssets.sourceSha256') == hashlib.sha256(source.encode('utf-8')).hexdigest(), '资源表原文摘要不符')
                require(type(row.get('cellFallback')) is bool, 'cellFallback 必须是布尔值')
                before, after = source.splitlines(), target.splitlines()
                require(len(before) == len(after) and all(len(a.split('\t')) == len(b.split('\t')) for a, b in zip(before, after)), '资源表行列结构不一致')
            elif section == 'terms':
                bounded_text(source, 'terms.source', 256)
                bounded_text(target, 'terms.target', 256)
                require(type(row.get('tier')) is int and 1 <= row['tier'] <= 9, '术语 tier 无效')
                if 'whole' in row:
                    require(type(row['whole']) is bool, '术语 whole 必须是布尔值')


BUILTIN_TYPE_REFS = frozenset({
    'System.Boolean', 'System.Byte', 'System.Int32', 'System.UInt32',
    'System.Int64', 'System.UInt64', 'System.IntPtr', 'System.String', 'System.Object'
})
REJECTED_CORLIB_VALUE_CLASSES = frozenset({
    'Void', 'Boolean', 'Byte', 'SByte', 'Char', 'Int16', 'UInt16', 'Int32', 'UInt32',
    'Int64', 'UInt64', 'IntPtr', 'UIntPtr', 'Single', 'Double', 'Decimal'
})
ENGINE_IDENT = re.compile(r'[A-Za-z0-9_.+-]+')
HOOK_ID = re.compile(r'[\x21-\x7e]{1,95}')


def validate_engine_ident(value, label, allow_empty=False):
    value = bounded_text(value, label, 256, empty=allow_empty)
    require((allow_empty and value == '') or ENGINE_IDENT.fullmatch(value) is not None,
            label + ' 标识符无效')
    return value


def validate_hook_id(row, label, seen):
    value = text(row.get('id'), label + '.id')
    require(HOOK_ID.fullmatch(value) is not None, label + '.id 须为 1..95 字节非空白 ASCII')
    require(value not in seen, label + '.id 重复: ' + value)
    seen.add(value)
    return value


def validate_type_ref(value, label, allow_void=False):
    if isinstance(value, str):
        text(value, label)
        require((allow_void and value == 'System.Void') or value in BUILTIN_TYPE_REFS,
                label + ' 不支持的内置 TypeRef: ' + value)
        return
    ref = obj(value, label)
    fields(ref, {'assembly', 'namespace', 'class', 'array'}, label)
    assembly = validate_engine_ident(ref.get('assembly'), label + '.assembly')
    ns = validate_engine_ident(ref.get('namespace'), label + '.namespace', allow_empty=True)
    cls = validate_engine_ident(ref.get('class'), label + '.class')
    is_array = False
    if 'array' in ref:
        require(type(ref['array']) is bool, label + '.array 必须是布尔值')
        is_array = ref['array']
    require(not (not is_array and assembly == 'mscorlib.dll' and ns == 'System'
                 and cls in REJECTED_CORLIB_VALUE_CLASSES),
            label + ' 非数组基元/值类型不支持对象形式 TypeRef')


def template_literal(value):
    value = bounded_text(value, '模板 literal', 256, empty=True)
    require(len(value) > 0, '模板 literal 不能为空')
    return value


def validate_template_parts(parts, captures, limit, definitions=False):
    parts = array(parts, '模板片段')
    require(1 <= len(parts) <= 16, '模板片段数量必须在 1..16')
    seen, maximum = set(), 0
    for i, part in enumerate(parts):
        obj(part, '模板片段')
        if 'literal' in part:
            fields(part, {'literal'}, '模板 literal')
            literal = template_literal(part['literal'])
            maximum += len(literal.encode('utf-16-le')) // 2
        else:
            fields(part, {'capture', 'charset', 'minUnits', 'maxUnits'} if definitions else {'capture'},
                   '模板 capture')
            name = validate_capture_name(part.get('capture'))
            require(name not in seen, '模板输入或 lookup 重复 capture')
            seen.add(name)
            if definitions:
                require(len(captures) < 8, '模板 capture 超过上限 8')
                captures[name] = part
            require(name in captures, '模板引用未知 capture')
            spec = captures[name]
            charset = spec.get('charset')
            require(charset in ('utf16', 'asciiDigits'), '模板 charset 无效')
            minimum = integer(spec.get('minUnits'), '模板 minUnits', 1, 8192)
            maximum_units = integer(spec.get('maxUnits'), '模板 maxUnits', minimum, 8192)
            maximum += maximum_units
            if minimum != maximum_units and i + 1 < len(parts):
                following = obj(parts[i + 1], '模板后继片段')
                require('literal' in following, '变长 capture 后必须是 literal 或输入结尾')
                literal = template_literal(following['literal'])
                require(charset != 'asciiDigits' or not ('0' <= literal[0] <= '9'),
                        '数字 capture 后的 literal 不能以数字开头')
        require(maximum <= limit, '模板输入或 lookup 最大长度超过上限')


def validate_capture_name(value):
    value = bounded_text(value, '模板 capture', 32)
    require(re.fullmatch(r'[A-Za-z][A-Za-z0-9_]{0,31}', value) is not None, '模板 capture 名称无效')
    return value


def validate_segmented_template(row):
    fields(row, {'id', 'kind', 'maxInputUnits', 'maxOutputUnits', 'input', 'output'}, '模板')
    input_limit = integer(row.get('maxInputUnits'), '模板 maxInputUnits', 1, 8192)
    integer(row.get('maxOutputUnits'), '模板 maxOutputUnits', 1, 8192)
    captures = {}
    validate_template_parts(row.get('input'), captures, input_limit, definitions=True)
    output = array(row.get('output'), '模板 output')
    require(1 <= len(output) <= 16, '模板 output 数量必须在 1..16')
    for part in output:
        obj(part, '模板 output 片段')
        if 'lookup' in part:
            fields(part, {'lookup', 'reserveKey'}, '模板 lookup')
            reserve = part.get('reserveKey', False)
            require(type(reserve) is bool, '模板 reserveKey 必须是布尔值')
            validate_template_parts(part['lookup'], captures, 256)
            require(not reserve or any('literal' in item for item in part['lookup']),
                    '预留拼接键必须含 literal 锚点')
        elif 'literal' in part:
            fields(part, {'literal'}, '模板 literal')
            template_literal(part['literal'])
        else:
            fields(part, {'capture'}, '模板 capture')
            require(validate_capture_name(part.get('capture')) in captures, '模板 output 引用未知 capture')


def validate_engine_hooks(engine_hooks):
    fields(engine_hooks, {'tableHooks', 'imageOwners', 'textComposers'}, 'engineHooks')
    if 'tableHooks' in engine_hooks:
        hooks = array(engine_hooks['tableHooks'], 'engineHooks.tableHooks')
        require(len(hooks) <= 8, 'engineHooks.tableHooks 数量超过上限 8')
        seen = set()
        for row in hooks:
            fields(row, {'id', 'assembly', 'namespace', 'class', 'method',
                         'static', 'returnType', 'paramTypes'}, 'engineHooks.tableHooks[]')
            validate_hook_id(row, 'engineHooks.tableHooks', seen)
            validate_engine_ident(row.get('assembly'), 'tableHooks.assembly')
            validate_engine_ident(row.get('namespace'), 'tableHooks.namespace', allow_empty=True)
            validate_engine_ident(row.get('class'), 'tableHooks.class')
            validate_engine_ident(row.get('method'), 'tableHooks.method')
            require(type(row.get('static')) is bool, 'tableHooks.static 必须是布尔值')
            is_static = row['static']
            require(row.get('returnType') == 'System.String',
                    'tableHooks.returnType 必须为 System.String')
            params = array(row.get('paramTypes'), 'tableHooks.paramTypes')
            max_params = 6 if is_static else 5
            require(len(params) <= max_params, f'tableHooks.paramTypes 超过上限 {max_params}')
            for p in params:
                validate_type_ref(p, 'tableHooks.paramTypes[]', allow_void=False)
    if 'imageOwners' in engine_hooks:
        owners = array(engine_hooks['imageOwners'], 'engineHooks.imageOwners')
        require(len(owners) <= 4, 'engineHooks.imageOwners 数量超过上限 4')
        seen = set()
        total_methods = 0
        for owner in owners:
            fields(owner, {'id', 'assembly', 'namespace', 'class',
                           'addressSource', 'imagesSource', 'loadMethods', 'unloadMethods'},
                   'engineHooks.imageOwners[]')
            validate_hook_id(owner, 'engineHooks.imageOwners', seen)
            validate_engine_ident(owner.get('assembly'), 'imageOwners.assembly')
            validate_engine_ident(owner.get('namespace'), 'imageOwners.namespace', allow_empty=True)
            validate_engine_ident(owner.get('class'), 'imageOwners.class')
            addr = obj(owner.get('addressSource'), 'imageOwners.addressSource')
            addr_kind = text(addr.get('kind'), 'addressSource.kind')
            if addr_kind == 'method':
                fields(addr, {'kind', 'name', 'returnType'}, 'addressSource')
                validate_engine_ident(addr.get('name'), 'addressSource.name')
                require(addr.get('returnType') == 'System.String',
                        'addressSource.returnType 必须为 System.String')
            elif addr_kind == 'field':
                fields(addr, {'kind', 'name', 'type'}, 'addressSource')
                validate_engine_ident(addr.get('name'), 'addressSource.name')
                require(addr.get('type') == 'System.String',
                        'addressSource.type 必须为 System.String')
            else:
                raise ValueError('addressSource.kind 必须为 method 或 field')
            imgs = obj(owner.get('imagesSource'), 'imageOwners.imagesSource')
            imgs_kind = text(imgs.get('kind'), 'imagesSource.kind')
            if imgs_kind == 'field':
                fields(imgs, {'kind', 'name', 'type'}, 'imagesSource')
                validate_engine_ident(imgs.get('name'), 'imagesSource.name')
                img_type = obj(imgs.get('type'), 'imagesSource.type')
            elif imgs_kind == 'method':
                fields(imgs, {'kind', 'name', 'returnType'}, 'imagesSource')
                validate_engine_ident(imgs.get('name'), 'imagesSource.name')
                img_type = obj(imgs.get('returnType'), 'imagesSource.returnType')
            else:
                raise ValueError('imagesSource.kind 必须为 field 或 method')
            validate_type_ref(img_type, 'imagesSource.type', allow_void=False)
            require(img_type.get('assembly') == 'UnityEngine.UI.dll'
                    and img_type.get('namespace') == 'UnityEngine.UI'
                    and img_type.get('class') == 'Image',
                    'imagesSource 类型必须为 UnityEngine.UI.Image 或 Image[]')
            loads = array(owner.get('loadMethods'), 'imageOwners.loadMethods')
            require(1 <= len(loads) <= 8, 'imageOwners.loadMethods 数量必须在 1..8')
            unloads = array(owner.get('unloadMethods', []), 'imageOwners.unloadMethods')
            require(len(unloads) <= 8, 'imageOwners.unloadMethods 数量超过上限 8')
            for group_name, group in (('loadMethods', loads), ('unloadMethods', unloads)):
                for m in group:
                    fields(m, {'name', 'returnType', 'paramTypes'}, group_name)
                    validate_engine_ident(m.get('name'), group_name + '.name')
                    validate_type_ref(m.get('returnType'), group_name + '.returnType',
                                      allow_void=True)
                    params = array(m.get('paramTypes'), group_name + '.paramTypes')
                    require(len(params) <= 5, group_name + '.paramTypes 超过上限 5')
                    for p in params:
                        validate_type_ref(p, group_name + '.paramTypes[]', allow_void=False)
            total_methods += len(loads) + len(unloads)
            require(total_methods <= 16, 'engineHooks.imageOwners 方法总数超过上限 16')
    if 'textComposers' in engine_hooks:
        composers = array(engine_hooks['textComposers'], 'engineHooks.textComposers')
        require(len(composers) <= 16, 'engineHooks.textComposers 数量超过上限 16')
        seen = set()
        for row in composers:
            obj(row, 'engineHooks.textComposers[]')
            validate_hook_id(row, 'engineHooks.textComposers', seen)
            kind = text(row.get('kind'), 'textComposers.kind')
            if kind == 'markerDigitsSuffix':
                fields(row, {'id', 'kind', 'marker'}, 'textComposers[]')
                bounded_text(row.get('marker'), 'textComposers.marker', 256)
            elif kind == 'segmentedTemplate':
                validate_segmented_template(row)
            elif kind == 'multilineLinePrefix':
                fields(row, {'id', 'kind', 'prefixes'}, 'textComposers[]')
                prefixes = array(row.get('prefixes'), 'textComposers.prefixes')
                require(1 <= len(prefixes) <= 16, 'textComposers.prefixes 数量必须在 1..16')
                seen_pref = set()
                for item in prefixes:
                    require(isinstance(item, str) and len(item) > 0, 'textComposers.prefixes[] 不能为空')
                    bounded_text(item, 'textComposers.prefixes[]', 256, empty=True)
                    require('\r' not in item and '\n' not in item and item not in seen_pref,
                            'textComposers.prefixes 包含换行或重复前缀')
                    seen_pref.add(item)
            else:
                raise ValueError('不支持的 textComposers.kind: ' + kind)


def validate_contents(members):
    require('pack.json' in members, '缺少 pack.json')
    require(sum(map(len, members.values())) <= MAX_PACK, '解压后整包超过 256 MiB')
    documents, pngs = {}, {}
    for name, data in members.items():
        member_path(name)
        require(not any(str(parent) in members for parent in PurePosixPath(name).parents),
                '包成员同时被用作目录: ' + name)
        if name.endswith('.json'):
            documents[name] = json_bytes(data, name)
        elif name.endswith('.png'):
            pngs[name] = png_size(data, name)
        else:
            require(PurePosixPath(name).name in ('NOTICE', 'LICENSE', 'NOTICE.txt', 'LICENSE.txt', 'NOTICE.md', 'LICENSE.md'),
                    '包内不允许可执行代码或未知成员类型: ' + name)
            require(len(data) <= MAX_JSON, '文本成员过大: ' + name)
            try:
                data.decode('utf-8')
            except UnicodeError as error:
                raise ValueError('文本成员不是 UTF-8: ' + name) from error
            require(b'\x00' not in data and not data.startswith(b'#!'), '许可文本含可执行或二进制数据: ' + name)
    pack = obj(documents['pack.json'], 'pack.json')
    fields(pack, {'schema', 'schemaVersion', 'id', 'version', 'displayName', 'description', 'license', 'authors',
                  'homepage', 'target', 'languages', 'rules', 'unityImages', 'webImages', 'web', 'modules',
                  'engineHooks', 'files'}, 'pack.json')
    require(pack.get('schema') == 'gtp.translation-pack/v1' and type(pack.get('schemaVersion')) is int
            and pack['schemaVersion'] == 1, '不支持的翻译包 schema')
    for key in ('id', 'version', 'displayName', 'license'):
        text(pack.get(key), key)
    for key in ('description', 'homepage'):
        if key in pack:
            text(pack[key], key, empty=True)
    if pack.get('homepage'):
        https(pack['homepage'], 'homepage')
    strings(pack.get('authors'), 'authors', nonempty=True)
    target = obj(pack.get('target'), 'target')
    fields(target, {'packageName', 'signatureSha256', 'engine', 'versionCode', 'versionName', 'buildId'}, 'target')
    require(PACKAGE.fullmatch(text(target.get('packageName'), 'packageName')) is not None, '包名无效')
    require(target.get('engine') == 'unity-il2cpp-tmp', '核心不支持该引擎')
    signers = strings(target.get('signatureSha256'), 'signatureSha256', nonempty=True)
    for signer in signers:
        digest(signer, 'target.signatureSha256')
    if 'versionCode' in target:
        integer(target['versionCode'], 'target.versionCode')
    for key in ('versionName', 'buildId'):
        if key in target:
            text(target[key], 'target.' + key)
    languages = obj(pack.get('languages'), 'languages')
    fields(languages, {'source', 'target'}, 'languages')
    for key in ('source', 'target'):
        require(valid_language(text(languages.get(key), 'languages.' + key)), '语言标签无效')
    files = obj(pack.get('files'), 'files')
    require(set(files) == set(members) - {'pack.json'}, 'files 必须精确覆盖除 pack.json 外的全部成员')
    for name, sha in files.items():
        member_path(name)
        require(hashlib.sha256(members[name]).hexdigest() == digest(sha, name), '成员摘要不符: ' + name)
    rule_paths = array(pack.get('rules'), 'rules')
    require(bool(rule_paths), 'rules 不能为空')
    require(all(isinstance(path, str) for path in rule_paths) and len(rule_paths) == len(set(rule_paths)), '规则路径重复或无效')
    referenced = set(rule_paths)
    for name in rule_paths:
        member_path(name)
        require(name in files and name in documents, '规则路径不是已列出的 JSON')
        validate_rules(documents[name], pack)
    web = pack.get('web', {})
    fields(web, {'origins'}, 'web')
    origins = array(web.get('origins') if 'web' in pack else [], 'web.origins')
    origin_keys = set()
    for entry in origins:
        fields(entry, {'origin', 'pathPrefix'}, 'web.origins[]')
        https(entry.get('origin'), 'web.origin', origin=True)
        prefix = text(entry.get('pathPrefix'), 'pathPrefix')
        uri_component(prefix, ':@&=+$,;/', 'pathPrefix')
        decoded = unquote(prefix)
        require(prefix.startswith('/') and not prefix.startswith('//') and not any(c in decoded for c in '*\\?#')
                and not any(part in ('.', '..') for part in decoded.split('/'))
                and not any(java_whitespace(c) or iso_control(c) for c in decoded), '网页路径前缀无效')
        key = (entry['origin'], prefix)
        require(key not in origin_keys, '重复网页 origin/路径')
        origin_keys.add(key)
    modules = array(pack.get('modules', []), 'modules')
    module_keys = set()
    for module in modules:
        fields(module, {'package', 'provides'}, 'module')
        package = text(module.get('package'), 'module.package')
        require(PACKAGE.fullmatch(package) is not None and package not in module_keys, '模块包名重复或无效')
        module_keys.add(package)
        strings(module.get('provides'), 'module.provides')
    if 'engineHooks' in pack:
        validate_engine_hooks(obj(pack['engineHooks'], 'engineHooks'))
    def image_asset(manifest, row, expected_size):
        asset = member_path(row.get('asset'))
        resolved = str(PurePosixPath(manifest).parent / asset)
        require(resolved in files and resolved in pngs, '图片路径未指向包内 PNG: ' + resolved)
        require(digest(row.get('sha256'), 'image.sha256') == files[resolved], '图片摘要不符: ' + resolved)
        require(pngs[resolved] == expected_size, '图片尺寸不符: ' + resolved)
        return resolved
    for section, schema in (('unityImages', 'gtp.unity-image-overlays/v3'), ('webImages', 'gtp.web-image-assets/v1')):
        if section not in pack:
            continue
        name = member_path(pack[section])
        require(name not in referenced, '重复数据清单引用')
        referenced.add(name)
        require(name in files and name in documents, '图片清单不存在')
        manifest = obj(documents[name], name)
        fields(manifest, {'schema', 'packageName', 'versionCode', 'sourceApkSha256', 'images'}, name)
        require(manifest.get('schema') == schema, '图片清单 schema 无效')
        if section == 'unityImages' or 'packageName' in manifest:
            require(manifest.get('packageName') == target['packageName'], '图片清单目标不一致')
        applicability(manifest, required=True)
        selectors, image_ids, regions_count = set(), set(), 0
        images = array(manifest.get('images'), name + '.images')
        if section == 'webImages':
            require(len(images) <= 128, '网页图片数量超限')
            web_bytes = 0
        else:
            require(len(images) <= 256, 'Unity 图片数量超限')
        for image in images:
            if section == 'webImages':
                fields(image, {'imgUrl', 'width', 'height', 'asset', 'sha256', 'byteLength', 'sourceSha256'}, 'web image')
                https(image.get('imgUrl'), 'imgUrl')
                key = image['imgUrl']
                width = integer(image.get('width'), 'width', 1, 8192)
                height = integer(image.get('height'), 'height', 1, 8192)
                require(width * height <= 8_388_608, '网页图片像素数超限')
                asset = image_asset(name, image, (width, height))
                digest(image.get('sourceSha256'), 'sourceSha256')
                length = integer(image.get('byteLength'), 'byteLength', 24, MAX_PNG)
                require(length == len(members[asset]), '网页图片字节数不符')
                # WebImageAssets.definitions 按 URL 计费，即使多个 URL 共用同一 PNG。
                web_bytes += length
                require(web_bytes <= 16 * 1024 * 1024, '网页图片总大小超限')
                require(bool(origins), '网页图片必须声明 web.origins')
            else:
                fields(image, {'id', 'selector', 'mode', 'sourceWidth', 'sourceHeight', 'regions'}, 'Unity image')
                image_id = text(image.get('id'), 'image.id')
                require(image_id not in image_ids, '重复 Unity 图片 ID')
                image_ids.add(image_id)
                require(image.get('mode') in ('replace', 'overlay'), '图片 mode 无效')
                width, height = integer(image.get('sourceWidth'), 'sourceWidth'), integer(image.get('sourceHeight'), 'sourceHeight')
                require(max(width, height) <= 8192, 'Unity 原图尺寸超限')
                selector = obj(image.get('selector'), 'selector')
                require(selector.get('kind') in ('sprite', 'resource'), '未知图片 selector')
                keys = ('name', 'texture') if selector['kind'] == 'sprite' else ('address',)
                fields(selector, {'kind', *keys}, 'selector')
                for field in keys:
                    value = bounded_text(selector.get(field), 'selector.' + field, 512)
                    require(not any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in value), '图片选择器包含控制字符')
                key = (selector['kind'], *(selector[field] for field in keys), width, height)
                regions = array(image.get('regions'), 'regions')
                regions_count += len(regions)
                require(regions_count <= 2048, 'Unity 图片区域总数超限')
                if image['mode'] == 'replace':
                    require(len(regions) == 1, '整图替换必须只有一个区域')
                for region in regions:
                    fields(region, {'box', 'asset', 'sha256'}, 'region')
                    box = array(region.get('box'), 'box')
                    require(len(box) == 4 and all(type(v) is int for v in box), 'box 必须包含四个整数')
                    x, y, w, h = box
                    require(min(x, y) >= 0 and min(w, h) > 0 and x + w <= width and y + h <= height, '图片区域越界')
                    require(w * h <= 8388608, 'Unity 单区域像素数超限')
                    if image['mode'] == 'replace':
                        require(box == [0, 0, width, height], '整图替换区域必须覆盖原图')
                    image_asset(name, region, (w, h))
            require(key not in selectors, '重复图片 selector/URL')
            selectors.add(key)
    return pack


def validate_archive_layout(data, entries):
    """只接受连续的已列成员；不让 ZipFile 容忍前缀、隐藏本地成员或矛盾的头。"""
    def number(offset, size):
        require(0 <= offset <= len(data) - size, 'ZIP 字段越界')
        return int.from_bytes(data[offset:offset + size], 'little')

    def zip64_fields(extra, requested):
        position = 0
        while position + 4 <= len(extra):
            kind, length = struct.unpack_from('<HH', extra, position)
            end = position + 4 + length
            require(end <= len(extra), 'ZIP64 扩展字段越界')
            if kind == 1:
                require(length >= 8 * len(requested), 'ZIP64 扩展字段不完整')
                return dict(zip(requested, struct.unpack_from('<' + 'Q' * len(requested), extra, position + 4)))
            position = end
        raise ValueError('缺少 ZIP64 扩展字段')

    end = None
    for position in range(len(data) - 22, max(-1, len(data) - 65558), -1):
        if data[position:position + 4] == b'PK\x05\x06' and position + 22 + number(position + 20, 2) == len(data):
            end = position
            break
    require(end is not None, 'ZIP 目录尾无效')
    require(number(end + 4, 2) == number(end + 6, 2) == 0
            and number(end + 8, 2) == number(end + 10, 2), '不支持多卷 ZIP')
    count, size, offset = number(end + 10, 2), number(end + 12, 4), number(end + 16, 4)
    directory_end = end
    if count == 65535 or size == 0xffffffff or offset == 0xffffffff:
        locator = end - 20
        require(number(locator, 4) == 0x07064b50 and number(locator + 4, 4) == 0
                and number(locator + 16, 4) == 1, 'ZIP64 定位器无效')
        record = number(locator + 8, 8)
        length = number(record + 4, 8)
        require(number(record, 4) == 0x06064b50 and length >= 44 and record + 12 + length == locator
                and number(record + 16, 4) == number(record + 20, 4) == 0
                and number(record + 24, 8) == number(record + 32, 8), 'ZIP64 目录尾无效')
        count, size, offset = number(record + 32, 8), number(record + 40, 8), number(record + 48, 8)
        directory_end = record
    require(count == len(entries) and offset + size == directory_end, 'ZIP 目录范围无效')
    position, ranges = offset, []
    for entry in entries:
        require(position + 46 <= directory_end and number(position, 4) == 0x02014b50, 'ZIP 中央目录头无效')
        flags, method = number(position + 8, 2), number(position + 10, 2)
        name_size, extra_size, comment_size = (number(position + field, 2) for field in (28, 30, 32))
        require(not flags & (1 | 64 | 8192) and method in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED)
                and number(position + 34, 2) == 0 and not number(position + 38, 4) & 16,
                'ZIP 成员加密、分卷、压缩方式或目录属性无效')
        next_position = position + 46 + name_size + extra_size + comment_size
        require(next_position <= directory_end, 'ZIP 中央目录成员越界')
        encoded_name = data[position + 46:position + 46 + name_size]
        require(encoded_name.decode('utf-8' if flags & 2048 else 'cp437') == entry.orig_filename,
                'ZIP 中央目录名称不一致')
        local = number(position + 42, 4)
        if local == 0xffffffff:
            requested = [key for field, key in ((24, 'expanded'), (20, 'compressed'), (42, 'offset'))
                         if number(position + field, 4) == 0xffffffff]
            extra = data[position + 46 + name_size:position + 46 + name_size + extra_size]
            local = zip64_fields(extra, requested)['offset']
        require(local == entry.header_offset and local + 30 <= offset, 'ZIP 本地偏移无效')
        require(number(local, 4) == 0x04034b50 and number(local + 6, 2) == flags
                and number(local + 8, 2) == method and number(local + 26, 2) == name_size
                and data[local + 30:local + 30 + name_size] == encoded_name, 'ZIP 本地头与中央目录不一致')
        local_extra_size = number(local + 28, 2)
        payload_end = local + 30 + name_size + local_extra_size + entry.compress_size
        require(payload_end <= offset, 'ZIP 本地成员越界')
        compressed, expanded = number(local + 18, 4), number(local + 22, 4)
        is_zip64 = compressed == 0xffffffff or expanded == 0xffffffff
        if not flags & 8:
            if is_zip64:
                requested = [key for value, key in ((expanded, 'expanded'), (compressed, 'compressed'))
                             if value == 0xffffffff]
                extra = data[local + 30 + name_size:local + 30 + name_size + local_extra_size]
                resolved = zip64_fields(extra, requested)
                compressed, expanded = resolved.get('compressed', compressed), resolved.get('expanded', expanded)
            require(number(local + 14, 4) == entry.CRC and compressed == entry.compress_size
                    and expanded == entry.file_size, 'ZIP 本地长度或 CRC 不一致')
        else:
            descriptor = payload_end
            crc = number(descriptor, 4)
            descriptor += 4
            if crc == 0x08074b50 and number(descriptor, 4) == entry.CRC:
                crc = number(descriptor, 4)
                descriptor += 4
            require(crc == entry.CRC, 'ZIP 数据描述符 CRC 不一致')
            size_bytes = 8 if is_zip64 else 4
            require(number(descriptor, size_bytes) == entry.compress_size
                    and number(descriptor + size_bytes, size_bytes) == entry.file_size,
                    'ZIP 数据描述符长度不一致')
            payload_end = descriptor + size_bytes * 2
            require(payload_end <= offset, 'ZIP 数据描述符越界')
        ranges.append((local, payload_end))
        position = next_position
    require(position == directory_end, 'ZIP 中央目录含额外区段')
    next_local = 0
    for start, end in sorted(ranges):
        require(start == next_local, 'ZIP 包含未列出的本地区段或重叠成员')
        next_local = end
    require(next_local == offset, 'ZIP 包含未列出的本地成员')


def validate_pack(path, expected_sha256=None, expected_id=None, expected_version=None):
    path = Path(path)
    require(path.stat().st_size <= MAX_PACK, 'ZIP 超过 256 MiB')
    archive = path.read_bytes()
    if expected_sha256 is not None:
        require(hashlib.sha256(archive).hexdigest() == digest(expected_sha256, 'ZIP'), '整包摘要不符')
    with zipfile.ZipFile(io.BytesIO(archive)) as zipped:
        validate_archive_layout(archive, zipped.infolist())
        members, total = {}, 0
        for info in zipped.infolist():
            name = member_path(info.filename)
            require(name == info.orig_filename and name not in members, '重复或截断的 ZIP 成员: ' + name)
            mode = info.external_attr >> 16
            require(not info.is_dir() and stat.S_IFMT(mode) in (0, stat.S_IFREG)
                    and not mode & 0o111 and not info.flag_bits & 1, 'ZIP 成员不是普通数据文件: ' + name)
            total += info.file_size
            limit = MAX_PNG if name.endswith('.png') else MAX_JSON
            require(info.file_size <= limit and total <= MAX_PACK, 'ZIP 解压预算超限')
            with zipped.open(info) as stream:
                data = stream.read(limit + 1)
            require(len(data) == info.file_size and len(data) <= limit, 'ZIP 成员长度无效')
            members[name] = data
    pack = validate_contents(members)
    if expected_id is not None:
        require(pack['id'] == expected_id, '来源索引 id 不一致')
    if expected_version is not None:
        require(pack['version'] == expected_version, '来源索引 version 不一致')
    return {'id': pack['id'], 'version': pack['version'], 'sha256': hashlib.sha256(archive).hexdigest(),
            'byteLength': len(archive), 'members': len(members)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('zip', type=Path)
    parser.add_argument('--sha256')
    parser.add_argument('--id')
    parser.add_argument('--version')
    args = parser.parse_args()
    try:
        print(json.dumps(validate_pack(args.zip, args.sha256, args.id, args.version), ensure_ascii=False))
    except (ValueError, OSError, zipfile.BadZipFile, RuntimeError) as error:
        parser.exit(1, str(error) + '\n')


if __name__ == '__main__':
    main()
