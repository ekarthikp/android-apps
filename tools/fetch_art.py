# -*- coding: utf-8 -*-
"""Fetches Microsoft Fluent Emoji 3D art (MIT licence) for every picture the app uses,
writes small WebP drawables and a Kotlin lookup table, and composes the unit banners.

    pip install pillow regex
    python3 tools/fetch_art.py --emojibase PATH/TO/emojibase-data/en/data.json

Source: https://github.com/microsoft/fluentui-emoji (MIT). Cache: /tmp/fluent-cache.
"""
import argparse
import concurrent.futures as cf
import io
import json
import math
import os
import random
import re
import sys
import urllib.parse
import urllib.request

import regex
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res", "drawable-nodpi")
KT = os.path.join(ROOT, "app", "src", "main", "java", "com", "ekarthikp", "taipeitalk", "ui", "EmojiArt.kt")
CACHE = "/tmp/fluent-cache"
BASE = "https://raw.githubusercontent.com/microsoft/fluentui-emoji/main/assets/"

# Emoji used by the app's own screens (navigation, stats, practice cards, achievements…)
UI_EMOJI = [
    "🏮", "🎯", "💬", "🙂", "🔥", "⭐", "🧘", "✈️", "🔁", "💪", "👂", "🎭", "🎵", "🎧", "🔤", "🐢", "🪧", "🙊", "💡",
    "👑", "🎤", "📚", "🏅", "🎉", "🏆", "👍", "🔒", "🐣", "📆", "🗣️", "💎", "🏙️", "🎆", "⌛", "🔔", "🐻", "🥳", "🤔",
    "🤕", "🐞", "⚙️", "📖", "🖼️", "🎚️", "🙋", "🧳", "👀", "🤗", "😢", "🍀", "🧧", "🏝️", "👋", "🙏", "😊", "📣",
    "✅", "❌", "⏭️", "🎊", "🌏", "🔊", "🛕", "☕", "👵", "🗺️",
]

BANNERS = {
    # key: (gradient top, gradient bottom, hero, [others])
    "skyline": ("#2B2E6E", "#F07B5A", "🏙️", ["✈️", "🧋", "🏮"]),
    "greet": ("#FFB199", "#FF6F61", "👋", ["💬", "😊", "🙏"]),
    "me": ("#6A8DFF", "#4A63D9", "🧳", ["✈️", "🌏", "🎫"]),
    "family": ("#F78FB3", "#D9488F", "🏡", ["🫂", "❤️", "🍵"]),
    "door": ("#FFB347", "#F26B3A", "🚪", ["🎁", "🏮", "🍎"]),
    "money": ("#43C6AC", "#1E8C7E", "💵", ["🪙", "💳", "🧾"]),
    "dinner": ("#FF8A65", "#D84315", "🍲", ["🥟", "🥢", "🍚"]),
    "questions": ("#B28DFF", "#7B4FD6", "❓", ["💭", "☕", "🛋️"]),
    "boba": ("#8E5BC9", "#4A2545", "🧋", ["🏮", "🍢", "🥭"]),
    "mrt": ("#4FACFE", "#1A6FD1", "🚇", ["🚕", "🗺️", "🎫"]),
    "store": ("#5ED6A0", "#1E9E6A", "🏪", ["🍱", "🛍️", "🧾"]),
    "chat": ("#FFC46B", "#F28C28", "☔", ["⛅", "🎤", "☕"]),
    "clock": ("#7F8CFF", "#4A55C9", "⏰", ["📅", "🍿", "🎬"]),
    "newyear": ("#1E2A5A", "#0B1026", "🎆", ["🎇", "🥂", "🎉"]),
    "help": ("#5CC6D0", "#2A7F8C", "💊", ["🏥", "📱", "🧭"]),
}


def is_emoji_char(ch):
    o = ord(ch)
    return (0x1F000 <= o <= 0x1FAFF or 0x2600 <= o <= 0x27BF or 0x2300 <= o <= 0x23FF or 0x2B00 <= o <= 0x2BFF
            or o in (0x200D, 0xFE0F, 0x20E3))


def clusters(s):
    return [g for g in regex.findall(r"\X", s) if g.strip()]


def hexname(cluster):
    cps = [f"{ord(c):x}" for c in cluster if ord(c) != 0xFE0F]
    return "fx_" + "_".join(cps)


def candidates(label):
    out = []
    for lab0 in label if isinstance(label, list) else [label]:
        for lab in {lab0, lab0.replace("’", "'"), lab0.replace("’", "")}:
            base = re.sub(r"[:,!.()“”]", "", lab).strip()
            base = re.sub(r"\s+", " ", base)
            if not base:
                continue
            for folder in dict.fromkeys([base[0].upper() + base[1:], base[0].upper() + base[1:].lower()]):
                stem = folder.lower().replace(" ", "_")
                for fl in dict.fromkeys([stem, stem.replace("-", "_"), stem.replace("'", "").replace("’", "")]):
                    out.append(f"{folder}/3D/{fl}_3d.png")
                    out.append(f"{folder}/Default/3D/{fl}_3d_default.png")
    return list(dict.fromkeys(out))


def fetch(path):
    os.makedirs(CACHE, exist_ok=True)
    local = os.path.join(CACHE, path.replace("/", "__"))
    if os.path.exists(local):
        with open(local, "rb") as fh:
            data = fh.read()
        return data if data else None
    url = BASE + urllib.parse.quote(path)
    try:
        with urllib.request.urlopen(url, timeout=30) as r:
            data = r.read()
    except Exception:
        data = b""
    with open(local, "wb") as fh:
        fh.write(data)
    return data or None


def find_art(cluster, labels):
    import unicodedata
    names = []
    e = labels.get(cluster) or labels.get(cluster.replace("\ufe0f", "")) or labels.get(cluster + "\ufe0f")
    if e:
        names.append(e)
    core = cluster.replace("\ufe0f", "")
    if len(core) == 1:
        try:
            names.append(unicodedata.name(core).lower())
        except ValueError:
            pass
    names += EXTRA_NAMES.get(cluster, [])
    if not names:
        return None, None
    for cand in candidates(names):
        data = fetch(cand)
        if data:
            return cand, data
    return names[0], None


EXTRA_NAMES = {
    "👫": ["woman and man holding hands", "man and woman holding hands"],
    "💑": ["couple with heart", "couple with heart woman man"],
    "🌏": ["globe showing asia-australia", "globe showing asia australia"],
    "🕐": ["one o’clock", "one oclock"],
    "🕒": ["three o’clock", "three oclock"],
}


def gradient(w, h, top, bottom):
    t = Image.new("RGB", (1, 2))
    t.putpixel((0, 0), tuple(int(top[i:i + 2], 16) for i in (1, 3, 5)))
    t.putpixel((0, 1), tuple(int(bottom[i:i + 2], 16) for i in (1, 3, 5)))
    return t.resize((w, h), Image.BILINEAR).convert("RGBA")


def place(canvas, img, cx, cy, size, angle=0, shadow=True):
    im = img.resize((size, size), Image.LANCZOS)
    if angle:
        im = im.rotate(angle, resample=Image.BICUBIC, expand=True)
    if shadow:
        a = im.split()[3]
        sh = Image.new("RGBA", im.size, (0, 0, 0, 0))
        sh.putalpha(a.point(lambda v: int(v * 0.35)))
        sh = sh.filter(ImageFilter.GaussianBlur(size * 0.06))
        canvas.alpha_composite(sh, (int(cx - im.width / 2 + size * 0.03), int(cy - im.height / 2 + size * 0.08)))
    canvas.alpha_composite(im, (int(cx - im.width / 2), int(cy - im.height / 2)))


def banner(key, spec, art):
    top, bottom, hero, others = spec
    W, H = 720, 400
    c = gradient(W, H, top, bottom)
    rnd = random.Random(key)
    # soft decorative circles on their own layer, blended in
    deco = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(deco)
    for _ in range(7):
        r = rnd.randint(40, 130)
        x, y = rnd.randint(-40, W + 40), rnd.randint(-40, H + 40)
        d.ellipse([x - r, y - r, x + r, y + r], fill=(255, 255, 255, rnd.randint(12, 26)))
    for _ in range(18):
        r = rnd.randint(3, 7)
        x, y = rnd.randint(0, W), rnd.randint(0, H)
        d.ellipse([x - r, y - r, x + r, y + r], fill=(255, 255, 255, rnd.randint(40, 90)))
    c.alpha_composite(deco)
    glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.ellipse([W * 0.5 - 190, H * 0.5 - 190, W * 0.5 + 190, H * 0.5 + 190], fill=(255, 255, 255, 70))
    c.alpha_composite(glow.filter(ImageFilter.GaussianBlur(60)))
    spots = [(170, 120, 120, -12), (575, 110, 110, 10), (600, 300, 96, -6)]
    for (x, y, s, a), emo in zip(spots, others):
        img = art.get(emo)
        if img is not None:
            place(c, img, x, y, s, a)
    img = art.get(hero)
    if img is not None:
        place(c, img, W * 0.5, H * 0.52, 250)
    return c.convert("RGB")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--emojibase", required=True)
    args = ap.parse_args()

    data = json.load(open(args.emojibase, encoding="utf-8"))
    labels = {}
    for e in data:
        labels[e["emoji"]] = e["label"]
        for s in e.get("skins") or []:
            labels[s["emoji"]] = s["label"]

    course = json.load(open(os.path.join(ROOT, "app", "src", "main", "assets", "course.json"), encoding="utf-8"))
    pics = set(UI_EMOJI)
    # Every emoji-only string literal in the Kotlin UI code also gets art.
    src_root = os.path.join(ROOT, "app", "src", "main", "java")
    for dirpath, _, files in os.walk(src_root):
        for fn in files:
            if not fn.endswith(".kt") or fn == "EmojiArt.kt":
                continue
            text = open(os.path.join(dirpath, fn), encoding="utf-8").read()
            for lit in re.findall(r'"([^"\\\n]{1,16})"', text):
                if all(is_emoji_char(ch) for ch in lit) and any(ord(ch) >= 0x2300 for ch in lit):
                    pics.add(lit)
    for it in course["items"]:
        if it.get("pic"):
            pics.add(it["pic"])
    for t in course["culture"]:
        pics.add(t["pic"])
    for r in course["roleplays"]:
        for c in r["cast"]:
            pics.add(c["emoji"])
    for spec in BANNERS.values():
        pics.add(spec[2])
        pics.update(spec[3])

    singles = sorted({g for p in pics for g in clusters(p)})
    print(f"{len(pics)} picture strings, {len(singles)} distinct emoji")
    found, missing = {}, []
    with cf.ThreadPoolExecutor(12) as ex:
        for g, (path, blob) in zip(singles, ex.map(lambda g: find_art(g, labels), singles)):
            if blob:
                found[g] = blob
            else:
                missing.append((g, path))
    print(f"found {len(found)}, missing {len(missing)}: " + " ".join(f"{g}({p})" for g, p in missing))

    os.makedirs(RES, exist_ok=True)
    for f in os.listdir(RES):
        if f.startswith("fx_") or f.startswith("scene_"):
            os.remove(os.path.join(RES, f))
    art_imgs = {}
    names = {}
    for g, blob in found.items():
        im = Image.open(io.BytesIO(blob)).convert("RGBA")
        art_imgs[g] = im
        name = hexname(g)
        names[g] = name
        small = im.resize((144, 144), Image.LANCZOS)
        small.save(os.path.join(RES, name + ".webp"), "WEBP", quality=90, method=6)

    drawable = os.path.join(ROOT, "app", "src", "main", "res", "drawable")
    for key, spec in BANNERS.items():
        old = os.path.join(drawable, f"scene_{key}.xml")
        if os.path.exists(old):
            os.remove(old)
        banner(key, spec, art_imgs).save(os.path.join(RES, f"scene_{key}.webp"), "WEBP", quality=86, method=6)

    # Kotlin lookup: whole picture string -> drawable ids (only when every part has art)
    entries = []
    for p in sorted(pics):
        parts = clusters(p)
        if parts and all(g in names for g in parts):
            ids = ", ".join(f"R.drawable.{names[g]}" for g in parts)
            entries.append(f'        put("{p}", intArrayOf({ids}))')
    kt = [
        "package com.ekarthikp.taipeitalk.ui",
        "",
        "import com.ekarthikp.taipeitalk.R",
        "",
        "// Generated by tools/fetch_art.py — Microsoft Fluent Emoji 3D (MIT licence).",
        "object EmojiArt {",
        "    private val map: Map<String, IntArray> = buildMap {",
        *entries,
        "    }",
        "",
        "    /** Drawable ids for a picture string, or null if it should be drawn as text. */",
        "    fun ids(pic: String): IntArray? = map[pic] ?: map[pic.replace(\"\\uFE0F\", \"\")]",
        "}",
        "",
    ]
    with open(KT, "w", encoding="utf-8") as fh:
        fh.write("\n".join(kt))
    total = sum(os.path.getsize(os.path.join(RES, f)) for f in os.listdir(RES))
    print(f"wrote {len(names)} emoji drawables + {len(BANNERS)} banners ({total // 1024} KB), {len(entries)} lookup entries")


if __name__ == "__main__":
    sys.exit(main())
