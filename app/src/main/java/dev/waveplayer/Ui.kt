package dev.waveplayer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.offset
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material3.Switch
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.blur
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import coil3.compose.AsyncImage
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.VerticalDivider
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Lyrics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val OAUTH_URL =
    "https://oauth.yandex.ru/authorize?response_type=token&client_id=23cabbbdc6cd418abb4b39c32c41195d"
private val LikeRed = Color(0xFFFF4D6D)
private const val MB = 1024L * 1024L

@Composable
fun WaveTheme(content: @Composable () -> Unit) {
    val accent = animatedAccent()
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = accent,
            onPrimary = onAccent(accent),
            secondary = Color(0xFFFF8FB1),
            background = Color(0xFF0E0E13),
            surface = Color(0xFF15151C),
            surfaceVariant = Color(0xFF23232D),
            surfaceContainer = Color(0xFF15151C),
        ),
    ) {
        // Экраны вне Surface (полноэкранный плеер) иначе получают чёрный цвет текста и иконок.
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground, content = content)
    }
}

@Composable
fun Root() {
    val loggedIn by Playback.loggedIn.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { Playback.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { Updater.autoCheck() }
    UpdateDialog()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (loggedIn) MainScreen(snackbar) else LoginScreen(snackbar)
    }
}

// ---------------- Вход ----------------

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(snackbar: SnackbarHostState) {
    var showWeb by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun submit(t: String) {
        if (busy) return
        busy = true
        scope.launch {
            val err = Playback.login(t)
            busy = false
            if (err != null) {
                showWeb = false
                snackbar.showSnackbar(err)
            }
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { pad ->
        if (showWeb && !busy) {
            BackHandler { showWeb = false }
            AndroidView(
                modifier = Modifier.padding(pad).fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            fun check(url: String?): Boolean {
                                val t = url?.let { Regex("access_token=([^&]+)").find(it)?.groupValues?.get(1) }
                                    ?: return false
                                submit(t)
                                return true
                            }

                            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) =
                                check(r.url.toString())

                            override fun onPageStarted(v: WebView, url: String?, favicon: Bitmap?) {
                                if (check(url)) v.stopLoading()
                            }
                        }
                        loadUrl(OAUTH_URL)
                    }
                },
            )
            return@Scaffold
        }

        Column(
            Modifier.padding(pad).fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WaveOrb(size = 140.dp, animate = true) {
                Icon(Icons.Rounded.GraphicEq, null, Modifier.size(56.dp), tint = Color.White)
            }
            Spacer(Modifier.height(24.dp))
            Text("Волна", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text(
                "Плеер для Яндекс Музыки: «Моя волна» и «Мне нравится»",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(32.dp))
            if (busy) {
                CircularProgressIndicator()
            } else {
                Button(onClick = { showWeb = true }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text("Войти через Яндекс")
                }
                Spacer(Modifier.height(24.dp))
                Text("или вставьте OAuth-токен", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    singleLine = true,
                    placeholder = { Text("y0_…") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { submit(token) },
                    enabled = token.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Войти по токену") }
            }
        }
    }
}

// ---------------- Главный экран ----------------

enum class Tab(val label: String, val icon: ImageVector) {
    WAVE("Моя волна", Icons.Rounded.GraphicEq),
    LIKES("Мне нравится", Icons.Rounded.Favorite),
    SEARCH("Поиск", Icons.Rounded.Search),
    LIBRARY("Медиатека", Icons.Rounded.LibraryMusic),
    SETTINGS("Настройки", Icons.Rounded.Settings),
}

/**
 * Полноэкранный плеер как «шторка»: [pos] = 0 — открыт, 1 — свёрнут в мини-плеер.
 * Тянется за пальцем в обе стороны, по отпусканию доезжает пружиной.
 */
class PlayerSheet(private val scope: kotlinx.coroutines.CoroutineScope) {
    val pos = Animatable(1f)
    var height = 1f
    val visible get() = pos.value < 1f
    val isOpen get() = pos.targetValue == 0f

    private val spec = spring<Float>(dampingRatio = 0.85f, stiffness = 400f)

    fun open() { scope.launch { pos.animateTo(0f, spec) } }
    fun close() { scope.launch { pos.animateTo(1f, spec) } }
    fun dragBy(dy: Float) { scope.launch { pos.snapTo((pos.value + dy / height).coerceIn(0f, 1f)) } }

    /** Решаем по скорости броска, а если он медленный — по тому, куда дотянули. */
    fun settle(velocity: Float) {
        val open = when {
            velocity < -800f -> true
            velocity > 800f -> false
            else -> pos.value < 0.5f
        }
        scope.launch { pos.animateTo(if (open) 0f else 1f, spring(dampingRatio = 0.85f, stiffness = 400f), velocity / height) }
    }
}

@Composable
fun Modifier.sheetDrag(sheet: PlayerSheet): Modifier = draggable(
    orientation = Orientation.Vertical,
    state = rememberDraggableState { sheet.dragBy(it) },
    onDragStopped = { v -> sheet.settle(v) },
)

@Composable
fun MainScreen(snackbar: SnackbarHostState) {
    var tab by rememberSaveable { mutableStateOf(Tab.WAVE) }
    val sheetScope = rememberCoroutineScope()
    val sheet = remember { PlayerSheet(sheetScope) }
    val current by Playback.current.collectAsState()
    val playing by Playback.isPlaying.collectAsState()
    LaunchedEffect(Unit) { Accent.enabled = Prefs.coverColors }
    CoverAccentEffect(current?.coverUrl)
    PrefetchNeighbors(current?.id)
    // Пока играет музыка, фон главного экрана — размытая обложка; на паузе плавно гаснет.
    val bgAlpha by animateFloatAsState(if (playing) 1f else 0f, tween(600), label = "bg")

    BoxWithConstraints(Modifier.fillMaxSize().onSizeChanged { sheet.height = it.height.toFloat().coerceAtLeast(1f) }) {
        // Широкий экран (планшет, телефон боком): вкладки слева; очень широкий — две колонки.
        val wide = maxWidth >= 600.dp
        val twoPane = maxWidth >= 900.dp
        BlurredCover(current?.coverUrl, listOf(0.55f, 0.7f, 0.85f), bgAlpha)
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.75f),
                    modifier = Modifier.fillMaxHeight(),
                ) {
                    Spacer(Modifier.statusBarsPadding().height(12.dp))
                    Tab.entries.forEach { t ->
                        NavigationRailItem(
                            selected = tab == t,
                            onClick = { tab = t; Nav.clear() },
                            icon = { Icon(t.icon, null) },
                            label = { Text(t.label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = Color.Transparent,
                snackbarHost = { SnackbarHost(snackbar) },
                topBar = { Box(Modifier.statusBarsPadding()) { OfflineBanner() } },
                bottomBar = {
                    Column(if (wide) Modifier.navigationBarsPadding() else Modifier) {
                        current?.let {
                            // Свайп вверх по мини-плееру вытягивает полноэкранный плеер.
                            Box(Modifier.sheetDrag(sheet).graphicsLayer { alpha = sheet.pos.value }) {
                                MiniPlayer(it) { sheet.open() }
                            }
                        }
                        if (!wide) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.75f)) {
                            Tab.entries.forEach { t ->
                                NavigationBarItem(
                                    selected = tab == t,
                                    onClick = { tab = t; Nav.clear() },
                                    icon = { Icon(t.icon, null) },
                                    label = { Text(t.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                    }
                },
            ) { pad ->
                Box(Modifier.padding(pad).fillMaxSize()) {
                    val top = Nav.stack.lastOrNull()
                    BackHandler(enabled = top != null && !sheet.isOpen) { Nav.pop() }
                    val tabContent: @Composable () -> Unit = {
                        when (tab) {
                            Tab.WAVE -> WaveTab { sheet.open() }
                            Tab.LIKES -> Readable { LikesTab() }
                            Tab.SEARCH -> Readable { SearchTab() }
                            Tab.LIBRARY -> Readable { LibraryTab() }
                            Tab.SETTINGS -> Readable { SettingsTab() }
                        }
                    }
                    when {
                        top != null && twoPane -> Row(Modifier.fillMaxSize()) {
                            // Слева — вкладка, справа — открытый артист/альбом/плейлист.
                            Box(Modifier.weight(1f).fillMaxHeight()) { tabContent() }
                            VerticalDivider()
                            Box(Modifier.weight(1.2f).fillMaxHeight().background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))) {
                                ScreenHost(top)
                            }
                        }
                        // Экраны артиста/альбома/плейлиста — поверх вкладки, на непрозрачном фоне.
                        top != null -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            Readable { ScreenHost(top) }
                        }
                        else -> tabContent()
                    }
                }
            }
        }
        val c = current
        if (c != null && sheet.visible) FullPlayer(c, sheet)
        TrackMenuSheet(onNavigate = { sheet.close() })
    }
}

/** Списки и настройки не растягиваются на всю ширину планшета — по центру, не шире 760 dp. */
@Composable
fun Readable(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 760.dp).fillMaxSize()) { content() }
    }
}

/** Размытая обложка на весь экран + затемнение сверху вниз (уровни [dim]), чтобы текст читался. */
@Composable
fun BlurredCover(url: String?, dim: List<Float>, alpha: Float = 1f) {
    if (url == null || alpha <= 0f) return
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
        // При смене трека фон плавно перетекает в новый, а не меняется рывком.
        androidx.compose.animation.Crossfade(url, animationSpec = tween(450), label = "bg") { u ->
            AsyncImage(
                model = u,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.3f; scaleY = 1.3f }.blur(80.dp),
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(dim.map { Color.Black.copy(alpha = it) })))
    }
}

@Composable
fun Cover(url: String?, modifier: Modifier, corner: Dp = 8.dp) {
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.MusicNote, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun WaveOrb(size: Dp, animate: Boolean, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val inf = rememberInfiniteTransition(label = "orb")
    val pulse by inf.animateFloat(1f, 1.08f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "pulse")
    val s = if (animate) pulse else 1f
    var m = Modifier
        .size(size)
        .graphicsLayer { scaleX = s; scaleY = s }
        .clip(CircleShape)
        .background(Brush.linearGradient(listOf(Color(0xFF7C4DFF), Color(0xFFFF5C8A), Color(0xFFFFB86B))))
    if (onClick != null) m = m.clickable(onClick = onClick)
    Box(m, contentAlignment = Alignment.Center) { content() }
}

/** Перечёркнутое сердце — «не нравится»: дизлайк и переход к следующему треку. */
@Composable
fun DislikeButton(t: Track) {
    IconButton(onClick = { Playback.dislike(t) }) {
        Icon(painterResource(R.drawable.ic_heart_off), contentDescription = "Не нравится")
    }
}

@Composable
fun LikeButton(t: Track) {
    val liked by Playback.likedIds.collectAsState()
    val on = t.id in liked
    IconButton(onClick = { Playback.toggleLike(t) }) {
        Icon(
            if (on) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            contentDescription = "Мне нравится",
            tint = if (on) LikeRed else LocalContentColor.current,
        )
    }
}

class Progress(val pos: Long, val dur: Long) {
    val fraction: Float get() = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
}

@Composable
fun rememberProgress(): Progress {
    var p by remember { mutableStateOf(Progress(0, 0)) }
    LaunchedEffect(Unit) {
        while (true) {
            val pl = Playback.player
            val dur = pl.duration.takeIf { it > 0 } ?: Playback.current.value?.durationMs ?: 0L
            p = Progress(pl.currentPosition, dur)
            delay(500)
        }
    }
    return p
}

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

fun fmtSize(bytes: Long): String =
    if (bytes >= 1024 * MB) "%.1f ГБ".format(bytes / (1024.0 * MB)) else "${bytes / MB} МБ"

/** Ползунок перемотки со временем. Пока тянешь — время показывает, куда перемотается. */
@Composable
fun SeekBar(progress: Progress) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = dragging ?: progress.fraction,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let(Playback::seekFraction)
                dragging = null
            },
        )
        Row(Modifier.fillMaxWidth()) {
            val shownPos = dragging?.let { (it * progress.dur).toLong() } ?: progress.pos
            Text(fmtTime(shownPos), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.weight(1f))
            Text(fmtTime(progress.dur), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * Кнопка «назад»/«вперёд»: короткое нажатие переключает трек, удержание — перематывает.
 * Чем дольше держишь, тем быстрее: 5 с за шаг, через 2 секунды — 15 с.
 */
@Composable
fun SeekHoldButton(icon: ImageVector, desc: String, forward: Boolean, size: Dp = 48.dp, iconSize: Dp = 24.dp) {
    var holding by remember { mutableStateOf(false) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (holding) Color.White.copy(alpha = 0.15f) else Color.Transparent)
            .pointerInput(forward) {
                awaitEachGesture {
                    // Забираем касание себе, иначе нажатие в мини-плеере заодно откроет полный плеер.
                    awaitFirstDown().consume()
                    // true — отпустили (нажатие), false — жест отменён (палец ушёл в свайп), null — держат.
                    val quick = withTimeoutOrNull(400) { waitForUpOrCancellation() != null }
                    if (quick == true) {
                        when {
                            forward -> TrackSkip.skip(scope, -1) { Playback.next() }
                            // «Назад» в середине трека перематывает в начало — обложка остаётся.
                            Playback.player.currentPosition > 3000 || !Playback.player.hasPreviousMediaItem() -> Playback.prev()
                            else -> TrackSkip.skip(scope, 1) { Playback.prevTrack() }
                        }
                        return@awaitEachGesture
                    }
                    if (quick == false) return@awaitEachGesture
                    holding = true
                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    val started = android.os.SystemClock.elapsedRealtime()
                    try {
                        while (true) {
                            val held = android.os.SystemClock.elapsedRealtime() - started
                            val step = if (held > 2000) 15_000L else 5_000L
                            Playback.seekBy(if (forward) step else -step)
                            // Ждём 250 мс или отпускания пальца.
                            val ended = withTimeoutOrNull(250) { waitForUpOrCancellation(); true }
                            if (ended == true) break
                        }
                    } finally {
                        holding = false
                    }
                }
            }
            .semantics { contentDescription = desc; role = androidx.compose.ui.semantics.Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(iconSize))
    }
}

/**
 * Переключение трека (свайпом или кнопками |< >|): все обложки на экране — мини-плеер,
 * «Моя волна», полноэкранный плеер — уезжают синхронно, и только потом трек меняется.
 */
object TrackSkip {
    /** -1 — следующий (обложка уезжает влево), +1 — предыдущий (вправо). */
    val requests = kotlinx.coroutines.flow.MutableSharedFlow<Int>(extraBufferCapacity = 4)
    const val EXIT_MS = 160

    fun skip(scope: kotlinx.coroutines.CoroutineScope, dir: Int, switch: () -> Unit) {
        // Нет видимых обложек — незачем ждать анимацию.
        if (requests.subscriptionCount.value == 0) { switch(); return }
        requests.tryEmit(dir)
        scope.launch { delay(EXIT_MS.toLong()); switch() }
    }
}

/** Состояние свайпа одной обложки (не влияет на отрисовку, поэтому обычные поля). */
private class SwipeState {
    /** Куда уехал старый трек: -1 влево (следующий), +1 вправо (предыдущий), 0 — свайпа не было. */
    var pending = 0
    var width = 1f
    var leaving: Job? = null
    var fallback: Job? = null
}

/**
 * Заранее грузит в память обложки (и портреты артистов) соседних треков очереди —
 * чтобы при свайпе новая обложка появлялась сразу, без пустой заглушки.
 */
@Composable
fun PrefetchNeighbors(currentId: String?) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val version by Playback.queueVersion.collectAsState()
    LaunchedEffect(currentId, version) {
        if (currentId == null) return@LaunchedEffect
        val loader = coil3.SingletonImageLoader.get(ctx)
        Playback.neighbors().forEach { t ->
            listOfNotNull(
                t.coverUrl,
                t.artistCutoutUrl,
                t.artistList.firstOrNull()?.coverUrl?.replace("400x400", "800x800"),
            ).forEach { url -> loader.enqueue(coil3.request.ImageRequest.Builder(ctx).data(url).build()) }
        }
    }
}

/**
 * Свайп влево — следующий трек, вправо — предыдущий. Содержимое тянется за пальцем,
 * уезжает за край, а новый трек плавно въезжает с противоположной стороны.
 */
@Composable
fun Modifier.swipeTracks(key: Any): Modifier {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val st = remember { SwipeState() }

    LaunchedEffect(key) {
        // Трек сменился — проверка «не сменился ли» от прошлого свайпа больше не нужна.
        st.fallback?.cancel()
        val dir = st.pending
        st.pending = 0
        if (dir != 0) {
            st.leaving?.join() // дать старой обложке доехать до края
            // Новая обложка въезжает с противоположной стороны: листали влево — справа, и наоборот.
            offset.snapTo(-dir * st.width * 0.45f)
            offset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
        } else if (offset.value != 0f) {
            offset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
        }
    }

    fun leave(dir: Int, switch: (() -> Unit)?) = scope.launch {
        st.fallback?.cancel()
        st.pending = dir
        // Сначала старая обложка уезжает целиком, и только потом меняем трек — иначе новая
        // подменит её на полпути. Обложки соседей заранее в памяти (PrefetchNeighbors), так что пауз нет.
        val exit = launch { offset.animateTo(dir * st.width, tween(TrackSkip.EXIT_MS, easing = FastOutLinearInEasing)) }
        st.leaving = exit
        exit.join()
        switch?.invoke() // null — трек переключит сама кнопка (TrackSkip)
        // Трек так и не сменился — вернуть обложку. Пока волна догружает треки, ждём.
        st.fallback = scope.launch {
            delay(400)
            var waited = 0
            while (Playback.waveBusy && waited < 10_000) { delay(100); waited += 100 }
            delay(1200)
            if (st.pending == dir) {
                st.pending = 0
                offset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
            }
        }
    }

    // Нажали |< или >| — уехать так же, как при свайпе.
    LaunchedEffect(Unit) { TrackSkip.requests.collect { dir -> leave(dir, null) } }

    return this
        // Ширина нужна и кнопкам, а pointerInput запускается только при первом касании.
        .onSizeChanged { st.width = it.width.toFloat().coerceAtLeast(1f) }
        .pointerInput(Unit) {
            val threshold = size.width * 0.25f
            detectHorizontalDragGestures(
                onDragEnd = {
                    val x = offset.value
                    when {
                        // Через TrackSkip — чтобы вместе уехали все обложки на экране (мини-плеер, «Моя волна»).
                        x < -threshold -> TrackSkip.skip(scope, -1) { Playback.next() }
                        x > threshold && Playback.player.hasPreviousMediaItem() -> TrackSkip.skip(scope, 1) { Playback.prevTrack() }
                        else -> scope.launch {
                            if (x > threshold) Playback.player.seekTo(0)
                            offset.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium))
                        }
                    }
                },
                onDragCancel = { scope.launch { offset.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) } },
            ) { change, dx ->
                change.consume()
                scope.launch { offset.snapTo(offset.value + dx) }
            }
        }
        .graphicsLayer {
            translationX = offset.value
            val f = (abs(offset.value) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
            alpha = 1f - f * 0.6f
            scaleX = 1f - f * 0.08f
            scaleY = scaleX
        }
}

@Composable
fun MiniPlayer(t: Track, onClick: () -> Unit) {
    val playing by Playback.isPlaying.collectAsState()
    val progress = rememberProgress()
    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column {
            LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth().height(2.dp))
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                // Уезжают только обложка с названием, кнопки остаются на месте.
                Row(Modifier.weight(1f).clipToBounds().swipeTracks(t.id), verticalAlignment = Alignment.CenterVertically) {
                Cover(t.coverUrl, Modifier.size(44.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(
                        t.artists, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                }
                SeekHoldButton(Icons.Rounded.SkipPrevious, "Назад", forward = false)
                IconButton(onClick = Playback::togglePlay) {
                    Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Пауза")
                }
                SeekHoldButton(Icons.Rounded.SkipNext, "Дальше", forward = true)
            }
        }
    }
}

// ---------------- Моя волна ----------------

@Composable
fun WaveTab(onOpen: () -> Unit) {
    val source by Playback.source.collectAsState()
    val playing by Playback.isPlaying.collectAsState()
    val loading by Playback.waveLoading.collectAsState()
    val current by Playback.current.collectAsState()
    val active = source == Playback.Source.WAVE
    val c = current

    if (active && c != null) {
        WaveNowPlaying(c, playing, onOpen)
        return
    }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        WaveOrb(size = 220.dp, animate = false, onClick = Playback::startWave) {
            if (loading) CircularProgressIndicator(color = Color.White)
            else Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = "Моя волна",
                modifier = Modifier.size(80.dp),
                tint = Color.White,
            )
        }
        Spacer(Modifier.height(28.dp))
        Text("Моя волна", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "Бесконечный поток рекомендаций по вашему вкусу",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        WaveSettingsButton()
    }
}

@Composable
fun WaveSettingsButton() {
    var show by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { show = true }) {
        Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Настроить")
    }
    if (show) WaveSettingsSheet { show = false }
}

/** «Моя волна» во время игры: исполнитель, большая обложка и кнопки под ней. */
@Composable
fun WaveNowPlaying(t: Track, playing: Boolean, onOpen: () -> Unit) {
    val glass = Color.White.copy(alpha = 0.12f)
    var showSettings by remember { mutableStateOf(false) }
    val station by Playback.station.collectAsState()
    val title by Playback.sourceTitle.collectAsState()
    val myWave = station == YandexApi.WAVE
    if (showSettings) WaveSettingsSheet { showSettings = false }

    val header: @Composable () -> Unit = {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                if (myWave) "Моя волна" else title,
                modifier = Modifier.padding(horizontal = 48.dp),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (myWave) IconButton(onClick = { showSettings = true }, modifier = Modifier.align(Alignment.CenterEnd)) {
                Icon(Icons.Rounded.Tune, "Настроить волну")
            }
        }
        if (!myWave) TextButton(onClick = Playback::startWave) { Text("Вернуться к «Моей волне»") }
    }

    val artistName: @Composable (Track) -> Unit = { tr ->
        Text(
            tr.artists.ifEmpty { tr.title },
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }

    /** Портрет артиста (или обложка) — квадрат, вписанный в отведённое место. */
    val art: @Composable (Track, Modifier) -> Unit = { tr, m ->
        Box(m, contentAlignment = Alignment.Center) {
            val cutout = tr.artistCutoutUrl
            val photo = tr.artistList.firstOrNull()?.coverUrl?.replace("400x400", "800x800")
            if (cutout != null || photo != null) {
                Box(
                    Modifier.aspectRatio(1f).swipeTracks(tr.id).clickable(onClick = onOpen),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    AsyncImage(
                        model = cutout ?: photo,
                        contentDescription = tr.artists,
                        // Портрет без фона вписываем целиком; обычное фото — обрезаем и скругляем.
                        contentScale = if (cutout != null) ContentScale.Fit else ContentScale.Crop,
                        modifier = (if (cutout != null) Modifier.fillMaxSize()
                        else Modifier.fillMaxSize(0.92f).align(Alignment.TopCenter).clip(RoundedCornerShape(28.dp)))
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    Brush.verticalGradient(
                                        (if (cutout != null) 0.6f else 0.55f) to Color.Black,
                                        1f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            },
                    )
                }
            } else {
                Box(Modifier.fillMaxSize(0.88f), contentAlignment = Alignment.Center) {
                    Cover(tr.coverUrl, Modifier.aspectRatio(1f).swipeTracks(tr.id).clickable(onClick = onOpen), corner = 24.dp)
                }
            }
        }
    }

    val buttons: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(shape = CircleShape, color = glass, modifier = Modifier.size(60.dp)) {
                Box(contentAlignment = Alignment.Center) { DislikeButton(t) }
            }
            Surface(
                shape = CircleShape, color = glass,
                modifier = Modifier.size(60.dp).clickable(onClick = Playback::togglePlay),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Пауза", Modifier.size(32.dp))
                }
            }
            Surface(
                shape = RoundedCornerShape(30.dp), color = glass,
                modifier = Modifier.weight(1f).height(60.dp).clickable(onClick = onOpen),
            ) {
                Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    Text(t.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Surface(shape = CircleShape, color = glass, modifier = Modifier.size(60.dp)) {
                Box(contentAlignment = Alignment.Center) { LikeButton(t) }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
        if (maxWidth > maxHeight) {
            // Боком: портрет слева, имя артиста и кнопки справа.
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(
                    targetState = t,
                    transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(300)) },
                    contentKey = { it.id },
                    label = "wave-art",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) { tr -> art(tr, Modifier.fillMaxSize()) }
                Spacer(Modifier.width(24.dp))
                Column(
                    Modifier.weight(1f).widthIn(max = 560.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    header()
                    Spacer(Modifier.height(16.dp))
                    AnimatedContent(
                        targetState = t,
                        transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(300)) },
                        contentKey = { it.id },
                        label = "wave-name",
                    ) { tr -> artistName(tr) }
                    Spacer(Modifier.height(24.dp))
                    buttons()
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                header()
                AnimatedContent(
                    targetState = t,
                    transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(300)) },
                    contentKey = { it.id },
                    label = "wave-track",
                    modifier = Modifier.fillMaxWidth().weight(1f),
                ) { tr ->
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        artistName(tr)
                        Spacer(Modifier.height(12.dp))
                        art(tr, Modifier.fillMaxWidth().weight(1f, fill = false).widthIn(max = 640.dp))
                    }
                }
                Spacer(Modifier.height(24.dp))
                Box(Modifier.widthIn(max = 640.dp)) { buttons() }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

// ---------------- Мне нравится ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LikesTab() {
    val likes by Playback.likes.collectAsState()
    val loading by Playback.likesLoading.collectAsState()
    val current by Playback.current.collectAsState()
    val source by Playback.source.collectAsState()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Мне нравится", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("${likes.size} треков", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SaveListButton(likes, playlistTitle = "Мне нравится")
            IconButton(onClick = Playback::loadLikes, enabled = !loading) { Icon(Icons.Rounded.Refresh, "Обновить") }
            FilledTonalButton(onClick = { Playback.playLikes(0, shuffled = true) }, enabled = likes.isNotEmpty()) {
                Icon(Icons.Rounded.Shuffle, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Вперемешку")
            }
        }
        // Потянуть список вниз — обновить «Мне нравится».
        PullToRefreshBox(isRefreshing = loading, onRefresh = Playback::loadLikes, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(likes, key = { _, t -> t.id }) { i, t ->
                    TrackRow(t, isCurrent = source == Playback.Source.LIKES && current?.id == t.id) {
                        Playback.playLikes(i)
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun TrackRow(t: Track, isCurrent: Boolean, onClick: () -> Unit) {
    val online by Playback.online.collectAsState()
    val downloaded by Playback.downloadedIds.collectAsState()
    // Без сети приглушаем треки, которых нет на телефоне.
    val reachable = remember(t.id, online, downloaded) { online || Playback.playableOffline(t.id) }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(enabled = t.available, onLongClick = { TrackMenu.open(t) }, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .alpha(if (t.available && reachable) 1f else 0.4f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(t.coverUrl, Modifier.size(48.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                t.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.Medium,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.Unspecified,
            )
            Text(
                t.artists, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val downloading by Playback.downloadingId.collectAsState()
        when (t.id) {
            downloading -> CircularProgressIndicator(Modifier.padding(end = 8.dp).size(14.dp), strokeWidth = 2.dp)
            in downloaded -> Icon(
                Icons.Rounded.DownloadDone, "Скачан",
                Modifier.padding(end = 8.dp).size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Text(fmtTime(t.durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------- Настройки ----------------

@Composable
fun SettingsTab() {
    var quality by remember { mutableStateOf(Prefs.quality) }
    var cacheMb by remember { mutableStateOf(Prefs.cacheSizeMb) }
    var used by remember { mutableStateOf(Playback.cacheBytes()) }
    var clearing by remember { mutableStateOf(false) }
    val activeLimitMb = remember { Prefs.cacheSizeMb }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        while (true) {
            used = Playback.cacheBytes()
            delay(2000)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        val offlineMode by Playback.offlineMode.collectAsState()
        SwitchRow(
            "Офлайн-режим",
            "Играет только скачанное и сохранённое в кэше, музыка из интернета не загружается. Без сети включается сам.",
            offlineMode,
            Playback::setOfflineMode,
        )

        HorizontalDivider(Modifier.padding(vertical = 16.dp))

        Text("Качество воспроизведения", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "Если у трека нет нужного качества, берётся ближайшее ниже. Уже скачанные треки играют из кэша в том качестве, в каком сохранены.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Quality.entries.forEach { q ->
            RadioRow(q.label, quality == q) { quality = q; Prefs.quality = q }
        }

        HorizontalDivider(Modifier.padding(vertical = 16.dp))

        Text("Сохранение в «Музыку»", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "«Сохранить в «Музыку»» в меню трека, альбома и плейлиста кладёт файлы с названием, исполнителем, альбомом и обложкой в папку «Музыка/${Saver.FOLDER}» — их видят другие плееры и проводник. Ничего не перекодируется.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        var saveFormat by remember { mutableStateOf(Prefs.saveFormat) }
        SaveFormat.entries.forEach { f ->
            RadioRow(f.label, saveFormat == f) { saveFormat = f; Prefs.saveFormat = f }
        }
        Spacer(Modifier.height(8.dp))
        var saveAll by remember { mutableStateOf(Prefs.saveAll) }
        val savedSet by Saver.savedIds.collectAsState()
        val dlForSave = remember(downloadedForSave(), savedSet) { Playback.downloadedTracks() }
        val perTrack = if (saveFormat == SaveFormat.MP3) 8L else 30L
        SwitchRow(
            "Сохранять всё скачанное",
            "Лайки, альбомы и плейлисты, скачанные в приложение, появляются файлами в «Музыка/${Saver.FOLDER}» — и новые тоже. Только по Wi‑Fi. Занимает место ещё раз: " +
                "${dlForSave.size} треков — до ${fmtSize(dlForSave.size * perTrack * 1024 * 1024)}.",
            saveAll,
        ) { saveAll = it; Prefs.saveAll = it; if (it) Saver.autoSync() }
        if (saveAll) {
            val done = dlForSave.count { it.id in savedSet }
            Text(
                "В «Музыке» $done из ${dlForSave.size}" + if (!Prefs.unmetered && done < dlForSave.size) " · ждёт Wi‑Fi" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 16.dp))

        Text("Звук", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        var normalize by remember { mutableStateOf(Prefs.normalize) }
        SwitchRow(
            "Выравнивать громкость",
            "Громкие треки звучат тише, тихие — чуть громче, по данным Яндекса (EBU R128)",
            normalize,
        ) { normalize = it; Playback.setNormalize(it) }
        var crossfade by remember { mutableStateOf(Prefs.crossfadeSec) }
        Text("Плавные переходы между треками", Modifier.padding(top = 12.dp), fontWeight = FontWeight.Medium)
        Text(
            "Конец трека затухает, следующий плавно нарастает, тишина в конце трека пропускается",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        listOf(0 to "Выключено", 3 to "3 секунды", 6 to "6 секунд", 10 to "10 секунд").forEach { (sec, label) ->
            RadioRow(label, crossfade == sec) { crossfade = sec; Prefs.crossfadeSec = sec }
        }

        HorizontalDivider(Modifier.padding(vertical = 16.dp))

        val ctx = androidx.compose.ui.platform.LocalContext.current
        OutlinedButton(onClick = {
            val i = Playback.equalizerIntent()
            if (i != null) ctx.startActivity(i) else Playback.messages.tryEmit("Эквалайзер не найден")
        }, modifier = Modifier.padding(top = 8.dp)) {
            Icon(Icons.Rounded.Equalizer, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Эквалайзер")
        }
        Text(
            "Откроет установленный эквалайзер (например, Poweramp Equalizer) — плеер сообщает ему свою звуковую сессию",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        HorizontalDivider(Modifier.padding(vertical = 16.dp))

        var coverColors by remember { mutableStateOf(Prefs.coverColors) }
        SwitchRow(
            "Цвета под обложку",
            "Кнопки и акценты окрашиваются в цвет обложки текущего трека",
            coverColors,
        ) { coverColors = it; Prefs.coverColors = it; Accent.enabled = it }

        SwitchRow(
            "Визуальный эквалайзер",
            "Полосы спектра под кнопками в плеере. Системе для этого нужно разрешение «Микрофон» — звук с микрофона не записывается",
            VisualizerPref.on.value,
        ) { VisualizerPref.on.value = it; Prefs.visualizer = it }

        var lyrics by remember { mutableStateOf(Prefs.lyrics) }
        SwitchRow(
            "Текст песен",
            "Кнопка «Текст» в плеере; где есть синхронный текст, строки подсвечиваются по ходу песни",
            lyrics,
        ) { lyrics = it; Prefs.lyrics = it }

        HorizontalDivider(Modifier.padding(vertical = 16.dp))

        val downloaded by Playback.downloadedIds.collectAsState()
        val likesList by Playback.likes.collectAsState()
        var dlOn by remember { mutableStateOf(Prefs.downloadLikes) }
        var dlBytes by remember { mutableStateOf(Playback.downloadBytes()) }
        LaunchedEffect(downloaded) { dlBytes = Playback.downloadBytes() }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Скачивать «Мне нравится»", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Лайкнутый трек сразу сохраняется на телефон и играет без интернета. Остальная библиотека докачивается по Wi‑Fi. Снятый лайк — файл удаляется.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = dlOn, onCheckedChange = { dlOn = it; Playback.setDownloadLikes(it) })
        }
        Spacer(Modifier.height(8.dp))
        Text("Скачано ${downloaded.size} из ${likesList.size} · ${fmtSize(dlBytes)}")
        Spacer(Modifier.height(8.dp))
        var clearingDl by remember { mutableStateOf(false) }
        OutlinedButton(
            enabled = !clearingDl && downloaded.isNotEmpty(),
            onClick = {
                clearingDl = true
                scope.launch {
                    dlOn = false
                    Playback.setDownloadLikes(false)
                    Playback.clearDownloads()
                    dlBytes = Playback.downloadBytes()
                    clearingDl = false
                }
            },
        ) { Text("Удалить скачанные") }

        HorizontalDivider(Modifier.padding(vertical = 16.dp))

        Text("Кэш музыки", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "Прослушанные треки сохраняются на телефоне и потом играют без интернета. Следующий трек скачивается заранее.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Text("Занято ${fmtSize(used)} из ${fmtSize(activeLimitMb * MB)}")
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { (used.toFloat() / (activeLimitMb * MB)).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Text("Максимальный размер", fontWeight = FontWeight.Medium)
        listOf(512L, 1024L, 2048L, 5120L, 10240L).forEach { mb ->
            RadioRow(fmtSize(mb * MB), cacheMb == mb) { cacheMb = mb; Prefs.cacheSizeMb = mb }
        }
        if (cacheMb != activeLimitMb) {
            Text(
                "Новый размер начнёт действовать после перезапуска приложения",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            enabled = !clearing,
            onClick = {
                clearing = true
                scope.launch {
                    Playback.clearCache()
                    used = Playback.cacheBytes()
                    clearing = false
                }
            },
        ) { Text(if (clearing) "Очищаю…" else "Очистить кэш") }

        HorizontalDivider(Modifier.padding(vertical = 16.dp))
        Text("Обновления", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "Версия ${Updater.currentVersion}. Новые версии берутся из релизов github.com/murikbmx/wave",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        var autoUpdate by remember { mutableStateOf(Prefs.autoUpdate) }
        SwitchRow("Проверять при запуске", "Не чаще раза в 12 часов", autoUpdate) { autoUpdate = it; Prefs.autoUpdate = it }
        OutlinedButton(onClick = { Updater.check(manual = true) }, modifier = Modifier.padding(top = 8.dp)) {
            Text("Проверить обновления")
        }

        HorizontalDivider(Modifier.padding(vertical = 16.dp))
        TextButton(onClick = Playback::logout) { Text("Выйти из аккаунта", color = LikeRed) }
    }
}

@Composable
private fun downloadedForSave(): Set<String> = Playback.downloadedIds.collectAsState().value

@Composable
fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}

// ---------------- Полноэкранный плеер ----------------

@Composable
fun FullPlayer(t: Track, sheet: PlayerSheet) {
    BackHandler(enabled = sheet.isOpen) { sheet.close() }
    val playing by Playback.isPlaying.collectAsState()
    val buffering by Playback.isBuffering.collectAsState()
    val shuffle by Playback.shuffle.collectAsState()
    val source by Playback.source.collectAsState()
    val sourceTitle by Playback.sourceTitle.collectAsState()
    val sleepAt by Playback.sleepAt.collectAsState()
    val sleepAfter by Playback.sleepAfterTrack.collectAsState()
    val progress = rememberProgress()
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var pickArtist by remember { mutableStateOf<Track?>(null) }
    val lyricsOn = Prefs.lyrics && t.hasLyrics
    fun goArtist() = openArtistOf(t) { pickArtist = it }.also { if (t.artistList.size == 1) sheet.close() }

    Box(
        Modifier
            .fillMaxSize()
            // Свайп сверху вниз сворачивает плеер, плеер едет за пальцем.
            .sheetDrag(sheet)
            .offset { IntOffset(0, (sheet.pos.value * sheet.height).roundToInt()) }
            .background(MaterialTheme.colorScheme.background)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        BlurredCover(t.coverUrl, listOf(0.35f, 0.55f, 0.85f))
        val repeat by Playback.repeatMode.collectAsState()

        val header: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = sheet::close) { Icon(Icons.Rounded.KeyboardArrowDown, "Свернуть") }
                Text(
                    sourceTitle.ifEmpty { if (source == Playback.Source.WAVE) "Моя волна" else "Мне нравится" },
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = { showSleep = true }) {
                    Icon(
                        Icons.Rounded.Bedtime, "Таймер сна",
                        tint = if (sleepAt != null || sleepAfter) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                }
                IconButton(onClick = { TrackMenu.open(t) }) { Icon(Icons.Rounded.MoreVert, "Меню трека") }
            }
            sleepStatus(sleepAt, sleepAfter)?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }

        /** Обложка (или текст песни): квадрат, вписанный в доступное место. */
        val art: @Composable (Modifier) -> Unit = { m ->
            Box(m, contentAlignment = Alignment.Center) {
                if (showLyrics && lyricsOn) {
                    LyricsView(t, Modifier.fillMaxSize().padding(vertical = 8.dp))
                } else {
                    Cover(t.coverUrl, Modifier.aspectRatio(1f).swipeTracks(t.id), corner = 20.dp)
                }
            }
        }

        val controls: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        t.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        t.artists, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { goArtist() },
                    )
                }
                if (lyricsOn) IconButton(onClick = { showLyrics = !showLyrics }) {
                    Icon(
                        Icons.Rounded.Lyrics, "Текст песни",
                        tint = if (showLyrics) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            SeekBar(progress)
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DislikeButton(t)
                SeekHoldButton(Icons.Rounded.SkipPrevious, "Назад", forward = false, size = 56.dp, iconSize = 36.dp)
                FilledIconButton(onClick = Playback::togglePlay, modifier = Modifier.size(76.dp)) {
                    if (buffering && !playing) CircularProgressIndicator(Modifier.size(32.dp), color = MaterialTheme.colorScheme.onPrimary)
                    else Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Пауза", Modifier.size(44.dp))
                }
                SeekHoldButton(Icons.Rounded.SkipNext, "Дальше", forward = true, size = 56.dp, iconSize = 36.dp)
                LikeButton(t)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (source != Playback.Source.WAVE) IconButton(onClick = Playback::toggleShuffle) {
                    Icon(
                        Icons.Rounded.Shuffle, "Перемешать",
                        tint = if (shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else Spacer(Modifier.width(48.dp))
                IconButton(onClick = Playback::cycleRepeat) {
                    Icon(
                        if (repeat == androidx.media3.common.Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        when (repeat) {
                            androidx.media3.common.Player.REPEAT_MODE_ONE -> "Повтор трека"
                            androidx.media3.common.Player.REPEAT_MODE_ALL -> "Повтор всего"
                            else -> "Повтор выключен"
                        },
                        tint = if (repeat != androidx.media3.common.Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { showQueue = true }) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Очередь") }
                if (source != Playback.Source.WAVE) IconButton(onClick = Playback::randomTrack) {
                    Icon(Icons.Rounded.Casino, "Случайный трек")
                } else Spacer(Modifier.width(48.dp))
            }
        }

        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            if (maxWidth > maxHeight) {
                // Альбомная ориентация: обложка/текст слева, всё управление справа.
                Column(Modifier.fillMaxSize()) {
                    header()
                    Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        art(Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp))
                        Spacer(Modifier.width(32.dp))
                        Column(
                            Modifier.weight(1f).widthIn(max = 560.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.Center,
                        ) { controls() }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    header()
                    art(Modifier.fillMaxWidth().weight(1f).padding(vertical = 12.dp))
                    Box(Modifier.widthIn(max = 640.dp)) {
                        // Эквалайзер за кнопками: снизу до верха названия трека, не выше.
                        if (VisualizerPref.on.value) SpectrumBars(
                            playing,
                            // На всю ширину экрана, за пределами отступов плеера.
                            Modifier.matchParentSize()
                                .wrapContentWidth(unbounded = true)
                                .requiredWidth(androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp),
                        )
                        Column { controls() }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
    if (showSleep) SleepTimerSheet { showSleep = false }
    if (showQueue) QueueSheet { showQueue = false }
    ArtistPicker(pickArtist) { pickArtist = null; if (Nav.stack.isNotEmpty()) sheet.close() }
}

/** Включён ли визуальный эквалайзер (переключатель в настройках). */
object VisualizerPref {
    val on = mutableStateOf(Prefs.visualizer)
}

/**
 * Полосы спектра того, что играет, — как визуализатор экрана блокировки LineageOS:
 * широкие полупрозрачные столбики, высота в дБ. Новый спектр приходит раз в ~50 мс.
 * Как у индикатора уровня: вверх полоса прыгает быстро (удар виден почти сразу, задержка
 * до пика ~25–55 мс), а опадает медленно — поэтому не дёргается.
 */
private const val SPECTRUM_ATTACK_NS = 30e6f
private const val SPECTRUM_DECAY_NS = 180e6f

@Composable
fun SpectrumBars(playing: Boolean, modifier: Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val permission = android.Manifest.permission.RECORD_AUDIO
    var granted by remember {
        mutableStateOf(context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { ok ->
        granted = ok
        if (!ok) {
            VisualizerPref.on.value = false
            Prefs.visualizer = false
            Playback.messages.tryEmit("Эквалайзер выключен: без разрешения система не отдаёт спектр звука. Включить можно в настройках")
        }
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(permission) }
    if (!granted) return

    val n = Spectrum.BARS
    val from = remember { FloatArray(n) }
    val to = remember { FloatArray(n) }
    val value = remember { FloatArray(n) }
    val startNs = remember { LongArray(n) }
    val durNs = remember { FloatArray(n) { SPECTRUM_DECAY_NS } }
    var tick by remember { mutableStateOf(0L) }
    val isPlaying by rememberUpdatedState(playing)
    val session by Playback.audioSession.collectAsState()

    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(session, lifecycle) {
        // Первый спектр после открытия плеера показываем сразу, а не растим полосы из нуля.
        var fresh = true
        Spectrum.onData = { db ->
            val now = System.nanoTime()
            if (fresh && isPlaying) {
                fresh = false
                for (i in 0 until n) { from[i] = db[i]; to[i] = db[i]; value[i] = db[i]; startNs[i] = now }
            } else for (i in 0 until n) {
                from[i] = value[i]
                to[i] = if (isPlaying) db[i] else 0f
                durNs[i] = if (to[i] > value[i]) SPECTRUM_ATTACK_NS else SPECTRUM_DECAY_NS
                startNs[i] = now
            }
        }
        // После блокировки экрана система перестаёт отдавать спектр старому Visualizer —
        // поэтому отпускаем его, пока экран не виден, и создаём заново при возвращении.
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> { fresh = true; Spectrum.start(session) }
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> Spectrum.stop()
                else -> Unit
            }
        }
        // Наблюдатель сразу получит ON_START, если экран уже виден.
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            Spectrum.onData = null
            Spectrum.stop()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            androidx.compose.runtime.withFrameNanos { frame ->
                val now = System.nanoTime()
                for (i in 0 until n) {
                    if (!isPlaying && to[i] != 0f) { from[i] = value[i]; to[i] = 0f; durNs[i] = SPECTRUM_DECAY_NS; startNs[i] = now }
                    val t = ((now - startNs[i]) / durNs[i]).coerceIn(0f, 1f)
                    // Замедление к концу: рост стартует сразу, спад мягко затухает.
                    val k = 1f - (1f - t) * (1f - t)
                    value[i] = from[i] + (to[i] - from[i]) * k
                }
                tick = frame
            }
        }
    }

    val color = MaterialTheme.colorScheme.primary.copy(alpha = 140 / 255f)
    androidx.compose.foundation.Canvas(modifier) {
        if (tick < 0) return@Canvas // читаем tick, чтобы перерисовываться каждый кадр
        var barUnit = size.width / n
        val barWidth = barUnit * 8f / 9f
        barUnit = barWidth + (barUnit - barWidth) * n / (n - 1f)
        // 16 px на дБ при xxhdpi, как в оригинальном визуализаторе CyanogenMod.
        val dbHeight = 16f / 3f * density
        for (i in 0 until n) {
            val h = (value[i] * dbHeight).coerceIn(0f, size.height)
            if (h < 0.5f) continue
            val x = i * barUnit + barWidth / 2
            drawLine(
                color,
                start = androidx.compose.ui.geometry.Offset(x, size.height),
                end = androidx.compose.ui.geometry.Offset(x, size.height - h),
                strokeWidth = barWidth,
            )
        }
    }
}
