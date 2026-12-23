package it.wavestream.app.player.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WaveFrameRateManagerTest {

    private val current1080p60 = WaveFrameRateManager.DisplayModeCandidate(
        modeId = 1,
        width = 1920,
        height = 1080,
        refreshRate = 60.0f
    )

    @Test
    fun selectBestDisplayMode_exactMatch23976And50() {
        val modes = listOf(
            current1080p60,
            WaveFrameRateManager.DisplayModeCandidate(2, 1920, 1080, 50.0f),
            WaveFrameRateManager.DisplayModeCandidate(3, 1920, 1080, 24.0f),
            WaveFrameRateManager.DisplayModeCandidate(4, 1920, 1080, 23.976f)
        )

        val cinema = WaveFrameRateManager.selectBestDisplayMode(23.976f, current1080p60, modes)
        assertNotNull(cinema)
        assertEquals(4, cinema!!.modeId)

        val pal = WaveFrameRateManager.selectBestDisplayMode(50.0f, current1080p60, modes)
        assertNotNull(pal)
        assertEquals(2, pal!!.modeId)
    }

    @Test
    fun selectBestDisplayMode_2xMultipleFallbackWhen25HzAbsent() {
        val modes = listOf(
            current1080p60,
            WaveFrameRateManager.DisplayModeCandidate(2, 1920, 1080, 50.0f)
        )

        val match = WaveFrameRateManager.selectBestDisplayMode(25.0f, current1080p60, modes)
        assertNotNull(match)
        assertEquals(2, match!!.modeId)
    }

    @Test
    fun selectBestDisplayMode_ignoresDifferentResolution() {
        val modes = listOf(
            current1080p60,
            WaveFrameRateManager.DisplayModeCandidate(2, 3840, 2160, 23.976f)
        )

        val match = WaveFrameRateManager.selectBestDisplayMode(23.976f, current1080p60, modes)
        assertNull(match)
    }

    @Test
    fun selectBestDisplayMode_returnsNullForUnknownFps() {
        val modes = listOf(
            current1080p60,
            WaveFrameRateManager.DisplayModeCandidate(2, 1920, 1080, 24.0f)
        )

        assertNull(WaveFrameRateManager.selectBestDisplayMode(0f, current1080p60, modes))
        assertNull(WaveFrameRateManager.selectBestDisplayMode(-1f, current1080p60, modes))
    }
}
