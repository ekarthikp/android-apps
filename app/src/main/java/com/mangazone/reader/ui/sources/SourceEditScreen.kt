@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.mangazone.reader.ui.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mangazone.reader.data.model.HtmlSpec
import com.mangazone.reader.data.model.JsonSpec
import com.mangazone.reader.data.model.MODE_HTML
import com.mangazone.reader.data.model.MODE_JSON
import com.mangazone.reader.data.model.MODE_RSS
import com.mangazone.reader.data.model.ORIGIN_BACKEND
import com.mangazone.reader.data.model.RssSpec
import com.mangazone.reader.ui.components.CoverImage
import com.mangazone.reader.ui.components.SectionTitle
import com.mangazone.reader.ui.theme.MZ

@Composable
fun SourceEditScreen(
    onDone: () -> Unit,
    vm: SourceEditViewModel = viewModel(),
) {
    val draft by vm.draft.collectAsStateWithLifecycle()
    val origin by vm.origin.collectAsStateWithLifecycle()
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val test by vm.test.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showHeaders by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(it) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(if (vm.existingId == null) "Add source" else "Edit source") },
                navigationIcon = {
                    IconButton(onClick = onDone) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { vm.save(onDone) }, enabled = loaded) { Text("Save") }
                },
            )
        },
    ) { padding ->
        if (!loaded) {
            Box(
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (origin == ORIGIN_BACKEND) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text(
                        "This source comes from your backend registry. Saving keeps your edits as a local copy that later syncs won't overwrite.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            SectionTitle("Basics")
            Field("Name", draft.name, { v -> vm.update { it.copy(name = v) } }, example = "My manga site")
            Field(
                "Base URL",
                draft.baseUrl,
                { v -> vm.update { it.copy(baseUrl = v) } },
                example = "https://example.com",
                keyboardType = KeyboardType.Uri,
                hint = "Used for {base} in templates and as the default Referer",
            )
            Text("Connector", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(MODE_HTML to "HTML selectors", MODE_JSON to "JSON API", MODE_RSS to "RSS feed").forEach { (mode, label) ->
                    FilterChip(
                        selected = draft.mode == mode,
                        onClick = { vm.setMode(mode) },
                        label = { Text(label) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Field(
                    "Language",
                    draft.lang,
                    { v -> vm.update { it.copy(lang = v) } },
                    example = "en",
                    modifier = Modifier.width(120.dp),
                )
                Spacer(Modifier.weight(1f))
                Text("Enabled", style = MaterialTheme.typography.bodyLarge)
                Switch(checked = draft.enabled, onCheckedChange = { v -> vm.update { it.copy(enabled = v) } })
            }

            TextButton(onClick = { showHeaders = !showHeaders }) {
                Text(if (showHeaders) "Hide request headers" else "Request headers (Referer, User-Agent)")
            }
            if (showHeaders) {
                Field(
                    "Referer",
                    draft.referer.orEmpty(),
                    { v -> vm.update { it.copy(referer = v) } },
                    example = "${draft.baseUrl.trimEnd('/')}/",
                    keyboardType = KeyboardType.Uri,
                    hint = "Sent with page and image requests. Blank uses the base URL.",
                )
                Field(
                    "User-Agent",
                    draft.userAgent.orEmpty(),
                    { v -> vm.update { it.copy(userAgent = v) } },
                    hint = "Blank uses a mobile Chrome user agent.",
                )
            }

            when (draft.mode) {
                MODE_JSON -> JsonFields(draft.json ?: JsonSpec()) { t -> vm.updateJson(t) }
                MODE_RSS -> RssFields(draft.rss ?: RssSpec(), draft.baseUrl) { t -> vm.updateRss(t) }
                else -> HtmlFields(draft.html ?: HtmlSpec()) { t -> vm.updateHtml(t) }
            }

            SectionTitle("Test")
            Text(
                "Runs the source end to end: listing, the first title's chapters, and the first chapter's pages.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(onClick = { vm.runTest() }, enabled = !test.running) {
                if (test.running) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(if (test.running) "Testing…" else "Test source")
            }
            if (test.steps.isNotEmpty()) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (test.sampleCover != null) {
                            CoverImage(
                                url = test.sampleCover,
                                referer = test.referer,
                                title = "",
                                modifier = Modifier
                                    .width(64.dp)
                                    .aspectRatio(3f / 4f),
                                corner = 10.dp,
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            test.steps.forEach { s ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(
                                        if (s.ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                        contentDescription = if (s.ok) "Passed" else "Failed",
                                        tint = if (s.ok) MZ.Emerald else MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Column {
                                        Text(s.label, style = MaterialTheme.typography.labelLarge)
                                        Text(
                                            s.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(48.dp))
        }
    }
}

@Composable
private fun HtmlFields(spec: HtmlSpec, update: ((HtmlSpec) -> HtmlSpec) -> Unit) {
    SectionTitle("Listing")
    Help("Selectors are CSS. Add @attribute to read one, e.g. a@href or img@data-src|src; @text reads the text.")
    Field("Latest URL", spec.latestUrl, { v -> update { it.copy(latestUrl = v) } }, example = "{base}/latest?page={page}", mono = true, hint = "Blank uses the base URL. {page} enables paging.")
    Field("Search URL", spec.searchUrl, { v -> update { it.copy(searchUrl = v) } }, example = "{base}/search?q={query}&page={page}", mono = true, hint = "Blank filters the latest list by title.")
    Field("List item", spec.listItem, { v -> update { it.copy(listItem = v) } }, example = "div.manga-card", mono = true, hint = "Required. One match per title.")
    Field("Title", spec.listTitle, { v -> update { it.copy(listTitle = v) } }, example = "h3@text", mono = true)
    Field("Link", spec.listUrl, { v -> update { it.copy(listUrl = v) } }, example = "a@href", mono = true)
    Field("Cover", spec.listCover, { v -> update { it.copy(listCover = v) } }, example = "img@data-src|src", mono = true)

    SectionTitle("Title page")
    Field("Title", spec.detailTitle, { v -> update { it.copy(detailTitle = v) } }, example = "h1", mono = true, hint = "Blank uses og:title.")
    Field("Cover", spec.detailCover, { v -> update { it.copy(detailCover = v) } }, example = ".cover img", mono = true, hint = "Blank uses og:image.")
    Field("Synopsis", spec.detailSynopsis, { v -> update { it.copy(detailSynopsis = v) } }, example = ".summary", mono = true)
    Field("Status", spec.detailStatus, { v -> update { it.copy(detailStatus = v) } }, example = ".status", mono = true)
    Field("Chapter item", spec.chapterItem, { v -> update { it.copy(chapterItem = v) } }, example = "ul.chapters li", mono = true, hint = "Required. One match per chapter.")
    Field("Chapter title", spec.chapterTitle, { v -> update { it.copy(chapterTitle = v) } }, example = "a@text", mono = true)
    Field("Chapter link", spec.chapterUrl, { v -> update { it.copy(chapterUrl = v) } }, example = "a@href", mono = true)
    Field("Chapter date", spec.chapterDate, { v -> update { it.copy(chapterDate = v) } }, example = "span.date", mono = true)
    ToggleRow("Chapters are listed oldest first", spec.chaptersOldestFirst) { v -> update { it.copy(chaptersOldestFirst = v) } }

    SectionTitle("Chapter pages")
    Field("Page image", spec.pageImage, { v -> update { it.copy(pageImage = v) } }, example = ".reader img@data-src|src", mono = true, hint = "Every match is one page, in order.")
    Field(
        "Page regex (optional)",
        spec.pageRegex,
        { v -> update { it.copy(pageRegex = v) } },
        example = "\"(https?:[^\"]+\\.(?:jpg|png|webp))\"",
        mono = true,
        hint = "For pages listed inside a script. Group 1 (or the whole match) is the URL.",
    )
}

@Composable
private fun JsonFields(spec: JsonSpec, update: ((JsonSpec) -> JsonSpec) -> Unit) {
    SectionTitle("Listing")
    Help("Paths are dot separated, like data.items or 0.title. Templates accept {base} {page} {query} {id} {chapterId} {value}, {\$.path} from the response and {@.path} from the item. The defaults match the MangaZone backend's normalized JSON.")
    Field("Latest URL", spec.latestUrl, { v -> update { it.copy(latestUrl = v) } }, mono = true)
    Field("Search URL", spec.searchUrl, { v -> update { it.copy(searchUrl = v) } }, mono = true, hint = "Blank filters the latest list by title.")
    Field("List path", spec.listPath, { v -> update { it.copy(listPath = v) } }, mono = true, hint = "Blank when the response itself is the list.")
    Field("Has-more path", spec.hasMorePath, { v -> update { it.copy(hasMorePath = v) } }, mono = true)
    Field("Item id path", spec.itemId, { v -> update { it.copy(itemId = v) } }, mono = true)
    Field("Item title path", spec.itemTitle, { v -> update { it.copy(itemTitle = v) } }, mono = true)
    Field("Item cover path", spec.itemCover, { v -> update { it.copy(itemCover = v) } }, mono = true)
    Field("Cover template", spec.coverTemplate, { v -> update { it.copy(coverTemplate = v) } }, mono = true, example = "https://cdn.example.com/covers/{id}/{value}")

    SectionTitle("Details and chapters")
    Field("Details URL", spec.detailsUrl, { v -> update { it.copy(detailsUrl = v) } }, mono = true)
    Field("Title path", spec.detailsTitle, { v -> update { it.copy(detailsTitle = v) } }, mono = true)
    Field("Cover path", spec.detailsCover, { v -> update { it.copy(detailsCover = v) } }, mono = true)
    Field("Synopsis path", spec.detailsSynopsis, { v -> update { it.copy(detailsSynopsis = v) } }, mono = true)
    Field("Status path", spec.detailsStatus, { v -> update { it.copy(detailsStatus = v) } }, mono = true)
    Field("Chapters URL", spec.chaptersUrl, { v -> update { it.copy(chaptersUrl = v) } }, mono = true, hint = "Blank reads chapters from the details response.")
    Field("Chapters path", spec.chaptersPath, { v -> update { it.copy(chaptersPath = v) } }, mono = true)
    Field("Chapter id path", spec.chapterId, { v -> update { it.copy(chapterId = v) } }, mono = true)
    Field("Chapter title path", spec.chapterTitle, { v -> update { it.copy(chapterTitle = v) } }, mono = true)
    Field("Chapter number path", spec.chapterNumber, { v -> update { it.copy(chapterNumber = v) } }, mono = true)
    Field("Chapter date path", spec.chapterDate, { v -> update { it.copy(chapterDate = v) } }, mono = true)
    ToggleRow("Chapters are listed oldest first", spec.chaptersOldestFirst) { v -> update { it.copy(chaptersOldestFirst = v) } }

    SectionTitle("Pages")
    Field("Pages URL", spec.pagesUrl, { v -> update { it.copy(pagesUrl = v) } }, mono = true)
    Field("Pages path", spec.pagesPath, { v -> update { it.copy(pagesPath = v) } }, mono = true)
    Field("Page URL path", spec.pageUrl, { v -> update { it.copy(pageUrl = v) } }, mono = true, hint = "Only when each page is an object, e.g. url.")
    Field("Page template", spec.pageTemplate, { v -> update { it.copy(pageTemplate = v) } }, mono = true, example = "{\$.baseUrl}/data/{\$.hash}/{value}")
}

@Composable
private fun RssFields(spec: RssSpec, baseUrl: String, update: ((RssSpec) -> RssSpec) -> Unit) {
    SectionTitle("Feed")
    Help("The feed becomes one series: each item is a chapter and the images inside it are its pages.")
    Field(
        "Feed URL",
        spec.feedUrl,
        { v -> update { it.copy(feedUrl = v) } },
        example = baseUrl.ifBlank { "https://example.com/rss.xml" },
        keyboardType = KeyboardType.Uri,
        hint = "Blank uses the base URL.",
    )
    Field("Cover image URL", spec.coverUrl, { v -> update { it.copy(coverUrl = v) } }, keyboardType = KeyboardType.Uri, hint = "Blank uses the feed image or the first page.")
    Field(
        "Page image selector",
        spec.pageImage,
        { v -> update { it.copy(pageImage = v) } },
        example = "#comic img",
        mono = true,
        hint = "Used only when an item carries no images: the item's web page is read instead.",
    )
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    example: String? = null,
    hint: String? = null,
    mono: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = if (example != null) {
            { Text(example, maxLines = 1) }
        } else {
            null
        },
        supportingText = if (hint != null) {
            { Text(hint) }
        } else {
            null
        },
        singleLine = true,
        textStyle = if (mono) {
            MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
        } else {
            MaterialTheme.typography.bodyLarge
        },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Next),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Help(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
