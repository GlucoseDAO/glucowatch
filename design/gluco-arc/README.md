# Gluco Arc

An original set of watch numerals for Livia’s round dial design. Each digit has four shapes. The outer contour and the spaces inside it curve together, so two zeros in opposite corners of 10:08 lean in opposite directions.

## Try it

Extract the entire ZIP. Open [specimen/index.html](specimen/index.html) in a recent Chromium browser. Select a time or enter your own. The optional reading is a local layout sample. The page loads its two fonts from this folder and makes no network requests.

## Fonts

- [Gluco Arc](fonts/GlucoArc.ttf) fills a circle with hours above minutes.
- [Gluco Arc Side](fonts/GlucoArcSide.ttf) uses the right half of that circle. The left half is free for data.

Use a single left-to-right run of four ASCII digits, such as `1008` or `10:08`, with leading zeros. Enable OpenType contextual alternates (`calt`). The separator disappears as the digits take their places. Keep letter spacing at zero. Use the diameter as the font size and line height. The baseline sits at 90% of the diameter from the top. Start Gluco Arc at the left edge, or Gluco Arc Side at the centre. Allow glyphs to extend beyond their individual advances.

## Other renderers

For a full dial without contextual alternates, each font in [positions](positions/) maps 0–9 to a specific corner. Draw individual digits at half the diameter as follows.

| File | Digit | Origin in the square |
| --- | --- | --- |
| GlucoArcNW.ttf | Hour tens | Top left |
| GlucoArcNE.ttf | Hour units | Top centre |
| GlucoArcSW.ttf | Minute tens | Middle left |
| GlucoArcSE.ttf | Minute units | Centre |

Both main fonts also expose the four sets through private code points. For a renderer that can place a glyph explicitly, use U+E000 plus ten times the zero-based position plus the digit. Advance each glyph by one quarter of the diameter on the full dial or one eighth on the half dial.

## Checks and source

See [checks.txt](checks.txt) for text shaping and raster tests. [build.py](build.py) contains the original outlines, the projection and the font builder. Rebuild and verify from this directory with Python and uv.

```sh
uv run --no-project --with fonttools python build.py
uv run --no-project --with fonttools --with uharfbuzz --with numpy --with pillow python test.py
```

This is a typography prototype. Wear OS rendering, ambient mode and readability on a physical watch still need testing. For context, see [Dinu’s Bold layout](https://github.com/GlucoseDAO/glucowatch/pull/31#issuecomment-7660406163). The browser specimen lets you supply your own example in the left half.
