package org.anikodev.candywrapper.ui

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Redesign's Photo background takes the owner's photo: picking Photo waits for the picker, and the painted pictures are gone. */
class RedesignPictureTest {
    private class Harness(var background: String = RedesignStyle.GRADIENT, var picture: String? = null) {
        var opened = 0
        val flow = RedesignPhotoFlow({ picture != null }, { background = it }, { picture = it }).also { it.open = { opened++ } }
    }

    @Test
    fun pickingPhotoWithoutOneOpensThePickerAndACancelKeepsGradient() {
        val h = Harness()
        h.flow.choose(RedesignStyle.PHOTO)
        assertEquals(1, h.opened)
        assertEquals(RedesignStyle.GRADIENT, h.background)
        h.flow.picked(null)
        assertEquals(RedesignStyle.GRADIENT, h.background)
        assertNull(h.picture)
    }

    @Test
    fun aPickSwitchesToThatPhoto() {
        val h = Harness()
        h.flow.choose(RedesignStyle.PHOTO)
        h.flow.picked("photo:a.img")
        assertEquals(RedesignStyle.PHOTO, h.background)
        assertEquals("photo:a.img", h.picture)
    }

    @Test
    fun aCancelledPickDoesNotSwitchALaterChange() {
        val h = Harness()
        h.flow.choose(RedesignStyle.PHOTO)
        h.flow.picked(null)
        h.flow.change()
        h.flow.picked("photo:b.img")
        assertEquals("photo:b.img", h.picture)
        assertEquals(RedesignStyle.GRADIENT, h.background)
    }

    @Test
    fun withAPhotoTheChoiceSwitchesStraightAway() {
        val h = Harness(picture = "photo:a.img")
        h.flow.choose(RedesignStyle.PHOTO)
        assertEquals(RedesignStyle.PHOTO, h.background)
        h.flow.choose(RedesignStyle.GRADIENT)
        assertEquals(RedesignStyle.GRADIENT, h.background)
        assertEquals(0, h.opened)
    }

    @Test
    fun redesignIsTheDefaultOnGradient() {
        val fresh = RedesignStyle.stored(on = true, accent = null, picture = null, dim = null)
        assertTrue(fresh.on)
        assertEquals(RedesignStyle.GRADIENT, fresh.background)
        assertFalse(fresh.photo)
        assertFalse(RedesignStyle.stored(on = false, accent = null, picture = "photo:a.img", dim = null).photo)
    }

    @Test
    fun anInstallThatRanRedesignWithAPhotoKeepsIt() {
        val style = RedesignStyle.stored(true, "violet", "photo:a.img", "50")
        assertTrue(style.photo)
        assertEquals("violet", style.accent)
        assertEquals(50, style.dim)
        assertFalse(RedesignStyle.stored(true, null, "photo:a.img", null, RedesignStyle.GRADIENT).photo)
    }

    @Test
    fun aStoredPaintedPictureReadsAsNoPicture() {
        for (id in OLD_IDS) {
            val style = RedesignStyle.stored(on = true, accent = "violet", picture = id, dim = "50")
            assertTrue(style.on)
            assertNull(style.picture)
            assertFalse(style.photo)
        }
    }

    @Test
    fun anOldIdRendersNothingAndNoPaintedPictureIsLeft() {
        val dir = Files.createTempDirectory("redesign").toFile()
        for (id in OLD_IDS) {
            assertNull(DitherPictures.file(id, dir))
            assertNull(DitherPictures.pixels(id, dir, 4, 4))
        }
        val main = File("src/main/java").walk().filter { it.extension == "kt" }.toList()
        assertTrue(main.isNotEmpty())
        for (f in main) {
            val text = f.readText()
            for (id in OLD_IDS + listOf("Dusk", "Lagoon", "Ember", "Meadow")) assertFalse("$id in ${f.name}", "\"$id\"" in text)
        }
    }

    private companion object { val OLD_IDS = listOf("dusk", "lagoon", "ember", "meadow") }
}
