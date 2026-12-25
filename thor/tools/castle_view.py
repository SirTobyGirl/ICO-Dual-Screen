#!/usr/bin/env python3
"""Lays all dumped rooms out as the castle, to check how the game's table places them: castle_view.py out.png dump.bin..."""
import math
import sys

from PIL import Image, ImageDraw

import plan_view


def main():
    rooms = []
    for path in sys.argv[2:]:
        values, _, plan, place, name, _, _ = plan_view.read(path)
        if place and not name.startswith('E3'):
            rooms.append((name, place, [s for s in plan_view.polygons(plan) if s[0] != 2]))
    sheets = []
    for turn, flip in ((1, 1), (-1, 1), (1, -1), (-1, -1)):
        placed = []
        for name, (angle, px, _, pz), shapes in rooms:
            c, s = math.cos(angle * turn), math.sin(angle * turn)
            out = []
            for _, _, corners in shapes:
                if any(p[1] > 3000 for p in corners):
                    continue
                out.append([(c * p[0] * flip + s * p[2] + px, -s * p[0] * flip + c * p[2] + pz, p[1]) for p in corners])
            placed.append((name, (px, pz), out))
        xs = [p[0] for _, _, o in placed for c in o for p in c]
        zs = [p[1] for _, _, o in placed for c in o for p in c]
        scale = 900 / max(max(xs) - min(xs), max(zs) - min(zs))
        image = Image.new('RGB', (940, 940), (8, 8, 10))
        draw = ImageDraw.Draw(image)
        for i, (name, at, shapes) in enumerate(placed):
            colour = [(200, 120, 90), (110, 180, 120), (100, 130, 210), (210, 190, 90), (170, 110, 190), (110, 190, 200)][i % 6]
            for c in sorted(shapes, key=lambda c: -sum(p[2] for p in c)):
                draw.polygon([(20 + (x - min(xs)) * scale, 20 + (z - min(zs)) * scale) for x, z, _ in c], fill=colour, outline=(30, 30, 30))
        for name, at, _ in placed:
            draw.text((20 + (at[0] - min(xs)) * scale, 20 + (at[1] - min(zs)) * scale), name, fill=(255, 255, 255))
        draw.text((5, 5), f'turn {turn} flip {flip}', fill=(255, 255, 0))
        sheets.append(image)
    sheet = Image.new('RGB', (1880, 1880))
    for i, image in enumerate(sheets):
        sheet.paste(image, (i % 2 * 940, i // 2 * 940))
    sheet.save(sys.argv[1])


main()
