package dev.caraalink.link

import android.view.MotionEvent
import dev.caraalink.diagnostics.DiagnosticLogger
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Head unit's CONFIG_CAPTURE request (layout in claude/roadmap.md). */
data class CaptureConfig(
    val width: Int,
    val height: Int,
    val wantFps: Int,
    val wantEncoder: Int,
    val bitRate: Int,
    val orientation: Int,
    val displayId: Int,
    val supportExtendProtocol: Int,
    /** CarbitLink sizes go down to a multiple of 16. QDLink only rounds to even. */
    val align: Int = 16,
) {
    /**
     * Aligned encode dimensions, capped to [MAX_ENCODE_WIDTH] × [MAX_ENCODE_HEIGHT].
     * Scaling preserves aspect ratio; both axes are rounded down to the nearest
     * [align] boundary so the H.264 encoder never receives odd-sized input.
     * The same values are echoed back to the car in the CONFIG_CAPTURE reply,
     * so the car always knows the actual encode size.
     */
    val encodeWidth: Int get() {
        val w = width and (align - 1).inv()
        val s = capScale()
        return if (s >= 1f) w else ((w * s).toInt() and (align - 1).inv()).coerceAtLeast(align)
    }
    val encodeHeight: Int get() {
        val h = height and (align - 1).inv()
        val s = capScale()
        return if (s >= 1f) h else ((h * s).toInt() and (align - 1).inv()).coerceAtLeast(align)
    }

    /**
     * Scale factor needed to fit aligned dimensions within the encode cap.
     * Returns 1.0 when the car's requested size is already within limits.
     */
    private fun capScale(): Float {
        val w = (width and (align - 1).inv()).coerceAtLeast(1)
        val h = (height and (align - 1).inv()).coerceAtLeast(1)
        return minOf(MAX_ENCODE_WIDTH.toFloat() / w, MAX_ENCODE_HEIGHT.toFloat() / h, 1f)
    }

    companion object {
        /**
         * Hard cap on encode resolution. Keeps H.264 encoding within budget
         * on mid-range phones: 832 × 480 = ~400k pixels vs 1920 × 480 = ~920k.
         * 832 is divisible by 16 (clean macroblock boundary) and matches the
         * aspect ratio of a wide CarbitLink panel better than 800 × 480.
         */
        const val MAX_ENCODE_WIDTH = 832
        const val MAX_ENCODE_HEIGHT = 480

        fun parse(b: ByteArray): CaptureConfig {
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            val w = bb.short.toInt() and 0xFFFF
            val h = bb.short.toInt() and 0xFFFF
            val fps = bb.int
            val enc = bb.int.let { if (it == 0) 1 else it }
            bb.int // supportCodec
            bb.short; bb.short // min/max quality
            val bitRate = bb.int
            var orientation = 0
            var displayId = 0
            var ext = 0
            if (bb.remaining() >= 8) {
                bb.get(); bb.get() // capScreenMode, touchMode
                orientation = bb.get().toInt()
                displayId = bb.get().toInt()
                bb.get() // videoType
                ext = bb.get().toInt()
            }
            return CaptureConfig(w, h, fps, enc, bitRate, orientation, displayId, ext)
        }
    }
}

/**
 * What a mirror channel needs from an ADB stream -- just enough to be
 * implemented by a fake in a pure-JVM test, instead of requiring a real
 * [AdbTransport] (and the USB accessory under it). [AdbTransport.Stream] is
 * the real, production implementation; `FakeStream` in the test sources is
 * the headless one (see MirrorChannelsTest.kt).
 */
interface MirrorStream {
    val localId: Int
    val closed: Boolean
    fun write(data: ByteArray)
    /** How long the oldest queued write has waited; 0 when nothing is queued. */
    fun backlogAgeMs(): Long
    fun clearBacklog()
}

/** A write waiting in a transport queue, stamped so [MirrorStream.backlogAgeMs] can tell how stale the link is. */
class Queued(val bytes: ByteArray, val video: Boolean = true) {
    private val at = System.nanoTime()
    fun ageMs() = (System.nanoTime() - at) / 1_000_000
}

/** Callbacks from the mirror channels into [CarSession]. */
interface MirrorHost {
    fun onCaptureConfig(config: CaptureConfig)
    fun onStartVideo(): Boolean
    fun onTouch(action: Int, x: Int, y: Int)
    fun onKey(key: Int)
    fun onDataStreamOpen(stream: MirrorStream)
    fun onDataStreamClosed(stream: MirrorStream)
    fun onFrameRequested(stream: MirrorStream)
}

private fun req(type: Int, body: ByteArray?): ByteArray {
    val len = body?.size ?: 0
    return ByteBuffer.allocate(8 + len).order(ByteOrder.LITTLE_ENDIAN)
        .putShort(type.toShort()).putShort(len.toShort()).putInt(0)
        .apply { if (body != null) put(body) }.array()
}

/** Splits a byte stream into 8-byte-head (`short type, short len, int token`) messages. */
private class ReqFramer {
    private var buf = ByteArray(0)
    private var pos = 0

    fun feed(data: ByteArray, onMessage: (type: Int, body: ByteArray) -> Unit) {
        // Single allocation: compact leftover + append, instead of buf += data which copies
        // the entire accumulated buffer on every call.
        val remaining = buf.size - pos
        buf = if (remaining > 0) {
            ByteArray(remaining + data.size).also {
                System.arraycopy(buf, pos, it, 0, remaining)
                System.arraycopy(data, 0, it, remaining, data.size)
            }
        } else {
            data  // fresh copy from caller; safe to alias until next feed()
        }
        pos = 0
        while (buf.size - pos >= 8) {
            // Read little-endian short directly — avoids a ByteBuffer allocation per message.
            val type = (buf[pos].toInt() and 0xFF) or ((buf[pos + 1].toInt() and 0xFF) shl 8)
            val len  = (buf[pos + 2].toInt() and 0xFF) or ((buf[pos + 3].toInt() and 0xFF) shl 8)
            if (buf.size - pos < 8 + len) break
            val body = buf.copyOfRange(pos + 8, pos + 8 + len)
            pos += 8 + len
            onMessage(type, body)
        }
    }
}

/** Mirror control channel, tcp:10921. */
class MirrorControlChannel(
    private val logger: DiagnosticLogger,
    private val host: MirrorHost,
    private val context: android.content.Context? = null,
) : AdbTransport.StreamHandler {

    private val framers = HashMap<Int, ReqFramer>()

    override fun onOpen(stream: MirrorStream) {
        framers[stream.localId] = ReqFramer()
    }

    override fun onClose(stream: MirrorStream) {
        framers.remove(stream.localId)
    }

    override fun onData(stream: MirrorStream, data: ByteArray) {
        val framer = framers.getOrPut(stream.localId) { ReqFramer() }
        framer.feed(data) { type, body -> handle(stream, type, body) }
    }

    private fun handle(stream: MirrorStream, type: Int, body: ByteArray) {
        // Protocol sniffer (Settings > Debug > "Verbose protocol logging"):
        // normally heartbeat/screen-event are too frequent to log, but when
        // the sniffer is on, log every message with a hex preview.
        val sniffing = context != null && dev.caraalink.settings.AppSettings.verboseLogging(context)
        if (type != REQ_SCREEN_EVENT && type != REQ_HEARTBEAT) {
            logger.log("MIRROR ctrl 0x%04X len=%d".format(type, body.size) + if (sniffing) " " + dev.caraalink.diagnostics.ProtocolSniffer.hexPreview(body) else "")
        } else if (sniffing) {
            logger.log("MIRROR ctrl 0x%04X len=%d [sniff] ".format(type, body.size) + dev.caraalink.diagnostics.ProtocolSniffer.hexPreview(body))
        }
        when (type) {
            REQ_GET_VERSION -> stream.write(req(0x31, ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(5002).putInt(1).array()))
            REQ_HEARTBEAT -> stream.write(req(0x41, null))
            REQ_CONFIG_CAPTURE -> {
                val cfg = CaptureConfig.parse(body)
                logger.log("CONFIG_CAPTURE $cfg")
                host.onCaptureConfig(cfg)
                val rly = ByteBuffer.allocate(if (cfg.supportExtendProtocol != 0) 9 else 8).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(H264).putShort(cfg.encodeWidth.toShort()).putShort(cfg.encodeHeight.toShort())
                if (cfg.supportExtendProtocol != 0) rly.put(cfg.supportExtendProtocol.toByte())
                stream.write(req(0x11, rly.array()))
            }
            REQ_DATA_START -> stream.write(req(if (host.onStartVideo()) 0x71 else RLY_INIT_FAILED, null))
            REQ_SCREEN_EVENT -> {
                if (body.size < 10) return
                val bb = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
                val evType = bb.short.toInt()
                val x = bb.short.toInt()
                val y = bb.short.toInt()
                bb.short // slot
                val key = bb.short.toInt() and 0xFFFF
                when (evType) {
                    1 -> host.onTouch(MotionEvent.ACTION_UP, x, y)
                    2 -> host.onTouch(MotionEvent.ACTION_DOWN, x, y)
                    3 -> host.onTouch(MotionEvent.ACTION_MOVE, x, y)
                    4 -> host.onKey(key)
                }
            }
            else -> stream.write(req(RLY_UN_SUPPORT, null))
        }
    }

    companion object {
        const val REQ_CONFIG_CAPTURE = 0x10
        const val REQ_SCREEN_EVENT = 0x20
        const val REQ_GET_VERSION = 0x30
        const val REQ_HEARTBEAT = 0x40
        const val REQ_DATA_START = 0x70
        const val RLY_UN_SUPPORT = 0x7F02
        const val RLY_INIT_FAILED = 0x7F05
        const val H264 = 2
        const val KEY_HOME = 1042
        const val KEY_BACK = 1044
    }
}

/** Mirror data channel, tcp:10920: the car pulls (0x72) or we push H.264 frames. */
class MirrorDataChannel(
    private val logger: DiagnosticLogger,
    private val host: MirrorHost,
) : AdbTransport.StreamHandler {

    private val framers = HashMap<Int, ReqFramer>()

    override fun onOpen(stream: MirrorStream) {
        framers[stream.localId] = ReqFramer()
        logger.log("MIRROR data stream open (local ${stream.localId})")
        host.onDataStreamOpen(stream)
    }

    override fun onClose(stream: MirrorStream) {
        framers.remove(stream.localId)
        host.onDataStreamClosed(stream)
    }

    override fun onData(stream: MirrorStream, data: ByteArray) {
        framers.getOrPut(stream.localId) { ReqFramer() }.feed(data) { type, _ ->
            if (type == REQ_DATA_NEXT) host.onFrameRequested(stream) else stream.write(req(0x7F02, null))
        }
    }

    companion object {
        const val REQ_DATA_NEXT = 0x72

        /** One frame on the wire: int32 LE length + Annex-B bytes (non-movie mode). */
        fun frame(data: ByteArray): ByteArray =
            ByteBuffer.allocate(4 + data.size).order(ByteOrder.LITTLE_ENDIAN).putInt(data.size).put(data).array()

        val NO_FRAME = ByteArray(4)
    }
}
