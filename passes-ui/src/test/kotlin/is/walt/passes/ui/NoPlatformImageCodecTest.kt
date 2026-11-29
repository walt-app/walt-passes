package `is`.walt.passes.ui

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.io.File

/** Pass images and stored thumbnails decode in Kotlin (`PngDecoder`): no platform image codec is called here. */
class NoPlatformImageCodecTest {
    @Test
    fun noSourceCallsAPlatformImageDecoder() {
        val sources =
            File(System.getProperty("walt.passes.ui.moduleDir") ?: ".", "src/main").walkTopDown()
                .filter { it.extension == "kt" }
                .toList()
        assertWithMessage("no sources scanned; wrong module dir").that(sources).isNotEmpty()
        val offenders =
            sources.flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    "${file.path}:${index + 1}".takeIf { !line.isComment() && PLATFORM_CODEC.containsMatchIn(line) }
                }
            }
        assertWithMessage("a platform image codec in passes-ui; decode with PngDecoder").that(offenders).isEmpty()
    }

    @Test
    fun theModuleDoesNotDependOnTheBoundedImageDecoder() {
        val build = File(System.getProperty("walt.passes.ui.moduleDir") ?: ".", "build.gradle.kts").readText()

        assertWithMessage("passes-ui must call no platform image codec").that(build).doesNotContain(IMAGE_DECODE_MODULE)
    }

    private fun String.isComment(): Boolean = trimStart().let { it.startsWith("*") || it.startsWith("//") }

    private companion object {
        const val IMAGE_DECODE_MODULE = ":passes-image-decode"
        val PLATFORM_CODEC =
            Regex(
                "\\b(ImageDecoder|BitmapFactory|BitmapRegionDecoder|decodeBounded|createFromStream|createFromPath|" +
                    "BitmapDrawable|AnimatedImageDrawable|createWithData|createWithContentUri|createWithFilePath|" +
                    "createFromResourceStream|RoundedBitmapDrawableFactory)\\b|" +
                    "Movie\\.decode",
            )
    }
}
