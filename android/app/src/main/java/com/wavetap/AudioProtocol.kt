package com.wavetap

import java.io.DataOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object AudioProtocol {
    const val PORT = 47831
    const val SAMPLE_RATE = 48_000
    const val CHANNELS = 2
    const val FRAME_BYTES = 960 * CHANNELS * 2 // 20 ms of PCM16 stereo
    const val KIND_PLAYBACK: Byte = 1
    const val KIND_MICROPHONE: Byte = 2

    const val FLAG_ADPCM = 0x80
    const val BLUETOOTH_UUID = "7a1d3c52-9b4e-4f0a-9c61-2e8f5d0b47a9"

    @Synchronized
    fun writeFrame(output: OutputStream, kind: Byte, pcm: ByteArray, length: Int) {
        val header = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
        header.put(byteArrayOf('W'.code.toByte(), 'V'.code.toByte(), 'T'.code.toByte(), 'P'.code.toByte()))
        header.put(1)
        header.put(kind)
        header.putInt(length)
        output.write(header.array())
        output.write(pcm, 0, length)
        output.flush()
    }
}

/** IMA ADPCM, 16-bit stereo to 4 bits per sample. Each block starts with the codec state. */
class AdpcmEncoder {
    private val predictor = IntArray(2)
    private val index = IntArray(2)
    private val steps = intArrayOf(7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,27086,29794,32767)
    private val shifts = intArrayOf(-1,-1,-1,-1,2,4,6,8)

    fun encode(pcm: ByteArray, length: Int): ByteArray {
        val frames = length / 4
        val out = ByteArray(8 + frames)
        for (c in 0..1) {
            out[c * 4] = predictor[c].toByte()
            out[c * 4 + 1] = (predictor[c] shr 8).toByte()
            out[c * 4 + 2] = index[c].toByte()
        }
        for (i in 0 until frames) {
            var packed = 0
            for (c in 0..1) {
                val at = i * 4 + c * 2
                val sample = (pcm[at].toInt() and 255) or (pcm[at + 1].toInt() shl 8)
                packed = packed or (nibble(c, sample) shl (c * 4))
            }
            out[8 + i] = packed.toByte()
        }
        return out
    }

    private fun nibble(c: Int, sample: Int): Int {
        var step = steps[index[c]]
        var diff = sample - predictor[c]
        var code = 0
        if (diff < 0) { code = 8; diff = -diff }
        var delta = step shr 3
        for (bit in intArrayOf(4, 2, 1)) {
            if (diff >= step) { code = code or bit; diff -= step; delta += step }
            step = step shr 1
        }
        predictor[c] = (predictor[c] + if (code and 8 != 0) -delta else delta).coerceIn(-32768, 32767)
        index[c] = (index[c] + shifts[code and 7]).coerceIn(0, 88)
        return code
    }
}
