package `is`.walt.passes.core

/**
 * Hook for emitting parser observability events to a host telemetry pipeline. The shape of
 * the event types is the load-bearing security control here: every parameter is either an
 * enum, a count, or a duration. There is no `String` carrying pass content, no field key,
 * no organization name, no serial number, no barcode message.
 *
 * That structural restriction is the trust claim ("Pass content never appears in logs or
 * telemetry" from README.md). A consumer cannot accidentally log PII through this interface
 * because the interface refuses to accept it. Reviewers should treat any future addition of
 * a `String` parameter to these events as a security-policy change requiring re-review.
 */
public interface TelemetryGuard {
    public fun onParseStarted()

    public fun onParseSucceeded(event: ParseSucceededEvent)

    public fun onParseFailed(event: ParseFailedEvent)

    public object NoOp : TelemetryGuard {
        override fun onParseStarted(): Unit = Unit

        override fun onParseSucceeded(event: ParseSucceededEvent): Unit = Unit

        override fun onParseFailed(event: ParseFailedEvent): Unit = Unit
    }
}

/**
 * Counts of what was kept: [localeCount] counts strings locales, [imageCount] top-level and localized images.
 * [droppedLocaleCount] counts `.strings` that did not parse, [droppedImageCount] images that were not a PNG.
 */
public data class ParseSucceededEvent(
    public val passType: PassType,
    public val signatureStatus: SignatureStatusKind,
    public val archiveBytes: Long,
    public val durationMillis: Long,
    public val imageCount: Int,
    public val localeCount: Int,
    public val droppedLocaleCount: Int = 0,
    public val droppedImageCount: Int = 0,
)

/**
 * [outcome] is a computed property, not a constructor arg, so the cross-field invariant
 * `outcome == reason.toKind()` is enforced by construction rather than by convention. A
 * caller cannot build an event with mismatched bucket and reason; the only knobs that
 * shape the event are [reason] and [durationMillis]. Equality / [hashCode] / [copy] /
 * destructuring follow the data-class shape — i.e. two events with the same [reason]
 * and [durationMillis] are equal regardless, which is the right semantics because
 * [outcome] adds no independent information.
 */
public data class ParseFailedEvent(
    public val reason: ParseFailureReason,
    public val durationMillis: Long,
) {
    public val outcome: ParseFailureKind
        get() = reason.toKind()
}

/**
 * Telemetry-safe flattening of [SignatureStatus]. Mirrors the sealed-interface arms but
 * lives as an enum so it can travel through metric backends that prefer dimension strings.
 */
public enum class SignatureStatusKind {
    Unsigned,
    SelfSigned,
    AppleVerified,
    CertChainIncomplete,
}

/**
 * Telemetry-safe flattening of [ParseResult] failure arms. Resource-limit hits are surfaced
 * as their own bucket because they are the most operationally-meaningful failure for tuning
 * [ParserConfig] limits.
 */
public enum class ParseFailureKind {
    Tampered,
    Malformed,
    Unsupported,
    ResourceLimitExceeded,
}

/**
 * One value per failure arm and per [ResourceLimit], with no arm payload, so telemetry never carries pass
 * content; [toFailureReason]'s exhaustive `when` makes a new arm without a value a compile error.
 */
public enum class ParseFailureReason {
    // TamperReason arms.
    ManifestSignatureMismatch,
    FileHashMismatch,
    SignatureCryptoFailure,
    SignerCertificateMissing,
    SignatureUntrusted,

    // MalformedReason arms (non-resource).
    NotAZipArchive,
    MissingPassJson,
    MissingManifest,
    InvalidPassJson,
    InvalidManifest,
    InvalidStrings,

    // ResourceLimit sub-buckets — surfaced individually because the operational signal of
    // "which guard tripped" is exactly what makes ResourceLimitExceeded its own bucket in
    // [ParseFailureKind] in the first place.
    ArchiveSizeLimit,
    EntryCountLimit,
    EntrySizeLimit,
    JsonDepthLimit,
    JsonStringSizeLimit,
    ImagePixelCountLimit,
    LocaleCountLimit,
    InflatedSizeLimit,
    NameLengthLimit,
    ValueLengthLimit,
    StringsEntryCountLimit,
    StringsSizeLimit,
    CertificateCountLimit,

    // UnsupportedReason arms.
    UnsupportedFormatVersion,
    UnknownPassStyle,
    EncryptedArchive,
}

/**
 * The [ParseFailureKind] bucket of this reason, so [ParseFailedEvent] can check `reason` against `outcome`.
 * The exhaustive `when` makes a reason without a bucket a compile error.
 */
public fun ParseFailureReason.toKind(): ParseFailureKind =
    when (this) {
        ParseFailureReason.ManifestSignatureMismatch,
        ParseFailureReason.FileHashMismatch,
        ParseFailureReason.SignatureCryptoFailure,
        ParseFailureReason.SignerCertificateMissing,
        ParseFailureReason.SignatureUntrusted,
        -> ParseFailureKind.Tampered

        ParseFailureReason.NotAZipArchive,
        ParseFailureReason.MissingPassJson,
        ParseFailureReason.MissingManifest,
        ParseFailureReason.InvalidPassJson,
        ParseFailureReason.InvalidManifest,
        ParseFailureReason.InvalidStrings,
        -> ParseFailureKind.Malformed

        ParseFailureReason.ArchiveSizeLimit,
        ParseFailureReason.EntryCountLimit,
        ParseFailureReason.EntrySizeLimit,
        ParseFailureReason.JsonDepthLimit,
        ParseFailureReason.JsonStringSizeLimit,
        ParseFailureReason.ImagePixelCountLimit,
        ParseFailureReason.LocaleCountLimit,
        ParseFailureReason.InflatedSizeLimit,
        ParseFailureReason.NameLengthLimit,
        ParseFailureReason.ValueLengthLimit,
        ParseFailureReason.StringsEntryCountLimit,
        ParseFailureReason.StringsSizeLimit,
        ParseFailureReason.CertificateCountLimit,
        -> ParseFailureKind.ResourceLimitExceeded

        ParseFailureReason.UnsupportedFormatVersion,
        ParseFailureReason.UnknownPassStyle,
        ParseFailureReason.EncryptedArchive,
        -> ParseFailureKind.Unsupported
    }
