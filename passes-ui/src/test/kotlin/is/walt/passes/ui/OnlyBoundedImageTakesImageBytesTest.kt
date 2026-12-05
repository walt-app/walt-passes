package `is`.walt.passes.ui

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/**
 * A host hands image bytes to `BoundedImage` and to nothing else here (ADR 0003, face amendment). Read from source:
 * an `internal` function compiles to a public JVM method, so reflection cannot tell the two apart.
 */
class OnlyBoundedImageTakesImageBytesTest {
    @Test
    fun noOtherPublicFunctionOrConstructorTakesImageBytes() {
        val sources =
            File(System.getProperty("walt.passes.ui.moduleDir") ?: ".", "src/main").walkTopDown()
                .filter { it.extension == "kt" }
                .toList()
        assertWithMessage("no sources scanned; wrong module dir").that(sources).isNotEmpty()

        val takers = sources.flatMap { publicDeclarationsTaking("ImageBytes", it.readText()) }

        assertThat(takers).containsExactly("BoundedImage")
    }

    @Test
    fun theScanSeesEveryPublicWayInAndSkipsWhatIsNotPublic() {
        val source =
            """
            public fun Open(first: Int, bytes: ImageBytes, draw: (Int) -> Unit) {}
            internal fun Hidden(bytes: ImageBytes) {}
            private fun alsoHidden(bytes: ImageBytes) {}
            public class Holder(internal val bytes: ImageBytes)
            public class Outer { internal class Key(val bytes: ImageBytes) }
            public fun <T> List<T>.generic(bytes: ImageBytes?): T = first()
            public fun ImageBytes.Receiver(size: Int) {}
            public class Second { public constructor(bytes: ImageBytes) }
            public val sink: (ImageBytes) -> Unit = {}
            public fun unrelated(bytes: ByteArray): Int = ImageBytes(bytes).hashCode()
            """.trimIndent()

        assertThat(publicDeclarationsTaking("ImageBytes", source))
            .containsExactly("Open", "Holder", "generic", "Receiver", "constructor", "sink")
    }

    /** The public functions, classes, constructors and properties in [source] whose header names [type]. */
    private fun publicDeclarationsTaking(type: String, source: String): List<String> {
        val names = Regex("\\b$type\\b")
        return PUBLIC_DECLARATION.findAll(source).mapNotNull { match ->
            val header = source.substring(match.range.last + 1).header()
            val keyword = match.groupValues[1]
            val name = if (keyword == "constructor") keyword else NAME.find(header)?.groupValues?.get(1)
            name.takeIf { names.containsMatchIn(header) }
        }.toList()
    }

    /** A declaration up to its body or initializer: the first `{`, `=` or line end outside parentheses. */
    private fun String.header(): String {
        var depth = 0
        forEachIndexed { index, char ->
            when {
                char == '(' -> depth++
                char == ')' -> depth--
                depth == 0 && char in "{=\n" -> return substring(0, index)
            }
        }
        return this
    }

    private companion object {
        // Explicit API mode is strict here, so every public declaration says `public`.
        val PUBLIC_DECLARATION = Regex("""\bpublic\s+(?:[a-z]+\s+)*(fun|class|constructor|val|var)\b""")

        // The identifier before the parameter list, or before a property's type.
        val NAME = Regex("""(\w+)\s*(?:<[^>]*>\s*)?[(:]""")
    }
}
