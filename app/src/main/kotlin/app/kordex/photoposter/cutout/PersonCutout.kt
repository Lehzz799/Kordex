// Adapted from Auvalys 5.0.0 (GPLv3) by DAPZ.DEV — poster engine. See assets/licenses/auvalys-NOTICE.txt.
package app.kordex.photoposter.cutout

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Why a cut-out did not give a person. */
enum class CutoutProblem { NO_PERSON, FAILED, OUT_OF_MEMORY, NOT_SUPPORTED }

/**
 * How heavy a cut-out this phone gets. Low-end phones (little RAM, a low-RAM system flag, or a 32-bit process)
 * get the LIGHTWEIGHT profile: one inference pass at short side 256 on a photo copy of at most 1080 px, with a
 * small sequential ONNX session — the full two-pass 384 profile can kill the process outright on such hardware
 * (a native crash inside ONNX Runtime cannot be caught), so the workload itself has to shrink. [forcedLightweight]
 * is the permanent version of the same decision, latched after a previous cut-out died mid-inference (see the
 * crash marker in [PersonCutout]).
 */
class CutoutProfile(
    val lowEnd: Boolean,
    val forcedLightweight: Boolean,
)

class CutoutResult(
    /** The matte (ALPHA_8) at the source size, or null on a problem. */
    val mask: Bitmap?,
    val problem: CutoutProblem? = null,
)

/**
 * Automatic cut-out of a person with the MODNet portrait matting network (Ke et al., AAAI 2022; Apache-2.0), run by
 * ONNX Runtime (MIT) on the phone's CPU (FEATURES.md 22.3; DECISIONS.md 9). The model ships packed
 * (assets/poster/modnet.aumn, see tools/modnet/pack_modnet.py) and is rebuilt into a normal ONNX file once.
 */
object PersonCutout {
    private const val ASSET = "poster/modnet.aumn"
    private const val MODEL_FILE = "modnet-v1.onnx"

    /** Lightweight profile: the network's short side (the smallest of the normal tiers)… */
    private const val LOW_END_SHORT_SIDE = 256

    /** …and the largest photo copy the lightweight profile ever works on. */
    private const val LOW_END_MAX_PHOTO_SIDE = 1080

    @Volatile private var session: OrtSession? = null
    private val sessionLock = Any()

    /** False when the inference library is not available on this phone (e.g. an x86 emulator). */
    val supported: Boolean by lazy {
        runCatching { OrtEnvironment.getEnvironment(); true }.getOrElse {
            Log.w("KordexCutout", "ONNX Runtime not available", it)
            false
        }
    }

    // ---- device profile, crash marker ----------------------------------------------------------------------------

    /** Where the model, the crash marker and the force-lightweight flag live (survives process death). */
    private fun posterDir(context: Context): File = File(context.noBackupFilesDir, "poster").apply { mkdirs() }

    /** Present only while a cut-out is inside its native inference section; left behind by a process death. */
    private fun markerFile(context: Context): File = File(posterDir(context), "cutout_running.marker")

    /** Once written, this phone always gets the lightweight cut-out profile. */
    private fun forceLightFile(context: Context): File = File(posterDir(context), "cutout_force_lightweight.flag")

    /** This phone's cut-out profile (see [CutoutProfile]); the persisted crash decision wins over the hardware tests. */
    fun profile(context: Context): CutoutProfile {
        val forced = forceLightFile(context).isFile
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val hardwareLowEnd =
            am?.isLowRamDevice == true ||
                (am?.memoryClass ?: Int.MAX_VALUE) < 256 ||
                Build.SUPPORTED_64_BIT_ABIS.isEmpty()
        return CutoutProfile(lowEnd = forced || hardwareLowEnd, forcedLightweight = forced)
    }

    /**
     * Called when the poster studio opens. A leftover crash marker means the previous process died while ONNX
     * inference was running (the marker is deleted on every orderly exit of [run], so only a death leaves one):
     * latch the lightweight profile for this phone for good, drop any session built with the heavy options, and
     * consume the marker. Returns true when a previous death was found.
     */
    fun consumeCrashMarker(context: Context): Boolean {
        val marker = markerFile(context)
        if (!marker.isFile) return false
        runCatching { marker.delete() }
        runCatching { forceLightFile(context).writeText("latched after a cut-out crash") }
        release()
        Log.w("KordexCutout", "previous cut-out died mid-inference; lightweight profile latched for this phone")
        return true
    }

    // ---- model ---------------------------------------------------------------------------------------------------

    /** The rebuilt float32 model in the app's private files; built from the packed asset the first time. */
    private fun modelFile(context: Context): File {
        val dir = posterDir(context)
        val file = File(dir, MODEL_FILE)
        if (file.isFile && file.length() > 1_000_000) return file
        val tmp = File(dir, "$MODEL_FILE.part")
        context.assets.open(ASSET).use { raw ->
            val input = DataInputStream(raw.buffered(1 shl 16))
            val header = ByteArray(4)
            input.readFully(header)
            require(String(header, Charsets.US_ASCII) == "AUMN") { "not a packed model" }
            val version = readU32(input)
            require(version == 1L) { "unknown model version" }
            val total = readU32(input)
            val count = readU32(input).toInt()
            class Packed(val offset: Long, val values: Int, val channels: Int, val bits: Int, val palette: FloatArray, val scales: FloatArray, val indices: ByteArray)
            val tensors = ArrayList<Packed>(count)
            repeat(count) {
                val offset = readU32(input)
                val values = readU32(input).toInt()
                val channels = readU32(input).toInt()
                val bits = input.readUnsignedByte()
                val k = readU16(input)
                val palette = FloatArray(k) { readF32(input) }
                val scales = FloatArray(channels) { readF32(input) }
                val indices = ByteArray((values * bits + 7) / 8)
                input.readFully(indices)
                tensors += Packed(offset, values, channels, bits, palette, scales, indices)
            }
            val skeletonLen = readU32(input)
            BufferedOutputStream(FileOutputStream(tmp), 1 shl 16).use { out ->
                var written = 0L
                val buf = ByteArray(1 shl 16)
                fun copySkeleton(n: Long) {
                    var left = n
                    while (left > 0) {
                        val chunk = min(left, buf.size.toLong()).toInt()
                        input.readFully(buf, 0, chunk)
                        out.write(buf, 0, chunk)
                        left -= chunk
                    }
                }
                var skeletonRead = 0L
                for (t in tensors) {
                    val gap = t.offset - written
                    copySkeleton(gap)
                    skeletonRead += gap
                    written += gap
                    // decode the palette indices back into little-endian floats
                    val perChannel = t.values / t.channels
                    val bb = ByteBuffer.allocate(4 * 4096).order(ByteOrder.LITTLE_ENDIAN)
                    var bitPos = 0L
                    val mask = (1 shl t.bits) - 1
                    for (i in 0 until t.values) {
                        val byte = (bitPos ushr 3).toInt()
                        val shift = (bitPos and 7).toInt()
                        var v = (t.indices[byte].toInt() and 0xFF) ushr shift
                        if (shift + t.bits > 8 && byte + 1 < t.indices.size) v = v or ((t.indices[byte + 1].toInt() and 0xFF) shl (8 - shift))
                        val idx = v and mask
                        bitPos += t.bits
                        bb.putFloat(t.palette[min(idx, t.palette.size - 1)] * t.scales[min(i / perChannel, t.channels - 1)])
                        if (!bb.hasRemaining()) {
                            out.write(bb.array(), 0, bb.position())
                            bb.clear()
                        }
                    }
                    out.write(bb.array(), 0, bb.position())
                    written += t.values * 4L
                }
                copySkeleton(skeletonLen - skeletonRead)
                written += skeletonLen - skeletonRead
                require(written == total) { "model size mismatch" }
            }
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        return file
    }

    private fun readU32(i: DataInputStream): Long {
        val b = ByteArray(4)
        i.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
    }

    private fun readU16(i: DataInputStream): Int {
        val b = ByteArray(2)
        i.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
    }

    private fun readF32(i: DataInputStream): Float {
        val b = ByteArray(4)
        i.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).float
    }

    private fun session(context: Context, profile: CutoutProfile): OrtSession =
        session ?: synchronized(sessionLock) {
            session ?: run {
                val env = OrtEnvironment.getEnvironment()
                val options =
                    OrtSession.SessionOptions().apply {
                        if (profile.lowEnd) {
                            // Lightweight: few threads, one thing at a time — a small, predictable workspace.
                            setIntraOpNumThreads(2)
                            setInterOpNumThreads(1)
                            setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                        } else {
                            setIntraOpNumThreads((Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4))
                            setInterOpNumThreads(1)
                        }
                        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    }
                env.createSession(modelFile(context).absolutePath, options).also { session = it }
            }
        }

    /** Drops the session and the unpacked model, so the next [session] call rebuilds both from the packed asset. */
    private fun invalidateModel(context: Context) {
        synchronized(sessionLock) {
            runCatching { session?.close() }
            session = null
            runCatching { File(posterDir(context), MODEL_FILE).delete() }
            runCatching { File(posterDir(context), "$MODEL_FILE.part").delete() }
        }
    }

    /**
     * A session of its own for the video cut-out (FEATURES.md 22.12), with [threads] threads that sleep between frames
     * instead of spinning (a long run on a weak phone). Created on the calling thread, whose low priority the
     * network's threads take over; the caller closes it.
     */
    internal fun openSession(context: Context, threads: Int): OrtSession {
        val env = OrtEnvironment.getEnvironment()
        val file = synchronized(sessionLock) { modelFile(context) }
        val options =
            OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(threads)
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                runCatching { addConfigEntry("session.intra_op.allow_spinning", "0") }
            }
        return env.createSession(file.absolutePath, options)
    }

    /** Frees the network's memory (when leaving the poster). */
    fun release() {
        synchronized(sessionLock) {
            runCatching { session?.close() }
            session = null
        }
    }

    // ---- running ---------------------------------------------------------------------------------------------------

    /** Lets a running cut-out be stopped from another thread. */
    class Cancel {
        @Volatile var cancelled = false
            private set
        @Volatile internal var run: OrtSession.RunOptions? = null

        fun cancel() {
            cancelled = true
            runCatching { run?.setTerminate(true) }
        }
    }

    fun lowRam(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        return am.isLowRamDevice || am.memoryClass < 192
    }

    /** Network input sizes to try, biggest first: short side 384 (320 on low-RAM phones), then smaller after a failure. */
    private fun sizes(context: Context): List<Int> = if (lowRam(context)) listOf(320, 256) else listOf(384, 320, 256)

    /**
     * Finds the person in [photo] and returns its matte at the photo's size. [progress] gets 0..1 (estimated; the
     * network gives no progress of its own). Runs on the calling (background) thread at low priority.
     *
     * On a normal phone the network runs twice, on the photo and on its mirror image, and keeps what both runs
     * agree on ([PhotoMatte]); loose specks are removed and small holes closed before the matte is scaled to the
     * photo. On a low-end phone ([CutoutProfile.lowEnd]) it runs ONCE at short side [LOW_END_SHORT_SIDE] on a
     * working copy of at most [LOW_END_MAX_PHOTO_SIDE] px: the heavy profile can kill the process on such
     * hardware, and a native death inside ONNX Runtime cannot be caught, so the workload itself is the fix.
     *
     * The crash marker brackets the whole native section: written before the session is built, deleted in a
     * finally on EVERY orderly exit (success, typed failure, cancellation). Only a process death leaves it
     * behind; [consumeCrashMarker] then latches the lightweight profile for this phone.
     *
     * If ONNX fails at the Java level (an [OrtException] while building the session or running the network), the
     * unpacked model may be corrupt: it is deleted, rebuilt from the packed asset, and the cut-out retried ONCE
     * before the failure is surfaced (the caller degrades to a poster without a person layer).
     */
    fun run(context: Context, photo: Bitmap, cancel: Cancel, progress: (Float) -> Unit): CutoutResult {
        if (!supported) return CutoutResult(null, CutoutProblem.NOT_SUPPORTED)
        val profile = profile(context)
        runCatching { markerFile(context).writeText("cut-out running") }
        try {
            var sawOrtException = false
            var attempt = 0
            while (true) {
                attempt++
                val result = runAttempt(context, photo, cancel, progress, profile) { sawOrtException = true }
                if (result.problem == null || !sawOrtException || attempt >= 2) return result
                Log.w("KordexCutout", "ONNX failure (attempt $attempt); re-unpacking the model and retrying once")
                invalidateModel(context)
                sawOrtException = false
                System.gc()
            }
        } finally {
            runCatching { markerFile(context).delete() }
        }
    }

    /** One full cut-out attempt (see [run]); [onOrtException] notes every Java-level ONNX failure it sees. */
    private fun runAttempt(
        context: Context,
        photo: Bitmap,
        cancel: Cancel,
        progress: (Float) -> Unit,
        profile: CutoutProfile,
        onOrtException: () -> Unit,
    ): CutoutResult {
        val oldPriority = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrDefault(0)
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        // The lightweight profile works on a smaller copy, so the big original is never duplicated.
        val work = if (profile.lowEnd) downscaleToMax(photo, LOW_END_MAX_PHOTO_SIDE) else photo
        try {
            progress(0.02f)
            val sess = try {
                session(context, profile)
            } catch (t: Throwable) {
                if (t is OrtException) onOrtException()
                Log.w("KordexCutout", "model could not be loaded", t)
                return CutoutResult(null, if (t is OutOfMemoryError) CutoutProblem.OUT_OF_MEMORY else CutoutProblem.FAILED)
            }
            progress(0.12f)
            for (short in if (profile.lowEnd) listOf(LOW_END_SHORT_SIDE) else sizes(context)) {
                if (cancel.cancelled) throw CancellationException()
                val (nw, nh) = netSize(work.width, work.height, short)
                if (!enoughMemory(context, nw, nh)) continue
                try {
                    progress(0.2f)
                    val t0 = SystemClock.elapsedRealtime()
                    val matte = infer(sess, work, nw, nh, mirror = false, cancel) ?: continue
                    if (profile.lowEnd) {
                        // Single pass: no mirror run and no combine — the one matte is tidied on its own.
                        progress(0.92f)
                        val single = refine(matte, null, nw, nh, work)
                        Log.i(
                            "KordexCutout",
                            "photo cut-out (lightweight): ${work.width}x${work.height}, network ${nw}x$nh once " +
                                "(${SystemClock.elapsedRealtime() - t0} ms), result ${single.problem ?: "ok"}",
                        )
                        return atPhotoSize(single, work, photo)
                    }
                    progress(0.55f)
                    val t1 = SystemClock.elapsedRealtime()
                    val mirrored = infer(sess, work, nw, nh, mirror = true, cancel) ?: continue
                    progress(0.92f)
                    val t2 = SystemClock.elapsedRealtime()
                    val result = refine(matte, mirrored, nw, nh, work)
                    Log.i(
                        "KordexCutout",
                        "photo cut-out: ${work.width}x${work.height}, network ${nw}x$nh twice (photo ${t1 - t0} ms, mirror ${t2 - t1} ms), " +
                            "matte ${SystemClock.elapsedRealtime() - t2} ms, result ${result.problem ?: "ok"}",
                    )
                    return result
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    if (t is OrtException) onOrtException()
                    if (cancel.cancelled) throw CancellationException()
                    Log.w("KordexCutout", "cut-out at $short failed, trying smaller", t)
                    System.gc()
                }
            }
            return CutoutResult(null, CutoutProblem.OUT_OF_MEMORY)
        } finally {
            if (work !== photo) work.recycle()
            runCatching { Process.setThreadPriority(oldPriority) }
        }
    }

    /** A copy of [photo] with no side over [maxSide], or [photo] itself when it already fits. */
    private fun downscaleToMax(photo: Bitmap, maxSide: Int): Bitmap {
        val m = max(photo.width, photo.height)
        if (m <= maxSide) return photo
        val k = maxSide / m.toFloat()
        return Bitmap.createScaledBitmap(
            photo,
            max(1, (photo.width * k).roundToInt()),
            max(1, (photo.height * k).roundToInt()),
            true,
        )
    }

    /** A result whose matte was refined at the working copy's size, re-scaled to the original photo's size. */
    private fun atPhotoSize(result: CutoutResult, work: Bitmap, photo: Bitmap): CutoutResult {
        val mask = result.mask ?: return result
        if (work === photo || (mask.width == photo.width && mask.height == photo.height)) return result
        val scaled = Bitmap.createBitmap(photo.width, photo.height, Bitmap.Config.ALPHA_8)
        Canvas(scaled).drawBitmap(mask, null, RectF(0f, 0f, photo.width.toFloat(), photo.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        mask.recycle()
        return CutoutResult(scaled, result.problem)
    }

    /** Short side [short], long side at most 1024, both multiples of 32. */
    private fun netSize(w: Int, h: Int, short: Int): Pair<Int, Int> {
        val k = short / min(w, h).toFloat()
        var nw = (w * k / 32f).roundToInt() * 32
        var nh = (h * k / 32f).roundToInt() * 32
        if (max(nw, nh) > 1024) {
            val f = 1024f / max(nw, nh)
            nw = (nw * f / 32f).toInt() * 32
            nh = (nh * f / 32f).toInt() * 32
        }
        return max(32, nw) to max(32, nh)
    }

    /** The network's working memory is estimated against what the phone has free, with a 24 MB margin. */
    internal fun enoughMemory(context: Context, nw: Int, nh: Int): Boolean {
        val need = nw.toLong() * nh * 720L + 40L * 1024 * 1024
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.availMem - 24L * 1024 * 1024 > need
    }

    /** The network's matte of [photo] at [nw] x [nh] (of its mirror image, left and right swapped, when [mirror]). */
    private fun infer(sess: OrtSession, photo: Bitmap, nw: Int, nh: Int, mirror: Boolean, cancel: Cancel): FloatArray? {
        val scaled = Bitmap.createScaledBitmap(photo, nw, nh, true)
        val px = IntArray(nw * nh)
        scaled.getPixels(px, 0, nw, 0, 0, nw, nh)
        if (scaled !== photo) scaled.recycle()
        val plane = nw * nh
        val data = FloatBuffer.allocate(3 * plane)
        val arr = data.array()
        for (y in 0 until nh) {
            val row = y * nw
            for (x in 0 until nw) {
                val c = px[row + if (mirror) nw - 1 - x else x]
                val i = row + x
                arr[i] = (((c shr 16) and 0xFF) / 255f - 0.5f) / 0.5f
                arr[plane + i] = (((c shr 8) and 0xFF) / 255f - 0.5f) / 0.5f
                arr[2 * plane + i] = ((c and 0xFF) / 255f - 0.5f) / 0.5f
            }
        }
        val env = OrtEnvironment.getEnvironment()
        val runOptions = OrtSession.RunOptions()
        cancel.run = runOptions
        OnnxTensor.createTensor(env, data, longArrayOf(1, 3, nh.toLong(), nw.toLong())).use { input ->
            if (cancel.cancelled) throw CancellationException()
            sess.run(mapOf(sess.inputNames.first() to input), runOptions).use { result ->
                if (cancel.cancelled) throw CancellationException()
                val out = result.get(0) as? OnnxTensor ?: return null
                val fb = out.floatBuffer
                val matte = FloatArray(plane)
                fb.get(matte, 0, min(plane, fb.remaining()))
                return matte
            }
        }
    }

    /**
     * The matte at the photo's size from the network run(s): with a mirror run, [PhotoMatte.combine] (the photo's
     * edge rule, under about 8 % -> 0 and over about 96 % solid, then what both runs agree on); from a single run
     * (the lightweight profile, [mirrored] null), [PhotoMatte.combineSingle] applies the same edge rule alone.
     * Either way loose specks are removed and small holes closed ([PhotoMatte.tidy]), the matte is scaled up and
     * given a 1 px feather; less than 2 % coverage means no person was found.
     */
    private fun refine(matte: FloatArray, mirrored: FloatArray?, nw: Int, nh: Int, photo: Bitmap): CutoutResult {
        val bytes = ByteArray(nw * nh)
        if (mirrored != null) {
            PhotoMatte.combine(matte, mirrored, nw, nh, bytes)
        } else {
            PhotoMatte.combineSingle(matte, nw, nh, bytes)
        }
        PhotoMatte.tidy(bytes, nw, nh)
        var covered = 0
        for (b in bytes) if ((b.toInt() and 0xFF) > 127) covered++
        if (covered < bytes.size * 0.02f) return CutoutResult(null, CutoutProblem.NO_PERSON)
        val small = Bitmap.createBitmap(nw, nh, Bitmap.Config.ALPHA_8)
        small.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
        val full = Bitmap.createBitmap(photo.width, photo.height, Bitmap.Config.ALPHA_8)
        Canvas(full).drawBitmap(small, null, RectF(0f, 0f, photo.width.toFloat(), photo.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        small.recycle()
        feather(full)
        return CutoutResult(full)
    }

    /** A 1 px feather of an ALPHA_8 matte (3 x 3 average). */
    private fun feather(mask: Bitmap) {
        val w = mask.width
        val h = mask.height
        val buf = ByteBuffer.allocate(mask.rowBytes * h)
        mask.copyPixelsToBuffer(buf)
        val stride = mask.rowBytes
        val src = buf.array()
        val dst = src.copyOf()
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * stride + x
                val c = src[i].toInt() and 0xFF
                if (c == 0 || c == 255) {
                    // only edges change; inside and outside stay exact
                    val n = (src[i - 1].toInt() and 0xFF) + (src[i + 1].toInt() and 0xFF) + (src[i - stride].toInt() and 0xFF) + (src[i + stride].toInt() and 0xFF)
                    if ((c == 0 && n == 0) || (c == 255 && n == 1020)) continue
                }
                var s = 0
                for (dy in -1..1) for (dx in -1..1) s += src[i + dy * stride + dx].toInt() and 0xFF
                dst[i] = (s / 9).toByte()
            }
        }
        mask.copyPixelsFromBuffer(ByteBuffer.wrap(dst))
    }

    // ---- what the rest of the editor needs from a matte ----------------------------------------------------------

    /**
     * The person layer: photo pixels with the matte as alpha. The soft edge's colours are freed from the old background
     * ([PhotoMatte.edgeColour]: picture = alpha x person + (1 - alpha) x background, with the person's and the
     * background's colours near each edge taken from the solid pixels around it, worked out on a quarter-size copy), so
     * no light or dark seam of the old background shows where the person stands over a card. (Before 28 Nov 2026 the
     * edge was pulled 80 % toward solid person pixels in a 5 x 5 window, which left the outer part of a wide edge, such
     * as hair, in the old background's colour.)
     */
    fun personLayer(photo: Bitmap, mask: Bitmap): Bitmap {
        val t0 = SystemClock.elapsedRealtime()
        val w = photo.width
        val h = photo.height
        val m = if (mask.width == w && mask.height == h) mask else Bitmap.createScaledBitmap(mask, w, h, true)
        val stride = m.rowBytes
        val alphaBuf = ByteBuffer.allocate(stride * h)
        m.copyPixelsToBuffer(alphaBuf)
        val alpha = alphaBuf.array()
        // the colours near each edge, on a quarter-size copy (about 12 photo px around each pixel)
        val sw = max(1, w / EDGE_SCALE)
        val sh = max(1, h / EDGE_SCALE)
        val smallPhoto = Bitmap.createScaledBitmap(photo, sw, sh, true)
        val smallPx = IntArray(sw * sh)
        smallPhoto.getPixels(smallPx, 0, sw, 0, 0, sw, sh)
        if (smallPhoto !== photo) smallPhoto.recycle()
        val smallMask = Bitmap.createScaledBitmap(m, sw, sh, true)
        val smallBuf = ByteBuffer.allocate(smallMask.rowBytes * sh)
        smallMask.copyPixelsToBuffer(smallBuf)
        val smallAlpha = ByteArray(sw * sh)
        for (y in 0 until sh) System.arraycopy(smallBuf.array(), y * smallMask.rowBytes, smallAlpha, y * sw, sw)
        if (smallMask !== m) smallMask.recycle()
        val (near, back) = PhotoMatte.nearColours(smallPx, smallAlpha, sw, sh, EDGE_RADIUS)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val rows = 64
        val px = IntArray(w * rows)
        val res = IntArray(w * rows)
        val nearC = FloatArray(3)
        val backC = FloatArray(3)
        val kx = sw / w.toFloat()
        val ky = sh / h.toFloat()
        var y0 = 0
        while (y0 < h) {
            val n = min(rows, h - y0)
            photo.getPixels(px, 0, w, 0, y0, w, n)
            for (ry in 0 until n) {
                val y = y0 + ry
                for (x in 0 until w) {
                    val a = alpha[y * stride + x].toInt() and 0xFF
                    var c = px[ry * w + x]
                    if (a in 1..254) {
                        PhotoMatte.sample(near, sw, sh, (x + 0.5f) * kx, (y + 0.5f) * ky, nearC)
                        PhotoMatte.sample(back, sw, sh, (x + 0.5f) * kx, (y + 0.5f) * ky, backC)
                        c = PhotoMatte.edgeColour(c, a, nearC, backC)
                    }
                    // premultiplied by Android when set through setPixels with alpha
                    res[ry * w + x] = (a shl 24) or (c and 0x00FFFFFF)
                }
            }
            out.setPixels(res, 0, w, 0, y0, w, n)
            y0 += n
        }
        if (m !== mask) m.recycle()
        Log.i("KordexCutout", "person layer ${w}x$h: ${SystemClock.elapsedRealtime() - t0} ms")
        return out
    }

    // the edge colours are worked out at 1 / EDGE_SCALE of the photo, over EDGE_RADIUS small pixels each way
    private const val EDGE_SCALE = 4
    private const val EDGE_RADIUS = 3

    /** The person's bounding box in photo pixels, or null when empty. */
    fun bounds(mask: Bitmap): RectF? {
        val w = mask.width
        val h = mask.height
        val buf = ByteBuffer.allocate(mask.rowBytes * h)
        mask.copyPixelsToBuffer(buf)
        val a = buf.array()
        var l = w
        var t = h
        var r = -1
        var b = -1
        val step = max(1, min(w, h) / 400)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                if ((a[y * mask.rowBytes + x].toInt() and 0xFF) > 128) {
                    if (x < l) l = x
                    if (x > r) r = x
                    if (y < t) t = y
                    if (y > b) b = y
                }
                x += step
            }
            y += step
        }
        return if (r < 0) null else RectF(l.toFloat(), t.toFloat(), (r + 1).toFloat(), (b + 1).toFloat())
    }

    /**
     * Which side the light comes from on the person: positive = brighter on the left. Gives the shadow direction
     * 90 - 50 x clamp(side / 0.15) degrees.
     */
    fun lightSide(photo: Bitmap, mask: Bitmap): Float {
        val box = bounds(mask) ?: return 0f
        val small = 96
        val k = small / max(photo.width, photo.height).toFloat()
        val sw = max(2, (photo.width * k).roundToInt())
        val sh = max(2, (photo.height * k).roundToInt())
        val p = Bitmap.createScaledBitmap(photo, sw, sh, true)
        val m = Bitmap.createScaledBitmap(mask, sw, sh, true)
        val mb = ByteBuffer.allocate(m.rowBytes * sh)
        m.copyPixelsToBuffer(mb)
        val alpha = mb.array()
        val mid = box.centerX() * k
        var left = 0.0
        var right = 0.0
        var nl = 0
        var nr = 0
        for (y in 0 until sh) for (x in 0 until sw) {
            if ((alpha[y * m.rowBytes + x].toInt() and 0xFF) < 200) continue
            val c = p.getPixel(x, y)
            val lum = 0.2126 * ((c shr 16) and 0xFF) + 0.7152 * ((c shr 8) and 0xFF) + 0.0722 * (c and 0xFF)
            if (x < mid) { left += lum; nl++ } else { right += lum; nr++ }
        }
        if (p !== photo) p.recycle()
        if (m !== mask) m.recycle()
        if (nl == 0 || nr == 0) return 0f
        val l = left / nl
        val r = right / nr
        return ((l - r) / max(1.0, (l + r) / 2.0)).toFloat()
    }
}
