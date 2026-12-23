package it.wavestream.app.player.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign
import kotlin.math.tanh

/**
 * Processore audio DSP in tempo reale per Media3.
 *
 * Funzionalità:
 * - Downmix intelligente 5.1/7.1 → Stereo 2.0 con pesi dedicati per preset.
 * - Voice / Dialogue Boost Mid/Side anche su tracce stereo 2.0.
 * - Night Mode DRC (compressione della gamma dinamica con envelope follower attack/release).
 * - Volume & Boost 0..200% con soft-limiter anti-clipping (curva `tanh`).
 * - Ritardo audio configurabile 0..500 ms (ring buffer) per sync proiettore/Bluetooth.
 *
 * La proprietà [config] è `@Volatile` così le modifiche dalla UI si applicano
 * istantaneamente senza ricreare il player.
 */
@UnstableApi
class WaveAudioDspProcessor(
    initialConfig: WaveAudioConfig = WaveAudioConfig()
) : BaseAudioProcessor() {

    @Volatile
    var config: WaveAudioConfig = initialConfig.normalized()

    private var inChannels: Int = 0
    private var outChannels: Int = 0
    private var sampleRate: Int = 0

    // Stato DRC (envelope follower)
    private var drcEnvelope: Float = 0f
    private var drcAttackCoeff: Float = 0f
    private var drcReleaseCoeff: Float = 0f

    // Ring buffer per ritardo audio fino a 500 ms
    private var delayBuffer: ShortArray = ShortArray(0)
    private var delayWriteIndex: Int = 0

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        if (inputAudioFormat.channelCount <= 0 || inputAudioFormat.sampleRate <= 0) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }

        val currentConfig = config
        val targetOutChannels = if (
            inputAudioFormat.channelCount > 2 &&
            currentConfig.outputMode == AudioOutputMode.STEREO_PCM
        ) {
            2
        } else {
            inputAudioFormat.channelCount
        }

        inChannels = inputAudioFormat.channelCount
        outChannels = targetOutChannels
        sampleRate = inputAudioFormat.sampleRate

        // Coefficienti attack ~5ms, release ~250ms
        drcAttackCoeff = exp(-1.0f / (sampleRate * 0.005f))
        drcReleaseCoeff = exp(-1.0f / (sampleRate * 0.250f))
        drcEnvelope = 0f

        // Alloca ring buffer per ritardo massimo (500 ms = sampleRate / 2 frame)
        val maxDelayFrames = (sampleRate * WaveAudioConfig.MAX_DELAY_MS) / 1000
        val requiredSamples = (maxDelayFrames + 1) * outChannels
        if (delayBuffer.size != requiredSamples) {
            delayBuffer = ShortArray(requiredSamples)
        } else {
            delayBuffer.fill(0)
        }
        delayWriteIndex = 0

        return AudioFormat(sampleRate, outChannels, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val inCh = inChannels
        val outCh = outChannels
        val bytesPerInFrame = inCh * 2
        val frameCount = remaining / bytesPerInFrame
        if (frameCount == 0) return

        val cfg = config
        val preset = cfg.preset
        val gain = computeVolumeGain(cfg.volumePercent)

        val maxDelayFrames = if (outCh > 0 && delayBuffer.isNotEmpty()) {
            (delayBuffer.size / outCh) - 1
        } else {
            0
        }
        val delayFrames = ((sampleRate.toLong() * cfg.audioDelayMs) / 1000L)
            .toInt()
            .coerceIn(0, maxDelayFrames)

        val outBytes = frameCount * outCh * 2
        val output = replaceOutputBuffer(outBytes)

        val frameSamples = FloatArray(inCh)
        val outFrame = FloatArray(outCh)
        val weights = downmixWeightsFor(preset)

        for (f in 0 until frameCount) {
            for (c in 0 until inCh) {
                frameSamples[c] = inputBuffer.short / 32768f
            }

            // 1. Downmix o copia canali
            if (inCh > 2 && outCh == 2) {
                val fl = frameSamples[0]
                val fr = frameSamples[1]
                val fc = if (inCh > 2) frameSamples[2] else 0f
                val lfe = if (inCh > 3) frameSamples[3] else 0f
                val bl = if (inCh > 4) frameSamples[4] else 0f
                val br = if (inCh > 5) frameSamples[5] else 0f
                val sl = if (inCh > 6) frameSamples[6] else 0f
                val sr = if (inCh > 7) frameSamples[7] else 0f

                val leftSurround = bl + sl
                val rightSurround = br + sr

                val left = (fl + weights.center * fc + weights.surround * leftSurround + weights.lfe * lfe) * weights.norm
                val right = (fr + weights.center * fc + weights.surround * rightSurround + weights.lfe * lfe) * weights.norm
                outFrame[0] = left
                outFrame[1] = right
            } else if (inCh == 2 && outCh == 2 &&
                (preset == AudioPreset.DIALOGUE_BOOST || preset == AudioPreset.NIGHT_MODE)
            ) {
                // Mid/Side voice boost per sorgenti stereo
                val l = frameSamples[0]
                val r = frameSamples[1]
                val mid = (l + r) * 0.5f
                val side = (l - r) * 0.5f
                val midBoost = if (preset == AudioPreset.DIALOGUE_BOOST) 1.30f else 1.35f
                val sideScale = 0.85f
                outFrame[0] = mid * midBoost + side * sideScale
                outFrame[1] = mid * midBoost - side * sideScale
            } else {
                val copyCount = minOf(inCh, outCh)
                for (c in 0 until copyCount) {
                    outFrame[c] = frameSamples[c]
                }
            }

            // 2. Night Mode Dynamic Range Compression (DRC)
            if (preset == AudioPreset.NIGHT_MODE) {
                var peak = 0f
                for (c in 0 until outCh) {
                    val a = abs(outFrame[c])
                    if (a > peak) peak = a
                }
                val coeff = if (peak > drcEnvelope) drcAttackCoeff else drcReleaseCoeff
                drcEnvelope = coeff * drcEnvelope + (1f - coeff) * peak

                val targetLevel = 0.125f // ~ -18 dBFS
                val drcGain = when {
                    drcEnvelope < 0.0005f -> 1f
                    drcEnvelope < targetLevel -> (targetLevel / drcEnvelope).coerceAtMost(2.5f)
                    else -> {
                        // Compressione dolce sopra la soglia (ratio ~3:1)
                        val over = drcEnvelope / targetLevel
                        val compressed = Math.pow(over.toDouble(), -0.66).toFloat()
                        compressed.coerceIn(0.35f, 1.0f)
                    }
                }
                for (c in 0 until outCh) {
                    outFrame[c] *= drcGain
                }
            }

            // 3. Gain volume/boost + soft-limiter anti-clipping
            val ringCapacityFrames = if (outCh > 0 && delayBuffer.isNotEmpty()) delayBuffer.size / outCh else 0
            for (c in 0 until outCh) {
                val limited = softLimit(outFrame[c] * gain)
                val pcmSample = (limited * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

                if (delayFrames > 0 && ringCapacityFrames > 0) {
                    val writeOffset = delayWriteIndex * outCh + c
                    delayBuffer[writeOffset] = pcmSample
                    val readFrame = (delayWriteIndex - delayFrames + ringCapacityFrames) % ringCapacityFrames
                    output.putShort(delayBuffer[readFrame * outCh + c])
                } else {
                    output.putShort(pcmSample)
                }
            }

            if (delayFrames > 0 && ringCapacityFrames > 0) {
                delayWriteIndex = (delayWriteIndex + 1) % ringCapacityFrames
            }
        }

        output.flip()
    }

    override fun onFlush() {
        resetInternalState()
    }

    override fun onReset() {
        resetInternalState()
        delayBuffer = ShortArray(0)
        inChannels = 0
        outChannels = 0
        sampleRate = 0
    }

    private fun resetInternalState() {
        drcEnvelope = 0f
        if (delayBuffer.isNotEmpty()) {
            delayBuffer.fill(0)
        }
        delayWriteIndex = 0
    }

    private data class DownmixWeights(
        val center: Float,
        val surround: Float,
        val lfe: Float,
        val norm: Float
    )

    private fun downmixWeightsFor(preset: AudioPreset): DownmixWeights = when (preset) {
        AudioPreset.STANDARD -> DownmixWeights(center = 0.707f, surround = 0.707f, lfe = 0.25f, norm = 0.62f)
        AudioPreset.DIALOGUE_BOOST -> DownmixWeights(center = 1.20f, surround = 0.45f, lfe = 0.15f, norm = 0.58f)
        AudioPreset.NIGHT_MODE -> DownmixWeights(center = 1.30f, surround = 0.35f, lfe = 0.10f, norm = 0.55f)
        AudioPreset.CINEMA -> DownmixWeights(center = 0.85f, surround = 0.75f, lfe = 0.35f, norm = 0.58f)
    }

    companion object {
        /**
         * Curva di guadagno:
         * - 0..100%: lineare (0.0 .. 1.0)
         * - 101..200%: boost percettivo fino a 3.5x (~ +10.9 dB)
         */
        fun computeVolumeGain(volumePercent: Int): Float {
            val clamped = volumePercent.coerceIn(
                WaveAudioConfig.MIN_VOLUME_PERCENT,
                WaveAudioConfig.MAX_VOLUME_PERCENT
            )
            return if (clamped <= 100) {
                clamped / 100f
            } else {
                1.0f + ((clamped - 100) / 100f) * 2.5f
            }
        }

        /**
         * Soft-limiter con soglia 0.75 e knee `tanh` per evitare clipping duro.
         */
        fun softLimit(sample: Float): Float {
            val a = abs(sample)
            if (a <= 0.75f) return sample
            val limited = 0.75f + 0.25f * tanh((a - 0.75f) / 0.25f)
            return sign(sample) * limited
        }
    }
}
