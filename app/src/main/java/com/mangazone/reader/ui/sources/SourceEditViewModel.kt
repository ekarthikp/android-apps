package com.mangazone.reader.ui.sources

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.mangazone.reader.MangaZoneApp
import com.mangazone.reader.data.connector.Connectors
import com.mangazone.reader.data.model.HtmlSpec
import com.mangazone.reader.data.model.JsonSpec
import com.mangazone.reader.data.model.MODE_HTML
import com.mangazone.reader.data.model.MODE_JSON
import com.mangazone.reader.data.model.MODE_RSS
import com.mangazone.reader.data.model.ORIGIN_LOCAL
import com.mangazone.reader.data.model.RssSpec
import com.mangazone.reader.data.model.SourceConfig
import com.mangazone.reader.data.model.effectiveReferer
import com.mangazone.reader.data.model.normalized
import com.mangazone.reader.data.model.validationError
import com.mangazone.reader.data.net.friendlyMessage
import com.mangazone.reader.data.repo.toConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TestStep(val label: String, val ok: Boolean, val detail: String)

data class TestState(
    val running: Boolean = false,
    val steps: List<TestStep> = emptyList(),
    val sampleCover: String? = null,
    val referer: String? = null,
)

class SourceEditViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val c = (app as MangaZoneApp).container
    val existingId: String? = handle.get<String>("id")?.takeIf { it.isNotBlank() }

    private val _draft = MutableStateFlow(SourceConfig(mode = MODE_HTML, html = HtmlSpec()))
    val draft: StateFlow<SourceConfig> = _draft.asStateFlow()

    private val _origin = MutableStateFlow(ORIGIN_LOCAL)
    val origin: StateFlow<String> = _origin.asStateFlow()

    private val _loaded = MutableStateFlow(existingId == null)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val _test = MutableStateFlow(TestState())
    val test: StateFlow<TestState> = _test.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 2)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var testJob: Job? = null

    init {
        if (existingId != null) {
            viewModelScope.launch {
                c.sources.entity(existingId)?.let { e ->
                    _draft.value = e.toConfig()
                    _origin.value = e.origin
                }
                _loaded.value = true
            }
        }
    }

    fun update(transform: (SourceConfig) -> SourceConfig) {
        _draft.update(transform)
    }

    fun updateHtml(transform: (HtmlSpec) -> HtmlSpec) {
        _draft.update { it.copy(html = transform(it.html ?: HtmlSpec())) }
    }

    fun updateJson(transform: (JsonSpec) -> JsonSpec) {
        _draft.update { it.copy(json = transform(it.json ?: JsonSpec())) }
    }

    fun updateRss(transform: (RssSpec) -> RssSpec) {
        _draft.update { it.copy(rss = transform(it.rss ?: RssSpec())) }
    }

    fun setMode(mode: String) {
        _draft.update { d ->
            d.copy(
                mode = mode,
                html = d.html ?: if (mode == MODE_HTML) HtmlSpec() else null,
                json = d.json ?: if (mode == MODE_JSON) JsonSpec() else null,
                rss = d.rss ?: if (mode == MODE_RSS) RssSpec() else null,
            )
        }
    }

    fun save(onSaved: () -> Unit) {
        val cfg = _draft.value.normalized()
        val problem = cfg.validationError()
        if (problem != null) {
            _messages.tryEmit(problem)
            return
        }
        viewModelScope.launch {
            try {
                c.sources.save(cfg, existingId)
                onSaved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.emit("Couldn't save: ${e.friendlyMessage()}")
            }
        }
    }

    /** Runs the whole pipeline once: listing, details of the first title, pages of its first chapter. */
    fun runTest() {
        testJob?.cancel()
        val cfg = _draft.value.normalized()
        val problem = cfg.validationError()
        if (problem != null) {
            _test.value = TestState(steps = listOf(TestStep("Setup", false, problem)))
            return
        }
        testJob = viewModelScope.launch {
            _test.value = TestState(running = true, referer = cfg.effectiveReferer())
            val connector = Connectors.create(cfg, c.http)
            var step = "Listing"
            try {
                val page = connector.latest(1)
                if (page.items.isEmpty()) {
                    addStep(step, false, "0 titles found. Check the list item selector or list path.")
                    return@launch
                }
                val first = page.items.first()
                addStep(step, true, "${page.items.size} titles, e.g. “${first.title}”", first.coverUrl)

                step = "Details"
                val details = connector.details(first.key)
                if (details.chapters.isEmpty()) {
                    addStep(step, false, "Opened “${details.title ?: first.title}” but found 0 chapters. Check the chapter selectors or path.")
                    return@launch
                }
                addStep(step, true, "“${details.title ?: first.title}” with ${details.chapters.size} chapters")

                step = "Pages"
                val chapter = details.chapters.first()
                val pages = chapter.pages ?: connector.pages(first.key, chapter.key)
                addStep(step, true, "${pages.size} page images in “${chapter.title}”")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addStep(step, false, e.friendlyMessage())
            } finally {
                _test.update { it.copy(running = false) }
            }
        }
    }

    private fun addStep(label: String, ok: Boolean, detail: String, cover: String? = null) {
        _test.update { it.copy(steps = it.steps + TestStep(label, ok, detail), sampleCover = cover ?: it.sampleCover) }
    }
}
