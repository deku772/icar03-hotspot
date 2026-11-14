#!/usr/bin/env python3
"""Targeted DEX class disassembler (no third-party deps).

Usage:
    python dex_find.py <file.dex> --list <substring>
    python dex_find.py <file.dex> <class-substring>

Only the matching class_def is decoded, so it stays usable on the ~170 MB
CarSettings DEX set exported with `oatdump --export-dex-to`.
"""
import struct
import sys

# ---------------------------------------------------------------- DEX header
path = sys.argv[1]
with open(path, 'rb') as f:
    b = f.read()

u8 = lambda o: b[o]
u16 = lambda o: struct.unpack_from('<H', b, o)[0]
u32 = lambda o: struct.unpack_from('<I', b, o)[0]
s16 = lambda o: struct.unpack_from('<h', b, o)[0]


def uleb(p):
    v = s = 0
    while True:
        x = b[p]
        p += 1
        v |= (x & 0x7f) << s
        if not x & 0x80:
            break
        s += 7
    return v, p


def mutf8(p):
    _, p = uleb(p)
    e = b.index(0, p)
    return b[p:e].decode('utf-8', 'replace')


sn, so = u32(56), u32(60)
tn, to_ = u32(64), u32(68)
pn, po = u32(72), u32(76)
fn, fo = u32(80), u32(84)
mn, mo = u32(88), u32(92)
cn, co = u32(96), u32(100)

strings = [mutf8(u32(so + 4 * i)) for i in range(sn)]
types = [strings[u32(to_ + 4 * i)] for i in range(tn)]
protos = [strings[u32(po + 12 * i)] for i in range(pn)]

fields = []
for i in range(fn):
    p = fo + 8 * i
    fields.append('%s->%s:%s' % (
        types[u16(p)], strings[u32(p + 4)], types[u16(p + 2)]))

methods = []
for i in range(mn):
    p = mo + 8 * i
    methods.append('%s->%s%s' % (
        types[u16(p)], strings[u32(p + 4)], protos[u16(p + 2)]))

# ------------------------------------------------------------ opcode widths
W = [1] * 256
for op in ([0x02, 0x05, 0x08, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c,
            0x1f, 0x20, 0x22, 0x23, 0x29]
           + list(range(0x2d, 0x3e))
           + list(range(0x44, 0x6e))
           + list(range(0x90, 0xb0))
           + list(range(0xd0, 0xe3))):
    W[op] = 2
for op in ([0x03, 0x06, 0x09, 0x14, 0x17, 0x1b, 0x24, 0x25, 0x26,
            0x2a, 0x2b, 0x2c]
           + list(range(0x6e, 0x73)) + list(range(0x74, 0x79))):
    W[op] = 3
W[0x18] = 5

OPS = {
    0x0a: 'move-result', 0x0b: 'move-result-wide', 0x0c: 'move-result-object',
    0x0d: 'move-exception', 0x0e: 'return-void', 0x0f: 'return',
    0x10: 'return-wide', 0x11: 'return-object', 0x12: 'const/4',
    0x13: 'const/16', 0x14: 'const', 0x15: 'const/high16',
    0x16: 'const-wide/16', 0x17: 'const-wide/32', 0x18: 'const-wide',
    0x19: 'const-wide/high16', 0x1a: 'const-string',
    0x1b: 'const-string/jumbo', 0x1c: 'const-class',
    0x1f: 'check-cast', 0x20: 'instance-of', 0x21: 'array-length',
    0x22: 'new-instance', 0x23: 'new-array', 0x27: 'throw',
    0x28: 'goto', 0x29: 'goto/16', 0x2a: 'goto/32',
    0x1d: 'monitor-enter', 0x1e: 'monitor-exit',
}
for i, op in enumerate(range(0x32, 0x38)):
    OPS[op] = 'if-' + ['eq', 'ne', 'lt', 'ge', 'gt', 'le'][i]
for i, op in enumerate(range(0x38, 0x3e)):
    OPS[op] = 'if-' + ['eqz', 'nez', 'ltz', 'gez', 'gtz', 'lez'][i]
for i, op in enumerate(range(0x6e, 0x73)):
    OPS[op] = 'invoke-' + ['virtual', 'super', 'direct', 'static', 'interface'][i]
for i, op in enumerate(range(0x74, 0x79)):
    OPS[op] = 'invoke-' + ['virtual', 'super', 'direct', 'static', 'interface'][i] + '/range'


def dis(code_off, label):
    print('\n  ---------- %s ----------' % label)
    if not code_off:
        print('    (no code / abstract)')
        return
    if code_off + 16 > len(b):
        print('    (bad code offset 0x%x)' % code_off)
        return
    regs, ins, outs, tries = (u16(code_off), u16(code_off + 2),
                              u16(code_off + 4), u16(code_off + 6))
    size = u32(code_off + 12)
    base = code_off + 16
    print('    regs=%d ins=%d code_units=%d' % (regs, ins, size))
    i = 0
    while i < size:
        o = base + 2 * i
        if o + 2 > len(b):
            break
        op = u8(o)
        # switch / array payloads are signalled by the high byte of a nop
        if op == 0x00 and u8(o + 1) in (1, 2, 3):
            kind = u8(o + 1)
            cnt = u16(o + 2)
            if kind == 1:
                width = 4 + 2 * cnt
                note = 'packed-switch-payload size=%d' % cnt
            elif kind == 2:
                width = 2 + 4 * cnt
                note = 'sparse-switch-payload size=%d' % cnt
            else:
                ew = u16(o + 2)
                cnt = u32(o + 4)
                width = 4 + (cnt * ew + 1) // 2
                note = 'fill-array-data-payload width=%d size=%d' % (ew, cnt)
            print('    %04x: %s' % (i, note))
            i += width
            continue

        name = OPS.get(op, '')
        extra = ''
        if op in (0x1a, 0x1c, 0x1f, 0x22, 0x23, 0x20):
            idx = u16(o + 2)
            if op == 0x1a:
                extra = '"%s"' % (strings[idx] if idx < sn else '?')
            else:
                extra = types[idx] if idx < tn else '?'
        elif op == 0x1b:
            idx = u32(o + 2)
            extra = '"%s"' % (strings[idx] if idx < sn else '?')
        elif 0x52 <= op <= 0x6d:
            idx = u16(o + 2)
            extra = ('sget/sput/iget/iput ' + (fields[idx] if idx < fn else '?'))
        elif op in list(range(0x6e, 0x73)) + list(range(0x74, 0x79)):
            idx = u16(o + 2)
            extra = methods[idx] if idx < mn else '?'
            third = u16(o + 4)
            if op < 0x74:
                a = u8(o + 1) >> 4
                rs = [third & 0xf, (third >> 4) & 0xf,
                      (third >> 8) & 0xf, (third >> 12) & 0xf][:a]
                extra += '  {%s}' % ','.join('v%d' % r for r in rs)
            else:
                extra += '  {v%d..}' % third
        elif op in (0x14, 0x17):
            extra = '#0x%08x' % u32(o + 2)
        elif op in (0x13, 0x15, 0x16, 0x19):
            extra = '#0x%04x' % u16(o + 2)
        elif op == 0x18:
            extra = '#0x%016x' % struct.unpack_from('<Q', b, o + 2)[0]
        elif op == 0x12:
            extra = 'v%d, #%d' % (u8(o + 1) >> 4, (u8(o + 1) & 0xf) << 28 >> 28)
        elif 0x32 <= op <= 0x3d:
            extra = '-> %04x' % (i + s16(o + 2))
        elif op == 0x28:
            extra = '-> %04x' % (i + struct.unpack_from('<b', b, o + 1)[0])
        elif op == 0x29:
            extra = '-> %04x' % (i + s16(o + 2))
        elif op == 0x2a:
            extra = '-> %04x' % (i + struct.unpack_from('<i', b, o + 2)[0])
        elif op == 0x0a or op == 0x0c or op == 0x0d or 0x0f <= op <= 0x11:
            extra = 'v%d' % (u8(o + 1))

        if name or extra:
            print('    %04x: %-24s %s' % (i, name or ('op_%02x' % op), extra))
        i += W[op]


def decode_class(cd):
    cls = types[u32(cd)]
    data = u32(cd + 24)
    src = u32(cd + 16)
    print('\n=== %s === (source=%s)' % (
        cls, strings[src] if src != 0xffffffff else '?'))
    if not data:
        print('  (no class_data)')
        return
    p = data
    sf, p = uleb(p)
    inf, p = uleb(p)
    dm, p = uleb(p)
    vm, p = uleb(p)
    for _ in range(sf + inf):
        _, p = uleb(p)
        _, p = uleb(p)
    for group_name, group in (('direct', dm), ('virtual', vm)):
        mi = 0
        for _ in range(group):
            d, p = uleb(p)
            mi += d
            _, p = uleb(p)
            code, p = uleb(p)
            mname = methods[mi] if mi < mn else '?'
            dis(code, group_name + ' ' + mname)


def main():
    args = sys.argv[2:]
    if args and args[0] == '--list':
        needle = args[1].lower()
        for ci in range(cn):
            cls = types[u32(co + 32 * ci)]
            if needle in cls.lower():
                print(cls)
        return
    needle = args[0].lower() if args else 'BootBroadcastReceiver'
    hits = 0
    for ci in range(cn):
        cd = co + 32 * ci
        cls = types[u32(cd)]
        if needle in cls.lower():
            hits += 1
            decode_class(cd)
    if not hits:
        print('(no class matching "%s" in %s)' % (needle, path))


main()
