#!/usr/bin/env python3
"""Draws a files/thor-dump.bin (Thor.dump) from above, to judge the map on the PC: plan_view.py dump.bin out.png"""
import collections
import struct
import sys

from PIL import Image, ImageDraw


def read(path):
    data, at = open(path, 'rb').read(), 0
    parts = []
    for _ in range(4):
        n = struct.unpack_from('>i', data, at)[0]
        parts.append(struct.unpack_from('>%df' % n, data, at + 4))
        at += 4 + 4 * n
    words = []
    for _ in range(3):
        n = struct.unpack_from('>H', data, at)[0]
        words.append(data[at + 2:at + 2 + n].decode())
        at += 2 + n
    return parts + words


def polygons(plan):
    at = 0
    while at < len(plan):
        kind, attribute, n = int(plan[at]), int(plan[at + 1]), int(plan[at + 2])
        yield kind, attribute, [plan[at + 3 + i * 3:at + 6 + i * 3] for i in range(n)]
        at += 3 + n * 3


def main():
    values, marks, plan, place, room, kinds, _ = read(sys.argv[1])
    names = dict(line.split(' ', 1) for line in kinds.splitlines() if ' ' in line)
    shapes = list(polygons(plan))
    print(room, 'place', place, 'shapes', collections.Counter(k for k, _, _ in shapes))
    print('floor attributes', collections.Counter(hex(a) for k, a, _ in shapes if k != 2).most_common(12))
    print('wall attributes', collections.Counter(hex(a) for k, a, _ in shapes if k == 2).most_common(12))
    points = [p for _, _, c in shapes for p in c]
    low = [min(p[i] for p in points) for i in range(3)]
    high = [max(p[i] for p in points) for i in range(3)]
    print('from', low, 'to', high)
    scale = 1400 / max(high[0] - low[0], high[2] - low[2])
    image = Image.new('RGB', (1440, int((high[2] - low[2]) * scale) + 40), (8, 8, 10))
    draw = ImageDraw.Draw(image)

    def at(p):
        return 20 + (p[0] - low[0]) * scale, 20 + (p[2] - low[2]) * scale

    # y grows downwards in the game: the lowest floors first
    for kind, attribute, c in sorted((s for s in shapes if s[0] != 2), key=lambda s: -sum(p[1] for p in s[2]) / len(s[2])):
        y = sum(p[1] for p in c) / len(c)
        t = 1 - (y - low[1]) / max(1, high[1] - low[1])
        shade = int(50 + 170 * t)
        colour = (shade, int(shade * .92), int(shade * .75)) if kind == 0 else (int(shade * .6), int(shade * .8), shade)
        draw.polygon([at(p) for p in c], fill=colour)
    for kind, attribute, c in shapes:
        if kind == 2:
            draw.line([at(p) for p in c] + [at(c[0])], fill=(120, 60, 50))
    for i in range(0, len(marks), 5):
        kind, x, y, z, label = marks[i:i + 5]
        px, py = at((x, y, z))
        draw.ellipse([px - 4, py - 4, px + 4, py + 4], fill=(255, 210, 60))
        draw.text((px + 6, py - 5), names.get(str(int(kind)), '?'), fill=(255, 230, 150))
        print('mark', int(kind), names.get(str(int(kind))), int(label), round(x), round(y), round(z))
    px, py = at(values[7:10])
    draw.ellipse([px - 7, py - 7, px + 7, py + 7], outline=(80, 255, 120), width=3)
    px, py = at(values[15:18])
    draw.ellipse([px - 7, py - 7, px + 7, py + 7], outline=(255, 255, 255), width=3)
    image.save(sys.argv[2])
    if len(sys.argv) > 3:
        print(kinds)


if __name__ == "__main__":
    main()
