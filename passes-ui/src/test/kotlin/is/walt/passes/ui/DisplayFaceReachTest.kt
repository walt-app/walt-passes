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

        assertThat(filesWith(Regex("LocalDisplayFace provides"))).containsExactly("PassesTheme.kt")
        assertThat(filesWith(Regex("LocalDisplayFace\\.current"))).containsExactly("DisplayFaceStyle.kt")
        assertThat(filesWith(Regex("\\bdraws\\("))).containsExactly("DisplayFaceStyle.kt")
    }

    @Test
    fun onlyTheHeadersLogoTextAndThePrimaryFieldsAskForIt() {
        val calls = sources.associate { it.name to CALL.findAll(it.readText()).count() }.filterValues { it > 0 }

        // The header's logoText; a primary field's cell, and each end of a boarding pass's route.
        assertThat(calls).containsExactly("PassFaceHeader.kt", 1, "PassFaceBodies.kt", 3)
    }

    private fun filesWith(text: Regex): List<String> =
        sources.filter { text.containsMatchIn(it.readText()) }.map { it.name }

    private companion object {
        // A call, not the declaration.
        val CALL = Regex("""(?<!fun )\bdisplayFaceOr\(""")
    }
}
