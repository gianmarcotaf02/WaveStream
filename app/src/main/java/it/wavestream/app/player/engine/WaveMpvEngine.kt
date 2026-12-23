package it.wavestream.app.player.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import dev.jdtech.mpv.MPVLib
import it.wavestream.app.ui.player.AudioTrackInfo

/**
 * Motore alternativo basato su `libmpv` (`dev.jdtech.mpv:libmpv`) per il Dual Engine
 * di WaveStream. Ideale per MKV 4K HDR ad alto bitrate, DTS-HD/TrueHD e sottotitoli ASS.
 */
class WaveMpvEngine(
    private val listener: Listener
) : MPVLib.EventObserver {

    interface Listener {
        fun onStateChanged(isLoading: Boolean, isPlaying: Boolean)
        fun onProgressChanged(positionMs: Long, durationMs: Long)
        fun onTracksChanged(
            audioTracks: List<AudioTrackInfo>,
            subtitleTracks: List<SubtitleTrackOption>,
            audioSummary: String
        )
        fun onVideoSizeChanged(width: Int, height: Int, fps: Float)
        fun onPlaybackEnded()
        fun onError(message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var initialized = false
    @Volatile private var destroyed = false
    @Volatile private var surfaceAttached = false

    private var pendingUrl: String? = null
    private var pendingStartMs: Long = 0L

    @Volatile private var lastPositionMs: Long = 0L
    @Volatile private var lastDurationMs: Long = 0L
    @Volatile private var lastPaused: Boolean = false
    @Volatile private var lastBuffering: Boolean = true
    @Volatile private var lastWidth: Int = 0
    @Volatile private var lastHeight: Int = 0
    @Volatile private var lastFps: Float = 0f

    val currentPositionMs: Long get() = lastPositionMs
    val durationMs: Long get() = lastDurationMs
    val isPlaying: Boolean get() = initialized && !destroyed && !lastPaused && !lastBuffering
    val videoFps: Float get() = lastFps

    fun initialize(
        context: Context,
        audioConfig: WaveAudioConfig,
        videoConfig: WaveVideoConfig,
        subtitleConfig: WaveSubtitleConfig
    ) {
        if (initialized || destroyed) return
        try {
            MPVLib.create(context.applicationContext)
            MPVLib.setOptionString("vo", "gpu")
            MPVLib.setOptionString("gpu-context", "android")
            MPVLib.setOptionString("opengl-es", "yes")
            MPVLib.setOptionString("ao", "audiotrack")
            MPVLib.setOptionString(
                "hwdec",
                if (videoConfig.decoderMode == VideoDecoderMode.SOFTWARE_FALLBACK) "no" else "mediacodec-copy"
            )
            MPVLib.setOptionString("hwdec-codecs", "all")
            MPVLib.setOptionString("volume-max", "200")
            MPVLib.setOptionString("cache", "yes")
            val demuxerMax = when (videoConfig.bufferProfile) {
                BufferProfile.LOW_LATENCY -> "32MiB"
                BufferProfile.BALANCED -> "64MiB"
                BufferProfile.HIGH_STABILITY -> "128MiB"
            }
            MPVLib.setOptionString("demuxer-max-bytes", demuxerMax)
            MPVLib.setOptionString("demuxer-max-back-bytes", "32MiB")
            MPVLib.setOptionString("user-agent", "WaveStream/1.0")
            MPVLib.setOptionString("force-window", "yes")
            MPVLib.setOptionString("keep-open", "no")

            MPVLib.init()
            MPVLib.addObserver(this)

            MPVLib.observeProperty("time-pos", MPVLib.MPV_FORMAT_DOUBLE)
            MPVLib.observeProperty("duration", MPVLib.MPV_FORMAT_DOUBLE)
            MPVLib.observeProperty("pause", MPVLib.MPV_FORMAT_FLAG)
            MPVLib.observeProperty("paused-for-cache", MPVLib.MPV_FORMAT_FLAG)
            MPVLib.observeProperty("track-list/count", MPVLib.MPV_FORMAT_INT64)
            MPVLib.observeProperty("video-params/w", MPVLib.MPV_FORMAT_INT64)
            MPVLib.observeProperty("video-params/h", MPVLib.MPV_FORMAT_INT64)
            MPVLib.observeProperty("container-fps", MPVLib.MPV_FORMAT_DOUBLE)

            initialized = true
            applyAudioConfig(audioConfig)
            applyVideoConfig(videoConfig)
            applySubtitleConfig(subtitleConfig)
        } catch (t: Throwable) {
            android.util.Log.e("WaveMpvEngine", "Errore init libmpv: ${t.message}", t)
            mainHandler.post { listener.onError("Impossibile avviare libmpv: ${t.message}") }
        }
    }

    fun attachSurface(surface: Surface) {
        if (!initialized || destroyed) return
        try {
            MPVLib.attachSurface(surface)
            surfaceAttached = true
            val url = pendingUrl
            if (!url.isNullOrEmpty()) {
                val start = pendingStartMs
                pendingUrl = null
                pendingStartMs = 0L
                loadMedia(url, start)
            }
        } catch (t: Throwable) {
            android.util.Log.e("WaveMpvEngine", "attachSurface failed: ${t.message}", t)
        }
    }

    fun detachSurface() {
        if (!initialized || destroyed || !surfaceAttached) return
        try {
            MPVLib.detachSurface()
        } catch (_: Throwable) {}
        surfaceAttached = false
    }

    fun loadMedia(url: String, startPositionMs: Long = 0L) {
        if (!initialized || destroyed) return
        if (!surfaceAttached) {
            pendingUrl = url
            pendingStartMs = startPositionMs
            return
        }
        try {
            if (startPositionMs > 0L) {
                MPVLib.setOptionString("start", String.format("%.3f", startPositionMs / 1000.0))
            } else {
                MPVLib.setOptionString("start", "none")
            }
            lastBuffering = true
            mainHandler.post { listener.onStateChanged(isLoading = true, isPlaying = false) }
            MPVLib.command(arrayOf("loadfile", url, "replace"))
            MPVLib.setPropertyBoolean("pause", false)
        } catch (t: Throwable) {
            mainHandler.post { listener.onError("Errore caricamento stream mpv: ${t.message}") }
        }
    }

    fun play() {
        if (!initialized || destroyed) return
        MPVLib.setPropertyBoolean("pause", false)
    }

    fun pause() {
        if (!initialized || destroyed) return
        MPVLib.setPropertyBoolean("pause", true)
    }

    fun togglePlayPause() {
        if (!initialized || destroyed) return
        if (lastPaused) play() else pause()
    }

    fun seekTo(positionMs: Long) {
        if (!initialized || destroyed) return
        val sec = (positionMs.coerceAtLeast(0L) / 1000.0)
        MPVLib.command(arrayOf("seek", sec.toString(), "absolute"))
    }

    fun seekBy(deltaMs: Long) {
        if (!initialized || destroyed) return
        val sec = deltaMs / 1000.0
        MPVLib.command(arrayOf("seek", sec.toString(), "relative"))
    }

    fun setPlaybackSpeed(speed: Float) {
        if (!initialized || destroyed) return
        MPVLib.setPropertyDouble("speed", speed.toDouble().coerceIn(0.25, 4.0))
    }

    fun applyAudioConfig(cfg: WaveAudioConfig) {
        if (!initialized || destroyed) return
        val normalized = cfg.normalized()
        MPVLib.setPropertyInt("volume", normalized.volumePercent)
        MPVLib.setPropertyDouble("audio-delay", normalized.audioDelayMs / 1000.0)

        if (normalized.outputMode == AudioOutputMode.STEREO_PCM) {
            MPVLib.setPropertyString("audio-channels", "stereo")
            MPVLib.setPropertyString("audio-spdif", "")
        } else {
            MPVLib.setPropertyString("audio-channels", "auto-safe")
            MPVLib.setPropertyString("audio-spdif", "ac3,eac3,dts-hd,truehd")
        }

        val af = when (normalized.preset) {
            AudioPreset.STANDARD, AudioPreset.CINEMA -> ""
            AudioPreset.DIALOGUE_BOOST -> "lavfi=[equalizer=f=2000:width_type=q:w=1.2:g=4]"
            AudioPreset.NIGHT_MODE -> "lavfi=[dynaudnorm=f=150:g=15:p=0.9]"
        }
        MPVLib.setPropertyString("af", af)
    }

    fun applyVideoConfig(cfg: WaveVideoConfig) {
        if (!initialized || destroyed) return
        when (cfg.resizeMode) {
            VideoResizeMode.FIT -> {
                MPVLib.setPropertyString("keepaspect", "yes")
                MPVLib.setPropertyDouble("panscan", 0.0)
            }
            VideoResizeMode.ZOOM -> {
                MPVLib.setPropertyString("keepaspect", "yes")
                MPVLib.setPropertyDouble("panscan", 1.0)
            }
            VideoResizeMode.FILL -> {
                MPVLib.setPropertyString("keepaspect", "no")
                MPVLib.setPropertyDouble("panscan", 0.0)
            }
        }
    }

    fun applySubtitleConfig(cfg: WaveSubtitleConfig) {
        if (!initialized || destroyed) return
        val scale = when (cfg.textSize) {
            SubtitleTextSize.SMALL -> 0.8
            SubtitleTextSize.MEDIUM -> 1.0
            SubtitleTextSize.LARGE -> 1.28
            SubtitleTextSize.EXTRA_LARGE -> 1.58
        }
        MPVLib.setPropertyDouble("sub-scale", scale)

        val (color, backColor, borderSize) = when (cfg.stylePreset) {
            SubtitleStylePreset.WHITE_OUTLINE -> Triple("#FFFFFFFF", "#00000000", 3.0)
            SubtitleStylePreset.WHITE_BOX -> Triple("#FFFFFFFF", "#AA000000", 0.0)
            SubtitleStylePreset.YELLOW_OUTLINE -> Triple("#FFFFEB3B", "#00000000", 3.0)
            SubtitleStylePreset.YELLOW_BOX -> Triple("#FFFFEB3B", "#AA000000", 0.0)
        }
        MPVLib.setPropertyString("sub-color", color)
        MPVLib.setPropertyString("sub-back-color", backColor)
        MPVLib.setPropertyDouble("sub-border-size", borderSize)

        val subPos = when (cfg.position) {
            SubtitlePosition.LOW -> 98
            SubtitlePosition.STANDARD -> 92
            SubtitlePosition.HIGH -> 84
        }
        MPVLib.setPropertyInt("sub-pos", subPos)
    }

    fun selectAudioTrack(mpvTrackId: Int) {
        if (!initialized || destroyed) return
        MPVLib.setPropertyInt("aid", mpvTrackId)
    }

    fun selectSubtitleTrack(mpvTrackId: Int?) {
        if (!initialized || destroyed) return
        if (mpvTrackId == null) {
            MPVLib.setPropertyString("sid", "no")
        } else {
            MPVLib.setPropertyInt("sid", mpvTrackId)
        }
    }

    fun addExternalSubtitle(pathOrUrl: String) {
        if (!initialized || destroyed) return
        MPVLib.command(arrayOf("sub-add", pathOrUrl, "select"))
    }

    fun collectStatsSnapshot(displayHz: Float, bufferProfile: BufferProfile): PlayerStatsSnapshot {
        if (!initialized || destroyed) return PlayerStatsSnapshot(bufferProfileLabel = bufferProfile.label)
        val vCodec = MPVLib.getPropertyString("video-codec")?.uppercase().orEmpty()
        val aCodec = MPVLib.getPropertyString("audio-codec-name")?.uppercase().orEmpty()
        val aChannels = MPVLib.getPropertyInt("audio-params/channel-count") ?: 0
        val hwdec = MPVLib.getPropertyString("hwdec-current").orEmpty()
        val dropped = (MPVLib.getPropertyInt("frame-drop-count") ?: 0).toLong()
        val cacheSec = (MPVLib.getPropertyDouble("demuxer-cache-duration") ?: 0.0).toFloat()
        val bitrateBps = MPVLib.getPropertyDouble("video-bitrate") ?: 0.0

        val chText = when {
            aChannels >= 8 -> "7.1"
            aChannels == 6 -> "5.1"
            aChannels == 2 -> "2.0"
            aChannels > 0 -> "${aChannels}ch"
            else -> ""
        }
        val audioSummary = listOf(aCodec, chText).filter { it.isNotEmpty() }.joinToString(" ")
        val resolution = if (lastWidth > 0 && lastHeight > 0) "${lastWidth}×${lastHeight}" else ""

        return PlayerStatsSnapshot(
            videoCodec = vCodec,
            resolution = resolution,
            videoFps = lastFps,
            displayHz = displayHz,
            videoDecoder = if (hwdec.isNotBlank() && hwdec != "no") "mpv ($hwdec)" else "mpv (SW)",
            tunnelingEnabled = false,
            droppedFrames = dropped,
            audioSummary = audioSummary,
            audioDecoder = "libmpv",
            bufferSeconds = cacheSec,
            bitrateMbps = (bitrateBps / 1_000_000.0).toFloat(),
            bufferProfileLabel = bufferProfile.label
        )
    }

    private fun refreshTracks() {
        if (!initialized || destroyed) return
        val count = MPVLib.getPropertyInt("track-list/count") ?: 0
        val audioList = mutableListOf<AudioTrackInfo>()
        val subList = mutableListOf<SubtitleTrackOption>()
        var activeAudioSummary = ""

        for (i in 0 until count) {
            val type = MPVLib.getPropertyString("track-list/$i/type").orEmpty()
            val id = MPVLib.getPropertyInt("track-list/$i/id") ?: continue
            val lang = MPVLib.getPropertyString("track-list/$i/lang") ?: "und"
            val title = MPVLib.getPropertyString("track-list/$i/title")
            val codec = MPVLib.getPropertyString("track-list/$i/codec")?.uppercase().orEmpty()
            val selected = MPVLib.getPropertyBoolean("track-list/$i/selected") ?: false
            val label = title?.takeIf { it.isNotBlank() } ?: lang.uppercase()

            when (type) {
                "audio" -> {
                    audioList.add(
                        AudioTrackInfo(
                            index = audioList.size,
                            groupIndex = -1,
                            trackIndex = id, // ID nativo mpv
                            language = lang,
                            label = label,
                            isSelected = selected,
                            codecInfo = codec
                        )
                    )
                    if (selected) activeAudioSummary = codec
                }
                "sub" -> {
                    subList.add(
                        SubtitleTrackOption(
                            index = subList.size,
                            groupIndex = -1,
                            trackIndex = id, // ID nativo mpv
                            label = label,
                            language = lang,
                            isSelected = selected
                        )
                    )
                }
            }
        }
        mainHandler.post { listener.onTracksChanged(audioList, subList, activeAudioSummary) }
    }

    override fun eventProperty(property: String) {
        // Not used
    }

    override fun eventProperty(property: String, value: Long) {
        if (destroyed) return
        when (property) {
            "track-list/count" -> refreshTracks()
            "video-params/w" -> {
                lastWidth = value.toInt()
                mainHandler.post { listener.onVideoSizeChanged(lastWidth, lastHeight, lastFps) }
            }
            "video-params/h" -> {
                lastHeight = value.toInt()
                mainHandler.post { listener.onVideoSizeChanged(lastWidth, lastHeight, lastFps) }
            }
        }
    }

    override fun eventProperty(property: String, value: Boolean) {
        if (destroyed) return
        when (property) {
            "pause" -> {
                lastPaused = value
                mainHandler.post { listener.onStateChanged(isLoading = lastBuffering, isPlaying = !lastPaused && !lastBuffering) }
            }
            "paused-for-cache" -> {
                lastBuffering = value
                mainHandler.post { listener.onStateChanged(isLoading = lastBuffering, isPlaying = !lastPaused && !lastBuffering) }
            }
        }
    }

    override fun eventProperty(property: String, value: String) {
        // Not used
    }

    override fun eventProperty(property: String, value: Double) {
        if (destroyed) return
        when (property) {
            "time-pos" -> {
                lastPositionMs = (value * 1000.0).toLong().coerceAtLeast(0L)
                lastBuffering = false
                mainHandler.post { listener.onProgressChanged(lastPositionMs, lastDurationMs) }
            }
            "duration" -> {
                lastDurationMs = (value * 1000.0).toLong().coerceAtLeast(0L)
                mainHandler.post { listener.onProgressChanged(lastPositionMs, lastDurationMs) }
            }
            "container-fps" -> {
                lastFps = value.toFloat()
                mainHandler.post { listener.onVideoSizeChanged(lastWidth, lastHeight, lastFps) }
            }
        }
    }

    override fun event(eventId: Int) {
        if (destroyed) return
        when (eventId) {
            MPVLib.MPV_EVENT_FILE_LOADED -> {
                lastBuffering = false
                refreshTracks()
                mainHandler.post { listener.onStateChanged(isLoading = false, isPlaying = !lastPaused) }
            }
            MPVLib.MPV_EVENT_END_FILE -> {
                mainHandler.post { listener.onPlaybackEnded() }
            }
            MPVLib.MPV_EVENT_PLAYBACK_RESTART -> {
                lastBuffering = false
                mainHandler.post { listener.onStateChanged(isLoading = false, isPlaying = !lastPaused) }
            }
        }
    }

    fun release() {
        if (destroyed) return
        destroyed = true
        if (!initialized) return
        try {
            MPVLib.removeObserver(this)
        } catch (_: Throwable) {}
        try {
            if (surfaceAttached) {
                MPVLib.detachSurface()
                surfaceAttached = false
            }
        } catch (_: Throwable) {}
        try {
            MPVLib.destroy()
        } catch (_: Throwable) {}
        initialized = false
    }
}
