# Unicorn Text Editor 2.0: design spec

Status: spec for two builder briefs (A: engine, B: UI). Written 2026-12-05 from TextEditor.kt (698 lines),
Docs.kt, Fs.kt, ExplorerViewModel.kt, MainActivity.kt, SaveTo.kt, the manifest, review 007 and the tests.
Contract F stays: `TextEditorScreen(path, readOnly, onBack, onPreview)` keeps its four parameters in that order.
One parameter is added at the end with a default value, so existing callers still compile.

---

## 0. Audit of the current editor (TextEditor.kt 1.1.1)

Each line gives the code location, what the user sees, and why it happens. **Bold** = the user runs into it within a minute.

1. **Non-UTF-8 files show as garbage or open read-only.** `Fs.readText` always decodes UTF-8. Windows-1252, GBK, Shift_JIS and EUC-KR files come out as mojibake. UTF-16 files (full of NUL bytes) are flagged binary. There is no encoding picker.
2. **The 2 MB cap (MAX_LOAD) hides the rest of the file.** Big logs show only their first 2 MB, and the cut can land inside a UTF-8 sequence. The resulting trailing U+FFFD then sets `lossy`.
3. **Typing lags at 100 to 300 KB.** One `BasicTextField(TextFieldValue)` holds the whole text. Every keystroke copies the String, re-lays out the whole paragraph set, and compares `field.text != text` (a 300 KB string compare on each recomposition). It also restarts `LaunchedEffect(query, shown, findOpen)`, which is keyed on the full text.
4. **No undo or redo**, and no Tab key, no auto-indent and no extra-keys row.
5. **CRLF files get corrupted with mixed endings.** The `\r` stays inside the editing text. Enter inserts a bare `\n`, so the file ends up with mixed endings. Backspace at a line start removes the `\n` and leaves a lone `\r` in the middle of a line. A CR-only file (classic Mac) shows as one line cut into 4000-character pieces (`buildLines` splits only on `\n`).
6. **"Find next" skips the first match.** `current` starts at 0 and nothing is shown, so `onNext = showMatch(current + 1)` jumps to match 2. In edit mode, setting the selection does not scroll the field, so find and "Go to line" appear to do nothing.
7. **Find is case-insensitive only**: no match case, whole word, regex or replace.
8. **Switching view and edit loses the position.** Edit mode starts at the top. Returning to view rebuilds the rows, so the list jumps.
9. **Saving overwrites changes made by other apps.** `doSave` re-reads the file only to store a version. It never checks whether the file changed on disk since it was opened.
10. **Edits are lost when the activity is recreated or the process dies.** Rotation survives only because MainActivity handles orientation config changes. A font-scale, display-size or locale change, or the system killing the app in the background, loses everything. All state is plain `remember`, there is no draft, and the scroll position and font size are not remembered.
11. Edit mode always wraps and shows no line numbers. With wrap off in view mode, `horizontalScroll` on the LazyColumn makes the width jump to the widest visible row, and the line numbers scroll away sideways.
12. Line numbers sit higher than their text. The number `Text` has no `lineHeight`, while the line text uses `fontSize * 1.45`, so the baselines differ. The gutter width is computed from rows, not lines.
13. Tabs render with Android's default 20 px tab stops, so indentation looks wrong and columns misalign.
14. `looksBinary` flags real text as binary. Any Latin-1 or Windows-1252 text that is more than 10% accented (`bad * 10 > length`) becomes "binary", and so does every UTF-16 file.
15. "Copy all" accepts up to 512K chars, which is a parcel of about 1 MB and over the Binder limit. `copyText` swallows the TransactionTooLargeException, but the screen ignores the return value and toasts "Copied" anyway. Android 13+ also shows its own clipboard toast, so the user sees two.
16. "Select text" lays out up to 512 KB in one read-only BasicTextField, which takes seconds to open. Per-line `SelectionContainer` limits selection to one line and adds a selection registrar to every row.
17. "Preview" saves without asking (`if (dirty) doSave { onPreview(path) }`).
18. Back while find is open and the text is edited shows the save dialog instead of closing find.
19. Android/data files are never editable. The view model hands the editor a peek copy in `externalCacheDir` with `readOnly = true`, even when Shizuku or root could write the real file. The size shows "0 B" because `File.length()` is 0 for those files.
20. There is no "Save as" or "Save a copy". Read-only scratch copies (archive entries, vault files) cannot be saved anywhere.
21. Version history stores decoded UTF-8 text, not bytes, so it cannot back up non-UTF-8 files. Restore is disabled for them.
22. A file changed on disk while the editor is open is never noticed, so logs go stale.
23. "Go to line" in edit mode runs `buildLines(field.text)` on the main thread and uses the line count from view mode, which is stale after edits.
24. The keyboard has no `capitalization = None`, so keyboards capitalise the start of code lines.
25. **There is no "Open with" entry for other apps.** No intent filter exists, so Gmail, Files and Telegram never list Unicorn for text files. This is the user's complaint.
26. There is no pinch zoom, no fast scroller (a 50,000-line log needs many flings), and wrap and font size are not remembered.
27. The UTF-8 BOM shows up as an invisible character at line 1, column 1. It survives a save only by accident, and a find for `^text` fails on line 1.
28. A file ending in `\n` shows one extra line in the "N lines" subtitle.

---

## 1. Decisions (read these first)

| # | Decision | Why |
|---|---|---|
| D1 | **The document surface is a framework `EditText` (subclass `CodeEditText`) inside a `ScrollView` subclass, hosted with `AndroidView`.** Compose `BasicTextField` is not used for the document. | Compose text fields re-lay out the whole text on every change, which cannot be fast at 1 MB. `EditText` uses `DynamicLayout`, which re-lays out only the changed paragraph. Native selection handles, the floating toolbar and IME behaviour are mature and cannot hit the SelectionContainer crash. Every fast Android editor (QuickEdit, Jota, Turbo, ES Note Editor) is built on TextView. |
| D2 | **Three size tiers.** Up to 1 MB (`DOC_MAX`), files open directly in the document surface, and view and edit are the *same* view (edit = make it editable), so the position is never lost. From 1 to 2 MB, files open in the paged viewer instantly; Edit loads them into the document surface (one short "Preparing editor" pause). Above 2 MB (`EDIT_MAX`), files open in the paged viewer, read-only, at any size. | It opens instantly at any size and never janks while typing. 2 MB is about 2 million chars: `setText` costs about 0.5 s once on an S23 Ultra, and typing stays incremental. Above that, the one-time layout freezes the UI for seconds and memory grows. |
| D3 | **Paged viewer = `LazyColumn` over a sparse row index** (`RowIndex`: one entry per 64 rows), built in the background from a `RandomAccessFile`. Rows are decoded on demand in pages. Lines longer than 4096 bytes are cut into continuation rows. | It opens a 2 GB log in under 100 ms and the line count grows while indexing. The index costs about 13 bytes per 64 rows. |
| D4 | **Line endings are normalised to `\n` while editing**. The dominant ending (LF, CRLF or CR) is remembered and written back on save. Mixed files are flagged in the status bar ("Mixed → CRLF"). | It removes the whole class of `\r` bugs (bug 5). Saving an unchanged file is impossible (Save is disabled when clean), so bytes stay byte-for-byte. |
| D5 | **Encoding = detected `DocEncoding(charset, bom)`, kept on save.** The status-bar chip offers *Reopen with* (re-decodes the same bytes) and *Save with* (converts on the next save). Files that do not round-trip open read-only with "Edit anyway". | Byte-exact round trip (requirement 12). This matches VS Code, Acode and Notepad++. |
| D6 | **No document text in `rememberSaveable`, ever.** State lives in `TextEditorViewModel` (survives recreation). Unsaved text is written to a draft file in `filesDir/text-drafts/` 2 s after the last edit and at `ON_STOP`. Opening the file again offers "Restore". | A Bundle over about 500 KB crashes with TransactionTooLargeException. Drafts survive process death. |
| D7 | **Undo, redo, line index, find and replace, encoding and drafts are pure Kotlin in `TextEngine.kt`**, tested with JUnit locally and on CI. | The engine runs on the JVM, so it gets real tests. The UI brief can build against a fixed API. |
| D8 | **Save = check, back up, write, verify.** The editor re-reads the current bytes and compares their SHA-256 with what it opened. If they differ, it asks before writing. The old bytes go to version history as raw bytes, then the new bytes are written atomically (`Fs.writeBytes`) or through `openOutputStream(uri, "wt")`. | No lost edits and no silent overwrite (bugs 9 and 21). |
| D9 | **"Open with": a separate exported `TextEditActivity` labelled "Unicorn Text Editor"**, for ACTION_VIEW and ACTION_EDIT on content and file URIs. A content URI is passed to `TextEditorScreen` as the `path` string (`"content://..."`). | It shows in every chooser, and the contract does not change. |
| D10 | **Contract change, compatible:** `TextEditorScreen(path, readOnly, onBack, onPreview, onOpenHex: ((String) -> Unit)? = null)`. | The binary banner can open the hex viewer, and existing callers still compile. |

---

## 2. Size limits and what the user sees

All of these are constants in `TextLimits` (engine).

| Constant | Value | Above it, the user sees |
|---|---|---|
| `DOC_MAX` | 1 MiB (1,048,576 bytes) | Paged viewer. If the file is ≤ `EDIT_MAX`, the Edit button is there; tapping it shows the overlay "Preparing editor…" for up to about 1 s, then the document surface. |
| `EDIT_MAX` | 2 MiB | Paged viewer with the banner "Files over 2 MB open read-only so the phone stays fast. You can search, select lines, copy and share." No Edit button. |
| `LONG_LINE_MAX` | 10,000 chars on one line | Even under 1 MB, the file opens in the paged viewer with the banner "Line {n} is {k} characters long. It opens in the fast viewer; editing it may be slow." plus **[Edit anyway]** when ≤ `EDIT_MAX`. A 1 MB minified JSON would otherwise reflow its single paragraph on every keystroke. |
| `ROW_BYTES` | 4096 bytes (8192 for UTF-16) | Lines longer than this show as several rows. Only the first row carries the line number. |
| `PAGE_ROWS` | 64 | (internal) |
| `PAGE_CACHE` | 48 pages (about 3,000 rows) | (internal; LRU) |
| `MAX_MATCHES` | 10,000 | The count shows "10,000+". |
| `REGEX_TIMEOUT_MS` | 2,000 | Find shows "Pattern too slow" and keeps the previous results. |
| `CLIP_MAX` | 200,000 chars | Copy or cut of a larger selection is blocked with the toast "Too much to copy (over 200,000 characters). Use Share instead." Cut is blocked too, so no text is deleted. |
| `UNDO_MAX_STEPS` / `UNDO_MAX_CHARS` | 2,000 steps / 8,000,000 chars | The oldest steps are dropped silently. |
| Drafts | written 2 s after the last edit and at ON_STOP; kept 30 days, at most 20 files | |
| Versions | newest 10 per file, raw bytes, files ≤ `EDIT_MAX` | |
| Paged view | no limit (tested target: 2 GB) | "Indexing 34%" in the status bar while the index builds; rows appear immediately. |
| Content URIs | copied to a private cache, limited only by free space | "Not enough free space to open this file" if the copy fails with ENOSPC. |

---

## 3. Files and ownership

| File | Brief | Kind |
|---|---|---|
| `app/src/main/java/com/karthik/unicorn/TextEngine.kt` | A | new; pure Kotlin + `java.*` only (no `android.*`, no `androidx.*`, no other project file) |
| `app/src/main/java/com/karthik/unicorn/Fs.kt` | A | add `readBytes`, `writeBytes`; `writeText` delegates to `writeBytes`; `readText` unchanged |
| `app/src/test/java/com/karthik/unicorn/TextEngineTest.kt` | A | new; plain JUnit4 (no Robolectric runner needed) |
| `app/src/test/java/com/karthik/unicorn/FsTest.kt` | A | add tests for `readBytes` and `writeBytes` |
| `tools/junitrun.sh` | A | new; compiles and runs a pure JUnit test locally |
| `app/src/main/java/com/karthik/unicorn/TextEditor.kt` | B | rewrite: `TextEditorScreen`, top bar, banners, find bar, status bar, dialogs, version sheet |
| `app/src/main/java/com/karthik/unicorn/TextEditorModel.kt` | B | new: `TextEditorViewModel`, `TextDoc`, loading, saving, drafts, prefs, URI handling |
| `app/src/main/java/com/karthik/unicorn/TextCodeView.kt` | B | new: `CodeEditText`, `EditorScrollView`, `DocController`, `CodeEditorHost`, `ExtraKeysRow` |
| `app/src/main/java/com/karthik/unicorn/TextPagedView.kt` | B | new: `PagedText`, `PagedTextView`, `TextFastScroller`, line selection |
| `app/src/main/java/com/karthik/unicorn/TextEditActivity.kt` | B | new: the "Open with" activity |
| `app/src/androidTest/java/com/karthik/unicorn/ViewerScreenTest.kt` | B | update (do not delete tests) |
| `app/src/androidTest/java/com/karthik/unicorn/TextEditorScreenTest.kt` | B | new |
| `app/src/androidTest/java/com/karthik/unicorn/UiTestFiles.kt` | B | add `bytes(rel, ByteArray)` and `readBytes(rel)` |
| `.omega/requests/text-editor-ui.md` | B | manifest block, MainActivity one-liner, ExplorerViewModel edit (orchestrator applies them) |

Brief B builds against the engine API in section 4 **exactly**. Until A lands, B's local check can report unresolved engine names. That is expected; the orchestrator runs `check.py --all` after both briefs land.

---

## 4. Engine API (`TextEngine.kt`, brief A)

Everything is top-level in package `com.karthik.unicorn`. All names are unique in the package (checked). Every function is blocking-safe to call from any thread unless noted, and each object/class is thread-confined unless noted.

### 4.1 Limits and keys
```kotlin
object TextLimits {
    const val DOC_MAX: Long = 1L shl 20
    const val EDIT_MAX: Long = 2L shl 20
    const val LONG_LINE_MAX = 10_000
    const val ROW_BYTES = 4096
    const val PAGE_ROWS = 64
    const val PAGE_CACHE = 48
    const val MAX_MATCHES = 10_000
    const val REGEX_TIMEOUT_MS = 2_000L
    const val CLIP_MAX = 200_000
    const val SNIFF_BYTES = 65_536
    const val UNDO_MAX_STEPS = 2_000
    const val UNDO_MAX_CHARS = 8_000_000
    const val TAB_WIDTH = 4
}
object TextKeys {
    fun sha1Hex(s: String): String         // SHA-1 of UTF-8 bytes, lowercase hex. MUST equal the old TextEditor.sha1Hex so old version folders stay found.
    fun sha256(bytes: ByteArray, len: Int = bytes.size): ByteArray
    fun hex(bytes: ByteArray): String
}
```

### 4.2 Encodings and line endings
```kotlin
enum class LineEnding(val label: String, val chars: String) { LF("LF", "\n"), CRLF("CRLF", "\r\n"), CR("CR", "\r") }

/** charset = a canonical name from TextCharsets.NAMES; bom only for UTF-8 / UTF-16LE / UTF-16BE. */
data class DocEncoding(val charset: String, val bom: Boolean)

object TextCharsets {
    val NAMES: List<String>  // picker order: "UTF-8","UTF-16LE","UTF-16BE","windows-1252","ISO-8859-1","GBK","Big5","Shift_JIS","EUC-KR"
    fun label(e: DocEncoding): String      // "UTF-8", "UTF-8 BOM", "UTF-16 LE BOM", "Windows-1252", "ISO-8859-1", "GBK", "Big5", "Shift_JIS", "EUC-KR"
    fun longLabel(name: String): String    // "Windows-1252 (Western)", "GBK (Chinese, simplified)", "Big5 (Chinese, traditional)", "Shift_JIS (Japanese)", "EUC-KR (Korean)", "ISO-8859-1 (Latin-1)"
    fun resolve(name: String): java.nio.charset.Charset?   // first supported of: Shift_JIS -> ["windows-31j","Shift_JIS"], EUC-KR -> ["x-windows-949","EUC-KR"], GBK -> ["GBK","GB18030"], others as named. Null when none is supported.
    fun bomBytes(e: DocEncoding): ByteArray    // EF BB BF / FF FE / FE FF, or empty
}
```

`EncodingDetector.detect(head: ByteArray, len: Int, localeLanguage: String): Sniff`
`data class Sniff(val encoding: DocEncoding, val binary: Boolean)`

The rules, in order:
1. BOM: `EF BB BF` → UTF-8+bom. `FF FE 00 00` → binary (UTF-32 is not supported). `FF FE` → UTF-16LE+bom. `FE FF` → UTF-16BE+bom.
2. UTF-16 without BOM: take the bytes at even and at odd offsets in the first 4 KB. If ≥ 30% of the odd bytes are 0 and ≤ 5% of the even bytes are 0 → UTF-16LE. The mirror case → UTF-16BE.
3. Binary: any NUL in the sample, or more than 5% bytes in `00-08, 0E-1A, 1C-1F` → `binary = true`, with encoding ISO-8859-1. ESC (1B), TAB, LF, CR and FF are allowed.
4. Valid UTF-8 using a strict decoder (REPORT) over the sample. An incomplete multi-byte sequence in the last 3 bytes of the sample is allowed, because the sample cuts the file. Pure ASCII counts as UTF-8.
5. Legacy: strict-decode the sample with each of GBK, Big5, Shift_JIS, EUC-KR, skipping any that fail. Score each one: the share of non-ASCII decoded chars in its script (GBK and Big5: U+4E00..9FFF; Shift_JIS: U+3040..30FF plus U+4E00..9FFF; EUC-KR: U+AC00..D7AF). Take the best score ≥ 0.6. On a tie, prefer the locale (`zh` with region CN or SG → GBK; zh-TW and zh-HK → Big5; `ja` → Shift_JIS; `ko` → EUC-KR), then the list order.
6. Otherwise windows-1252 if it strict-decodes, else ISO-8859-1 (always decodes, byte-lossless).

```kotlin
class Decoded(
    val text: String,            // BOM removed, endings normalised to '\n'
    val ending: LineEnding,      // dominant; LF for text without any line break
    val mixedEndings: Boolean,
    val lossy: Boolean,          // strict decode failed OR encode(rawDecoded) != input bytes
    val longestLine: Int,        // chars
    val longestLineNumber: Int,  // 1-based
    val lineCount: Int,          // 0 for empty; terminators + (1 if the last line is non-empty)
)
sealed class EncodeResult {
    class Ok(val bytes: ByteArray) : EncodeResult()
    class Unmappable(val count: Int, val firstOffset: Int) : EncodeResult()   // offset in the '\n' text
}
object TextCodec {
    fun decode(bytes: ByteArray, len: Int, enc: DocEncoding): Decoded
    fun encode(text: String, enc: DocEncoding, ending: LineEnding): EncodeResult   // writes the BOM when enc.bom; '\n' -> ending.chars
    fun decodeRaw(bytes: ByteArray, off: Int, len: Int, enc: DocEncoding): String  // REPLACE, no normalisation (paged rows, version preview)
}
```
`decode` must make the round trip exact: for a non-lossy input with uniform endings, `encode(decode(b).text, enc, decode(b).ending)` returns exactly `b`. A file without a final newline stays without one. The BOM is kept or dropped as `enc.bom` says.

### 4.3 Paged row index
```kotlin
interface ByteSource : java.io.Closeable {
    val size: Long
    fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int   // -1 at EOF; implementations are synchronized
}
class FileByteSource(file: java.io.File) : ByteSource              // RandomAccessFile "r"
class ArrayByteSource(bytes: ByteArray) : ByteSource

class PageText(val page: Int, val firstRow: Int, val rows: Array<String>, val lineNumbers: IntArray)  // rows: decoded, endings stripped, tabs NOT expanded; lineNumbers 1-based, 0 = continuation row

class RowIndex(val encoding: DocEncoding) {
    @Volatile var rowCount: Int; @Volatile var lineCount: Int; @Volatile var done: Boolean
    @Volatile var bytesScanned: Long
    @Volatile var lfCount: Int; @Volatile var crlfCount: Int; @Volatile var crCount: Int
    @Volatile var longestRowChars: Int        // estimate for the no-wrap content width (≤ ROW_BYTES)
    fun build(src: ByteSource, isActive: () -> Boolean, onProgress: () -> Unit)   // blocking; appends pages; onProgress at most every 100 ms and at the end
    fun readPage(src: ByteSource, page: Int): PageText                            // blocking; pages already indexed only
    fun rowOfLine(src: ByteSource, line: Int): Int                                 // blocking; first row of a 1-based line (binary search on page first lines, then one page read)
    fun dominantEnding(): LineEnding
    fun mixed(): Boolean
}
```
Splitting rules (identical in `build` and `readPage`, so rows always line up):
* A row ends at LF, CRLF or a lone CR (the code unit is 2 bytes for UTF-16; check CR at the end of a buffer by peeking the next unit). The terminator belongs to the row and is not shown.
* A row also ends when it reaches `ROW_BYTES` (8192 for UTF-16) without a terminator. The cut must fall on a character boundary, found with a per-family stepper:
  * UTF-8: never before a byte of the form `10xxxxxx`.
  * UTF-16: on an even offset, and not between a high and a low surrogate.
  * DBCS (GBK, Big5, EUC-KR: lead `81-FE`; Shift_JIS: lead `81-9F, E0-FC`): track lead bytes from the row start.
  * Single-byte charsets: anywhere.

  The next row is a continuation (line number 0).
* A trailing empty row after a final terminator is **not** a row, so the counts match `wc -l` and `Decoded.lineCount`.
* Storage: growable `LongArray pageStart`, `IntArray pageFirstLine` (line number of the first row of the page, or of its line if it is a continuation) and `BooleanArray pageFirstIsCont`, grown by doubling. Readers use the `@Volatile` rowCount and read only pages below it.

### 4.4 Find and replace
```kotlin
data class FindOptions(val matchCase: Boolean = false, val wholeWord: Boolean = false, val regex: Boolean = false)
class FindResult(val starts: IntArray, val ends: IntArray, val capped: Boolean, val error: String?) { val count: Int get() = starts.size }
class ReplaceAllResult(val from: Int, val to: Int, val replacement: String, val count: Int, val error: String?)  // replace [from, to) of the input with `replacement`
class PagedMatches(val rows: IntArray, val starts: IntArray, val ends: IntArray, val capped: Boolean, val error: String?)
class SearchTimeout : RuntimeException()

object TextSearch {
    fun compile(query: String, opt: FindOptions): java.util.regex.Pattern   // throws PatternSyntaxException
    fun findAll(text: CharSequence, query: String, opt: FindOptions, limit: Int = TextLimits.MAX_MATCHES,
                timeoutMs: Long = TextLimits.REGEX_TIMEOUT_MS, isActive: () -> Boolean = { true }): FindResult
    fun matchAt(text: CharSequence, start: Int, query: String, opt: FindOptions): Int        // match end if a match starts exactly at start, else -1
    fun expandReplacement(text: CharSequence, start: Int, query: String, opt: FindOptions, replacement: String): String?  // null when no match at start
    fun replaceAll(text: String, query: String, opt: FindOptions, replacement: String,
                   timeoutMs: Long = TextLimits.REGEX_TIMEOUT_MS): ReplaceAllResult
    fun searchPages(index: RowIndex, src: ByteSource, query: String, opt: FindOptions, limit: Int,
                    isActive: () -> Boolean, onProgress: (found: Int, fraction: Float) -> Unit): PagedMatches
}
```
* Flags: always `MULTILINE`. Without `matchCase`, add `CASE_INSENSITIVE or UNICODE_CASE`. A literal query uses `Pattern.quote`. `wholeWord` wraps the pattern in `(?<![\p{L}\p{N}_])(?:…)(?![\p{L}\p{N}_])`, not `\b`, so it works beyond ASCII.
* Timeout: the input is wrapped in a private `CharSequence` whose `charAt` throws `SearchTimeout` once the deadline passes or `isActive()` is false. `findAll` returns `error = "Pattern too slow"`.
* An empty match is recorded and the scan moves on by one char (so `^` matches each line once). A `PatternSyntaxException` gives `error = "Invalid pattern: " + e.description`.
* Replacement expansion, regex mode only: `$0`–`$99`, `${name}`, `\n`, `\t`, `\\` and `\$`. In literal mode the replacement is used as typed.
* `replaceAll` builds the replacement for the span from the first match start to the last match end in one StringBuilder, so the UI applies a **single** `Editable.replace`.
* `searchPages`: page by page on raw rows; regex per row (no matches across lines in the paged viewer).

### 4.5 Undo stack
```kotlin
class TextEdit(val start: Int, val removed: String, val inserted: String, val selBefore: Int, val selAfter: Int, val time: Long)
enum class MergeHint { AUTO, FORCE, NEVER }
class UndoStack(maxSteps: Int = TextLimits.UNDO_MAX_STEPS, maxChars: Int = TextLimits.UNDO_MAX_CHARS) {
    fun record(e: TextEdit, hint: MergeHint = MergeHint.AUTO)   // drops the redo tail
    fun canUndo(): Boolean
    fun canRedo(): Boolean
    fun undo(): TextEdit?     // caller: replace [start, start + inserted.length) with removed; selection = selBefore
    fun redo(): TextEdit?     // caller: replace [start, start + removed.length) with inserted; selection = selAfter
    fun breakGroup()          // the next record starts a new step
    fun markSaved()           // also calls breakGroup()
    fun isAtSaved(): Boolean
    fun revision(): Long      // id of the current state; goes back to an earlier id after undo
    fun clear()
}
```
Merging with `AUTO` happens only when all of these hold:
* the time since the last step is under 1,500 ms;
* the previous step did not end with `\n`;
* one of the following:
  1. **Typing or IME composing:** the new edit lies inside, or directly after, the last step's inserted range (`new.start in last.start..last.start + last.inserted.length` and `new.start + new.removed.length <= last.start + last.inserted.length`). Rewrite `last.inserted`.
  2. **Backspace run:** both edits insert nothing, and `new.start + new.removed.length == last.start`. Prepend to `last.removed`.

`FORCE` always merges (auto-indent after Enter). `NEVER` never merges (paste, replace, replace all, indent block). An edit where `removed == inserted` is ignored. Each step gets a new id from a counter; merging keeps the id. Trimming the oldest steps can drop the saved point, and then `isAtSaved()` stays false until the next save.

### 4.6 Line starts (incremental)
```kotlin
class LineStarts {
    companion object { fun of(text: CharSequence): LineStarts }
    val lineCount: Int                       // number of '\n' + 1
    fun lineOf(offset: Int): Int             // 0-based, binary search
    fun startOf(line: Int): Int
    fun applyEdit(start: Int, removed: CharSequence, inserted: CharSequence)   // O(lines) arraycopy, no full rescan
}
```

### 4.7 Indentation and tabs
```kotlin
data class IndentStyle(val useTabs: Boolean, val width: Int) { val unit: String get() = if (useTabs) "\t" else " ".repeat(width) }
class LineEditResult(val start: Int, val end: Int, val replacement: String, val selStart: Int, val selEnd: Int)
class ExpandedRow(val text: String, val map: IntArray?)   // map[rawIndex] = shown index (size raw.length + 1); null when there were no tabs
object TextIndent {
    fun detect(text: CharSequence, maxLines: Int = 2000): IndentStyle          // more tab-led lines -> tabs; else the most common positive indent step among 2/4/8; default 4 spaces
    fun autoIndent(text: CharSequence, newlineAt: Int, style: IndentStyle, bracketIndent: Boolean): String  // whitespace to insert after the '\n' at newlineAt: the previous line's leading whitespace, plus style.unit if bracketIndent and that line ends (ignoring trailing spaces) with { [ (
    fun indentLines(text: CharSequence, selStart: Int, selEnd: Int, style: IndentStyle): LineEditResult
    fun outdentLines(text: CharSequence, selStart: Int, selEnd: Int, style: IndentStyle): LineEditResult
    fun expandTabs(raw: String, width: Int = TextLimits.TAB_WIDTH): ExpandedRow
}
```

### 4.8 Drafts, versions, per-file memory, URI paths
```kotlin
class DraftMeta(val target: String, val encoding: DocEncoding, val ending: LineEnding,
                val baseSize: Long, val baseModified: Long, val baseHash: String, val savedAt: Long)
class TextDrafts(val dir: java.io.File) {                   // filesDir/text-drafts
    fun write(target: String, meta: DraftMeta, text: String): Boolean   // file <sha1(target)>.draft; temp file + rename
    fun read(target: String): Pair<DraftMeta, String>?
    fun meta(target: String): DraftMeta?                    // header only
    fun delete(target: String)
    fun prune(now: Long, maxAgeMs: Long = 30L * 24 * 3600 * 1000, maxCount: Int = 20)
}
```
Draft file format (version 1): `UNICORN-DRAFT 1\n`, then `key=value\n` lines (target, charset, bom, ending, baseSize, baseModified, baseHash, savedAt; values escaped with `\n` → `\\n` and `\\` → `\\\\`), then one empty line, then the text in UTF-8. Unknown keys are ignored. A bad header makes `read` return null.

```kotlin
class TextVersionInfo(val file: java.io.File, val time: Long, val size: Long)
class TextVersions(val root: java.io.File) {               // filesDir/versions (the same root as 1.1)
    fun save(target: String, bytes: ByteArray, now: Long = System.currentTimeMillis()): Boolean   // <root>/<sha1(target)>/<ms>.bin; keeps the newest 10 (.txt and .bin together)
    fun list(target: String): List<TextVersionInfo>         // newest first; accepts old "<ms>.txt" and new "<ms>.bin"
    fun read(v: TextVersionInfo): ByteArray?                // raw bytes (old .txt files are the UTF-8 bytes of a UTF-8 file, so they are raw bytes too)
}

class FileMemory(val line: Int, val cursor: Int, val fontTenths: Int, val wrap: Boolean)
object FileMemoryCodec { fun encode(m: FileMemory): String; fun decode(s: String?): FileMemory? }   // "v1,<line>,<cursor>,<fontTenths>,<0|1>"

object TextUriPaths {
    fun fromDocumentId(authority: String, docId: String, primaryRoot: String): String?
    // "com.android.externalstorage.documents": "primary:Download/a.txt" -> "<primaryRoot>/Download/a.txt"; "home:x" -> "<primaryRoot>/Documents/x"; "ABCD-1234:x/y" -> "/storage/ABCD-1234/x/y"
    // "com.android.providers.downloads.documents": "raw:/storage/emulated/0/Download/a.txt" -> that path; anything else -> null
    // reject results containing "/../" or not starting with "/"
    fun cleanName(raw: String): String     // drop '/', control chars; never empty, "." or ".."; at most 120 UTF-8 bytes keeping the extension
}
```

### 4.9 Fs.kt additions (brief A)
```kotlin
fun readBytes(path: String, maxBytes: Int): ByteArray?   // blocking. java.io when readable; else FsClient.openRead with the same stat-length check as readText;
                                                         // else (PrivShell) cp to ownExternalCache() temp, read it, delete it. Never through `head -c` (shell output is text).
                                                         // Returns null when the file is larger than maxBytes (callers need whole files, never prefixes).
fun writeBytes(path: String, bytes: ByteArray): Boolean  // the body of today's writeText, taking bytes
fun writeText(path: String, text: String): Boolean = writeBytes(path, text.toByteArray(Charsets.UTF_8))   // behaviour unchanged
```
`readText` is not changed.

---

## 5. UI architecture (brief B)

### 5.1 Entry and contract
```kotlin
@Composable
fun TextEditorScreen(
    path: String, readOnly: Boolean, onBack: () -> Unit, onPreview: (String) -> Unit,
    onOpenHex: ((String) -> Unit)? = null,
)
```
* `path` can be a file path, a `file://` URI string, or a `content://` URI string.
* `readOnly = true` means the caller says this is a scratch copy (cache dirs) or the content URI has no write grant. The loader can still lift it for a content URI that maps to a writable real path (5.3 step 1).
* At the top:
  ```kotlin
  val vm: TextEditorViewModel = viewModel(key = "unicorn-text-editor")
  val doc = remember(path) { vm.open(path, readOnly) }
  val controller = remember(doc) { DocController(doc, vm) }
  ```
* `DisposableEffect(doc) { onDispose { controller.detach(); if (activity?.isChangingConfigurations != true) vm.park(doc) } }`. Get the activity by walking `ContextWrapper.baseContext` to a `ComponentActivity`.
* `LifecycleEventEffect(Lifecycle.Event.ON_STOP) { controller.flushDraftNow() }`
* `LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.checkDisk(doc) }`

### 5.2 `TextEditorViewModel(app: Application) : AndroidViewModel(app)` (TextEditorModel.kt)
Holds at most one `TextDoc` (the last one opened). It never holds a View, an Editable or a Context other than the Application.

```kotlin
class TextDoc(val target: String) {                     // all Compose state; read on main
    var phase by mutableStateOf(DocPhase.LOADING)        // LOADING, READY, ERROR
    var error by mutableStateOf<String?>(null)
    var title by mutableStateOf(nameOf(target))          // the display name for URIs
    var origin: DocOrigin                                // PathOrigin(path, viaShell) | UriOrigin(uri, canWrite)
    var localFile: java.io.File?                         // what is read: the real file or a private cache copy
    var size by mutableLongStateOf(0L); var modified = 0L
    var encoding by mutableStateOf(DocEncoding("UTF-8", false))
    var ending by mutableStateOf(LineEnding.LF); var mixed by mutableStateOf(false)
    var binary = false; var lossy = false
    var surface by mutableStateOf(Surface.NONE)          // NONE, DOCUMENT, PAGED
    var editing by mutableStateOf(false)
    var readOnlyReason by mutableStateOf<ReadOnlyReason?>(null)
    var editAnyway by mutableStateOf(false)              // user lifted LOSSY / LONG_LINES
    var text: String? = null                             // DOCUMENT snapshot (load, detach, save)
    var lineStarts: LineStarts? = null
    val undo = UndoStack()
    var revision by mutableLongStateOf(0L)               // undo.revision(), written by the watcher
    var metaDirty by mutableStateOf(false)               // encoding or ending changed, draft restored, "Edit anyway" with lossy bytes
    val dirty: Boolean get() { val r = revision; return editing && (r >= 0) && (!undo.isAtSaved() || metaDirty) }   // reading `revision` makes Compose track it
    var baseHash: ByteArray = ByteArray(0)
    var indent = IndentStyle(false, 4)
    var paged by mutableStateOf<PagedText?>(null)
    var draftOffer by mutableStateOf<DraftMeta?>(null)
    var diskChanged by mutableStateOf(false)
    var busy by mutableStateOf<String?>(null)            // "Preparing editor…", "Saving…"
    var cursor by mutableIntStateOf(0); var selEnd by mutableIntStateOf(0)   // for the status bar
    var lineOfCursor by mutableIntStateOf(1); var colOfCursor by mutableIntStateOf(1)
    var restore: FileMemory? = null
}
enum class ReadOnlyReason { BINARY, COPY, URI_READ_ONLY, TOO_LARGE, LONG_LINES, LOSSY, NO_WRITE }
sealed class SaveResult { object Saved; object ChangedOnDisk; class Unmappable(val count: Int, val firstOffset: Int); class Failed(val message: String) }
```

Members called by the UI. The UI never calls `Fs` or a `ContentResolver` itself.

| Member | Called from | Does |
|---|---|---|
| `open(target, readOnly): TextDoc` | screen start | Reuses the held doc when `target` matches, otherwise replaces it (the old doc's draft is flushed first) and launches `load`. |
| `park(doc)` | dispose (not a config change) | When not dirty, drops `text`, `lineStarts` and the paged caches. The next `open` reloads. |
| `load(doc, forceEncoding: DocEncoding? = null)` | `open`, reopen-with-encoding, reload | The pipeline in 5.3. |
| `startEditing(doc)` | Edit button | DOCUMENT: `editing = true`. PAGED (≤ EDIT_MAX): `busy = "Preparing editor…"`, read and decode the whole file on IO, set `text`, `surface = DOCUMENT`, `editing = true`. |
| `save(doc, text: String, force: Boolean, done: (SaveResult) -> Unit)` | Save, leave dialog, Done | Section 7. `text` is the snapshot taken on main. |
| `saveCopy(doc, text: String, dest: Uri, done: (Boolean) -> Unit)` | SAF result | Encodes like `save`, writes with `"wt"` (falls back to `"rwt"`), then switches `doc.origin` to the new URI (or its mapped path) and clears `readOnlyReason`. |
| `writeDraft(doc, text)` / `discardDraft(doc)` / `restoreDraft(doc): String?` | controller, banner | `TextDrafts` on IO. |
| `setEnding(doc, e)` / `setSaveEncoding(doc, e)` | status chips | Sets `metaDirty = true`. |
| `checkDisk(doc)` | ON_RESUME | Stats the file (size + mtime, or OpenableColumns for URIs). If changed and not dirty: `load` again, keep the position, toast "Reloaded: the file changed". If dirty: `diskChanged = true`, which shows the banner. |
| `versions(doc): List<TextVersionInfo>` / `versionText(doc, v): String` / `restoreVersion(doc, v, editorText: String?, done)` | version sheet | Raw bytes; preview decoded with `doc.encoding`. |
| `memory(doc): FileMemory?` / `rememberPos(doc, m: FileMemory)` | load, detach, pinch | `TextEditorPrefs`. |
| `copyLines(doc, fromRow, toRow, done: (String?) -> Unit)` | paged selection | Reads the rows on IO, stops at CLIP_MAX (`null` = too much). |
| `previewFile(doc, text: String?, done: (String) -> Unit)` | Preview | Clean: the path itself (local copy for URIs). Dirty: writes `text` to `cacheDir/text-preview/<name>` and returns that, so the user's edits are never saved without asking (bug 17). |

`TextEditorPrefs` (object, SharedPreferences `"text_editor"`) holds the globals `font` (Float sp, default 14), `wrap` (true), `numbers` (true), `mono` (true) and `theme` (`ReadingTheme.DEFAULT`). Per-file entries are stored as `m:<sha1(target)>` = `FileMemoryCodec`, and `order` is a `\n`-joined key list that keeps the newest 300. Do **not** touch `Prefs.kt` or `AppSettings`.

### 5.3 Load pipeline (`load`, all on `Dispatchers.IO`, try/catch around everything)
1. **Resolve the origin.**
   * `content://`: query OpenableColumns DISPLAY_NAME and SIZE. Then try to map the URI to a real path, but only for these authorities, and only when `Fs.hasStorageAccess(app)`:
     * `com.android.externalstorage.documents` and `com.android.providers.downloads.documents`: `DocumentsContract.isDocumentUri` and `getDocumentId`, then `TextUriPaths.fromDocumentId`.
     * `media` and `com.android.providers.media.documents`: query `MediaStore.MediaColumns.DATA`.

     Accept the path only when `File(p).isFile && canRead()` and its length equals SIZE (when SIZE is known). A mapped path becomes a `PathOrigin`: full features, atomic save, and editable when `File(p).canWrite()`, whatever the URI grant.
   * `file://`: the path from `Uri.parse(target).path`.
   * Otherwise the target is a path.
2. **Make the local readable file.**
   * Path readable with `java.io` → `localFile = File(path)`.
   * Otherwise, if `PrivShell.available()`: `Fs.itemOf(path)`, then `Fs.localCopyForViewing(app, item)` → `PathOrigin(path, viaShell = true)`. The size and mtime come from the item.
   * Otherwise ERROR: "Unicorn can't read this file. Turn on Shizuku or root in Settings to open files in protected folders."
   * URI not mapped: stream-copy `openInputStream` into `cacheDir/text-open/<sha1(target)>/<cleanName(display)>` with a 64 KB buffer. Errors: SecurityException → "The app that shared this file no longer allows access to it."; FileNotFoundException → "This file is no longer available."; ENOSPC → "Not enough free space to open this file." At startup, delete `text-open` folders older than 1 day.
3. **Sniff:** read `SNIFF_BYTES` → `EncodingDetector.detect(head, n, Locale.getDefault().toLanguageTag())`, or use `forceEncoding`.
4. **Choose the surface.**
   * `binary` → PAGED with ISO-8859-1, reason BINARY.
   * Else size ≤ DOC_MAX → read all bytes → `TextCodec.decode`. If `longestLine > LONG_LINE_MAX` → PAGED with reason LONG_LINES. Otherwise `text = decoded.text`, `lineStarts = LineStarts.of(text)` and `indent = TextIndent.detect(text)` (both computed here on IO), DOCUMENT.
   * Else PAGED: create `PagedText`, start `RowIndex.build` in `viewModelScope` on IO.
   * For every editable size (≤ EDIT_MAX), `baseHash` = sha256 of the bytes read. For a PAGED file ≤ EDIT_MAX, compute it while reading the bytes in `startEditing`.
5. **Read-only reason**, first match wins:
   1. BINARY.
   2. COPY: `readOnly && origin is PathOrigin`.
   3. URI_READ_ONLY: `UriOrigin && !canWrite`.
   4. TOO_LARGE: `size > EDIT_MAX`.
   5. LONG_LINES.
   6. LOSSY.
   7. NO_WRITE: `PathOrigin && !viaShell && !(File(path).canWrite() && File(path).parentFile?.canWrite() == true)`, or `viaShell && !PrivShell.available()`.

   LONG_LINES and LOSSY can be lifted with "Edit anyway".

   `UriOrigin.canWrite` = `app.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PERMISSION_GRANTED`.
6. **Draft:** `TextDrafts(app.filesDir/"text-drafts").meta(target)` → `draftOffer`. Call `prune` once per process.
7. **Memory:** `restore = TextEditorPrefs.memory(target)`.
8. On main: `phase = READY`.

### 5.4 `PagedText` (TextPagedView.kt), held by `TextDoc`, scoped to `viewModelScope`
```kotlin
class PagedText(val file: java.io.File, val encoding: DocEncoding, val lang: Syntax.Lang?, scope: CoroutineScope) {
    val index = RowIndex(encoding)
    var rowCount by mutableIntStateOf(0); var lineCount by mutableIntStateOf(0); var progress by mutableFloatStateOf(0f)
    val pages = mutableStateMapOf<Int, ShownPage>()      // LRU, at most PAGE_CACHE entries (evict the farthest from the last request)
    fun request(page: Int, dark: Boolean)                  // no-op when cached or in flight; loads with Mutex on IO, styles on Default
    fun clearStyles()                                      // theme change
    fun close()
}
class ShownPage(val firstRow: Int, val texts: Array<AnnotatedString>, val raw: Array<String>, val maps: Array<IntArray?>, val numbers: IntArray)
```
Styling a page:
1. Expand the tabs of each row (`TextIndent.expandTabs`) and join the rows with `\n`.
2. If `lang != null`, run `Syntax.spans(joined, lang)`.
3. Build each row with `Syntax.styled(joined, rowStart, rowEnd, spans, dark)`.

A block comment that crosses a page border is not coloured past the border. That is accepted.

### 5.5 Screen layout (TextEditor.kt), top to bottom
```
Scaffold(topBar = { TextTopBar(...) }) { pad ->
  Column(Modifier.fillMaxSize().padding(pad).background(style.bg)) {
    FindReplaceBar            // when findOpen
    TextBanner                // at most one: draft offer > disk changed > read-only reason
    Box(Modifier.weight(1f)) {
      DOCUMENT -> CodeEditorHost(doc, controller, style)  + TextFastScroller
      PAGED    -> PagedTextView(...)                       (includes its TextFastScroller)
      LOADING  -> centred CircularProgressIndicator; ERROR -> EmptyState(Ic.Doc, error, "Check that the file still exists and can be read.")
      busy != null -> scrim overlay with spinner + busy text
    }
    ExtraKeysRow(controller)  // only when doc.editing
    TextStatusBar(doc, controller)
  }
}
```
* No `imePadding()` here. AppRoot already applies it, and Scaffold's bottom padding drops to 0 while the keyboard is up, because the consumed insets are excluded.

**Top bar** (`UnicornTopBar`, title = `doc.title`). The subtitle strings must stay exactly like this, because tests use them:
* loading: "Loading"
* editing: "Editing" or "Edited"
* view: `"$lines lines  ·  ${formatSize(size)}"` (two spaces around the dot)
* paged while indexing: `"Indexing…  ·  ${formatSize(size)}"`

The actions are in a separate small composable, so a keystroke recomposes only them:

| Mode | Actions (in this order) |
|---|---|
| View | Find (`Icons.Default.Search`, cd "Find") · Edit (`Icons.Default.Edit`, cd "Edit"); shown when there is no reason, or the reason can be lifted and `editAnyway` is set · More |
| Edit | Find · Save (`Ic.Save`, cd "Save", enabled when dirty and not busy) · Done (`Icons.Default.Check`, cd "Stop editing") · More |
| Paged line selection | Back arrow replaced by Close (cd "Close selection"), title "N lines selected", then Copy (`Ic.Copy`, cd "Copy lines") · Share (`Icons.Default.Share`, cd "Share lines") |

**More menu (DropdownMenu), in order.** Hide items that do not apply; never show a disabled item without a reason.
* View mode:
  * Go to line
  * Go to top
  * Go to end
  * Word wrap ✓
  * Line numbers ✓
  * Monospace font ✓
  * Larger text, Smaller text (the menu stays open)
  * Reading theme ▸ Default / Sepia / High contrast
  * Select all (DOCUMENT) or Select lines (PAGED)
  * Copy all
  * Share
  * Open with (path origins only)
  * Reopen with encoding
  * Preview (md, markdown, html, htm)
  * Open in hex viewer (when `onOpenHex != null`)
  * Version history
* Edit mode:
  * Replace (opens find with the replace row)
  * Go to line
  * Word wrap ✓
  * Line numbers ✓
  * Larger text, Smaller text
  * Line endings ▸ LF / CRLF / CR
  * Save as… (SAF)
  * Preview
  * Version history

**TextBanner** (one Row, `surfaceContainerHigh`, `Icons.Default.Warning` tinted accent, 13 sp text, TextButtons on the right):

| Case | Text | Buttons |
|---|---|---|
| draftOffer | "Unsaved changes from {formatDate(savedAt)} were kept." (+ " The file changed since then." when the draft's baseHash ≠ current) | Restore · Discard |
| diskChanged | "This file changed on disk since you opened it." | Reload (asks "Discard your edits?") · Keep mine |
| BINARY | "This looks like a binary file. It is shown read-only." | Hex viewer (if `onOpenHex`) |
| COPY | "This is a temporary copy. Edits here would be lost." | Save a copy |
| URI_READ_ONLY | "The app that shared this file allows reading only." | Save a copy |
| TOO_LARGE | "Files over 2 MB open read-only so the phone stays fast." | none |
| LONG_LINES | "Line {n} is {k} characters long. Editing it may be slow." | Edit anyway (≤ EDIT_MAX) |
| LOSSY | "Some bytes are not valid {label}. Editing would change them." | Encoding · Edit anyway (confirm: "Bytes that aren't valid {label} become � when you save. The original stays in Version history.") |
| NO_WRITE | "Unicorn can't write to this folder." | Save a copy |

**TextStatusBar** (Row, 28 dp, `surfaceContainer`, 12 sp `onSurfaceVariant`, chips separated by 12 dp, horizontally scrollable). Each chip is a clickable Text.
* DOCUMENT: `Ln {line}, Col {col}` (plus ` ({n} selected)`) → Go to line · encoding label → EncodingSheet · `LF|CRLF|CR` (plus " (mixed)") → line-ending menu (edit mode) · `formatSize(size)` · state "Read-only" / "Edited" / "Saved".
* PAGED: `Line {first visible} of {lineCount}` · encoding · ending · size · "Read-only" · `Indexing {pct}%` while not done.

**FindReplaceBar.**
* Row 1: M3 `TextField(value: String)`, single line, `ImeAction.Search` → next · three toggle chips "Aa" (cd "Match case"), "W" (cd "Whole word"), ".*" (cd "Regular expression") · count text (`""` / `"0"` / `"{i+1}/{n}"` / `"10,000+"` / `"Searching {pct}%"`) · Previous (cd "Previous match") · Next (cd "Next match") · Close (cd "Close find").
* Row 2 (edit mode with replace): TextField (placeholder "Replace with") · TextButton "Replace" · TextButton "All".
* Error row: `error` text in `colorScheme.error`.
* **When the query changes, select the first match at or after the cursor or first visible row** (fixes bug 6). Next and Previous wrap around.

**EncodingSheet** (ModalBottomSheet):
* "Reopen with" list (radio, `TextCharsets.longLabel`). Disabled while dirty, with the hint "Save or discard your edits first". Choosing one calls `vm.load(doc, DocEncoding(name, bomOf(name)))` and keeps the position.
* "Save with" list (edit mode only): sets the save encoding and `metaDirty`, plus a "Byte order mark" switch for UTF-8 and UTF-16.

**Dialogs:**
* `SaveChangesDialog` "Save changes?": Save / Discard (error colour) / Cancel.
* `ChangedOnDiskDialog` "Changed outside the editor", text "{name} was changed by another app since you opened it.": Overwrite / Save a copy / Cancel.
* `UnmappableDialog` "{label} can't store {n} characters": Save as UTF-8 / Show first / Cancel.
* `SaveFailedDialog` "Couldn't save", text = message: Save a copy / Retry / Cancel.
* Go to line: `TextInputDialog` (label "Line (1 to N)"; accepts `N` or `N:C`).
* `VersionHistorySheet`: the current UI with `TextVersions`; the preview is decoded with `doc.encoding`, capped at 20,000 chars.

**Save a copy / Save as**:
```kotlin
rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri -> if (uri != null) vm.saveCopy(doc, controller.snapshot(), uri) { ok -> ... } }
```
* `mime = Opener.mimeOf(title)` when it is a specific type, else `"application/octet-stream"` (stops providers from appending ".txt").
* Launch with `doc.title`.

### 5.6 Document surface (TextCodeView.kt)

```kotlin
class CodeEditText(ctx: Context) : EditText(ctx)
class EditorScrollView(ctx: Context) : ScrollView(ctx)
class DocController(val doc: TextDoc, val vm: TextEditorViewModel)
@Composable fun CodeEditorHost(doc: TextDoc, controller: DocController, style: EditorStyle, modifier: Modifier = Modifier)
@Composable fun ExtraKeysRow(controller: DocController)
data class EditorStyle(val fontSp: Float, val wrap: Boolean, val numbers: Boolean, val mono: Boolean, val theme: ReadingTheme,
                       val bg: Int, val fg: Int, val gutterBg: Int, val gutterFg: Int, val lineBg: Int, val matchBg: Int, val currentBg: Int, val darkSyntax: Boolean)
enum class ReadingTheme { DEFAULT, SEPIA, HIGH_CONTRAST }
```
Colours are ARGB ints from `Color.toArgb()`.

| Theme | bg | fg | Gutter | Syntax palette |
|---|---|---|---|---|
| DEFAULT | `colorScheme.background` | `onBackground` | fg `onSurfaceVariant` α0.6; bg `surfaceContainerLow` | follows `LocalExtra.dark` |
| SEPIA | `0xFFF4ECD8` | `0xFF433422` | fg `0xFF8B7B65` | light |
| HIGH_CONTRAST | pure black / pure white, following dark | the opposite | fg `0xFFBDBDBD` / `0xFF424242` | follows dark |

In all themes: current line = fg α0.06; matches = accent α0.30; current match = accent α0.65.

**CodeEditText setup (in the AndroidView factory, once):**
* `isSaveEnabled = false`. Mandatory: EditText freezes its text into the Bundle, which crashes over 500 KB.
* `id` left unset.
* `background = null`; `gravity = Gravity.TOP or Gravity.START`.
* `inputType = TYPE_CLASS_TEXT or TYPE_TEXT_FLAG_MULTI_LINE or TYPE_TEXT_FLAG_NO_SUGGESTIONS`. No VISIBLE_PASSWORD, which forces Latin keyboards; no capitalisation flags.
* `imeOptions = IME_FLAG_NO_EXTRACT_UI or IME_FLAG_NO_FULLSCREEN`. This prevents the landscape extract view that copies the whole text.
* `importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS`.
* `if (SDK_INT >= 30) importantForContentCapture = IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS`.
* `breakStrategy = Layout.BREAK_STRATEGY_SIMPLE`; `hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE`.
* `setLineSpacing(0f, 1.25f)`; `typeface = if (mono) Typeface.MONOSPACE else Typeface.DEFAULT`; `setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp)`.
* `setHorizontallyScrolling(!wrap)`.
* Gutter: `setPadding(gutterPx, 8dp, 12dp, 8dp)`. `gutterPx = (max(4, digits(lineCount)) * charWidth) + 16dp` when numbers are on, else 12dp. Change the padding only when the digit count changes.
* `onSelectionChanged(s, e)`: calls `onSel?.invoke(s, e)`.
* `onDraw(canvas)`:
  1. Current-line rect behind the cursor line (when there is no selection).
  2. `super.onDraw(canvas)`.
  3. If numbers are on: `canvas.getClipBounds(r)`. Fill the gutter rect at `x = this.scrollX` with gutterBg. For layout lines from `layout.getLineForVertical(r.top - paddingTop)` to `getLineForVertical(r.bottom)`: when the line's start is 0 or `text[start - 1] == '\n'`, draw the number right-aligned at its baseline (`layout.getLineBaseline(l) + paddingTop`). The number of the first such line is `lineStarts.lineOf(start) + 1`, then +1 for each later paragraph start. **Never count newlines from 0 in onDraw.**
* `onKeyShortcut(keyCode, event)`, with Ctrl:
  * Z → undo; Shift+Z or Y → redo
  * S → save
  * F → find
  * G → go to line
  * Each returns true. This keeps TextView's own hidden undo out of our stack.
* `onKeyDown`: KEYCODE_TAB inserts `indent.unit`, or indents and outdents selected lines (Shift = outdent). Return true.
* `onTextContextMenuItem(id)`:
  * `android.R.id.paste` → `super.onTextContextMenuItem(android.R.id.pasteAsPlainText)` (API 23+). Rich clipboard spans would otherwise bring bold or size spans, which force reflow.
  * `copy` / `cut` with a selection longer than CLIP_MAX → toast and return true.
  * `android.R.id.undo` / `redo` → ours.
  * In view mode, `cut`, `paste` and `replace` → return true (no-op).
* `onCreateInputConnection(outAttrs)` → call super, then OR the two IME flags into `outAttrs.imeOptions` again.

**EditorScrollView:**
* `isFillViewport = true`; `isVerticalScrollBarEnabled = false` (TextFastScroller replaces it); `isSaveEnabled = false`.
* `override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int = if (rect.height() > this.height) 0 else super.computeScrollDeltaToGetChildRectOnScreen(rect)`. Without this, focusing the tall EditText jumps to its top.
* `onSizeChanged(w, h, oldw, oldh)`: when `h < oldh` (the keyboard opened) and the child is focused → `post { controller.scrollCursorIntoView() }`.
* Pinch: a `ScaleGestureDetector` fed in `onInterceptTouchEvent` and `onTouchEvent`. While scaling with two or more pointers, intercept and set `child.scaleX = child.scaleY = factor` with the pivot at the focus point. On end:
  1. Reset the scale to 1.
  2. Call `onScaleCommit(factor)`.
  3. The controller sets the font size (clamped to 8–32 sp).
  4. After the next layout, restore the first visible line.

  Never change the text size per frame on a 1 MB text.
* `setOnScrollChangeListener` → `onScrolled(scrollY)`: updates the fast-scroller fraction and debounces highlighting by 120 ms.

**CodeEditorHost:**
```kotlin
AndroidView(
  factory = { ctx -> controller.createViews(ctx, style) },       // returns the EditorScrollView
  modifier = modifier.fillMaxSize().testTag("text-doc").semantics { contentDescription = "Document" },
  onRelease = { controller.detach() },
  update = { controller.applyStyle(style) },                     // cheap, compares with the last applied style; NEVER calls setText
)
LaunchedEffect(doc.editing) { controller.setEditing(doc.editing) }
```

**DocController** (plain class; holds `et: CodeEditText?` and `sv: EditorScrollView?`):
* `createViews(ctx, style)`:
  1. Build the views.
  2. `loadText()`.
* `loadText()`:
  1. `doc.busy = "Opening…"`.
  2. Post twice (two frames, so the overlay draws).
  3. `et.setText(doc.text)`.
  4. Add a `TabStopSpan.Standard(TAB_WIDTH * charWidth)` over `[0, length]`, `SPAN_INCLUSIVE_INCLUSIVE`.
  5. **Only now** add the TextWatcher.
  6. Restore the cursor and scroll from `doc.restore` with `et.doOnNextLayout`.
  7. `doc.busy = null`.
* `detach()`:
  1. If `et != null`: `doc.text = et.text.toString()`; store the cursor and the first visible line (`vm.rememberPos`).
  2. Remove the watcher.
  3. Set `et = null`.
* `setEditing(b)`:
  * View: `et.filters = arrayOf(ReadOnlyFilter)`, `showSoftInputOnFocus = false`, `isCursorVisible = false`.
  * Edit: `filters = emptyArray()`, `showSoftInputOnFocus = true`, `isCursorVisible = true`, `requestFocus()`. If the cursor is off screen, put it at the first visible line. Then `post { imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT) }`.
  * `ReadOnlyFilter` returns `dest.subSequence(dstart, dend)`, a no-op that keeps selection, copy and the handles working. Do not use `keyListener = null`, which disables selection, and do not use `setTextIsSelectable`, which calls setText.
* **Watcher:**
  * `beforeTextChanged(s, start, count, after)`: capture `removed = s.subSequence(start, start + count).toString()` and `selBefore`.
  * `onTextChanged(s, start, before, count)`:
    1. `inserted = s.subSequence(start, start + count).toString()`.
    2. If `!doc.editing || removed == inserted`, return.
    3. `doc.lineStarts.applyEdit(start, removed, inserted)`.
    4. Unless `suppressRecord` is set (undo/redo), `doc.undo.record(TextEdit(...), hint)`, where hint = `pendingHint`, else NEVER when `inserted.length > 1 && removed.isEmpty() && !composing`, else AUTO.
    5. `doc.revision = doc.undo.revision()`.
    6. Schedule the draft (2 s) and the highlight (150 ms).
    7. `findInvalidate()`.
  * `afterTextChanged(s)`: if the last edit was exactly `"\n"` typed (count 1, before 0, not suppressed), insert `TextIndent.autoIndent(...)` at `start + 1` with `pendingHint = FORCE`. `bracketIndent` = `lang in CLIKE, CSS, JSON`.
* `undo()` / `redo()`:
  1. `BaseInputConnection.removeComposingSpans(et.text)`.
  2. `suppressRecord = true`; `et.text.replace(...)`; `suppressRecord = false`. lineStarts is still updated by the watcher.
  3. `et.setSelection(...)`.
  4. `imm.restartInput(et)`.
  5. `doc.revision = undo.revision()`.
* `canUndo` and `canRedo`: Compose state, updated whenever `revision` changes.
* `snapshot(): String = et?.text?.toString() ?: doc.text ?: ""`. On main, O(n), about 3 ms for 1 MB. Use it only for save, draft, find and preview, **never per keystroke**.
* `goToLine(line, col)`: offset = `lineStarts.startOf(line - 1) + col - 1`, clamped. Call `et.setSelection(off)`; in edit mode also `requestFocus`; then `scrollToOffset(off, topThird = true)`. `scrollToOffset` computes `layout.getLineTop(layout.getLineForOffset(off)) + paddingTop - sv.height / 3` and calls `sv.scrollTo(0, y)`.
* `scrollCursorIntoView()`: if the cursor line rect lies outside `[sv.scrollY, sv.scrollY + sv.height]`, scroll it to 30% from the bottom.
* `goTop()` / `goEnd()`.
* `insertSymbol(s)`: `et.text.replace(selStart, selEnd, s)`.
* `moveCursor(keyCode)`: dispatch DPAD key down and up to `et`.
* `indent(outdent: Boolean)`.
* `applyHighlight()`:
  1. If `lang == null`, return.
  2. Visible range ±2 screens → char range from the layout, widened to line starts.
  3. `Syntax.spans(sub, lang)` on main (≤ about 40 KB).
  4. Remove the previous `ForegroundColorSpan` list and add new ones (at most 4,000).
  5. **Colour-only spans**, never StyleSpan, TypefaceSpan or other MetricAffecting spans, which trigger reflow.
* Find (DOCUMENT):
  1. `findRun(query, opt)`: debounce 250 ms, take `snapshot()`, run `TextSearch.findAll` on Default.
  2. Keep the results in Compose state.
  3. `paintMatches()`: BackgroundColorSpans for matches in the visible ±1 screen (at most 300), with the current match in the strong colour.
  4. Scroll the current match into view.
  5. **Do not rely on the EditText selection to show the match.** It is drawn only while the EditText has focus, and the find field has it. On closing find, `setSelection(match)` and focus.
* `replaceCurrent(repl)`: `TextSearch.expandReplacement(et.text, start, …)`. If null, re-run find. Otherwise replace with hint NEVER and advance.
* `replaceAll(repl)`: snapshot, run `TextSearch.replaceAll` on Default, and check `doc.revision` is unchanged. Then apply **one** `et.text.replace(from, to, replacement)` with hint NEVER and toast "Replaced {n}".
* Drafts: `scheduleDraft()` uses a Handler with `postDelayed(2000)`. `flushDraftNow()` writes when dirty, and deletes the draft when it is clean.

**ExtraKeysRow** (only in edit mode): a horizontally scrolling Row, 44 dp, `surfaceContainerHigh`. Each key is a 44×44 dp `Box` with `Modifier.clickable` / `combinedClickable` and `focusProperties { canFocus = false }`, so the EditText keeps focus and the IME stays open.

Keys in order:
* ⇥ (cd "Tab"; long-press = outdent)
* ↶ (cd "Undo", dimmed when `!canUndo`)
* ↷ (cd "Redo")
* ◀ (cd "Cursor left") · ▶ (cd "Cursor right") · ▲ (cd "Cursor up") · ▼ (cd "Cursor down")
* then the symbols `{ } ( ) [ ] < > = ; : " ' / \ | & ! ? # $ % * + - _ ~ @ ^` (cd = the symbol)

### 5.7 Paged surface (TextPagedView.kt)
```kotlin
@Composable fun PagedTextView(paged: PagedText, style: EditorStyle, listState: LazyListState, matches: PagedMatches?, currentMatch: Int,
                              selection: IntRange?, onLongPressRow: (Int) -> Unit, onTapRow: (Int) -> Unit, onPinch: (Float) -> Unit, modifier: Modifier = Modifier)
@Composable fun TextFastScroller(fraction: () -> Float, visible: Boolean, onDrag: (Float) -> Unit, label: (Float) -> String, modifier: Modifier = Modifier)
```
* `key(paged) { LazyColumn(state = listState) { items(count = paged.rowCount) { i -> PagedRow(i, …) } } }`. **No `key =` on items**: rows are identified by index, and line numbers repeat (0 for continuations).
* `PagedRow(i)`:
  1. `val p = i / PAGE_ROWS`.
  2. `LaunchedEffect(p) { paged.request(p, style.darkSyntax) }`.
  3. Read `paged.pages[p]`. When it is missing, draw a blank row of one line height with the number "".
  4. `Row { if (numbers) NumberText; Text(row, softWrap = wrap) }`.
  5. Both Texts use **the same `TextStyle`** (fontFamily, fontSize, lineHeight = 1.25 em), so the baselines match (bug 12).
* Wrap off: `Modifier.horizontalScroll(h)` on the LazyColumn plus `requiredWidth(gutter + longestRowChars * charWidth + 24dp)`. The width is fixed, so it does not jump. The number cell uses `Modifier.graphicsLayer { translationX = h.value.toFloat() }` with an opaque gutterBg and `zIndex(1f)`, so it stays put while the text scrolls sideways. `charWidth` comes from `rememberTextMeasurer().measure("0000000000", style).size.width / 10f`.
* Match highlight: for row `i`, the matches with `rows[k] == i` (binary search; `matches.rows` is sorted) map through `maps[i]` and are added as background spans in `remember(i, page, matches, currentMatch)`.
* Line selection: a long-press on a row calls `onLongPressRow(i)`, which sets anchor = i. A tap with the anchor set extends `selection = min..max`. Selected rows get `accent α0.18`. **No SelectionContainer anywhere in the paged view.**
* Pinch: on the outer Box,
  ```kotlin
  pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); do { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.changes.count { it.pressed } >= 2) { onPinch(e.calculateZoom()); e.changes.forEach { it.consume() } } } while (e.changes.any { it.pressed }) } }
  ```
  One finger is never consumed, so scrolling keeps working. The font size is live (Compose re-lays out only the visible rows) and is saved on release.
* Wrap toggle keeps `firstVisibleItemIndex`. Rows are the same with wrap on or off; only heights change.
* `TextFastScroller`:
  * A 6 dp thumb on the right edge with a 48 dp touch target.
  * Shown when `rowCount > 200` (or the document is longer than 3 screens), fading out 1.5 s after the last scroll. Always shown while dragging.
  * Dragging maps y to a fraction and calls `scrollToItem((f * rowCount).toInt())`; for DOCUMENT it calls `sv.scrollTo(0, f * range)`.
  * A bubble shows `label(f)` ("Line 12,345").
  * Read the position in `graphicsLayer {}` so scrolling does not recompose.

### 5.8 Gestures (summary)
| Gesture | DOCUMENT view | DOCUMENT edit | PAGED |
|---|---|---|---|
| Tap | places the hidden cursor (updates Ln/Col) | cursor, keyboard | with a line selection: extends it |
| Double tap | selects a word (native) | selects a word | none |
| Long press | native selection + toolbar (Copy, Select all, Share; no Cut/Paste) | native selection + toolbar | starts line selection |
| Drag handles | native, auto-scrolls | native | none |
| Pinch | live scale, font committed on release | same | live font size |
| Fling | ScrollView fling | same | LazyColumn fling |
| Drag the fast scroller | jumps through the file | same | same |
| Back | collapse the selection > close find > leave | collapse the selection > close find > SaveChangesDialog if dirty > leave | close the line selection > close find > leave |

The BackHandler is `enabled` only while one of those inner states exists, or while editing and dirty.

### 5.9 Open with (`TextEditActivity.kt`)
```kotlin
class TextEditActivity : ComponentActivity()
```
* `onCreate` (one `try { } catch (t: Throwable)` around the body; rule R4):
  1. `CrashLog.install(this)`.
  2. `super.onCreate`.
  3. `Store.init(this)`; `Fs.ownPackage = packageName`; `try { Access.init(this) } catch`.
  4. `enableEdgeToEdge(...)` as in SaveToActivity.
  5. Read `intent.data`. If it is null, try `IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)`. If still null, toast "Nothing to open" and finish.
  6. target = `file://` → its path; `content://` → `uri.toString()`.
  7. `readOnly = scheme == "content" && checkUriPermission(uri, myPid, myUid, FLAG_GRANT_WRITE_URI_PERMISSION) != PERMISSION_GRANTED`.
  8. Content:
     ```kotlin
     setContent { UnicornTheme(Store.settings.theme, Store.settings.accent) {
       var preview by remember { mutableStateOf<String?>(null) }; var hex by remember { mutableStateOf<String?>(null) }
       Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {   // this activity has no AppRoot, so it adds imePadding itself
         when {
           hex != null -> HexEditorScreen(hex!!, onBack = { hex = null })
           preview != null -> WebViewerScreen(preview!!, onBack = { preview = null })
           else -> TextEditorScreen(target, readOnly, onBack = { finish() }, onPreview = { preview = it }, onOpenHex = { hex = it })
         }
       }
     } }
     ```
     Use `BackHandler` for the preview and hex states.
* No `onNewIntent`: standard launch mode, so each "Open with" is a new instance in the caller's task, and back returns to the caller. After process death the activity comes back with the same intent and grant, and the draft offer restores the edits.

**Manifest block** (brief B writes it to `.omega/requests/text-editor-ui.md`; the orchestrator pastes it inside `<application>`; INTERNET stays removed):
```xml
<!-- "Open with" > Unicorn Text Editor, for text files from any app -->
<activity
    android:name=".TextEditActivity"
    android:exported="true"
    android:label="Unicorn Text Editor"
    android:icon="@mipmap/ic_launcher"
    android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|keyboard|uiMode"
    android:windowSoftInputMode="adjustResize">
    <!-- content:// and file:// with a text-like MIME type -->
    <intent-filter>
        <action android:name="android.intent.action.VIEW" />
        <action android:name="android.intent.action.EDIT" />
        <category android:name="android.intent.category.DEFAULT" />
        <data android:scheme="content" />
        <data android:scheme="file" />
        <data android:mimeType="text/*" />
        <data android:mimeType="application/json" />
        <data android:mimeType="application/xml" />
        <data android:mimeType="application/javascript" />
        <data android:mimeType="application/x-javascript" />
        <data android:mimeType="application/x-sh" />
        <data android:mimeType="application/x-shellscript" />
        <data android:mimeType="application/x-yaml" />
        <data android:mimeType="application/yaml" />
        <data android:mimeType="application/toml" />
        <data android:mimeType="application/sql" />
        <data android:mimeType="application/x-subrip" />
        <data android:mimeType="application/x-wine-extension-ini" />
        <data android:mimeType="application/octet-stream" />
    </intent-filter>
    <!-- legacy file:// intents sent without a MIME type: match by extension -->
    <intent-filter>
        <action android:name="android.intent.action.VIEW" />
        <action android:name="android.intent.action.EDIT" />
        <category android:name="android.intent.category.DEFAULT" />
        <data android:scheme="file" android:host="*" />
        <data android:pathPattern=".*\\.txt" />  <data android:pathPattern=".*\\..*\\.txt" />  <data android:pathPattern=".*\\..*\\..*\\.txt" />
        <!-- repeat the three patterns for: log md ini conf cfg properties yaml yml toml json xml csv srt sh env -->
    </intent-filter>
</activity>
```
Why:
* `application/octet-stream` is included because Gmail, Telegram and many file managers send .log, .md, .ini, .conf, .properties and .yaml with that type. Leaving it out is the reason Unicorn is missing from the chooser. A real binary opened that way gets the BINARY banner with "Hex viewer".
* `pathPattern` is useless for `content://`: provider paths are opaque ids (`/document/1234`, `/attachment/…`) with no extension. It works only for `file://`, needs `host="*"`, and its `.*` stops at the first dot, hence the 1-, 2- and 3-dot variants.
* A typeless `file://` intent can only match a filter without `mimeType`, hence the second filter.

`pathSuffix` would be nicer but needs API 31 (minSdk is 26).

**MainActivity (orchestrator, one line):**
```kotlin
is Dest.Text -> TextEditorScreen(path = d.path, readOnly = d.readOnly, onBack = back, onPreview = { vm.go(Dest.Web(it)) }, onOpenHex = { vm.go(Dest.Hex(it)) })
```

**ExplorerViewModel (orchestrator):**
* In `open()`, before the `localCopyForViewing` call, add: `if (item.kind == FileKind.TEXT || item.kind == FileKind.CODE) { go(Dest.Text(item.path, isScratch(item.path))); return }`. The editor reads shell files itself and saves them through `Fs.writeBytes`, which fixes bug 19.
* Do the same in `openAs(item, "text")`.
* In `external()`: `"Open as text"` → `Dest.Text(path, isScratch(path))`.

---

## 6. Threading rules
* Main thread: `setText` (once per load, behind the busy overlay), Editable edits, `snapshot()` (only for save, draft, find, replace-all and preview), span updates for the visible window, `LineStarts.applyEdit`, `UndoStack.record`.
* IO: everything that touches a file, a ContentResolver, Fs or PrivShell; decode, encode, hashing, `RowIndex.build`, `readPage`.
* Default: `TextSearch.findAll`, `replaceAll`, page styling, `TextIndent.detect`.
* Any state read per keystroke (`revision`, `cursor`, `canUndo`) is read only in leaf composables (save action, status bar, extra keys). The `TextEditorScreen` body must not read them, or every keystroke recomposes the screen and runs the AndroidView `update`.

---

## 7. Save sequence (`vm.save`)
1. Main: `text = controller.snapshot()`, `rev = doc.undo.revision()`, `doc.busy = "Saving…"`.
2. IO: `TextCodec.encode(text, doc.encoding, doc.ending)`. On `Unmappable`, return `SaveResult.Unmappable`.
3. IO: read the current bytes (cap `EDIT_MAX * 2`):
   * path: `Fs.readBytes(path, cap)`;
   * URI: `openInputStream`.

   If `!force` and `sha256(current) != doc.baseHash`, return `ChangedOnDisk`. A missing file counts as changed; Overwrite recreates it.
4. IO: if the current bytes exist and differ from the new ones → `TextVersions(filesDir/"versions").save(target, current)`.
5. IO: write.
   * Path → `Fs.writeBytes(path, bytes)` (temp + fsync + rename, or the helper for shell paths).
   * URI → `openOutputStream(uri, "wt")`. If that throws, try `"rwt"`. **Never `"w"`**: on Android 10+ some providers do not truncate, which leaves stale bytes at the end.

   On failure → `Failed("Unicorn couldn't write this file.")`. For a URI, use "The app that owns this file did not accept the change. Save a copy instead."
6. IO verify: path → the new length equals `bytes.size`. URI → OpenableColumns SIZE (when reported) equals `bytes.size`. Otherwise `Failed("The file may not be complete. Save a copy to be safe.")`. Update the cache copy for URIs.
7. Main:
   1. `doc.baseHash = sha256(bytes)`; `size`; `modified`.
   2. `doc.undo.markSaved()` only if `doc.undo.revision() == rev` (no typing during the save). Otherwise keep it dirty.
   3. `metaDirty = false`.
   4. Delete the draft if clean.
   5. Toast "Saved".
   6. `busy = null`.

The draft is never deleted on failure.

Leaving while dirty: SaveChangesDialog. **Save** runs `save`, and the screen leaves only on `Saved`. **Discard** calls `vm.discardDraft`, then leaves. **Cancel** stays.

---

## 8. Tests

### 8.1 Brief A: `TextEngineTest.kt` (plain JUnit4, `org.junit.Test`, no runner annotation)
Name the tests like this:
* `detect_bomUtf8_utf16le_utf16be`
* `detect_utf16WithoutBom`
* `detect_binaryNul`
* `detect_windows1252_vs_utf8`
* `detect_gbk_shiftJis_eucKr_big5` (encode sample text with Java charsets)
* `detect_truncatedUtf8AtSampleEnd`
* `codec_roundTrip_byteExact` (UTF-8, UTF-8 BOM, UTF-16LE BOM, UTF-16BE BOM, CP1252, GBK, Shift_JIS; LF, CRLF, CR; with and without a final newline)
* `codec_mixedEndings_flagged`
* `codec_lossy_invalidUtf8`
* `codec_unmappable_reportsOffset`
* `rowIndex_matchesNaiveSplit` (random text with LF/CRLF/CR, built over `ArrayByteSource` with small buffers; rows and line numbers equal a naive split)
* `rowIndex_longLineChoppedOnCharBoundary_utf8_utf16_gbk`
* `rowIndex_crAtBufferBoundary`
* `rowIndex_rowOfLine`
* `rowIndex_noTrailingEmptyRow`
* `search_caseWordRegex`
* `search_emptyMatchesAdvance`
* `search_invalidPattern`
* `search_timeout` (`(a+)+b` on 30 'a's)
* `search_expandReplacementGroups`
* `search_replaceAll_singleSpan`
* `search_pages`
* `undo_typingMerges_newlineBreaks`
* `undo_backspaceRunMerges`
* `undo_imeComposingMerges`
* `undo_savedPointAndRevision`
* `undo_trimDropsSavedPoint`
* `undo_redoTailDropped`
* `lineStarts_randomEditsEqualRebuild`
* `indent_detect_autoIndent_indentOutdent`
* `expandTabs_map`
* `drafts_roundTrip_badHeader`
* `versions_keepTen_readsLegacyTxt`
* `memory_codec`
* `uriPaths_docIds`
* `sha1Hex_matchesLegacy` (compare with the old algorithm inlined in the test)

**FsTest additions:**
* `readBytes_returnsExactBytes_andNullWhenLarger`
* `writeBytes_replacesAtomically_keepsNoTempFile`
* `writeText_stillUtf8`

### 8.2 Brief B: screen tests (Compose, `app/src/androidTest`)
Add helpers to the test files. Do not touch ScreenTestBase's existing methods; new protected helpers there are fine, or put them in each test class:
* `docView(): CodeEditText`: walk `rule.activity.window.decorView` for the first `CodeEditText`.
* `docText(): String`: `runOnUiThread { docView().text.toString() }`.
* `waitDocText(part)`.
* `typeInDoc(s)`: on the UI thread, `et.text.insert(et.selectionEnd, s)`.

Compose test matchers cannot see text inside an AndroidView, so these view helpers are needed.

**ViewerScreenTest (update, keep all three tests):**
* `textViewerSurvivesDragSelectionWhileScrolling`:
  1. Paged part: `files.numberedLines("big-40000.txt", 40000)` (> 1 MB). Open it, wait for `textPart("Line 00001 of 40000")`, `performScrollToIndex(20000)`, wait for `textPart("Line 20001")`.
  2. `longPressAndDragPastBottom(...)` on the list; the screen must still show; "lines selected" appears in the top bar.
  3. Tap "Close selection".
  4. Document part: the 2000-line file. `longPressAndDragPastBottom(shown(hasTestTag("text-doc")))`; the screen still shows; `waitDocText("Line 02000 of 2000")`.
  5. Copy all → clipboard check as before.
* `textEditorTypesAndSaves`:
  1. Tap Edit, wait for "Editing".
  2. `typeInDoc("Typed by the screen test. ")`, wait for "Edited".
  3. Save, wait for the file content.
* `everyViewerOpensAndBackReturnsToBrowser`: the readme.md check becomes `waitDocText("Markdown body line…")`; the rest is unchanged.

**TextEditorScreenTest (new):**
* `crlfFile_editAndSave_keepsCrlf`: bytes `one\r\ntwo\r\n`; type "zero\n" at 0; Save; bytes == `zero\r\none\r\ntwo\r\n`.
* `windows1252File_showsEncoding_andSavesSameEncoding`: bytes `63 61 66 E9 0D 0A`; status shows "Windows-1252"; type "!" at the end of line 1; bytes == `63 61 66 E9 21 0D 0A`.
* `utf16BomFile_opensAsText`: "UTF-16 LE BOM" in the status bar; the text is visible.
* `undoRedo_extraKeys`: type, tap Undo → the text is restored; tap Redo.
* `findReplaceAll_savesAllReplaced`: "foo foo foo" → All "bar" → Save → "bar bar bar".
* `bigFile_opensPagedReadOnly`: a 3 MB file; "Read-only" in the status bar; banner text; there is no Edit button.
* `changedOnDisk_askedBeforeOverwrite`: edit; write the file from the test; Save → "Changed outside the editor" → Overwrite → the new content is saved.
* `draft_offeredAfterReopen`:
  1. Edit and wait 3 s (draft).
  2. Start `TextEditActivity` with `Intent(ACTION_VIEW, Uri.fromFile(file))` and `FLAG_ACTIVITY_NEW_TASK`; this is a new view model.
  3. "Unsaved changes from" appears; tap Restore → `docText` contains the edit.
* `openWith_contentUri_titleIsDisplayName`: start `TextEditActivity` with `Opener.uriFor(ctx, path)`, read grant only; the title equals the file name.
* `recreate_keepsEdits`: edit; `rule.activityRule.scenario.recreate()`; `docText` still contains the edit and the subtitle is "Edited".

---

## 9. Five-minute test on the phone (S23 Ultra)
1. **Code file, about 50 KB** (.kt or .json): opens at once with colours and line numbers. Pinch to zoom, then turn wrap off and on: the same line stays at the top.
2. **Edit** it:
   * Type at the last line: the keyboard never covers the cursor.
   * Enter keeps the indent; ⇥ indents; ↶ and ↷ work.
   * Change the system font size in Settings and come back: the edits are still there, with "Edited".
3. **Find** "fun" with Aa, then the regex `fun (\w+)`. Replace with `fn $1` → All shows "Replaced N". Save → "Saved". Then Version history → Restore the previous version.
4. **A Windows file** (CRLF, or Windows-1252 or GBK text): the status bar shows CRLF and the encoding. Edit, save, and check `0D 0A` in the hex viewer. Tap the encoding chip → Reopen with UTF-8 (garbled) → reopen with the right one.
5. **A 100 MB+ log**: it opens instantly with "Indexing…". Drag the fast scroller to the middle. Find a word: the count climbs. Long-press a line, tap a later line, Copy lines.
6. **Gmail attachment .txt** → the chooser lists **Unicorn Text Editor**. It opens with "allows reading only" → Save a copy. **Files app > Downloads .md** → Unicorn Text Editor → edit → save → reopen in Files to see the change.
7. **Drafts:** edit a file, swipe Unicorn away in Recents, open the file again → "Unsaved changes from … Restore".
8. **Disk change:** open a file and edit it. In Terminal, run `echo x >> file`. Save → "Changed outside the editor".
9. With Shizuku on: open a .txt or .json in `Android/data/<app>/files`. Edit and save; it is editable now.

---

## 10. Traps for the builders
1. **TextFieldValue vs TextFieldState.** Both exist in BOM 2025.08.00 (Compose foundation 1.9): `BasicTextField(value: TextFieldValue, …)` (legacy) and `BasicTextField(state: TextFieldState)` (stable since 1.7; `undoState` is still marked experimental). Material3 1.3.x `TextField` and `OutlinedTextField` take only String or TextFieldValue; the state-based M3 overloads arrived in 1.4. **Use neither for the document** (D1). Use M3 `TextField(value: String)` for the find, replace and go-to fields.
2. **Never `setText` in the AndroidView `update` lambda.** It runs on every recomposition. Load text only in `DocController.loadText()`.
3. **Add the TextWatcher after `setText`.** Otherwise the undo stack records a 1 MB insert and LineStarts doubles.
4. **`isSaveEnabled = false` on CodeEditText and EditorScrollView, and no view id.** EditText freezes its text into the Bundle, which crashes when the activity stops. Never put document text in `rememberSaveable`.
5. **Colour-only spans** (ForegroundColorSpan, BackgroundColorSpan). StyleSpan and RelativeSizeSpan are MetricAffecting and reflow the paragraph on every add or remove.
6. **The selection highlight is not drawn while the EditText is unfocused**, and the find field takes focus. Show matches with BackgroundColorSpan and select on closing find.
7. **ScrollView jump:** override `computeScrollDeltaToGetChildRectOnScreen`, or focusing the tall EditText scrolls to its top.
8. **IME:**
   * Before a programmatic edit (undo, redo, replace), call `BaseInputConnection.removeComposingSpans`; after it, call `imm.restartInput(et)`, or Gboard keeps composing the old word.
   * Set `IME_FLAG_NO_EXTRACT_UI` and `IME_FLAG_NO_FULLSCREEN`.
   * Use `TYPE_TEXT_FLAG_NO_SUGGESTIONS` (spell check off), not VISIBLE_PASSWORD.
9. **Insets:** AppRoot already has `imePadding()`, so do not add it in TextEditorScreen. `TextEditActivity` has no AppRoot and must add it. Do not add `navigationBarsPadding()` on top of the Scaffold padding.
10. **Never use a `"w"` output stream for URIs.** Use `"wt"`, then `"rwt"`, then fail with Save a copy.
11. **Clipboard:** guard copy and cut over `CLIP_MAX` in `onTextContextMenuItem`, and check `copyText`'s Boolean before toasting. Paste goes through `pasteAsPlainText`.
12. **LazyColumn keys:** none on rows (indexes). Wrap the list in `key(paged)` so a reload resets it. Never key by line number or text: duplicates crash.
13. **No SelectionContainer around a LazyColumn (rule R1)**, and none in the paged rows at all.
14. **R5:** do not use `java.net.URI` or `URLDecoder` to parse URIs (`android.net.Uri` only). The manifest keeps INTERNET removed.
15. **R4:** `TextEditActivity.onCreate` wraps its body in try/catch.
16. **R2:** no `Fs.*` or `PrivShell.*` call in a composable outside `withContext(Dispatchers.IO)`. All of it lives in the view model.
17. **The check tool and Android subclasses:** inside `CodeEditText`, write `this.layout`, `this.paddingTop`, `this.scrollX`, `this.text`. Bare inherited members look like missing imports to `tools/check.py`. Add `// check:allow ...` only for genuine Compose scope members.
18. **`removed == inserted` edits** (ReadOnlyFilter, IME re-commits) must be ignored by the watcher, or view mode fills the undo stack.
19. **Do not `toString()` the Editable per keystroke**, and do not count newlines from 0 in `onDraw`. Use LineStarts.
20. **Reading per-keystroke state** (`revision`, `cursor`) in the screen body recomposes everything. Read it only in leaf composables.
21. **CRLF:** the editor works on `\n` only. Do not strip or insert `\r` anywhere except `TextCodec`.
22. **Shift_JIS, EUC-KR and GBK:** use `TextCharsets.resolve` (windows-31j, x-windows-949 and GB18030 fallbacks). Android and desktop charset sets differ, so always check for null.
23. **Version history root stays `filesDir/versions/<sha1(path)>`**, so 1.1 histories keep showing. Old `.txt` files are raw bytes too.
24. **Icons:** only those listed in ARCHITECTURE.md exist. The extra keys use text glyphs.
25. **`CreateDocument(mime)`:** the type is fixed when the launcher is created. Use `application/octet-stream` for unknown types, or the provider appends ".txt".

---

## 11. Builder briefs (parallel; no shared files)

### Brief A: text engine
* **Goal:** implement sections 4.1–4.9 exactly. That is `TextEngine.kt` (pure Kotlin: no android, no androidx, no other project file), `Fs.readBytes` and `Fs.writeBytes` (`writeText` delegates to `writeBytes`, `readText` stays as it is), the tests in 8.1, and `tools/junitrun.sh`.
* **Files:** `app/src/main/java/com/karthik/unicorn/TextEngine.kt` (new), `app/src/main/java/com/karthik/unicorn/Fs.kt`, `app/src/test/java/com/karthik/unicorn/TextEngineTest.kt` (new), `app/src/test/java/com/karthik/unicorn/FsTest.kt`, `tools/junitrun.sh` (new).
* **`tools/junitrun.sh`:** a copy of `ktrun.sh` that adds `$L/junit-4.13.2.jar` to the compile classpath and `$L/junit-4.13.2.jar:$L/hamcrest-core-1.3.jar` to the run classpath. It runs `org.junit.runner.JUnitCore "$CLASS"` and exits with JUnitCore's status. Usage: `bash tools/junitrun.sh <TestClass> <files…>`.
* **Check:**
  ```
  python3 tools/check.py TextEngine.kt Fs.kt --src app/src/test/java/com/karthik/unicorn --has 'TextEngine.kt::class RowIndex' --has 'TextEngine.kt::object TextCodec' --has 'Fs.kt::fun writeBytes(path: String, bytes: ByteArray): Boolean' && bash tools/junitrun.sh com.karthik.unicorn.TextEngineTest app/src/main/java/com/karthik/unicorn/TextEngine.kt app/src/test/java/com/karthik/unicorn/TextEngineTest.kt | tail -3 | grep -q '^OK'
  ```
  (FsTest runs on CI with `:app:testDebugUnitTest`.)

### Brief B: editor UI, Open with, screen tests
* **Goal:** implement sections 5–7 and 8.2 against the engine API in section 4. Brief A builds the engine at the same time: do not write engine code or stubs. Write `.omega/requests/text-editor-ui.md` with the manifest block (5.9), the MainActivity line and the ExplorerViewModel edits.
* **Files:** `TextEditor.kt` (rewrite), `TextEditorModel.kt`, `TextCodeView.kt`, `TextPagedView.kt`, `TextEditActivity.kt` (all in `app/src/main/java/com/karthik/unicorn/`), `app/src/androidTest/java/com/karthik/unicorn/ViewerScreenTest.kt`, `TextEditorScreenTest.kt` (new), `UiTestFiles.kt` (helpers only). Do not edit Fs.kt, Docs.kt, Prefs.kt, MainActivity.kt, ExplorerViewModel.kt, the manifest or res/.
* **Check:**
  ```
  python3 tools/check.py TextEditor.kt TextEditorModel.kt TextCodeView.kt TextPagedView.kt TextEditActivity.kt --src app/src/androidTest/java/com/karthik/unicorn --has 'TextEditor.kt::onOpenHex: ((String) -> Unit)? = null' --has 'TextCodeView.kt::isSaveEnabled = false' --has 'TextEditActivity.kt::class TextEditActivity' && ! grep -n 'SelectionContainer' app/src/main/java/com/karthik/unicorn/TextPagedView.kt && test -f .omega/requests/text-editor-ui.md
  ```
  Unresolved engine names are expected locally until brief A lands.

### Orchestrator after both land
1. Apply the request file: manifest, MainActivity `onOpenHex`, ExplorerViewModel.
2. `strata refresh && python3 tools/stability_rules.py` (PASS).
3. `python3 tools/check.py --all --src app/src/test/java/com/karthik/unicorn --src app/src/androidTest/java/com/karthik/unicorn`.
4. Then the CI build and the tests.
