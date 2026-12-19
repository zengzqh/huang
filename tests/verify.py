"""Check what actually ships in the signed APK, not the staging directory."""
import argparse
import io
import subprocess
from zipfile import ZIP_STORED, ZipFile

from elftools.elf.elffile import ELFFile


def verify(apk, aapt, playtest=False):
    package = 'org.aurumblade.offline' + ('.playtest' if playtest else '')
    label = '黄金之剑·内测' if playtest else '黄金之剑 64位'
    info = subprocess.check_output([aapt, 'dump', 'badging', apk], text=True)
    for expected in (f"package: name='{package}'", f"application-label:'{label}'", "targetSdkVersion:'34'",
                     "launchable-activity: name='org.aurumblade.offline.GameActivity'",
                     "native-code: 'arm64-v8a'"):
        assert expected in info, info
    assert [p for p in info.splitlines() if p.startswith('uses-permission')] == [
        "uses-permission: name='android.permission.VIBRATE'"] + (
        ["uses-permission: name='android.permission.INTERNET'"] if playtest else [])
    path = 'lib/arm64-v8a/libaurum.so'
    with ZipFile(apk) as z, ZipFile('assets.zip') as assets:
        assert z.testzip() is None
        names = z.namelist()
        assert len(names) == len(set(names))
        assert [p for p in names if p.startswith('lib/')] == [path]
        assert [p for p in names if p.endswith('.dex')] == ['classes.dex']
        dex = z.read('classes.dex')
        assert b'org/aurumblade/offline/Engine;' in dex and b'com/inject' not in dex
        assert not any(p.endswith('.inject') for p in names)
        expected = {f.filename: f.CRC for f in assets.infolist()
                    if not f.is_dir() and f.filename.startswith('assets/res/')}
        assert len(expected) == 3181
        assert {f.filename: f.CRC for f in z.infolist() if f.filename.startswith('assets/')} == expected
        assert z.getinfo('resources.arsc').compress_type == ZIP_STORED
        for track in range(32):
            assert z.getinfo(f'assets/res/sound/{track}.mp3').compress_type == ZIP_STORED
        lib = ELFFile(io.BytesIO(z.read(path)))
        assert lib.elfclass == 64 and lib['e_machine'] == 'EM_AARCH64' and lib['e_type'] == 'ET_DYN'
        for seg in lib.iter_segments(type='PT_LOAD'):
            assert seg['p_align'] >= 16384 and seg['p_flags'] & 3 != 3
        dynamic = lib.get_section_by_name('.dynamic')
        assert not list(dynamic.iter_tags('DT_TEXTREL'))
        needed = {t.needed for t in dynamic.iter_tags('DT_NEEDED')}
        assert needed <= {'libGLESv1_CM.so', 'libc.so', 'libm.so', 'libdl.so'}
        assert 'libGLESv1_CM.so' in needed
        symbols = {s.name for s in lib.get_section_by_name('.dynsym').iter_symbols()}
        for method in ('create', 'step', 'dispose'):
            assert 'Java_org_aurumblade_offline_Engine_' + method in symbols
        for method in ('character', 'coopFrame'):
            assert ('Java_org_aurumblade_offline_Engine_' + method in symbols) == playtest
        assert not symbols.intersection({'socket', 'connect', 'dlopen'})
    print('OK: API 34, ARM64 only, GLES 1.1, 3181 original game assets, expected permissions')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk')
    parser.add_argument('aapt')
    parser.add_argument('--playtest', action='store_true')
    verify(**vars(parser.parse_args()))
