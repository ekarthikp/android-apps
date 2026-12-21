#!/usr/bin/env python3
"""Makes the pictures for the Play Store page: icon, feature graphic and phone screenshots.
Usage: python3 tools/play/pictures.py SHOTS_DIR OUT_DIR      (SHOTS_DIR: what tools/ci_screens.sh unpacked)
Needs Playwright and Chrome. The horn from the app runs through all the screenshots, thick at the first, its tip at the last."""
import base64, os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "../design"))
import app_icons
from playwright.sync_api import sync_playwright

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "../.."))
SHOTS, OUT = os.path.abspath(sys.argv[1]), os.path.abspath(sys.argv[2])
FONT = os.path.join(ROOT, "app/src/main/res/font")
BG, PANEL, INK, MUTE, LINE = "#18162C", "#23213A", "#EFEFF9", "#A7A7BD", "#3B3A53"
TEAL, BLUE, VIOLET, PINK, AMBER = "#4DC7BC", "#93BBFF", "#C9A6F2", "#F79DBB", "#F2A65A"
W, H = 1080, 1920

# file, caption, second line. A list of files shows several phones.
PAGES = [
    ("01-home", "All your files on one calm page", "How much room is left, what just came in, where things are"),
    ("12-photos", "Photos first, names later", "A wall of pictures, newest at the top"),
    ("14-search", "Search the way you talk", "“photos this month”, “videos over 500 mb”"),
    ("25-swipe-2", "Swipe to make room", "Keep or bin, one at a time. It can all be undone"),
    (["20-studio-1-blueprint", "20-studio-2-bubblegum", "20-studio-3-matcha"], "Any colour you like", "18 palettes, or make your own from a photo"),
    ("62-note-ticked", "Notes and code, built in", "Unicorn Text is its own app with its own icon"),
    ("73-book-chapter", "Opens books, PDFs and Office files", "And remembers the page you were on"),
    ("56-drive-in", "Plug in a drive and it’s there", "SD cards, USB sticks and hard disks"),
]

def horn_path(w, h, n, i, gap):
    """One ridge, the same shape as Horn.kt draws."""
    lean2 = (w / n) * 0.55 * 2
    w2, thick, thin, mid = w - lean2, h * 0.86, max(h * 0.09, 2), h / 2
    pitch = w2 / n
    def hh(x): return (thick - thin) * max(0, 1 - x / w2) ** 0.8 + thin
    x0, x1 = i * pitch, (i + 1) * pitch
    h0, h1 = hh(x0), hh(x1)
    lean = pitch * 0.55
    a, b = lean * (h0 / thick), lean * (h1 / thick)
    l, r = x0 + gap / 2 + lean, x1 - gap / 2 + lean
    bulge = max(0.6, h0 * 0.045)
    m = (l + r) / 2
    return (f"M{l+a:.1f},{mid-h0/2:.1f}Q{m+a:.1f},{mid-h0/2-bulge:.1f} {r+b:.1f},{mid-h1/2:.1f}Q{r+lean*.1:.1f},{mid:.1f} {r-b:.1f},{mid+h1/2:.1f}"
            f"Q{m-a:.1f},{mid+h0/2+bulge:.1f} {l-a:.1f},{mid+h0/2:.1f}Q{l+lean*.1:.1f},{mid:.1f} {l+a:.1f},{mid-h0/2:.1f}Z")

def mix(a, b, t):
    x = [int(a[i:i + 2], 16) for i in (1, 3, 5)]; y = [int(b[i:i + 2], 16) for i in (1, 3, 5)]
    return "#%02X%02X%02X" % tuple(round(p + (q - p) * t) for p, q in zip(x, y))

def horn(w, h, n, gap, colours, style=""):
    out = []
    for i in range(n):
        t = i / max(1, n - 1) * (len(colours) - 1)
        k = min(int(t), len(colours) - 2)
        out.append(f'<path fill="{mix(colours[k], colours[k + 1], t - k)}" d="{horn_path(w, h, n, i, gap)}"/>')
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}" style="{style}">' + "".join(out) + "</svg>"

CSS = f"""
@font-face{{font-family:Gabarito;font-weight:800;src:url('file://{FONT}/gabarito_800.ttf')}}
@font-face{{font-family:Gabarito;font-weight:700;src:url('file://{FONT}/gabarito_700.ttf')}}
@font-face{{font-family:Atkinson;font-weight:400;src:url('file://{FONT}/atkinson_400.ttf')}}
@font-face{{font-family:Atkinson;font-weight:600;src:url('file://{FONT}/atkinson_600.ttf')}}
*{{box-sizing:border-box;margin:0}} body{{background:{BG};color:{INK};overflow:hidden}}
.page{{position:relative;overflow:hidden;background:{BG}}}
h1{{font:800 96px/1.0 Gabarito;letter-spacing:-.025em;text-wrap:balance}}
.sub{{font:400 40px/1.3 Atkinson;color:{MUTE};text-wrap:balance}}
.phone{{position:absolute;border-radius:74px;background:#0B0A16;padding:14px;box-shadow:0 0 0 2px {LINE}}}
.phone div{{position:relative;border-radius:60px;overflow:hidden}}
.phone img{{display:block;width:100%}}
.bar{{position:absolute;left:0;right:0;top:0;display:flex;justify-content:space-between;align-items:center;font:600 26px Atkinson;border-radius:0!important}}
"""

def status(img, width):
    """A clean status bar over the emulator's own."""
    from PIL import Image
    im = Image.open(img).convert("RGB")
    c = im.getpixel((540, 12))
    dark = sum(c) < 380
    fg = "#F2F2FA" if dark else "#1C1B32"
    h = round(125 / 1080 * width)
    icons = f'<svg width="86" height="30" viewBox="0 0 86 30"><path fill="{fg}" d="M17 25 3 10.5a20 20 0 0 1 28 0z"/><rect x="50" y="4" width="26" height="21" rx="5" fill="none" stroke="{fg}" stroke-width="2.6"/><rect x="54" y="8" width="18" height="13" rx="2" fill="{fg}"/><rect x="78" y="10" width="3" height="9" rx="1.5" fill="{fg}"/></svg>'
    return f'<div class="bar" style="height:{h}px;padding:10px 38px 0 44px;background:rgb{c};color:{fg}"><span>9:30</span>{icons}</div>'

def phone(name, width, style):
    f = os.path.join(SHOTS, name + ".png")
    return f'<div class="phone" style="width:{width}px;{style}"><div><img src="file://{f}">{status(f, width - 28)}</div></div>'

def page_html(i, page):
    files, cap, sub = page
    n = len(PAGES)
    whole = horn(W * n, 1000, 8 * n, 22, [TEAL, TEAL, BLUE, VIOLET, PINK, AMBER, AMBER], f"position:absolute;left:{-W * i}px;top:760px;opacity:.95")
    if isinstance(files, list):
        a, b, c = files
        phones = phone(a, 560, "left:-90px;top:640px;transform:rotate(-7deg)") + phone(c, 560, "left:610px;top:640px;transform:rotate(7deg)") + phone(b, 600, "left:240px;top:520px")
    else:
        phones = phone(files, 780, "left:150px;top:510px")
    return f'<style>{CSS}</style><div class="page" style="width:{W}px;height:{H}px">{whole}<div style="position:absolute;left:84px;right:84px;top:96px"><h1>{cap}</h1><p class="sub" style="margin-top:26px">{sub}</p></div>{phones}</div>'

def feature_html():
    icon = "".join(f'<path fill="{c}" d="{d}"/>' for c, d in app_icons.explorer())
    h = horn(1500, 560, 26, 11, [TEAL, TEAL, BLUE, VIOLET, PINK, AMBER], "position:absolute;left:-60px;top:170px;transform:rotate(-9deg)")
    return f'''<style>{CSS}</style><div class="page" style="width:1024px;height:500px">{h}
      <div style="position:absolute;inset:0;background:linear-gradient(180deg,{BG} 0,{BG} 40%,rgba(24,22,44,0) 66%)"></div>
      <div style="position:absolute;left:64px;top:52px;display:flex;align-items:center;gap:30px">
        <svg width="132" height="132" viewBox="28 16 52 66">{icon}</svg>
        <div><h1 style="font-size:92px">Unicorn</h1><p class="sub" style="font-size:33px;color:{INK};margin-top:12px">Files, notes and books. No ads, no internet.</p></div>
      </div></div>'''

def main():
    os.makedirs(OUT, exist_ok=True)
    with sync_playwright() as p:
        b = p.chromium.launch(executable_path="/usr/bin/google-chrome", args=["--allow-file-access-from-files"])
        tmp = os.path.join(OUT, "_page.html")
        def snap(html, w, h, out):
            open(tmp, "w", encoding="utf-8").write('<!doctype html><meta charset="utf-8">' + html)
            pg = b.new_page(viewport={"width": w, "height": h})
            pg.goto("file://" + tmp); pg.evaluate("document.fonts.ready"); pg.wait_for_timeout(200)
            pg.screenshot(path=out); pg.close()
        snap(f'<style>body{{margin:0}}</style>{app_icons.svg(app_icons.explorer(), app_icons.BG_EXPLORER, 0)}', 512, 512, f"{OUT}/icon-512.png")
        snap(feature_html(), 1024, 500, f"{OUT}/feature-1024x500.png")
        for i, page in enumerate(PAGES):
            files = page[0] if isinstance(page[0], list) else [page[0]]
            if any(not os.path.exists(os.path.join(SHOTS, f + ".png")) for f in files): print("no picture for", files); continue
            snap(page_html(i, page), W, H, f"{OUT}/screen-{i + 1}.png")
        os.remove(tmp)
        b.close()
    # No see-through pixels: the Play Console refuses them in the feature graphic.
    from PIL import Image
    for f in sorted(os.listdir(OUT)):
        if f.endswith(".png"): im = Image.open(os.path.join(OUT, f)).convert("RGB"); im.save(os.path.join(OUT, f)); print(f, im.size, os.path.getsize(os.path.join(OUT, f)) // 1000, "kB")

main()
