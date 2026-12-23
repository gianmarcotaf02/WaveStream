package it.wavestream.app.player.engine

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Motore modulare di riproduzione di WaveStream (Fase 1: Audio Engine Pro).
 *
 * Incapsula la costruzione di [ExoPlayer], la catena FFmpeg + DSP custom,
 * l'audio focus corretto per Android TV e la formattazione dei codec audio.
 */
@UnstableApi
class WavePlayerEngine(
    private val context: Context,
    private val audioBufferSink: TeeAudioProcessor.AudioBufferSink,
    initialConfig: WaveAudioConfig = WaveAudioConfig(),
    private val initialVideoConfig: WaveVideoConfig = WaveVideoConfig()
) {
    private val normalizedInitial = initialConfig.normalized()

    val dspProcessor: WaveAudioDspProcessor = WaveAudioDspProcessor(normalizedInitial)

    private val _audioConfig = MutableStateFlow(normalizedInitial)
    val audioConfig: StateFlow<WaveAudioConfig> = _audioConfig.asStateFlow()

    private var playerRef: ExoPlayer? = null

    // Telemetria live per Stats for Nerds
    @Volatile private var videoDecoderName: String = ""
    @Volatile private var audioDecoderName: String = ""
    @Volatile private var totalDroppedFrames: Long = 0L
    @Volatile private var lastBitrateBps: Long = 0L

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    fun createLoadControl(isLive: Boolean, profile: BufferProfile): LoadControl {
        val builder = DefaultLoadControl.Builder()
            .setPrioritizeTimeOverSizeThresholds(true)

        when (profile) {
            BufferProfile.LOW_LATENCY -> {
                builder.setBufferDurationsMs(
                    if (isLive) 2_000 else 8_000,
                    if (isLive) 12_000 else 20_000,
                    if (isLive) 600 else 1_000,
                    if (isLive) 1_500 else 2_500
                ).setBackBuffer(5_000, true)
            }
            BufferProfile.BALANCED -> {
                builder.setBufferDurationsMs(
                    if (isLive) 3_000 else 15_000,
                    if (isLive) 20_000 else 35_000,
                    if (isLive) 1_000 else 2_000,
                    if (isLive) 3_000 else 4_000
                ).setBackBuffer(10_000, true)
            }
            BufferProfile.HIGH_STABILITY -> {
                builder.setBufferDurationsMs(
                    if (isLive) 6_000 else 25_000,
                    if (isLive) 35_000 else 60_000,
                    if (isLive) 2_000 else 3_000,
                    if (isLive) 5_000 else 6_000
                )
                    .setTargetBufferBytes(96 * 1024 * 1024)
                    .setBackBuffer(15_000, true)
            }
        }
        return builder.build()
    }

    fun createPlayer(
        loadControl: LoadControl,
        mediaSourceFactory: MediaSource.Factory,
        isLive: Boolean
    ): ExoPlayer {
        val currentConfig = _audioConfig.value
        val renderersFactory = WaveRenderersFactory(
            context = context,
            audioBufferSink = audioBufferSink,
            dspProcessor = dspProcessor,
            outputMode = currentConfig.outputMode,
            videoDecoderMode = initialVideoConfig.decoderMode
        )

        val trackSelector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setTunnelingEnabled(initialVideoConfig.decoderMode == VideoDecoderMode.HARDWARE_TUNNELED)
                .build()
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(if (isLive) C.AUDIO_CONTENT_TYPE_UNKNOWN else C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val exoPlayer = ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            .setHandleAudioBecomingNoisy(true)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus= */ true)
            .setVideoChangeFrameRateStrategy(toMedia3FrameRateStrategy(initialVideoConfig.afrMode))
            // Live catch-up: dopo un buffering il player accelera leggermente (0.98-1.04x)
            // per tornare al bordo live invece di restare indietro per sempre
            .setLivePlaybackSpeedControl(
                DefaultLivePlaybackSpeedControl.Builder()
                    .setFallbackMinPlaybackSpeed(0.98f)
                    .setFallbackMaxPlaybackSpeed(1.04f)
                    .build()
            )
            // Seek su TS: salta direttamente al keyframe più vicino (istantaneo) invece
            // del seek esatto che richiede ri-decodifica — solo per i live
            .setSeekParameters(if (isLive) SeekParameters.CLOSEST_SYNC else SeekParameters.DEFAULT)
            .build()

        exoPlayer.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                videoDecoderName = decoderName
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                audioDecoderName = decoderName
            }

            override fun onDroppedVideoFrames(
                eventTime: AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long
            ) {
                totalDroppedFrames += droppedFrames.toLong()
            }

            override fun onBandwidthEstimate(
                eventTime: AnalyticsListener.EventTime,
                totalLoadTimeMs: Int,
                totalBytesLoaded: Long,
                bitrateEstimate: Long
            ) {
                if (bitrateEstimate > 0L) {
                    lastBitrateBps = bitrateEstimate
                }
            }

            override fun onVideoDisabled(
                eventTime: AnalyticsListener.EventTime,
                decoderCounters: DecoderCounters
            ) {
                videoDecoderName = ""
            }

            override fun onAudioDisabled(
                eventTime: AnalyticsListener.EventTime,
                decoderCounters: DecoderCounters
            ) {
                audioDecoderName = ""
            }

            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) {
                if (lastBitrateBps <= 0L && loadEventInfo.loadDurationMs > 0L && loadEventInfo.bytesLoaded > 0L) {
                    lastBitrateBps = (loadEventInfo.bytesLoaded * 8_000L) / loadEventInfo.loadDurationMs
                }
            }
        })

        playerRef = exoPlayer
        applyVolumeToPlayer(exoPlayer, currentConfig)
        return exoPlayer
    }

    fun updateAfrMode(afrMode: AfrMode) {
        playerRef?.videoChangeFrameRateStrategy = toMedia3FrameRateStrategy(afrMode)
    }

    fun collectStatsSnapshot(displayHz: Float, bufferProfile: BufferProfile): PlayerStatsSnapshot {
        val exo = playerRef ?: return PlayerStatsSnapshot(bufferProfileLabel = bufferProfile.label)
        val vf = exo.videoFormat
        val af = exo.audioFormat
        val resolution = if (vf != null && vf.width > 0 && vf.height > 0) {
            "${vf.width}×${vf.height}"
        } else {
            ""
        }
        val bufferedMs = (exo.bufferedPosition - exo.currentPosition).coerceAtLeast(0L)
        val effectiveBitrateBps = when {
            vf != null && vf.bitrate > 0 -> vf.bitrate.toLong()
            lastBitrateBps > 0L -> lastBitrateBps
            else -> 0L
        }
        val tunneling = runCatching { exo.isTunnelingEnabled }.getOrDefault(false)
        return PlayerStatsSnapshot(
            videoCodec = formatVideoCodec(vf?.sampleMimeType),
            resolution = resolution,
            videoFps = vf?.frameRate?.takeIf { it > 0f } ?: 0f,
            displayHz = displayHz,
            videoDecoder = videoDecoderName,
            tunnelingEnabled = tunneling,
            droppedFrames = totalDroppedFrames,
            audioSummary = formatAudioSummary(af),
            audioDecoder = audioDecoderName,
            bufferSeconds = bufferedMs / 1000f,
            bitrateMbps = effectiveBitrateBps / 1_000_000f,
            bufferProfileLabel = bufferProfile.label
        )
    }

    private fun toMedia3FrameRateStrategy(mode: AfrMode): Int = when (mode) {
        AfrMode.OFF -> C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        AfrMode.SEAMLESS, AfrMode.ALWAYS -> C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
    }

    fun updateAudioConfig(newConfig: WaveAudioConfig) {
        val normalized = newConfig.normalized()
        _audioConfig.value = normalized
        dspProcessor.config = normalized
        playerRef?.let { applyVolumeToPlayer(it, normalized) }
    }

    /**
     * Elenca i dispositivi di uscita audio realmente connessi al device Android TV
     * (HDMI, Bluetooth A2DP/BLE, USB Audio, jack/line out, altoparlante integrato),
     * preceduti da "Predefinito di sistema" (`id = null`).
     */
    fun listOutputDevices(): List<AudioOutputDeviceOption> {
        val result = mutableListOf(
            AudioOutputDeviceOption(
                id = null,
                name = "Predefinito di sistema",
                typeLabel = "Auto"
            )
        )
        val devices = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        val seen = mutableSetOf<Pair<String, String>>()

        for (device in devices) {
            val typeLabel = resolveOutputTypeLabel(device.type) ?: continue
            val rawName = device.productName?.toString()?.trim().orEmpty()
            val displayName = rawName.ifEmpty { typeLabel }
            val dedupeKey = displayName.lowercase() to typeLabel
            if (seen.add(dedupeKey)) {
                result.add(
                    AudioOutputDeviceOption(
                        id = device.id,
                        name = displayName,
                        typeLabel = typeLabel
                    )
                )
            }
        }
        return result
    }

    /**
     * Instrada l'audio del player verso un dispositivo specifico (`null` = predefinito di sistema).
     */
    fun setPreferredAudioDevice(deviceId: Int?): Boolean {
        val exo = playerRef ?: return false
        if (deviceId == null) {
            exo.setPreferredAudioDevice(null)
            return true
        }
        val target = audioManager
            ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.firstOrNull { it.id == deviceId }
        exo.setPreferredAudioDevice(target)
        return target != null
    }

    private fun resolveOutputTypeLabel(type: Int): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (type) {
                AudioDeviceInfo.TYPE_HDMI_EARC -> return "HDMI eARC"
                AudioDeviceInfo.TYPE_BLE_HEADSET -> return "Bluetooth LE"
                AudioDeviceInfo.TYPE_BLE_SPEAKER -> return "Bluetooth LE"
            }
        }
        return when (type) {
            AudioDeviceInfo.TYPE_HDMI -> "HDMI"
            AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI ARC"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB Audio"
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Cuffie"
            AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Line Out"
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Altoparlante"
            else -> null
        }
    }

    private fun applyVolumeToPlayer(player: ExoPlayer, cfg: WaveAudioConfig) {
        player.volume = if (cfg.outputMode == AudioOutputMode.STEREO_PCM) {
            // In modalità Stereo PCM l'intera scala 0..200% è gestita dal DSP con soft-limiter
            1.0f
        } else {
            (cfg.volumePercent / 100f).coerceIn(0f, 1f)
        }
    }

    fun formatAudioSummary(format: Format?): String {
        if (format == null) return ""
        val base = formatCodecLabel(format.sampleMimeType, format.channelCount)
        if (base.isEmpty()) return ""
        return if (
            format.channelCount > 2 &&
            _audioConfig.value.outputMode == AudioOutputMode.STEREO_PCM
        ) {
            "$base → Stereo DSP"
        } else {
            base
        }
    }

    companion object {
        fun formatVideoCodec(mimeType: String?): String = when (mimeType) {
            MimeTypes.VIDEO_H265 -> "H.265 / HEVC"
            MimeTypes.VIDEO_H264 -> "H.264 / AVC"
            MimeTypes.VIDEO_AV1 -> "AV1"
            MimeTypes.VIDEO_VP9 -> "VP9"
            MimeTypes.VIDEO_VP8 -> "VP8"
            MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
            MimeTypes.VIDEO_MP4V -> "MPEG-4"
            MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
            else -> mimeType?.substringAfter('/')?.uppercase().orEmpty()
        }

        fun formatCodecLabel(mimeType: String?, channelCount: Int): String {
            val codec = when (mimeType) {
                MimeTypes.AUDIO_AC3 -> "AC3"
                MimeTypes.AUDIO_E_AC3 -> "EAC3"
                MimeTypes.AUDIO_E_AC3_JOC -> "EAC3 Atmos"
                MimeTypes.AUDIO_AC4 -> "AC4"
                MimeTypes.AUDIO_DTS -> "DTS"
                MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
                MimeTypes.AUDIO_DTS_EXPRESS -> "DTS Express"
                MimeTypes.AUDIO_TRUEHD -> "TrueHD"
                MimeTypes.AUDIO_AAC -> "AAC"
                MimeTypes.AUDIO_OPUS -> "Opus"
                MimeTypes.AUDIO_VORBIS -> "Vorbis"
                MimeTypes.AUDIO_FLAC -> "FLAC"
                MimeTypes.AUDIO_MPEG -> "MP3"
                MimeTypes.AUDIO_RAW -> "PCM"
                else -> mimeType?.substringAfter('/')?.uppercase().orEmpty()
            }
            val channels = when {
                channelCount >= 8 -> "7.1"
                channelCount == 6 -> "5.1"
                channelCount == 2 -> "2.0"
                channelCount == 1 -> "1.0"
                channelCount > 0 -> "${channelCount}ch"
                else -> ""
            }
            return listOf(codec, channels).filter { it.isNotEmpty() }.joinToString(" ")
        }
    }
}
