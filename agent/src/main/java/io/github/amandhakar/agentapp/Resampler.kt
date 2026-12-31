package io.github.amandhakar.agentapp

/**
 * Turns mono audio at [from] samples a second into TinyASR's 16 kHz, a piece at a time. Going down, each new sample
 * is the average of the ones it replaces (a simple low-pass); going up, it is read off the line between two.
 */
class Resampler(from: Int, to: Int = 16_000) {
    private val step = from.toDouble() / to
    private var held = FloatArray(0)
    private var position = 0.0

    fun add(input: FloatArray, count: Int = input.size): FloatArray {
        val data = held.copyOf(held.size + count)
        input.copyInto(data, held.size, 0, count)
        val out = FloatArray((data.size / step).toInt() + 1)
        var n = 0
        while (true) {
            val at = position.toInt()
            if (step >= 1.0) {
                val end = (position + step).toInt()
                if (end > data.size) break
                var sum = 0f
                for (i in at until end) sum += data[i]
                out[n++] = sum / (end - at)
            } else {
                if (at + 1 >= data.size) break
                val part = (position - at).toFloat()
                out[n++] = data[at] * (1 - part) + data[at + 1] * part
            }
            position += step
        }
        val used = minOf(position.toInt(), data.size)
        held = data.copyOfRange(used, data.size)
        position -= used
        return out.copyOf(n)
    }
}
