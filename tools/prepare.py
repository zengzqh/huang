"""Extract only this game's data, not the original launcher, dex or inject payloads."""
import argparse
import hashlib
import json
import re
import struct
from pathlib import Path
from zipfile import ZipFile

from translate import translate


def checked(data, digest, name):
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f'{name} is not the supported Chinese 1.0.0 build')
    return data


def strings(data):
    """Read the two UTF-8 pools and the default string entries of this resources.arsc.

    Both default and 'ja' in this edition are Chinese. The original Java side also
    selects the 'ja' *dialogue files*; those use GB2312, not UTF-8.
    """
    def word(at):
        return struct.unpack_from('<I', data, at)[0]

    def pool(at):
        assert word(at + 16) == 0x100  # UTF-8
        start = at + word(at + 20)
        result = []
        for index in range(word(at + 8)):
            p = start + word(at + 28 + 4 * index)
            for _ in range(2):  # skip encoded character and byte counts
                p += 2 if data[p] & 128 else 1
            result.append(data[p:data.index(0, p)].decode('utf-8'))
        return result

    values = pool(12)
    pkg = 12 + word(16)
    keys = pool(pkg + word(pkg + 276))
    at = pkg + (word(pkg) >> 16)
    while at < len(data):
        kind, header, size = struct.unpack_from('<HHI', data, at)
        if kind == 0x201 and data[at + 8] == 4 and not word(at + 28):
            for i in range(word(at + 12)):
                entry = at + word(at + 16) + word(at + header + 4 * i)
                assert data[entry + 11] == 3  # simple string reference
                yield keys[word(entry + 4)], values[word(entry + 12)]
            return
        at += size


def prepare(out, playtest=False):
    out.mkdir(parents=True, exist_ok=True)
    manifest = Path('app/AndroidManifest.xml').read_text(encoding='utf-8')
    if playtest:
        manifest = manifest.replace('    <application ',
            '    <uses-permission android:name="android.permission.INTERNET" />\n    <application ')
    (out / 'AndroidManifest.xml').write_text(manifest, encoding='utf-8')
    values = out / 'res/values'
    values.mkdir(parents=True, exist_ok=True)
    title = '黄金之剑·内测' if playtest else '黄金之剑 64位'
    (values / 'strings.xml').write_text(
        f'<resources><string name="app_name">{title}</string></resources>\n', encoding='utf-8')
    with ZipFile('lib+其他.zip') as source:
        library = checked(source.read('lib+其他/lib/armeabi/libGameNDKLIB.so'),
                          '5f5e68ff2a51ddfb4b08b47c3f15bb4bd7306f19adb35ed3ea65ddd4a428b794', 'libGameNDKLIB')
        resources = checked(source.read('lib+其他/resources.arsc'),
                            'c058f31609c4245665d1d07c7dc37732429b29a68e4fa7f2a40a5a301851c4d0', 'resources')
        icon = out / 'res/drawable-nodpi/ic_launcher.png'
        icon.parent.mkdir(parents=True, exist_ok=True)
        icon.write_bytes(source.read('lib+其他/res/drawable-xxhdpi/ic_launcher.png'))
    texts = dict(strings(resources))
    assert len(texts) == 2656 and texts['KEY_STR_0'] == '新游戏'
    if playtest:
        # The legacy top-up screen otherwise says the maximum is 1,000.
        texts['KEY_STR_2043'] = '离线内测版不支持充值。\n购买道具后会自动补充测试余额。'
    with (out / 'strings.inc').open('w', encoding='utf-8') as f:
        for key, value in sorted(texts.items()):
            f.write('{%s, %s},\n' % (json.dumps(key), json.dumps(value, ensure_ascii=False)))

    checked(Path('assets.zip').read_bytes(),
            'e314c292c35ecc6eefad74934bfd1b10e6af8b1c651f29bfbb43c6364cdb8b43', 'assets')
    with ZipFile('assets.zip') as assets:
        count = 0
        for name in assets.namelist():
            if re.fullmatch(r'assets/res/[a-zA-Z0-9_/]+\.(dat|png|mp3)', name):
                assets.extract(name, out)
                count += 1
        if count != 3181:
            raise ValueError(f'Expected 3181 game resources, got {count}')
    translate(library, out, playtest=playtest)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('--playtest', action='store_true', help='Enable the offline purchase-test wallet')
    args = parser.parse_args()
    prepare(args.output, args.playtest)
