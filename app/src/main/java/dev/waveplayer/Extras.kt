@file:OptIn(ExperimentalMaterial3Api::class)

package dev.waveplayer

import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------- Меню трека ----------------

/** Трек, для которого открыто меню (долгое нажатие или «⋮» в плеере). */
object TrackMenu {
    var track by mutableStateOf<Track?>(null)
    fun open(t: Track) { track = t }
}

/**
 * Меню трека. [onNavigate] вызывается перед переходом на экран альбома или артиста —
 * чтобы свернуть полноэкранный плеер.
 */
@Composable
fun TrackMenuSheet(onNavigate: () -> Unit) {
    val t = TrackMenu.track ?: return
    var pickPlaylist by remember(t) { mutableStateOf(false) }
    var pickArtist by remember(t) { mutableStateOf<Track?>(null) }
    val liked by Playback.likedIds.collectAsState()
    val downloaded by Playback.downloadedIds.collectAsState()
    val pinned by Playback.pinned.collectAsState()
    val ctx = LocalContext.current
    fun close() { TrackMenu.track = null }

    if (pickArtist != null) {
        ArtistPicker(pickArtist) { pickArtist = null; if (Nav.stack.isNotEmpty()) onNavigate(); close() }
        return
    }
    if (pickPlaylist) {
        PlaylistPickerSheet(t) { pickPlaylist = false; close() }
        return
    }

    ModalBottomSheet(onDismissRequest = ::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(t.coverUrl, Modifier.size(52.dp))
                Column(Modifier.padding(start = 12.dp)) {
                    Text(t.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artists, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val isCurrent = Playback.current.value?.id == t.id
            if (!isCurrent) {
                MenuItem(Icons.Rounded.PlaylistPlay, "Играть следующим") { Playback.playNext(t); close() }
                MenuItem(Icons.AutoMirrored.Rounded.QueueMusic, "Добавить в очередь") { Playback.addToQueue(t); close() }
            }
            MenuItem(Icons.Rounded.Waves, "Волна по треку") { Playback.startTrackWave(t); close() }
            val isLiked = t.id in liked
            MenuItem(
                if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                if (isLiked) "Убрать из «Мне нравится»" else "Мне нравится",
            ) { Playback.toggleLike(t); close() }
            MenuItem(Icons.AutoMirrored.Rounded.PlaylistAdd, "Добавить в плейлист") { pickPlaylist = true }
            when {
                t.id in pinned || (t.id in downloaded && t.id !in liked) ->
                    MenuItem(Icons.Rounded.Delete, "Удалить с телефона") { Playback.removeDownloads(listOf(t)); close() }
                t.id in downloaded -> MenuItem(Icons.Rounded.DownloadDone, "Скачан (из «Мне нравится»)") { close() }
                else -> MenuItem(Icons.Rounded.Download, "Скачать") { Playback.downloadTracks(listOf(t)); close() }
            }
            val saveFiles = rememberSaveFiles()
            MenuItem(Icons.Rounded.Save, "Сохранить в «Музыку» (${Prefs.saveFormatShort})") {
                saveFiles(listOf(t)); close()
            }
            t.albumId?.let { album ->
                MenuItem(Icons.Rounded.Album, "К альбому") {
                    onNavigate(); Nav.push(Screen.AlbumS(album, "")); close()
                }
            }
            if (t.artistList.isNotEmpty()) MenuItem(Icons.Rounded.Person, if (t.artistList.size > 1) "К исполнителям" else "К исполнителю") {
                if (t.artistList.size == 1) {
                    onNavigate(); Nav.push(Screen.ArtistS(t.artistList[0].id, t.artistList[0].name)); close()
                } else pickArtist = t
            }
            MenuItem(Icons.Rounded.Share, "Поделиться") {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "${t.artists} — ${t.title}\n${t.shareUrl}")
                ctx.startActivity(Intent.createChooser(send, "Поделиться треком"))
                close()
            }
        }
    }
}

@Composable
fun MenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(label)
    }
}

@Composable
fun PlaylistPickerSheet(t: Track, onDone: () -> Unit) {
    val (lists, err, retry) = rememberLoad("mine-pick") { Playback.api.myPlaylists(Prefs.uid) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDone) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(
                "Добавить в плейлист", Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
            )
            when {
                lists == null || busy -> Box(Modifier.fillMaxWidth().height(160.dp)) { Loading(err, retry) }
                lists.isEmpty() -> Text("Плейлистов нет", Modifier.padding(20.dp))
                else -> LazyColumn(Modifier.fillMaxWidth().height(420.dp)) {
                    itemsIndexed(lists) { _, p ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                busy = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { Playback.api.addTracksToPlaylist(p.uid, p.kind, listOf(t)) }
                                        Playback.messages.emit("Добавлен в «${p.title}»")
                                    } catch (e: Exception) {
                                        Playback.messages.emit(Playback.errText(e))
                                    }
                                    onDone()
                                }
                            }.padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Cover(p.coverUrl, Modifier.size(44.dp))
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${p.trackCount} треков", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------- Очередь ----------------

private class QEntry(val uid: Long, val index: Int, val track: Track)

/**
 * Очередь: сверху текущий трек, ниже — что играет дальше. Тап — включить,
 * за «≡» — перетащить, свайп влево — убрать.
 */
@Composable
fun QueueSheet(onDismiss: () -> Unit) {
    val version by Playback.queueVersion.collectAsState()
    val entries = remember { mutableStateListOf<QEntry>() }
    var nextUid by remember { mutableStateOf(0L) }
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragPos by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { 64.dp.toPx() }

    LaunchedEffect(version) {
        if (dragFrom >= 0) return@LaunchedEffect
        entries.clear()
        Playback.queue().forEach { (i, t) -> entries += QEntry(nextUid++, i, t) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f)) {
            Text(
                "Очередь", Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            )
            Text(
                if (entries.size > 1) "Дальше ${entries.size - 1} треков" else "Дальше ничего нет",
                Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(entries, key = { _, e -> e.uid }) { pos, e ->
                    val isCurrent = pos == 0
                    val dragging = pos == dragPos
                    val row: @Composable () -> Unit = {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .zIndex(if (dragging) 1f else 0f)
                                .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                                .background(
                                    if (dragging) MaterialTheme.colorScheme.surfaceVariant
                                    else MaterialTheme.colorScheme.surfaceContainerLow,
                                )
                                .clickable(enabled = !isCurrent) { Playback.playQueueIndex(e.index) }
                                .padding(start = 20.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Cover(e.track.coverUrl, Modifier.size(44.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(
                                    e.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                )
                                Text(
                                    e.track.artists, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!isCurrent) Box(
                                Modifier.size(48.dp).pointerInput(e.uid) {
                                    detectDragGestures(
                                        onDragStart = {
                                            dragFrom = entries.indexOfFirst { it.uid == e.uid }
                                            dragPos = dragFrom
                                            dragOffset = 0f
                                        },
                                        onDragEnd = {
                                            val from = dragFrom
                                            val to = dragPos
                                            dragFrom = -1; dragPos = -1; dragOffset = 0f
                                            if (from > 0 && to > 0 && from != to) Playback.moveInQueue(from, to)
                                        },
                                        onDragCancel = { dragFrom = -1; dragPos = -1; dragOffset = 0f },
                                    ) { change, d ->
                                        change.consume()
                                        dragOffset += d.y
                                        // Перешли за середину соседа — меняемся с ним местами.
                                        while (dragOffset > rowPx / 2 && dragPos < entries.size - 1) {
                                            entries.add(dragPos + 1, entries.removeAt(dragPos)); dragPos++; dragOffset -= rowPx
                                        }
                                        while (dragOffset < -rowPx / 2 && dragPos > 1) {
                                            entries.add(dragPos - 1, entries.removeAt(dragPos)); dragPos--; dragOffset += rowPx
                                        }
                                    }
                                },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Rounded.DragHandle, "Перетащить", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                    if (isCurrent || dragFrom >= 0) row() else {
                        val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
                            if (v == SwipeToDismissBoxValue.EndToStart) {
                                Playback.removeFromQueue(e.index); true
                            } else false
                        })
                        SwipeToDismissBox(
                            state = state,
                            enableDismissFromStartToEnd = false,
                            backgroundContent = {
                                Box(
                                    Modifier.fillMaxSize().background(Color(0xFF8B1E2D)).padding(end = 24.dp),
                                    contentAlignment = Alignment.CenterEnd,
                                ) { Icon(Icons.Rounded.Delete, "Убрать", tint = Color.White) }
                            },
                        ) { row() }
                    }
                }
            }
        }
    }
}

// ---------------- Скачивание списка ----------------

/** Кнопка «скачать альбом/плейлист»: показывает прогресс и позволяет удалить скачанное. */
@Composable
fun DownloadListButton(list: List<Track>) {
    val downloaded by Playback.downloadedIds.collectAsState()
    val pinned by Playback.pinned.collectAsState()
    val avail = list.filter { it.available }
    if (avail.isEmpty()) return
    val done = avail.count { it.id in downloaded }
    val requested = avail.all { it.id in pinned || it.id in downloaded }
    IconButton(onClick = {
        if (done == avail.size || requested) Playback.removeDownloads(avail) else Playback.downloadTracks(avail)
    }) {
        when {
            done == avail.size -> Icon(Icons.Rounded.DownloadDone, "Удалить с телефона", tint = MaterialTheme.colorScheme.primary)
            requested -> Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = { done / avail.size.toFloat() }, modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
            }
            else -> Icon(Icons.Rounded.Download, "Скачать")
        }
    }
}

// ---------------- Сохранение в «Музыку» ----------------

/** Сохранить треки файлами в «Музыка/Волна»; на Android 8–9 сначала спросит доступ к памяти. */
@Composable
fun rememberSaveFiles(playlistTitle: String? = null): (List<Track>) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<List<Track>?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        pending?.let { if (ok) doSave(playlistTitle, it) else Playback.messages.tryEmit("Без доступа к памяти сохранить не получится") }
        pending = null
    }
    return { list ->
        if (Build.VERSION.SDK_INT < 29 &&
            ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pending = list
            ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else doSave(playlistTitle, list)
    }
}

private fun doSave(playlistTitle: String?, list: List<Track>) =
    if (playlistTitle != null) Saver.savePlaylist(playlistTitle, list) else Saver.save(list)

/**
 * Кнопка «Сохранить в Музыку» для альбома или плейлиста. С [playlistTitle] треки
 * сохраняются отдельной папкой «Музыка/Волна/<название плейлиста>».
 */
@Composable
fun SaveListButton(list: List<Track>, playlistTitle: String? = null) {
    val avail = list.filter { it.available }
    if (avail.isEmpty()) return
    val progress by Saver.progress.collectAsState()
    val saveFiles = rememberSaveFiles(playlistTitle)
    var confirm by remember { mutableStateOf(false) }
    IconButton(onClick = { confirm = true }) {
        val p = progress
        if (p != null) Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(progress = { p.first / p.second.coerceAtLeast(1).toFloat() }, modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
        } else Icon(Icons.Rounded.Save, "Сохранить в «Музыку»")
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(if (playlistTitle != null) "Сохранить плейлист в «Музыку»?" else "Сохранить в «Музыку»?") },
            text = {
                Text(
                    "${avail.size} ${plural(avail.size, "трек", "трека", "треков")} в папку «Музыка/${Saver.FOLDER}" + (playlistTitle?.let { "/$it" } ?: "") + "». " +
                        (if (Prefs.saveFormat == SaveFormat.AUTO) "Формат «Авто»: сейчас " else "Формат ") +
                        (if (Prefs.saveFlac) "FLAC (если у трека нет FLAC — MP3), около 30 МБ на трек"
                        else "MP3 320 кбит/с, около 8 МБ на трек") +
                        ", всего до ${fmtSize(avail.size * (if (Prefs.saveFlac) 30L else 8L) * 1024 * 1024)}. " +
                        "Уже сохранённые треки повторно не качаются. Формат меняется в настройках.",
                )
            },
            confirmButton = { TextButton(onClick = { confirm = false; saveFiles(avail) }) { Text("Сохранить") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
        )
    }
}

private fun plural(n: Int, one: String, few: String, many: String): String {
    val m10 = n % 10; val m100 = n % 100
    return when {
        m10 == 1 && m100 != 11 -> one
        m10 in 2..4 && m100 !in 12..14 -> few
        else -> many
    }
}

// ---------------- Без сети ----------------

@Composable
fun OfflineBanner() {
    val online by Playback.online.collectAsState()
    val manual by Playback.offlineMode.collectAsState()
    if (online) return
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF3A2E12))
            .clickable(enabled = manual) { Playback.setOfflineMode(false) }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.CloudOff, null, Modifier.size(16.dp), tint = Color(0xFFFFD27A))
        Spacer(Modifier.width(8.dp))
        Text(
            if (manual) "Офлайн-режим — нажмите, чтобы выключить"
            else "Нет сети — играет только скачанное и сохранённое в кэше",
            style = MaterialTheme.typography.labelMedium, color = Color(0xFFFFD27A),
        )
    }
}

// ---------------- Цвета под обложку ----------------

object Accent {
    val default = Color(0xFFB39DFF)
    var color by mutableStateOf(default)
    var enabled by mutableStateOf(true)
}

/**
 * Достаёт из обложки яркий цвет и делает его акцентом интерфейса. Цвет осветляется,
 * чтобы читаться на тёмном фоне.
 */
@Composable
fun CoverAccentEffect(url: String?) {
    val ctx = LocalContext.current
    LaunchedEffect(url, Accent.enabled) {
        if (url == null || !Accent.enabled) { Accent.color = Accent.default; return@LaunchedEffect }
        val c = withContext(Dispatchers.IO) {
            runCatching {
                val req = ImageRequest.Builder(ctx).data(url).size(128).allowHardware(false).build()
                val res = SingletonImageLoader.get(ctx).execute(req) as? SuccessResult ?: return@runCatching null
                val p = Palette.from(res.image.toBitmap()).generate()
                val rgb = (p.vibrantSwatch ?: p.lightVibrantSwatch ?: p.mutedSwatch ?: p.dominantSwatch)?.rgb
                    ?: return@runCatching null
                val hsl = FloatArray(3)
                ColorUtils.colorToHSL(rgb, hsl)
                hsl[1] = hsl[1].coerceIn(0.35f, 0.85f)
                hsl[2] = hsl[2].coerceIn(0.68f, 0.8f)
                Color(ColorUtils.HSLToColor(hsl))
            }.getOrNull()
        }
        Accent.color = c ?: Accent.default
    }
}

@Composable
fun animatedAccent(): Color = animateColorAsState(Accent.color, tween(700), label = "accent").value

/** Тёмный текст на акцентном цвете. */
fun onAccent(c: Color): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(c.toArgb(), hsl)
    hsl[2] = 0.14f
    return Color(ColorUtils.HSLToColor(hsl))
}
