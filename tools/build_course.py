# -*- coding: utf-8 -*-
"""Validate tools/course_src.py and write the app's assets.

    python3 tools/build_course.py          # needs: pip install pypinyin

Writes app/src/main/assets/course.json and app/src/main/assets/hanzi.txt.
Exits non-zero on errors; prints tone differences from pypinyin as notes
(most are Taiwan readings or the marked tone changes of 一 / 不).
"""
import json
import os
import re
import sys
import unicodedata

sys.path.insert(0, os.path.dirname(__file__))
import course_src as C  # noqa: E402

from pypinyin import pinyin, Style  # noqa: E402
from pypinyin.pinyin_dict import pinyin_dict  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")

TONE_MARKS = {
    'ā': ('a', 1), 'á': ('a', 2), 'ǎ': ('a', 3), 'à': ('a', 4),
    'ē': ('e', 1), 'é': ('e', 2), 'ě': ('e', 3), 'è': ('e', 4),
    'ī': ('i', 1), 'í': ('i', 2), 'ǐ': ('i', 3), 'ì': ('i', 4),
    'ō': ('o', 1), 'ó': ('o', 2), 'ǒ': ('o', 3), 'ò': ('o', 4),
    'ū': ('u', 1), 'ú': ('u', 2), 'ǔ': ('u', 3), 'ù': ('u', 4),
    'ǖ': ('ü', 1), 'ǘ': ('ü', 2), 'ǚ': ('ü', 3), 'ǜ': ('ü', 4),
    'ń': ('n', 2), 'ň': ('n', 3), 'ǹ': ('n', 4), 'ḿ': ('m', 2),
}

errors = []
notes = []


def is_han(ch):
    cp = ord(ch)
    return 0x3400 <= cp <= 0x9FFF or 0x20000 <= cp <= 0x2FFFF or 0xF900 <= cp <= 0xFAFF


def split_tone(syl):
    """'zhōng' -> ('zhong', 1); 'ma' -> ('ma', 5)."""
    tone = 5
    out = []
    for ch in unicodedata.normalize('NFC', syl):
        if ch in TONE_MARKS:
            base, t = TONE_MARKS[ch]
            out.append(base)
            tone = t
        else:
            out.append(ch)
    return ''.join(out).lower(), tone


def numbered(syl):
    base, tone = split_tone(syl)
    return base.replace('ü', 'v') + str(tone)


# Valid toneless syllables, from pypinyin's dictionary.
VALID = set()
for cp, readings in pinyin_dict.items():
    for r in readings.split(','):
        b, _ = split_tone(r)
        VALID.add(b.replace('ü', 'v'))
VALID.update({'o', 'ye', 'a', 'ma', 'la', 'ne', 'ba', 'de', 'le', 'ge', 'zi', 'me', 'men'})


def parse_spec(spec, where):
    tokens = []
    for part in spec.split():
        if ':' not in part:
            tokens.append([part, ""])
            continue
        chars, py = part.split(':', 1)
        if not any(is_han(c) for c in chars):
            tokens.append([chars, py])  # Latin word such as LINE / Wi-Fi
            continue
        syls = py.split('-')
        han = [c for c in chars if is_han(c)]
        if len(han) != len(syls):
            errors.append(f"{where}: '{chars}' has {len(han)} characters but {len(syls)} syllables ({py})")
        for s in syls:
            b, _ = split_tone(s)
            if b.replace('ü', 'v') not in VALID:
                errors.append(f"{where}: unknown syllable '{s}' in {chars}")
        for c, s in zip(han, syls):
            options = pinyin(c, style=Style.TONE, heteronym=True)[0]
            bases = {split_tone(o)[0] for o in options}
            b, t = split_tone(s)
            if b not in bases:
                errors.append(f"{where}: {c} read '{s}' but dictionary has {options}")
            elif s not in options and t != 5:
                notes.append(f"{c} {s} (dict {'/'.join(options)})")
        tokens.append([chars, ' '.join(syls)])
    if not tokens:
        errors.append(f"{where}: empty spec")
    return tokens


def tokens_text(tokens):
    return ''.join(t[0] for t in tokens)


def main():
    items = {}
    out_items = []
    for it in C.ITEMS:
        if it['id'] in items:
            errors.append(f"duplicate item id {it['id']}")
        w = parse_spec(it['spec'], it['id'])
        items[it['id']] = it
        o = dict(id=it['id'], w=w, en=it['en'], pic=it['pic'])
        if not it['pq'] or not it['pic']:
            o['pq'] = False
        for k in ('note', 'reply_to', 'lit'):
            if it.get(k):
                o['reply' if k == 'reply_to' else k] = it[k]
        if it['accept']:
            o['accept'] = it['accept']
        out_items.append(o)
    for it in C.ITEMS:
        if it.get('reply_to') and it['reply_to'] not in items:
            errors.append(f"{it['id']}: reply_to {it['reply_to']} missing")

    seen_lessons = set()
    lesson_of = {}
    units = []
    for u in C.UNITS:
        lessons = []
        for l in u['lessons']:
            if l['id'] in seen_lessons:
                errors.append(f"duplicate lesson {l['id']}")
            seen_lessons.add(l['id'])
            for iid in l['items']:
                if iid not in items:
                    errors.append(f"{l['id']}: unknown item {iid}")
                if iid in lesson_of:
                    errors.append(f"{iid} is in {lesson_of[iid]} and {l['id']}")
                lesson_of[iid] = l['id']
            lo = dict(id=l['id'], title=l['title'], items=l['items'])
            if l.get('tip'):
                lo['tip'] = l['tip']
            lessons.append(lo)
        units.append(dict(id=u['id'], title=u['title'], subtitle=u['subtitle'], track=u['track'],
                          scene=u['scene'], color=u['color'], lessons=lessons, roleplays=u['roleplays']))
    for it in C.ITEMS:
        if it['id'] not in lesson_of:
            errors.append(f"item {it['id']} is in no lesson")

    rps = []
    rp_ids = {r['id'] for r in C.ROLEPLAYS}
    for u in C.UNITS:
        for r in u['roleplays']:
            if r not in rp_ids:
                errors.append(f"{u['id']}: unknown roleplay {r}")
    for r in C.ROLEPLAYS:
        cast_ids = {c['id'] for c in r['cast']}
        lines = []
        for i, ln in enumerate(r['lines']):
            where = f"{r['id']}#{i}"
            if ln['who'] == 'you':
                opts = [parse_spec(s, where) for s in ln['options']]
                lines.append(dict(who='you', en=ln['en'], options=opts, accept=ln['accept']))
            else:
                if ln['who'] not in cast_ids:
                    errors.append(f"{where}: unknown speaker {ln['who']}")
                lo = dict(who=ln['who'], w=parse_spec(ln['spec'], where), en=ln['en'])
                if ln.get('check'):
                    ck = ln['check']
                    if not (0 <= ck['answer'] < len(ck['options'])):
                        errors.append(f"{where}: bad check answer")
                    lo['check'] = ck
                lines.append(lo)
        rps.append(dict(id=r['id'], title=r['title'], unit=r['unit'], scene=r['scene'], setting=r['setting'],
                        cast=r['cast'], lines=lines))

    def word_list(specs, where):
        out = []
        for s in specs:
            ch, py = s.split(':')
            parse_spec(s, where)
            out.append([ch, py])
        return out

    course = dict(
        version=1,
        units=units,
        items=out_items,
        roleplays=rps,
        culture=[dict(pic=p, title=t, body=b) for p, t, b in C.CULTURE],
        hokkien=[dict(text=a, roman=b, sound=c, en=d, note=e) for a, b, c, d, e in C.HOKKIEN],
        tones=[dict(ch=a, py=b, tone=c, name=d, tip=e) for a, b, c, d, e in C.TONES],
        toneSets=[dict(title=a, subtitle=b, words=word_list(c, a)) for a, b, c in C.TONE_SETS],
        sandhi=[dict(title=a, body=b, examples=[list(x) for x in c]) for a, b, c in C.SANDHI],
        sounds=[dict(title=a, body=b, words=word_list(c, a)) for a, b, c in C.SOUNDS],
        accent=C.TAIWAN_ACCENT,
        funny=[dict(a=a, apy=b, aen=c, b=d, bpy=e, ben=f) for a, b, c, d, e, f in C.FUNNY_PAIRS],
    )
    for fp in C.FUNNY_PAIRS:
        for ch, py in ((fp[0], fp[1]), (fp[3], fp[4])):
            syls = re.findall(r"[a-zāáǎàēéěèīíǐìōóǒòūúǔùǖǘǚǜü]+", py)
            # funny pairs are written as joined words; split by known syllables count
            if len(ch) == 1 and len(syls) != 1:
                errors.append(f"funny pair {ch} {py}")

    if errors:
        print("ERRORS:")
        for e in errors:
            print("  " + e)
        sys.exit(1)

    os.makedirs(ASSETS, exist_ok=True)
    with open(os.path.join(ASSETS, 'course.json'), 'w', encoding='utf-8') as f:
        json.dump(course, f, ensure_ascii=False, separators=(',', ':'))

    # Character -> readings, course readings first.
    course_reading = {}

    def collect(tokens):
        for chars, py in tokens:
            han = [c for c in chars if is_han(c)]
            syls = py.split()
            if len(han) == len(syls):
                for c, s in zip(han, syls):
                    course_reading.setdefault(c, numbered(s))

    for o in out_items:
        collect(o['w'])
    for r in rps:
        for ln in r['lines']:
            if ln['who'] == 'you':
                for op in ln['options']:
                    collect(op)
            else:
                collect(ln['w'])
    lines = []
    for cp in sorted(pinyin_dict):
        if not (0x3400 <= cp <= 0x9FFF):
            continue
        ch = chr(cp)
        readings = []
        if ch in course_reading:
            readings.append(course_reading[ch])
        for r in pinyin_dict[cp].split(','):
            n = numbered(r)
            if n not in readings:
                readings.append(n)
        lines.append(ch + ':' + ','.join(readings))
    with open(os.path.join(ASSETS, 'hanzi.txt'), 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines) + '\n')

    n_lessons = sum(len(u['lessons']) for u in units)
    print(f"OK: {len(units)} units, {n_lessons} lessons, {len(out_items)} items, {len(rps)} roleplays, "
          f"{len(C.CULTURE)} culture tips, {len(lines)} characters in hanzi.txt")
    uniq = sorted(set(notes))
    print(f"{len(uniq)} tone notes (Taiwan readings / 一 不 changes):")
    print('  ' + '; '.join(uniq))


if __name__ == '__main__':
    main()
