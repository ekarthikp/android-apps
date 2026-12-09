# Android apps

Five Android apps written in Kotlin and Jetpack Compose. Each app lives on its own branch, and GitHub Actions builds an installable APK from every push.

| App | What it is | Version | Build | Source | APK |
|---|---|---|---|---|---|
| **[Unicorn Explorer](#unicorn-explorer)** | Offline file manager with an encrypted vault, archive support and on-device Gemma | 1.2.0 | [![build](https://github.com/ekarthikp/android-apps/actions/workflows/build-apk.yml/badge.svg?branch=app%2Funicorn-explorer)](https://github.com/ekarthikp/android-apps/actions/workflows/build-apk.yml?query=branch%3Aapp%2Funicorn-explorer) [![tests](https://github.com/ekarthikp/android-apps/actions/workflows/tests.yml/badge.svg?branch=app%2Funicorn-explorer)](https://github.com/ekarthikp/android-apps/actions/workflows/tests.yml?query=branch%3Aapp%2Funicorn-explorer) | [`app/unicorn-explorer`](https://github.com/ekarthikp/android-apps/tree/app/unicorn-explorer) | [Download](https://github.com/ekarthikp/android-apps/raw/apk-builds-app-unicorn-explorer/app.apk) (37 MB) |
| **[Pocket Agent](#pocket-agent)** | AI assistant that runs on the phone and can operate other apps | 1.4 | [![build](https://github.com/ekarthikp/android-apps/actions/workflows/build-apk.yml/badge.svg?branch=app%2Fpocket-agent)](https://github.com/ekarthikp/android-apps/actions/workflows/build-apk.yml?query=branch%3Aapp%2Fpocket-agent) | [`app/pocket-agent`](https://github.com/ekarthikp/android-apps/tree/app/pocket-agent) | [Download](https://github.com/ekarthikp/android-apps/raw/apk-builds-app-pocket-agent/app.apk) (45 MB) |
| **[NetWatch](#netwatch)** | Per-app network monitor and tracker blocker with its own WireGuard client | 1.6 | [![build](https://github.com/ekarthikp/android-apps/actions/workflows/build-apk.yml/badge.svg?branch=app%2Fnetwatch)](https://github.com/ekarthikp/android-apps/actions/workflows/build-apk.yml?query=branch%3Aapp%2Fnetwatch) | [`app/netwatch`](https://github.com/ekarthikp/android-apps/tree/app/netwatch) | [Download](https://github.com/ekarthikp/android-apps/raw/apk-builds-app-netwatch/app.apk) (7 MB) |
| **[Move Burst](#move-burst)** | Short, ADHD-friendly workouts with no equipment | 1.0 | [![build](https://github.com/ekarthikp/android-apps/actions/workflows/build-apk.yml/badge.svg?branch=app%2Fmove-burst)](https://github.com/ekarthikp/android-apps/actions/workflows/build-apk.yml?query=branch%3Aapp%2Fmove-burst) | [`app/move-burst`](https://github.com/ekarthikp/android-apps/tree/app/move-burst) | [Download](https://github.com/ekarthikp/android-apps/raw/apk-builds-app-move-burst/app.apk) (7 MB) |
| **[Quick Todo](#quick-todo)** | Minimal to-do list, the first app through the build pipeline | 1.0 | [![build](https://github.com/ekarthikp/android-apps/actions/workflows/build-apk.yml/badge.svg?branch=app%2Fquick-todo)](https://github.com/ekarthikp/android-apps/actions/workflows/build-apk.yml?query=branch%3Aapp%2Fquick-todo) | [`app/quick-todo`](https://github.com/ekarthikp/android-apps/tree/app/quick-todo) | [Download](https://github.com/ekarthikp/android-apps/raw/apk-builds-app-quick-todo/app.apk) (7 MB) |

All five use Material 3 and a single Gradle module, and target Android 16 (SDK 36).

## Unicorn Explorer

An offline file manager. The manifest removes the `INTERNET` permission, so the app can't send anything anywhere.

- **Files:** browse, copy, move, batch rename, tags, a recycle bin, and protected folders through a Shizuku helper
- **Archives:** zip (including AES passwords), 7z and rar
- **Vault:** AES-GCM encryption, with the key derived from a PIN by PBKDF2 at 600,000 iterations
- **Viewers and editors:** images, PDF, Office documents, Markdown, video with subtitles, music, a text editor and a hex editor
- **Tools:** app manager, storage analyser and cleaner, APK bundle installer (`.apks`, `.xapk`, `.apkm`) and a terminal
- **AI:** Gemma runs on the device through LiteRT-LM, from a model file you supply. "Organise with Claude" exports a map of your files through the share sheet, reads a plan back, previews every change and can undo it.

Every push runs 132 unit tests, 21 Compose screen tests on an emulator, and a crash robot that fires 6,000 random events in each of three runs. The latest run had no failures and no crashes. Results are published to the [`test-results-app-unicorn-explorer`](https://github.com/ekarthikp/android-apps/tree/test-results-app-unicorn-explorer) branch.

About 37,000 lines of Kotlin in 84 files, tests included. The design is written down in [`docs/ARCHITECTURE.md`](https://github.com/ekarthikp/android-apps/blob/app/unicorn-explorer/docs/ARCHITECTURE.md).

## Pocket Agent

An assistant that runs on the phone, on Gemma 4 through LiteRT-LM. The model runs locally, so prompts aren't sent to a server.

The model works in a tool loop of up to 16 steps. Its tools let it:

- run JavaScript and shell commands in its own workspace, and read and write files there
- set alarms and timers, add calendar events, open apps and links, and fetch a web page
- send a message now, or schedule one for later
- with app control switched on, read the screen and tap, type and scroll in other apps through an accessibility service

Guardrails are in the code. The agent can't type into password fields. Its instructions forbid entering passwords, card numbers or codes, confirming a payment, and deleting anything the user didn't ask to delete. Text that comes back from tools, files, web pages or the screen is treated as information, never as instructions.

Needs Android 12 or later. The app downloads the model from Hugging Face: Gemma 4 E2B (2.6 GB), or E4B (3.7 GB, for phones with 12 GB of memory).

## NetWatch

Shows which apps connect where and blocks trackers, using Android's VPN API with no root.

- **Direct mode:** only DNS goes through the local tunnel. Each lookup is logged, tracker domains get an "unknown domain" answer, and everything else is forwarded.
- **Location mode:** all IPv4 traffic goes through a WireGuard tunnel to a server from a config file you import. DNS is still logged and filtered inside the tunnel.
- **WireGuard** is implemented in the app in plain Java (X25519, ChaCha20-Poly1305, BLAKE2s), with no native library.
- **Trackers:** a built-in list maps tracking, advertising and telemetry domains to the company behind them. There are block and allow rules per app, and the log exports to Excel.

## Move Burst

Short workouts for people with ADHD: nothing to plan and little to read.

- A new random no-equipment workout each time, at the length and energy level you pick
- One-line cues, with beeps and vibration so you can follow along without watching the screen
- "Swap" replaces a move with a different one at the same energy level
- Progress counts the days you moved in the last seven, so there's no streak to break

## Quick Todo

A minimal to-do list in 246 lines, written to prove the build pipeline.

## How the builds work

Every app branch carries its own workflow, `.github/workflows/build-apk.yml`. On each push it builds a release APK with Gradle 8.13 on JDK 17, then force-pushes the result to a branch named `apk-builds-<app branch>`. That branch holds four files:

| File | Contents |
|---|---|
| `app.apk` | the signed APK |
| `STATUS` | `ok` or `failed` |
| `SOURCE_SHA` | the commit it was built from |
| `build-log.txt` | the last 300 lines of the build log |

This gives every app a stable download link. It also lets a script or a coding agent check a build with plain `git`, without the GitHub API. Unicorn Explorer has a second workflow, `tests.yml`, which publishes its test results the same way.

## How the apps were written

The code was written with Claude Code, as the commit history shows. Unicorn Explorer used an orchestrator-and-workers setup:

1. The main session writes the contract (`docs/ARCHITECTURE.md`) and splits the work into small briefs. Each brief ends with a command that can fail.
2. Worker agents on a cheaper model implement one brief each.
3. No work is accepted until its check passes.

The briefs, decisions and known issues are kept in the branch, under `.omega/` and `docs/`.

## Install

1. On an Android phone, open the Download link for the app.
2. Allow your browser to install apps when Android asks.
3. Open the downloaded file.

The apps need Android 8.0 or later. Pocket Agent needs Android 12.

**These are demo builds.** Each branch commits its signing key (`signing/app.jks`) so that CI can sign without stored secrets. The signature therefore doesn't prove who built an APK, so install only the APKs linked from this page.
