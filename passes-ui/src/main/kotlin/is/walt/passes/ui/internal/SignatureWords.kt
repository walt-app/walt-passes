package `is`.walt.passes.ui.internal

import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.SignatureStatus

/** One language's words for a pass's signature status, a string per [SignatureStatus]. */
internal class SignatureWords(
    private val appleVerified: String,
    private val selfSigned: String,
    private val certChainIncomplete: String,
    private val unsigned: String,
) {
    fun of(status: SignatureStatus): String = when (status) {
        SignatureStatus.AppleVerified -> appleVerified
        SignatureStatus.SelfSigned -> selfSigned
        SignatureStatus.CertChainIncomplete -> certChainIncomplete
        SignatureStatus.Unsigned -> unsigned
    }
}

/** The words `SCANNABLE_CARD_THREAT_MODEL.md`'s signature status concession sets, and every locale's fallback. */
internal val ENGLISH_SIGNATURE_WORDS = SignatureWords(
    appleVerified = "Verified, Apple-issued certificate",
    selfSigned = "Unverified, self-signed",
    certChainIncomplete = "Unverified, certificate not confirmed",
    unsigned = "Unverified, no signature",
)

// Compiled in, not string resources: a host resource of the same name would replace a library's string.
internal val SIGNATURE_WORDS_BY_LANGUAGE: Map<String, SignatureWords> = mapOf("en" to ENGLISH_SIGNATURE_WORDS)

/** [table]'s words for the language of [locale], its tag up to the first `-` or `_` compared exactly, else English. */
internal fun signatureWordsFor(
    locale: PassLocale,
    table: Map<String, SignatureWords> = SIGNATURE_WORDS_BY_LANGUAGE,
): SignatureWords = table[locale.tag.substringBefore('-').substringBefore('_')] ?: ENGLISH_SIGNATURE_WORDS
