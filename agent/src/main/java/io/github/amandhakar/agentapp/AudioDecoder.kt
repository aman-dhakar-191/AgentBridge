package io.github.amandhakar.agentapp

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteOrder

/** Reads part of an audio file (voice note, recording, song) as 16 kHz mono, using the phone's own decoders. */
object AudioDecoder {
    /** [end] is where the reading stopped, in seconds of the file; [duration] is null when the file doesn't say. */
    data class Part(val end: Double, val duration: Double?, val finished: Boolean)

    fun read(extractor: MediaExtractor, start: Double, seconds: Double, samples: (FloatArray) -> Unit): Part {
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw IllegalArgumentException("That file has no audio")
        val format = extractor.getTrackFormat(track)
        val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) {
            format.getLong(MediaFormat.KEY_DURATION) / 1e6
        } else {
            null
        }
        extractor.selectTrack(track)
        val startUs = (start * 1e6).toLong()
        val stopUs = startUs + (seconds * 1e6).toLong()
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            var output = codec.outputFormat
            var resampler = Resampler(output.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var finished = false
            var end = start
            var idle = 0
            while (true) {
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    output = codec.outputFormat
                    resampler = Resampler(output.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                }
                if (index < 0) {
                    // A broken file must not hang the call.
                    check(++idle < 500) { "The audio decoder stopped answering" }
                    continue
                }
                idle = 0
                if (info.size > 0 && info.presentationTimeUs >= stopUs) {
                    codec.releaseOutputBuffer(index, false)
                    break
                }
                if (info.size > 0 && info.presentationTimeUs >= startUs) {
                    val buffer = codec.getOutputBuffer(index)!!.order(ByteOrder.nativeOrder())
                    buffer.position(info.offset).limit(info.offset + info.size)
                    val channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val isFloat = output.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        output.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    val frames = buffer.remaining() / ((if (isFloat) 4 else 2) * channels)
                    val mono = FloatArray(frames)
                    for (i in 0 until frames) {
                        var sum = 0f
                        repeat(channels) { sum += if (isFloat) buffer.float else buffer.short / 32768f }
                        mono[i] = sum / channels
                    }
                    end = info.presentationTimeUs / 1e6 + frames.toDouble() / output.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    samples(resampler.add(mono))
                }
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    finished = true
                    break
                }
            }
            return Part(end, duration, finished)
        } finally {
            codec.release()
        }
    }

    private const val TIMEOUT_US = 10_000L
}
