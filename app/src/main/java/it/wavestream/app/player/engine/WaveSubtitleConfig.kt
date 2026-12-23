package it.wavestream.app.player.engine

import androidx.compose.runtime.Immutable

/**
 * Dimensione dei sottotitoli (frazione altezza video per Media3 `SubtitleView`).
 */
enum class SubtitleTextSize(
    val label: String,
    val fraction: Float
) {
    SMALL("Piccolo", 0.042f),
    MEDIUM("Normale", 0.0533f),
    LARGE("Grande", 0.068f),
    EXTRA_LARGE("Proiettore", 0.085f);

    companion object {
        fun fromName(name: String?): SubtitleTextSize =
            entries.firstOrNull { it.name == name } ?: MEDIUM
    }
}

/**
 * Stile cromatico / contrasto dei sottotitoli.
 */
enum class SubtitleStylePreset(val label: String) {
    WHITE_OUTLINE("Bianco + Bordo"),
    WHITE_BOX("Bianco + Sfondo"),
    YELLOW_OUTLINE("Giallo + Bordo"),
    YELLOW_BOX("Giallo + Sfondo");

    companion object {
        fun fromName(name: String?): SubtitleStylePreset =
            entries.firstOrNull { it.name == name } ?: WHITE_OUTLINE
    }
}

/**
 * Posizione verticale dei sottotitoli rispetto al bordo inferiore del video.
 */
enum class SubtitlePosition(
    val label: String,
    val bottomPaddingFraction: Float
) {
    LOW("Basso", 0.05f),
    STANDARD("Standard", 0.10f),
    HIGH("Alto", 0.17f);

    companion object {
        fun fromName(name: String?): SubtitlePosition =
            entries.firstOrNull { it.name == name } ?: STANDARD
    }
}

/**
 * Configurazione di stile dei sottotitoli applicata in tempo reale su `SubtitleView`.
 */
@Immutable
data class WaveSubtitleConfig(
    val textSize: SubtitleTextSize = SubtitleTextSize.MEDIUM,
    val stylePreset: SubtitleStylePreset = SubtitleStylePreset.WHITE_OUTLINE,
    val position: SubtitlePosition = SubtitlePosition.STANDARD
)

/**
 * Traccia sottotitoli incorporata o caricata esternamente (es. OpenSubtitles).
 */
@Immutable
data class SubtitleTrackOption(
    val index: Int,
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val language: String,
    val isSelected: Boolean
)
