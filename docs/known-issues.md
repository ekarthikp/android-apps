# Known issues

Gotchas and their fixes. Added with `log.py issue`.

## Issues

### local check
- **Seen:** 2026-11-26
- **What happens:** tools/check.py cannot type Compose delegates or lambda params of Compose functions
- **Fix or workaround:** write the type explicitly: var x: Int by remember { mutableStateOf(0) }
