package com.ekarthikp.pocketagent

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ToolCall
import com.google.ai.edge.litertlm.ToolProvider
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** What the model produced in one turn: some text, some tool calls, or both. */
class TurnResult(val text: String, val toolCalls: List<ToolCall>)

/**
 * Thin wrapper around the LiteRT-LM engine. One engine (the loaded model) and one conversation
 * at a time. Every method here blocks or suspends, so call them off the main thread.
 */
class LlmEngine {
    private var engine: Engine? = null
    private var conversation: Conversation? = null

    var backendName: String = ""
        private set

    /** Size of the model's working memory in tokens, as far as we know it. */
    var maxTokens: Int = ASSUMED_DEFAULT_TOKENS
        private set

    val isLoaded: Boolean get() = engine != null
    val hasConversation: Boolean get() = conversation != null

    /**
     * Loads the model. Tries the graphics chip first when asked, then falls back to the
     * processor, and at each step first with a large working memory and then with the model's
     * own default.
     */
    fun load(modelPath: String, useGpu: Boolean, cacheDir: String) {
        close()
        val attempts = ArrayList<Pair<Boolean, Int?>>()
        if (useGpu) {
            attempts.add(Pair(true, LARGE_TOKENS))
            attempts.add(Pair(true, null))
        }
        attempts.add(Pair(false, LARGE_TOKENS))
        attempts.add(Pair(false, null))

        var lastError: Throwable? = null
        for ((gpu, tokens) in attempts) {
            var candidate: Engine? = null
            try {
                val backend: Backend = if (gpu) Backend.GPU() else Backend.CPU()
                candidate = Engine(
                    EngineConfig(
                        modelPath = modelPath,
                        backend = backend,
                        maxNumTokens = tokens,
                        cacheDir = cacheDir,
                    )
                )
                candidate.initialize()
                engine = candidate
                backendName = if (gpu) "GPU" else "CPU"
                maxTokens = tokens ?: ASSUMED_DEFAULT_TOKENS
                return
            } catch (t: Throwable) {
                lastError = t
                try {
                    if (candidate != null && candidate.isInitialized()) candidate.close()
                } catch (_: Throwable) {
                }
            }
        }
        throw lastError ?: IllegalStateException("The model could not be loaded")
    }

    /** Whether the current conversation was made with strict tool-call checking. */
    private var constrained = false

    /**
     * Starts a fresh conversation, optionally seeded with earlier turns. With [strictToolCalls]
     * the engine only lets the model write tool calls that match the tool descriptions.
     */
    @OptIn(ExperimentalApi::class)
    fun newConversation(
        systemPrompt: String,
        history: List<Message>,
        tools: List<ToolProvider>,
        strictToolCalls: Boolean,
    ) {
        val current = engine ?: throw IllegalStateException("No model is loaded")
        closeConversation()
        val config = ConversationConfig(
            systemInstruction = Contents.of(systemPrompt),
            initialMessages = history,
            tools = tools,
            samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.3),
            automaticToolCalling = false,
        )
        if (strictToolCalls) {
            try {
                ExperimentalFlags.enableConversationConstrainedDecoding = true
                conversation = current.createConversation(config)
                constrained = true
                return
            } catch (_: Throwable) {
                // Fall through and make a normal conversation.
            } finally {
                ExperimentalFlags.enableConversationConstrainedDecoding = false
            }
        }
        conversation = current.createConversation(config)
        constrained = false
    }

    /** Marks the start of a reply, so a crash during the first strict reply can be noticed. */
    fun beforeSend(context: android.content.Context) {
        if (constrained && Prefs.constrainedState(context) == Prefs.CONSTRAINED_UNTESTED) {
            Prefs.setConstrainedState(context, Prefs.CONSTRAINED_TRYING)
        }
    }

    fun afterSend(context: android.content.Context) {
        if (constrained && Prefs.constrainedState(context) == Prefs.CONSTRAINED_TRYING) {
            Prefs.setConstrainedState(context, Prefs.CONSTRAINED_WORKS)
        }
    }

    /** The user stopped the reply, which says nothing about whether strict checking works. */
    fun sendCancelled(context: android.content.Context) {
        if (constrained && Prefs.constrainedState(context) == Prefs.CONSTRAINED_TRYING) {
            Prefs.setConstrainedState(context, Prefs.CONSTRAINED_UNTESTED)
        }
    }

    /** A reply failed for a reason other than a badly written tool call. */
    fun sendFailed(context: android.content.Context) {
        if (constrained && Prefs.constrainedState(context) == Prefs.CONSTRAINED_TRYING) {
            Prefs.setConstrainedState(context, Prefs.CONSTRAINED_OFF)
        }
    }

    /**
     * Sends one message and waits for the model's whole turn. [onPartial] gets the text so far
     * as it streams in. Cancelling the coroutine stops generation.
     */
    suspend fun send(outgoing: Message, onPartial: (String) -> Unit): TurnResult {
        val conv = conversation ?: throw IllegalStateException("No conversation")
        return suspendCancellableCoroutine { cont ->
            val text = StringBuilder()
            val calls = ArrayList<ToolCall>()
            cont.invokeOnCancellation {
                try {
                    conv.cancelProcess()
                } catch (_: Throwable) {
                }
            }
            try {
                conv.sendMessageAsync(
                    outgoing,
                    object : MessageCallback {
                        override fun onMessage(message: Message) {
                            if (message.toolCalls.isNotEmpty()) calls.addAll(message.toolCalls)
                            val chunk = message.toString()
                            if (chunk.isNotEmpty()) {
                                text.append(chunk)
                                if (cont.isActive) onPartial(text.toString())
                            }
                        }

                        override fun onDone() {
                            if (cont.isActive) cont.resume(TurnResult(text.toString(), calls))
                        }

                        override fun onError(throwable: Throwable) {
                            if (cont.isActive) cont.resumeWithException(throwable)
                        }
                    },
                )
            } catch (t: Throwable) {
                if (cont.isActive) cont.resumeWithException(t)
            }
        }
    }

    /** Tokens used so far in the conversation, or -1 if the engine cannot say. */
    fun tokenCount(): Int {
        val conv = conversation ?: return -1
        return try {
            conv.getTokenCount()
        } catch (_: Throwable) {
            -1
        }
    }

    fun closeConversation() {
        val conv = conversation
        conversation = null
        if (conv != null) {
            try {
                conv.close()
            } catch (_: Throwable) {
            }
        }
    }

    fun close() {
        closeConversation()
        val current = engine
        engine = null
        backendName = ""
        if (current != null) {
            try {
                current.close()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        const val LARGE_TOKENS = 8192
        const val ASSUMED_DEFAULT_TOKENS = 4096

        fun toolResponse(name: String, result: String): Content =
            Content.ToolResponse(name, mapOf("result" to result))

        fun toolMessage(responses: List<Content>): Message = Message.tool(Contents.of(responses))
    }
}
