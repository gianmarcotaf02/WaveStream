package it.wavestream.app.player.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class WaveAudioDspProcessorTest {

    @Test
    fun downmix51ToStereo_dialogueBoostIncreasesCenterChannelAmplitude() {
        val sampleRate = 48_000
        val frames = 16
        val inFormat = AudioFormat(sampleRate, 6, C.ENCODING_PCM_16BIT)

        val standardProcessor = WaveAudioDspProcessor(
            WaveAudioConfig(volumePercent = 100, preset = AudioPreset.STANDARD, outputMode = AudioOutputMode.STEREO_PCM)
        )
        val outFormatStandard = standardProcessor.configure(inFormat)
        standardProcessor.flush()
        assertEquals(2, outFormatStandard.channelCount)
        assertEquals(C.ENCODING_PCM_16BIT, outFormatStandard.encoding)

        val dialogueProcessor = WaveAudioDspProcessor(
            WaveAudioConfig(volumePercent = 100, preset = AudioPreset.DIALOGUE_BOOST, outputMode = AudioOutputMode.STEREO_PCM)
        )
        val outFormatDialogue = dialogueProcessor.configure(inFormat)
        dialogueProcessor.flush()
        assertEquals(2, outFormatDialogue.channelCount)

        // Pure center channel (index 2 in 5.1 layout: FL, FR, FC, LFE, BL, BR)
        val centerAmplitude: Short = 10_000
        val input1 = createCenterOnly51Buffer(frames, centerAmplitude)
        val input2 = createCenterOnly51Buffer(frames, centerAmplitude)

        standardProcessor.queueInput(input1)
        val stdOut = readAllShorts(standardProcessor.output)

        dialogueProcessor.queueInput(input2)
        val dlgOut = readAllShorts(dialogueProcessor.output)

        assertEquals(frames * 2, stdOut.size)
        assertEquals(frames * 2, dlgOut.size)

        val stdPeak = stdOut.maxOf { abs(it.toInt()) }
        val dlgPeak = dlgOut.maxOf { abs(it.toInt()) }

        assertTrue("Expected Dialogue Boost peak ($dlgPeak) > Standard peak ($stdPeak)", dlgPeak > stdPeak)
    }

    @Test
    fun volumeBoost200_increasesAmplitudeAndSoftLimiterPreventsOverflow() {
        val inFormat = AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)

        val proc100 = WaveAudioDspProcessor(
            WaveAudioConfig(volumePercent = 100, preset = AudioPreset.STANDARD, outputMode = AudioOutputMode.STEREO_PCM)
        )
        proc100.configure(inFormat)
        proc100.flush()

        val proc200 = WaveAudioDspProcessor(
            WaveAudioConfig(volumePercent = 200, preset = AudioPreset.STANDARD, outputMode = AudioOutputMode.STEREO_PCM)
        )
        proc200.configure(inFormat)
        proc200.flush()

        // Moderate signal to verify boost gain
        val quietBuffer1 = createStereoConstantBuffer(frames = 8, value = 4_000)
        val quietBuffer2 = createStereoConstantBuffer(frames = 8, value = 4_000)

        proc100.queueInput(quietBuffer1)
        val out100 = readAllShorts(proc100.output)

        proc200.queueInput(quietBuffer2)
        val out200 = readAllShorts(proc200.output)

        val amp100 = abs(out100[0].toInt())
        val amp200 = abs(out200[0].toInt())
        assertTrue("Expected 200% boost ($amp200) > 100% ($amp100)", amp200 > amp100)

        // Loud signal near full scale must stay soft-limited within Short bounds without wrap-around
        val loudBuffer = createStereoConstantBuffer(frames = 8, value = 30_000)
        proc200.queueInput(loudBuffer)
        val outLoud = readAllShorts(proc200.output)
        outLoud.forEach { sample ->
            assertTrue("Expected positive soft-limited sample without overflow, got $sample", sample > 24_000)
        }
    }

    @Test
    fun audioDelay50ms_delaysImpulseAndFlushClearsBuffer() {
        val sampleRate = 1_000 // 1 sample per ms -> 50 ms = 50 frames
        val inFormat = AudioFormat(sampleRate, 2, C.ENCODING_PCM_16BIT)

        val processor = WaveAudioDspProcessor(
            WaveAudioConfig(
                volumePercent = 100,
                preset = AudioPreset.STANDARD,
                outputMode = AudioOutputMode.STEREO_PCM,
                audioDelayMs = 50
            )
        )
        processor.configure(inFormat)
        processor.flush()

        val frames = 100
        val input = ByteBuffer.allocateDirect(frames * 2 * 2).order(ByteOrder.nativeOrder())
        for (f in 0 until frames) {
            val s: Short = if (f == 0) 15_000 else 0
            input.putShort(s)
            input.putShort(s)
        }
        input.flip()

        processor.queueInput(input)
        val out = readAllShorts(processor.output)
        assertEquals(frames * 2, out.size)

        // Frames 0..49 should be silence, frame 50 should contain the impulse
        assertEquals(0, out[0].toInt())
        assertEquals(0, out[49 * 2].toInt())
        assertTrue("Expected impulse at frame 50, got ${out[50 * 2]}", abs(out[50 * 2].toInt()) > 14_000)

        // After flush, stale delay buffer must be cleared
        processor.flush()
        val silenceInput = createStereoConstantBuffer(frames = 60, value = 0)
        processor.queueInput(silenceInput)
        val afterFlush = readAllShorts(processor.output)
        assertTrue("Expected silence after flush", afterFlush.all { it == 0.toShort() })
    }

    private fun createCenterOnly51Buffer(frames: Int, centerSample: Short): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(frames * 6 * 2).order(ByteOrder.nativeOrder())
        repeat(frames) {
            buf.putShort(0) // FL
            buf.putShort(0) // FR
            buf.putShort(centerSample) // FC
            buf.putShort(0) // LFE
            buf.putShort(0) // BL
            buf.putShort(0) // BR
        }
        buf.flip()
        return buf
    }

    private fun createStereoConstantBuffer(frames: Int, value: Short): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(frames * 2 * 2).order(ByteOrder.nativeOrder())
        repeat(frames) {
            buf.putShort(value)
            buf.putShort(value)
        }
        buf.flip()
        return buf
    }

    private fun readAllShorts(buffer: ByteBuffer): ShortArray {
        val count = buffer.remaining() / 2
        val result = ShortArray(count)
        for (i in 0 until count) {
            result[i] = buffer.short
        }
        return result
    }
}
