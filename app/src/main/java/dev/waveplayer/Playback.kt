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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.AudioEffect
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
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
    /** Настройки волны хранятся в [Prefs]; к моменту первого обращения они уже инициализированы (см. App). */
    val waveSettings = MutableStateFlow(Prefs.waveSettings)
    /** Какая станция играет: «Моя волна» (user:onyourwave), волна по треку (track:…) или артисту (artist:…). */
    val station = MutableStateFlow(YandexApi.WAVE)
    val repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    /** Таймер сна: момент остановки (elapsedRealtime) или null. */
    val sleepAt = MutableStateFlow<Long?>(null)
    /** Остановить после текущего трека. */
    val sleepAfterTrack = MutableStateFlow(false)
    val history = MutableStateFlow<List<Track>>(emptyList())
    /** Есть ли интернет. Без него играет только скачанное и сохранённое в кэше. */
    val online = MutableStateFlow(true)
    /** Офлайн-режим включён вручную: [online] = false, даже если интернет есть. */
    val offlineMode = MutableStateFlow(Prefs.offline)
    private var hasNetwork = true
    /** Меняется при любом изменении очереди — экран очереди перечитывает её. */
    val queueVersion = MutableStateFlow(0)
    /** Вручную скачанные треки (альбомы, плейлисты, отдельные треки) с их данными. */
    val pinned = MutableStateFlow<Map<String, Track>>(emptyMap())
    val current = MutableStateFlow<Track?>(null)
    /** Звуковая сессия плеера — к ней цепляется визуальный эквалайзер. */
    val audioSession = MutableStateFlow(0)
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
    private var waveSessionId: String? = null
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
    private lateinit var pinnedFile: File
    private lateinit var likesFile: File
    /** Список лайков ещё не обновлён с сервера (запустились без сети) — обновим, когда она появится. */
    private var likesStale = true
    private lateinit var appContext: Context
    private var enhancer: LoudnessEnhancer? = null
    private var enhancerSession = C.AUDIO_SESSION_ID_UNSET
    /** Переход к следующему треку сделали мы сами (обрезали тишину в конце) — для волны это «дослушал». */
    private var autoAdvance = false
    private var sleepJob: Job? = null

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        api = YandexApi { Prefs.token }
        val db = StandaloneDatabaseProvider(ctx)
        cache = SimpleCache(
            File(ctx.filesDir, "audio-cache"),
            LeastRecentlyUsedCacheEvictor(Prefs.cacheSizeMb * 1024 * 1024),
            db,
        )
        downloads = SimpleCache(File(ctx.filesDir, "downloads"), NoOpCacheEvictor(), db)
        downloadedIds.value = downloads.keys.mapNotNull { k ->
            if (downloads.hasWhole(k)) k.substringBefore('@')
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
        audioSession.value = player.audioSessionId
        attachEnhancer(player.audioSessionId)

        historyFile = File(ctx.filesDir, "history.json")
        history.value = runCatching { loadTracks(historyFile) }.getOrDefault(emptyList())
        pinnedFile = File(ctx.filesDir, "pinned.json")
        pinned.value = runCatching { loadTracks(pinnedFile) }.getOrDefault(emptyList()).associateBy { it.id }
        likesFile = File(ctx.filesDir, "likes.json")
        watchNetwork(ctx)
        startVolumeLoop()

        loggedIn.value = Prefs.token != null
        scope.launch {
            // Сначала список с диска — чтобы скачанное было видно и играло без интернета, потом свежий с сервера.
            if (loggedIn.value) {
                val saved = withContext(Dispatchers.IO) { runCatching { loadTracks(likesFile) }.getOrDefault(emptyList()) }
                if (loggedIn.value && likes.value.isEmpty()) {
                    likes.value = saved
                    likedIds.value = saved.map { it.id }.toSet()
                }
                if (loggedIn.value) refreshLikes(quiet = saved.isNotEmpty())
            }
            likes.drop(1).collectLatest { list ->
                delay(1_000) // список может меняться несколько раз подряд — пишем последний
                withContext(Dispatchers.IO) { runCatching { saveTracks(likesFile, list) } }
            }
        }
    }

    /** Лежит ли в хранилище весь файл, от первого до последнего байта. */
    private fun SimpleCache.hasWhole(key: String): Boolean {
        val len = ContentMetadata.getContentLength(getContentMetadata(key))
        return len > 0 && isCached(key, 0, len)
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
            if (cache.hasWhole(k)) return k
        }
        return "$id@${pref.name}"
    }

    private fun downloadedKey(id: String): String? {
        if (id !in downloadedIds.value) return null
        for (q in Quality.entries) {
            val k = "$id@${q.name}"
            if (downloads.hasWhole(k)) return k
        }
        return null
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying.value = playing
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            audioSession.value = audioSessionId
            attachEnhancer(audioSessionId)
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            queueVersion.value++
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Сработала остановка «после этого трека».
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) cancelSleep()
        }

        override fun onPlaybackStateChanged(state: Int) {
            isBuffering.value = state == Player.STATE_BUFFERING
            if (state == Player.STATE_READY) errorsInRow = 0
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            // Перемотка внутри того же трека — без нарастания громкости.
            if (reason == Player.DISCONTINUITY_REASON_SEEK && oldPosition.mediaItemIndex == newPosition.mediaItemIndex) {
                fadeInArmed = false
            }
        }

        override fun onRepeatModeChanged(mode: Int) {
            repeatMode.value = mode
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
                if (player.mediaItemCount - index <= 3) loadMoreWave()
            }

            autoAdvance = false
            // При повторе трека конец не затухал — значит, и нарастать не нужно.
            fadeInArmed = reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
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
            // Без сети перескакиваем через нескачанные треки сразу к тому, что есть на телефоне.
            val next = if (online.value) player.nextMediaItemIndex
            else queue().drop(1).firstOrNull { playableOffline(it.second.id) }?.first ?: C.INDEX_UNSET
            if (errorsInRow < 4 && next != C.INDEX_UNSET) {
                player.seekTo(next, 0)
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
        likesStale = true
        likesFile.delete()
        loggedIn.value = false
        setOfflineMode(false) // иначе не получится войти снова
    }

    private suspend fun uid(): Long {
        if (Prefs.uid != 0L) return Prefs.uid
        val acc = withContext(Dispatchers.IO) { api.account() }
        Prefs.uid = acc.uid
        return acc.uid
    }

    // ---------- Моя волна ----------

    fun startWave() = startStation(YandexApi.WAVE, "Моя волна")

    fun startTrackWave(t: Track) = startStation("track:${t.id}", "Волна по треку «${t.title}»")

    fun startArtistWave(a: Artist) = startStation("artist:${a.id}", "Волна по артисту ${a.name}")

    private const val OFFLINE_WAVE = "Скачанное вперемешку"

    /** Запускает станцию; если она уже играет — пауза/продолжить. */
    fun startStation(st: String, title: String) {
        if (source.value == Source.WAVE && station.value == st && player.mediaItemCount > 0) {
            togglePlay()
            return
        }
        if (waveLoading.value) return
        if (!online.value) {
            val saved = downloadedTracks()
            when {
                st != YandexApi.WAVE || saved.isEmpty() ->
                    messages.tryEmit("Волне нужен интернет. Без сети можно слушать скачанное")
                // Вместо «Моей волны» — скачанное вперемешку; повторное нажатие — пауза/продолжить.
                source.value == Source.QUEUE && sourceTitle.value == OFFLINE_WAVE && player.mediaItemCount > 0 -> togglePlay()
                else -> playList(saved, 0, OFFLINE_WAVE, shuffled = true)
            }
            return
        }
        waveLoading.value = true
        scope.launch {
            try {
                val batch = withContext(Dispatchers.IO) { api.waveStart(seedsFor(st)) }
                val items = batch.tracks.filter { it.available }
                if (items.isEmpty()) {
                    messages.emit("Волна не вернула ни одного трека")
                    return@launch
                }
                waveSessionId = batch.sessionId
                waveBatchId = batch.batchId
                feedback("radioStarted", null, null)
                lastTrack = null
                lastIndex = -1
                source.value = Source.WAVE
                station.value = st
                sourceTitle.value = title
                player.shuffleModeEnabled = false
                if (player.repeatMode == Player.REPEAT_MODE_ALL) setRepeat(Player.REPEAT_MODE_OFF)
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

    /** Волна сейчас загружает старт или очередную порцию треков. */
    val waveBusy: Boolean get() = waveLoading.value || moreJob?.isActive == true

    /** Сиды станции: сама станция плюс настройки, если это «Моя волна». */
    private fun seedsFor(st: String): List<String> =
        if (st == YandexApi.WAVE) listOf(st) + waveSettings.value.seeds else listOf(st)

    /** Ключи треков в очереди волны (последние 30), последний — тот, после которого продолжать. */
    private fun waveQueue(upTo: Int = player.mediaItemCount - 1): List<String> =
        (maxOf(0, upTo - 29)..upTo).mapNotNull { i ->
            if (i < 0 || i >= player.mediaItemCount) null else known[player.getMediaItemAt(i).mediaId]?.key
        }

    private fun loadMoreWave() {
        if (moreJob?.isActive == true) return
        if (!online.value) { advanceAfterLoad = false; return }
        moreJob = scope.launch {
            try {
                val st = station.value
                val queue = waveQueue()
                val session = waveSessionId
                val batch = withContext(Dispatchers.IO) {
                    try {
                        if (session == null) throw YandexApi.UnknownSessionException()
                        api.waveNext(session, queue)
                    } catch (e: YandexApi.UnknownSessionException) {
                        api.waveStart(seedsFor(st), queue)
                    }
                }
                if (source.value != Source.WAVE || station.value != st) return@launch
                waveSessionId = batch.sessionId
                waveBatchId = batch.batchId ?: waveBatchId
                val existing = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
                val fresh = batch.tracks.filter { it.available && it.id !in existing }
                player.addMediaItems(fresh.map(::toItem))
                if (advanceAfterLoad && player.hasNextMediaItem()) player.seekToNextMediaItem()
            } catch (e: CancellationException) {
                throw e // сменили настройки волны — это не ошибка
            } catch (e: Exception) {
                messages.emit(errText(e))
            } finally {
                advanceAfterLoad = false
            }
        }
    }

    private fun feedback(type: String, t: Track?, played: Double?) {
        val session = waveSessionId ?: return
        val batch = waveBatchId
        scope.launch(Dispatchers.IO) {
            runCatching { api.waveFeedback(session, type, batch, t?.key, played) }
        }
    }

    /** Меняет настройки волны; если волна играет — начинается новая сессия и следующие треки подбираются заново. */
    fun applyWaveSettings(w: YandexApi.WaveSettings) {
        waveSettings.value = w
        Prefs.waveSettings = w
        if (source.value != Source.WAVE || station.value != YandexApi.WAVE || player.mediaItemCount == 0) return
        moreJob?.cancel()
        val cur = player.currentMediaItemIndex
        if (cur + 1 < player.mediaItemCount) player.removeMediaItems(cur + 1, player.mediaItemCount)
        waveSessionId = null // loadMoreWave начнёт новую сессию с новыми сидами
        loadMoreWave()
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
        // Сообщаем внешним эквалайзерам (Poweramp Equalizer и т. п.) о звуковой сессии.
        if (enhancerSession != C.AUDIO_SESSION_ID_UNSET) eqBroadcast(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION, enhancerSession)
        eqBroadcast(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION, session)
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

    private fun eqBroadcast(action: String, session: Int) {
        runCatching {
            appContext.sendBroadcast(
                Intent(action)
                    .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)
                    .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, appContext.packageName)
                    .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC),
            )
        }
    }

    /** Интент, открывающий установленный эквалайзер для нашей сессии (или null, если его нет). */
    fun equalizerIntent(): Intent? {
        val i = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
            .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, player.audioSessionId)
            .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, appContext.packageName)
            .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        return if (i.resolveActivity(appContext.packageManager) != null) i else null
    }

    fun setNormalize(on: Boolean) {
        Prefs.normalize = on
        applyNormalization(current.value)
    }

    private fun startVolumeLoop() {
        scope.launch {
            while (true) {
                if (!player.isPlaying) { delay(200); continue }
                val fade = crossfadeGain()
                player.volume = normVolume * fade.gain * sleepGain()
                // Во время затухания/нарастания обновляем часто, чтобы не было «ступенек».
                delay(if (fade.active) 20 else 200)
            }
        }
    }

    private class Fade(val gain: Float, val active: Boolean)
    private val FULL = Fade(1f, false)

    /** Нарастание в начале трека: только после смены трека, а не после перемотки внутри него. */
    private var fadeInArmed = false

    /**
     * Громкость по шкале децибел: x = 0 → −40 дБ (почти тишина), x = 1 → 0 дБ.
     * На слух такое затухание равномерное, без «провала» в конце.
     */
    private fun dbCurve(x: Float): Float =
        if (x <= 0f) 0f else if (x >= 1f) 1f else 10.0.pow(2.0 * (x - 1)).toFloat()

    /**
     * Плавный переход: конец трека затухает, начало следующего нарастает. Тишину в конце
     * трека (по разметке Яндекса) пропускаем, чтобы между треками не было паузы.
     */
    private fun crossfadeGain(): Fade {
        val cf = Prefs.crossfadeSec * 1000L
        if (cf <= 0) return FULL
        val t = current.value ?: return FULL
        val pos = player.currentPosition
        val dur = player.duration.takeIf { it > 0 } ?: t.durationMs
        val end = t.fadeOutEndMs?.coerceAtMost(dur) ?: dur
        val goesOn = player.repeatMode != Player.REPEAT_MODE_ONE && player.hasNextMediaItem() && !player.pauseAtEndOfMediaItems
        if (goesOn && end < dur - 1000 && pos >= end) {
            autoAdvance = true
            player.seekToNextMediaItem()
            return Fade(0f, true)
        }
        val inLen = cf / 2f
        val fadeIn = if (fadeInArmed && pos < inLen) pos / inLen else 1f
        if (fadeInArmed && pos >= inLen) fadeInArmed = false
        val fadeOut = if (goesOn) ((end - pos) / cf.toFloat()).coerceIn(0f, 1f) else 1f
        val x = minOf(fadeIn, fadeOut)
        return if (x >= 1f) FULL else Fade(dbCurve(x), true)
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
        scope.launch(Dispatchers.IO) { runCatching { saveTracks(historyFile, list) } }
    }

    fun clearHistory() {
        history.value = emptyList()
        scope.launch(Dispatchers.IO) { historyFile.delete() }
    }

    private fun saveTracks(file: File, list: List<Track>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject().put("id", t.id).put("album", t.albumId).put("title", t.title)
                    .put("artists", t.artists).put("avail", t.available).put("cover", t.coverUrl).put("dur", t.durationMs)
                    .put("cutout", t.artistCutoutUrl)
                    .put("lyrics", t.hasLyrics).put("lufs", t.loudness).put("fadeEnd", t.fadeOutEndMs)
                    .put("artistIds", JSONArray(t.artistList.map { "${it.id}\t${it.name}\t${it.coverUrl.orEmpty()}" })),
            )
        }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    private fun loadTracks(file: File): List<Track> {
        if (!file.exists()) return emptyList()
        val arr = JSONArray(file.readText())
        fun JSONObject.s(k: String) = optString(k).takeIf { it.isNotEmpty() && !isNull(k) }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val ids = o.optJSONArray("artistIds")
            Track(
                id = o.getString("id"),
                albumId = o.s("album"),
                title = o.optString("title"),
                artists = o.optString("artists"),
                coverUrl = o.s("cover"),
                artistCutoutUrl = o.s("cutout"),
                durationMs = o.optLong("dur"),
                available = o.optBoolean("avail", true),
                hasLyrics = o.optBoolean("lyrics"),
                loudness = o.optDouble("lufs").takeIf { !it.isNaN() },
                fadeOutEndMs = o.optLong("fadeEnd").takeIf { it > 0 },
                artistList = (0 until (ids?.length() ?: 0)).map {
                    val p = ids!!.getString(it).split('\t')
                    Artist(p[0], p.getOrElse(1) { "" }, p.getOrElse(2) { "" }.ifEmpty { null })
                },
            )
        }
    }

    // ---------- Сеть ----------

    private fun watchNetwork(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        fun update(caps: NetworkCapabilities?) {
            hasNetwork = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            applyOnline()
        }
        update(cm.getNetworkCapabilities(cm.activeNetwork))
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) { scope.launch { update(c) } }
            override fun onLost(n: Network) { scope.launch { update(null) } }
        })
    }

    private fun applyOnline() {
        val now = hasNetwork && !Prefs.offline
        val appeared = now && !online.value
        online.value = now // до syncDownloads: без сети он сразу выходит
        if (appeared) {
            failedDownloads.clear()
            syncDownloads()
            if (loggedIn.value && likesStale) refreshLikes(quiet = true)
        }
    }

    fun setOfflineMode(on: Boolean) {
        Prefs.offline = on
        offlineMode.value = on
        if (on) {
            downloadWriter?.cancel()
            prefetchWriter?.cancel()
        }
        applyOnline()
    }

    /** Трек можно сыграть без интернета: скачан или целиком лежит в кэше. */
    fun playableOffline(id: String): Boolean {
        if (id in downloadedIds.value) return true
        return Quality.entries.any { cache.hasWhole("$id@${it.name}") }
    }

    // ---------- Очередь ----------

    /** Очередь в порядке воспроизведения (с учётом перемешивания), начиная с текущего трека. */
    fun queue(): List<Pair<Int, Track>> {
        val tl = player.currentTimeline
        if (tl.isEmpty) return emptyList()
        val out = ArrayList<Pair<Int, Track>>()
        var i = player.currentMediaItemIndex
        while (i != C.INDEX_UNSET && out.size < 500) {
            known[player.getMediaItemAt(i).mediaId]?.let { out += i to it }
            i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
        }
        return out
    }

    /** Соседи текущего трека в порядке игры: два следующих и предыдущий. */
    fun neighbors(): List<Track> {
        val tl = player.currentTimeline
        if (tl.isEmpty) return emptyList()
        val cur = player.currentMediaItemIndex
        val sh = player.shuffleModeEnabled
        val out = ArrayList<Int>()
        var i = tl.getNextWindowIndex(cur, Player.REPEAT_MODE_OFF, sh)
        if (i != C.INDEX_UNSET) { out += i; tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, sh).takeIf { it != C.INDEX_UNSET }?.let { out += it } }
        tl.getPreviousWindowIndex(cur, Player.REPEAT_MODE_OFF, sh).takeIf { it != C.INDEX_UNSET }?.let { out += it }
        return out.mapNotNull { known[player.getMediaItemAt(it).mediaId] }
    }

    /** Полный порядок воспроизведения (индексы элементов). */
    private fun playOrder(): MutableList<Int> {
        val tl = player.currentTimeline
        val out = ArrayList<Int>()
        if (tl.isEmpty) return out
        var i = tl.getFirstWindowIndex(player.shuffleModeEnabled)
        while (i != C.INDEX_UNSET) {
            out += i
            i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
        }
        return out
    }

    private fun setShuffleOrder(order: List<Int>) {
        player.setShuffleOrder(
            androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(order.toIntArray(), System.nanoTime()),
        )
    }

    /**
     * Вставляет трек так, чтобы он сыграл следующим ([next]) или в конце очереди.
     * При перемешивании порядок задаём сами — иначе плеер вставит трек в случайное место.
     */
    private fun insert(t: Track, next: Boolean) {
        val shuffled = player.shuffleModeEnabled
        val order = if (shuffled) playOrder() else null
        val at = if (next) player.currentMediaItemIndex + 1 else player.mediaItemCount
        player.addMediaItem(at, toItem(t))
        if (order != null) {
            val shiftedOrder = order.map { if (it >= at) it + 1 else it }.toMutableList()
            val pos = if (next) shiftedOrder.indexOf(player.currentMediaItemIndex) + 1 else shiftedOrder.size
            shiftedOrder.add(pos, at)
            setShuffleOrder(shiftedOrder)
        }
    }

    fun playNext(t: Track) {
        if (player.mediaItemCount == 0) return playList(listOf(t), 0, t.title)
        insert(t, next = true)
        messages.tryEmit("Сыграет следующим: ${t.title}")
    }

    fun addToQueue(t: Track) {
        if (player.mediaItemCount == 0) return playList(listOf(t), 0, t.title)
        insert(t, next = false)
        messages.tryEmit("Добавлен в очередь: ${t.title}")
    }

    fun removeFromQueue(index: Int) {
        if (index != player.currentMediaItemIndex && index in 0 until player.mediaItemCount) player.removeMediaItem(index)
    }

    /** Переставляет трек в очереди: [from] и [to] — позиции в списке [queue] (0 — текущий). */
    fun moveInQueue(from: Int, to: Int) {
        if (from == to || from == 0 || to == 0) return
        if (player.shuffleModeEnabled) {
            val order = playOrder()
            val base = order.indexOf(player.currentMediaItemIndex)
            val item = order.removeAt(base + from)
            order.add(base + to, item)
            setShuffleOrder(order)
            queueVersion.value++
        } else {
            val cur = player.currentMediaItemIndex
            player.moveMediaItem(cur + from, cur + to)
        }
    }

    fun playQueueIndex(index: Int) {
        player.seekTo(index, 0)
        player.play()
    }

    // ---------- Ручные загрузки ----------

    /** Скачать треки (альбом, плейлист, отдельный трек). Качаются в любой сети, по очереди. */
    fun downloadTracks(list: List<Track>) {
        val add = list.filter { it.available && it.id !in pinned.value }
        if (add.isEmpty() && list.all { it.id in downloadedIds.value }) {
            messages.tryEmit("Уже скачано")
            return
        }
        pinned.value = pinned.value + add.associateBy { it.id }
        list.forEach { failedDownloads -= it.id }
        savePinned()
        messages.tryEmit(if (list.size == 1) "Скачиваю: ${list[0].title}" else "Скачиваю ${list.size} треков")
        syncDownloads()
    }

    /** Убрать ручные загрузки. Лайкнутые треки при включённом автоскачивании остаются. */
    fun removeDownloads(list: List<Track>) {
        val ids = list.map { it.id }.toSet()
        pinned.value = pinned.value - ids
        savePinned()
        ids.filter { !(Prefs.downloadLikes && it in likedIds.value) }.forEach(::removeDownload)
    }

    private fun savePinned() {
        val list = pinned.value.values.toList()
        scope.launch(Dispatchers.IO) { runCatching { saveTracks(pinnedFile, list) } }
    }

    /** Всё, что лежит на телефоне: лайки и ручные загрузки. */
    fun downloadedTracks(): List<Track> {
        val ids = downloadedIds.value
        val fromLikes = likes.value.filter { it.id in ids }
        val seen = fromLikes.map { it.id }.toSet()
        return fromLikes + pinned.value.values.filter { it.id in ids && it.id !in seen }
    }

    // ---------- Мне нравится ----------

    fun loadLikes() = refreshLikes(quiet = false)

    /** [quiet] — не сообщать, что нет соединения: на экране уже есть список, сохранённый на телефоне. */
    private fun refreshLikes(quiet: Boolean) {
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
                likesStale = false
                // Убираем загрузки треков, с которых сняли лайк в другом приложении.
                (downloadedIds.value - likedIds.value - pinned.value.keys).forEach(::removeDownload)
                syncDownloads()
            } catch (e: Exception) {
                if (!quiet || e !is IOException) messages.emit(errText(e))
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
        var playable = all.filter { it.available }
        if (!online.value) {
            // Без сети оставляем только то, что уже есть на телефоне.
            val target = all.getOrNull(index)
            playable = playable.filter { playableOffline(it.id) }
            if (playable.isEmpty()) {
                messages.tryEmit("Нет сети — здесь нет скачанных треков")
                return
            }
            if (target != null && target !in playable && !shuffled) messages.tryEmit("Нет сети — этот трек не скачан")
        }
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
                if (wasLiked) { if (t.id !in pinned.value) removeDownload(t.id) } else {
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

    /** Попросили следующий трек, а волна ещё догружается — переключить сразу после загрузки. */
    @Volatile private var advanceAfterLoad = false

    fun next() {
        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
        else if (source.value == Source.WAVE) { advanceAfterLoad = true; loadMoreWave() }
    }

    fun prev() {
        if (player.currentPosition > 3000 || !player.hasPreviousMediaItem()) player.seekTo(0)
        else player.seekToPreviousMediaItem()
    }

    /** Сразу на предыдущий трек (без перемотки в начало текущего). false — предыдущего нет. */
    fun prevTrack(): Boolean {
        if (!player.hasPreviousMediaItem()) { player.seekTo(0); return false }
        player.seekToPreviousMediaItem()
        return true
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

    /** Повтор: выкл → всё → трек → выкл. В волне «всё» не имеет смысла — только трек. */
    fun cycleRepeat() {
        val wave = source.value == Source.WAVE
        setRepeat(
            when (player.repeatMode) {
                Player.REPEAT_MODE_OFF -> if (wave) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            },
        )
    }

    private fun setRepeat(mode: Int) {
        player.repeatMode = mode
        repeatMode.value = mode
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
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            while (loggedIn.value && online.value) {
                val skip = downloadedIds.value + failedDownloads
                val likesOn = Prefs.downloadLikes
                val id = (if (likesOn) urgentDownloads.firstOrNull { it in likedIds.value && it !in skip } else null)
                    ?: pinned.value.keys.firstOrNull { it !in skip }
                    ?: if (likesOn && Prefs.unmetered) likes.value.firstOrNull { it.available && it.id !in skip }?.id else null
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
        if (!on) {
            downloadJob?.cancel()
            downloadWriter?.cancel()
        }
        syncDownloads() // ручные загрузки продолжаются
    }

    /** Сколько ручных загрузок ещё в очереди. */
    fun pendingPinned(): Int = (pinned.value.keys - downloadedIds.value - failedDownloads).size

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
        pinned.value = emptyMap()
        runCatching { pinnedFile.delete() }
        for (k in downloads.keys.toList()) runCatching { downloads.removeResource(k) }
    }

    fun cacheBytes(): Long = cache.cacheSpace

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        prefetchWriter?.cancel()
        for (k in cache.keys.toList()) runCatching { cache.removeResource(k) }
    }

    fun errText(e: Throwable): String = when (e) {
        is ApiException -> e.message ?: "Ошибка ${e.code}"
        is IOException -> if (Prefs.offline) "Включён офлайн-режим" else "Нет соединения с сервером"
        else -> e.message ?: e.toString()
    }
}
