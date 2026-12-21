#!/usr/bin/env python3
"""Finds Compose helpers that are used but not imported. tools/check.py cannot see these: names such as `width` and
`size` are also members of other types, so it has to let them pass. Usage: python3 tools/imports_check.py"""
import glob, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
L = "androidx.compose.foundation.layout."
NEED = {
    **{n: L + n for n in "width height size padding fillMaxWidth fillMaxHeight fillMaxSize heightIn widthIn offset aspectRatio imePadding navigationBarsPadding statusBarsPadding systemBarsPadding safeDrawingPadding consumeWindowInsets".split()},
    **{n: "androidx.compose.ui.draw." + n for n in "clip alpha scale rotate clipToBounds drawBehind drawWithContent".split()},
    "background": "androidx.compose.foundation.background", "clickable": "androidx.compose.foundation.clickable",
    "combinedClickable": "androidx.compose.foundation.combinedClickable", "border": "androidx.compose.foundation.border",
    "horizontalScroll": "androidx.compose.foundation.horizontalScroll", "verticalScroll": "androidx.compose.foundation.verticalScroll",
    "graphicsLayer": "androidx.compose.ui.graphics.graphicsLayer", "pointerInput": "androidx.compose.ui.input.pointer.pointerInput",
    "onSizeChanged": "androidx.compose.ui.layout.onSizeChanged", "testTag": "androidx.compose.ui.platform.testTag",
    "semantics": "androidx.compose.ui.semantics.semantics", "focusRequester": "androidx.compose.ui.focus.focusRequester",
}
bad = []
for f in sorted(glob.glob(os.path.join(ROOT, "app/src/*/java/**/*.kt"), recursive=True)):
    src = open(f, encoding="utf-8").read()
    code = re.sub(r"^import .*\n", "", src, flags=re.M)
    code = re.sub(r"/\*.*?\*/", "", code, flags=re.S)
    imports = set(re.findall(r"^import ([\w.]+)", src, re.M))
    # a chain that starts at Modifier (or a modifier parameter)
    for m in re.finditer(r"\b[Mm]odifier\b((?:\s*\.\s*\w+(?:\s*(?:\([^()]*(?:\([^()]*(?:\([^()]*(?:\([^()]*\)[^()]*)*\)[^()]*)*\)[^()]*)*\)|\{[^{}]*\}))*)+)", code):
        depth = 0
        for t in re.finditer(r"[(){}]|\.\s*(\w+)\s*(?=[({])", m.group(1)):
            c = t.group(0)
            if c in "({": depth += 1
            elif c in ")}": depth -= 1
            elif depth == 0 and t.group(1) in NEED and NEED[t.group(1)] not in imports and not re.search(r"fun (?:<[^>]*> ?)?Modifier\." + t.group(1), code):
                line = code.count("\n", 0, m.start()) + 1
                bad.append(f"{os.path.relpath(f, ROOT)}: {t.group(1)} is used on a Modifier but {NEED[t.group(1)]} is not imported")
for b in sorted(set(bad)): print(b)
print("FAIL" if bad else "PASS")
sys.exit(1 if bad else 0)
