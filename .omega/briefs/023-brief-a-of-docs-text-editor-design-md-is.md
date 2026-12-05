# Brief 023: brief-a-of-docs-text-editor-design-md-is
Status: accepted
Created: 2026-12-05

## Goal
Brief A of docs/text-editor-design.md is implemented: TextEngine.kt (pure Kotlin engine exactly as the spec's engine API), Fs.readBytes/Fs.writeBytes with writeText calling writeBytes, TextEngineTest.kt and the 3 new FsTest tests, and tools/junitrun.sh so the engine tests run locally and pass. Touch only the files listed for brief A.

## Read
- docs/text-editor-design.md
- app/src/main/java/com/karthik/unicorn/Fs.kt
- app/src/main/java/com/karthik/unicorn/Docs.kt
- app/src/test/java/com/karthik/unicorn/FsTest.kt
- tools/check.py
- tools/ktrun.sh

## Done when
- run: python3 tools/check.py TextEngine.kt Fs.kt --src app/src/test/java/com/karthik/unicorn --has 'TextEngine.kt::class RowIndex' --has 'TextEngine.kt::object TextCodec' --has 'Fs.kt::fun writeBytes(path: String, bytes: ByteArray): Boolean'
- run: bash tools/junitrun.sh com.karthik.unicorn.TextEngineTest app/src/main/java/com/karthik/unicorn/TextEngine.kt app/src/test/java/com/karthik/unicorn/TextEngineTest.kt | tail -3 | grep -q '^OK'

## When finished
Run `python3 .claude/omega/check.py 023 --by worker` and report its last line plus the files you changed.
