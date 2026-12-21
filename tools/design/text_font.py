#!/usr/bin/env python3
"""Cuts Atkinson Hyperlegible Next down to the letters the app needs and gives it a plain zero.
The original zero has a slash. That helps in code, but in dates and file sizes ("00:10") it reads as clutter,
so the two halves of its counter are joined into one ring. No point is moved, in any weight.
Usage: python3 tools/design/text_font.py ORIGINAL.ttf tools/design/fonts/atkinson.ttf, then static_fonts.py   (needs fonttools)"""
import sys
from fontTools.ttLib import TTFont
from fontTools.varLib.iup import iup_delta
from fontTools import subset
from fontTools.ttLib.tables._g_l_y_f import GlyphCoordinates
from array import array

src, dst = sys.argv[1], sys.argv[2]
keep = set(TTFont(dst).getBestCmap())
t = TTFont(src)
glyf, gvar = t["glyf"], t["gvar"]
for name in ("zero", "zero.tf"):
    g = glyf[name]
    c, ends, flags = g.getCoordinates(glyf)[:3]
    if g.isComposite(): continue  # points at "zero"
    assert g.numberOfContours == 3, name
    outer = list(range(0, ends[0] + 1)); b = list(range(ends[0] + 1, ends[1] + 1)); a = list(range(ends[1] + 1, ends[2] + 1))
    # the slash is the longest edge of each half
    def cut(ix):
        n = len(ix)
        d = [(c[ix[(i + 1) % n]][0] - c[ix[i]][0]) ** 2 + (c[ix[(i + 1) % n]][1] - c[ix[i]][1]) ** 2 for i in range(n)]
        k = d.index(max(d))
        return [ix[(k + 1 + i) % n] for i in range(n)]
    order = outer + cut(b) + cut(a)
    new_ends = [ends[0], ends[2]]
    phantom = list(range(len(c), len(c) + 4))
    for v in gvar.variations.get(name, []):
        base = list(c) + [(0, 0), (g_adv, 0), (0, 0), (0, 0)] if (g_adv := t["hmtx"][name][0]) else None
        full = iup_delta(v.coordinates, base, list(ends))
        v.coordinates = [full[i] for i in order + phantom]
    g.coordinates = GlyphCoordinates([c[i] for i in order])
    g.flags = array("B", [flags[i] for i in order])
    g.endPtsOfContours = new_ends
    g.numberOfContours = 2
o = subset.Options()
o.layout_features = ["kern", "liga", "ccmp", "locl", "mark", "mkmk", "tnum", "case"]
o.name_IDs = ["*"]; o.notdef_outline = True; o.hinting = False
s = subset.Subsetter(o)
s.populate(unicodes=keep)
s.subset(t)
t.save(dst)
print(len(t.getGlyphOrder()), "glyphs")
