package it.wavestream.app.player.engine

import androidx.compose.runtime.Immutable

/**
 * Motore di riproduzione selezionabile dal pannello Video Pro (Dual Engine).
 */
enum class PlayerBackend(
    val label: String,
    val description: String
) {
    MEDIA3_PRO(
        label = "Media3 Pro",
        description = "Motore principale: FFmpeg, DSP custom, sigle e cache offline"
    ),
    LIBMPV(
        label = "libmpv",
        description = "Motore nativo enthusiast per MKV 4K HDR, DTS-HD e sottotitoli ASS"
    );

    companion object {
        fun fromName(name: String?): PlayerBackend =
            entries.firstOrNull { it.name == name } ?: MEDIA3_PRO
    }
}

/**
 * Strategia di adattamento automatico della frequenza di aggiornamento HDMI (Auto Frame Rate).
 */
enum class AfrMode(
    val label: String,
    val description: String
) {
    OFF(
        label = "Disattivato",
        description = "Mantiene la frequenza fissa della TV/proiettore"
    ),
    SEAMLESS(
        label = "Fluido",
        description = "Adatta gli Hz solo se supportato senza schermo nero"
    ),
    ALWAYS(
        label = "Sempre (24p)",
        description = "Adatta sempre gli Hz HDMI al framerate del film (zero micro-scatti)"
    );

    companion object {
        fun fromName(name: String?): AfrMode =
            entries.firstOrNull { it.name == name } ?: OFF
    }
}

/**
 * Profilo di buffering per [WavePlayerEngine].
 */
enum class BufferProfile(
    val label: String,
    val description: String
) {
    LOW_LATENCY(
        label = "Avvio Lampo",
        description = "Zapping e avvio rapidissimi su rete stabile"
    ),
    BALANCED(
        label = "Bilanciato",
        description = "Equilibrio ottimale tra avvio rapido e stabilità"
    ),
    HIGH_STABILITY(
        label = "Anti-Buffering",
        description = "Buffer ampio (fino a 60s) per 4K pesanti o reti instabili"
    );

    companion object {
        fun fromName(name: String?): BufferProfile =
            entries.firstOrNull { it.name == name } ?: BALANCED
    }
}

/**
 * Strategia di decodifica video.
 */
enum class VideoDecoderMode(
    val label: String,
    val description: String
) {
    AUTO(
        label = "Auto (HW)",
        description = "Decodifica hardware con fallback software automatico"
    ),
    HARDWARE_TUNNELED(
        label = "4K Tunneling",
        description = "Riduce frame drop su 4K HDR ad alto bitrate"
    ),
    SOFTWARE_FALLBACK(
        label = "Preferisci SW",
        description = "Utile se il decoder hardware mostra artefatti"
    );

    companion object {
        fun fromName(name: String?): VideoDecoderMode =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/**
 * Modalità di ridimensionamento video su schermo.
 */
enum class VideoResizeMode(
    val label: String
) {
    FIT("Originale"),
    ZOOM("Riempi"),
    FILL("Adatta 16:9");

    companion object {
        fun fromName(name: String?): VideoResizeMode =
            entries.firstOrNull { it.name == name } ?: FIT
    }
}

/**
 * Configurazione completa della pipeline Video Pro di WaveStream.
 */
@Immutable
data class WaveVideoConfig(
    val backend: PlayerBackend = PlayerBackend.MEDIA3_PRO,
    val afrMode: AfrMode = AfrMode.OFF,
    val bufferProfile: BufferProfile = BufferProfile.BALANCED,
    val decoderMode: VideoDecoderMode = VideoDecoderMode.AUTO,
    val resizeMode: VideoResizeMode = VideoResizeMode.FIT,
    val statsForNerdsEnabled: Boolean = false
)

/**
 * Snapshot telemetrico in tempo reale mostrato da *Stats for Nerds*.
 */
@Immutable
data class PlayerStatsSnapshot(
    val videoCodec: String = "",
    val resolution: String = "",
    val videoFps: Float = 0f,
    val displayHz: Float = 0f,
    val videoDecoder: String = "",
    val tunnelingEnabled: Boolean = false,
    val droppedFrames: Long = 0L,
    val audioSummary: String = "",
    val audioDecoder: String = "",
    val bufferSeconds: Float = 0f,
    val bitrateMbps: Float = 0f,
    val bufferProfileLabel: String = ""
)
