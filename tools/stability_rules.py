#!/usr/bin/env python3
"""Stability rules for Unicorn Explorer, checked through the Strata knowledge graph.

Each rule targets a crash or freeze class that has hit (or can hit) this app. The graph knows
which function every line belongs to, who calls what, and with what confidence, so the rules
work on call edges and function bodies instead of raw text matches.

Usage (from the repository root):
    strata refresh                    # or: strata index .   (first time)
    python3 tools/stability_rules.py  # prints FAIL / WARN lines, then PASS or FAIL

Exit code 1 when any FAIL rule fires. WARN lines need a human look but do not fail.
"""
import os, re, sys

try:
    from strata.api import Strata
except ImportError:
    print("Strata is not installed: pip install \"strata-kg[all] @ git+https://github.com/ekarthikp/Strata-knowledge-graph.git\"")
    sys.exit(2)

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DB = os.path.join(ROOT, ".strata", "graph.db")
APP = "app/src/main/java"
if not os.path.exists(DB):
    print("No graph yet. Run: strata index .")
    sys.exit(2)
kg = Strata(DB)


def q(cypher):
    r = kg.query(cypher)
    if r.get("truncated"):
        print("  (note: a query was truncated; narrow it)")
    return [dict(zip(r["columns"], row)) for row in r["rows"]]


def short(p):
    return p.split("/")[-1]


_src_cache = {}


def span(path, start, end):
    """Exact source of a graph node, read from disk. The graph stores only the first ~8,000
    characters of a function's text, so long screens must be read from the file itself."""
    if path not in _src_cache:
        try:
            _src_cache[path] = open(os.path.join(ROOT, path), encoding="utf-8").read().splitlines()
        except OSError:
            _src_cache[path] = []
    return "\n".join(_src_cache[path][(start or 1) - 1:(end or start or 1)])


fails, warns = [], []
funcs = q(f'MATCH (f:callable) WHERE f.path STARTS WITH "{APP}" '
          'RETURN f.uid, f.qname, f.path, f.start_line, f.end_line LIMIT 5000')
for f in funcs:
    f["f.code"] = span(f["f.path"], f["f.start_line"], f["f.end_line"])

# R1. A SelectionContainer must never wrap a lazy list: Compose crashes when a selected row
#     scrolls out of view (crash seen in 1.1, NoSuchElementException in SelectionManager).
for f in funcs:
    code = f["f.code"] or ""
    lines = code.splitlines()
    for i, line in enumerate(lines):
        if "SelectionContainer" not in line or line.strip().startswith(("import", "//", "*")):
            continue
        # follow the container's own braces to see what it encloses
        depth, body = 0, []
        for l2 in lines[i:]:
            body.append(l2)
            depth += l2.count("{") - l2.count("}")
            if depth <= 0 and len(body) > 1:
                break
            if len(body) > 400:
                break
        inner = "\n".join(body[1:])
        if re.search(r"\bLazy(Column|Row|VerticalGrid|HorizontalGrid|VerticalStaggeredGrid)\s*\(", inner):
            fails.append(f"R1 {short(f['f.path'])}:{f['f.start_line'] + i} SelectionContainer wraps a lazy list "
                         f"in {f['f.qname'].split('.')[-1]}. Put the SelectionContainer inside each item instead.")

# R2. Blocking work must not run on the main thread from composable code.
BLOCKING_OWNERS = ["Fs", "Trash", "Archives", "Vault", "Cleaner", "MediaIndex", "FileText", "PrivShell",
                   "FsClient", "ClaudeLink", "Apps"]
CHEAP = {"isRestricted", "primaryRoot", "available", "isUnlocked", "hasStorageAccess", "ready", "suPresent",
         "volumeRootOf", "canExtract", "isArchive", "isSetUp", "lock", "toItem", "isValidPin", "baseName",
         "columnName", "isModelFile"}
SAFE_CTX = re.compile(r"withContext|Dispatchers\.(IO|Default)|produceState|thread\s*\{|Thread\s*\{|"
                      r"launch\(Dispatchers|async\(Dispatchers|suspend fun|Executors")
owners = ",".join(f'"{o}"' for o in BLOCKING_OWNERS)
targets = q(f'MATCH (c)-[:CONTAINS]->(m:method) WHERE c.name IN [{owners}] RETURN m.uid, m.name, c.name LIMIT 3000')
for t in targets:
    if t["m.name"] in CHEAP:
        continue
    for c in q(f'MATCH (a:callable)-[r:CALLS]->(b {{uid:"{t["m.uid"]}"}}) WHERE a.path STARTS WITH "{APP}" '
               'RETURN a.qname, a.path, a.start_line, a.end_line, r.line, r.confidence LIMIT 500'):
        code = span(c["a.path"], c["a.start_line"], c["a.end_line"])
        if "@Composable" not in "\n".join(code.splitlines()[:2]):
            continue
        # a local function with the same name means the edge points at the wrong target
        if re.search(r"\bfun\s+" + re.escape(t["m.name"]) + r"\s*\(", code):
            continue
        try:
            src = open(os.path.join(ROOT, c["a.path"])).read().splitlines()
        except OSError:
            continue
        ln = (c["r.line"] or c["a.start_line"])
        window = "\n".join(src[max(0, ln - 30):ln])
        if not SAFE_CTX.search(window):
            warns.append(f"R2 {short(c['a.path'])}:{ln} {c['a.qname'].split('.')[-1]} calls "
                         f"{t['c.name']}.{t['m.name']} from UI code with no background dispatcher nearby "
                         f"(edge confidence {c['r.confidence']:.2f}).")

# R3. Lazy lists keyed by a file path must use data that cannot repeat a path.
for f in funcs:
    code = f["f.code"] or ""
    for i, line in enumerate(code.splitlines()):
        m = re.search(r"\bitems\(\s*([\w.]+)[^)]*key\s*=\s*\{[^}]*\.path", line)
        if m and not re.search(r"distinct|toSet|LinkedHashMap|none \{", code):
            warns.append(f"R3 {short(f['f.path'])}:{f['f.start_line'] + i} list '{m.group(1)}' is keyed by path; "
                         "make sure it cannot contain the same path twice (duplicate keys crash Compose).")

# R4. Methods Android calls directly must not let a risky call throw.
ENTRY = ["onCreate", "onStartCommand", "onReceive", "onClick", "onStartListening", "onTimeout", "onDestroy",
         "onTaskRemoved", "onGetSession", "onServiceConnected", "onServiceDisconnected", "onResume", "onStop",
         "onNewIntent", "onTrimMemory", "onAddMediaItems", "onConnect"]
RISKY = re.compile(r"\b(File\(|Fs\.|Vault\.|Gemma\.|PrivShell\.|startForeground|startActivity|registerReceiver|"
                   r"unregisterReceiver|Shizuku\.|PackageInstaller|openWrite|setPrimaryClip)")
names = ",".join(f'"{n}"' for n in ENTRY)
for m in q(f'MATCH (c)-[:CONTAINS]->(m:method) WHERE m.path STARTS WITH "{APP}" AND m.name IN [{names}] '
           'RETURN c.name, m.name, m.path, m.start_line, m.end_line LIMIT 500'):
    body = "\n".join(span(m["m.path"], m["m.start_line"], m["m.end_line"]).splitlines()[1:])
    for hit in RISKY.finditer(body):
        line_txt = body[max(0, body.rfind("\n", 0, hit.start())):body.find("\n", hit.end())]
        if "try" in body and "catch" in body:
            break
        # a callee that guards itself is fine: check Fs.x / Vault.x bodies for a top-level try
        callee = re.match(r"(\w+)\.(\w+)", body[hit.start():])
        if callee:
            cs = q(f'MATCH (c)-[:CONTAINS]->(x:method) WHERE c.name = "{callee.group(1)}" AND x.name = "{callee.group(2)}" '
                   'RETURN x.path, x.start_line, x.end_line LIMIT 3')
            if cs and all(re.search(r"=\s*try\s*\{|^\s*try\s*\{", span(x["x.path"], x["x.start_line"], x["x.end_line"]), re.M) for x in cs):
                continue
        warns.append(f"R4 {short(m['m.path'])}:{m['m.start_line']} {m['c.name']}.{m['m.name']} makes a risky call "
                     f"without try/catch: {line_txt.strip()[:80]}")
        break

# R5. No network code: the app's promise is that it cannot go online.
net = q('MATCH (a:callable)-[r]->(e:external) WHERE a.path STARTS WITH "app/src/main/java" AND '
        '(e.name IN ["URL","HttpURLConnection","HttpsURLConnection","Socket","ServerSocket","DatagramSocket","OkHttpClient"] '
        'OR e.qname STARTS WITH "java.net." OR e.qname STARTS WITH "okhttp3.") '
        'RETURN a.qname, a.path, a.start_line, e.qname LIMIT 100')
for n in net:
    fails.append(f"R5 {short(n['a.path'])}:{n['a.start_line']} {n['a.qname'].split('.')[-1]} uses {n['e.qname']} (network code).")
manifest = open(os.path.join(ROOT, "app/src/main/AndroidManifest.xml")).read()
for perm in ["android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE"]:
    if not re.search(r'name="' + re.escape(perm) + r'"\s+tools:node="remove"', manifest):
        fails.append(f"R5 AndroidManifest.xml: {perm} is not removed with tools:node=\"remove\".")

for w in warns:
    print("WARN " + w)
for f in fails:
    print("FAIL " + f)
print(f"{len(fails)} fail, {len(warns)} warn")
print("FAIL" if fails else "PASS")
sys.exit(1 if fails else 0)
