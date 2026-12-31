package io.github.amandhakar.agentapp

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioTest {
    private fun resample(from: Int, piece: Int, total: Int): FloatArray {
        val resampler = Resampler(from)
        val out = mutableListOf<Float>()
        var sent = 0
        while (sent < total) {
            val n = minOf(piece, total - sent)
            out += resampler.add(FloatArray(n) { 0.5f }).toList()
            sent += n
        }
        return out.toFloatArray()
    }

    @Test
    fun oneSecondStaysOneSecondWhateverTheRateAndPieceSize() {
        for (rate in listOf(8_000, 16_000, 22_050, 44_100, 48_000)) {
            for (piece in listOf(1, 160, 1_024, rate)) {
                val out = resample(rate, piece, rate)
                assertEquals("$rate in $piece", 16_000f, out.size.toFloat(), 3f)
                for (sample in out) assertEquals(0.5f, sample, 0.001f)
            }
        }
    }

    @Test
    fun aSharedNameIsNeverAPath() {
        assertEquals("_.._secret.ogg", AudioLibrary.safeName("../../secret.ogg"))
        assertEquals("audio", AudioLibrary.safeName(".."))
        assertEquals("audio", AudioLibrary.safeName(null))
        assertEquals("PTT-1.opus", AudioLibrary.safeName("PTT-1.opus"))
    }
}
