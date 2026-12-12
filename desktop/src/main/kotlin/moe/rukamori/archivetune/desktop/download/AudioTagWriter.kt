/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.download

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v24Tag
import org.jaudiotagger.tag.images.ArtworkFactory
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.reference.PictureTypes
import java.io.File

/**
 * The tags a downloaded song carries.
 *
 * Only what the track itself states is written: a search result has no year, track number or
 * genre, and inventing them would put wrong data in the file for every player to show.
 */
data class AudioTags(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val sourceUrl: String = "",
    val artwork: ByteArray? = null,
)

/**
 * Writes title, artist, album, cover art and the source link onto a downloaded file.
 *
 * jaudiotagger is the same tagger the phone exports with, so a file downloaded here shows the same
 * metadata there. It cannot write into a WebM/Opus container at all, which is why the download
 * resolver asks for MP4: an untaggable stream would arrive as a nameless blob in other players.
 */
object AudioTagWriter {
    /**
     * The failure, when there is one, names the reason: a stream the tagger cannot read is worth
     * telling the user about, because "saved without tags" alone sounds like a bug in this app.
     */
    fun write(
        file: File,
        tags: AudioTags,
    ): Result<Unit> {
        if (!file.isFile || file.length() == 0L) return Result.failure(IllegalStateException("the file is empty"))
        return runCatching {
            val audio = AudioFileIO.read(file)
            val tag = checkNotNull(audio.getTagOrCreateAndSetDefault()) { "the container carries no writable tag" }
            tags.title.takeIf(String::isNotBlank)?.let { tag.setField(FieldKey.TITLE, it) }
            tags.artist.takeIf(String::isNotBlank)?.let {
                tag.setField(FieldKey.ARTIST, it)
                tag.setField(FieldKey.ALBUM_ARTIST, it)
            }
            tags.album.takeIf(String::isNotBlank)?.let { tag.setField(FieldKey.ALBUM, it) }
            tags.sourceUrl.takeIf(String::isNotBlank)?.let { tag.setField(FieldKey.COMMENT, it) }
            tags.artwork?.let { artwork -> runCatching { writeArtwork(tag, artwork) } }
            audio.commit()
        }
    }

    /**
     * Artwork per container, through the raw-bytes constructors.
     *
     * `ArtworkFactory.createArtworkFromFile` and friends go through `ImageIO` to measure the
     * picture; passing the bytes straight in keeps the write independent of the image decoding
     * path, which on a trimmed runtime is exactly the module that may be missing.
     */
    private fun writeArtwork(
        tag: Tag,
        bytes: ByteArray,
    ) {
        val mime = imageMimeType(bytes)
        when (tag) {
            is Mp4Tag -> tag.setField(tag.createArtworkField(bytes))
            is ID3v24Tag, is ID3v23Tag, is ID3v22Tag -> {
                val artwork =
                    ArtworkFactory.getNew().apply {
                        setBinaryData(bytes)
                        setMimeType(mime)
                        setPictureType(PictureTypes.DEFAULT_ID)
                        setDescription("")
                    }
                tag.setField(artwork)
            }

            is FlacTag ->
                tag.setField(
                    tag.createArtworkField(
                        bytes,
                        PictureTypes.DEFAULT_ID,
                        mime,
                        "",
                        0,
                        0,
                        0,
                        0,
                    ),
                )

            else -> Unit
        }
    }
}

/** JPEG unless the magic bytes say otherwise; YouTube's cover art is always a JPEG. */
private fun imageMimeType(bytes: ByteArray): String {
    if (bytes.size < 4) return "image/jpeg"
    return when {
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() -> "image/png"
        bytes.size >= 12 && bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() -> "image/webp"
        else -> "image/jpeg"
    }
}
