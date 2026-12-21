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

### CI emulator robot
- **Seen:** 2026-12-03
- **What happens:** Monkey at 25 ms on the software-rendered CI emulator wedges system_server/systemui and produces ANRs that are not the app's (main thread idle)
- **Fix or workaround:** tools/robot/run_on_emulator.sh classifies ANRs by the app's main-thread stack, recovers system UI and retries; throttle 60 ms

### Screen tests
- **Seen:** 2026-12-03
- **What happens:** Section titles render uppercase (SectionTitle uses text.uppercase()); tests must match the rendered text
- **Fix or workaround:** match 'LIBRARY', or match case-insensitively

### Screen tests: toast after withContext(IO) threw
- **Seen:** 2026-12-03
- **What happens:** Compose UI tests resume coroutines on the background thread; toast() there threw and stopped the screen's coroutines (vault spinner forever, editor stuck on Edited)
- **Fix or workaround:** toast() posts to the main thread when called off it

### Undo of delete looked broken in Library views
- **Seen:** 2026-12-05
- **What happens:** Library views list from MediaStore; a file moved back out of the .nomedia recycle bin was not re-indexed, so Undo seemed to do nothing
- **Fix or workaround:** Trash.moveToTrash/restore call MediaSync.scan

### Compose test clock
- **Seen:** 2026-12-21
- **What happens:** delays and animations never finish while a test only sleeps, so notices stay and the job bar never shows
- **Fix or workaround:** advance rule.mainClock while waiting (ShotsTour.rest)

### Line heights in em and sp mixed
- **Seen:** 2026-12-21
- **What happens:** a text field label crashes with 'Cannot perform operation for Em and Sp' when it animates
- **Fix or workaround:** give every Typography style its line height in em (own() in Theme.kt)

### Missing imports of Modifier helpers
- **Seen:** 2026-12-21
- **What happens:** tools/check.py cannot see that width or size is not imported
- **Fix or workaround:** run python3 tools/imports_check.py too

### The CI emulator died in most runs, about 90 seconds in, always as the keyboard first slid up
- **Seen:** 2026-12-21
- **What happens:** Android emulator 37.3.10 with -gpu swiftshader_indirect crashes on the host (7 of 11 runs). Network, memory and the app were ruled out by a probe with 14 emulators
- **Fix or workaround:** Both workflows use -gpu swangle_indirect; the second try uses the old renderer with no on-screen keyboard (KEYS=hard)

### The repository is public, so signing/app.jks and its password are public too
- **Seen:** 2026-12-21
- **What happens:** Anyone could sign an update for the installed app, and take the paid app from the build branch for free
- **Fix or workaround:** Play release: let Google create the app signing key, never upload app.jks as signing key; make the repository private (docs/play-store/steps.md)

### More on the emulator crash: it takes the app's blur and a keyboard together
- **Seen:** 2026-12-21
- **What happens:** With swiftshader_indirect: frosted glass on, 15 of 19 runs died as the keyboard came up; glass off, 0 of 4; stock apps' keyboards, 0 of 4; glass on without an on-screen keyboard, 0 of 4. With swangle_indirect and glass on, 0 of 3
- **Fix or workaround:** Test on swangle_indirect. The old software renderer is at fault, not a phone's; the glass now rests while a keyboard is up anyway

### Only the first window of a process heard about drives being plugged in
- **Seen:** 2026-12-21
- **What happens:** Drives.watch kept the first listener for ever; after closing and reopening the app nothing was detected. DriveScreenTest failed in the full run and passed alone
- **Fix or workaround:** Drives keeps a list of listeners; a window takes itself off in onCleared. A singleton must never keep the first screen's callback

### Tick box in a note stayed empty after a tap
- **Seen:** 2026-12-21
- **What happens:** With animations on, the line was struck through but the box looked unticked until the page was redrawn. Every CI phone ran with animations off, so no test saw it; the film shoot did.
- **Fix or workaround:** TextCodeView.pop puts the span back with setSpan on every step (an editable TextView replays a recorded block of text; invalidate() alone does not redraw it). Test: tickedBox_isFilled_withAnimationsOn. The robot now runs with animations on.

### Pages kept drawing with nobody there
- **Seen:** 2026-12-21
- **What happens:** HornProgress ran its endless pulse even at a fixed value, so Swipe to tidy and a finished Tidy up scan redrew the screen for ever.
- **Fix or workaround:** The pulse runs only while something is running (live, or fraction below 0). RestTest counts the frames of 16 pages with animations on: none at rest, four in two seconds for a blinking cursor.

### The robot freezes the emulator once animations are on
- **Seen:** 2026-12-21
- **What happens:** The main thread waits inside Android (RenderProxy) for the drawing thread, and that one for the display. 10 of 12 runs at full size, 1 of 6 at a quarter of the pixels; Google's Contacts under the same robot froze the system's own window once in 6.
- **Fix or workaround:** The robot runs with animations on and a quarter of the pixels; a wait for the display counts as an emulator problem and the run is repeated. A run that ends is still needed for a pass.

### Is a robot freeze ours or the emulator's: the control that settles it
- **Seen:** 2026-12-21
- **What happens:** A bare text field that sits still never froze (0 of 9 runs), which made our freezes look like our fault. A bare text field with a spinner, so an app that draws all the time, froze in 12 of 12. Unicorn: 5 of 9.
- **Fix or workaround:** It is the emulator: whatever is drawing when its display stalls gets stuck. Compare with a control that draws as much as the app does, never with one that is idle. The test rig is the branch probe-emulator (BareActivity, probe/run.sh).
