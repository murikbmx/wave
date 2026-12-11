@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.waveplayer

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.media.audiofx.LoudnessEnhancer
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow
import java.io.File
import java.io.IOException

/** Единый плеер приложения: живёт всё время работы процесса, им пользуются и UI, и сервис. */
object Playback {
    enum class Source { NONE, WAVE, LIKES, QUEUE }

    lateinit var api: YandexApi
        private set
    lateinit var player: ExoPlayer
        private set
    private lateinit var cache: SimpleCache
    private lateinit var dataSourceFactory: CacheDataSource.Factory
    /** Скачанные лайки: отдельное хранилище, не вытесняется кэшем и не чистится вместе с ним. */
    private lateinit var downloads: SimpleCache
    private lateinit var resolving: ResolvingDataSource.Factory

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val loggedIn = MutableStateFlow(false)
    val source = MutableStateFlow(Source.NONE)
    /** Название того, что играет: «Мне нравится», название альбома, плейлиста… */
    val sourceTitle = MutableStateFlow("")
    val waveSettings = MutableStateFlow<YandexApi.WaveSettings?>(null)
    /** Таймер сна: момент остановки (elapsedRealtime) или null. */
    val sleepAt = MutableStateFlow<Long?>(null)
    /** Остановить после текущего трека. */
    val sleepAfterTrack = MutableStateFlow(false)
    val history = MutableStateFlow<List<Track>>(emptyList())
    val current = MutableStateFlow<Track?>(null)
    val isPlaying = MutableStateFlow(false)
    val isBuffering = MutableStateFlow(false)
    val shuffle = MutableStateFlow(false)
    val likes = MutableStateFlow<List<Track>>(emptyList())
    val likedIds = MutableStateFlow<Set<String>>(emptySet())
    val likesLoading = MutableStateFlow(false)
    val waveLoading = MutableStateFlow(false)
    val downloadedIds = MutableStateFlow<Set<String>>(emptySet())
    val downloadingId = MutableStateFlow<String?>(null)
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private val known = HashMap<String, Track>()
    private var waveBatchId: String? = null
    private var lastTrack: Track? = null
    private var lastIndex = -1
    private var startedAt = 0L
    private var errorsInRow = 0
    private var moreJob: Job? = null
    private var prefetchJob: Job? = null
    @Volatile private var prefetchWriter: CacheWriter? = null
    @Volatile private var downloadWriter: CacheWriter? = null
    private var downloadJob: Job? = null
    /** Только что лайкнутые — качаются первыми и в любой сети. */
    private val urgentDownloads = LinkedHashSet<String>()
    /** Не скачались в этом запуске (нет прав, ошибка) — не пытаемся снова до перезапуска. */
    private val failedDownloads = HashSet<String>()
    private lateinit var historyFile: File
    private var enhancer: LoudnessEnhancer? = null
    private var enhancerSession = C.AUDIO_SESSION_ID_UNSET
    /** Переход к следующему треку сделали мы сами (обрезали тишину в конце) — для волны это «дослушал». */
    private var autoAdvance = false
    private var sleepJob: Job? = null

    fun init(ctx: Context) {
        api = YandexApi { Prefs.token }
        val db = StandaloneDatabaseProvider(ctx)
        cache = SimpleCache(
            File(ctx.filesDir, "audio-cache"),
            LeastRecentlyUsedCacheEvictor(Prefs.cacheSizeMb * 1024 * 1024),
            db,
        )
        downloads = SimpleCache(File(ctx.filesDir, "downloads"), NoOpCacheEvictor(), db)
        downloadedIds.value = downloads.keys.mapNotNull { k ->
            val len = ContentMetadata.getContentLength(downloads.getContentMetadata(k))
            if (len > 0 && downloads.isCached(k, 0, len)) k.substringBefore('@')
            else { runCatching { downloads.removeResource(k) }; null }
        }.toSet()

        val bandwidth = DefaultBandwidthMeter.getSingletonInstance(ctx)
        Prefs.bandwidthEstimate = { bandwidth.bitrateEstimate }

        // ym://<id>[?q=КАЧЕСТВО] превращается в настоящую ссылку только когда трека нет в кэше.
        resolving = ResolvingDataSource.Factory(
            DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true),
        ) { spec ->
            if (spec.uri.scheme == "ym") {
                try {
                    val q = spec.uri.getQueryParameter("q")
                        ?.let { runCatching { Quality.valueOf(it) }.getOrNull() }
                        ?: Prefs.effectiveQuality
                    spec.withUri(Uri.parse(api.streamUrl(spec.uri.host!!, q)))
                } catch (e: IOException) {
                    throw e
                } catch (e: Exception) {
                    throw IOException(e.message, e)
                }
            } else spec
        }
        val cached = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(resolving)
            .setCacheKeyFactory { spec -> cacheKey(spec.uri.host ?: spec.uri.toString()) }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // Сначала ищем среди скачанных (только чтение), потом в кэше, потом в сети.
        dataSourceFactory = CacheDataSource.Factory()
            .setCache(downloads)
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(cached)
            .setCacheKeyFactory { spec -> downloadedKey(spec.uri.host.orEmpty()) ?: "none:${spec.uri}" }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        player = ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setBandwidthMeter(bandwidth)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(listener)
        attachEnhancer(player.audioSessionId)

        historyFile = File(ctx.filesDir, "history.json")
        history.value = runCatching { loadHistory() }.getOrDefault(emptyList())
        startVolumeLoop()

        loggedIn.value = Prefs.token != null
        if (loggedIn.value) {
            loadLikes()
            loadWaveSettings()
        }
    }

    /**
     * Ключ кэша зависит от качества. Если трек уже целиком скачан в каком-то качестве,
     * играем его оттуда (так музыка работает и без сети), иначе качаем в выбранном.
     */
    private fun cacheKey(id: String): String {
        val pref = Prefs.effectiveQuality
        val order = listOf(pref) + Quality.entries.filter { it != pref && it != Quality.AUTO }.sortedByDescending { it.kbps }
        for (q in order) {
            val k = "$id@${q.name}"
            val len = ContentMetadata.getContentLength(cache.getContentMetadata(k))
            if (len > 0 && cache.isCached(k, 0, len)) return k
        }
        return "$id@${pref.name}"
    }

    private fun downloadedKey(id: String): String? {
        if (id !in downloadedIds.value) return null
        for (q in Quality.entries) {
            val k = "$id@${q.name}"
            val len = ContentMetadata.getContentLength(downloads.getContentMetadata(k))
            if (len > 0 && downloads.isCached(k, 0, len)) return k
        }
        return null
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying.value = playing
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) = attachEnhancer(audioSessionId)

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Сработала остановка «после этого трека».
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) cancelSleep()
        }

        override fun onPlaybackStateChanged(state: Int) {
            isBuffering.value = state == Player.STATE_BUFFERING
            if (state == Player.STATE_READY) errorsInRow = 0
        }

        override fun onShuffleModeEnabledChanged(enabled: Boolean) {
            shuffle.value = enabled
        }

        override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
            val prev = lastTrack
            val now = item?.mediaId?.let { known[it] }
            val index = player.currentMediaItemIndex
            current.value = now

            if (source.value == Source.WAVE) {
                if (prev != null && prev.id != now?.id) {
                    when (reason) {
                        Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ->
                            feedback("trackFinished", prev, prev.durationMs / 1000.0)
                        Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> if (autoAdvance) {
                            feedback("trackFinished", prev, prev.durationMs / 1000.0)
                        } else if (index > lastIndex) {
                            feedback("skip", prev, (SystemClock.elapsedRealtime() - startedAt) / 1000.0)
                        }
                    }
                }
                if (now != null && now.id != prev?.id) feedback("trackStarted", now, null)
                if (player.mediaItemCount - index <= 3) loadMoreWave(now?.key)
            }

            autoAdvance = false
            if (now != null && now.id != prev?.id) addToHistory(now)
            applyNormalization(now)
            lastTrack = now
            lastIndex = index
            startedAt = SystemClock.elapsedRealtime()
            schedulePrefetch()
            syncDownloads() // заодно докачиваем лайки, если появился Wi‑Fi
        }

        override fun onPlayerError(error: PlaybackException) {
            errorsInRow++
            val reason = error.cause?.message ?: error.errorCodeName
            messages.tryEmit("Не удалось воспроизвести трек: $reason")
            if (errorsInRow < 4 && player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
                player.prepare()
                player.play()
            }
        }
    }

    private fun toItem(t: Track): MediaItem {
        known[t.id] = t
        return MediaItem.Builder()
            .setMediaId(t.id)
            .setUri("ym://${t.id}")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(t.title)
                    .setArtist(t.artists)
                    .setArtworkUri(t.coverUrl?.let(Uri::parse))
                    .build(),
            )
            .build()
    }

    // ---------- Вход ----------

    /** Возвращает текст ошибки или null при успехе. */
    suspend fun login(token: String): String? {
        if (token.isBlank()) return "Введите токен"
        Prefs.token = token.trim()
        return try {
            val acc = withContext(Dispatchers.IO) { api.account() }
            Prefs.uid = acc.uid
            loggedIn.value = true
            if (!acc.hasPlus) messages.emit("Подписки Плюс нет — будут доступны только отрывки")
            loadLikes()
            loadWaveSettings()
            null
        } catch (e: Exception) {
            Prefs.token = null
            Prefs.uid = 0
            errText(e)
        }
    }

    fun logout() {
        downloadJob?.cancel()
        downloadWriter?.cancel()
        player.stop()
        player.clearMediaItems()
        Prefs.token = null
        Prefs.uid = 0
        source.value = Source.NONE
        sourceTitle.value = ""
        current.value = null
        cancelSleep()
        likes.value = emptyList()
        likedIds.value = emptySet()
        loggedIn.value = false
    }

    private suspend fun uid(): Long {
        if (Prefs.uid != 0L) return Prefs.uid
        val acc = withContext(Dispatchers.IO) { api.account() }
        Prefs.uid = acc.uid
        return acc.uid
    }

    // ---------- Моя волна ----------

    fun startWave() {
        if (source.value == Source.WAVE && player.mediaItemCount > 0) {
            togglePlay()
            return
        }
        if (waveLoading.value) return
        waveLoading.value = true
        scope.launch {
            try {
                val batch = withContext(Dispatchers.IO) {
                    runCatching { api.waveFeedback("radioStarted", null) }
                    api.waveTracks(null)
                }
                val items = batch.tracks.filter { it.available }
                if (items.isEmpty()) {
                    messages.emit("Волна не вернула ни одного трека")
                    return@launch
                }
                waveBatchId = batch.batchId
                lastTrack = null
                lastIndex = -1
                source.value = Source.WAVE
                sourceTitle.value = "Моя волна"
                player.shuffleModeEnabled = false
                player.setMediaItems(items.map(::toItem), 0, 0)
                player.prepare()
                player.play()
            } catch (e: Exception) {
                messages.emit(errText(e))
            } finally {
                waveLoading.value = false
            }
        }
    }

    private fun loadMoreWave(queue: String?) {
        if (moreJob?.isActive == true) return
        moreJob = scope.launch {
            try {
                val batch = withContext(Dispatchers.IO) { api.waveTracks(queue) }
                if (source.value != Source.WAVE) return@launch
                waveBatchId = batch.batchId ?: waveBatchId
                val existing = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
                val fresh = batch.tracks.filter { it.available && it.id !in existing }
                player.addMediaItems(fresh.map(::toItem))
            } catch (e: Exception) {
                messages.emit(errText(e))
            }
        }
    }

    private fun feedback(type: String, t: Track?, played: Double?) {
        val batch = waveBatchId
        scope.launch(Dispatchers.IO) {
            runCatching { api.waveFeedback(type, batch, t?.key, played) }
        }
    }

    fun loadWaveSettings() {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { api.waveSettings() } }
                .onSuccess { waveSettings.value = it }
        }
    }

    /** Меняет настройки волны; если волна играет — следующие треки сразу подбираются заново. */
    fun applyWaveSettings(w: YandexApi.WaveSettings) {
        val old = waveSettings.value
        waveSettings.value = w
        scope.launch {
            try {
                withContext(Dispatchers.IO) { api.setWaveSettings(w) }
                if (source.value == Source.WAVE && player.mediaItemCount > 0) {
                    val cur = player.currentMediaItemIndex
                    if (cur + 1 < player.mediaItemCount) player.removeMediaItems(cur + 1, player.mediaItemCount)
                    moreJob?.cancel()
                    loadMoreWave(current.value?.key)
                }
            } catch (e: Exception) {
                waveSettings.value = old
                messages.emit(errText(e))
            }
        }
    }

    // ---------- Таймер сна ----------

    fun sleepIn(minutes: Int) {
        cancelSleep()
        val at = SystemClock.elapsedRealtime() + minutes * 60_000L
        sleepAt.value = at
        sleepJob = scope.launch {
            delay(at - SystemClock.elapsedRealtime())
            player.pause()
            cancelSleep()
        }
    }

    fun sleepAfterCurrent() {
        cancelSleep()
        sleepAfterTrack.value = true
        player.pauseAtEndOfMediaItems = true
    }

    fun cancelSleep() {
        sleepJob?.cancel()
        sleepJob = null
        sleepAt.value = null
        sleepAfterTrack.value = false
        player.pauseAtEndOfMediaItems = false
    }

    // ---------- Громкость: нормализация, плавные переходы, затухание перед сном ----------

    private const val TARGET_LUFS = -14.0
    private var normVolume = 1f

    private fun attachEnhancer(session: Int) {
        if (session == C.AUDIO_SESSION_ID_UNSET || session == enhancerSession) return
        enhancer?.release()
        enhancer = runCatching { LoudnessEnhancer(session) }.getOrNull()
        enhancerSession = session
        applyNormalization(current.value)
    }

    /** Громкие треки приглушаем, тихие немного усиливаем (не больше +6 дБ). */
    private fun applyNormalization(t: Track?) {
        val lufs = t?.loudness
        val db = if (Prefs.normalize && lufs != null) (TARGET_LUFS - lufs).coerceIn(-15.0, 6.0) else 0.0
        normVolume = if (db < 0) 10.0.pow(db / 20).toFloat() else 1f
        enhancer?.let { e ->
            runCatching {
                val gain = if (db > 0) (db * 100).toInt() else 0
                e.setTargetGain(gain)
                e.enabled = gain > 0
            }
        }
    }

    fun setNormalize(on: Boolean) {
        Prefs.normalize = on
        applyNormalization(current.value)
    }

    private fun startVolumeLoop() {
        scope.launch {
            while (true) {
                delay(100)
                if (!player.isPlaying) continue
                player.volume = normVolume * crossfadeGain() * sleepGain()
            }
        }
    }

    /**
     * Плавный переход: конец трека затухает, начало следующего нарастает. Тишину в конце
     * трека (по разметке Яндекса) пропускаем, чтобы между треками не было паузы.
     */
    private fun crossfadeGain(): Float {
        val cf = Prefs.crossfadeSec * 1000L
        if (cf <= 0) return 1f
        val t = current.value ?: return 1f
        val pos = player.currentPosition
        val dur = player.duration.takeIf { it > 0 } ?: t.durationMs
        val end = t.fadeOutEndMs?.coerceAtMost(dur) ?: dur
        if (player.hasNextMediaItem() && !player.pauseAtEndOfMediaItems && end < dur - 1000 && pos >= end) {
            autoAdvance = true
            player.seekToNextMediaItem()
            return 0f
        }
        val fadeIn = (pos / (cf / 2f)).coerceIn(0f, 1f)
        val fadeOut = if (player.hasNextMediaItem()) ((end - pos) / cf.toFloat()).coerceIn(0f, 1f) else 1f
        return minOf(fadeIn, fadeOut).let { it * it } // квадрат — затухание на слух ровнее
    }

    /** Последние 30 секунд перед таймером сна музыка тихо затихает. */
    private fun sleepGain(): Float {
        val at = sleepAt.value ?: return 1f
        val left = at - SystemClock.elapsedRealtime()
        return (left / 30_000f).coerceIn(0.05f, 1f)
    }

    // ---------- История ----------

    private fun addToHistory(t: Track) {
        val list = (listOf(t) + history.value.filter { it.id != t.id }).take(300)
        history.value = list
        scope.launch(Dispatchers.IO) { runCatching { saveHistory(list) } }
    }

    fun clearHistory() {
        history.value = emptyList()
        scope.launch(Dispatchers.IO) { historyFile.delete() }
    }

    private fun saveHistory(list: List<Track>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject().put("id", t.id).put("album", t.albumId).put("title", t.title)
                    .put("artists", t.artists).put("cover", t.coverUrl).put("dur", t.durationMs)
                    .put("artistIds", JSONArray(t.artistList.map { "${it.id}\t${it.name}" })),
            )
        }
        val tmp = File(historyFile.path + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(historyFile)
    }

    private fun loadHistory(): List<Track> {
        if (!historyFile.exists()) return emptyList()
        val arr = JSONArray(historyFile.readText())
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val ids = o.optJSONArray("artistIds")
            Track(
                id = o.getString("id"),
                albumId = o.optString("album").takeIf { it.isNotEmpty() && !o.isNull("album") },
                title = o.optString("title"),
                artists = o.optString("artists"),
                coverUrl = o.optString("cover").takeIf { it.isNotEmpty() && !o.isNull("cover") },
                durationMs = o.optLong("dur"),
                available = true,
                artistList = (0 until (ids?.length() ?: 0)).map {
                    val (id, name) = ids!!.getString(it).split('\t', limit = 2).let { p -> p[0] to p.getOrElse(1) { "" } }
                    Artist(id, name)
                },
            )
        }
    }

    // ---------- Мне нравится ----------

    fun loadLikes() {
        if (likesLoading.value) return
        likesLoading.value = true
        scope.launch {
            try {
                val uid = uid()
                val firstLoad = likes.value.isEmpty()
                val ids = withContext(Dispatchers.IO) { api.likedTrackIds(uid) }.distinct()
                likedIds.value = ids.toSet()
                val result = ArrayList<Track>(ids.size)
                for (chunk in ids.chunked(200)) {
                    val part = withContext(Dispatchers.IO) { api.tracks(chunk) }.associateBy { it.id }
                    chunk.mapNotNullTo(result) { part[it] }
                    // При первой загрузке показываем список по частям, при обновлении — разом, без скачков.
                    if (firstLoad) likes.value = result.toList()
                }
                likes.value = result.toList()
                // Убираем загрузки треков, с которых сняли лайк в другом приложении.
                (downloadedIds.value - likedIds.value).forEach(::removeDownload)
                syncDownloads()
            } catch (e: Exception) {
                messages.emit(errText(e))
            } finally {
                likesLoading.value = false
            }
        }
    }

    fun playLikes(index: Int, shuffled: Boolean = false) =
        playList(likes.value, index, "Мне нравится", shuffled, Source.LIKES)

    /** Играет любой список треков: альбом, плейлист, результаты поиска, историю. */
    fun playList(
        all: List<Track>,
        index: Int,
        title: String,
        shuffled: Boolean = false,
        src: Source = Source.QUEUE,
    ) {
        val playable = all.filter { it.available }
        if (playable.isEmpty()) {
            messages.tryEmit("Нет доступных треков")
            return
        }
        val start = if (shuffled) playable.indices.random()
        else playable.indexOf(all.getOrNull(index)).coerceAtLeast(0)
        lastTrack = null
        lastIndex = -1
        source.value = src
        sourceTitle.value = title
        player.setMediaItems(playable.map(::toItem), start, 0)
        player.shuffleModeEnabled = shuffled
        player.prepare()
        player.play()
    }

    fun toggleLike(t: Track) {
        val wasLiked = t.id in likedIds.value
        val oldIds = likedIds.value
        val oldList = likes.value
        likedIds.value = if (wasLiked) oldIds - t.id else oldIds + t.id
        likes.value = if (wasLiked) oldList.filter { it.id != t.id } else listOf(t) + oldList
        scope.launch {
            try {
                val uid = uid()
                withContext(Dispatchers.IO) { api.setLike(uid, t.key, !wasLiked) }
                if (wasLiked) removeDownload(t.id) else {
                    urgentDownloads += t.id
                    syncDownloads()
                }
            } catch (e: Exception) {
                likedIds.value = oldIds
                likes.value = oldList
                messages.emit(errText(e))
            }
        }
    }

    fun dislike(t: Track) {
        if (t.id in likedIds.value) toggleLike(t) // дизлайк снимает лайк
        if (current.value?.id == t.id) next()
        scope.launch {
            try {
                val uid = uid()
                withContext(Dispatchers.IO) { api.dislike(uid, t.key) }
                messages.emit("Этот трек больше не будет звучать в волне")
            } catch (e: Exception) {
                messages.emit(errText(e))
            }
        }
    }

    // ---------- Управление ----------

    fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
            return
        }
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
        player.play()
    }

    fun next() {
        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
        else if (source.value == Source.WAVE) loadMoreWave(current.value?.key)
    }

    fun prev() {
        if (player.currentPosition > 3000 || !player.hasPreviousMediaItem()) player.seekTo(0)
        else player.seekToPreviousMediaItem()
    }

    /** Перемотка на [deltaMs] от текущего места (у конца не проскакиваем в следующий трек). */
    fun seekBy(deltaMs: Long) {
        val d = player.duration
        val target = player.currentPosition + deltaMs
        player.seekTo(if (d > 0) target.coerceIn(0, d - 1000) else target.coerceAtLeast(0))
    }

    fun seekFraction(f: Float) {
        val d = player.duration
        if (d > 0) player.seekTo((d * f).toLong())
    }

    /** Сразу переключает на случайный трек текущей очереди (не тот, что играет). */
    fun randomTrack() {
        val n = player.mediaItemCount
        if (n < 2) return
        val cur = player.currentMediaItemIndex
        val i = (0 until n - 1).random().let { if (it >= cur) it + 1 else it }
        player.seekTo(i, 0)
        player.play()
    }

    fun toggleShuffle() {
        player.shuffleModeEnabled = !player.shuffleModeEnabled
    }

    // ---------- Кэш ----------

    /** Через несколько секунд после начала трека заранее скачиваем следующий. */
    private fun schedulePrefetch() {
        prefetchJob?.cancel()
        prefetchWriter?.cancel()
        prefetchWriter = null
        val idx = player.nextMediaItemIndex
        if (idx == C.INDEX_UNSET) return
        val id = player.getMediaItemAt(idx).mediaId
        if (id in downloadedIds.value) return
        prefetchJob = scope.launch {
            delay(8_000)
            withContext(Dispatchers.IO) {
                val writer = CacheWriter(
                    dataSourceFactory.createDataSource(),
                    DataSpec(Uri.parse("ym://$id")),
                    null,
                    null,
                )
                prefetchWriter = writer
                runCatching { writer.cache() }
            }
        }
    }

    // ---------- Загрузки «Мне нравится» ----------

    /**
     * Качает по одному треку. Новые лайки — сразу и в любой сети; остальную библиотеку
     * докачивает только по Wi‑Fi, чтобы не съесть мобильный трафик сотнями треков.
     */
    fun syncDownloads() {
        if (!Prefs.downloadLikes || downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            while (Prefs.downloadLikes && loggedIn.value) {
                val skip = downloadedIds.value + failedDownloads
                val id = urgentDownloads.firstOrNull { it in likedIds.value && it !in skip }
                    ?: if (Prefs.unmetered) likes.value.firstOrNull { it.available && it.id !in skip }?.id else null
                if (id == null) break
                urgentDownloads.remove(id)
                downloadingId.value = id
                val ok = withContext(Dispatchers.IO) { downloadOne(id) }
                downloadingId.value = null
                if (ok) downloadedIds.value = downloadedIds.value + id
                else {
                    failedDownloads += id
                    delay(5_000) // возможно, пропала сеть — не долбим сервер
                }
            }
        }
    }

    private fun downloadOne(id: String): Boolean {
        val q = Prefs.downloadQuality
        val key = "$id@${q.name}"
        val writer = CacheWriter(
            CacheDataSource.Factory()
                .setCache(downloads)
                .setUpstreamDataSourceFactory(resolving)
                .setCacheKeyFactory { key }
                .createDataSource(),
            DataSpec(Uri.parse("ym://$id?q=${q.name}")),
            null,
            null,
        )
        downloadWriter = writer
        return try {
            writer.cache()
            true
        } catch (e: Exception) {
            runCatching { downloads.removeResource(key) }
            false
        } finally {
            downloadWriter = null
        }
    }

    private fun removeDownload(id: String) {
        downloadedIds.value = downloadedIds.value - id
        scope.launch(Dispatchers.IO) {
            Quality.entries.forEach { runCatching { downloads.removeResource("$id@${it.name}") } }
        }
    }

    fun setDownloadLikes(on: Boolean) {
        Prefs.downloadLikes = on
        if (on) syncDownloads() else {
            downloadJob?.cancel()
            downloadWriter?.cancel()
        }
    }

    fun downloadBytes(): Long = downloads.cacheSpace

    /** Размер скачанного трека в байтах (0 — не скачан). */
    fun downloadedSize(id: String): Long {
        val k = downloadedKey(id) ?: return 0
        return ContentMetadata.getContentLength(downloads.getContentMetadata(k)).coerceAtLeast(0)
    }

    suspend fun clearDownloads() = withContext(Dispatchers.IO) {
        downloadJob?.cancel()
        downloadWriter?.cancel()
        downloadedIds.value = emptySet()
        for (k in downloads.keys.toList()) runCatching { downloads.removeResource(k) }
    }

    fun cacheBytes(): Long = cache.cacheSpace

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        prefetchWriter?.cancel()
        for (k in cache.keys.toList()) runCatching { cache.removeResource(k) }
    }

    fun errText(e: Throwable): String = when (e) {
        is ApiException -> e.message ?: "Ошибка ${e.code}"
        is IOException -> "Нет соединения с сервером"
        else -> e.message ?: e.toString()
    }
}
