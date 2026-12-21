#!/usr/bin/env python3
"""Makes the files that the screenshots show: painted landscapes for photos, documents, music with covers, a video.
Usage: python3 tools/shots/make_seed.py OUT_DIR      (needs Pillow; ffmpeg is used when it is there)
Everything is drawn or written here, so nothing in the store pictures belongs to anyone else."""
import math, os, random, subprocess, sys, wave, struct, zipfile
from PIL import Image, ImageDraw, ImageFilter

OUT = sys.argv[1] if len(sys.argv) > 1 else "/tmp/shots-seed"
S = 2

def mix(a, b, t): return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))
def hexc(h): return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))

SKIES = [
    ("2b2d5b", "f29e7a", "ffd9a0"), ("16324f", "4f8fb8", "dfeef2"), ("3a1c4a", "d4507a", "ffb37a"), ("0f2b2e", "4fa39a", "f3e7c4"),
    ("1d2447", "5b6fb5", "f0c7d0"), ("5a8fc7", "a9d3ee", "fbf4e0"), ("241a3d", "7a4f9e", "f6b6a8"), ("234a3f", "8fbf8a", "f8f0c8"),
]

def ridge(w, base, amp, rnd, rough):
    ph = [rnd.random() * 6.28 for _ in range(6)]
    fr = [0.6, 1.3, 2.7, 5.1, 9.7, 19.0]
    am = [1, .55, .3, .16 * rough, .08 * rough, .05 * rough]
    return [base - amp * sum(a * math.sin(f * x / w * 6.28 + p) for a, f, p in zip(am, fr, ph)) for x in range(w + 1)]

def landscape(seed, w=1600, h=1200, night=False, sea=False):
    rnd = random.Random(seed)
    a, b, c = (hexc(x) for x in SKIES[seed % len(SKIES)])
    W, H = w, h
    im = Image.new("RGB", (W, H))
    d = ImageDraw.Draw(im)
    hor = int(H * (0.5 + rnd.random() * 0.14))
    for y in range(H):
        t = min(1.0, y / hor)
        d.line([(0, y), (W, y)], fill=mix(a, b, t * 2) if t < .5 else mix(b, c, (t - .5) * 2))
    # sun or moon with a soft glow
    sx, sy, sr = int(W * (0.2 + rnd.random() * 0.6)), int(hor * (0.45 + rnd.random() * 0.45)), int(H * (0.045 + rnd.random() * 0.03))
    glow = Image.new("L", (W // 4, H // 4), 0)
    ImageDraw.Draw(glow).ellipse([(sx - sr * 4) // 4, (sy - sr * 4) // 4, (sx + sr * 4) // 4, (sy + sr * 4) // 4], fill=110)
    glow = glow.filter(ImageFilter.GaussianBlur(sr // 3)).resize((W, H))
    im.paste(Image.new("RGB", (W, H), mix(c, (255, 255, 255), .5)), (0, 0), glow)
    d = ImageDraw.Draw(im)
    d.ellipse([sx - sr, sy - sr, sx + sr, sy + sr], fill=mix(c, (255, 255, 255), .75))
    # long thin clouds
    for _ in range(rnd.randint(2, 6)):
        cx, cy, cw = rnd.randint(0, W), rnd.randint(int(hor * .15), int(hor * .75)), rnd.randint(W // 8, W // 3)
        for k in range(4):
            y = cy + k * 9
            k2 = cw // 4; d.rounded_rectangle([cx - cw // 2 + rnd.randint(-k2, k2), y, cx + cw // 2 + rnd.randint(-k2, k2) + 8, y + 8], 4, fill=mix(b, c, .55 + k * .1))
    layers = 2 if sea else 5
    dark = mix(a, (10, 14, 24), .55)
    for i in range(layers):
        t = (i + 1) / layers
        base = hor + (H - hor) * (0.02 if sea else (i / layers) * .92) + (8 if sea else 0)
        ys = ridge(W, base, H * (0.035 + 0.05 * (1 - t if not sea else .5)), rnd, 1.4 if i < 2 else .7)
        d.polygon([(x, ys[x]) for x in range(0, W + 1, 2)] + [(W, H), (0, H)], fill=mix(mix(c, b, .5), dark, .25 + .75 * t))
        if i >= layers - 2 and not sea:
            col = mix(mix(c, b, .5), dark, min(1, .35 + .75 * t))
            for _ in range(46):
                x = rnd.randint(0, W - 1); y = ys[x] + 6; th = rnd.randint(26, 80) * (1.0 + t)
                for k in range(3):
                    yy = y - th * (.25 + k * .25); ww = th * (.34 - k * .09)
                    d.polygon([(x, yy - th * .3), (x - ww / 1.6, yy + th * .1), (x + ww / 1.6, yy + th * .1)], fill=col)
                d.rectangle([x - 2, y - th * .3, x + 2, y + 4], fill=col)
    if sea:
        top = int(hor + H * .06)
        for y in range(top, H):
            t = (y - top) / (H - top)
            d.line([(0, y), (W, y)], fill=mix(mix(c, b, .35), mix(a, dark, .4), t ** .7))
        for _ in range(420):
            y = int(top + (H - top) * rnd.random() ** 1.5); ln = int(10 + (y - top) * .28 * rnd.random())
            off = int(rnd.gauss(0, W * .07 + (y - top) * .16)); x = sx + off
            d.line([(x - ln, y), (x + ln, y)], fill=mix(c, (255, 255, 255), .35 if rnd.random() < .5 else .1), width=2)
    return im

def save(im, path, q=88):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    im.save(path, quality=q)

def text(path, s):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    open(path, "w", encoding="utf-8").write(s)

def tone(path, secs, f0):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    r = 22050
    with wave.open(path, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(r)
        w.writeframes(b"".join(struct.pack("<h", int(9000 * math.sin(6.283 * f0 * i / r) * min(1, i / 4000, (secs * r - i) / 4000))) for i in range(secs * r)))

def pdf(path, title, lines):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    esc = lambda s: s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
    c = f"BT /F2 24 Tf 60 770 Td ({esc(title)}) Tj ET\n0.09 0.64 0.60 rg 60 752 90 4 re f 0 g\n"
    y = 715
    for l in lines:
        c += f"BT /F1 11.5 Tf 60 {y} Td ({esc(l)}) Tj ET\n"; y -= 18
    objs = ["<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 6 0 R /Resources << /Font << /F1 4 0 R /F2 5 0 R >> >> >>",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>", "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold >>",
            f"<< /Length {len(c)} >>\nstream\n{c}endstream"]
    out = "%PDF-1.4\n"; pos = []
    for i, o in enumerate(objs): pos.append(len(out)); out += f"{i+1} 0 obj\n{o}\nendobj\n"
    x = len(out)
    out += f"xref\n0 {len(objs)+1}\n0000000000 65535 f \n" + "".join(f"{p:010d} 00000 n \n" for p in pos) + f"trailer << /Size {len(objs)+1} /Root 1 0 R >>\nstartxref\n{x}\n%%EOF\n"
    open(path, "w", encoding="latin-1").write(out)

def docx(path, title, paras):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    p = lambda s, st="": f'<w:p>{"<w:pPr><w:pStyle w:val=%r/></w:pPr>" % st if st else ""}<w:r><w:t xml:space="preserve">{s}</w:t></w:r></w:p>'.replace("'", '"')
    body = p(title, "Heading1") + "".join(p(x) for x in paras)
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("[Content_Types].xml", '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>')
        z.writestr("_rels/.rels", '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>')
        z.writestr("word/document.xml", f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>{body}</w:body></w:document>')

def xlsx(path, rows):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    def cell(r, c, v):
        ref = chr(65 + c) + str(r + 1)
        return f'<c r="{ref}"><v>{v}</v></c>' if isinstance(v, (int, float)) else f'<c r="{ref}" t="inlineStr"><is><t>{v}</t></is></c>'
    sheet = "".join(f'<row r="{r+1}">' + "".join(cell(r, c, v) for c, v in enumerate(row)) + "</row>" for r, row in enumerate(rows))
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("[Content_Types].xml", '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>')
        z.writestr("_rels/.rels", '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>')
        z.writestr("xl/workbook.xml", '<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Budget" sheetId="1" r:id="rId1"/></sheets></workbook>')
        z.writestr("xl/_rels/workbook.xml.rels", '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>')
        z.writestr("xl/worksheets/sheet1.xml", f'<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>{sheet}</sheetData></worksheet>')

def ffmpeg():
    try:
        import imageio_ffmpeg
        return imageio_ffmpeg.get_ffmpeg_exe()
    except Exception:
        from shutil import which
        return which("ffmpeg")

def main():
    n = 0
    for i in range(14): save(landscape(i * 7 + 1, sea=i % 3 == 1), f"{OUT}/DCIM/Camera/20261{i%2+1:01d}{i+1:02d}_1{i%10}4210.jpg".replace("20261", "20261")); n += 1
    for i in range(10): save(landscape(i * 5 + 3, sea=i % 2 == 0), f"{OUT}/Pictures/Lake trip/Lake {i+1}.jpg"); n += 1
    for i in range(4):
        im = Image.new("RGB", (1080, 2280), hexc(["f3f3fd", "18162c", "ffffff", "eef4f2"][i])); d = ImageDraw.Draw(im)
        for k in range(9): d.rounded_rectangle([60, 260 + k * 200, 1020 - (k * 97) % 300, 400 + k * 200], 36, fill=hexc(["e6e5f6", "302e4a", "eeeeee", "d8e6e2"][i]))
        save(im, f"{OUT}/Pictures/Screenshots/Screenshot_2026121{i}-09{i}512.png")
    root = f"{OUT}/Download"
    pdf(f"{root}/Boarding pass LHR.pdf", "Boarding pass", ["London Heathrow to Taipei Taoyuan", "14 January, 21:20", "Seat 32A, gate closes 21:00", "", "Please keep this until you arrive."])
    pdf(f"{root}/Invoice March.pdf", "Invoice 0312", ["Web design, March", "", "12 hours at 45.00        540.00", "Hosting                         18.00", "", "Total due                     558.00", "", "Thank you for your business."])
    pdf(f"{OUT}/Documents/House/Tenancy agreement.pdf", "Tenancy agreement", ["This agreement is made between the landlord and the tenant.", "", "1. The rent is due on the first day of each month.", "2. The deposit is held in a protected scheme."])
    docx(f"{OUT}/Documents/Work/Project proposal.docx", "Project proposal", ["A smaller, calmer website for the bakery, with the opening hours where people look for them.", "We start with the three pages that matter: what we bake, where we are, and how to order.", "Two weeks of design, two weeks of building, one week of tasting."])
    xlsx(f"{OUT}/Documents/Budget 2027.xlsx", [["Month", "Rent", "Food", "Travel", "Total"], ["January", 950, 310, 640, 1900], ["February", 950, 285, 60, 1295], ["March", 950, 300, 75, 1325], ["April", 950, 320, 180, 1450]])
    text(f"{OUT}/Documents/Recipes/Lemon cake.md", "# Lemon cake\n\n- [x] 200 g butter, soft\n- [x] 200 g sugar\n- [ ] 4 eggs\n- [ ] 2 lemons\n\nBake for **40 minutes** at 170 degrees.\n")
    text(f"{OUT}/Documents/Recipes/Dal.txt", "Dal\n\nRinse the lentils until the water runs clear.\n")
    text(f"{OUT}/Documents/Code/hello.py", 'from pathlib import Path\n\nTIDY = {".jpg": "Photos", ".pdf": "Papers"}\n\ndef tidy(folder: Path) -> int:\n    """Moves files into folders by type."""\n    moved = 0\n    for f in folder.iterdir():\n        target = TIDY.get(f.suffix.lower())\n        if target is None:\n            continue\n        (folder / target).mkdir(exist_ok=True)\n        f.rename(folder / target / f.name)\n        moved += 1\n    return moved\n\nif __name__ == "__main__":\n    print(tidy(Path.home() / "Downloads"), "files moved")\n')
    notes = f"{OUT}/Documents/Unicorn Notes"
    text(f"{notes}/Packing for Taipei.md", "# Packing for Taipei\n\n- [x] Passport\n- [x] Charger and adapter\n- [ ] Rain jacket\n- [ ] Camera\n\nThe night market is **ten minutes** from the hotel.\n")
    text(f"{notes}/Ideas.txt", "Ideas\n\nA lamp that dims with the sunset.\nA map of every bench in the park.\n")
    text(f"{notes}/Meeting, Tuesday.md", "# Meeting, Tuesday\n\nWho: Priya, Tom\n\n## Notes\n\n- Ship the new home page on Friday\n- Tom checks the photos\n")
    text(f"{notes}/Books to read.txt", "Books to read\n\n1. The one about bees\n2. The long one about whales\n")
    with zipfile.ZipFile(f"{root}/Wedding photos.zip", "w") as z:
        for i in range(6): z.write(f"{OUT}/Pictures/Lake trip/Lake {i+1}.jpg", f"Wedding photos/IMG_{i+1:04d}.jpg")
    for i in range(3): open(f"{root}/setup-old-{i+1}.tmp", "wb").write(os.urandom(700_000))
    # exact copies and a big file, so Tidy up has something to find
    for i in range(3): save(Image.open(f"{OUT}/Pictures/Lake trip/Lake {i+1}.jpg"), f"{root}/x.jpg"); os.replace(f"{root}/x.jpg", f"{root}/Lake {i+1} (1).jpg"); open(f"{root}/Lake {i+1} (1).jpg", "wb").write(open(f"{OUT}/Pictures/Lake trip/Lake {i+1}.jpg", "rb").read())
    f = ffmpeg()
    songs = [("Slow River", "The Lanterns", 220), ("Night Bus", "The Lanterns", 262), ("Paper Boats", "Ana Mello", 330), ("Rooftop", "Ana Mello", 196)]
    os.makedirs(f"{OUT}/Music", exist_ok=True)
    for i, (t, a, hz) in enumerate(songs):
        tone(f"{OUT}/Music/{t}.wav", 24 + i * 7, hz)
        if f:
            cov = f"{OUT}/cover{i}.jpg"; landscape(40 + i * 3, 600, 600, sea=i % 2 == 0).save(cov, quality=88)
            r = subprocess.run([f, "-y", "-loglevel", "error", "-i", f"{OUT}/Music/{t}.wav", "-i", cov, "-map", "0:a", "-map", "1:v", "-c:a", "libmp3lame", "-b:a", "96k", "-c:v", "copy", "-id3v2_version", "3", "-metadata", f"title={t}", "-metadata", f"artist={a}", "-metadata", "album=Harbour", "-disposition:v", "attached_pic", f"{OUT}/Music/{t}.mp3"])
            os.remove(cov)
            if r.returncode == 0: os.remove(f"{OUT}/Music/{t}.wav")
    if f:
        os.makedirs(f"{OUT}/Movies", exist_ok=True)
        for i, name in enumerate(("Birthday", "Train window")):
            still = f"{OUT}/still.jpg"; landscape(60 + i * 9, 1280, 720, sea=i == 1).save(still)
            subprocess.run([f, "-y", "-loglevel", "error", "-loop", "1", "-i", still, "-t", "12", "-vf", "zoompan=z='1+0.0008*on':d=300:s=1280x720:fps=25", "-c:v", "libx264", "-pix_fmt", "yuv420p", f"{OUT}/Movies/{name}.mp4"])
            os.remove(still)
    # Ages that look like a phone in use
    import time
    now = time.time(); rnd = random.Random(5)
    for d, _, fs in os.walk(OUT):
        for y in fs:
            p = os.path.join(d, y)
            days = {"Camera": rnd.random() * 45, "Lake trip": 20 + rnd.random(), "Screenshots": rnd.random() * 9, "Download": rnd.random() * 6, "Unicorn Notes": rnd.random() * 5}.get(os.path.basename(d), 3 + rnd.random() * 80)
            if y.endswith(".tmp") or y.startswith("setup"): days = 120
            os.utime(p, (now - days * 86400, now - days * 86400))
    print("made", sum(len(x) for _, _, x in os.walk(OUT)), "files,", sum(os.path.getsize(os.path.join(d, y)) for d, _, x in os.walk(OUT) for y in x) // 1000, "kB")

main()
