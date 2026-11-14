#!/usr/bin/env python3
"""Minimal DEX method disassembler (consts + refs), no third-party deps."""
import struct, sys

b = open(sys.argv[1], 'rb').read()
u16 = lambda o: struct.unpack_from('<H', b, o)[0]
u32 = lambda o: struct.unpack_from('<I', b, o)[0]

def uleb(o):
    v = s = 0
    while True:
        x = b[o]; o += 1; v |= (x & 0x7f) << s
        if not x & 0x80: break
        s += 7
    return v, o

sn, so = u32(56), u32(60)
tn, to_ = u32(64), u32(68)
fn, fo = u32(80), u32(84)
mn, mo = u32(88), u32(92)
cn, co = u32(96), u32(100)

strings = []
for i in range(sn):
    p = u32(so + 4 * i); _, p = uleb(p); e = b.index(0, p)
    strings.append(b[p:e].decode('utf-8', 'replace'))
types = [strings[u32(to_ + 4 * i)] for i in range(tn)]
fields = []
for i in range(fn):
    p = fo + 8 * i
    fields.append((types[u16(p)], strings[u32(p + 4)]))
methods = []
for i in range(mn):
    p = mo + 8 * i
    methods.append((types[u16(p)], strings[u32(p + 4)]))

W = {op: 1 for op in range(0x100)}
# 2 code units
W2 = ([0x02,0x05,0x08,0x13,0x15,0x16,0x19,0x1a,0x1c,0x1f,0x20,0x22,0x23,0x29]
      + list(range(0x2d, 0x3e))
      + list(range(0x44, 0x6e))
      + list(range(0xd0, 0xe3)))
for op in W2:
    W[op] = 2
# 3 code units
W3 = ([0x03,0x06,0x09,0x14,0x17,0x1b,0x24,0x25,0x26,0x2a,0x2b,0x2c]
      + list(range(0x6e, 0x73)) + list(range(0x74, 0x79)))
for op in W3:
    W[op] = 3
W[0x18] = 5
W[0x73] = 1
# 0x79..0xcf are 12x unary / 2addr binops = 1 unit
for op in list(range(0x79, 0xd0)) + list(range(0xe3, 0x100)):
    W[op] = 1

def dis(off, label):
    print('\n========== %s ==========' % label)
    if not off:
        print('  (no code)'); return
    regs, ins, outs, tries = u16(off), u16(off+2), u16(off+4), u16(off+6)
    size = u32(off + 12)
    code = off + 16
    print('  regs=%d ins=%d size=%d' % (regs, ins, size))
    i = 0
    while i < size:
        p = code + 2 * i
        op = b[p]
        extra = ''
        w = code + 2 * i + 2
        if op in (0x12, 0x13, 0x15, 0x16):
            extra = '#0x%x' % (u16(w) if op != 0x16 else u16(w))
        elif op == 0x14:
            extra = '#0x%08x / %d' % (u32(w), struct.unpack_from('<i', b, w)[0])
        elif op in (0x17, 0x18):
            extra = 'lit64 @%d' % u32(w)
        elif op == 0x1a and op != 0x00:
            idx = u16(w)
            extra = '"%s"' % (strings[idx][:120] if idx < len(strings) else '?')
        elif op == 0x1b:
            idx = u32(w)
            extra = '"%s"' % (strings[idx][:120] if idx < len(strings) else '?')
        elif op in (0x1c, 0x1f, 0x22, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58,
                    0x59, 0x5a, 0x5b, 0x5c, 0x5d, 0x5e, 0x5f, 0x60, 0x61, 0x62,
                    0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6a, 0x6b, 0x6c,
                    0x6d):
            idx = u16(w)
            if idx < len(fields) and op in (0x52, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5a, 0x5b, 0x5c, 0x5d, 0x5e, 0x5f, 0x60, 0x61, 0x62, 0x63, 0x64, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6a, 0x6b, 0x6c, 0x6d):
                extra = 'FIELD %s->%s' % (fields[idx][0].split('/')[-1].rstrip(';'), fields[idx][1])
            elif op == 0x1c and idx < len(types):
                extra = 'TYPE ' + types[idx]
        elif 0x6e <= op <= 0x78:
            idx = u16(w)
            if idx < len(methods):
                extra = 'CALL %s->%s' % (methods[idx][0].split('/')[-1].rstrip(';'), methods[idx][1])
        print('  %04x: op=0x%02x %s' % (i, op, extra))
        width = W.get(op, 1)
        if op == 0x00:  # nop or payload
            nxt = b[p + 1]
            if nxt == 0x01: width = u16(w) * 2 + 4
            elif nxt == 0x02: width = u16(w) * 4 + 4
            elif nxt == 0x03: width = u16(w) * 2 + 8
            else: width = 1
        i += width

cls_needle, meth_needle = sys.argv[2], sys.argv[3]
for ci in range(cn):
    cd = co + 32 * ci
    cls = types[u32(cd)]
    if cls_needle not in cls: continue
    data_off = u32(cd + 24)
    if not data_off: continue
    p = data_off
    sf, p = uleb(p); inf, p = uleb(p); dm, p = uleb(p); vm, p = uleb(p)
    for _ in range(sf + inf):
        _, p = uleb(p); _, p = uleb(p)
    for group in (dm, vm):
        mi = 0
        for _ in range(group):
            d, p = uleb(p); mi += d
            _, p = uleb(p)
            off, p = uleb(p)
            name = methods[mi][1] if mi < len(methods) else '?'
            if meth_needle in name:
                dis(off, cls + ' -> ' + name)
