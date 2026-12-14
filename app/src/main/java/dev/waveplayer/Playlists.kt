@file:OptIn(ExperimentalMaterial3Api::class)

package dev.waveplayer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Свои плейлисты: создание, добавление треков пачкой, удаление. */
object MyPlaylists {
    /** Меняется после правок — списки плейлистов перезагружаются. */
    val version = MutableStateFlow(0)

    /** Плейлист, для которого сразу после создания открыть выбор треков. */
    var openPickerFor: String? = null

    fun key(p: PlaylistRef) = "${p.uid}:${p.kind}"
    fun isMine(p: PlaylistRef) = p.uid == Prefs.uid
}

/** Окно «Новый плейлист»: имя → создаём → открываем плейлист и сразу выбор треков. */
@Composable
fun CreatePlaylistDialog(onDismiss: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun create() {
        val name = title.trim()
        if (name.isEmpty() || busy) return
        busy = true
        scope.launch {
            try {
                val p = withContext(Dispatchers.IO) { Playback.api.createPlaylist(Prefs.uid, name) }
                MyPlaylists.version.value++
                MyPlaylists.openPickerFor = MyPlaylists.key(p)
                onDismiss()
                Nav.push(Screen.PlaylistS(p))
            } catch (e: Exception) {
                busy = false
                Playback.messages.emit(Playback.errText(e))
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Новый плейлист") },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(100) },
                label = { Text("Название") },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { create() }),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = ::create, enabled = title.isNotBlank() && !busy) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Создать")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Отмена") } },
    )
}

/** Кнопки своего плейлиста: «Добавить треки» и удаление. [onChanged] — перезагрузить треки. */
@Composable
fun MyPlaylistControls(p: PlaylistRef, tracks: List<Track>, onChanged: () -> Unit) {
    var picker by remember(p) { mutableStateOf(MyPlaylists.openPickerFor == MyPlaylists.key(p)) }
    LaunchedEffect(p) { if (MyPlaylists.openPickerFor == MyPlaylists.key(p)) MyPlaylists.openPickerFor = null }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        FilledTonalButton(onClick = { picker = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Добавить треки")
        }
        if (tracks.isEmpty()) {
            Text(
                "Плейлист пуст. Нажмите «Добавить треки» и отметьте нужные из «Мне нравится», истории или поиска.",
                Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (picker) {
        TrackPickerSheet(
            title = p.title,
            already = tracks.map { it.id }.toSet(),
            onDismiss = { picker = false },
        ) { chosen ->
            picker = false
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { Playback.api.addTracksToPlaylist(p.uid, p.kind, chosen) }
                    Playback.messages.emit("Добавлено в «${p.title}»: ${chosen.size}")
                    MyPlaylists.version.value++
                    onChanged()
                } catch (e: Exception) {
                    Playback.messages.emit(Playback.errText(e))
                }
            }
        }
    }
}

/** Кнопка удаления своего плейлиста (в шапке). */
@Composable
fun DeletePlaylistButton(p: PlaylistRef) {
    var confirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    IconButton(onClick = { confirm = true }) { Icon(Icons.Rounded.Delete, "Удалить плейлист") }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Удалить плейлист?") },
            text = { Text("«${p.title}» будет удалён из вашей медиатеки на Яндекс Музыке. Сами треки и лайки останутся.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { Playback.api.deletePlaylist(p.uid, p.kind) }
                            MyPlaylists.version.value++
                            Playback.messages.emit("Плейлист «${p.title}» удалён")
                            Nav.pop()
                        } catch (e: Exception) {
                            Playback.messages.emit(Playback.errText(e))
                        }
                    }
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
        )
    }
}

private enum class PickSource(val label: String) { LIKES("Мне нравится"), HISTORY("История"), SEARCH("Поиск") }

/**
 * Выбор треков тапом: отмечаете сколько угодно треков из «Мне нравится», истории
 * или поиска — и добавляете одной кнопкой. Уже добавленные помечены и не выбираются.
 */
@Composable
fun TrackPickerSheet(title: String, already: Set<String>, onDismiss: () -> Unit, onAdd: (List<Track>) -> Unit) {
    val likes by Playback.likes.collectAsState()
    val history by Playback.history.collectAsState()
    var source by remember { mutableStateOf(PickSource.LIKES) }
    var query by remember { mutableStateOf("") }
    val chosen = remember { mutableStateListOf<Track>() }
    val chosenIds = chosen.map { it.id }.toSet()

    var found by remember { mutableStateOf<List<Track>?>(emptyList()) }
    LaunchedEffect(source, query) {
        if (source != PickSource.SEARCH) return@LaunchedEffect
        val q = query.trim()
        if (q.length < 2) { found = emptyList(); return@LaunchedEffect }
        delay(400) // ждём, пока допечатают
        found = null
        found = runCatching { withContext(Dispatchers.IO) { Playback.api.search(q).tracks } }.getOrDefault(emptyList())
    }

    val list: List<Track>? = when (source) {
        PickSource.LIKES -> likes.filtered(query)
        PickSource.HISTORY -> history.distinctBy { it.id }.filtered(query)
        PickSource.SEARCH -> found
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
            Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Добавить треки", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "в «$title» · тап — отметить", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Закрыть") }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PickSource.entries.forEach { s ->
                    FilterChip(selected = source == s, onClick = { source = s }, label = { Text(s.label) })
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Очистить") } },
                placeholder = { Text(if (source == PickSource.SEARCH) "Найти на Яндекс Музыке" else "Фильтр по названию или исполнителю") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    list.isEmpty() -> Text(
                        when {
                            source == PickSource.SEARCH && query.trim().length < 2 -> "Введите название трека или исполнителя"
                            query.isNotBlank() -> "Ничего не нашлось"
                            else -> "Здесь пока пусто"
                        },
                        Modifier.align(Alignment.Center).padding(24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> LazyColumn(Modifier.fillMaxWidth()) {
                        items(list, key = { it.id }) { t ->
                            val inPlaylist = t.id in already
                            val selected = t.id in chosenIds
                            val enabled = t.available && !inPlaylist
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = enabled) {
                                        if (selected) chosen.removeAll { it.id == t.id } else chosen.add(t)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                                    .alpha(if (enabled) 1f else 0.45f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Cover(t.coverUrl, Modifier.size(48.dp))
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                    Text(
                                        t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Unspecified,
                                    )
                                    Text(
                                        if (inPlaylist) "Уже в плейлисте · ${t.artists}" else t.artists,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                when {
                                    inPlaylist -> Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    selected -> Icon(Icons.Rounded.CheckCircle, "Отмечен", tint = MaterialTheme.colorScheme.primary)
                                    else -> Icon(Icons.Rounded.RadioButtonUnchecked, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (chosen.isNotEmpty()) TextButton(onClick = { chosen.clear() }) { Text("Сбросить") }
                Spacer(Modifier.weight(1f))
                Button(onClick = { onAdd(chosen.toList()) }, enabled = chosen.isNotEmpty()) {
                    Text(if (chosen.isEmpty()) "Отметьте треки" else "Добавить ${chosen.size}")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

private fun List<Track>.filtered(q: String): List<Track> {
    val s = q.trim()
    if (s.isEmpty()) return this
    return filter { it.title.contains(s, ignoreCase = true) || it.artists.contains(s, ignoreCase = true) }
}
