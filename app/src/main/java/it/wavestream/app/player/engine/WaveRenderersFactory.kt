package it.wavestream.app.player.engine

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/**
 * RenderersFactory di [WavePlayerEngine].
 *
 * - Preferisce il decoder software FFmpeg (AC3/EAC3/DTS/TrueHD/Opus/FLAC) in modalità
 *   [AudioOutputMode.STEREO_PCM], forzando `AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES`
 *   così Android TV non manda bitstream passthrough HDMI e mantiene attivi sia il DSP sia
 *   i tasti volume del telecomando.
 * - Concatena [WaveAudioDspProcessor] seguito dal [TeeAudioProcessor] usato dal monitor
 *   audio delle sigle/titoli di coda (`CreditsAudioMonitor`).
 */
@UnstableApi
class WaveRenderersFactory(
    context: Context,
    private val audioBufferSink: TeeAudioProcessor.AudioBufferSink,
    private val dspProcessor: WaveAudioDspProcessor,
    private val outputMode: AudioOutputMode,
    private val videoDecoderMode: VideoDecoderMode = VideoDecoderMode.AUTO
) : DefaultRenderersFactory(context) {

    init {
        setEnableDecoderFallback(true)
        setExtensionRendererMode(
            if (outputMode == AudioOutputMode.STEREO_PCM) {
                EXTENSION_RENDERER_MODE_PREFER
            } else {
                EXTENSION_RENDERER_MODE_ON
            }
        )
        if (videoDecoderMode == VideoDecoderMode.SOFTWARE_FALLBACK) {
            setMediaCodecSelector(MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                val decoders = MediaCodecSelector.DEFAULT.getDecoderInfos(
                    mimeType,
                    requiresSecureDecoder,
                    requiresTunnelingDecoder
                )
                decoders.sortedBy { info ->
                    val isSw = info.softwareOnly ||
                        info.name.startsWith("OMX.google.", ignoreCase = true) ||
                        info.name.startsWith("c2.android.", ignoreCase = true)
                    if (isSw) 0 else 1
                }
            })
        }
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink {
        val builder = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf(dspProcessor, TeeAudioProcessor(audioBufferSink)))

        if (outputMode == AudioOutputMode.STEREO_PCM) {
            builder.setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
        }

        return builder.build()
    }
}
