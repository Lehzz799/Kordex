/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Small IO helpers for the poster studio: Coil artwork loading for the
 * cards, Jane's watermark bitmap, and gallery/share plumbing for the
 * exported files (MediaStore under Pictures|Movies/Kordex, FileProvider
 * share intents) — the same patterns the previous poster engine and the
 * videolyrics studio use.
 */

package app.kordex.photoposter

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import coil3.request.allowHardware
import app.kordex.R
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.toBitmap
import java.io.File

object PosterArtworkLoader {
    /**
     * Loads a card's artwork bitmap from its [PosterSong.coverUrl] via
     * Coil 3 (software bitmap, 800 px — the same request the videolyrics
     * studio uses). Returns null when there is no artwork or loading fails;
     * the card painter draws its placeholder in that case.
     */
    suspend fun loadArtwork(context: Context, coverUrl: String?): Bitmap? {
        if (coverUrl.isNullOrBlank()) return null
        return runCatching {
            val request =
                ImageRequest
                    .Builder(context)
                    .data(coverUrl)
                    .allowHardware(false)
                    .size(800)
                    .build()
            context.imageLoader.execute(request).image?.toBitmap()
        }.getOrNull()
    }

    /** Loads artwork for every song, in doc order (nulls kept as placeholders). */
    suspend fun loadCovers(context: Context, songs: List<PosterSong>): List<Bitmap?> =
        songs.map { loadArtwork(context, it.coverUrl) }

    /** Jane's poster watermark (drawable-nodpi, transparent PNG). */
    fun loadWatermark(context: Context): Bitmap? =
        runCatching {
            context.resources.openRawResource(R.drawable.kordex_poster_watermark).use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        }.getOrNull()
}

object PosterGallery {
    /** Saves a still (PNG/JPEG poster or a Motion Photo .MP.jpg) into Pictures/Kordex. */
    fun saveImageToGallery(context: Context, imageFile: File, mimeType: String): Uri? {
        if (!imageFile.exists() || imageFile.length() <= 0L) return null
        return runCatching {
            val values =
                ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, imageFile.name)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Kordex")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                imageFile.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        }.getOrNull()
    }

    /** Saves an MP4 poster into Movies/Kordex. */
    fun saveVideoToGallery(context: Context, mp4File: File): Uri? {
        if (!mp4File.exists() || mp4File.length() <= 0L) return null
        return runCatching {
            val values =
                ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, mp4File.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Kordex")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                mp4File.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        }.getOrNull()
    }

    fun createShareIntent(context: Context, file: File, mimeType: String): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
