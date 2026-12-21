#!/usr/bin/env python3
"""Local check for the Unicorn Explorer sources. No Android SDK is available
here, so this cannot fully compile the app. It does catch:
  * Kotlin syntax errors
  * names used without an import (external packages must be imported one by one)
  * wrong calls to this project's own functions (bad named args, arity)
  * redeclarations across files
  * project conventions (package line, no TODO stubs, no wildcard external imports)
  * malformed XML resources
A name that is a member of an implicit Android/Compose receiver (for example inside
`Paint().apply { color = ... }`) looks like a missing import to this tool. Either call it on an
explicit receiver (`val p = Paint(); p.color = ...`) or add a comment line to that file:
    // check:allow color strokeWidth
Usage: python3 tools/check.py --all            check every source file
       add  --src app/src/test/java/com/karthik/unicorn  to also check (and compile with) test sources
       python3 tools/check.py FILE.kt ...      report only on these files
       add  --has "File.kt::text"  to require that a file contains some text
Last line printed is PASS or FAIL; exit code is 0 on PASS.
"""
import os, re, subprocess, sys, glob, tempfile, xml.dom.minidom

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "app/src/main/java/com/karthik/unicorn")
PKG = "com.karthik.unicorn"
L = "/opt/gradle/lib"
COMPILER_CP = ":".join(os.path.join(L, j) for j in [
    "kotlin-compiler-embeddable-2.0.21.jar", "kotlin-stdlib-2.0.21.jar",
    "kotlin-script-runtime-2.0.21.jar", "kotlin-reflect-2.0.21.jar",
    "kotlinx-coroutines-core-jvm-1.6.4.jar", "trove4j-1.0.20200330.jar",
    "annotations-24.0.1.jar", "kotlin-daemon-embeddable-2.0.21.jar"])
LIB_CP = ":".join(os.path.join(L, j) for j in ["kotlin-stdlib-2.0.21.jar", "kotlinx-coroutines-core-jvm-1.6.4.jar"])
INTERNAL_PREFIXES = ("java.", "javax.", "kotlin.", "kotlinx.coroutines.", PKG)
ROOT_PKGS = {"android", "androidx", "rikka", "dalvik", "net", "org", "com", "R", "BuildConfig"}
REAL_PATTERNS = ("syntax error", "no parameter with name", "too many arguments",
                 "no value passed for parameter", "redeclaration", "conflicting declarations",
                 "conflicting overloads", "unresolved label", "expecting")
CONCRETE = r"(?:kotlin|java|com\.karthik)\.[\w.]+\??"

def allowlist():
    names = set()
    p = os.path.join(ROOT, "tools/implicit_allow.txt")
    if os.path.exists(p):
        for line in open(p):
            line = line.split("#")[0].strip()
            if line: names.add(line)
    return names

def external_names(path):
    names, problems = set(), []
    for n, line in enumerate(open(path, encoding="utf-8"), 1):
        m = re.match(r"\s*import\s+([\w.]+)(\.\*)?(?:\s+as\s+(\w+))?", line)
        if not m: continue
        fq, star, alias = m.group(1), m.group(2), m.group(3)
        if fq.startswith(INTERNAL_PREFIXES): continue
        if star:
            problems.append(f"{os.path.relpath(path, ROOT)}:{n}: wildcard import of an external package ({fq}.*). Import each name explicitly.")
        else:
            names.add(alias or fq.rsplit(".", 1)[-1])
    return names, problems

def main():
    args = sys.argv[1:]
    has = []
    while "--has" in args:
        i = args.index("--has"); has.append(args[i + 1]); del args[i:i + 2]
    extra_roots = []
    while "--src" in args:
        i = args.index("--src"); extra_roots.append(os.path.join(ROOT, args[i + 1])); del args[i:i + 2]
    main_files = sorted(glob.glob(os.path.join(SRC, "**/*.kt"), recursive=True))
    extra_files = sorted(f for r in extra_roots for f in glob.glob(os.path.join(r, "**/*.kt"), recursive=True))
    all_files = main_files + extra_files
    if "--all" in args or not args:
        targets = set(all_files)
    else:
        targets = set()
        for a in args:
            cand = a if os.path.isabs(a) else os.path.join(ROOT, a)
            if not os.path.exists(cand) and os.sep not in a:
                cand = os.path.join(SRC, a)
                for r in extra_roots:
                    if os.path.exists(os.path.join(r, a)): cand = os.path.join(r, a)
            targets.add(os.path.abspath(cand))
    fails, review = [], []
    for t in sorted(targets):
        if not os.path.exists(t):
            fails.append(f"missing file: {os.path.relpath(t, ROOT)}")
    for spec in has:
        fname, _, text = spec.partition("::")
        cand = [f for f in all_files if os.path.basename(f) == fname]
        if not cand: fails.append(f"--has: no file named {fname}")
        elif text not in open(cand[0], encoding="utf-8").read(): fails.append(f"--has: {fname} does not contain: {text}")
    allow = allowlist()
    project_names = set()
    file_allow = {}
    for f in all_files:
        text = open(f, encoding="utf-8").read()
        project_names.update(re.findall(r"^\s*(?:private\s+|internal\s+)?(?:data\s+|enum\s+|sealed\s+|abstract\s+|open\s+)?(?:object|class|interface)\s+(\w+)", text, re.M))
        file_allow[f] = set(" ".join(re.findall(r"//\s*check:allow\s+(.*)", text)).split())
    ext = {}
    for f in all_files:
        names, problems = external_names(f)
        ext[f] = names
        src = open(f, encoding="utf-8").read()
        rel = os.path.relpath(f, ROOT)
        if f in targets:
            fails += problems
            first = next((l.strip() for l in src.splitlines() if l.strip() and not l.strip().startswith(("//", "/*", "*", "@file"))), "")
            if first != f"package {PKG}": fails.append(f"{rel}: first code line must be 'package {PKG}' (found '{first}')")
            for n, line in enumerate(src.splitlines(), 1):
                if re.search(r"\bTODO\b", line): fails.append(f"{rel}:{n}: TODO found. Every feature must be implemented.")
    if all_files:
        env = dict(os.environ); env.pop("JAVA_TOOL_OPTIONS", None); env.pop("_JAVA_OPTIONS", None)
        out = tempfile.mkdtemp(prefix="ktout")
        r = subprocess.run(["java", "-Xmx2g", "-cp", COMPILER_CP, "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                            "-no-stdlib", "-nowarn", "-cp", LIB_CP, "-d", out] + all_files,
                           capture_output=True, text=True, env=env)
        parsed = []
        for line in (r.stdout + r.stderr).splitlines():
            m = re.match(r"(.+?\.kt):(\d+):(\d+): error: (.*)", line)
            if m: parsed.append((os.path.abspath(m.group(1)), int(m.group(2)), int(m.group(3)), m.group(4)))
        if r.returncode != 0 and not parsed:
            fails.append("compiler did not run: " + (r.stdout + r.stderr)[-400:])
        srcs = {f: open(f, encoding="utf-8").read().splitlines() for f in all_files}
        # lambda parameters whose type could not be inferred (their lambda belongs to an external function)
        untyped = {}
        for path, ln, col, msg in parsed:
            if "cannot infer type for this parameter" in msg.lower():
                seg = srcs.get(path, [""] * ln)[ln - 1][col - 1:]
                nm = re.match(r"\(?\s*(\w+)", seg)
                if nm: untyped.setdefault(path, set()).add(nm.group(1))
                for extra in re.findall(r"\w+", seg.split("->")[0]): untyped.setdefault(path, set()).add(extra)
        for path, ln, col, msg in parsed:
            if path not in targets: continue
            rel = os.path.relpath(path, ROOT)
            src_line = srcs.get(path, [""] * ln)[ln - 1]
            low = msg.lower()
            um = re.match(r"unresolved reference '([^']+)'", msg)
            if um:
                name = um.group(1)
                if re.match(r"\s*import\s", src_line):
                    fq = re.match(r"\s*import\s+([\w.]+)", src_line).group(1)
                    if fq.startswith(PKG): fails.append(f"{rel}:{ln}: import of a project name that does not exist: {fq}")
                    continue
                if name in ext.get(path, ()) or name in ROOT_PKGS or name in allow or name == "it" or name in file_allow.get(path, ()): continue
                at = src_line.find(name, max(col - 1, 0))
                before = src_line[:at if at >= 0 else col - 1].rstrip()
                if before.endswith("?"): before = before[:-1]
                if before.endswith("."):
                    recv = re.search(r"(\w+)\s*\??\.$", before)
                    rname = recv.group(1) if recv else ""
                    if rname not in project_names:
                        review.append(f"{rel}:{ln}:{col}: member '{name}' on a value whose type is unknown here"); continue
                    fails.append(f"{rel}:{ln}:{col}: '{rname}' has no member '{name}'  | {src_line.strip()[:110]}"); continue
                fails.append(f"{rel}:{ln}:{col}: unresolved '{name}' (missing import, typo, or a project symbol that does not exist)  | {src_line.strip()[:110]}")
            elif re.search(r"actual type is '([^']+)', but '\1' was expected", msg):
                review.append(f"{rel}:{ln}:{col}: {msg}")  # the same type twice: an Android type elsewhere in the call is unknown here
            elif re.search(r"type mismatch: actual type is '" + CONCRETE + r"', but '" + CONCRETE + r"' was expected", msg) and not re.search(r"actual type is 'kotlin\.(Any|Nothing|Unit)\??'", msg):
                fails.append(f"{rel}:{ln}:{col}: {msg}  | {src_line.strip()[:110]}")
            elif any(p in low for p in REAL_PATTERNS):
                fails.append(f"{rel}:{ln}:{col}: {msg}  | {src_line.strip()[:110]}")
            else:
                review.append(f"{rel}:{ln}:{col}: {msg}")
    for x in glob.glob(os.path.join(ROOT, "app/src/main/**/*.xml"), recursive=True):
        try: xml.dom.minidom.parse(x)
        except Exception as e: fails.append(f"{os.path.relpath(x, ROOT)}: XML does not parse: {e}")
    # Compose helpers that share their name with a member (width, size, alpha...): the compiler pass above has to let them by.
    import subprocess
    more = subprocess.run([sys.executable, os.path.join(ROOT, "tools/imports_check.py")], capture_output=True, text=True).stdout.splitlines()
    fails += [x for x in more if x not in ("PASS", "FAIL")]
    if review:
        print(f"-- {len(review)} other compiler messages (usually noise from the missing Android SDK; skim the first few):")
        for x in review[:4]: print("   " + x)
    if fails:
        print(f"-- {len(fails)} problem(s):")
        for x in fails[:80]: print("   " + x)
        print("FAIL"); sys.exit(1)
    print(f"checked {len(targets)} file(s) against {len(all_files)} project file(s)")
    print("PASS")

if __name__ == "__main__":
    main()
