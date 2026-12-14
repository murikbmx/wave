@file:OptIn(kotlinx.coroutines.FlowPreview::class)

package dev.waveplayer

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

/**
 * Сохранение треков обычными файлами (MP3 или FLAC) в «Музыка/Волна» — с тегами и обложкой,
 * чтобы их видели другие плееры и проводник. Треки сохраняются по одному, в фоне.
 */
object Saver {
    const val FOLDER = "Волна"
    private lateinit var ctx: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Трек для сохранения; [sub] — подпапка внутри «Музыка/Волна» (для плейлистов), null — сама «Волна». */
    private class Job(val track: Track, val auto: Boolean, val sub: String? = null) {
        val key get() = "${sub.orEmpty()}/${track.id}"
    }
    private val queue = Channel<Job>(Channel.UNLIMITED)
    private val queued = HashSet<String>()

    /** Ручное сохранение: сколько готово и сколько всего в пачке; null — ничего не сохраняется. */
    val progress = MutableStateFlow<Pair<Int, Int>?>(null)

    /** Id треков, которые уже лежат в «Музыке» (сохранены этим приложением). */
    val savedIds = MutableStateFlow<Set<String>>(emptySet())
    private lateinit var savedFile: File

    fun init(c: Context) {
        ctx = c.applicationContext
        savedFile = File(ctx.filesDir, "saved-to-music.txt")
        savedIds.value = runCatching { savedFile.readLines().filter { it.isNotBlank() }.toSet() }.getOrDefault(emptySet())
        scope.launch { worker() }
        // «Сохранять всё»: следим за скачанным и за сетью.
        scope.launch {
            combine(Playback.downloadedIds, Playback.online) { _, _ -> }
                .debounce(3_000)
                .collect { autoSync() }
        }
    }

    /** Ставит в очередь всё скачанное, чего ещё нет в «Музыке». Только по Wi‑Fi. */
    fun autoSync() {
        if (!Prefs.saveAll || !Prefs.unmetered || !Playback.online.value) return
        val todo = Playback.downloadedTracks().filter { it.id !in savedIds.value }
        val jobs = synchronized(queued) { todo.filter { it.available }.map { Job(it, auto = true) }.filter { queued.add(it.key) } }
        jobs.forEach { queue.trySend(it) }
    }

    /** Сохранить плейлист папкой «Музыка/Волна/Название плейлиста» со всеми его треками. */
    fun savePlaylist(title: String, list: List<Track>) = save(list, sub = safeName(title.ifBlank { "Плейлист" }))

    fun save(list: List<Track>, sub: String? = null) {
        val jobs = synchronized(queued) { list.filter { it.available }.map { Job(it, auto = false, sub) }.filter { queued.add(it.key) } }
        if (jobs.isEmpty()) {
            Playback.messages.tryEmit(if (list.any { it.available }) "Уже сохраняется" else "Трек недоступен")
            return
        }
        val (done, total) = progress.value ?: (0 to 0)
        progress.value = done to total + jobs.size
        val fmt = Prefs.saveFormatShort
        val where = "Музыка/$FOLDER" + (sub?.let { "/$it" } ?: "")
        Playback.messages.tryEmit(
            if (jobs.size == 1) "Сохраняю в «$where» ($fmt): ${jobs[0].track.title}"
            else "Сохраняю ${jobs.size} треков в «$where» ($fmt)",
        )
        jobs.forEach { queue.trySend(it) }
    }

    private fun markSaved(id: String) {
        savedIds.value = savedIds.value + id
        runCatching { savedFile.appendText(id + "\n") }
    }

    private suspend fun worker() {
        var saved = 0
        var skipped = 0
        var failed = 0
        var autoSaved = 0
        for (job in queue) {
            val t = job.track
            // Фоновое сохранение — только по Wi‑Fi и пока тумблер включён; остальное подхватим позже.
            if (job.auto && (!Prefs.saveAll || !Prefs.unmetered)) {
                synchronized(queued) { queued.remove(job.key) }
                continue
            }
            val result = runCatching { saveOne(t, job.sub) }.getOrElse { android.util.Log.w("Saver", "Не сохранён ${t.id}", it); null }
            if (result != null && job.sub == null) markSaved(t.id)
            synchronized(queued) { queued.remove(job.key) }
            if (job.auto) {
                if (result == true) autoSaved++
                if (queue.isEmpty && autoSaved > 0) {
                    Playback.messages.tryEmit("Сохранено в «Музыка/$FOLDER»: $autoSaved")
                    autoSaved = 0
                }
                continue
            }
            when (result) {
                true -> saved++
                false -> skipped++
                null -> failed++
            }
            val (done, total) = progress.value ?: (0 to 1)
            if (done + 1 >= total) {
                progress.value = null
                Playback.messages.tryEmit(
                    listOfNotNull(
                        if (saved > 0) "Сохранено в «Музыку»: $saved" else null,
                        if (skipped > 0) "уже были: $skipped" else null,
                        if (failed > 0) "не удалось: $failed" else null,
                    ).joinToString(", ").replaceFirstChar { it.uppercase() },
                )
                saved = 0; skipped = 0; failed = 0
            } else {
                progress.value = done + 1 to total
            }
        }
    }

    /** true — сохранён, false — такой файл уже есть. Ошибка — исключение. */
    private fun saveOne(t: Track, sub: String?): Boolean {
        val flac = Prefs.saveFlac
        val base = fileName(t)
        val path = relPath(sub)
        // Уже лежит: FLAC — всегда достаточно; MP3 — если выбран MP3.
        if (exists(path, "$base.flac") || (!flac && exists(path, "$base.mp3"))) return false

        // Для плейлиста: если трек уже есть в «Музыка/Волна» — просто копируем, без интернета.
        if (sub != null) {
            val root = relPath(null)
            listOf("$base.flac", "$base.mp3").firstOrNull { exists(root, it) }?.let { name ->
                if (exists(path, name)) return false
                val tmp = File(File(ctx.cacheDir, "save").apply { mkdirs() }, "${t.id}.copy")
                try {
                    open(root, name)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                    publish(tmp, path, name, if (name.endsWith(".flac")) "audio/flac" else "audio/mpeg")
                    return true
                } finally { tmp.delete() }
            }
        }

        val api = Playback.api
        val (url, codec) = api.fileUrl(t.id, flac)
        val ext = if (codec == "mp3") "mp3" else "flac"
        val name = "$base.$ext"
        if (exists(path, name)) return false
        val meta = runCatching { api.fileMeta(t.id) }.getOrNull()

        val dir = File(ctx.cacheDir, "save").apply { mkdirs() }
        val raw = File(dir, "${t.id}.raw")
        val unpacked = File(dir, "${t.id}.unpacked")
        val out = File(dir, "${t.id}.$ext")
        try {
            download(url, raw)
            if (codec == "flac-mp4") { Mp4Flac.unpack(raw, unpacked); unpacked.renameTo(raw) }
            val cover = (meta?.coverUrl ?: t.coverUrl)?.let { runCatching { fetch(it) }.getOrNull() }
            val tags = Tags(t.title, t.artists, meta?.album, meta?.year, meta?.trackNo, meta?.genre, cover)
            if (ext == "flac") Tagger.flac(raw, out, tags) else Tagger.mp3(raw, out, tags)
            publish(out, path, name, if (ext == "flac") "audio/flac" else "audio/mpeg")
            // Сохранили FLAC вместо старого MP3 этого же трека — MP3 убираем, чтобы не было дублей.
            if (ext == "flac") remove(path, "$base.mp3")
            return true
        } finally {
            raw.delete(); unpacked.delete(); out.delete()
        }
    }

    private fun fileName(t: Track): String = safeName("${t.artists.ifEmpty { "Неизвестный исполнитель" }} - ${t.title}")

    private fun safeName(s: String) = s.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim().take(150)

    private fun download(url: String, to: File) {
        Playback.api.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            to.outputStream().use { o -> r.body!!.byteStream().copyTo(o) }
        }
    }

    private fun fetch(url: String): ByteArray =
        Playback.api.http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            r.body!!.bytes()
        }

    // ---------- Папка «Музыка/Волна» ----------

    /** Путь для MediaStore: «Music/Волна/» или «Music/Волна/<подпапка>/». */
    private fun relPath(sub: String?) = Environment.DIRECTORY_MUSIC + "/" + FOLDER + "/" + (sub?.let { "$it/" } ?: "")

    private fun legacyDir(path: String) = File(Environment.getExternalStorageDirectory(), path)

    private fun find(path: String, name: String): android.net.Uri? {
        ctx.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
            arrayOf(path, name), null,
        )?.use { c ->
            if (c.moveToFirst()) return android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0))
        }
        return null
    }

    private fun remove(path: String, name: String) {
        runCatching {
            if (Build.VERSION.SDK_INT < 29) File(legacyDir(path), name).delete()
            else find(path, name)?.let { ctx.contentResolver.delete(it, null, null) }
        }
    }

    private fun exists(path: String, name: String): Boolean =
        if (Build.VERSION.SDK_INT < 29) File(legacyDir(path), name).exists() else find(path, name) != null

    private fun open(path: String, name: String): InputStream? =
        if (Build.VERSION.SDK_INT < 29) File(legacyDir(path), name).takeIf { it.exists() }?.inputStream()
        else find(path, name)?.let { ctx.contentResolver.openInputStream(it) }

    private fun publish(file: File, path: String, name: String, mime: String) {
        if (Build.VERSION.SDK_INT < 29) {
            val dest = File(legacyDir(path).apply { mkdirs() }, name)
            file.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(ctx, arrayOf(dest.path), arrayOf(mime), null)
            return
        }
        val cr = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Не удалось создать файл")
        try {
            cr.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            cr.delete(uri, null, null)
            throw e
        }
    }
}

/**
 * Достаёт FLAC из контейнера MP4 без перекодирования: заголовок берётся из блока dfLa,
 * аудиокадры — по таблице сэмплов (stsz/stsc/stco). Звук получается бит в бит тот же.
 */
object Mp4Flac {
    private class Box(val type: String, val start: Long, val body: Long, val end: Long)

    fun unpack(src: File, dst: File) {
        RandomAccessFile(src, "r").use { f ->
            fun children(from: Long, to: Long): List<Box> {
                val out = ArrayList<Box>()
                var o = from
                while (o + 8 <= to) {
                    f.seek(o)
                    var size = f.readInt().toLong() and 0xffffffffL
                    val type = ByteArray(4).also { f.readFully(it) }.toString(Charsets.ISO_8859_1)
                    var head = 8L
                    if (size == 1L) { size = f.readLong(); head = 16 }
                    if (size == 0L) size = to - o
                    if (size < head) break
                    out += Box(type, o, o + head, o + size)
                    o += size
                }
                return out
            }
            fun Box.child(t: String) = children(body, end).firstOrNull { it.type == t }
                ?: throw IllegalStateException("Нет блока $t")
            fun Box.bytes(): ByteArray { f.seek(body); return ByteArray((end - body).toInt()).also { f.readFully(it) } }

            val moov = children(0, f.length()).firstOrNull { it.type == "moov" } ?: throw IllegalStateException("Нет moov")
            val trak = children(moov.body, moov.end).firstOrNull { tr ->
                runCatching { tr.child("mdia").child("minf").child("stbl").child("stsd") }.isSuccess
            } ?: throw IllegalStateException("Нет дорожки")
            val stbl = trak.child("mdia").child("minf").child("stbl")
            val stsd = stbl.child("stsd")
            // stsd: версия/флаги (4) + число записей (4), дальше запись fLaC: 8 байт заголовок + 28 байт аудио‑полей.
            val fLaC = children(stsd.body + 8, stsd.end).firstOrNull { it.type == "fLaC" }
                ?: throw IllegalStateException("Это не FLAC")
            val dfLa = children(fLaC.body + 28, fLaC.end).firstOrNull { it.type == "dfLa" }
                ?: throw IllegalStateException("Нет dfLa")
            val meta = dfLa.bytes().copyOfRange(4, (dfLa.end - dfLa.body).toInt()) // без версии/флагов

            val stsz = java.nio.ByteBuffer.wrap(stbl.child("stsz").bytes())
            stsz.int
            val fixed = stsz.int
            val count = stsz.int
            val sizes = IntArray(count) { if (fixed != 0) fixed else stsz.int }

            val stscB = java.nio.ByteBuffer.wrap(stbl.child("stsc").bytes())
            stscB.int
            val stsc = Array(stscB.int) { intArrayOf(stscB.int, stscB.int, stscB.int) }

            val co = children(stbl.body, stbl.end).firstOrNull { it.type == "stco" || it.type == "co64" }
                ?: throw IllegalStateException("Нет stco")
            val coB = java.nio.ByteBuffer.wrap(co.bytes())
            coB.int
            val chunks = LongArray(coB.int) { if (co.type == "co64") coB.long else coB.int.toLong() and 0xffffffffL }

            dst.outputStream().buffered(1 shl 16).use { o ->
                o.write("fLaC".toByteArray())
                o.write(meta)
                var sample = 0
                var entry = 0
                val buf = ByteArray(1 shl 16)
                for (ci in chunks.indices) {
                    while (entry + 1 < stsc.size && stsc[entry + 1][0] <= ci + 1) entry++
                    var off = chunks[ci]
                    repeat(stsc[entry][1]) {
                        if (sample >= count) return@repeat
                        var left = sizes[sample]
                        f.seek(off)
                        while (left > 0) {
                            val n = f.read(buf, 0, minOf(left, buf.size))
                            if (n <= 0) throw IllegalStateException("Файл обрезан")
                            o.write(buf, 0, n); left -= n
                        }
                        off += sizes[sample]
                        sample++
                    }
                }
                if (sample != count) throw IllegalStateException("Не все кадры на месте")
            }
        }
    }
}

data class Tags(
    val title: String,
    val artist: String,
    val album: String?,
    val year: Int?,
    val trackNo: Int?,
    val genre: String?,
    val cover: ByteArray?,
)

/** Запись тегов: ID3v2.3 для MP3, Vorbis comment + PICTURE для FLAC. */
object Tagger {

    fun mp3(src: File, dst: File, t: Tags) {
        val frames = ByteArrayOutputStream()
        fun text(id: String, v: String?) {
            if (v.isNullOrEmpty()) return
            frame(frames, id, byteArrayOf(1) + v.toByteArray(Charsets.UTF_16)) // UTF‑16 с BOM
        }
        text("TIT2", t.title)
        text("TPE1", t.artist)
        text("TALB", t.album)
        text("TYER", t.year?.toString())
        text("TRCK", t.trackNo?.toString())
        text("TCON", t.genre)
        t.cover?.let { img ->
            val head = byteArrayOf(0) + mime(img).toByteArray() + byteArrayOf(0, 3, 0) // кодировка, mime, «обложка», пустое описание
            frame(frames, "APIC", head + img)
        }
        val body = frames.toByteArray()
        dst.outputStream().buffered().use { o ->
            o.write("ID3".toByteArray())
            o.write(byteArrayOf(3, 0, 0))
            o.write(syncsafe(body.size))
            o.write(body)
            src.inputStream().buffered().use { i ->
                skipId3(i)
                i.copyTo(o)
            }
        }
    }

    private fun frame(out: ByteArrayOutputStream, id: String, data: ByteArray) {
        out.write(id.toByteArray())
        out.write(be32(data.size))
        out.write(byteArrayOf(0, 0))
        out.write(data)
    }

    /** Пропускает существующий ID3v2 в начале файла, если он есть. */
    private fun skipId3(i: InputStream) {
        i.mark(10)
        val h = ByteArray(10)
        if (i.readNBytesCompat(h) == 10 && h[0] == 'I'.code.toByte() && h[1] == 'D'.code.toByte() && h[2] == '3'.code.toByte()) {
            val size = ((h[6].toInt() and 0x7f) shl 21) or ((h[7].toInt() and 0x7f) shl 14) or
                ((h[8].toInt() and 0x7f) shl 7) or (h[9].toInt() and 0x7f)
            val footer = if (h[5].toInt() and 0x10 != 0) 10 else 0
            var left = (size + footer).toLong()
            while (left > 0) { val n = i.skip(left); if (n <= 0) break; left -= n }
        } else {
            i.reset()
        }
    }

    fun flac(src: File, dst: File, t: Tags) {
        RandomAccessFile(src, "r").use { f ->
            val magic = ByteArray(4); f.readFully(magic)
            if (String(magic) != "fLaC") throw IllegalStateException("Это не FLAC")
            val keep = ArrayList<ByteArray>() // блоки целиком, с заголовком
            while (true) {
                val h = ByteArray(4); f.readFully(h)
                val last = h[0].toInt() and 0x80 != 0
                val type = h[0].toInt() and 0x7f
                val len = ((h[1].toInt() and 0xff) shl 16) or ((h[2].toInt() and 0xff) shl 8) or (h[3].toInt() and 0xff)
                val data = ByteArray(len); f.readFully(data)
                // Старые теги, обложки и заполнение выбрасываем — запишем свои.
                if (type != 1 && type != 4 && type != 6) keep += byteArrayOf((type).toByte(), h[1], h[2], h[3]) + data
                if (last) break
            }
            val vc = vorbisComment(t)
            keep += blockHeader(4, vc.size) + vc
            t.cover?.let { val p = picture(it); if (p.size < 0xFFFFFF) keep += blockHeader(6, p.size) + p }
            val lastIdx = keep.lastIndex
            keep[lastIdx][0] = (keep[lastIdx][0].toInt() or 0x80).toByte()

            dst.outputStream().buffered().use { o ->
                o.write(magic)
                keep.forEach { o.write(it) }
                val buf = ByteArray(1 shl 16)
                while (true) { val n = f.read(buf); if (n <= 0) break; o.write(buf, 0, n) }
            }
        }
    }

    private fun vorbisComment(t: Tags): ByteArray {
        val out = ByteArrayOutputStream()
        val vendor = "Volna".toByteArray()
        val fields = listOfNotNull(
            "TITLE" to t.title, "ARTIST" to t.artist, t.album?.let { "ALBUM" to it },
            t.year?.let { "DATE" to it.toString() }, t.trackNo?.let { "TRACKNUMBER" to it.toString() },
            t.genre?.let { "GENRE" to it },
        ).filter { it.second.isNotEmpty() }.map { "${it.first}=${it.second}".toByteArray() }
        out.write(le32(vendor.size)); out.write(vendor)
        out.write(le32(fields.size))
        fields.forEach { out.write(le32(it.size)); out.write(it) }
        return out.toByteArray()
    }

    private fun picture(img: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val m = mime(img).toByteArray()
        out.write(be32(3)) // обложка спереди
        out.write(be32(m.size)); out.write(m)
        out.write(be32(0)) // без описания
        // Настоящие размеры: часть плееров не показывает обложку с нулевыми шириной/высотой.
        val (w, h) = imageSize(img) ?: (0 to 0)
        out.write(be32(w)); out.write(be32(h))
        out.write(be32(if (w > 0) 24 else 0)) // глубина цвета
        out.write(be32(0)) // палитры нет
        out.write(be32(img.size)); out.write(img)
        return out.toByteArray()
    }

    /** Ширина и высота JPEG (по маркеру SOF) или PNG (по IHDR). */
    private fun imageSize(b: ByteArray): Pair<Int, Int>? {
        fun u16(i: Int) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
        fun u32(i: Int) = (u16(i) shl 16) or u16(i + 2)
        if (b.size > 24 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte()) return u32(16) to u32(20)
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return null
        var i = 2
        while (i + 9 < b.size) {
            if (b[i] != 0xFF.toByte()) { i++; continue }
            val m = b[i + 1].toInt() and 0xff
            if (m == 0xD8 || m == 0x01 || m in 0xD0..0xD7 || m == 0xFF) { i++; continue }
            if (m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) return u16(i + 7) to u16(i + 5)
            i += 2 + u16(i + 2)
        }
        return null
    }

    private fun mime(img: ByteArray) =
        if (img.size > 3 && img[0] == 0x89.toByte() && img[1] == 'P'.code.toByte()) "image/png" else "image/jpeg"

    private fun blockHeader(type: Int, len: Int) =
        byteArrayOf(type.toByte(), (len shr 16).toByte(), (len shr 8).toByte(), len.toByte())

    private fun be32(v: Int) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
    private fun syncsafe(v: Int) = byteArrayOf(
        ((v shr 21) and 0x7f).toByte(), ((v shr 14) and 0x7f).toByte(), ((v shr 7) and 0x7f).toByte(), (v and 0x7f).toByte(),
    )

    private fun InputStream.readNBytesCompat(b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = read(b, n, b.size - n); if (r < 0) break; n += r }
        return n
    }
}
