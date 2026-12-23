package it.wavestream.app.player.engine

import androidx.compose.runtime.Immutable

/**
 * Modalità di uscita audio gestita da [WavePlayerEngine].
 */
enum class AudioOutputMode(
    val label: String,
    val description: String
) {
    STEREO_PCM(
        label = "Stereo PCM (Pro DSP)",
        description = "Decodifica software + boost, dialoghi e controllo volume sempre attivo"
    ),
    AUTO_PASSTHROUGH(
        label = "Passthrough (AVR/Soundbar)",
        description = "Invia Dolby/DTS diretto via HDMI se supportato"
    );

    companion object {
        fun fromName(name: String?): AudioOutputMode {
            return entries.firstOrNull { it.name == name } ?: STEREO_PCM
        }
    }
}

/**
 * Profili DSP applicati in tempo reale da [WaveAudioDspProcessor].
 */
enum class AudioPreset(
    val label: String,
    val description: String
) {
    STANDARD(
        label = "Standard",
        description = "Bilanciato senza alterazioni"
    ),
    DIALOGUE_BOOST(
        label = "Dialoghi+",
        description = "Esalta le voci e il canale centrale"
    ),
    NIGHT_MODE(
        label = "Notte (DRC)",
        description = "Alza i sussurri e riduce le esplosioni"
    ),
    CINEMA(
        label = "Cinema",
        description = "Mix pieno con maggiore presenza vocale"
    );

    companion object {
        fun fromName(name: String?): AudioPreset {
            return entries.firstOrNull { it.name == name } ?: STANDARD
        }
    }
}

/**
 * Configurazione completa della pipeline audio di WaveStream.
 *
 * @param volumePercent 0..200 (default 100%, sopra il 100% attiva il boost soft-limited).
 * @param preset profilo DSP (downmix / voice boost / DRC notturno).
 * @param outputMode modalità uscita audio (Stereo PCM con DSP vs Passthrough HDMI).
 * @param audioDelayMs ritardo audio in millisecondi (0..500, step 25ms) per sync Bluetooth/proiettore.
 */
@Immutable
data class WaveAudioConfig(
    val volumePercent: Int = 100,
    val preset: AudioPreset = AudioPreset.STANDARD,
    val outputMode: AudioOutputMode = AudioOutputMode.STEREO_PCM,
    val audioDelayMs: Int = 0
) {
    fun normalized(): WaveAudioConfig = copy(
        volumePercent = volumePercent.coerceIn(MIN_VOLUME_PERCENT, MAX_VOLUME_PERCENT),
        audioDelayMs = audioDelayMs.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)
    )

    companion object {
        const val MIN_VOLUME_PERCENT = 0
        const val MAX_VOLUME_PERCENT = 200
        const val VOLUME_STEP = 10
        const val MIN_DELAY_MS = 0
        const val MAX_DELAY_MS = 500
        const val DELAY_STEP_MS = 25
    }
}

/**
 * Rappresenta una destinazione di uscita audio esposta da Android [android.media.AudioManager].
 *
 * @param id identificativo `AudioDeviceInfo.id`, oppure `null` per "Predefinito di sistema".
 */
@Immutable
data class AudioOutputDeviceOption(
    val id: Int?,
    val name: String,
    val typeLabel: String
)
