# Brief 002: archives
Status: accepted
Created: 2026-11-26

## Goal
Archives.kt and ArchiveScreen.kt exist and implement contract section B exactly

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt

## Done when
- run: python3 tools/check.py Archives.kt ArchiveScreen.kt --has 'Archives.kt::fun createZip' --has 'ArchiveScreen.kt::fun ArchiveScreen('

## Notes
You own Archives.kt and ArchiveScreen.kt (create them in app/src/main/java/com/karthik/unicorn/). Implement section "B. Archives" of docs/ARCHITECTURE.md with exactly those signatures.

Formats
- zip/jar: zip4j 2.11.5 (net.lingala.zip4j.ZipFile). Listing from fileHeaders; isEncrypted(); extractAll / extractFile; wrong password surfaces as ZipException with type WRONG_PASSWORD -> throw ArchivePasswordException(true); encrypted with no password -> ArchivePasswordException(false). createZip: ZipParameters with CompressionMethod.DEFLATE; when a password is given set isEncryptFiles = true, encryptionMethod = EncryptionMethod.AES, aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256. Add folders with addFolder and files with addFile. Use zip4j's ProgressMonitor or per-file callbacks to feed cb.onProgress, and honour cb.isActive() (delete the partial zip when cancelled).
- 7z: Apache commons-compress 1.28.0, org.apache.commons.compress.archivers.sevenz.SevenZFile via its builder (SevenZFile.builder().setFile(file).setPassword(chars).get()). Read entries with getEntries()/getInputStream(entry). Detect "needs password" (org.apache.commons.compress.PasswordRequiredException) and wrong password (IOException / corrupt stream right after supplying one).
- tar, tar.gz/tgz, tar.bz2/tbz2, tar.xz/txz: TarArchiveInputStream over the matching compressor stream (GzipCompressorInputStream, BZip2CompressorInputStream, XZCompressorInputStream). A plain .gz/.bz2/.xz that is not a tar is one entry named after the file without the suffix.
- rar: junrar 7.5.5 (com.github.junrar.Archive(File, String?) , fileHeaders with fileName, isDirectory, fullUnpackSize, mTime; archive.extractFile(header, outputStream)). RAR5 throws com.github.junrar.exception.UnsupportedRarV5Exception: turn that into IOException("RAR5 archives are not supported yet. Extract this one with another app."). Normalise backslashes in rar entry names to '/'.
- You cannot download these jars here. Where you are not certain of a class or method name, look it up (web search for the library's javadoc or GitHub source) instead of guessing; a wrong name fails the real build.
- Security: reject any entry whose resolved output path escapes destDir (zip slip), skip symlink entries, never overwrite outside destDir.
- Entry paths in ArchiveEntry: '/' separators, no leading or trailing slash. Synthesise missing parent folder entries so every folder on the way to a file exists exactly once in the list.

ArchiveScreen (path, onBack, onOpenExtracted, onExtractedTo)
- Looks like the file browser: UnicornTopBar with the archive name, a breadcrumb line for the current folder inside the archive, FileRow-style rows (build FileItem values with path = entry path for icons), folders first, natural sort. BackHandler goes up one level inside the archive, then calls onBack.
- On open: load the listing off the main thread; when ArchivePasswordException arrives show PasswordDialog (with "Wrong password" as the error on retries) and try again.
- Tap a file: extract just that entry to File(ctx.cacheDir, "archive_peek/<name>") and call onOpenExtracted(thatPath).
- Top bar action "Extract all": extracts to a new folder next to the archive named after it (Fs.uniqueName on the parent), with ProgressDialog and cancel, then calls onExtractedTo(folderPath). Long-press a row offers "Extract this" for a single file or folder into that same kind of sibling folder.
- Show total entries and unpacked size in the subtitle. Errors become a short message on screen, never a crash.

## When finished
Run `python3 .claude/omega/check.py 002 --by worker` and report its last line plus the files you changed.
