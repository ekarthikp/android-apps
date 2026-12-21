#!/usr/bin/env python3
"""Writes a deterministic set of awkward files for the crash robot.

Usage: python3 tools/robot/make_seed.py <dir>

Everything goes under <dir>/RobotSeed (removed and rebuilt each run). Pure standard library.
The same input always gives the same bytes: fixed seeds for random data and fixed timestamps
inside zip, tar and gzip files. Total size stays around 25 MB.
"""
import base64
import gzip
import io
import json
import math
import os
import random
import shutil
import struct
import sys
import tarfile
import time
import warnings
import wave
import zipfile
import zlib

ZIP_DATE = (2024, 1, 2, 3, 4, 6)
TAR_MTIME = 1704164646  # 2024-01-02 03:04:06 UTC

LOREM = (
    "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor "
    "incididunt ut labore et dolore magna aliqua. Ut enim ad minim veniam, quis nostrud "
    "exercitation ullamco laboris nisi ut aliquip ex ea commodo consequat."
)


class Seed:
    def __init__(self, root):
        self.root = root
        self.files = 0
        self.bytes = 0

    def path(self, rel):
        p = os.path.join(self.root, rel)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        return p

    def write(self, rel, data):
        if isinstance(data, str):
            data = data.encode("utf-8")
        with open(self.path(rel), "wb") as f:
            f.write(data)
        self.files += 1
        self.bytes += len(data)


# ---------------------------------------------------------------- helpers

def zip_bytes(entries, compress=zipfile.ZIP_DEFLATED):
    """entries: list of (name, bytes or str). Names are kept exactly, repeats included."""
    buf = io.BytesIO()
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")  # "Duplicate name" is the point of one test zip
        with zipfile.ZipFile(buf, "w", compress) as z:
            for name, data in entries:
                info = zipfile.ZipInfo(name, date_time=ZIP_DATE)
                info.compress_type = compress
                info.external_attr = (0o40755 << 16 | 0x10) if name.endswith("/") else (0o100644 << 16)
                z.writestr(info, data if not isinstance(data, str) else data.encode("utf-8"))
    return buf.getvalue()


def png_bytes(w, h):
    def chunk(kind, body):
        c = struct.pack(">I", zlib.crc32(kind + body) & 0xFFFFFFFF)
        return struct.pack(">I", len(body)) + kind + body + c

    rows = bytearray()
    for y in range(h):
        rows.append(0)  # filter: none
        for x in range(w):
            rows += bytes(((x * 255) // max(1, w - 1), (y * 255) // max(1, h - 1), 128))
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)  # 8-bit RGB
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(bytes(rows), 9)) + chunk(b"IEND", b"")


def bmp_bytes(w, h):
    row_size = (w * 3 + 3) & ~3
    pixels = bytearray()
    for y in range(h - 1, -1, -1):  # bottom-up
        row = bytearray()
        for x in range(w):
            row += bytes((255 - (x * 255) // max(1, w - 1), (y * 255) // max(1, h - 1), 60))  # B, G, R
        row += b"\x00" * (row_size - len(row))
        pixels += row
    header = struct.pack("<IiiHHIIiiII", 40, w, h, 1, 24, 0, len(pixels), 2835, 2835, 0, 0)
    file_header = struct.pack("<2sIHHI", b"BM", 14 + 40 + len(pixels), 0, 0, 14 + 40)
    return file_header + header + bytes(pixels)


def pdf_bytes(text):
    stream = ("BT /F1 24 Tf 72 720 Td (%s) Tj ET" % text).encode("latin-1")
    objs = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R "
        b"/Resources << /Font << /F1 5 0 R >> >> >>",
        b"<< /Length " + str(len(stream)).encode() + b" >>\nstream\n" + stream + b"\nendstream",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    ]
    out = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = []
    for i, body in enumerate(objs, 1):
        offsets.append(len(out))
        out += b"%d 0 obj\n" % i + body + b"\nendobj\n"
    xref = len(out)
    out += b"xref\n0 %d\n" % (len(objs) + 1)
    out += b"0000000000 65535 f \n"
    for off in offsets:
        out += b"%010d 00000 n \n" % off
    out += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (len(objs) + 1, xref)
    return bytes(out)


def wav_bytes(seconds=0.5, rate=8000, freq=440.0):
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        frames = b"".join(
            struct.pack("<h", int(12000 * math.sin(2 * math.pi * freq * i / rate)))
            for i in range(int(seconds * rate))
        )
        w.writeframes(frames)
    return buf.getvalue()


CT_HEAD = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
RELS_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
OFFICE_DOC = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"


def root_rels(target):
    return (CT_HEAD + '<Relationships xmlns="%s"><Relationship Id="rId1" Type="%s" Target="%s"/></Relationships>'
            % (RELS_NS, OFFICE_DOC, target))


def docx_bytes():
    ct = (CT_HEAD + '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
          '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
          '<Default Extension="xml" ContentType="application/xml"/>'
          '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'
          '</Types>')
    doc = (CT_HEAD + '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>'
           '<w:p><w:r><w:t>Robot seed document</w:t></w:r></w:p>'
           '<w:p><w:r><w:t xml:space="preserve">Tab:</w:t></w:r><w:r><w:tab/><w:t>after tab &amp; ampersand</w:t></w:r></w:p>'
           '<w:p><w:r><w:t>Line one</w:t><w:br/><w:t>Line two</w:t></w:r></w:p>'
           '<w:tbl><w:tr><w:tc><w:p><w:r><w:t>A1</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>B1</w:t></w:r></w:p></w:tc></w:tr></w:tbl>'
           '<w:p/><w:p><w:r><w:t>Unicode: éè 中文 \U0001F984</w:t></w:r></w:p>'
           '</w:body></w:document>')
    return zip_bytes([("[Content_Types].xml", ct), ("_rels/.rels", root_rels("word/document.xml")),
                      ("word/document.xml", doc)])


def xlsx_bytes():
    sheet_ct = "application/vnd.openxmlformats-officedocument.spreadsheetml"
    ct = (CT_HEAD + '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
          '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
          '<Default Extension="xml" ContentType="application/xml"/>'
          '<Override PartName="/xl/workbook.xml" ContentType="%s.sheet.main+xml"/>'
          '<Override PartName="/xl/worksheets/sheet1.xml" ContentType="%s.worksheet+xml"/>'
          '<Override PartName="/xl/worksheets/sheet2.xml" ContentType="%s.worksheet+xml"/>'
          '<Override PartName="/xl/sharedStrings.xml" ContentType="%s.sharedStrings+xml"/>'
          '</Types>') % (sheet_ct, sheet_ct, sheet_ct, sheet_ct)
    ns = 'xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"'
    rns = 'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"'
    wb = (CT_HEAD + '<workbook %s %s><sheets>'
          '<sheet name="Numbers" sheetId="1" r:id="rId1"/><sheet name="Empty &amp; odd" sheetId="2" r:id="rId2"/>'
          '</sheets></workbook>') % (ns, rns)
    ws_type = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet"
    ss_type = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings"
    wb_rels = (CT_HEAD + '<Relationships xmlns="%s">'
               '<Relationship Id="rId1" Type="%s" Target="worksheets/sheet1.xml"/>'
               '<Relationship Id="rId2" Type="%s" Target="worksheets/sheet2.xml"/>'
               '<Relationship Id="rId3" Type="%s" Target="sharedStrings.xml"/>'
               '</Relationships>') % (RELS_NS, ws_type, ws_type, ss_type)
    shared = (CT_HEAD + '<sst %s count="3" uniqueCount="3"><si><t>Name</t></si><si><t>Value</t></si>'
              '<si><r><t>rich </t></r><r><t>text ü</t></r></si></sst>') % ns
    rows = ['<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>']
    for i in range(2, 40):
        rows.append('<row r="%d"><c r="A%d" t="inlineStr"><is><t>item %d</t></is></c><c r="B%d"><v>%d</v></c>'
                    '<c r="D%d" t="b"><v>%d</v></c></row>' % (i, i, i, i, i * 7, i, i % 2))
    rows.append('<row r="45"><c r="A45" t="s"><v>2</v></c><c r="AB45" t="s"><v>99</v></c></row>')
    sheet1 = CT_HEAD + '<worksheet %s><sheetData>%s</sheetData></worksheet>' % (ns, "".join(rows))
    sheet2 = CT_HEAD + '<worksheet %s><sheetData/></worksheet>' % ns
    return zip_bytes([("[Content_Types].xml", ct), ("_rels/.rels", root_rels("xl/workbook.xml")),
                      ("xl/workbook.xml", wb), ("xl/_rels/workbook.xml.rels", wb_rels),
                      ("xl/sharedStrings.xml", shared), ("xl/worksheets/sheet1.xml", sheet1),
                      ("xl/worksheets/sheet2.xml", sheet2)])


def pptx_bytes():
    pml = "application/vnd.openxmlformats-officedocument.presentationml"
    ct = (CT_HEAD + '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
          '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
          '<Default Extension="xml" ContentType="application/xml"/>'
          '<Override PartName="/ppt/presentation.xml" ContentType="%s.presentation.main+xml"/>'
          '<Override PartName="/ppt/slides/slide1.xml" ContentType="%s.slide+xml"/>'
          '<Override PartName="/ppt/slides/slide2.xml" ContentType="%s.slide+xml"/>'
          '<Override PartName="/ppt/slides/slide10.xml" ContentType="%s.slide+xml"/>'
          '</Types>') % (pml, pml, pml, pml)
    p_ns = ('xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" '
            'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" '
            'xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"')
    pres = (CT_HEAD + '<p:presentation %s><p:sldIdLst><p:sldId id="256" r:id="rId1"/><p:sldId id="257" r:id="rId2"/>'
            '<p:sldId id="258" r:id="rId3"/></p:sldIdLst><p:sldSz cx="9144000" cy="6858000"/></p:presentation>') % p_ns
    slide_type = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide"
    pres_rels = (CT_HEAD + '<Relationships xmlns="%s">'
                 '<Relationship Id="rId1" Type="%s" Target="slides/slide1.xml"/>'
                 '<Relationship Id="rId2" Type="%s" Target="slides/slide2.xml"/>'
                 '<Relationship Id="rId3" Type="%s" Target="slides/slide10.xml"/>'
                 '</Relationships>') % (RELS_NS, slide_type, slide_type, slide_type)

    def slide(paras):
        body = "".join('<a:p><a:r><a:t>%s</a:t></a:r></a:p>' % p for p in paras)
        return (CT_HEAD + '<p:sld %s><p:cSld><p:spTree><p:sp><p:txBody><a:bodyPr/>%s</p:txBody></p:sp>'
                '</p:spTree></p:cSld></p:sld>') % (p_ns, body)

    return zip_bytes([("[Content_Types].xml", ct), ("_rels/.rels", root_rels("ppt/presentation.xml")),
                      ("ppt/presentation.xml", pres), ("ppt/_rels/presentation.xml.rels", pres_rels),
                      ("ppt/slides/slide1.xml", slide(["Robot seed deck", "First slide"])),
                      ("ppt/slides/slide2.xml", slide(["Second &lt;slide&gt;", "日本語"])),
                      ("ppt/slides/slide10.xml", slide([]))])


# RAR 5 with four small files, from libarchive's own tests (BSD licence).
RAR5 = (
        "UmFyIRoHAQAJ78hvCwEFBwQGAQGAgIAAGYyU/ycCAwv5AgSAIKSDAsayE36AHQEJdGVzdDEuYmluCgMTZ1+sWxpanhDJ53UBGGVUZSb0gFf18+"
        "fPkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkv885nDWtl1e+1F08qTnVyzt8e57rfRrMzrw8/HdNt72b6d/x"
        "jNZ55rDOrM6c/B3AAIAIAbDDfz8e/u7ezr6uno5+bl5OPi4eDf3t3c29rZ2NfW1dTT0tHQz87NzMvKycjHxsXEw8LBwL++vby7urm4t7a1tLOy"
        "sbCvrq2sq6qpqKempaSjoqGgn56dnJuamZiXlpWUk5KRkI+OjYyLiomIh4aFhIOCgYB/fn18e3p5eP//v7/P372Y9gpnCmWvV8oojX8kIW1wFt"
        "xYDE0aLZQlkTKA5tgxgxNmyIiWkIW1wF+YsBiaNFsoSyJlAc/IMYMTbyRES0hC2uAvxFgMTRotlCWRMoDn4BjBibeCIiWkIW1wF94sBiaNFsoS"
        "yJlAaYdeFfmOuV99xavpt6r5i+pz15Tl7inI2visX+ADtz4pEnAgMLmQAEgCCkgwLLr2bxwB0BCXRlc3QyLmJpbgoDE3pfrFstVHMXQQ0WcAAg"
        "AgBqX8f3ueDF6n8w68O/j+X+AJaUzIcnAgMLqgAEgCCkgwLZI7GfwB0BCXRlc3QzLmJpbgoDE35frFvQPQADQD0ncAAgAgBt1/H98w/vTQ8rKB"
        "9IY7gh9IY7gh9IY7gh7mHXh38fy/wAjXhTbCcCAwuZAASAIKSDAtQ+xBDAHQEJdGVzdDQuYmluCgMTgV+sW6EmHRJCDhZwACACAG2X8f3s8GL2"
        "P5h14d/H8v8AHXdWUQMFBAA=")


def epub_bytes():
    pages = "".join("<p>Paragraph %d of a very short book.</p>" % i for i in range(60))
    return zip_bytes([
        ("META-INF/container.xml", '<container><rootfiles><rootfile full-path="b.opf"/></rootfiles></container>'),
        ("b.opf", '<package><metadata><title>Robot</title></metadata><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>'
                  '<item id="c" href="cover.png" media-type="image/png"/></manifest><spine><itemref idref="a"/></spine></package>'),
        ("a.xhtml", '<html><body><h1>One</h1><img src="cover.png"/>' + pages + "<h1>Two</h1><h1>Three</h1></body></html>"),
        ("cover.png", png_bytes(120, 180))])


def tar_gz_bytes(entries):
    raw = io.BytesIO()
    with tarfile.open(fileobj=raw, mode="w", format=tarfile.PAX_FORMAT) as t:
        for name, data in entries:
            info = tarfile.TarInfo(name)
            info.mtime = TAR_MTIME
            info.uid = info.gid = 1000
            info.uname = info.gname = "robot"
            if name.endswith("/"):
                info.type = tarfile.DIRTYPE
                info.mode = 0o755
                t.addfile(info)
            else:
                b = data.encode("utf-8") if isinstance(data, str) else data
                info.size = len(b)
                info.mode = 0o644
                t.addfile(info, io.BytesIO(b))
    out = io.BytesIO()
    with gzip.GzipFile(filename="", mode="wb", fileobj=out, mtime=0) as g:
        g.write(raw.getvalue())
    return out.getvalue()


# ---------------------------------------------------------------- the seed

def build(s):
    rnd = random.Random(20261203)

    # Folders: 3,000 small files, and one 12 levels deep
    for i in range(3000):
        s.write("many-files/file-%04d.txt" % i, "small file %d\n" % i)
    deep = "/".join("level-%02d" % n for n in range(1, 13))
    s.write("deep/%s/bottom.txt" % deep, "12 levels down\n")
    s.write("deep/level-01/level-02/level-03/halfway.txt", "3 levels down\n")

    # Awkward names (kept under 255 bytes each, no characters Android storage rejects)
    s.write("names/" + "a" * 200 + ".txt", "very long ASCII name\n")
    s.write("names/" + "é中" * 40 + ".txt", "very long unicode name (204 bytes)\n")
    s.write("names/name with   spaces .txt", "spaces, including a trailing one before the dot\n")
    s.write("names/ leading space.txt", "leading space\n")
    s.write("names/emoji \U0001F984\U0001F308✨.txt", "emoji in the name\n")
    s.write("names/\U0001F4C1 emoji folder/inside.txt", "emoji folder\n")
    s.write("names/.hidden-file", "hidden\n")
    s.write("names/.hidden-folder/secret.txt", "inside a hidden folder\n")
    s.write("names/..double-dot-start.txt", "two leading dots\n")
    s.write("names/no-extension", "no extension\n")
    s.write("names/UPPER.TXT", "upper-case extension\n")
    s.write("names/many.dots.in.the.name.tar.gz.txt", "many dots\n")
    s.write("names/café (copy) [1] {x} #hash% & plus+.txt", "punctuation\n")
    s.write("names/ملف عربي.txt", "right-to-left name\n")
    s.write("names/Café decomposed.txt", "NFD unicode name\n")
    s.write("names/.nomedia", "")

    # Text files
    lines = []
    levels = ["DEBUG", "INFO", "WARN", "ERROR"]
    for i in range(200):
        lines.append("%s robot.%02d %s\n" % (levels[i % 4], i % 37, LOREM[: 40 + (i * 7) % 120]))
    block = "".join(lines)
    target = 20 * 1024 * 1024
    with open(s.path("text/big-20mb.log"), "w", encoding="utf-8", newline="\n") as f:
        written, n = 0, 0
        while written < target:
            chunk = "".join("2026-12-03 10:%02d:%02d.%03d %07d %s" % ((n // 60000) % 60, (n // 1000) % 60, n % 1000, n + k, ln)
                            for k, ln in enumerate(lines))
            n += len(lines)
            if written + len(chunk) > target:
                chunk = chunk[: target - written]
            f.write(chunk)
            written += len(chunk)
    s.files += 1
    s.bytes += target
    s.write("text/crlf-windows.txt", "".join("CRLF line %d: %s\r\n" % (i, LOREM[:60]) for i in range(300)))
    s.write("text/mixed-line-endings.txt", "unix\nwindows\r\nold mac\rend")
    s.write("text/windows-1252.txt", ("Café “smart quotes” – en dash, € euro, "
                                      "naïve résumé ½\r\n" * 50).encode("cp1252"))
    s.write("text/utf16-bom.txt", "﻿UTF-16 little endian with BOM\r\n中文 é\r\n".encode("utf-16-le") * 20)
    s.write("text/utf16be-bom.txt", "﻿UTF-16 big endian with BOM\n".encode("utf-16-be") * 20)
    s.write("text/utf8-bom.txt", b"\xef\xbb\xbfUTF-8 with BOM\n")
    s.write("text/single-line-200kb.txt", ("x" * 99 + " ") * 2048)
    s.write("text/empty.txt", b"")
    s.write("text/invalid-utf8.txt", b"valid start \xff\xfe\xc3\x28 broken \xe2\x82 end\n")
    s.write("text/nul-bytes.txt", b"text\x00with\x00nul\x00bytes\n")
    s.write("text/data.json", json.dumps({
        "name": "robot seed", "version": 1, "unicode": "é中\U0001F984",
        "nested": {"list": list(range(50)), "deep": {"a": {"b": {"c": [None, True, False, 1.5e300]}}}},
        "items": [{"id": i, "label": "item %d" % i} for i in range(200)],
    }, indent=2, ensure_ascii=False))
    s.write("text/broken.json", '{"open": [1, 2, {"never": "closed"')
    s.write("text/Sample.kt", (
        "package robot.seed\n\nimport java.io.File\n\n/** A Kotlin source for the editor's highlighter. */\n"
        "data class Item(val id: Int, val name: String)\n\n"
        "fun main(args: Array<String>) {\n    val items = (1..10).map { Item(it, \"item $it\") }\n"
        "    for (i in items) println(\"${i.id}: ${i.name}\")\n    val raw = \"\"\"\n        raw string { } $ \\\n    \"\"\"\n"
        "    // TODO-like comment in a sample file\n    File(\"/sdcard\").listFiles()?.forEach { println(it) }\n}\n"))
    s.write("text/script.sh", "#!/bin/sh\necho \"robot seed\"\nexit 0\n")
    s.write("text/notes.md", (
        "# Robot seed notes\n\nA [relative link](../docs/page.html), an [absolute link](https://example.invalid/), "
        "a [mail link](mailto:nobody@example.invalid) and an image:\n\n![a picture](../images/gradient.png)\n\n"
        "![missing picture](does-not-exist.png)\n\n## Table\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n"
        "```kotlin\nval x = 1\n```\n\n- [ ] task\n- [x] done\n\n> quote\n"))
    s.write("docs/page.html", (
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Robot seed page</title>"
        "<script>document.title = 'scripted';</script></head><body><h1>Robot seed</h1>"
        "<p>A <a href=\"../text/notes.md\">relative link</a>, an <a href=\"https://example.invalid/\">external link</a> "
        "and an image:</p><img src=\"../images/gradient.png\" alt=\"gradient\"><img src=\"https://example.invalid/x.png\">"
        "<table><tr><td>cell</td><td>é中</td></tr></table><iframe src=\"https://example.invalid/\"></iframe>"
        "</body></html>"))

    # Archives
    s.write("archives/normal.zip", zip_bytes([("readme.txt", "hello from a normal zip\n"),
                                              ("data.json", '{"ok": true}'),
                                              ("image.png", png_bytes(8, 8))]))
    s.write("archives/nested-folders.zip", zip_bytes(
        [("top/", b""), ("top/a.txt", "a\n"), ("top/sub/", b""), ("top/sub/b.txt", "b\n"),
         ("top/sub/deeper/c.txt", "c (folder entry missing on purpose)\n"),
         ("top/sub/é中 \U0001F984.txt", "unicode entry\n"),
         ("inner.zip", zip_bytes([("inner.txt", "zip inside a zip\n")]))]))
    s.write("archives/duplicate-names.zip", zip_bytes([("same.txt", "first copy\n"), ("same.txt", "second copy\n"),
                                                       ("other.txt", "other\n")]))
    s.write("archives/zip-slip.zip", zip_bytes([("ok.txt", "harmless\n"), ("../evil.txt", "must not escape\n"),
                                                ("../../evil-deeper.txt", "must not escape\n"),
                                                ("/absolute-evil.txt", "absolute path entry\n")]))
    s.write("archives/empty.zip", zip_bytes([]))
    full = zip_bytes([("part-%02d.txt" % i, LOREM * 20) for i in range(20)])
    s.write("archives/truncated-corrupt.zip", full[: len(full) // 2])
    s.write("archives/stored-no-compression.zip", zip_bytes([("stored.txt", "stored, not deflated\n")], zipfile.ZIP_STORED))
    s.write("archives/not-really.zip", b"this is plain text pretending to be a zip\n")
    s.write("archives/bundle.tar.gz", tar_gz_bytes([("bundle/", None), ("bundle/one.txt", "one\n"),
                                                     ("bundle/sub/", None), ("bundle/sub/two.txt", "two\n"),
                                                     ("bundle/é中.txt", "unicode\n")]))
    s.write("archives/five.rar", base64.b64decode(RAR5))
    s.write("archives/broken-five.rar", base64.b64decode(RAR5)[:300])
    s.write("archives/not-really.iso", b"no disc in here\n" * 40)
    s.write("archives/corrupt.tar.gz", b"\x1f\x8b\x08\x00" + bytes(rnd.getrandbits(8) for _ in range(512)))

    # Images
    s.write("images/gradient.png", png_bytes(64, 48))
    s.write("images/tiny-1x1.png", png_bytes(1, 1))
    s.write("images/picture.bmp", bmp_bytes(31, 17))
    s.write("images/corrupt.jpg", b"\xff\xd8\xff\xe0\x00\x10JFIF\x00\x01\x01\x00\x00\x01\x00\x01\x00\x00"
            + bytes(rnd.getrandbits(8) for _ in range(4096)))
    s.write("images/png-named.jpg", png_bytes(16, 16))
    s.write("images/empty.png", b"")

    # PDFs
    s.write("pdf/one-page.pdf", pdf_bytes("Robot seed PDF"))
    s.write("pdf/corrupt.pdf", b"%PDF-1.7\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R\n" + bytes(rnd.getrandbits(8) for _ in range(2048)))
    s.write("pdf/empty.pdf", b"")

    # Office documents (the parts DocParsers.kt reads)
    s.write("office/document.docx", docx_bytes())
    s.write("office/sheet.xlsx", xlsx_bytes())
    s.write("office/slides.pptx", pptx_bytes())
    s.write("office/letter.rtf", r"{\rtf1\ansi{\fonttbl{\f0 Arial;}}\b Dear robot\b0\par Press \'e9verything twice.\par}")
    s.write("office/book.epub", epub_bytes())
    s.write("office/corrupt.epub", b"PK\x03\x04" + bytes(rnd.getrandbits(8) for _ in range(700)))
    s.write("office/corrupt.docx", b"PK\x03\x04" + bytes(rnd.getrandbits(8) for _ in range(1024)))
    s.write("office/empty-zip.xlsx", zip_bytes([]))

    # Packages that must not install
    s.write("apps/fake.apk", zip_bytes([("AndroidManifest.xml", b"\x03\x00\x08\x00not a real binary manifest"),
                                        ("classes.dex", b"dex\n035\x00" + b"\x00" * 64)]))
    s.write("apps/fake.xapk", zip_bytes([("manifest.json", json.dumps({
        "xapk_version": 2, "package_name": "com.example.robot.fake", "name": "Fake bundle",
        "version_code": "1", "version_name": "1.0", "min_sdk_version": "26", "target_sdk_version": "35",
        "split_apks": [{"file": "base.apk", "id": "base"}]})), ("base.apk", b"not an apk at all")]))
    s.write("apps/text-named.apk", b"plain text with an apk extension\n")

    # Media
    s.write("media/tone.wav", wav_bytes())
    s.write("media/random-bytes.mp4", bytes(rnd.getrandbits(8) for _ in range(256 * 1024)))
    s.write("media/random-bytes.srt", "1\n00:00:00,000 --> 00:00:02,000\nA subtitle for a video that is not a video\n")
    s.write("media/empty.mp3", b"")


def main():
    if len(sys.argv) != 2:
        print("usage: make_seed.py <dir>")
        return 2
    t0 = time.time()
    root = os.path.join(os.path.abspath(sys.argv[1]), "RobotSeed")
    if os.path.exists(root):
        shutil.rmtree(root)
    os.makedirs(root)
    s = Seed(root)
    build(s)
    print("make_seed: %d files, %.1f MB in %s (%.1fs)" % (s.files, s.bytes / 1048576.0, root, time.time() - t0))
    return 0


if __name__ == "__main__":
    sys.exit(main())
