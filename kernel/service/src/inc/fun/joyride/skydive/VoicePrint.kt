package inc.`fun`.joyride.skydive

/** Describes a voice with 192 numbers, on the phone. The work is done by kernel/voice/voiceprint.c. */
internal class VoicePrint private constructor(private var handle: Long) : AutoCloseable {
    /** A vector of length 1, or null when the sound is shorter than about a quarter of a second. 16 kHz, at most two seconds count. */
    @Synchronized fun describe(pcm: ShortArray): FloatArray? {
        val result = FloatArray(SIZE)
        return result.takeIf { handle != 0L && embed(handle, pcm, it) }
    }
    @Synchronized override fun close() {
        if (handle != 0L) close(handle)
        handle = 0
    }

    companion object {
        const val SIZE = 192
        /** Null when this phone can't run it. */
        fun open(weights: () -> ByteArray): VoicePrint? = try {
            System.loadLibrary("voiceprint")
            open(weights()).takeIf { it != 0L }?.let(::VoicePrint)
        } catch (_: LinkageError) { null } catch (_: java.io.IOException) { null }

        @JvmStatic private external fun open(weights: ByteArray): Long
        @JvmStatic private external fun embed(handle: Long, pcm: ShortArray, out: FloatArray): Boolean
        @JvmStatic private external fun close(handle: Long)
    }
}
