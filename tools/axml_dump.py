#!/usr/bin/env python3
"""Minimal Android binary-XML (AXML) dumper, no third-party deps."""
import struct
import sys

TYPE_STRING_POOL = 0x0001
TYPE_RESOURCE_MAP = 0x0180
TYPE_XML_START_NS = 0x0100
TYPE_XML_END_NS = 0x0101
TYPE_XML_START_ELEM = 0x0102
TYPE_XML_END_ELEM = 0x0103
TYPE_XML_CDATA = 0x0104

DATA_NULL = 0x00
DATA_REFERENCE = 0x01
DATA_STRING = 0x03
DATA_FLOAT = 0x04
DATA_DIMENSION = 0x05
DATA_FRACTION = 0x06
DATA_INT_DEC = 0x10
DATA_INT_HEX = 0x11
DATA_INT_BOOLEAN = 0x12


def u16(b, o):
    return struct.unpack_from('<H', b, o)[0]


def u32(b, o):
    return struct.unpack_from('<I', b, o)[0]


def decode_len8(b, o):
    """MUTF-8 length prefix: 1 or 2 bytes."""
    v = b[o]
    if v & 0x80:
        return ((v & 0x7f) << 8) | b[o + 1], 2
    return v, 1


def parse_string_pool(b, off):
    ctype, hsize, size = u16(b, off), u16(b, off + 2), u32(b, off + 4)
    string_count = u32(b, off + 8)
    style_count = u32(b, off + 12)
    flags = u32(b, off + 16)
    strings_start = u32(b, off + 20)
    utf8 = bool(flags & 0x100)
    offsets = [u32(b, off + hsize + 4 * i) for i in range(string_count)]
    base = off + strings_start
    out = []
    for rel in offsets:
        p = base + rel
        try:
            if utf8:
                nchars, k = decode_len8(b, p)
                p += k
                nbytes, k = decode_len8(b, p)
                p += k
                out.append(b[p:p + nbytes].decode('utf-8', 'replace'))
            else:
                n = u16(b, p)
                p += 2
                if n & 0x8000:
                    n = ((n & 0x7fff) << 16) | u16(b, p)
                    p += 2
                out.append(b[p:p + 2 * n].decode('utf-16le', 'replace'))
        except Exception as e:
            out.append('<ERR %s>' % e)
    return out, size


def parse(data):
    strings = []
    resmap = []
    pos = 8  # skip XML file header
    out = []
    indent = 0
    while pos + 8 <= len(data):
        ctype, hsize, size = u16(data, pos), u16(data, pos + 2), u32(data, pos + 4)
        if size < 8:
            break
        if ctype == TYPE_STRING_POOL:
            strings, _ = parse_string_pool(data, pos)
        elif ctype == TYPE_RESOURCE_MAP:
            n = (size - hsize) // 4
            resmap = [u32(data, pos + hsize + 4 * i) for i in range(n)]
        elif ctype == TYPE_XML_START_ELEM:
            line = u32(data, pos + 8)
            ns = u32(data, pos + 16)
            name = u32(data, pos + 20)
            attr_start = u16(data, pos + 24)
            attr_size = u16(data, pos + 26)
            attr_count = u16(data, pos + 28)
            s = strings[name] if name < len(strings) and name != 0xffffffff else '?'
            attrs = []
            for i in range(attr_count):
                a = pos + hsize + attr_start + i * attr_size
                a_ns, a_name, a_raw = u32(data, a), u32(data, a + 4), u32(data, a + 8)
                tv_size, tv_res0, tv_type, tv_data = u16(data, a + 12), data[a + 14], data[a + 15], u32(data, a + 16)
                an = strings[a_name] if a_name < len(strings) and a_name != 0xffffffff else 'attr?'
                ap = strings[a_ns] if a_ns < len(strings) and a_ns != 0xffffffff else 'android'
                prefix = ap.rsplit('/', 1)[-1] + ':' if ap and ap != 'android' else ('android:' if ap else '')
                if tv_type == DATA_STRING:
                    val = strings[tv_data] if tv_data < len(strings) else '?'
                elif tv_type == DATA_INT_BOOLEAN:
                    val = 'true' if tv_data else 'false'
                elif tv_type == DATA_INT_HEX:
                    val = '0x%08x' % tv_data
                elif tv_type == DATA_REFERENCE:
                    val = '@0x%08x' % tv_data
                elif tv_type in (DATA_INT_DEC, 0x1c, 0x1d, 0x1e, 0x1f):
                    val = str(struct.unpack('<i', struct.pack('<I', tv_data))[0])
                else:
                    val = 'type=0x%02x data=0x%08x' % (tv_type, tv_data)
                attrs.append('%s%s="%s"' % (prefix, an, val))
            out.append('  ' * indent + '<%s %s>' % (s, ' '.join(attrs)))
            indent += 1
        elif ctype == TYPE_XML_END_ELEM:
            indent = max(0, indent - 1)
            name = u32(data, pos + 20)
            s = strings[name] if name < len(strings) and name != 0xffffffff else '?'
            out.append('  ' * indent + '</%s>' % s)
        elif ctype in (TYPE_XML_START_NS, TYPE_XML_END_NS, TYPE_XML_CDATA, 0x0003, 0x0002):
            pass
        pos += size
    return '\n'.join(out)


if __name__ == '__main__':
    with open(sys.argv[1], 'rb') as f:
        print(parse(f.read()))
