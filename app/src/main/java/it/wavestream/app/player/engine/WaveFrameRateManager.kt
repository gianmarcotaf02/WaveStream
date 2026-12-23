package it.wavestream.app.player.engine

import android.app.Activity
import android.os.Build
import android.view.Display
import kotlin.math.abs

/**
 * Gestisce l'adattamento automatico della frequenza di aggiornamento HDMI (AFR)
 * per eliminare i micro-scatti sui contenuti 23.976 / 24 / 25 / 50 fps.
 */
class WaveFrameRateManager {

    private var appliedModeId: Int = 0

    data class DisplayModeCandidate(
        val modeId: Int,
        val width: Int,
        val height: Int,
        val refreshRate: Float
    )

    @Suppress("DEPRECATION")
    private fun getActiveDisplay(activity: Activity): Display? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            activity.windowManager.defaultDisplay
        }
    }

    fun getCurrentRefreshRate(activity: Activity): Float {
        val display = getActiveDisplay(activity) ?: return 0f
        return display.mode?.refreshRate ?: display.refreshRate
    }

    fun applyFrameRate(activity: Activity, videoFps: Float, afrMode: AfrMode): Float {
        val display = getActiveDisplay(activity) ?: return 0f
        val current = display.mode ?: return display.refreshRate

        if (afrMode != AfrMode.ALWAYS) {
            if (appliedModeId != 0) {
                restoreDefaultMode(activity)
            }
            return current.refreshRate
        }

        val currentCandidate = DisplayModeCandidate(
            modeId = current.modeId,
            width = current.physicalWidth,
            height = current.physicalHeight,
            refreshRate = current.refreshRate
        )
        val supportedCandidates = display.supportedModes.map { mode ->
            DisplayModeCandidate(
                modeId = mode.modeId,
                width = mode.physicalWidth,
                height = mode.physicalHeight,
                refreshRate = mode.refreshRate
            )
        }

        val best = selectBestDisplayMode(videoFps, currentCandidate, supportedCandidates)
            ?: return current.refreshRate

        if (appliedModeId != best.modeId) {
            val params = activity.window.attributes
            params.preferredDisplayModeId = best.modeId
            activity.window.attributes = params
            appliedModeId = best.modeId
        }
        return best.refreshRate
    }

    fun restoreDefaultMode(activity: Activity) {
        if (appliedModeId == 0) return
        val params = activity.window.attributes
        params.preferredDisplayModeId = 0
        activity.window.attributes = params
        appliedModeId = 0
    }

    companion object {
        /**
         * Seleziona la modalità display migliore a parità di risoluzione fisica:
         * 1. Match esatto (±0.15 Hz, es. 23.976 → 23.976 Hz, 50 → 50 Hz)
         * 2. Multiplo esatto 2x (±0.25 Hz, es. 25 → 50 Hz, 24 → 48 Hz)
         * 3. Multiplo esatto 5x (±0.50 Hz, es. 24 → 120 Hz)
         */
        fun selectBestDisplayMode(
            videoFps: Float,
            currentMode: DisplayModeCandidate,
            supportedModes: List<DisplayModeCandidate>
        ): DisplayModeCandidate? {
            if (videoFps <= 1f || supportedModes.isEmpty()) return null

            val sameResolution = supportedModes.filter {
                it.width == currentMode.width && it.height == currentMode.height
            }
            if (sameResolution.isEmpty()) return null

            val exactMatch = sameResolution
                .filter { abs(it.refreshRate - videoFps) <= 0.15f }
                .minByOrNull { abs(it.refreshRate - videoFps) }
            if (exactMatch != null) return exactMatch

            val target2x = videoFps * 2f
            val doubleMatch = sameResolution
                .filter { abs(it.refreshRate - target2x) <= 0.25f }
                .minByOrNull { abs(it.refreshRate - target2x) }
            if (doubleMatch != null) return doubleMatch

            val target5x = videoFps * 5f
            val fiveXMatch = sameResolution
                .filter { abs(it.refreshRate - target5x) <= 0.50f }
                .minByOrNull { abs(it.refreshRate - target5x) }
            if (fiveXMatch != null) return fiveXMatch

            return null
        }
    }
}
