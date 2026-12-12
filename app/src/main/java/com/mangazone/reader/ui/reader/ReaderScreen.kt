@file:OptIn(ExperimentalFoundationApi::class)

package com.mangazone.reader.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import com.mangazone.reader.R
import com.mangazone.reader.data.db.ChapterEntity
import com.mangazone.reader.data.model.PageRef
import com.mangazone.reader.data.repo.ReaderMode
import com.mangazone.reader.ui.components.findActivity
import com.mangazone.reader.ui.components.rememberImageRequest
import com.mangazone.reader.ui.components.toast
import com.mangazone.reader.ui.theme.MZ
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun ReaderScreen(onBack: () -> Unit, vm: ReaderViewModel = viewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var overlay by rememberSaveable { mutableStateOf(true) }
    val jumps = remember { MutableSharedFlow<Int>(extraBufferCapacity = 4) }

    SystemBarsHidden(hidden = !overlay)
    KeepScreenOn(settings.keepScreenOn)
    VolumeKeyPaging(settings.volumeKeyPaging)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val error = ui.error
        when {
            ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = MZ.Rose)
            error != null -> ReaderMessage(
                title = "Couldn't open this chapter",
                message = error,
                modifier = Modifier.align(Alignment.Center),
                onRetry = { vm.retry(forceRefresh = false) },
                onReload = { vm.retry(forceRefresh = true) },
                onBack = onBack,
            )
            ui.pages.isEmpty() -> ReaderMessage(
                title = "No pages",
                message = "This chapter has no images.",
                modifier = Modifier.align(Alignment.Center),
                onRetry = { vm.retry(forceRefresh = true) },
                onReload = null,
                onBack = onBack,
            )
            else -> key(ui.session) {
                val end: @Composable () -> Unit = {
                    ChapterEnd(
                        chapterTitle = ui.chapter?.title.orEmpty(),
                        next = ui.next,
                        onNext = { vm.goNext() },
                        onBack = onBack,
                    )
                }
                if (ui.mode == ReaderMode.WEBTOON) {
                    WebtoonReader(
                        pages = ui.pages,
                        referer = ui.referer,
                        startPage = ui.startPage,
                        startOffset = ui.startOffset,
                        jumps = jumps,
                        onPosition = vm::onPosition,
                        onEndVisible = { vm.markRead() },
                        onToggleOverlay = { overlay = !overlay },
                        endContent = end,
                    )
                } else {
                    PagedReader(
                        pages = ui.pages,
                        referer = ui.referer,
                        startPage = ui.startPage,
                        rtl = ui.mode == ReaderMode.PAGED_RTL,
                        jumps = jumps,
                        onPosition = vm::onPosition,
                        onEndVisible = { vm.markRead() },
                        onToggleOverlay = { overlay = !overlay },
                        endContent = end,
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = overlay,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.9f), Color.Transparent)))
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        ui.mangaTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        ui.chapter?.title.orEmpty(),
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = {
                    val mode = vm.cycleMode()
                    toast(context, mode.label)
                }) {
                    Icon(
                        painterResource(if (ui.mode == ReaderMode.WEBTOON) R.drawable.ic_webtoon else R.drawable.ic_paged),
                        contentDescription = "Reading mode: ${ui.mode.label}",
                        tint = Color.White,
                    )
                }
                IconButton(onClick = { vm.retry(forceRefresh = true) }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Reload pages", tint = Color.White)
                }
            }
        }

        AnimatedVisibility(
            visible = overlay && !ui.loading && ui.pages.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            BottomControls(
                current = ui.currentPage,
                total = ui.pages.size,
                hasPrev = ui.prev != null,
                hasNext = ui.next != null,
                onJump = { jumps.tryEmit(it) },
                onPrev = { vm.goPrev() },
                onNext = { vm.goNext() },
            )
        }
    }
}

@Composable
private fun BottomControls(
    current: Int,
    total: Int,
    hasPrev: Boolean,
    hasNext: Boolean,
    onJump: (Int) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val iconColors = IconButtonDefaults.iconButtonColors(
        contentColor = Color.White,
        disabledContentColor = Color.White.copy(alpha = 0.3f),
    )
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        if (total > 1) {
            Slider(
                value = dragging ?: current.toFloat(),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { onJump(it.roundToInt()) }
                    dragging = null
                },
                valueRange = 0f..(total - 1).toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = MZ.Rose,
                    activeTrackColor = MZ.Rose,
                    inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                ),
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrev, enabled = hasPrev, colors = iconColors) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous chapter")
            }
            Text(
                "${((dragging?.roundToInt()) ?: current) + 1} / $total",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onNext, enabled = hasNext, colors = iconColors) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next chapter")
            }
        }
    }
}

// ---------------- Webtoon (vertical continuous scroll) ----------------

@Composable
private fun WebtoonReader(
    pages: List<PageRef>,
    referer: String?,
    startPage: Int,
    startOffset: Int,
    jumps: SharedFlow<Int>,
    onPosition: (Int, Int) -> Unit,
    onEndVisible: () -> Unit,
    onToggleOverlay: () -> Unit,
    endContent: @Composable () -> Unit,
) {
    val listState = rememberLazyListState(startPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0)), startOffset)
    val scope = rememberCoroutineScope()
    var viewportHeight by remember { mutableIntStateOf(0) }
    val toggle by rememberUpdatedState(onToggleOverlay)
    val position by rememberUpdatedState(onPosition)
    val endVisible by rememberUpdatedState(onEndVisible)

    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> if (index < pages.size) position(index, offset) }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.index >= pages.size } }
            .distinctUntilChanged()
            .collect { visible -> if (visible) endVisible() }
    }
    LaunchedEffect(jumps) {
        jumps.collect { page -> listState.scrollToItem(page.coerceIn(0, pages.size - 1)) }
    }
    LaunchedEffect(Unit) {
        ReaderKeys.events.collect { dir -> listState.animateScrollBy(dir * viewportHeight * 0.85f) }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportHeight = it.height }
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    val h = size.height.toFloat()
                    when {
                        tap.y < h * 0.25f -> scope.launch { listState.animateScrollBy(-h * 0.85f) }
                        tap.y > h * 0.75f -> scope.launch { listState.animateScrollBy(h * 0.85f) }
                        else -> toggle()
                    }
                }
            },
    ) {
        items(count = pages.size, key = { it }) { index ->
            WebtoonPage(pages[index], referer)
        }
        item(key = "end") {
            Box(Modifier.padding(bottom = 96.dp)) { endContent() }
        }
    }
}

@Composable
private fun WebtoonPage(page: PageRef, referer: String?) {
    var retry by remember { mutableIntStateOf(0) }
    var state by remember(page, retry) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    val model: Any = when (page) {
        is PageRef.Local -> page.file
        is PageRef.Remote -> page.url
    }
    val loaded = state is AsyncImagePainter.State.Success
    Box(
        Modifier
            .fillMaxWidth()
            .then(if (loaded) Modifier else Modifier.height(520.dp)),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = rememberImageRequest(model, referer, retry),
            contentDescription = null,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth(),
            onState = { state = it },
        )
        when (state) {
            is AsyncImagePainter.State.Error -> PageFailed { retry++ }
            is AsyncImagePainter.State.Success -> Unit
            else -> CircularProgressIndicator(color = MZ.Rose.copy(alpha = 0.7f))
        }
    }
}

// ---------------- Paged (horizontal, LTR or RTL) ----------------

@Composable
private fun PagedReader(
    pages: List<PageRef>,
    referer: String?,
    startPage: Int,
    rtl: Boolean,
    jumps: SharedFlow<Int>,
    onPosition: (Int, Int) -> Unit,
    onEndVisible: () -> Unit,
    onToggleOverlay: () -> Unit,
    endContent: @Composable () -> Unit,
) {
    val pagerState = rememberPagerState(initialPage = startPage.coerceIn(0, pages.size)) { pages.size + 1 }
    val scope = rememberCoroutineScope()
    var zoomedPage by remember { mutableIntStateOf(-1) }
    val toggle by rememberUpdatedState(onToggleOverlay)
    val position by rememberUpdatedState(onPosition)
    val endVisible by rememberUpdatedState(onEndVisible)

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            if (page < pages.size) position(page, 0) else endVisible()
        }
    }
    LaunchedEffect(jumps) {
        jumps.collect { page -> pagerState.scrollToPage(page.coerceIn(0, pages.size - 1)) }
    }
    LaunchedEffect(Unit) {
        ReaderKeys.events.collect { dir ->
            pagerState.animateScrollToPage((pagerState.currentPage + dir).coerceIn(0, pages.size))
        }
    }

    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        beyondViewportPageCount = 1,
        reverseLayout = rtl,
        userScrollEnabled = zoomedPage != pagerState.currentPage,
        key = { it },
    ) { page ->
        if (page >= pages.size) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { endContent() }
        } else {
            ZoomablePage(
                page = pages[page],
                referer = referer,
                onZoomChange = { zoomed ->
                    zoomedPage = if (zoomed) page else if (zoomedPage == page) -1 else zoomedPage
                },
                onTap = { fraction ->
                    val forward = if (rtl) fraction < 0.3f else fraction > 0.7f
                    val backward = if (rtl) fraction > 0.7f else fraction < 0.3f
                    when {
                        forward -> scope.launch {
                            pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(pages.size))
                        }
                        backward -> scope.launch {
                            pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                        }
                        else -> toggle()
                    }
                },
            )
        }
    }
}

@Composable
private fun ZoomablePage(
    page: PageRef,
    referer: String?,
    onZoomChange: (Boolean) -> Unit,
    onTap: (Float) -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var retry by remember { mutableIntStateOf(0) }
    var state by remember(page, retry) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    val tap by rememberUpdatedState(onTap)
    val zoomChanged by rememberUpdatedState(onZoomChange)
    val model: Any = when (page) {
        is PageRef.Local -> page.file
        is PageRef.Remote -> page.url
    }

    fun clamp(value: Offset, size: IntSize, s: Float): Offset {
        val maxX = size.width * (s - 1f) / 2f
        val maxY = size.height * (s - 1f) / 2f
        return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = { point ->
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                            zoomChanged(false)
                        } else {
                            val target = 2.5f
                            val center = Offset(size.width / 2f, size.height / 2f)
                            scale = target
                            offset = clamp((center - point) * (target - 1f), size, target)
                            zoomChanged(true)
                        }
                    },
                    onTap = { point -> tap(point.x / size.width.toFloat()) },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2 || scale > 1f) {
                            val newScale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                            val wasZoomed = scale > 1f
                            offset = if (newScale > 1f) clamp(offset + event.calculatePan(), size, newScale) else Offset.Zero
                            scale = newScale
                            if (wasZoomed != (newScale > 1f)) zoomChanged(newScale > 1f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = rememberImageRequest(model, referer, retry),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            onState = { state = it },
        )
        when (state) {
            is AsyncImagePainter.State.Error -> PageFailed { retry++ }
            is AsyncImagePainter.State.Success -> Unit
            else -> CircularProgressIndicator(color = MZ.Rose.copy(alpha = 0.7f))
        }
    }
}

// ---------------- shared pieces ----------------

@Composable
private fun PageFailed(onRetry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Page didn't load", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = onRetry) { Text("Retry", color = Color.White) }
    }
}

@Composable
private fun ChapterEnd(chapterTitle: String, next: ChapterEntity?, onNext: () -> Unit, onBack: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("End of", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.6f))
        Text(
            chapterTitle,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        if (next != null) {
            Button(onClick = onNext) {
                Text("Next: ${next.title}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Text("You're all caught up.", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.75f))
        }
        OutlinedButton(onClick = onBack) { Text("Back to title", color = Color.White) }
    }
}

@Composable
private fun ReaderMessage(
    title: String,
    message: String,
    modifier: Modifier,
    onRetry: () -> Unit,
    onReload: (() -> Unit)?,
    onBack: () -> Unit,
) {
    Column(
        modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center)
        Button(onClick = onRetry) { Text("Try again") }
        if (onReload != null) {
            OutlinedButton(onClick = onReload) { Text("Reload page list", color = Color.White) }
        }
        TextButton(onClick = onBack) { Text("Back") }
    }
}

/** Hides status and navigation bars while reading; swiping from an edge shows them briefly. */
@Composable
private fun SystemBarsHidden(hidden: Boolean) {
    val view = LocalView.current
    val window = remember(view) { view.context.findActivity()?.window }
    DisposableEffect(hidden, window) {
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hidden) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }
    DisposableEffect(window) {
        onDispose {
            if (window != null) WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun VolumeKeyPaging(enabled: Boolean) {
    DisposableEffect(enabled) {
        ReaderKeys.enabled = enabled
        onDispose { ReaderKeys.enabled = false }
    }
}
