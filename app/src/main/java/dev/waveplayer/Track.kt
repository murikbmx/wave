package dev.waveplayer

data class Artist(val id: String, val name: String, val coverUrl: String? = null)

data class Album(
    val id: String,
    val title: String,
    val year: Int?,
    val coverUrl: String?,
    val artists: String,
)

data class PlaylistRef(
    val uid: Long,
    val kind: Long,
    val title: String,
    val coverUrl: String?,
    val trackCount: Int,
    val subtitle: String = "",
    val revision: Int = 0,
)

data class Track(
    val id: String,
    val albumId: String?,
    val title: String,
    val artists: String,
    val coverUrl: String?,
    /** Вырезанный по контуру портрет исполнителя (PNG с прозрачным фоном), есть не у всех. */
    val artistCutoutUrl: String? = null,
    val durationMs: Long,
    val available: Boolean,
    val artistList: List<Artist> = emptyList(),
    val hasLyrics: Boolean = false,
    val hasSyncLyrics: Boolean = false,
    /** Интегральная громкость по EBU R128 (LUFS), если Яндекс её прислал. */
    val loudness: Double? = null,
    /** Когда в треке заканчивается звук (мс): дальше обычно тишина. */
    val fadeOutEndMs: Long? = null,
) {
    /** Ссылка на трек на сайте Яндекс Музыки. */
    val shareUrl: String get() =
        if (albumId != null) "https://music.yandex.ru/album/$albumId/track/$id" else "https://music.yandex.ru/track/$id"

    /** Идентификатор в формате «трек:альбом», который ждут лайки и «Моя волна». */
    val key: String get() = if (albumId != null) "$id:$albumId" else id
}

/** Строка текста песни; [timeMs] = null у обычного (не синхронного) текста. */
data class LyricLine(val timeMs: Long?, val text: String)
