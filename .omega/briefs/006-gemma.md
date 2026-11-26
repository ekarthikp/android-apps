# Brief 006: gemma
Status: accepted
Created: 2026-11-26

## Goal
Gemma.kt and AiScreen.kt exist and implement contract section H (on-device Gemma through LiteRT-LM)

## Read
- docs/ARCHITECTURE.md
- app/src/main/java/com/karthik/unicorn/Model.kt
- app/src/main/java/com/karthik/unicorn/Prefs.kt
- app/src/main/java/com/karthik/unicorn/UiKit.kt
- app/src/main/java/com/karthik/unicorn/Theme.kt
- app/src/main/java/com/karthik/unicorn/Icons.kt
- app/src/main/java/com/karthik/unicorn/Intents.kt

## Done when
- run: python3 tools/check.py Gemma.kt AiScreen.kt --has 'Gemma.kt::object Gemma' --has 'AiScreen.kt::fun AiScreen('

## Notes
You own Gemma.kt and AiScreen.kt (create them in app/src/main/java/com/karthik/unicorn/). Implement section "H. Gemma" of docs/ARCHITECTURE.md with exactly those signatures. The user asked for Gemma AI in this file manager. It runs fully on the phone from a model file the user downloads once; the app has no internet permission and must never try to download anything.

Start by reading the official API, because this library is new and names matter: https://developers.google.com/edge/litert-lm/android and https://developers.google.com/edge/litert-lm/api_overview , and the Kotlin sources/samples in https://github.com/google-ai-edge/LiteRT-LM (search for them). What is already known:
- Dependency (already in Gradle): com.google.ai.edge.litertlm:litertlm-android:0.18.0. Package com.google.ai.edge.litertlm: Engine, EngineConfig(modelPath, backend, visionBackend, audioBackend, cacheDir), Backend.CPU() / Backend.GPU(), engine.initialize() (blocking, up to about 10 s), engine.createConversation(ConversationConfig(systemInstruction = Contents.of("..."), samplerConfig = SamplerConfig(topK, topP, temperature))), conversation.sendMessage(...) and conversation.sendMessageAsync(...): Flow<Message>, Message / Contents.of(Content.Text("..."), Content.ImageFile(path)), close() on both. Confirm each of these against the docs, including argument types (one article says SamplerConfig takes Double) and whether streamed messages are deltas or the whole text so far; make your code correct either way (if a new chunk starts with everything received so far treat it as cumulative, else append). Read text with message.toString() unless the docs give a better accessor.
- Native libraries exist only for arm64-v8a and x86_64: check Build.SUPPORTED_ABIS before touching the Engine, and catch Throwable (UnsatisfiedLinkError is an Error) around every library call.
- Model file: gemma-4-E2B-it.litertlm (2.58 GB) from the Hugging Face repo litert-community/gemma-4-E2B-it-litert-lm; the larger gemma-4-E4B-it (3.65 GB) also works on phones with 12 GB RAM.

Gemma.kt
- Holds one Engine. Load lazily on first use on a background dispatcher under a Mutex; state goes NO_MODEL / IDLE / LOADING / READY / GENERATING / ERROR with a human message. Use GPU only when Store.settings.aiUseGpu, and fall back to CPU when GPU initialisation throws. Pass cacheDir = ctx.cacheDir path. Engine and file paths are plain strings.
- Add: `fun chat(ctx: Context, history: List<Pair<String, String>>, userText: String, imagePath: String? = null): Flow<String>` emitting the whole reply so far each time (cold flow, flowOn a background dispatcher, cancellable: closing the conversation on cancel), and `suspend fun ask(ctx: Context, prompt: String, imagePath: String? = null): Result<String>` for one-shot tasks. Keep prompts within the context window: callers pass at most about 6000 characters of document text; trim history to the last few turns.
- unload() closes the engine and frees memory; setModel() unloads first.

AiScreen (filePath, onBack, onRenamed)
- No model yet: a friendly setup card. Explain in plain words: Gemma runs on this phone, nothing is uploaded, the app cannot even go online; so the model is a one-time download you do in your browser: file gemma-4-E2B-it.litertlm (2.58 GB) from Hugging Face, litert-community/gemma-4-E2B-it-litert-lm; needs about 6 GB RAM. Then a "Find model files" button that looks for *.litertlm in Download and the top levels of primary storage (Fs.search from Fs.primaryRoot() is fine, off the main thread) and lists them with size and a "Use this" button (Gemma.setModel). Unsupported phone (ABI) gets a clear message instead.
- Model chosen: a chat screen. Messages list (user right, Gemma left, streaming text as it arrives), input field with send, a stop button while generating, "New chat", and an overflow with: CPU/GPU switch (Store.update aiUseGpu, reload), Unload model, Change model. First load shows "Loading Gemma..." with a spinner.
- File mode (filePath != null): a header card with the file (FileIconBox/FileThumb, name, size) and quick actions as chips: Summarise, Key points, Suggest a name, Explain this, plus free questions in the input. For documents use FileText.extract(path, 6000) (another worker's module, signature in ARCHITECTURE.md section F) off the main thread; for images pass imagePath (if the model rejects images say so plainly). "Suggest a name" asks for one short descriptive file name without extension, shows it with the original extension and a Rename button that calls Fs.rename(...) off the main thread and then onRenamed(old, new).
- Everything the model returns is shown as plain text (selectable). Errors become a short message with a retry.

## When finished
Run `python3 .claude/omega/check.py 006 --by worker` and report its last line plus the files you changed.
