# Known issues

Gotchas and their fixes. Added with `log.py issue`.

## Issues

### local check
- **Seen:** 2026-11-26
- **What happens:** tools/check.py cannot type Compose delegates or lambda params of Compose functions
- **Fix or workaround:** write the type explicitly: var x: Int by remember { mutableStateOf(0) }

### Strata graph
- **Seen:** 2026-12-03
- **What happens:** Strata stores only the first ~8,000 characters of a function's text, so rules that read f.code miss the end of long screens (the 1.1 crash line was past it)
- **Fix or workaround:** take path/start_line/end_line from the graph and read the span from disk, as tools/stability_rules.py does
