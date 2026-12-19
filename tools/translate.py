"""Ahead-of-time translation of the supplied Aurum Blade ARMv5TE binary to C.

This is intentionally *not* a general ELF loader. All game functions have
symbols, all are Thumb-1, and the only computed jumps outside of JNI are GCC
relative switch tables. Generate static calls/gotos for them. No executable
ARM32 code, run-time instruction decoding, or dynamic code loading is needed.
"""
import io
import re
import struct
from collections import defaultdict

from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB
from elftools.elf.elffile import ELFFile


# Reimplement the former Java / Android boundary. Leave the original game
# loop, logic, file formats, touch processing and GL renderer in the call graph.
PLATFORM = {
    'clearLocalBitmap', 'getLocalizedString', 'getUTFSTR', 'getLanguageCode',
    'getDeviceID', 'getPlatformVersion', 'getPhoneModel2', 'getPhoneNumber2',
    'getCountryCode', 'callSystemPopup', 'callWebBrowser', 'callWebView',
    'requestPurchase', 'checkNetworkStatus', 'NET_TCPConnect', 'NET_ReadData2',
    'NET_WriteData2', 'NET_CloseSocket',
}
ROOTS = {
    'construct': '_GLOBAL__I_GameBase.cpp', 'screen': 'initScreenSize',
    'init': 'ndkOpenGLInit', 'draw': 'ndkOpenGLDraw',
    'down': 'pressTouchEvent', 'up': 'releaseTouchEvent', 'move': 'dragTouchEvent',
}
COND = {
    'eq': 's->nz == 0', 'ne': 's->nz != 0',
    'hs': 's->carry', 'lo': '!s->carry',
    'mi': '(i32)s->nz < 0', 'pl': '(i32)s->nz >= 0',
    'hi': 's->carry && s->nz', 'ls': '!s->carry || !s->nz',
    'ge': '(s->nz >> 31) == s->overflow', 'lt': '(s->nz >> 31) != s->overflow',
    'gt': 's->nz && (s->nz >> 31) == s->overflow',
    'le': '!s->nz || (s->nz >> 31) != s->overflow',
}
ALIASES = {'sb': 9, 'sl': 10, 'fp': 11, 'ip': 12, 'sp': 13, 'lr': 14}


def operand(text):
    if text.startswith('#'):
        return text[1:] + 'u'
    if text == 'pc':
        return text
    index = ALIASES[text] if text in ALIASES else int(text[1:])
    return f'r[{index}]'


def word(data, addr):
    return struct.unpack_from('<I', data, addr)[0]


def decode(elf, data):
    """Use the linker mapping symbols to distinguish instructions from literals."""
    text = elf.get_section_by_name('.text')
    start = text['sh_addr']
    symbols = list(elf.get_section_by_name('.symtab').iter_symbols())
    end = next(sym['st_value'] for sym in symbols if sym.name == '__aeabi_idiv')
    names = {}
    modes = {end: '$a'}
    for sym in symbols:
        addr = sym['st_value']
        if sym.name in ('$d', '$t', '$a') and start <= addr < end:
            modes[addr] = sym.name
        if not addr or sym['st_info']['type'] != 'STT_FUNC':
            continue
        name = sym.name.split('Java_com_oddyarts_AurumBladeNative_Natives_')[-1]
        # Prefer EABI aliases for the shared arithmetic entry points.
        if (addr & ~1) not in names or name.startswith('__aeabi_'):
            names[addr & ~1] = name
    dynsym = elf.get_section_by_name('.dynsym')
    plt = elf.get_section_by_name('.plt')['sh_addr'] + 20
    for i, rel in enumerate(elf.get_section_by_name('.rel.plt').iter_relocations()):
        names[plt + 12 * i] = dynsym.get_symbol(rel['r_info_sym']).name

    blocks = defaultdict(list)
    dis = Cs(CS_ARCH_ARM, CS_MODE_THUMB)
    positions = sorted(modes)
    for pos, stop in zip(positions, positions[1:]):
        if modes[pos] == '$d':
            continue
        assert modes[pos] == '$t'
        cursor = pos
        for a, size, op, args in dis.disasm_lite(data[pos:stop], pos):
            assert cursor == a
            cursor += size
            if a in names:
                fn = a
            ops = args.replace('!', '').translate(str.maketrans('', '', '[]{}')).split(', ')
            if op == 'ldr' and ops[1] == 'pc':
                loc = ((a + 4) & ~3) + int(ops[2][1:], 0)
                op, ops = 'literal', [ops[0], f'#{word(data, loc):#x}']
            blocks[fn].append((a, op, ops))
        if cursor != stop:
            raise ValueError(f'Undecoded code at {cursor:#x}')
    return blocks, names


def jump_targets(elf, data, blocks):
    """Resolve GCC PIC tables: address = GOT + literal; target = address + table[i]."""
    got = elf.get_section_by_name('.got')['sh_addr']
    ro = elf.get_section_by_name('.rodata')
    start, end = ro['sh_addr'], ro['sh_addr'] + ro['sh_size']
    mask = 0xffffffff
    targets = defaultdict(set)
    for fn, block in blocks.items():
        pcs = {a for a, _, _ in block}
        jumps = sum(op == 'mov' and args[0] == 'pc' for _, op, args in block)
        if not jumps:
            continue
        tables = set()
        for _, op, ops in block:
            if op == 'literal':
                base = (got + int(ops[1][1:], 0)) & mask
                if start <= base < end and not base % 4 and (base + word(data, base)) & mask in pcs:
                    tables.add(base)
        if len(tables) != jumps:
            raise ValueError(f'Unresolved switch in {fn:#x}')
        for base in tables:
            for slot in range(base, end, 4):
                dest = (base + word(data, slot)) & mask
                if dest not in pcs or (slot != base and slot in tables):
                    break
                targets[fn].add(dest)
    return targets


def emit_op(addr, op, args):
    """All values and effective addresses wrap at 32 bits, including on LP64."""
    reg = list(map(operand, args))
    dst = reg[0]
    if op in ('push', 'pop', 'ldm', 'stm'):
        base = 'r[13]' if op in ('push', 'pop') else reg.pop(0)
        size = 4 * len(reg)
        lines = [f'{base} -= {size};'] if op == 'push' else []
        for i, target in enumerate(reg):
            p = f'{base} + {4 * i}'
            if op in ('push', 'stm'):
                lines.append(f'put32(s, {p}, {target});')
            elif target != 'pc':
                lines.append(f'{target} = get32(s, {p});')
        if op != 'push':
            lines.append(f'{base} += {size};')
        if 'pc' in reg:
            assert op == 'pop'
            lines.append('return;')
        return ' '.join(lines)
    if op.startswith(('ldr', 'str')):
        width = {'b': 8, 'h': 16, 'sb': 8, 'sh': 16, '': 32}[op[3:]]
        p = ' + '.join(reg[1:])
        if op.startswith('str'):
            return f'put{width}(s, {p}, {dst});'
        cast = f'(int{width}_t)' if op[3:].startswith('s') else ''
        return f'{dst} = {cast}get{width}(s, {p});'
    if dst == 'pc':
        assert op == 'mov'
        return f'jump = {reg[1]}; goto dispatch;'
    x, y = reg[-2:]
    if y == 'pc':
        assert op == 'add'
        y = f'{addr + 4:#x}u'
    if op in ('literal', 'mov'):
        expr = y
    elif op in ('movs', 'mvns'):
        expr = 's->nz = ' + ('~' if op == 'mvns' else '') + y
    elif op in ('add', 'sub'):
        expr = f'{x} {"+" if op == "add" else "-"} {y}'
    elif op in ('adds', 'adcs', 'subs', 'sbcs', 'rsbs', 'cmp', 'cmn'):
        if op == 'rsbs':
            x, y = y, x
        sub = op in ('subs', 'sbcs', 'rsbs', 'cmp')
        carry = 's->carry' if op in ('sbcs', 'adcs') else str(int(sub))
        expr = f'adc(s, {x}, {"~" if sub else ""}{y}, {carry})'
        if op in ('cmp', 'cmn'):
            return expr + ';'
    elif op in ('ands', 'eors', 'orrs', 'muls', 'tst'):
        sign = {'ands': '&', 'eors': '^', 'orrs': '|', 'muls': '*', 'tst': '&'}[op]
        expr = f's->nz = {x} {sign} {y}'
        if op == 'tst':
            return expr + ';'
    elif op in ('lsls', 'lsrs', 'asrs'):
        expr = f'{op[:3]}(s, {x}, {y})'
    else:
        raise ValueError(f'Cannot translate {addr:#x}: {op} {args}')
    if expr == dst:
        return ''
    return f'{dst} = {expr};'


def playtest_call(caller, callee, call):
    """Instrument title, field ticks and committed local transactions."""
    if caller in ('gameTitleTouch', 'gameTitleKey') and callee == 'setGameStatusGameMenu':
        return call + ' s->coop.menu = 1;'
    if caller == 'updateGamePlaying' and callee == 'updateOurLeader':
        return call + ' playtest_party_tick(s);'
    if caller == 'updateGamePlaying' and callee == 'setNewUnitAndItem':
        return call + ' playtest_starter(s);'

    # Stackable goods and single items return 0 on delivery. Equipment uses
    # a separate transfer routine with a boolean success result. Sales also
    # call resetMyMoney, so hooking that helper would refill on sale/rollback.
    if caller in ('handleShopPopup', 'buyMultiItemPopupKey', 'buyMultiItemPopupTouch'):
        if callee == 'putItemToInven':
            return call + ' if (r[0] == 0) playtest_refill(s);'
        if callee == 'moveItemShopToInven':
            return call + ' if (r[0]) playtest_refill(s);'

    # These Gem purchases debit and autosave in the same frame. Refill
    # between the debit and the save, not at the end of the frame.
    if (caller, callee) in {
        ('cashItemPayquestionPopupIphoneTouch', 'saveData'),  # goods and slot upgrades
        ('handleItemInvenPopup', 'shareSaveData'),            # bag shortcut
        ('gamePlayingPaint', 'saveGemData'),                  # revive and entry
    }:
        return 'playtest_refill(s); ' + call
    return call


def generate(fn, block, names, tables, queue, hooks, playtest):
    pcs = {a for a, _, _ in block}
    labels = set(tables)
    statements = []
    for a, op, args in block:
        if op == 'bx':
            assert args == ['lr']
            code = 'return;'
        elif op.startswith('b'):
            if not args[0].startswith('#'):
                raise ValueError(f'Unexpected indirect call at {a:#x}')
            dest = int(args[0][1:], 0)
            if op in ('bl', 'blx') and dest in names:
                name = names[dest]
                if op == 'blx' or name.startswith('JNI_') or name in PLATFORM:
                    hooks.add(name)
                    code = f'service(s, SYS_{name});'
                else:
                    queue.add(dest)
                    code = f'g_{dest:x}(s);'
                    if playtest:
                        code = playtest_call(names[fn], name, code)
            else:
                # In large functions the compiler also emits BL for long local branches.
                assert dest in pcs and op != 'blx'
                labels.add(dest)
                guard = '' if op in ('b', 'bl') else f'if ({COND[op[1:]]}) '
                code = f'{guard}goto L{dest:x};'
        else:
            code = emit_op(a, op, args)
        statements.append((a, code))

    lines = [f'\n/* {names[fn]} */', f'static NOINLINE void g_{fn:x}(State *s) {{',
             '    u32 *r = s->r;', f'    TRACE(s, {fn:#x});']
    if tables:
        lines.append('    u32 jump;')
    for a, code in statements:
        if a in labels:
            lines.append(f'L{a:x}:;')
        if code:
            lines.append('    ' + code)
    if tables:
        lines.extend(['    return;', 'dispatch:', '    switch (jump) {'])
        lines.extend(f'    case {pc:#x}: goto L{pc:x};' for pc in sorted(tables))
        lines.extend(['    default: fail(s, "invalid switch", jump);', '    }'])
    lines.append('}\n')
    return '\n'.join(lines)


def initial_data(elf, out):
    # Using offsets in a private arena makes the RELATIVE relocations identities.
    # Only copy game constants and initialized data (not .text, PLT, ELF or JNI).
    start = elf.get_section_by_name('.rodata')['sh_addr']
    end = elf.get_section_by_name('.bss')['sh_addr']
    blob = bytearray(end - start)
    for name in ('.rodata', '.got', '.data.rel.ro', '.data'):
        section = elf.get_section_by_name(name)
        at = section['sh_addr'] - start
        blob[at:at + section['sh_size']] = section.data()
    # No PLT entries are used. Clear the old loader's reserved slots.
    got = elf.get_section_by_name('.got')['sh_addr'] - start
    plt_end = elf.get_section_by_name('.rel.plt').num_relocations() * 4 + 12
    blob[got:got + plt_end] = bytes(plt_end)
    for rel in elf.get_section_by_name('.rel.dyn').iter_relocations():
        if rel['r_info_type'] == 23 or rel['r_offset'] < start:
            continue
        name = elf.get_section_by_name('.dynsym').get_symbol(rel['r_info_sym']).name
        assert name == '__stack_chk_guard'
        struct.pack_into('<I', blob, rel['r_offset'] - start, 0x1000)
    with (out / 'data.inc').open('w') as f:
        for i in range(0, len(blob), 32):
            f.write(''.join(f'{v},' for v in blob[i:i+32]) + '\n')
    return start


def adjust_layout(block, replacements):
    pending = dict(replacements)
    for pc, op, args in block:
        if pc in pending:
            old, new = pending.pop(pc)
            assert op in ('movs', 'subs', 'adds') and int(args[-1][1:], 0) == old
            args[-1] = f'#{new}'
    assert not pending


def translate(data, out, playtest=False):
    elf = ELFFile(io.BytesIO(data))
    blocks, names = decode(elf, data)
    targets = jump_targets(elf, data, blocks)
    by_name = {name: addr for addr, name in names.items()}
    # open_4.png in the Chinese edition has one 158 x 24 caption, not two
    # 12-pixel rows. Draw the full caption above the copyright line.
    adjust_layout(blocks[by_name['drawGameTitle']], {
        0x39620: (52, 62), 0x39622: (157, 158), 0x39624: (12, 24),
    })
    if playtest:
        # Widen both shop headers to the left for seven digits. The button
        # remains exactly where the original touch handler expects it.
        for name, offsets in (
            ('drawCashShop', (0x2d828, 0x2d846, 0x2d878, 0x2d88a)),
            ('drawGemShop', (0x2b92e, 0x2b952, 0x2b984, 0x2b992)),
        ):
            center, width, text, button = offsets
            adjust_layout(blocks[by_name[name]], {
                center: (80, 64), width: (200, 232), text: (90, 110), button: (90, 106),
            })
    roots = {label: by_name[name] for label, name in ROOTS.items()}
    queue = set(roots.values())
    functions, hooks = {}, set()
    while queue:
        fn = queue.pop()
        if fn not in functions:
            functions[fn] = generate(fn, blocks[fn], names, targets[fn], queue, hooks, playtest)
    start = initial_data(elf, out)
    with (out / 'game.h').open('w') as h:
        h.write('#pragma once\n#include "machine.h"\n')
        h.write(f'#define DATA_START {start:#x}u\n')
        for sym in elf.get_section_by_name('.symtab').iter_symbols():
            if sym.name in ('m_aszLocalizedStr', 'nLocalizedStringIndex', 'myMoney', 'myGEM',
                            'mainItemInven', 'equipItemInven', 'currentMainInvenSize',
                            'stuffItemInven', 'currentStuffInvenSize', 'ITEM_USE_EFFECT_DATA',
                            'unitIndex', 'unitIndexCount', 'currentFieldMap', 'fieldMap',
                            'currentSavePos', 'heroID', 'g_nCameraX', 'g_nCameraY',
                            'heroStr', 'heroDex', 'heroInt', 'heroVit'):
                h.write(f'#define ADDR_{sym.name} {sym["st_value"]:#x}u\n')
        h.write('enum Service {\n')
        for name in sorted(hooks):
            assert re.fullmatch(r'\w+', name)
            h.write(f'    SYS_{name},\n')
        h.write('};\nvoid service(State *, enum Service);\n')
        for label in roots:
            h.write(f'void game_{label}(State *);\n')
    with (out / 'game.c').open('w') as f:
        f.write('#include "game.h"\n')
        if playtest:
            f.write('#include "playtest.h"\n')
        for fn in sorted(functions):
            f.write(f'static void g_{fn:x}(State *);\n')
        for fn in sorted(functions):
            f.write(functions[fn])
        for label, fn in roots.items():
            f.write(f'void game_{label}(State *s) {{ g_{fn:x}(s); }}\n')
        if playtest:
            # Mirror the normalHitUnit defeat path for a shared kill. All
            # parameters are local, including the unit and quest event id.
            for name in ('isBoss', 'getRewardFromTarget', 'putEvent', 'setUnitStatus', 'setDamagePrint'):
                assert by_name[name] in functions
            f.write(f"""
void playtest_damage(State *s, u32 unit, u32 amount) {{
    u32 *r = s->r;
    r[0] = 0; r[1] = get16(s, unit + 0x92); r[2] = get16(s, unit + 0x94); r[3] = amount;
    g_{by_name['setDamagePrint']:x}(s);
    if (get32(s, unit + 0x1c)) return;
    r[0] = unit;
    g_{by_name['isBoss']:x}(s);
    if (!r[0]) {{
        r[0] = unit;
        g_{by_name['getRewardFromTarget']:x}(s);
        r[13] -= 8;
        put32(s, r[13], get16(s, unit + 2));
        r[0] = ADDR_fieldMap; r[1] = 2; r[2] = 11; r[3] = 7;
        g_{by_name['putEvent']:x}(s);
        r[13] += 8;
    }}
    r[0] = unit; r[1] = 4;
    g_{by_name['setUnitStatus']:x}(s);
}}
""")
            # Use the game's own insertion routine instead of hand-building an
            # inventory slot: it searches a free index, calls setItem for the
            # id dependent fields and updates the size counters.
            assert by_name['putItemToInven'] in functions
            f.write(f'void playtest_put_item(State *s, u32 id, u32 count) {{\n'
                    f'    s->r[0] = id; s->r[1] = count; s->r[2] = 0;\n'
                    f'    g_{by_name["putItemToInven"]:x}(s);\n'
                    f'}}\n')
    print(f'Translated {len(functions)} functions, {sum(len(blocks[fn]) for fn in functions)} Thumb instructions.')
