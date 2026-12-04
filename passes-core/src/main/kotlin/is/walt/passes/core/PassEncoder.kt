package `is`.walt.passes.core

import `is`.walt.passes.core.internal.writePassArchive

/**
 * Encodes a [Pass] as an UNSIGNED `.pkpass` holding only what [Pass] keeps, checked against [config] first.
 * No `signature` is written, so by default it re-imports as [SignatureStatus.Unsigned]; members and why: ADR 0001 D8.
 */
public object PassEncoder {
    public fun encode(
        pass: Pass,
        config: ParserConfig = ParserConfig(),
    ): PassEncodeResult = writePassArchive(pass, config)
}

/** Outcome of [PassEncoder.encode]. Never an exception; see [ParseResult] for the pattern. */
public sealed interface PassEncodeResult {
    /** The archive bytes. Caller owns the array. */
    public class Success(public val bytes: ByteArray) : PassEncodeResult

    /** The [Pass] would produce an archive the parser rejects on [limit]; nothing was written. */
    public data class LimitExceeded(public val limit: ResourceLimit) : PassEncodeResult

    /**
     * A [PassLocale.tag] cannot name a `<tag>.lproj/` directory the parser's path rules
     * accept (empty, contains a separator, looks like a drive letter, or is not valid UTF-16).
     * Payload-free so no pass-derived text reaches `toString`; only a hand-built [Pass] can
     * trip it, since the parser derives every tag from an entry name it already accepted.
     */
    public data object InvalidLocaleTag : PassEncodeResult
}
