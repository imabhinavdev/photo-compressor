package app.photocompressor.ui.components

import app.photocompressor.model.CompressionMode
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ManualObjective
import app.photocompressor.model.Preset
import app.photocompressor.model.ResizeSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The setup summary must say what the engine will really do to the resolution. */
class OptionsLogicTest {
    @Test
    fun defaultsReduceLargePhotosAutomatically() {
        assertTrue(OptionsLogic.isAutoResize(CompressionSettings()))
        assertEquals(1600, OptionsLogic.autoLongSide(CompressionMode.SmartAuto))
    }

    @Test
    fun eachPresetHasItsOwnSize() {
        val sides = Preset.entries.map { OptionsLogic.autoLongSide(CompressionMode.PresetMode(it)) }
        assertEquals(listOf(3072, 2048, 1280), sides)
    }

    @Test
    fun manualModeAndExplicitSizesAreNotAutomatic() {
        val manual = CompressionSettings(mode = CompressionMode.Manual(ManualObjective.Quality(80)))
        assertFalse(OptionsLogic.isAutoResize(manual))
        assertFalse(OptionsLogic.isAutoResize(CompressionSettings(resize = ResizeSpec.Percent(50))))
        assertFalse(OptionsLogic.isAutoResize(CompressionSettings(smartResize = false)))
    }
}
