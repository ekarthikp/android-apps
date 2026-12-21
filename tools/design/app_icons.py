#!/usr/bin/env python3
"""Draws the two launcher icons (Explorer and Text), their one-colour versions, the shortcut icons and Play pictures.
Usage: python3 tools/design/app_icons.py OUT_DIR   writes the Android vectors into app/src/main/res and SVG previews to OUT_DIR.
The mark is the horn from the app: ridges on a slant, each a little slimmer than the last."""
import math, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
RES = os.path.join(ROOT, "app/src/main/res")
OUT = sys.argv[1] if len(sys.argv) > 1 else "/tmp/icons"

def f(v): return ("%.2f" % v).rstrip("0").rstrip(".")

def horn(x0, y0, x1, y1, w0, w1, n, gap, lean):
    """Ridges from the base (x0,y0) to the tip (x1,y1). w0/w1: width at base and tip. lean: how slanted each ridge is."""
    L = math.hypot(x1 - x0, y1 - y0)
    ux, uy = (x1 - x0) / L, (y1 - y0) / L
    nx, ny = -uy, ux
    def half(t): return (w0 + (w1 - w0) * t ** 0.92) / 2
    out = []
    # Ridges get shorter towards the tip.
    k = 0.90
    tot = sum(k ** i for i in range(n))
    a = 0.0
    for i in range(n):
        b = a + k ** i / tot
        ta, tb = a, b - gap
        def pt(t, side):
            # The base is cut straight; every other edge is slanted.
            s = t + (0 if t == 0 else lean * side * half(t) / L)
            s = max(0.0, min(1.0, s))
            h = half(t) * side
            return x0 + ux * L * s + nx * h, y0 + uy * L * s + ny * h
        p = [pt(ta, -1), pt(tb, -1), pt(tb, 1), pt(ta, 1)]
        if i == n - 1:
            tip = (x1, y1)
            p = [pt(ta, -1), tip, pt(ta, 1)]
        # Soft edges: each side bulges a little, like a real ridge.
        if len(p) == 4:
            def bulge(q, r, side):
                mx, my = (q[0] + r[0]) / 2, (q[1] + r[1]) / 2
                return mx + nx * side * 0.55, my + ny * side * 0.55
            c1 = bulge(p[0], p[1], -1); c2 = bulge(p[2], p[3], 1)
            d = f"M{f(p[0][0])},{f(p[0][1])}Q{f(c1[0])},{f(c1[1])} {f(p[1][0])},{f(p[1][1])}L{f(p[2][0])},{f(p[2][1])}Q{f(c2[0])},{f(c2[1])} {f(p[3][0])},{f(p[3][1])}Z"
        else:
            d = "M" + "L".join(f"{f(x)},{f(y)}" for x, y in p) + "Z"
        out.append(d)
        a = b
    return out

def rrect(x, y, w, h, r):
    return f"M{f(x+r)},{f(y)}h{f(w-2*r)}q{f(r)},0 {f(r)},{f(r)}v{f(h-2*r)}q0,{f(r)} {f(-r)},{f(r)}h{f(-(w-2*r))}q{f(-r)},0 {f(-r)},{f(-r)}v{f(-(h-2*r))}q0,{f(-r)} {f(r)},{f(-r)}z"

INK = "#1E1A33"
TEAL, TEAL2, PEARL, AMBER, AMBER2 = "#17A398", "#7FE0D2", "#F6F2FF", "#F2A65A", "#C9772F"

def explorer(mono=False):
    s = []
    c = (lambda x: "#FFFFFF") if mono else (lambda x: x)
    # folder back with its tab
    s.append((c(AMBER2), "M32,47q0,-4.2 4.2,-4.2h8.2q2.4,0 3.9,1.9l2.4,3h21.1q4.2,0 4.2,4.2v14h-44z"))
    # the horn stands in the folder
    cols = [TEAL, TEAL2, TEAL, TEAL2, TEAL, TEAL2, PEARL]
    for i, d in enumerate(horn(52.5, 62, 62.5, 20.5, 19.5, 1.2, 7, 0.017, 0.46)):
        s.append((c(cols[i]), d))
    # folder front, wider at the top
    s.append((c(AMBER), "M32.4,57h43.2q3.3,0 2.9,3.2l-1.7,14.4q-0.5,4.1 -4.6,4.1h-36.4q-4.1,0 -4.6,-4.1l-1.7,-14.4q-0.4,-3.2 2.9,-3.2z"))
    return s

def text(mono=False):
    c = (lambda x: "#FFFFFF") if mono else (lambda x: x)
    s = []
    # the page
    s.append((c(PEARL), "M36,31q0,-4 4,-4h20.5l12.5,12.5v37.5q0,4 -4,4h-29q-4,0 -4,-4z"))
    if not mono: s.append(("#CFC6EA", "M60.5,27l12.5,12.5h-9.5q-3,0 -3,-3z"))
    line = "#B9AEDC" if not mono else None
    if line:
        for y, w in ((47.5, 20), (55, 15), (62.5, 9)): s.append((line, rrect(42, y, w, 3, 1.5)))
    cols = [AMBER, AMBER2, AMBER, AMBER2, AMBER, AMBER2, INK]
    # the horn writes: base at the top right, tip on the page
    if not mono:
        for i, d in enumerate(horn(79, 41.5, 56.5, 73.5, 9.2, 1.0, 7, 0.016, 0.40)): s.append((cols[i], d))
    return s

def vector(paths, size=108, w=108, tint=None):
    x = ['<?xml version="1.0" encoding="utf-8"?>', '<!-- Made by tools/design/app_icons.py -->', '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
         f'    android:width="{size}dp" android:height="{size}dp"', f'    android:viewportWidth="{w}" android:viewportHeight="{w}">']
    # A little smaller than the canvas allows, so the tip of the horn stays clear of round masks.
    x.append('    <group android:pivotX="54" android:pivotY="54" android:scaleX="0.92" android:scaleY="0.92">')
    for c, d in paths: x.append(f'        <path android:fillColor="{c}" android:pathData="{d}" />')
    x.append('    </group>')
    x.append('</vector>')
    return "\n".join(x) + "\n"

def svg(paths, bg, r, crop=True, size=512):
    vb = "14.9 14.9 78.2 78.2" if crop else "0 0 108 108"
    clip = f'<clipPath id="c"><rect x="14.9" y="14.9" width="78.2" height="78.2" rx="{r}"/></clipPath>' if crop else ""
    body = "".join(f'<path fill="{c}" d="{d}"/>' for c, d in paths)
    g = f'<g clip-path="url(#c)"><rect width="108" height="108" fill="{bg}"/>{body}</g>' if crop else f'<rect width="108" height="108" fill="{bg}"/>{body}'
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="{vb}">{clip}{g}</svg>'

def write(p, t):
    os.makedirs(os.path.dirname(p), exist_ok=True)
    open(p, "w").write(t)

BG_EXPLORER, BG_TEXT = "#231E3D", "#17A398"

def adaptive(bg, fg, mono):
    return f'''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/{bg}" />
    <foreground android:drawable="@drawable/{fg}" />
    <monochrome android:drawable="@drawable/{mono}" />
</adaptive-icon>
'''

def text_mono():
    """One colour: the page with the horn cut out of it."""
    page = "M36,31q0,-4 4,-4h20.5l12.5,12.5v37.5q0,4 -4,4h-29q-4,0 -4,-4z"
    hole = rrect(42, 47.5, 25, 3.4, 1.7) + rrect(42, 55.5, 18, 3.4, 1.7) + rrect(42, 63.5, 11, 3.4, 1.7)
    return page, hole

if __name__ == "__main__":
    write(f"{RES}/drawable/ic_launcher_foreground.xml", vector(explorer()))
    # one-colour version: folder front and horn only, so the shapes stay apart
    m = [p for i, p in enumerate(explorer(True)) if i != 0]
    write(f"{RES}/drawable/ic_launcher_mono.xml", vector(m))
    write(f"{RES}/drawable/ic_text_foreground.xml", vector(text()))
    page, hole = text_mono()
    write(f"{RES}/drawable/ic_text_mono.xml", vector([("#FFFFFF", page + hole)]).replace('android:pathData', 'android:fillType="evenOdd" android:pathData'))
    for n, a in (("ic_launcher", adaptive("ic_launcher_background", "ic_launcher_foreground", "ic_launcher_mono")), ("ic_text", adaptive("ic_text_background", "ic_text_foreground", "ic_text_mono"))):
        write(f"{RES}/mipmap-anydpi-v26/{n}.xml", a)
    os.makedirs(OUT, exist_ok=True)
    write(f"{OUT}/explorer.svg", svg(explorer(), BG_EXPLORER, 16))
    write(f"{OUT}/text.svg", svg(text(), BG_TEXT, 16))
    write(f"{OUT}/explorer-full.svg", svg(explorer(), BG_EXPLORER, 0))
    write(f"{OUT}/explorer-mono.svg", svg([("#D9D3EE", d) for _, d in m], "#3A3357", 36))
    write(f"{OUT}/text-mono.svg", svg([("#D9D3EE", page + hole)], "#3A3357", 36).replace("<path fill", '<path fill-rule="evenodd" fill'))
    print("ok")
