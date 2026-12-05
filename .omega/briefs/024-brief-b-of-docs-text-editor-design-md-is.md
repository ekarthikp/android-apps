# Brief 024: brief-b-of-docs-text-editor-design-md-is
Status: accepted
Created: 2026-12-05

## Goal
Brief B of docs/text-editor-design.md is implemented: the rewritten TextEditor.kt keeping the contract plus onOpenHex: ((String) -> Unit)? = null, TextEditorModel.kt, TextCodeView.kt (CodeEditText/EditorScrollView), TextPagedView.kt, TextEditActivity.kt (Open with: Unicorn Text Editor, content:// support), updated ViewerScreenTest.kt and the new TextEditorScreenTest.kt, UiTestFiles.kt helpers, and .omega/requests/text-editor-ui.md with the manifest block and the small MainActivity/ExplorerViewModel edits (do not edit the manifest, MainActivity or ExplorerViewModel yourself). Use the engine API names from the spec exactly; another builder writes TextEngine.kt in parallel, so unresolved engine names in the check are expected until it lands. Touch only the files listed for brief B.

## Read
- docs/text-editor-design.md
- app/src/main/java/com/karthik/unicorn/TextEditor.kt
- app/src/main/java/com/karthik/unicorn/Docs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/androidTest/java/com/karthik/unicorn/ScreenTestBase.kt
- app/src/androidTest/java/com/karthik/unicorn/ViewerScreenTest.kt
- app/src/androidTest/java/com/karthik/unicorn/UiTestFiles.kt

## Done when
- run: python3 tools/check.py TextEditor.kt TextEditorModel.kt TextCodeView.kt TextPagedView.kt TextEditActivity.kt --src app/src/androidTest/java/com/karthik/unicorn --has 'TextEditor.kt::onOpenHex: ((String) -> Unit)? = null' --has 'TextCodeView.kt::isSaveEnabled = false' --has 'TextEditActivity.kt::class TextEditActivity'
- run: bash -c '! grep -n SelectionContainer app/src/main/java/com/karthik/unicorn/TextPagedView.kt'
- run: test -f .omega/requests/text-editor-ui.md

## When finished
Run `python3 .claude/omega/check.py 024 --by worker` and report its last line plus the files you changed.
