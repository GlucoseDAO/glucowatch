"""Export single-digit faces from Gluco Arc. Run with Python 3 and fontTools."""
import sys
from pathlib import Path
from copy import deepcopy
from fontTools.ttLib import TTFont
from fontTools.fontBuilder import FontBuilder

def export(source, output):
    output.mkdir(exist_ok=True, parents=True)
    for side in (False, True):
        base = 'glucoarcside' if side else 'glucoarc'
        src = TTFont(source / ('GlucoArcSide.ttf' if side else 'GlucoArc.ttf'))  # the names build.py writes
        advance = 1000 if side else 2000
        for pos,corner in enumerate(('nw','ne','sw','se')):
            fb = FontBuilder(2000, isTTF=True)
            family = 'Gluco Arc ' + ('Side ' if side else '') + corner.upper() + ' Dial'
            name = family.replace(' ', '')
            glyphs = {'.notdef': deepcopy(src['glyf']['.notdef'])}
            metrics = {'.notdef': (advance,0)}
            cmap = {}
            for n in range(10):
                src_name = src.getBestCmap()[0xE000 + 10*pos + n]
                key = f'd{n}'
                glyph = deepcopy(src['glyf'][src_name])
                # Undo the advances of the preceding (now absent) digits.
                glyph.coordinates.translate((pos*(advance//4), 0))
                glyph.recalcBounds(None)
                assert 0 <= glyph.xMin < glyph.xMax <= advance
                assert -200 <= glyph.yMin < glyph.yMax <= 1800
                glyphs[key] = glyph
                metrics[key] = (advance, glyph.xMin)
                cmap[48+n] = key
            fb.setupGlyphOrder(list(glyphs))
            fb.setupCharacterMap(cmap)
            fb.setupGlyf(glyphs)
            fb.setupHorizontalMetrics(metrics)
            fb.setupHorizontalHeader(ascent=1800, descent=-200, lineGap=0)
            fb.setupNameTable(dict(familyName=family,styleName='Regular',uniqueFontIdentifier=name+'-Regular-1.0',fullName=family,psName=name+'-Regular',version='Version 1.000'))
            fb.setupOS2(version=4,sTypoAscender=1800,sTypoDescender=-200,sTypoLineGap=0,usWinAscent=1800,usWinDescent=200,fsType=0,fsSelection=192)
            fb.setupPost()
            fb.font['head'].created = fb.font['head'].modified = src['head'].created
            fb.font.recalcTimestamp=False
            fb.save(output / (base+'_'+corner+'.ttf'))

if __name__ == '__main__':
    export(Path(sys.argv[1]), Path(sys.argv[2]))
