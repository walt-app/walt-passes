package `is`.walt.passes.ui.internal

import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.TransitType
import org.junit.Test

class TransitGlyphTest {
    @Test
    fun everyTransitTypeHasAGlyphOfItsOwn() {
        val glyphs = TransitType.entries.map { transitGlyph(it) }

        assertThat(glyphs.map { it.name }.toSet()).hasSize(TransitType.entries.size)
        assertThat(glyphs.map { it.root }.toSet()).hasSize(TransitType.entries.size)
    }

    @Test
    fun everyGlyphIsDrawnInOneSquareBox() {
        for (glyph in TransitType.entries.map { transitGlyph(it) }) {
            assertThat(listOf(glyph.viewportWidth, glyph.viewportHeight)).containsExactly(24f, 24f)
            assertThat(glyph.defaultWidth).isEqualTo(glyph.defaultHeight)
        }
    }
}
