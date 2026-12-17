package dev.waveplayer

import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import android.util.Base64
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : Exception(message)

/**
 * Минимальный клиент неофициального API Яндекс Музыки (по образцу библиотеки
 * MarshalX/yandex-music-api). Все методы блокирующие — вызывать вне главного потока.
 */
class YandexApi(private val token: () -> String?) {

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun request(url: String): Request.Builder {
        val b = Request.Builder().url(url)
            .header("X-Yandex-Music-Client", "YandexMusicAndroid/24023621")
            .header("Accept-Language", "ru")
        token()?.let { b.header("Authorization", "OAuth $it") }
        return b
    }

    private fun call(req: Request): String = http.newCall(req).execute().use { r ->
        val body = r.body?.string().orEmpty()
        if (!r.isSuccessful) {
            val msg = if (r.code == 401) "Токен недействителен или устарел" else "Ошибка сервера ${r.code}"
            throw ApiException(r.code, msg)
        }
        body
    }

    private fun get(path: String) = JSONObject(call(request(BASE + path).get().build()))

    private fun postForm(path: String, form: Map<String, String>): JSONObject {
        val fb = FormBody.Builder()
        form.forEach { (k, v) -> fb.add(k, v) }
        return JSONObject(call(request(BASE + path).post(fb.build()).build()))
    }

    private fun postJson(path: String, json: JSONObject): JSONObject {
        val body = json.toString().toRequestBody("application/json".toMediaType())
        return JSONObject(call(request(BASE + path).post(body).build()))
    }

    data class Account(val uid: Long, val login: String, val hasPlus: Boolean)

    fun account(): Account {
        val r = get("/account/status").getJSONObject("result")
        val acc = r.getJSONObject("account")
        if (!acc.has("uid")) throw ApiException(401, "Токен недействителен")
        return Account(
            uid = acc.getLong("uid"),
            login = acc.str("login"),
            hasPlus = r.optJSONObject("plus")?.optBoolean("hasPlus") ?: false,
        )
    }

    /** id треков из «Мне нравится», новые сверху. */
    fun likedTrackIds(uid: Long): List<String> {
        val arr = get("/users/$uid/likes/tracks?if-modified-since-revision=0")
            .getJSONObject("result").getJSONObject("library").getJSONArray("tracks")
        return (0 until arr.length()).map { arr.getJSONObject(it).getString("id") }
    }

    fun tracks(ids: List<String>): List<Track> {
        if (ids.isEmpty()) return emptyList()
        val res = postForm("/tracks", mapOf("track-ids" to ids.joinToString(","), "with-positions" to "true"))
            .getJSONArray("result")
        return (0 until res.length()).mapNotNull { parseTrack(res.getJSONObject(it)) }
    }

    fun setLike(uid: Long, trackKey: String, liked: Boolean) {
        val action = if (liked) "add-multiple" else "remove"
        postForm("/users/$uid/likes/tracks/$action", mapOf("track-ids" to trackKey))
    }

    fun dislike(uid: Long, trackKey: String) {
        postForm("/users/$uid/dislikes/tracks/add-multiple", mapOf("track-ids" to trackKey))
    }

    /** Сервер не знает такую сессию волны (истекла) — нужно начать новую. */
    class UnknownSessionException : Exception("Сессия волны истекла")

    data class WaveBatch(val sessionId: String, val batchId: String?, val tracks: List<Track>)

    /**
     * Начинает сессию волны. [seeds] — станция ("user:onyourwave", "track:…", "artist:…")
     * и настройки ("settingDiversity:discover"…). [queue] — уже сыгранные треки, чтобы не повторялись.
     */
    fun waveStart(seeds: List<String>, queue: List<String> = emptyList()): WaveBatch {
        val body = JSONObject()
            .put("seeds", org.json.JSONArray(seeds))
            .put("includeTracksInResponse", true)
            .put("includeWaveModel", false)
            .put("interactive", true)
        if (queue.isNotEmpty()) body.put("queue", org.json.JSONArray(queue))
        val root = postJson("/rotor/session/new", body)
        val r = root.optJSONObject("result") ?: root
        val id = r.str("radioSessionId")
        if (id.isEmpty()) throw ApiException(0, "Волна не запустилась")
        return WaveBatch(id, r.str("batchId").ifEmpty { null }, parseSequence(r))
    }

    /** Следующая порция треков. [queue] — ключи треков в очереди, последний — тот, после которого продолжать. */
    fun waveNext(sessionId: String, queue: List<String>): WaveBatch {
        val root = postJson("/rotor/session/$sessionId/tracks", JSONObject().put("queue", org.json.JSONArray(queue)))
        val r = root.optJSONObject("result") ?: root
        if (r.optBoolean("unknownSession") || r.optBoolean("terminated")) throw UnknownSessionException()
        return WaveBatch(sessionId, r.str("batchId").ifEmpty { null }, parseSequence(r))
    }

    private fun parseSequence(r: JSONObject): List<Track> {
        val seq = r.optJSONArray("sequence") ?: return emptyList()
        return (0 until seq.length()).mapNotNull { i ->
            seq.optJSONObject(i)?.optJSONObject("track")?.let(::parseTrack)
        }
    }

    /** Обратная связь для волны: radioStarted, trackStarted, trackFinished, skip. */
    fun waveFeedback(sessionId: String, type: String, batchId: String?, trackKey: String? = null, playedSec: Double? = null) {
        val event = JSONObject().put("type", type).put("timestamp", isoNow())
        trackKey?.let { event.put("trackId", it) }
        playedSec?.let { event.put("totalPlayedSeconds", it) }
        val body = JSONObject().put("event", event)
        batchId?.let { body.put("batchId", it) }
        if (type == "radioStarted") body.put("from", "radio-mobile-user-onyourwave")
        postJson("/rotor/session/$sessionId/feedback", body)
    }

    private fun isoNow(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            .format(java.util.Date())

    // ---------- Настройки волны ----------

    /** Настройки «Моей волны». Хранятся в приложении и передаются сидами при старте сессии. */
    data class WaveSettings(val mood: String, val diversity: String, val language: String) {
        val seeds: List<String> get() = buildList {
            if (mood != "all") add("settingMoodEnergy:$mood")
            if (diversity != "default") add("settingDiversity:$diversity")
            if (language != "any") add("settingLanguage:$language")
        }
    }

    // ---------- Поиск, артисты, альбомы, плейлисты ----------

    data class SearchResult(
        val tracks: List<Track>,
        val artists: List<Artist>,
        val albums: List<Album>,
        val playlists: List<PlaylistRef>,
    )

    fun search(text: String): SearchResult {
        val r = get("/search?type=all&page=0&nocorrect=false&text=" + enc(text)).getJSONObject("result")
        fun arr(k: String) = r.optJSONObject(k)?.optJSONArray("results")
        return SearchResult(
            tracks = arr("tracks").objects().mapNotNull(::parseTrack),
            artists = arr("artists").objects().map(::parseArtist),
            albums = arr("albums").objects().map(::parseAlbum),
            playlists = arr("playlists").objects().mapNotNull(::parsePlaylist),
        )
    }

    data class ArtistPage(val artist: Artist, val popular: List<Track>, val albums: List<Album>, val similar: List<Artist>)

    fun artist(id: String): ArtistPage {
        val r = get("/artists/$id/brief-info").getJSONObject("result")
        return ArtistPage(
            artist = parseArtist(r.getJSONObject("artist")),
            popular = r.optJSONArray("popularTracks").objects().mapNotNull(::parseTrack),
            albums = r.optJSONArray("albums").objects().map(::parseAlbum),
            similar = r.optJSONArray("similarArtists").objects().map(::parseArtist),
        )
    }

    /** Все треки артиста, по популярности. */
    fun artistTracks(id: String): List<Track> =
        get("/artists/$id/tracks?page=0&page-size=200").getJSONObject("result")
            .optJSONArray("tracks").objects().mapNotNull(::parseTrack)

    fun album(id: String): Pair<Album, List<Track>> {
        val r = get("/albums/$id/with-tracks").getJSONObject("result")
        val vols = r.optJSONArray("volumes")
        val tracks = (0 until (vols?.length() ?: 0)).flatMap { vols!!.optJSONArray(it).objects().mapNotNull(::parseTrack) }
        return parseAlbum(r) to tracks
    }

    fun myPlaylists(uid: Long): List<PlaylistRef> =
        get("/users/$uid/playlists/list").optJSONArray("result").objects().mapNotNull(::parsePlaylist)

    /** «Плейлист дня», «Премьера», «Дежавю», «Тайник» и т. п. */
    fun personalPlaylists(): List<PlaylistRef> {
        val blocks = get("/landing3?blocks=personalplaylists").getJSONObject("result").optJSONArray("blocks")
        return blocks.objects().flatMap { b ->
            b.optJSONArray("entities").objects().mapNotNull { e ->
                val d = e.optJSONObject("data") ?: return@mapNotNull null
                d.optJSONObject("data")?.let(::parsePlaylist)?.copy(subtitle = d.str("description"))
            }
        }
    }

    fun playlistTracks(uid: Long, kind: Long): List<Track> {
        val r = get("/users/$uid/playlists/$kind").getJSONObject("result")
        val items = r.optJSONArray("tracks").objects()
        val full = items.mapNotNull { it.optJSONObject("track")?.let(::parseTrack) }
        if (full.size == items.size) return full
        // Иногда приходят только id — догружаем треки отдельно.
        val ids = items.map { it.str("id") }.filter { it.isNotEmpty() }
        return ids.chunked(200).flatMap(::tracks)
    }

    /** Создаёт свой плейлист (приватный — его видите только вы). */
    fun createPlaylist(uid: Long, title: String): PlaylistRef {
        val r = postForm("/users/$uid/playlists/create", mapOf("title" to title, "visibility" to "private"))
            .getJSONObject("result")
        return parsePlaylist(r) ?: throw ApiException(500, "Не удалось создать плейлист")
    }

    /** Добавляет треки в начало своего плейлиста одним запросом (в том же порядке). */
    fun addTracksToPlaylist(uid: Long, kind: Long, list: List<Track>) {
        if (list.isEmpty()) return
        val rev = get("/users/$uid/playlists/$kind").getJSONObject("result").optInt("revision")
        val arr = org.json.JSONArray()
        list.forEach { t -> arr.put(JSONObject().put("id", t.id).also { j -> t.albumId?.let { j.put("albumId", it) } }) }
        val diff = org.json.JSONArray().put(JSONObject().put("op", "insert").put("at", 0).put("tracks", arr))
        postForm("/users/$uid/playlists/$kind/change-relative", mapOf("diff" to diff.toString(), "revision" to rev.toString()))
    }

    fun deletePlaylist(uid: Long, kind: Long) {
        call(request("$BASE/users/$uid/playlists/$kind/delete").post(FormBody.Builder().build()).build())
    }

    /** Добавляет трек в начало своего плейлиста. Ревизию берём свежую, чтобы не было конфликта. */
    fun addToPlaylist(uid: Long, kind: Long, t: Track) {
        val rev = get("/users/$uid/playlists/$kind").getJSONObject("result").optInt("revision")
        val trackJson = JSONObject().put("id", t.id)
        t.albumId?.let { trackJson.put("albumId", it) }
        val diff = org.json.JSONArray().put(
            JSONObject().put("op", "insert").put("at", 0).put("tracks", org.json.JSONArray().put(trackJson)),
        )
        postForm("/users/$uid/playlists/$kind/change-relative", mapOf("diff" to diff.toString(), "revision" to rev.toString()))
    }

    // ---------- Текст песни ----------

    /** Синхронный текст (LRC), если есть, иначе обычный. null — текста нет. */
    fun lyrics(trackId: String, synced: Boolean): List<LyricLine>? {
        for (format in if (synced) listOf("LRC", "TEXT") else listOf("TEXT")) {
            val ts = System.currentTimeMillis() / 1000
            val mac = Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec(LYRICS_KEY.toByteArray(), "HmacSHA256"))
            }
            val sign = Base64.encodeToString(mac.doFinal("$trackId$ts".toByteArray()), Base64.NO_WRAP)
            val url = runCatching {
                get("/tracks/$trackId/lyrics?format=$format&timeStamp=$ts&sign=${enc(sign)}")
                    .getJSONObject("result").str("downloadUrl")
            }.getOrNull()?.ifEmpty { null } ?: continue
            val text = http.newCall(Request.Builder().url(url).build()).execute().use { it.body?.string() }
                ?: continue
            val lines = if (format == "LRC") parseLrc(text) else
                text.lines().map { LyricLine(null, it.trim()) }
            if (lines.any { it.text.isNotBlank() }) return lines
        }
        return null
    }

    /**
     * Прямая ссылка на аудио. Берётся вариант с наибольшим битрейтом, не выше [targetKbps];
     * если такого нет — самый «лёгкий» из доступных.
     */
    fun streamUrl(trackId: String, quality: Quality): String {
        if (quality == Quality.LOSSLESS) {
            runCatching { return losslessUrl(trackId) }
        }
        val targetKbps = quality.kbps
        val arr = get("/tracks/$trackId/download-info").getJSONArray("result")
        data class Opt(val codec: String, val kbps: Int, val url: String, val preview: Boolean)
        val all = (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            Opt(it.str("codec"), it.optInt("bitrateInKbps"), it.str("downloadInfoUrl"), it.optBoolean("preview"))
        }.filter { it.url.isNotEmpty() }
        val pool = all.filter { !it.preview }.ifEmpty { all }
        if (pool.isEmpty()) throw ApiException(404, "Трек недоступен для воспроизведения")
        val fitting = pool.filter { it.kbps <= targetKbps }
        val chosen = if (fitting.isNotEmpty()) {
            fitting.maxWith(compareBy<Opt>({ it.kbps }, { if (it.codec == "mp3") 1 else 0 }))
        } else {
            pool.minBy { it.kbps }
        }

        val xml = call(request(chosen.url).get().build())
        fun tag(n: String) = Regex("<$n>(.*?)</$n>").find(xml)?.groupValues?.get(1)
            ?: throw ApiException(500, "Не удалось получить ссылку на трек")
        val host = tag("host")
        val path = tag("path")
        val ts = tag("ts")
        val s = tag("s")
        val sign = md5(SIGN_SALT + path.substring(1) + s)
        return "https://$host/get-mp3/$sign/$ts$path"
    }

    /**
     * Ссылка через /get-file-info (как в десктопном клиенте). Сервер сам отдаёт лучший
     * доступный кодек: FLAC, если у трека есть lossless, иначе AAC/MP3.
     */
    private fun losslessUrl(trackId: String): String =
        fileInfo(trackId, listOf("flac", "flac-mp4", "aac-mp4", "he-aac-mp4", "aac", "he-aac", "mp3")).first

    /** Ссылка и кодек из /get-file-info: сервер берёт первый подходящий из [codecs]. */
    private fun fileInfo(trackId: String, codecs: List<String>): Pair<String, String> {
        val ts = System.currentTimeMillis() / 1000
        val transport = "raw"
        val msg = "$ts$trackId" + "lossless" + codecs.joinToString("") + transport
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(FILE_INFO_KEY.toByteArray(), "HmacSHA256"))
        }
        val sign = Base64.encodeToString(mac.doFinal(msg.toByteArray()), Base64.NO_WRAP).dropLast(1)
        val url = "$BASE/get-file-info?ts=$ts&trackId=${enc(trackId)}&quality=lossless" +
            "&codecs=${enc(codecs.joinToString(","))}&transports=$transport&sign=${enc(sign)}"
        val req = request(url).header("X-Yandex-Music-Client", DESKTOP_CLIENT).get().build()
        val info = JSONObject(call(req)).getJSONObject("result").getJSONObject("downloadInfo")
        if (info.str("transport") != "raw") throw ApiException(500, "Неподдерживаемый формат")
        return info.str("url").ifEmpty { throw ApiException(404, "Нет ссылки") } to info.str("codec")
    }

    /** MP3 с наибольшим битрейтом (обычно 320 кбит/с) через /download-info. */
    private fun mp3Url(trackId: String): String {
        val arr = get("/tracks/$trackId/download-info").getJSONArray("result")
        val opts = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.str("codec") == "mp3" && it.str("downloadInfoUrl").isNotEmpty() }
        val best = (opts.filter { !it.optBoolean("preview") }.ifEmpty { opts })
            .maxByOrNull { it.optInt("bitrateInKbps") } ?: throw ApiException(404, "Нет MP3 для этого трека")
        val xml = call(request(best.str("downloadInfoUrl")).get().build())
        fun tag(n: String) = Regex("<$n>(.*?)</$n>").find(xml)?.groupValues?.get(1)
            ?: throw ApiException(500, "Не удалось получить ссылку на трек")
        val path = tag("path")
        return "https://${tag("host")}/get-mp3/${md5(SIGN_SALT + path.substring(1) + tag("s"))}/${tag("ts")}$path"
    }

    /**
     * Ссылка на файл для сохранения в память телефона и его кодек. С [flac] — «flac» / «flac-mp4»
     * (FLAC в контейнере MP4 — так Яндекс отдаёт почти весь lossless), а если FLAC у трека нет —
     * «mp3». Без [flac] — сразу MP3 (обычно 320 кбит/с). Ничего не перекодируется.
     */
    fun fileUrl(trackId: String, flac: Boolean): Pair<String, String> {
        if (flac) {
            runCatching { fileInfo(trackId, listOf("flac", "flac-mp4", "mp3")) }
                .onFailure { android.util.Log.w("Saver", "get-file-info не ответил для $trackId", it) }
                .getOrNull()?.let { (url, codec) ->
                    if (codec == "flac" || codec == "flac-mp4" || codec == "mp3") return url to codec
                }
        }
        return mp3Url(trackId) to "mp3"
    }

    /** Сведения для тегов файла: альбом, год, номер трека, жанр, большая обложка. */
    data class FileMeta(val album: String?, val year: Int?, val trackNo: Int?, val genre: String?, val coverUrl: String?)

    fun fileMeta(trackId: String): FileMeta {
        val o = postForm("/tracks", mapOf("track-ids" to trackId, "with-positions" to "true"))
            .getJSONArray("result").getJSONObject(0)
        val al = o.optJSONArray("albums")?.optJSONObject(0)
        val coverRaw = o.str("coverUri").ifEmpty { al?.str("coverUri").orEmpty() }
        return FileMeta(
            album = al?.str("title")?.ifEmpty { null },
            year = al?.optInt("year")?.takeIf { it > 0 },
            trackNo = al?.optJSONObject("trackPosition")?.optInt("index")?.takeIf { it > 0 },
            genre = al?.str("genre")?.ifEmpty { null },
            coverUrl = coverRaw.ifEmpty { null }?.let { "https://" + it.replace("%%", "1000x1000") },
        )
    }

    companion object {
        private const val FILE_INFO_KEY = "kzqU4XhfCaY6B6JTHODeq5"
        private const val DESKTOP_CLIENT = "YandexMusicDesktopAppWindows/5.95.0"
        const val BASE = "https://api.music.yandex.net"
        const val WAVE = "user:onyourwave"
        private const val SIGN_SALT = "XGRlBW9FXlekgbPrRHuSiA"
        private const val LYRICS_KEY = "p93jhgh689SBReK6ghtw62"

        private fun org.json.JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

        private fun img(raw: String?, size: String = "400x400"): String? =
            raw?.ifEmpty { null }?.let { "https://" + it.replace("%%", size) }

        fun parseArtist(o: JSONObject) = Artist(
            id = o.str("id"),
            name = o.str("name"),
            coverUrl = img(o.optJSONObject("cover")?.str("uri")),
        )

        fun parseAlbum(o: JSONObject): Album {
            val arts = o.optJSONArray("artists").objects().map { it.str("name") }.filter { it.isNotEmpty() }
            return Album(
                id = o.str("id"),
                title = o.str("title") + o.str("version").let { if (it.isNotEmpty()) " ($it)" else "" },
                year = o.optInt("year").takeIf { it > 0 },
                coverUrl = img(o.str("coverUri")),
                artists = arts.joinToString(", "),
            )
        }

        fun parsePlaylist(o: JSONObject): PlaylistRef? {
            val uid = o.optLong("uid").takeIf { it > 0 } ?: o.optJSONObject("owner")?.optLong("uid") ?: return null
            val kind = o.optLong("kind", -1).takeIf { it >= 0 } ?: return null
            val cover = o.optJSONObject("cover")
            val coverRaw = cover?.str("uri")?.ifEmpty { null }
                ?: cover?.optJSONArray("itemsUri")?.optString(0)?.ifEmpty { null }
                ?: o.str("ogImage")
            return PlaylistRef(uid, kind, o.str("title"), img(coverRaw), o.optInt("trackCount"), revision = o.optInt("revision"))
        }

        private val LRC_TIME = Regex("""\[(\d+):(\d+)(?:[.:](\d+))?]""")

        fun parseLrc(text: String): List<LyricLine> = text.lines().flatMap { line ->
            val times = LRC_TIME.findAll(line).toList()
            if (times.isEmpty()) return@flatMap emptyList()
            val body = line.substring(times.last().range.last + 1).trim()
            times.map { m ->
                val (mm, ss, frac) = m.destructured
                val ms = frac.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
                LyricLine(mm.toLong() * 60_000 + ss.toLong() * 1000 + ms, body)
            }
        }.sortedBy { it.timeMs }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        private fun md5(s: String): String =
            MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k)

        fun parseTrack(o: JSONObject): Track? {
            val id = o.str("id")
            if (id.isEmpty()) return null
            val album = o.optJSONArray("albums")?.optJSONObject(0)
            val version = o.str("version")
            val title = o.str("title") + if (version.isNotEmpty()) " ($version)" else ""
            val arts = o.optJSONArray("artists")
            val artists = if (arts == null) "" else (0 until arts.length())
                .mapNotNull { arts.optJSONObject(it)?.str("name") }
                .filter { it.isNotEmpty() }
                .joinToString(", ")
            val cutoutRaw = arts?.let { a ->
                (0 until a.length()).firstNotNullOfOrNull { i ->
                    a.optJSONObject(i)?.optJSONObject("cutoutCover")?.str("uri")?.ifEmpty { null }
                }
            }
            val coverRaw = o.str("coverUri").ifEmpty { album?.str("coverUri").orEmpty() }
            val cover = if (coverRaw.isEmpty()) null else "https://" + coverRaw.replace("%%", "400x400")
            val artistList = arts.objects().map(::parseArtist).filter { it.id.isNotEmpty() }
            val li = o.optJSONObject("lyricsInfo")
            val r128 = o.optJSONObject("r128")
            val fade = o.optJSONObject("fade")
            return Track(
                artistList = artistList,
                hasLyrics = li?.optBoolean("hasAvailableTextLyrics") == true || li?.optBoolean("hasAvailableSyncLyrics") == true ||
                    o.optBoolean("lyricsAvailable"),
                hasSyncLyrics = li?.optBoolean("hasAvailableSyncLyrics") == true,
                loudness = r128?.optDouble("i")?.takeIf { !it.isNaN() },
                fadeOutEndMs = fade?.optDouble("outStop")?.takeIf { !it.isNaN() && it > 0 }?.let { (it * 1000).toLong() },
                id = id,
                albumId = album?.str("id")?.ifEmpty { null },
                title = title,
                artists = artists,
                coverUrl = cover,
                artistCutoutUrl = cutoutRaw?.let { "https://" + it.replace("%%", "800x800") },
                durationMs = o.optLong("durationMs"),
                available = o.optBoolean("available", true),
            )
        }
    }
}
