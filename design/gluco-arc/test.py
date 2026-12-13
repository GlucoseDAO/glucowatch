"""Check shaping, individual fallback glyphs and glyph separation for the watch dial."""
from pathlib import Path
from itertools import combinations
import numpy as np
from PIL import ImageFont
from fontTools.ttLib import TTFont
import uharfbuzz as hb

root = Path(__file__).resolve().parent
corners = ['NW','NE','SW','SE']
for side in [False, True]:
    face = root / 'fonts' / ('GlucoArcSide.ttf' if side else 'GlucoArc.ttf')
    font = hb.Font(hb.Face(face.read_bytes()))
    table = TTFont(face)
    advance = 250 if side else 500
    for m in range(24 * 60):
        hh, mm = divmod(m, 60)
        for sep in ('', ':'):
            text = f'{hh:02}{sep}{mm:02}'
            buf = hb.Buffer()
            buf.add_str(text)
            buf.guess_segment_properties()
            hb.shape(font, buf)
            expected = [f'p{q}_{d}' for q,d in enumerate(text.replace(':',''))]
            if sep:
                expected.insert(2, 'sep')
            assert [font.glyph_to_string(g.codepoint) for g in buf.glyph_infos] == expected, text
            for glyph, pos in zip(expected, buf.glyph_positions):
                assert (pos.x_advance, pos.x_offset, pos.y_advance, pos.y_offset) == (0 if glyph=='sep' else advance,0,0,0)
    print(face.name, '1440 times in HHMM and HH:MM passed with default HarfBuzz features.')
    if not side:
        for q,corner in enumerate(corners):
            alt = TTFont(root / 'positions' / f'GlucoArc{corner}.ttf')
            for n in range(10):
                src = table['glyf'][f'p{q}_{n}']
                dst = alt['glyf'][alt.getBestCmap()[ord('0')+n]]
                dx = q*advance - (q%2)*1000
                dy = (q//2)*1000 - 900
                assert [(x+dx,y+dy) for x,y in src.coordinates] == list(dst.coordinates)
                assert src.endPtsOfContours == dst.endPtsOfContours
        print('Four separate corner fonts match the full dial point for point.')
    for size in (432,438,480):
        raster = ImageFont.truetype(face, size, layout_engine=ImageFont.Layout.BASIC)
        radius = size/2
        unions = []
        margin = radius
        for q in range(4):
            # Test all ten glyphs even in restricted positions such as hour tens.
            ink = np.zeros((size, size), dtype=bool)
            for n in range(10):
                code = 0xe000+10*q+n
                assert table.getBestCmap()[code] == f'p{q}_{n}'
                mask,(left,top) = raster.getmask2(chr(code),mode='L',anchor='ls')
                y,x = np.nonzero(np.asarray(mask).reshape(mask.size[::-1]))
                assert len(y)>0
                x += round((radius if side else 0)+q*advance*size/2000)+left
                y += round(size*.9)+top
                margin = min(margin, radius-np.hypot(abs(x+.5-radius)+.5,abs(y+.5-radius)+.5).max())
                assert margin > 0, (face,size,q,n)
                assert not side or min(x) >= radius, (size,q,n)
                ink[y,x] = True
            unions.append(ink)
        for a,b in combinations(unions,2):
            assert not (a & b).any()
        print(f'{size} px, no overlap or clipping, minimum raster clearance {margin:.1f} px.')
