#!/usr/bin/env python3
"""生成 iCar03 热点控制的 launcher 应用图标（纯标准库，无第三方依赖）。

输出一张 PNG：蓝色圆角方块 + 白色 WiFi 热点符号（三条同心弧 + 中心圆点），
与界面里的 HotspotIcon 造型一致。

用法:
    python gen_icon.py <输出路径> [尺寸]
例:
    python gen_icon.py ../app/res/drawable/ic_launcher.png 192
"""
import math
import struct
import sys
import zlib


def rounded_rect(x, y, w, h, r):
    """点是否落在圆角矩形内。"""
    if not (0 <= x <= w and 0 <= y <= h):
        return False
    cx = min(max(x, r), w - r)
    cy = min(max(y, r), h - r)
    return (x - cx) ** 2 + (y - cy) ** 2 <= r * r


def wifi_symbol(x, y, w):
    """三条上半弧 + 中心圆点：Android Canvas.drawArc(225, 90) 的等价形状。"""
    cx = w / 2.0
    cy = w * 0.80
    dx, dy = x - cx, y - cy
    r = math.hypot(dx, dy)
    ang = math.degrees(math.atan2(dy, dx))  # 屏幕坐标：-135°..-45° 为上方扇形
    if not (-135.0 <= ang <= -45.0):
        return r <= w * 0.075               # 中心圆点不受角度限制
    stroke = w * 0.075
    for i in range(3):
        ri = w * (0.18 + i * 0.22)
        if abs(r - ri) <= stroke / 2.0:
            return True
    return False


def png_chunk(tag, data):
    return (struct.pack(">I", len(data)) + tag + data
            + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else "ic_launcher.png"
    w = int(sys.argv[2]) if len(sys.argv) > 2 else 192
    h = w
    ss = 3                                  # 3x3 超采样抗锯齿
    radius = w * 0.22
    bg = (0x5C, 0x66, 0xBF)                 # Icar03 day accent
    fg = (0xFF, 0xFF, 0xFF)

    rows = []
    for py in range(h):
        row = bytearray()
        for px in range(w):
            acc_r = acc_g = acc_b = 0
            covered = 0
            for sy in range(ss):
                for sx in range(ss):
                    x = px + (sx + 0.5) / ss
                    y = py + (sy + 0.5) / ss
                    if not rounded_rect(x, y, w, h, radius):
                        continue
                    c = fg if wifi_symbol(x, y, w) else bg
                    acc_r += c[0]
                    acc_g += c[1]
                    acc_b += c[2]
                    covered += 1
            n = ss * ss
            if covered == 0:
                row += bytes((0, 0, 0, 0))
            else:
                row += bytes((acc_r // covered, acc_g // covered,
                              acc_b // covered, 255 * covered // n))
        rows.append(bytes(row))

    raw = b"".join(b"\x00" + r for r in rows)
    data = b"\x89PNG\r\n\x1a\n"
    data += png_chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
    data += png_chunk(b"IDAT", zlib.compress(raw, 9))
    data += png_chunk(b"IEND", b"")
    with open(out, "wb") as f:
        f.write(data)
    print("wrote %s (%dx%d, %d bytes)" % (out, w, h, len(data)))


main()
