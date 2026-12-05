package `is`.walt.passes.ui

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.ui.internal.ENGLISH_SIGNATURE_WORDS
import `is`.walt.passes.ui.internal.SIGNATURE_WORDS_BY_LANGUAGE
import `is`.walt.passes.ui.internal.SignatureWords
import `is`.walt.passes.ui.internal.signatureWordsFor
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier

/** [signatureStatusWords]: the kernel's words for a pass's signature status, for a host to draw (ADR 0003 D5). */
class SignatureStatusWordsTest {

    // -- The words ---------------------------------------------------------------------------------

    @Test
    fun eachStatusYieldsItsWords() {
        val words = EVERY_STATUS.associateWith { signatureStatusWords(it, PassLocale("en")) }

        assertThat(words).containsExactly(
            SignatureStatus.AppleVerified, "Verified, Apple-issued certificate",
            SignatureStatus.SelfSigned, "Unverified, self-signed",
            SignatureStatus.CertChainIncomplete, "Unverified, certificate not confirmed",
            SignatureStatus.Unsigned, "Unverified, no signature",
        )
    }

    @Test
    fun onlyAnAppleVerifiedPassReadsAsVerified() {
        EVERY_STATUS.forEach { status ->
            val words = signatureStatusWords(status, PassLocale("en"))
            val lead = if (status == SignatureStatus.AppleVerified) "Verified, " else "Unverified, "

            assertWithMessage("$status").that(words).startsWith(lead)
        }
    }

    @Test
    fun theFourAreDistinctAndNotBlankInEveryLanguageTheKernelHas() {
        assertThat(SIGNATURE_WORDS_BY_LANGUAGE).isNotEmpty()
        SIGNATURE_WORDS_BY_LANGUAGE.forEach { (language, table) ->
            val words = EVERY_STATUS.map(table::of)

            assertWithMessage("blank words in $language").that(words.filter { it.isBlank() }).isEmpty()
            assertWithMessage("two statuses share words in $language").that(words).containsNoDuplicates()
        }
    }

    // -- The locale --------------------------------------------------------------------------------

    @Test
    fun englishIsTheOnlyLanguageTheKernelHasToday() {
        // A second language changes every document that says English is the only one.
        assertThat(SIGNATURE_WORDS_BY_LANGUAGE.keys).containsExactly("en")
        assertThat(SIGNATURE_WORDS_BY_LANGUAGE["en"]).isSameInstanceAs(ENGLISH_SIGNATURE_WORDS)
    }

    @Test
    fun aLocaleTheKernelHasNoWordsForGetsEnglish() {
        listOf("tlh", "zz-ZZ", "").forEach { tag ->
            EVERY_STATUS.forEach { status ->
                assertWithMessage("tag '$tag', $status")
                    .that(signatureStatusWords(status, PassLocale(tag)))
                    .isEqualTo(signatureStatusWords(status, PassLocale("en")))
            }
        }
    }

    @Test
    fun aTagIsMatchedByItsLanguageWhateverItsRegionOrScript() {
        val table = mapOf("xx" to OTHER_WORDS, "en" to ENGLISH_SIGNATURE_WORDS)

        listOf("xx", "xx-YY", "xx_YY", "xx-Latn-YY").forEach { tag ->
            assertWithMessage(tag).that(signatureWordsFor(PassLocale(tag), table)).isSameInstanceAs(OTHER_WORDS)
        }
        listOf("en", "en-GB", "en_US").forEach { tag ->
            assertWithMessage(tag)
                .that(signatureWordsFor(PassLocale(tag), table))
                .isSameInstanceAs(ENGLISH_SIGNATURE_WORDS)
        }
    }

    @Test
    fun aLanguageMissingFromTheTableGetsEnglishAndNeverAnotherLanguage() {
        val table = mapOf("xx" to OTHER_WORDS, "en" to ENGLISH_SIGNATURE_WORDS)
        // The language is compared exactly, as passes-core compares a pass's own locales: no case folding, no trim.
        val malformed = listOf("-", "_", "-xx", "_xx", " xx", "xx ", "XX", "Xx-YY", "\u202Exx", "xx\u0000")
        val tags = listOf("xy", "x", "xxx", "yy-xx", "") + malformed

        tags.forEach { tag ->
            assertWithMessage("tag '$tag'")
                .that(signatureWordsFor(PassLocale(tag), table))
                .isSameInstanceAs(ENGLISH_SIGNATURE_WORDS)
        }
    }

    // -- The shape (ADR 0003 D5, "What is still forbidden") ---------------------------------------

    @Test
    fun theWordsComeFromOneFunctionOfAStatusAndALocale() {
        // One method and no `$default` bridge: no overload takes a band or words of the host's, and the
        // locale has no default. PassLocale is a value class, so it compiles to its String and mangles the name.
        val declared = Class.forName("is.walt.passes.ui.SignatureStatusWordsKt").declaredMethods.toList()

        assertThat(declared).hasSize(1)
        val words = declared.single()
        assertThat(words.name).startsWith("signatureStatusWords-")
        assertThat(Modifier.isPublic(words.modifiers)).isTrue()
        assertThat(words.parameterTypes.toList())
            .containsExactly(SignatureStatus::class.java, String::class.java)
            .inOrder()
        assertThat(words.returnType).isEqualTo(String::class.java)
    }

    @Test
    fun noOtherDeclarationInTheModuleTakesTheName() {
        // The reflection above sees one file: an overload in another would be a second way to the words.
        val sources = File(System.getProperty("walt.passes.ui.moduleDir") ?: ".", "src/main").walkTopDown()
            .filter { it.extension == "kt" }
            .toList()
        assertWithMessage("no sources scanned; wrong module dir").that(sources).isNotEmpty()

        val declaring = sources.flatMap { file -> declarationsOfTheName(file.readText()).map { file.name } }

        assertThat(declaring).containsExactly("SignatureStatusWords.kt")
    }

    @Test
    fun theScanSeesAFunctionPropertyOrTypeOfTheNameAndNoCallSite() {
        val declarations = listOf(
            "public fun signatureStatusWords(band: SignatureBand): String = band.name",
            "internal fun SignatureBand.signatureStatusWords(): String = name",
            "fun <T> signatureStatusWords(words: T): String = words.toString()",
            "fun ((SignatureBand) -> Unit).signatureStatusWords(): String = toString()",
            "public val signatureStatusWords: (SignatureBand) -> String = { it.name }",
            "public class Words(val signatureStatusWords: (SignatureBand) -> String)",
            "public object signatureStatusWords { operator fun invoke(band: SignatureBand): String = band.name }",
        )
        val others = listOf(
            "val row = signatureStatusWords(status, locale)",
            "val words by lazy { signatureStatusWords(status, locale) }",
            "fun row(): String = signatureStatusWords(status, locale)",
            "fun row(): String { return signatureStatusWords(status, locale) }",
            "fun draw(signatureStatusWords: String) {}",
            "public fun signatureStatusWordsFor(status: SignatureStatus): String = name",
            "// fun signatureStatusWords(band: SignatureBand) is refused.",
            " * The val signatureStatusWords was removed.",
        )

        assertThat(declarationsOfTheName((declarations + others).joinToString("\n"))).isEqualTo(declarations)
    }

    /** The lines of [source], comments aside, that declare a function, property or type under the name. */
    private fun declarationsOfTheName(source: String): List<String> =
        source.lines().filter { line -> !line.isComment() && DECLARES_THE_NAME.containsMatchIn(line) }

    private fun String.isComment(): Boolean =
        trimStart().let { it.startsWith("*") || it.startsWith("/*") || it.startsWith("//") }

    private companion object {
        // Read from the sealed type, so a fifth status cannot go untested.
        val EVERY_STATUS: List<SignatureStatus> =
            SignatureStatus::class.sealedSubclasses.map { checkNotNull(it.objectInstance) }

        // On one line: a function of the name with any receiver or type parameters, a property, or a type.
        val DECLARES_THE_NAME = Regex(
            """\bfun\b[^={\n]*?\bsignatureStatusWords\s*\(""" +
                """|\b(?:val|var)\b[^(={\n]*\bsignatureStatusWords\b""" +
                """|\b(?:object|class|interface|typealias)\s+signatureStatusWords\b""",
        )

        val OTHER_WORDS = SignatureWords(
            appleVerified = "one",
            selfSigned = "two",
            certChainIncomplete = "three",
            unsigned = "four",
        )
    }
}
