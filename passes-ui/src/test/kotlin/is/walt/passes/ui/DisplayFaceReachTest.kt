package `is`.walt.passes.ui

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * The host's display face reaches a string through one function, which only `logoText` and the primary fields call
 * (ADR 0003, display face). Read from source, so a new reader on any kernel surface is seen.
 */
class DisplayFaceReachTest {
    private val sources =
        File(System.getProperty("walt.passes.ui.moduleDir") ?: ".", "src/main").walkTopDown()
            .filter { it.extension == "kt" }
            .toList()

    @Test
    fun onlyPassesThemeProvidesItAndOneFunctionReadsIt() {
        assertWithMessage("no sources scanned; wrong module dir").that(sources).isNotEmpty()

        // Its declaration and the one read; the import and the one provider. A second reader adds a mention.
        val mentions = countsOf(Regex("""\bLocalDisplayFace\b"""))
        assertThat(mentions).containsExactly("DisplayFaceStyle.kt", 2, "PassesTheme.kt", 2)
        assertThat(countsOf(Regex("""\bLocalDisplayFace\.current\b"""))).containsExactly("DisplayFaceStyle.kt", 1)
        assertThat(countsOf(Regex("""\bLocalDisplayFace provides\b"""))).containsExactly("PassesTheme.kt", 1)
        // The predicate called, by any spelling, or handed on.
        val predicate = Regex("""\bdraws\s*(\(|\.invoke|::)|::draws\b""")
        assertThat(countsOf(predicate)).containsExactly("DisplayFaceStyle.kt", 1)
    }

    @Test
    fun onlyTheHeadersLogoTextAndThePrimaryFieldsAskForIt() {
        // The header's logoText; a primary field's cell, and each end of a boarding pass's route.
        assertThat(callsOf("displayFaceOr")).containsExactly("PassFaceHeader.kt", 1, "PassFaceBodies.kt", 3)
        // A stacked primary, a lone origin and a style's display value; then a primary over a strip.
        assertThat(callsOf("PrimaryFieldCell")).containsExactly("PassFaceBodies.kt", 3, "PassFaceStrip.kt", 1)
    }

    /** How often each file calls [function], its declaration apart. */
    private fun callsOf(function: String): Map<String, Int> = countsOf(Regex("""(?<!fun )\b$function\("""))

    private fun countsOf(text: Regex): Map<String, Int> =
        sources.associate { it.name to text.findAll(it.readText()).count() }.filterValues { it > 0 }
}
