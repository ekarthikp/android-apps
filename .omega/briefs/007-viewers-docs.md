# Brief 007: viewers-docs
Status: worker-passed
Created: 2026-11-26

## Goal
Image viewer, text editor, hex editor, office viewer and FileText implement contract section F and the parser test passes

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt

## Done when
- run: python3 tools/check.py ImageViewer.kt TextEditor.kt HexEditor.kt Docs.kt DocParsers.kt OfficeViewer.kt --has 'Docs.kt::object FileText' --has 'TextEditor.kt::fun TextEditorScreen(' --has 'HexEditor.kt::fun HexEditorScreen(' --has 'ImageViewer.kt::fun ImageViewerScreen(' --has 'OfficeViewer.kt::fun OfficeViewerScreen(' && bash tools/ktrun.sh DocParsersTestKt app/src/main/java/com/karthik/unicorn/DocParsers.kt tools/tests/DocParsersTest.kt | grep -q 'DOC PARSERS OK'

## Notes
You own ImageViewer.kt, TextEditor.kt, HexEditor.kt, Docs.kt, DocParsers.kt, OfficeViewer.kt (in app/src/main/java/com/karthik/unicorn/) and tools/tests/DocParsersTest.kt. Implement section "F. Viewers 1" of docs/ARCHITECTURE.md with exactly those signatures. Fs (section A) is written by someone else; use Fs.readText / Fs.writeText as specified there.

DocParsers.kt (pure JVM: java.* only, no android imports, so it can be tested with tools/ktrun.sh)
- Text extraction from office files, which are zip archives of XML: docx (word/document.xml: paragraphs from w:p, text from w:t, tabs and line breaks), odt (content.xml: text:p / text:h), pptx (ppt/slides/slideN.xml in numeric order, a:t runs, one block per slide with a "Slide N" heading), xlsx (xl/sharedStrings.xml plus xl/worksheets/sheetN.xml; produce rows of cells for a table view and tab-separated text; sheet names from xl/workbook.xml), plus html-to-text (strip tags, script/style contents, decode common entities) and csv/tsv splitting (quoted fields). Use regex or a small hand parser on the XML text; javax.xml parsers are also acceptable. Decode XML entities. Never throw on malformed input: return what was read.
- tools/tests/DocParsersTest.kt: a `fun main()` in the default package that builds a tiny docx, pptx and xlsx in memory with java.util.zip.ZipOutputStream, runs the extractors, checks the text and cell values, and tests html-to-text and csv quoting. exitProcess(1) on any failure, prints "DOC PARSERS OK" on success. Run: bash tools/ktrun.sh DocParsersTestKt app/src/main/java/com/karthik/unicorn/DocParsers.kt tools/tests/DocParsersTest.kt

Docs.kt
- object FileText per the contract: plain text files and code directly (Fs.readText), office formats through DocParsers, html stripped, pdf on API 35+ only if you can confirm the exact android.graphics.pdf API for page text; otherwise return null for pdf. Always cut to maxChars.
- A syntax highlighter returning an androidx.compose.ui.text.AnnotatedString: comments, strings, numbers and keywords for the common families (C-like/Java/Kotlin/JS/TS, Python, shell, SQL), plus JSON keys vs values and XML/HTML tags and attributes. Colours chosen for dark and light backgrounds. Linear time; skip highlighting for inputs over 200 KB.

ImageViewerScreen(paths, startIndex, onBack)
- Black background, image fitted to the screen, pinch to zoom and pan, double-tap toggles 1x/2.5x, single tap shows/hides the top and bottom bars. Horizontal swipe when not zoomed (and arrow buttons) moves to the previous/next image in `paths`. Decode off the main thread with Thumbs.decodeSampled sized for the screen (cap the long side around 3000 px), keep at most a few bitmaps in memory.
- Top bar: file name, "3 / 20", share (Opener.share), an info sheet (dimensions, size, date, and EXIF camera, lens, exposure and whether GPS location is present via android.media.ExifInterface) and "Share without location" (Opener.share with stripLocation = true, off the main thread). Rotate-view button.
- Do not use HorizontalPager.

TextEditorScreen(path, readOnly, onBack, onPreview)
- Loads through Fs.readText(path, 2 MB). View mode: LazyColumn of lines with line numbers, monospace, syntax highlighting by extension, word-wrap toggle, font size control, find in file (matches highlighted, next/previous, count), go to line. Edit mode (not when readOnly, and only for files up to 300 KB): a monospace text field with the same find; Save writes with Fs.writeText and, before overwriting, keeps the previous content as a version in File(ctx.filesDir, "versions/<sha-1 of path>/<millis>.txt") (keep the newest 10). A "Version history" sheet lists versions with date and size, previews one and restores it (the current text becomes a new version first). This is the app's version history feature.
- Unsaved changes: BackHandler asks Save / Discard / Cancel. For .md, .markdown, .html, .htm show a Preview action that saves if needed and calls onPreview(path).
- Files that are not valid text (many NUL bytes) get a message offering the hex viewer instead... but you cannot navigate there yourself, so just say "This looks like a binary file" and show the text anyway in read-only mode.

HexEditorScreen(path, onBack)
- Reads with RandomAccessFile in pages; LazyColumn rows of 8 bytes (16 when the screen is 600 dp or wider): offset, hex bytes, ASCII. Go to offset (hex or decimal). Search for a text string or hex byte sequence with next/previous. Shows file size and the offset of the first visible row.
- Editing (overwrite only, never insert): tapping a row opens a dialog with that row's bytes as hex; valid same-length input is written in place after a confirmation; refuse when the file is not writable. For files under 20 MB make one backup copy next to the file ("name.bak") before the first write of a session and say so.

OfficeViewerScreen(path, onBack)
- docx/odt: readable text view (selectable, comfortable line height). pptx: one card per slide. xlsx/csv/tsv: a scrollable grid (horizontal and vertical) with a header row for column letters, row numbers, and sheet tabs when there are several sheets. Top bar actions: find, Open with another app (Opener.openWith), share. Old binary .doc/.xls/.ppt cannot be parsed: say so and offer Open with another app.

## When finished
Run `python3 .claude/omega/check.py 007 --by worker` and report its last line plus the files you changed.
