package `is`.walt.passes.core

/**
 * Parse limits and trust toggles; ADR 0001 D5 and its addenda give the reasons. Text caps count the
 * UTF-16 chars a [Pass] keeps. [Strict] rejects anything not Apple-signed.
 */
public data class ParserConfig(
    public val maxArchiveBytes: Long = DEFAULT_MAX_ARCHIVE_BYTES,
    public val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    public val maxEntryBytes: Long = DEFAULT_MAX_ENTRY_BYTES,
    public val maxJsonDepth: Int = DEFAULT_MAX_JSON_DEPTH,
    public val maxJsonStringBytes: Int = DEFAULT_MAX_JSON_STRING_BYTES,
    public val maxImagePixelCount: Int = DEFAULT_MAX_IMAGE_PIXEL_COUNT,
    public val maxLocaleCount: Int = DEFAULT_MAX_LOCALE_COUNT,
    public val acceptUnsignedArchives: Boolean = true,
    public val acceptSelfSignedCertificates: Boolean = true,
    public val telemetryGuard: TelemetryGuard = TelemetryGuard.NoOp,
    public val maxInflatedBytes: Long = DEFAULT_MAX_INFLATED_BYTES,
    public val maxNameChars: Int = DEFAULT_MAX_NAME_CHARS,
    public val maxValueChars: Int = DEFAULT_MAX_VALUE_CHARS,
    public val maxStringsEntries: Int = DEFAULT_MAX_STRINGS_ENTRIES,
    public val maxStringsChars: Int = DEFAULT_MAX_STRINGS_CHARS,
    public val maxCertificates: Int = DEFAULT_MAX_CERTIFICATES,
) {
    public companion object {
        public const val DEFAULT_MAX_ARCHIVE_BYTES: Long = 10L * 1024 * 1024
        public const val DEFAULT_MAX_ENTRIES: Int = 256
        public const val DEFAULT_MAX_ENTRY_BYTES: Long = 4L * 1024 * 1024
        public const val DEFAULT_MAX_INFLATED_BYTES: Long = 32L * 1024 * 1024
        public const val DEFAULT_MAX_JSON_DEPTH: Int = 16
        public const val DEFAULT_MAX_JSON_STRING_BYTES: Int = 1 * 1024 * 1024
        public const val DEFAULT_MAX_IMAGE_PIXEL_COUNT: Int = 4096 * 4096
        public const val DEFAULT_MAX_LOCALE_COUNT: Int = 64
        public const val DEFAULT_MAX_NAME_CHARS: Int = 256
        public const val DEFAULT_MAX_VALUE_CHARS: Int = 8 * 1024
        public const val DEFAULT_MAX_STRINGS_ENTRIES: Int = 1024
        public const val DEFAULT_MAX_STRINGS_CHARS: Int = 1024 * 1024
        public const val DEFAULT_MAX_CERTIFICATES: Int = 8

        /**
         * A configuration that rejects unsigned and self-signed archives. Provided for tests
         * and for an opt-in stricter ingestion mode; not the default per
         * decision-wlt-0tn-q1.
         */
        public val Strict: ParserConfig =
            ParserConfig(
                acceptUnsignedArchives = false,
                acceptSelfSignedCertificates = false,
            )
    }
}

/**
 * This limit's ceiling in the unit the parser compares. The exhaustive `when` makes a
 * [ResourceLimit] arm without a [ParserConfig] field a compile error.
 */
public fun ResourceLimit.limitFrom(config: ParserConfig): Long =
    when (this) {
        ResourceLimit.ArchiveSize -> config.maxArchiveBytes
        ResourceLimit.EntryCount -> config.maxEntries.toLong()
        ResourceLimit.EntrySize -> config.maxEntryBytes
        ResourceLimit.JsonDepth -> config.maxJsonDepth.toLong()
        ResourceLimit.JsonStringSize -> config.maxJsonStringBytes.toLong()
        ResourceLimit.ImagePixelCount -> config.maxImagePixelCount.toLong()
        ResourceLimit.LocaleCount -> config.maxLocaleCount.toLong()
        ResourceLimit.InflatedSize -> config.maxInflatedBytes
        ResourceLimit.NameLength -> config.maxNameChars.toLong()
        ResourceLimit.ValueLength -> config.maxValueChars.toLong()
        ResourceLimit.StringsEntryCount -> config.maxStringsEntries.toLong()
        ResourceLimit.StringsSize -> config.maxStringsChars.toLong()
        ResourceLimit.CertificateCount -> config.maxCertificates.toLong()
    }
