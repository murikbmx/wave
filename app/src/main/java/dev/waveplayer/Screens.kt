@file:OptIn(ExperimentalMaterial3Api::class)

package dev.waveplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.rounded.Add
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------- Навигация внутри вкладок ----------------

sealed interface Screen {
    data class ArtistS(val id: String, val name: String) : Screen
    data class AlbumS(val id: String, val title: String) : Screen
    data class PlaylistS(val ref: PlaylistRef) : Screen
    data object HistoryS : Screen
    data object DownloadsS : Screen
}

/** Стек экранов поверх текущей вкладки (артист → альбом → …). */
object Nav {
    val stack = mutableStateListOf<Screen>()
    fun push(s: Screen) { stack.add(s) }
    fun pop() { stack.removeLastOrNull() }
    fun clear() = stack.clear()
}

@Composable
fun ScreenHost(s: Screen) {
    when (s) {
        is Screen.ArtistS -> ArtistScreen(s)
        is Screen.AlbumS -> AlbumScreen(s)
        is Screen.PlaylistS -> PlaylistScreen(s.ref)
        Screen.HistoryS -> HistoryScreen()
        Screen.DownloadsS -> DownloadsScreen()
    }
}

/** Загрузка данных экрана с индикатором и ошибкой. */
@Composable
fun <T> rememberLoad(key: Any, load: () -> T): Triple<T?, String?, () -> Unit> {
    var data by remember(key) { mutableStateOf<T?>(null) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var attempt by remember(key) { mutableStateOf(0) }
    LaunchedEffect(key, attempt) {
        error = null
        try {
            data = withContext(Dispatchers.IO) { load() }
        } catch (e: Exception) {
            error = Playback.errText(e)
        }
    }
    return Triple(data, error) { attempt++ }
}

@Composable
fun Loading(error: String?, retry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (error == null) CircularProgressIndicator()
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(error, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = retry) { Text("Повторить") }
        }
    }
}

@Composable
fun TopBar(title: String, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = Nav::pop) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад") }
        Text(
            title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

@Composable
fun SectionTitle(text: String, onMore: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (onMore != null) IconButton(onClick = onMore) { Icon(Icons.Rounded.ChevronRight, "Все") }
    }
}

/** Строка трека, подсвечивает играющий. */
@Composable
fun QueueTrackRow(t: Track, list: List<Track>, index: Int, title: String) {
    val current by Playback.current.collectAsState()
    TrackRow(t, isCurrent = current?.id == t.id) { Playback.playList(list, index, title) }
}

@Composable
fun PlayButtons(list: List<Track>, title: String) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { Playback.playList(list, 0, title) }, enabled = list.isNotEmpty()) {
            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Слушать")
        }
        OutlinedButton(onClick = { Playback.playList(list, 0, title, shuffled = true) }, enabled = list.isNotEmpty()) {
            Icon(Icons.Rounded.Shuffle, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Вперемешку")
        }
    }
}

/** Карточка с квадратной (или круглой) картинкой и подписью — для горизонтальных лент. */
@Composable
fun Tile(cover: String?, title: String, subtitle: String, round: Boolean = false, onClick: () -> Unit) {
    Column(Modifier.width(130.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(4.dp)) {
        if (round) {
            Box(
                Modifier.size(122.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Person, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                if (cover != null) AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        } else {
            Cover(cover, Modifier.size(122.dp), corner = 10.dp)
        }
        Spacer(Modifier.height(6.dp))
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        if (subtitle.isNotEmpty()) Text(
            subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun <T> TileRow(items: List<T>, content: @Composable (T) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) { items(items) { content(it) } }
}

/** Сетка плиток внутри LazyColumn: по [cols] в ряд. */
fun <T> LazyListScope.tileGrid(items: List<T>, cols: Int, key: (T) -> Any, content: @Composable (T) -> Unit) {
    val rows = items.chunked(cols.coerceAtLeast(1))
    items(rows.size, key = { "grid:" + key(rows[it].first()) }) { r ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            rows[r].forEach { Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { content(it) } }
            repeat(cols - rows[r].size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** Сколько плиток шириной ~150 dp помещается; 0 — экран узкий, лучше лента/список. */
fun gridCols(width: androidx.compose.ui.unit.Dp): Int = if (width >= 600.dp) (width / 150.dp).toInt() else 0

@Composable
fun AlbumTile(a: Album) = Tile(a.coverUrl, a.title, listOfNotNull(a.year?.toString(), a.artists.ifEmpty { null }).joinToString(" · ")) {
    Nav.push(Screen.AlbumS(a.id, a.title))
}

@Composable
fun ArtistTile(a: Artist) = Tile(a.coverUrl, a.name, "", round = true) { Nav.push(Screen.ArtistS(a.id, a.name)) }

@Composable
fun PlaylistTile(p: PlaylistRef) = Tile(p.coverUrl, p.title, p.subtitle.ifEmpty { "${p.trackCount} треков" }) {
    Nav.push(Screen.PlaylistS(p))
}

/** Если у трека несколько артистов — спрашиваем, к какому перейти. */
@Composable
fun ArtistPicker(t: Track?, onDismiss: () -> Unit) {
    if (t == null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
        title = { Text("Исполнители") },
        text = {
            Column {
                t.artistList.forEach { a ->
                    Text(
                        a.name,
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .clickable { Nav.push(Screen.ArtistS(a.id, a.name)); onDismiss() }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                    )
                }
            }
        },
    )
}

fun openArtistOf(t: Track, pick: (Track) -> Unit) {
    when (t.artistList.size) {
        0 -> Playback.messages.tryEmit("Нет данных об исполнителе")
        1 -> t.artistList[0].let { Nav.push(Screen.ArtistS(it.id, it.name)) }
        else -> pick(t)
    }
}

// ---------------- Поиск ----------------

@Composable
fun SearchTab() {
    var query by rememberSaveable { mutableStateOf("") }
    var result by remember { mutableStateOf<YandexApi.SearchResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current

    // Ищем по мере ввода, с небольшой паузой.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { result = null; error = null; return@LaunchedEffect }
        delay(400)
        loading = true
        try {
            result = withContext(Dispatchers.IO) { Playback.api.search(q) }
            error = null
        } catch (e: Exception) {
            error = Playback.errText(e)
        } finally {
            loading = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            placeholder = { Text("Треки, артисты, альбомы") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Очистить") }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        val r = result
        when {
            error != null -> Text(error!!, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            r == null -> Text(
                "Начните вводить название",
                Modifier.fillMaxWidth().padding(32.dp),
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> LazyColumn(Modifier.fillMaxSize()) {
                if (r.artists.isNotEmpty()) {
                    item { SectionTitle("Исполнители") }
                    item { TileRow(r.artists) { ArtistTile(it) } }
                }
                if (r.tracks.isNotEmpty()) {
                    item { SectionTitle("Треки") }
                    itemsIndexed(r.tracks, key = { _, t -> "t" + t.id }) { i, t ->
                        QueueTrackRow(t, r.tracks, i, "Поиск: ${query.trim()}")
                    }
                }
                if (r.albums.isNotEmpty()) {
                    item { SectionTitle("Альбомы") }
                    item { TileRow(r.albums) { AlbumTile(it) } }
                }
                if (r.playlists.isNotEmpty()) {
                    item { SectionTitle("Плейлисты") }
                    item { TileRow(r.playlists) { PlaylistTile(it) } }
                }
                if (r.artists.isEmpty() && r.tracks.isEmpty() && r.albums.isEmpty() && r.playlists.isEmpty()) {
                    item { Text("Ничего не найдено", Modifier.padding(16.dp)) }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

// ---------------- Медиатека ----------------

@Composable
fun LibraryTab() {
    val (personal, _, _) = rememberLoad("personal") { Playback.api.personalPlaylists() }
    val plVersion by MyPlaylists.version.collectAsState()
    val (mine, mineErr, retry) = rememberLoad("mine" to plVersion) { Playback.api.myPlaylists(Prefs.uid) }
    var creating by remember { mutableStateOf(false) }
    if (creating) CreatePlaylistDialog { creating = false }
    val history by Playback.history.collectAsState()
    val downloaded by Playback.downloadedIds.collectAsState()

    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val cols = gridCols(maxWidth)
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Text(
                "Медиатека", Modifier.padding(16.dp),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
            )
        }
        item {
            LibraryLink(Icons.Rounded.History, "История", "${history.size} треков") { Nav.push(Screen.HistoryS) }
            LibraryLink(Icons.Rounded.DownloadDone, "Скачанное", "${downloaded.size} треков") { Nav.push(Screen.DownloadsS) }
        }
        if (!personal.isNullOrEmpty()) {
            item { SectionTitle("Собрано для вас") }
            item { TileRow(personal) { PlaylistTile(it) } }
        }
        item { SectionTitle("Мои плейлисты") }
        item { LibraryLink(Icons.Rounded.Add, "Создать плейлист", "Название — и сразу отмечайте треки") { creating = true } }
        when {
            mine == null -> item { Box(Modifier.fillMaxWidth().height(120.dp)) { Loading(mineErr, retry) } }
            mine.isEmpty() -> item { }
            else -> if (cols > 0) tileGrid(mine, cols, { "${it.uid}:${it.kind}" }) { PlaylistTile(it) }
            else items(mine, key = { "${it.uid}:${it.kind}" }) { p ->
                Row(
                    Modifier.fillMaxWidth().clickable { Nav.push(Screen.PlaylistS(p)) }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(p.coverUrl, Modifier.size(52.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Text(
                            "${p.trackCount} треков", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
    }
}

@Composable
fun LibraryLink(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------- Артист, альбом, плейлист ----------------

@Composable
fun ArtistScreen(s: Screen.ArtistS) {
    val (page, err, retry) = rememberLoad(s) { Playback.api.artist(s.id) }
    var allTracks by remember(s) { mutableStateOf<List<Track>?>(null) }
    val scope = rememberCoroutineScope()
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val cols = gridCols(maxWidth)
    Column(Modifier.fillMaxSize()) {
        TopBar(page?.artist?.name ?: s.name)
        if (page == null) { Loading(err, retry); return@Column }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(160.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Person, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                        page.artist.coverUrl?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(page.artist.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
            }
            val shown = allTracks ?: page.popular
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = {
                        // «Слушать» играет все треки артиста, а не только 10 популярных.
                        scope.launch {
                            val list = allTracks ?: runCatching { withContext(Dispatchers.IO) { Playback.api.artistTracks(s.id) } }
                                .getOrNull()?.also { allTracks = it } ?: page.popular
                            Playback.playList(list, 0, page.artist.name)
                        }
                    }) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Слушать")
                    }
                    OutlinedButton(onClick = {
                        scope.launch {
                            val list = allTracks ?: runCatching { withContext(Dispatchers.IO) { Playback.api.artistTracks(s.id) } }
                                .getOrNull()?.also { allTracks = it } ?: page.popular
                            Playback.playList(list, 0, page.artist.name, shuffled = true)
                        }
                    }) {
                        Icon(Icons.Rounded.Shuffle, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Вперемешку")
                    }
                }
                OutlinedButton(
                    onClick = { Playback.startArtistWave(page.artist) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    Icon(androidx.compose.material.icons.Icons.Rounded.Waves, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Волна по артисту")
                }
            }
            item { SectionTitle(if (allTracks == null) "Популярные треки" else "Все треки") }
            itemsIndexed(shown, key = { _, t -> "t" + t.id }) { i, t -> QueueTrackRow(t, shown, i, page.artist.name) }
            if (allTracks == null) item {
                TextButton(onClick = {
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { Playback.api.artistTracks(s.id) } }
                            .onSuccess { allTracks = it }
                            .onFailure { Playback.messages.tryEmit(Playback.errText(it)) }
                    }
                }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Все треки") }
            }
            if (page.albums.isNotEmpty()) {
                item { SectionTitle("Альбомы") }
                if (cols > 0) tileGrid(page.albums, cols, { it.id }) { AlbumTile(it) }
                else item { TileRow(page.albums) { AlbumTile(it) } }
            }
            if (page.similar.isNotEmpty()) {
                item { SectionTitle("Похожие") }
                item { TileRow(page.similar) { ArtistTile(it) } }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
    }
}

@Composable
fun AlbumScreen(s: Screen.AlbumS) {
    val (data, err, retry) = rememberLoad(s) { Playback.api.album(s.id) }
    Column(Modifier.fillMaxSize()) {
        TopBar(data?.first?.title ?: s.title) { data?.second?.let { SaveListButton(it); DownloadListButton(it) } }
        if (data == null) { Loading(err, retry); return@Column }
        val (album, tracks) = data
        LazyColumn(Modifier.fillMaxSize()) {
            item { Header(album.coverUrl, album.title, listOfNotNull(album.artists.ifEmpty { null }, album.year?.toString()).joinToString(" · ")) }
            item { PlayButtons(tracks, album.title) }
            itemsIndexed(tracks, key = { _, t -> "t" + t.id }) { i, t -> QueueTrackRow(t, tracks, i, album.title) }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
fun PlaylistScreen(p: PlaylistRef) {
    var reload by remember(p) { mutableStateOf(0) }
    val (tracks, err, retry) = rememberLoad(p to reload) { Playback.api.playlistTracks(p.uid, p.kind) }
    val mine = MyPlaylists.isMine(p)
    Column(Modifier.fillMaxSize()) {
        TopBar(p.title) {
            tracks?.let { SaveListButton(it, playlistTitle = p.title); DownloadListButton(it) }
            if (mine) DeletePlaylistButton(p)
        }
        if (tracks == null) { Loading(err, retry); return@Column }
        LazyColumn(Modifier.fillMaxSize()) {
            item { Header(tracks.firstOrNull()?.coverUrl ?: p.coverUrl, p.title, p.subtitle.ifEmpty { "${tracks.size} треков" }) }
            if (tracks.isNotEmpty()) item { PlayButtons(tracks, p.title) }
            if (mine) item { MyPlaylistControls(p, tracks) { reload++ } }
            itemsIndexed(tracks, key = { i, t -> "$i:${t.id}" }) { i, t -> QueueTrackRow(t, tracks, i, p.title) }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
fun Header(cover: String?, title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(cover, Modifier.size(200.dp), corner = 16.dp)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (subtitle.isNotEmpty()) Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

// ---------------- История и скачанное ----------------

@Composable
fun HistoryScreen() {
    val history by Playback.history.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar("История") {
            if (history.isNotEmpty()) TextButton(onClick = { confirm = true }) { Text("Очистить") }
        }
        if (history.isEmpty()) {
            Text("Здесь появятся прослушанные треки", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(history, key = { _, t -> t.id }) { i, t -> QueueTrackRow(t, history, i, "История") }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Очистить историю?") },
        confirmButton = { TextButton(onClick = { Playback.clearHistory(); confirm = false }) { Text("Очистить") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
    )
}

@Composable
fun DownloadsScreen() {
    val downloaded by Playback.downloadedIds.collectAsState()
    val likes by Playback.likes.collectAsState()
    val pinned by Playback.pinned.collectAsState()
    val list = remember(downloaded, likes, pinned) { Playback.downloadedTracks() }
    val pending = remember(downloaded, pinned) { Playback.pendingPinned() }
    val total = remember(list) { list.sumOf { Playback.downloadedSize(it.id) } }
    var confirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        TopBar("Скачанное") {
            if (list.isNotEmpty()) TextButton(onClick = { confirm = true }) { Text("Удалить все") }
        }
        Text(
            "${list.size} треков · ${fmtSize(total)} · играют без интернета" +
                if (pending > 0) "\nВ очереди на скачивание: $pending" else "",
            Modifier.padding(horizontal = 16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PlayButtons(list, "Скачанное")
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(list, key = { _, t -> t.id }) { i, t -> QueueTrackRow(t, list, i, "Скачанное") }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Удалить скачанные треки?") },
        text = { Text("Автоскачивание «Мне нравится» тоже выключится — включить можно в настройках.") },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                scope.launch { Playback.setDownloadLikes(false); Playback.clearDownloads() }
            }) { Text("Удалить") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
    )
}

// ---------------- Настройки волны ----------------

private val MOODS = listOf("all" to "Любое", "active" to "Бодрое", "fun" to "Весёлое", "calm" to "Спокойное", "sad" to "Грустное")
private val DIVERSITY = listOf("default" to "Обычная", "favorite" to "Любимое", "discover" to "Незнакомое", "popular" to "Популярное")
private val LANGUAGES = listOf("any" to "Любой", "russian" to "Русский", "not-russian" to "Иностранный")

@Composable
fun WaveSettingsSheet(onDismiss: () -> Unit) {
    val settings by Playback.waveSettings.collectAsState()
    LaunchedEffect(Unit) { if (settings == null) Playback.loadWaveSettings() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text("Настроить волну", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            val w = settings
            if (w == null) {
                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                return@Column
            }
            ChipGroup("Характер", DIVERSITY, w.diversity) { Playback.applyWaveSettings(w.copy(diversity = it)) }
            ChipGroup("Настроение", MOODS, w.mood) { Playback.applyWaveSettings(w.copy(mood = it)) }
            ChipGroup("Язык", LANGUAGES, w.language) { Playback.applyWaveSettings(w.copy(language = it)) }
            Spacer(Modifier.height(8.dp))
            Text(
                "Настройки сохраняются в аккаунте Яндекса. Следующие треки подберутся заново сразу.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChipGroup(title: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Text(title, Modifier.padding(top = 16.dp, bottom = 4.dp), fontWeight = FontWeight.Medium)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(selected = selected == value, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

// ---------------- Таймер сна ----------------

@Composable
fun SleepTimerSheet(onDismiss: () -> Unit) {
    val at by Playback.sleepAt.collectAsState()
    val afterTrack by Playback.sleepAfterTrack.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bedtime, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Таймер сна", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            val status = sleepStatus(at, afterTrack)
            if (status != null) Text(status, Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            listOf(5, 15, 30, 45, 60, 90).forEach { m ->
                Text(
                    "Через $m мин",
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable { Playback.sleepIn(m); onDismiss() }.padding(vertical = 12.dp, horizontal = 8.dp),
                )
            }
            Text(
                "После этого трека",
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .clickable { Playback.sleepAfterCurrent(); onDismiss() }.padding(vertical = 12.dp, horizontal = 8.dp),
            )
            if (status != null) TextButton(onClick = { Playback.cancelSleep(); onDismiss() }) {
                Text("Выключить таймер", color = MaterialTheme.colorScheme.secondary)
            }
            Text(
                "За 30 секунд до остановки музыка плавно затихает.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** «Остановится через 12:30» — обновляется каждую секунду. */
@Composable
fun sleepStatus(at: Long?, afterTrack: Boolean): String? {
    var now by remember { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(at) {
        while (at != null) { now = android.os.SystemClock.elapsedRealtime(); delay(1000) }
    }
    return when {
        afterTrack -> "Остановится после этого трека"
        at != null -> "Остановится через ${fmtTime(at - now)}"
        else -> null
    }
}

// ---------------- Текст песни ----------------

/**
 * Текст на месте обложки. Синхронный — текущая строка подсвечена и держится по центру,
 * тап по строке перематывает к ней.
 */
@Composable
fun LyricsView(t: Track, modifier: Modifier) {
    val (lines, err, retry) = rememberLoad(t.id) { Playback.api.lyrics(t.id, synced = true) ?: emptyList() }
    // Своя частая выборка позиции: общий прогресс плеера обновляется раз в 500 мс, для строк это заметно поздно.
    var positionMs by remember { mutableLongStateOf(Playback.player.currentPosition) }
    LaunchedEffect(Unit) {
        while (true) {
            positionMs = Playback.player.currentPosition
            delay(150)
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            lines == null -> if (err == null) CircularProgressIndicator() else TextButton(onClick = retry) { Text("Не загрузился текст — повторить") }
            lines.isEmpty() -> Text("У этого трека нет текста", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                val synced = lines.first().timeMs != null
                val active by remember(lines) {
                    derivedStateOf { if (!synced) -1 else lines.indexOfLast { (it.timeMs ?: 0) <= positionMs + 300 } }
                }
                val state = rememberLazyListState()
                LaunchedEffect(active) {
                    if (active < 0) return@LaunchedEffect
                    fun item() = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == active }
                    // Строка далеко (перемотка) — сначала прыжок к ней, дальше плавно к центру.
                    if (item() == null) state.scrollToItem(active)
                    val it = item() ?: return@LaunchedEffect
                    val info = state.layoutInfo
                    val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
                    state.animateScrollBy(
                        (it.offset + it.size / 2 - center).toFloat(),
                        tween(durationMillis = 600, easing = FastOutSlowInEasing),
                    )
                }
                LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 24.dp)) {
                    itemsIndexed(lines) { i, l ->
                        val isActive = i == active
                        val color by animateColorAsState(
                            when {
                                !synced -> Color.White.copy(alpha = 0.9f)
                                isActive -> Color.White
                                else -> Color.White.copy(alpha = 0.35f)
                            },
                            tween(durationMillis = 400),
                            label = "lyricColor",
                        )
                        val scale by animateFloatAsState(
                            if (!synced || isActive) 1f else 0.94f,
                            tween(durationMillis = 400, easing = FastOutSlowInEasing),
                            label = "lyricScale",
                        )
                        Text(
                            l.text.ifBlank { "♪" },
                            style = if (synced) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                            fontWeight = if (synced) FontWeight.Bold else FontWeight.Normal,
                            color = color,
                            modifier = Modifier.fillMaxWidth()
                                .graphicsLayer {
                                    scaleX = scale; scaleY = scale
                                    transformOrigin = TransformOrigin(0f, 0.5f)
                                }
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = synced) { l.timeMs?.let { Playback.player.seekTo(it) } }
                                .padding(vertical = if (synced) 6.dp else 2.dp, horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
