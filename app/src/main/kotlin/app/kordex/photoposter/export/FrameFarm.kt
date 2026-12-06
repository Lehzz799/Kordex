// Adapted from Auvalys 5.0.0 (GPLv3) by DAPZ.DEV — poster engine. See assets/licenses/auvalys-NOTICE.txt.
package app.kordex.photoposter.export

import android.graphics.Bitmap
import android.os.Process
import android.util.Log
import app.kordex.photoposter.motion.PosterMotion
import app.kordex.photoposter.render.PosterScene

/**
 * Draws the frames of a moving poster on several threads at once (FEATURES.md 22.12): the frames do not depend on each
 * other, so [threads] workers, each with its own scene, draw ahead of the encoder (at most a few frames), and [take]
 * hands them out in order. Frame i shows the moment i / [fps] s of the loop.
 *
 * Kordex adaptation: the Auvalys video-background plumbing (the `VideoFrames` reader parameter and the
 * `(VideoFrames.Frame) -> VideoFrame` mapper) is removed — Kordex posters have a photo background only, so every
 * frame is drawn with a null video frame. The drawing, pooling and ordering logic is otherwise unchanged.
 */
class FrameFarm(
    private val threads: Int,
    private val frameCount: Int,
    private val fps: Int,
    private val width: Int,
    private val height: Int,
    private val motion: PosterMotion,
    makeScene: () -> PosterScene,
) {
    private val lock = Object()
    private val ready = HashMap<Int, Bitmap>()
    private val pool = ArrayList<Bitmap>()
    @Volatile private var wanted = 0
    @Volatile private var stopped = false
    private var failure: Throwable? = null
    private val scenes = arrayOfNulls<PosterScene>(threads)

    /** The frame each worker draws now or next (Int.MAX_VALUE when done): no frame before the smallest is needed. */
    private val current = IntArray(threads) { it }
    private val workers =
        List(threads) { k ->
            Thread({ work(k, makeScene) }, "poster-frames-$k").apply {
                isDaemon = true
                start()
            }
        }

    /** The moment of frame [i] (µs). */
    private fun timeUs(i: Int): Long = i * 1_000_000L / fps

    private fun work(k: Int, makeScene: () -> PosterScene) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + Process.THREAD_PRIORITY_MORE_FAVORABLE)
        try {
            val scene = makeScene()
            scenes[k] = scene
            var i = k
            while (!stopped && i < frameCount) {
                synchronized(lock) { while (!stopped && i > wanted + threads + 1) lock.wait() }
                if (stopped) break
                val bmp = synchronized(lock) { pool.removeLastOrNull() } ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val tUs = timeUs(i)
                scene.draw(bmp, motion.pose(tUs / 1000.0), null)
                synchronized(lock) {
                    ready[i] = bmp
                    current[k] = i + threads
                    lock.notifyAll()
                }
                i += threads
            }
        } catch (t: Throwable) {
            if (!stopped) Log.w("KordexPoster", "frame worker $k failed", t)
            synchronized(lock) {
                failure = t
                lock.notifyAll()
            }
        } finally {
            synchronized(lock) { current[k] = Int.MAX_VALUE }
        }
    }

    /** The frame at [index] (waits until it is drawn); give it back with [give] once used. */
    fun take(index: Int): Bitmap {
        val i = index.coerceIn(0, frameCount - 1)
        synchronized(lock) {
            if (i > wanted) wanted = i
            lock.notifyAll()
            val deadline = System.currentTimeMillis() + 60_000
            while (true) {
                ready.remove(i)?.let { return it }
                failure?.let { throw IllegalStateException("frame drawing failed", it) }
                check(!stopped && System.currentTimeMillis() < deadline) { "frame $i not drawn" }
                lock.wait(200)
            }
        }
    }

    fun give(b: Bitmap) {
        synchronized(lock) { if (pool.size < threads + 2) pool += b else b.recycle() }
    }

    /** Per-part drawing times of the first worker's scene (for the log). */
    fun timing(): String = scenes.firstOrNull()?.timing() ?: ""

    /** Stops the workers and frees the frames. */
    fun stop() {
        synchronized(lock) {
            stopped = true
            lock.notifyAll()
        }
        workers.forEach { runCatching { it.join(3_000) } }
        scenes.forEach { it?.release() }
        synchronized(lock) {
            ready.values.forEach { it.recycle() }
            ready.clear()
            pool.forEach { it.recycle() }
            pool.clear()
        }
    }
}
