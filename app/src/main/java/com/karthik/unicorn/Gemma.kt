package com.karthik.unicorn

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

enum class GemmaStatus { NO_MODEL, IDLE, LOADING, READY, GENERATING, ERROR }

data class GemmaState(val status: GemmaStatus = GemmaStatus.NO_MODEL, val modelPath: String = "", val message: String = "")

/** A failure with a message that is already fit to show to the user. */
class GemmaException(msg: String) : Exception(msg)

/**
 * On-device Gemma through LiteRT-LM. One Engine, loaded lazily on a background thread.
 * Nothing here touches the network: the model is a local file the user picked.
 */
object Gemma {
    const val MODEL_FILE = "gemma-4-E2B-it.litertlm"
    const val MODEL_SIZE = "2.58 GB"
    const val MODEL_REPO = "litert-community/gemma-4-E2B-it-litert-lm"
    const val BIG_MODEL_FILE = "gemma-4-E4B-it.litertlm"
    const val BIG_MODEL_SIZE = "3.65 GB"
    const val NO_VISION = "This model can't look at images. Ask about the file name, or use a model with image support."

    /** Callers pass at most this many characters of document text. */
    const val MAX_DOC_CHARS = 6000
    private const val MAX_TOKENS = 4096
    private const val MAX_TURNS = 6
    private const val PROMPT_BUDGET = 10000

    private const val SYSTEM_PROMPT =
        "You are Gemma, a helpful assistant inside a file manager app called Unicorn Explorer. " +
            "You run fully on the user's phone and have no internet access. " +
            "Answer clearly and briefly in plain text. Do not use markdown tables."

    private val _state = MutableStateFlow(GemmaState())
    val state: StateFlow<GemmaState> = _state.asStateFlow()

    private val loadLock = Mutex()
    private val runLock = Mutex()
    private val engineGuard = Any()

    @Volatile private var engine: Engine? = null
    @Volatile private var enginePath = ""
    @Volatile private var engineWantsGpu = false
    @Volatile private var active: Conversation? = null

    /** True when the loaded engine accepts images. */
    @Volatile var visionReady = false
        private set

    /** "GPU" or "CPU" for the loaded engine, "" when nothing is loaded. */
    @Volatile var backendInUse = ""
        private set

    /** The LiteRT-LM native libraries exist only for these ABIs. */
    fun abiSupported(): Boolean = try {
        Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "x86_64" }
    } catch (t: Throwable) {
        false
    }

    /** Total RAM of the phone in bytes, 0 when unknown. */
    fun deviceRamBytes(ctx: Context): Long = try {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        mi.totalMem
    } catch (t: Throwable) {
        0L
    }

    fun init(ctx: Context) {
        if (engine != null) return
        val s = _state.value.status
        if (s == GemmaStatus.LOADING || s == GemmaStatus.GENERATING) return
        val p = Store.settings.aiModelPath
        _state.value = idleState(p)
    }

    fun isModelFile(name: String): Boolean = name.lowercase(Locale.ROOT).endsWith(".litertlm")

    /** Main thread. Remembers the model path and unloads any loaded engine. */
    fun setModel(ctx: Context, path: String) {
        Store.update { it.copy(aiModelPath = path) }
        unload()
        _state.value = idleState(path)
    }

    /** Frees the native engine. Any thread. A running reply is stopped first. */
    fun unload() {
        val conv = active
        active = null
        if (conv != null) {
            try { conv.cancelProcess() } catch (t: Throwable) { }
            try { conv.close() } catch (t: Throwable) { }
        }
        synchronized(engineGuard) {
            val e = engine
            engine = null
            enginePath = ""
            visionReady = false
            backendInUse = ""
            if (e != null) {
                try { e.close() } catch (t: Throwable) { }
            }
        }
        _state.value = idleState(Store.settings.aiModelPath)
    }

    private fun idleState(path: String): GemmaState = when {
        path.isEmpty() -> GemmaState(GemmaStatus.NO_MODEL, "", "")
        !fileOk(path) -> GemmaState(GemmaStatus.NO_MODEL, path, "The model file was not found: $path")
        else -> GemmaState(GemmaStatus.IDLE, path, "")
    }

    private fun fileOk(path: String): Boolean = try {
        File(path).isFile
    } catch (t: Throwable) {
        false
    }

    /** Loads the model now (if needed). Returns true when it is ready. */
    suspend fun preload(ctx: Context): Boolean = try {
        ensureLoaded(ctx.applicationContext)
        true
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        false
    }

    private suspend fun ensureLoaded(ctx: Context): Engine = withContext(Dispatchers.IO) {
        loadLock.withLock {
            val path = Store.settings.aiModelPath
            val wantGpu = Store.settings.aiUseGpu
            val current = engine
            if (current != null && enginePath == path && engineWantsGpu == wantGpu) return@withLock current
            if (current != null) unload()
            if (!abiSupported()) {
                fail("This phone's processor is not supported by the on-device AI engine.")
            }
            if (path.isEmpty()) {
                _state.value = GemmaState(GemmaStatus.NO_MODEL, "", "")
                throw GemmaException("Choose a model file first.")
            }
            val f = File(path)
            if (!f.isFile) {
                _state.value = GemmaState(GemmaStatus.NO_MODEL, path, "The model file was not found: $path")
                throw GemmaException("The model file was not found.")
            }
            if (!f.canRead()) fail("Can't read the model file. Allow file access, or move the file to Download.")
            _state.value = GemmaState(GemmaStatus.LOADING, path, "Loading Gemma...")
            val cache = try { ctx.cacheDir.absolutePath } catch (t: Throwable) { null }
            val tries = ArrayList<Pair<Boolean, Boolean>>() // (gpu, vision)
            if (wantGpu) { tries.add(true to true); tries.add(true to false) }
            tries.add(false to true)
            tries.add(false to false)
            var last: Throwable? = null
            for ((gpu, vision) in tries) {
                try {
                    val cfg = EngineConfig(
                        modelPath = path,
                        backend = if (gpu) Backend.GPU() else Backend.CPU(),
                        visionBackend = if (vision) Backend.GPU() else null,
                        audioBackend = null,
                        maxNumTokens = MAX_TOKENS,
                        cacheDir = cache,
                    )
                    val e = Engine(cfg)
                    e.initialize()
                    synchronized(engineGuard) {
                        engine = e
                        enginePath = path
                        engineWantsGpu = wantGpu
                        visionReady = vision
                        backendInUse = if (gpu) "GPU" else "CPU"
                    }
                    val note = if (wantGpu && !gpu) "GPU did not work on this phone, running on CPU." else "Running on ${backendInUse}."
                    _state.value = GemmaState(GemmaStatus.READY, path, note)
                    return@withLock e
                } catch (c: CancellationException) {
                    _state.value = idleState(path)
                    throw c
                } catch (t: Throwable) {
                    last = t
                    if (t is UnsatisfiedLinkError || t is NoClassDefFoundError || t is OutOfMemoryError) break
                }
            }
            fail(describeLoad(last))
        }
    }

    private fun fail(msg: String): Nothing {
        _state.value = GemmaState(GemmaStatus.ERROR, Store.settings.aiModelPath, msg)
        throw GemmaException(msg)
    }

    private fun describeLoad(t: Throwable?): String {
        val m = t?.message ?: ""
        return when {
            t is UnsatisfiedLinkError || t is NoClassDefFoundError -> "The on-device AI engine could not start on this phone."
            t is OutOfMemoryError || m.contains("memory", true) ->
                "Not enough memory to load the model. Close other apps, or use the smaller E2B model."
            m.isNotBlank() -> "Could not load the model. It may be damaged or not a LiteRT-LM model. (" + m.take(140) + ")"
            else -> "Could not load the model. It may be damaged or not a LiteRT-LM model."
        }
    }

    /** A short message for any error from chat() or ask(). */
    fun describe(t: Throwable): String {
        val m = t.message ?: ""
        return when {
            t is GemmaException -> m
            t is UnsatisfiedLinkError || t is NoClassDefFoundError -> "The on-device AI engine could not start on this phone."
            t is OutOfMemoryError -> "Not enough memory. Close other apps and try again."
            m.contains("image", true) || m.contains("vision", true) -> NO_VISION
            m.contains("token", true) && (m.contains("max", true) || m.contains("exceed", true) || m.contains("limit", true)) ->
                "That was too long for the model. Start a new chat or ask a shorter question."
            m.isNotBlank() -> "Gemma ran into a problem: " + m.take(160)
            else -> "Gemma ran into a problem."
        }
    }

    /**
     * Streams a reply. Each emission is the whole reply so far. Cold, runs on a background
     * dispatcher, and stops generation when the collector is cancelled.
     * history: earlier (user, model) turns, oldest first.
     */
    fun chat(ctx: Context, history: List<Pair<String, String>>, userText: String, imagePath: String? = null): Flow<String> = flow {
        val app = ctx.applicationContext
        runLock.withLock {
            val eng = ensureLoaded(app)
            if (imagePath != null && !visionReady) throw GemmaException(NO_VISION)
            val initial = ArrayList<Message>()
            for ((u, m) in trimHistory(history, userText.length)) {
                initial.add(Message.user(u))
                initial.add(Message.model(m))
            }
            val conv = try {
                eng.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(SYSTEM_PROMPT),
                        initialMessages = initial,
                        samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.7),
                    )
                )
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                throw GemmaException(describe(t))
            }
            active = conv
            val path = enginePath
            _state.value = GemmaState(GemmaStatus.GENERATING, path, "Gemma is writing...")
            try {
                val parts = ArrayList<Content>()
                if (imagePath != null) parts.add(Content.ImageFile(imagePath))
                parts.add(Content.Text(userText))
                var acc = ""
                conv.sendMessageAsync(Contents.of(parts)).collect { msg ->
                    val piece = msg.toString()
                    acc = mergeChunk(acc, piece)
                    emit(acc.trimStart())
                }
            } finally {
                if (active === conv) active = null
                try { conv.cancelProcess() } catch (t: Throwable) { }
                try { conv.close() } catch (t: Throwable) { }
                if (engine != null) {
                    _state.value = GemmaState(GemmaStatus.READY, path, "Running on ${backendInUse}.")
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    /** One-shot request; the whole reply or a failure whose message is fit for the user. */
    suspend fun ask(ctx: Context, prompt: String, imagePath: String? = null): Result<String> = try {
        var last = ""
        chat(ctx, emptyList(), prompt, imagePath).collect { last = it }
        val out = last.trim()
        if (out.isEmpty()) Result.failure(GemmaException("Gemma gave an empty answer. Try again."))
        else Result.success(out)
    } catch (c: CancellationException) {
        if (currentCoroutineContext().isActive) Result.failure(GemmaException("Stopped."))
        else throw c
    } catch (t: Throwable) {
        Result.failure(GemmaException(describe(t)))
    }

    /** Streamed chunks may be deltas or the whole text so far; handle both. */
    internal fun mergeChunk(acc: String, piece: String): String =
        if (acc.isNotEmpty() && piece.length >= acc.length && piece.startsWith(acc)) piece else acc + piece

    /** Keeps the last few turns, newest first priority, within a character budget. */
    internal fun trimHistory(history: List<Pair<String, String>>, promptChars: Int): List<Pair<String, String>> {
        var budget = (PROMPT_BUDGET - promptChars).coerceAtLeast(1000)
        val out = ArrayList<Pair<String, String>>()
        for (turn in history.takeLast(MAX_TURNS).asReversed()) {
            val u = turn.first.take(1500)
            val m = turn.second.take(1500)
            val cost = u.length + m.length
            if (cost > budget) break
            budget -= cost
            out.add(u to m)
        }
        out.reverse()
        return out
    }
}
