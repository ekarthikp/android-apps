# Decisions

What is settled, with the date and why. Added with `log.py decision`.

| Date | Decision | Why |
|------|----------|-----|
| 2026-11-26 | Main session orchestrates; subagents on a cheaper model do bulk work | Keep the strong model for planning and checking, spend volume on the cheap one |
| 2026-11-26 | Every brief ends with a runnable "Done when:" check, rerun by the orchestrator | A worker's report is a claim; the check is the proof |
| 2026-11-26 | v1 ships with no INTERNET permission; cloud, LAN and casting are deferred | user asked for no tracking; the manifest removes the permission so it is provable |
| 2026-11-26 | Gemma runs through LiteRT-LM 0.18.0 from a user-supplied .litertlm file | keeps the app offline; a 2.6 GB model cannot ship in the APK |
| 2026-11-26 | Kotlin and the Compose compiler plugin are 2.4.0, not the skill baseline 2.2.21 | litertlm-android 0.18.0 is compiled with Kotlin 2.4 and drags in stdlib 2.4.0, which a 2.2 compiler cannot read (CI build 1) |
| 2026-11-26 | Claude connects through a share-sheet hand-off (file map out, plan in), not a live link | keeps the app without INTERNET; the user controls what is sent; every change is previewed and undoable |
| 2026-11-26 | Elevated access uses a Shizuku UserService helper with the 1.0 shell path kept as fallback | Shizuku is removing newProcess and shell pipes are slow; fallback means 1.0 behaviour cannot regress |
| 2026-12-03 | Stability rules run through the Strata graph before every build (tools/stability_rules.py) | the 1.1 crash class (SelectionContainer around a lazy list) is now caught automatically; verified on the 1.1 code |
| 2026-12-04 | Every push runs tests.yml; results on branch test-results-app-unicorn-explorer, read with tools/ci_tests.sh | a stability gate the orchestrator can check without GitHub UI |
| 2026-12-05 | Text editor rebuild: framework EditText (CodeEditText) via AndroidView up to 1 MB, paged viewer above; Open-with filter includes application/octet-stream | Compose BasicTextField re-lays out the whole text per keystroke; many apps send .log/.md/.yaml as octet-stream so Unicorn would otherwise be missing from choosers |
| 2026-12-05 | Encoding detection: windows-1252 checked before CJK for mostly-ASCII text; CJK needs 4+ non-ASCII chars; ties by script share | German/French Windows files were detected as GBK; the 'Reopen with encoding' picker covers the rare short-CJK miss |
| 2026-12-21 | 2.0: new look and shell built inline by the main session, not through worker briefs | one design had to hold across every screen; briefing it would have cost more than building it |
| 2026-12-21 | Fonts are one static file per weight, never variable fonts | Android 17 no longer returns a changed Typeface for font variations, so titles would stay thin on the owner's phone |
| 2026-12-21 | RAR 5 and rarer archives are read with libarchive-android 1.1.6 (native, 16 KB pages); RAR 4 stays on junrar | most rar files made since 2013 are RAR 5 and junrar cannot read them; junrar still opens locked RAR 4 |
| 2026-12-21 | The store build is shrunk with R8 but not renamed | Play asks for smaller code from February 2027; keeping names keeps crash notes readable |
| 2026-12-21 | Images and Videos open as a wall without names, newest first; each library page keeps its own view | photos are found by eye and date, not by file name |
| 2026-12-21 | An AI answer can be flagged and hidden inside the app; sending the report is up to the person | Google Play wants in-app flagging for generated text, and the app has no internet permission |
| 2026-12-21 | The bin keeps a list of its files inside itself (.UnicornTrash/.where) | After a reinstall, or with a drive unplugged while the bin was open, deleted files were left on the drive unseen and took room for ever |
| 2026-12-21 | A setup file (.unicorn) carries colours, tags, places and folder looks to another phone | Android backup is off for privacy; people lose their set-up when they change phones, and the Play version needs one reinstall |
| 2026-12-21 | Jobs belong to the app, not to the window (Ops.kt, Jobs) | Swiping the app away silently stopped a copy; now it goes on, the next window shows it, and a quiet notification says how it ended |
| 2026-12-21 | The film is drawn by our own code (docs/film): real app pictures on a 3D phone, own music, no stock and no AI video | The app's words and numbers stay readable and true, everything in it is ours to sell with, and one scene can be redone without the rest |
