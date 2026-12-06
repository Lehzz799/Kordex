// Adapted from Auvalys 5.0.0 (GPLv3) by DAPZ.DEV — poster engine. See assets/licenses/auvalys-NOTICE.txt.
package app.kordex.photoposter.export

import android.content.Context
import android.graphics.Canvas
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import app.kordex.photoposter.PosterDoc
import app.kordex.photoposter.PosterSong
import app.kordex.photoposter.PosterSound
import app.kordex.photoposter.motion.PosterMotion
import app.kordex.photoposter.render.PosterRenderer
import app.kordex.photoposter.render.PosterScene
import app.kordex.photoposter.render.RenderInput
import app.kordex.photoposter.render.SceneMode
import java.io.File
import kotlin.math.roundToInt

/**
 * One moving poster export: the poster's loop as an MP4 made by [VideoMaker] at the chosen size class and frame
 * rate ([VideoQuality]), every frame drawn by the same [PosterScene] as the editor (the glass, the light, the
 * floating cards) on several threads ([FrameFarm]). The motion is a whole number of waves per loop, so the last
 * frame flows into the first with no cross-fade. Prepare with [prepare] (off the main thread), then [start] and
 * maybe [cancel] on the main thread. The job only writes the MP4 at [out]; saving it to the gallery is the caller's
 * work.
 *
 * Kordex adaptations (Auvalys seams removed):
 * - No video backgrounds: Auvalys read a gallery video's frames beside the export and drew them (with the video
 *   cut-out person's mattes and a loop cross-fade into the frames just before the part). Kordex posters have a
 *   photo background only, so [PosterDoc.video] is ignored here, the scene always runs in [SceneMode.MOTION], and
 *   a [PosterSound.VIDEO] choice falls back to the song (see [PosterClip.sound] with no video). The loop cross-fade
 *   maths stays in [PosterClip], unused by this job.
 * - No app graph: Auvalys pulled the song's audio through its DI graph inside [VideoMaker]. Here the caller hands
 *   in [audioResolver], which resolves the poster's song to a playable [Uri]; when it is null, returns null or
 *   fails, a SONG poster is exported with NO audio instead of failing.
 */
class PosterVideoJob(
    private val context: Context,
    private val doc: PosterDoc,
    private val input: RenderInput,
    /** The size class: the video's short side (720, 1080 or 1440). */
    sizeClass: Int,
    /** Frames a second (24, 30 or 60). */
    val fps: Int,
    /** Where the song plays now when it is the poster's song (ms), else -1. */
    private val playingMs: Long,
    private val out: File,
    /**
     * Resolves the poster's song to the audio [VideoMaker] should mux: the song and the segment start chosen for
     * it (see [PosterClip.songStart]) in, a playable [Uri] (file, content or http) out, or null for no audio.
     * Called once from [prepare], off the main thread.
     */
    private val audioResolver: (suspend (song: PosterSong, startMs: Long) -> Uri?)? = null,
    /** The bitrate (bit/s), or null for the quality's own ([VideoQuality.bitrate]). */
    bitrate: Int? = null,
) {
    val lengthMs: Long = PosterClip.length(doc.motion.lengthSec, null) * 1000L
    val size: Pair<Int, Int> = VideoQuality.size(doc.shape, sizeClass)
    val bitrate: Int = bitrate ?: VideoQuality.bitrate(size.first, size.second, fps)
    private val renderer = PosterRenderer()
    private var job: VideoMaker.Job? = null
    private var spec: VideoMaker.Spec? = null

    val progress: Float get() = job?.progress ?: 0f

    /** The sound it will have (a VIDEO choice falls back to SONG: there is no video). */
    val sound: PosterSound = PosterClip.sound(doc.motion.sound, hasVideo = false, videoHasAudio = false)

    /** Builds the drawing and resolves the song's audio (a background thread). */
    suspend fun prepare() {
        val (w, h) = size
        val t0 = SystemClock.elapsedRealtime()
        // the motion is a function of time; its frame number only picks the film grain, which changes 12-15 times a second
        val motion = PosterMotion(lengthMs, doc.cards, doc.w, doc.h, VideoQuality.grainRate(fps), PosterMotion.backgroundMoves(doc, input.photo != null))
        val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
        val vmSound =
            when (sound) {
                PosterSound.SONG -> {
                    val song = doc.songs.getOrNull(doc.motion.songIndex) ?: doc.songs.firstOrNull()
                    val resolver = audioResolver
                    if (song == null || resolver == null) {
                        if (song != null) Log.i("KordexPoster", "no audio resolver: the poster video has no sound")
                        VideoMaker.Sound.None
                    } else {
                        val songMs = (song.durationSec ?: 0) * 1000L
                        val start = PosterClip.songStart(doc.motion.songStartMs, playingMs, lengthMs, songMs)
                        val uri = runCatching { resolver(song, start) }.onFailure { Log.w("KordexPoster", "audio resolver failed", it) }.getOrNull()
                        if (uri != null) {
                            VideoMaker.Sound.Song(uri, start, start + lengthMs)
                        } else {
                            Log.i("KordexPoster", "song ${song.id} could not be resolved: the poster video has no sound")
                            VideoMaker.Sound.None
                        }
                    }
                }
                // unreachable (sound is never VIDEO without a video); kept so the when stays exhaustive
                PosterSound.VIDEO -> VideoMaker.Sound.None
                PosterSound.NONE -> VideoMaker.Sound.None
            }
        val frameCount = (lengthMs * fps / 1000).toInt()
        val farm = FrameFarm(threads, frameCount, fps, w, h, motion) { PosterScene(renderer, doc, input, w, h, full = true, lite = false, mode = SceneMode.MOTION) }
        val painter =
            object : VideoMaker.FramePainter {
                private var released = false

                override fun draw(canvas: Canvas, tMs: Float) {
                    val b = farm.take((tMs * fps / 1000f).roundToInt())
                    canvas.drawBitmap(b, 0f, 0f, null)
                    farm.give(b)
                }

                override fun release() {
                    if (released) return
                    released = true
                    farm.stop()
                    Log.i("KordexPoster", "video frames on $threads threads: ${farm.timing()}")
                    renderer.clear()
                }
            }
        spec = VideoMaker.Spec(w, h, lengthMs, painter, vmSound, fps, bitrate)
        Log.i(
            "KordexPoster",
            "video export prepared in ${SystemClock.elapsedRealtime() - t0} ms: ${w}x$h $fps fps ${bitrate / 1000} kbit/s, $lengthMs ms, $sound, $threads drawing threads; " +
                "encoders ${VideoQuality.Encoders.describe()}",
        )
    }

    /** Starts the export (main thread); [onDone] with the MP4 and the time it took, or [onError]. */
    fun start(onDone: (File, Long) -> Unit, onError: (Exception) -> Unit) {
        val s = spec ?: error("not prepared")
        job = VideoMaker.Job(context, s, out, onDone, onError).also { it.start() }
    }

    fun cancel() {
        val j = job
        // a running job releases its painter itself; a prepared one that never started is released here
        if (j != null) j.cancel() else spec?.painter?.let { runCatching { it.release() } }
        job = null
        spec = null
    }
}
