"""Gluco Arc Lite and Classic Side: thin numerals for the right half of a round dial, for the watch face.

One stroke per digit, drawn on a 100 by 170 box and bent into its corner of the half dial so the outer digits lean
with the rim; the stroke is then widened into an outline. Gluco Arc Lite Curved bends both rows along the rim; Classic Side is the same strokes left upright, in two straight rows. Writes four single-digit fonts per clock (hour tens, hour units,
minute tens, minute units), each glyph already in its place, in the form `positioned.py` writes for Gluco Arc Side:
2000 units to the em, drawn at the dial's diameter from the dial's centre, baseline at 90 % of the diameter.

    uv run --no-project --with fonttools --with shapely python lite.py ../../watchface/src/main/res/font
"""
import math
import re
import sys
from pathlib import Path

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen
from shapely.geometry import LineString
from shapely.geometry.polygon import orient
from shapely.ops import unary_union

DIAL, STROKE = 450, 9.4  # the design's pixels
# The centre line of each digit, 0 to 9, in a box 100 wide and 170 high, y down.
PATHS = [
    'M50 0C18 0 3 19 3 50V120C3 150 18 170 50 170C82 170 97 150 97 120V50C97 19 82 0 50 0Z',
    'M15 38L58 0V170',
    'M4 40C5 15 24 0 50 0C78 0 95 17 95 42C95 62 88 74 68 96L3 170H98',
    'M6 24C14 7 31 0 50 0C78 0 93 17 93 40C93 65 78 80 54 80H36M54 80C82 80 97 99 97 126C97 153 78 170 49 170C26 170 10 160 2 142',
    'M76 170V0L0 117H100',
    'M95 0H13L6 79C15 68 31 62 48 62C80 62 97 83 97 116C97 148 79 170 49 170C26 170 9 158 3 140',
    'M90 13C80 3 69 0 54 0C21 0 3 28 3 75V118C3 150 20 170 50 170C78 170 97 149 97 118C97 88 79 68 50 68C20 68 3 90 3 118',
    'M0 0H99L27 170',
    'M50 79C24 79 8 64 8 40C8 16 24 0 50 0C76 0 92 16 92 40C92 64 76 79 50 79C20 79 3 98 3 124C3 152 22 170 50 170C78 170 97 152 97 124C97 98 80 79 50 79Z',
    'M10 157C20 167 31 170 46 170C79 170 97 142 97 95V52C97 20 80 0 50 0C22 0 3 21 3 52C3 82 21 102 50 102C80 102 97 80 97 52',
]


def flatten(path, step=1.0):
    """The path's subpaths as lists of points no further apart than about [step]."""
    out, current, start = [], None, None
    for command, body in re.findall(r'([MLHVCZ])([^MLHVCZ]*)', path):
        n = [float(v) for v in body.split()]

        def line(to):
            a = current
            parts = max(1, int(max(abs(to[0] - a[0]), abs(to[1] - a[1])) / step))
            out[-1].extend((a[0] + (to[0] - a[0]) * i / parts, a[1] + (to[1] - a[1]) * i / parts) for i in range(1, parts + 1))
            return to

        if command == 'M':
            current = start = (n[0], n[1])
            out.append([current])
        elif command == 'L':
            current = line((n[0], n[1]))
        elif command == 'H':
            current = line((n[0], current[1]))
        elif command == 'V':
            current = line((current[0], n[0]))
        elif command == 'Z':
            current = line(start)
        elif command == 'C':
            for k in range(0, len(n), 6):
                p0, p1, p2, p3 = current, (n[k], n[k + 1]), (n[k + 2], n[k + 3]), (n[k + 4], n[k + 5])
                for i in range(1, 81):
                    t = i / 80
                    out[-1].append(tuple((1 - t) ** 3 * a + 3 * (1 - t) ** 2 * t * b + 3 * (1 - t) * t ** 2 * c + t ** 3 * d
                                         for a, b, c, d in zip(p0, p1, p2, p3)))
                current = p3
    return out


def place(point, digit, column, bottom):
    """A point of the digit's box, on the dial: column 0 or 1 of the right half, the top or the bottom row.
    Gluco Arc Lite: upright digits whose outer side leans a little with the rim."""
    u, v = point[0] / 100, point[1] / 170
    a = 327 + 80 * u if column else 243 + 65 * u
    dy = v if bottom else 1 - v
    offset = (a - 243) / 164
    x = a - 3 if digit == 1 else a - 26 * dy ** 2 * offset ** 1.35
    y = 225 + (1 if bottom else -1) * (16 + 135 * dy - 12 * dy * offset)
    return x, y


def curved(point, digit, column, bottom):
    """Gluco Arc Lite Curved: both rows follow the rim. A digit's height runs along an arc from the middle line
    outward and its width along the radius, so the top row leans one way and the bottom row the other (Livia,
    2026-12-14, of the slight bend above: "feels more like an error not an intention"; she kept both as choices)."""
    u, v = point[0] / 100, point[1] / 170
    t = v if bottom else 1 - v
    extent = 115 + 94 * u if column else 21 + 72 * u
    theta = .077 + .780 * t
    return 225 + extent * math.cos(theta), 225 + (1 if bottom else -1) * 209 * math.sin(theta)


def straight(point, digit, column, bottom):
    """The same digits unbent: two upright rows in the right half, as on a plain digital face (Classic Side)."""
    u, v = point[0] / 100, point[1] / 170
    if digit == 1:
        u, v = .66 - (.58 - u) * .90, (v * .48 if v < .224 else v)
    return 242 + 79 * column + 61 * u, (238 if bottom else 89) + 123 * v


def glyph(digit, column, bottom, put=place, stroke=STROKE):
    strokes = [LineString([put(p, digit, column, bottom) for p in sub]).buffer(stroke / 2, quad_segs=8)
               for sub in flatten(PATHS[digit])]
    shape = unary_union(strokes).simplify(0.05)
    pen = TTGlyphPen(None)
    scale = 2000 / DIAL
    for polygon in getattr(shape, 'geoms', [shape]):
        # Font units, y up, from the dial's centre and the baseline at 90 % of the diameter.
        polygon = orient(type(polygon)([((x - DIAL / 2) * scale, (DIAL * 0.9 - y) * scale) for x, y in polygon.exterior.coords],
                                       [[((x - DIAL / 2) * scale, (DIAL * 0.9 - y) * scale) for x, y in ring.coords] for ring in polygon.interiors]), sign=-1.0)
        for ring in [polygon.exterior, *polygon.interiors]:
            points = [(round(x), round(y)) for x, y in ring.coords[:-1]]
            pen.moveTo(points[0])
            for point in points[1:]:
                pen.lineTo(point)
            pen.closePath()
    return pen.glyph()


def export(output, base='glucoarclite', title='Gluco Arc Lite', put=place, stroke=STROKE):
    output.mkdir(exist_ok=True, parents=True)
    for position, corner in enumerate(('nw', 'ne', 'sw', 'se')):
        fb = FontBuilder(2000, isTTF=True)
        family = title + ' ' + corner.upper() + ' Dial'
        name = family.replace(' ', '')
        empty = TTGlyphPen(None).glyph()
        glyphs, metrics, cmap = {'.notdef': empty}, {'.notdef': (1000, 0)}, {}
        for n in range(10):
            made = glyph(n, position % 2, position >= 2, put, stroke)
            made.recalcBounds(None)
            assert 0 <= made.xMin < made.xMax <= 1000 and -200 <= made.yMin < made.yMax <= 1800, (corner, n, made.xMin, made.xMax, made.yMin, made.yMax)
            glyphs[f'd{n}'], metrics[f'd{n}'], cmap[48 + n] = made, (1000, made.xMin), f'd{n}'
        fb.setupGlyphOrder(list(glyphs))
        fb.setupCharacterMap(cmap)
        fb.setupGlyf(glyphs)
        fb.setupHorizontalMetrics(metrics)
        fb.setupHorizontalHeader(ascent=1800, descent=-200, lineGap=0)
        fb.setupNameTable(dict(familyName=family, styleName='Regular', uniqueFontIdentifier=name + '-Regular-1.0', fullName=family,
                               psName=name + '-Regular', version='Version 1.000'))
        fb.setupOS2(version=4, sTypoAscender=1800, sTypoDescender=-200, sTypoLineGap=0, usWinAscent=1800, usWinDescent=200, fsType=0, fsSelection=192)
        fb.setupPost()
        fb.font['head'].created = fb.font['head'].modified = 3_900_000_000  # fixed, so a rebuild gives the same bytes
        fb.font.recalcTimestamp = False
        fb.save(output / f'{base}_{corner}.ttf')


if __name__ == '__main__':
    export(Path(sys.argv[1]))
    export(Path(sys.argv[1]), 'glucoclassicside', 'Gluco Classic Side', straight, 8.5)
    export(Path(sys.argv[1]), 'glucoarclitecurved', 'Gluco Arc Lite Curved', curved)
