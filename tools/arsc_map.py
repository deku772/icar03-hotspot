#!/usr/bin/env python3
"""Map Android resource IDs to string values from resources.arsc (no deps)."""
import struct
import sys

sys.path.insert(0, '.')
from axml_dump import parse_string_pool, u16, u32

b = open(sys.argv[1], 'rb').read()
first = u16(b, 2)
global_strings, _ = parse_string_pool(b, first)
pos = first + u32(b, first + 4)

# package id -> { (type_id, entry_index): value }
resmap = {}
type_names = {}

while pos + 8 <= len(b):
    ctype, hsize, size = u16(b, pos), u16(b, pos + 2), u32(b, pos + 4)
    if size < 8:
        break
    if ctype == 0x0200:  # RES_TABLE_PACKAGE_TYPE
        pkg_id = u32(b, pos + 8)
        type_strings_off = u32(b, pos + 8 + 4 + 128 + 4 + 4)  # may be off; recompute below
        # header: type(2) hsize(2) size(4) id(4) name(128) typeStrings(4) lastPublicType(4)
        #         keyStrings(4) lastPublicKey(4)
        base = pos + 8
        # id(4) + name char16[128] (256) + typeStrings(4) + lastPublicType(4)...
        type_strings_rel = u32(b, base + 4 + 256)
        key_strings_rel = u32(b, base + 4 + 256 + 4 + 4)
        pkg_end = pos + size
        # parse type string pool
        try:
            tstr, _ = parse_string_pool(b, pos + type_strings_rel)
        except Exception:
            tstr = []
        for i, name in enumerate(tstr):
            type_names[(pkg_id, i + 1)] = name
        # walk child chunks
        cp = pos + hsize
        while cp + 8 <= pkg_end:
            ct, ch, cs = u16(b, cp), u16(b, cp + 2), u32(b, cp + 4)
            if cs < 8:
                break
            if ct == 0x0201:  # RES_TABLE_TYPE_TYPE
                tid = b[cp + 8]
                count = u32(b, cp + 12)
                entry_start = u32(b, cp + 16)
                offsets_base = cp + ch
                entries_base = cp + entry_start
                for idx in range(count):
                    eo = u32(b, offsets_base + 4 * idx)
                    if eo == 0xffffffff:
                        continue
                    ep = entries_base + eo
                    esize, eflags = u16(b, ep), u16(b, ep + 2)
                    key = u32(b, ep + 4)
                    if eflags & 0x0001:  # complex map entry
                        continue
                    vp = ep + esize
                    if vp + 8 > len(b):
                        continue
                    vsize, res0, dtype, data = u16(b, vp), b[vp + 2], b[vp + 3], u32(b, vp + 4)
                    if dtype == 0x03 and data < len(global_strings):
                        rid = (pkg_id << 24) | (tid << 16) | idx
                        resmap[rid] = global_strings[data]
            cp += cs
    pos += size

print('mapped string resources:', len(resmap))
with open('res_map.txt', 'w', encoding='utf-8') as _f:
    for _rid, _v in sorted(resmap.items()):
        _f.write('0x%08x\t%s\n' % (_rid, _v))
if len(sys.argv) > 2:
    for a in sys.argv[2:]:
        rid = int(a, 16)
        print('%s -> %s' % (a, resmap.get(rid, '<not found>')))
else:
    for rid, v in sorted(resmap.items()):
        if any(k in v for k in ['自启', '热点', '全屏', '显示模式', '调试', 'AP', '设置', '投屏模式', '浮窗']):
            print('0x%08x  %s  [%s]' % (rid, v, type_names.get(((rid >> 24), (rid >> 16) & 0xff), '?')))
