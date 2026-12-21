#!/usr/bin/env python3
"""Cuts each variable font in tools/design/fonts into one plain font file per weight the app uses.
Newer Android versions change how an app sets a font's weight (Paint.setFontVariationSettings no longer returns a
changed Typeface for apps that target 36), which would leave every title thin. Plain files work on every version.
Usage: python3 tools/design/static_fonts.py   (needs fonttools)"""
import os
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

here = os.path.dirname(os.path.abspath(__file__))
out = os.path.join(here, "..", "..", "app", "src", "main", "res", "font")
WEIGHTS = {"gabarito": [700, 800], "atkinson": [400, 500, 600, 700], "nunito": [400, 600, 700, 800],
           "literata": [400, 600, 700], "jetbrains_mono": [400, 600, 700]}
total = 0
for f in os.listdir(out):
    if f.endswith(".ttf"): os.remove(os.path.join(out, f))
for name, weights in WEIGHTS.items():
    for w in weights:
        t = instancer.instantiateVariableFont(TTFont(os.path.join(here, "fonts", name + ".ttf")), {"wght": w}, inplace=True)
        t["OS/2"].usWeightClass = w
        for tag in ("STAT", "MVAR", "HVAR", "avar", "DSIG"):
            if tag in t: del t[tag]
        p = os.path.join(out, f"{name}_{w}.ttf")
        t.save(p)
        total += os.path.getsize(p)
        print(f"{name}_{w}.ttf {os.path.getsize(p) // 1024} KB")
print("total", total // 1024, "KB")
