package `is`.walt.passes.storage.internal

import `is`.walt.passes.core.Barcode
import `is`.walt.passes.core.BarcodeFormat
import `is`.walt.passes.core.ColorValue
import `is`.walt.passes.core.DateStyle
import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.NumberStyle
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassColors
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.TextAlignment
import `is`.walt.passes.core.TransitType
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The `pass_json` blob: `Pass` minus its images and locales, which have rows of their own. A surrogate, as
 * `passes-core` keeps kotlinx-serialization off its types; a load rebuilds the parser's `Pass` without re-verifying.
 */
internal object PassJsonCodec {
    private val json: Json = Json {
        ignoreUnknownKeys = false
        encodeDefaults = true
        explicitNulls = true
    }

    fun encode(pass: Pass): ByteArray {
        val surrogate = pass.toSurrogate()
        return json.encodeToString(PassSurrogate.serializer(), surrogate).encodeToByteArray()
    }

    fun decode(bytes: ByteArray): Pass {
        val surrogate = json.decodeFromString(PassSurrogate.serializer(), bytes.decodeToString())
        return surrogate.toPass()
    }

    /** The text a load reads for [pass]: [encode], each locale row's tag and strings, each image row's locale tag. */
    fun encodedTextBytes(pass: Pass): Long =
        encode(pass).size.toLong() +
            pass.locales.entries.sumOf { (locale, strings) ->
                locale.tag.encodeToByteArray().size.toLong() + encodeStrings(strings).size
            } +
            pass.localizedImages.entries.sumOf { (locale, images) ->
                locale.tag.encodeToByteArray().size.toLong() * images.size
            }

    fun encodeStrings(strings: LocalizedStrings): ByteArray =
        json.encodeToString(LocalizedStringsSurrogate.serializer(), LocalizedStringsSurrogate(strings.entries))
            .encodeToByteArray()

    fun decodeStrings(bytes: ByteArray): LocalizedStrings =
        LocalizedStrings(
            json.decodeFromString(LocalizedStringsSurrogate.serializer(), bytes.decodeToString()).entries,
        )

    @Serializable
    internal data class PassSurrogate(
        val type: PassType,
        val serialNumber: String,
        val description: String,
        val organizationName: String,
        val expirationEpochMs: Long?,
        val voided: Boolean,
        val colors: PassColorsSurrogate,
        val frontFields: PassFieldsSurrogate,
        val backFields: List<PassFieldSurrogate>,
        val barcode: BarcodeSurrogate?,
        // Defaulted: a row stored before the kernel read these holds neither key.
        val logoText: String? = null,
        val transitType: TransitType? = null,
    )

    @Serializable
    internal data class PassColorsSurrogate(
        val foregroundRgb: Int?,
        val backgroundRgb: Int?,
        val labelRgb: Int?,
    )

    @Serializable
    internal data class PassFieldsSurrogate(
        val header: List<PassFieldSurrogate>,
        val primary: List<PassFieldSurrogate>,
        val secondary: List<PassFieldSurrogate>,
        val auxiliary: List<PassFieldSurrogate>,
    )

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    internal data class PassFieldSurrogate(
        val key: String,
        val label: String?,
        val value: String,
        val textAlignment: TextAlignment,
        // Absent for an unstyled field, so it encodes as before; a row from before styles reads as unstyled.
        @EncodeDefault(EncodeDefault.Mode.NEVER) val valueStyle: FieldValueStyleSurrogate? = null,
    )

    @Serializable
    internal data class FieldValueStyleSurrogate(
        val dateStyle: DateStyle,
        val timeStyle: DateStyle,
        val isRelative: Boolean,
        val ignoresTimeZone: Boolean,
        val numberStyle: NumberStyle?,
        val currencyCode: String?,
    )

    @Serializable
    internal data class BarcodeSurrogate(
        val format: BarcodeFormat,
        val message: String,
        val messageEncoding: String,
        val altText: String?,
    )

    @Serializable
    internal data class LocalizedStringsSurrogate(val entries: Map<String, String>)

    private fun Pass.toSurrogate(): PassSurrogate = PassSurrogate(
        type = type,
        serialNumber = serialNumber,
        description = description,
        organizationName = organizationName,
        expirationEpochMs = expirationDate?.epochMillis,
        voided = voided,
        colors = PassColorsSurrogate(
            foregroundRgb = colors.foreground?.rgb,
            backgroundRgb = colors.background?.rgb,
            labelRgb = colors.label?.rgb,
        ),
        frontFields = PassFieldsSurrogate(
            header = frontFields.header.map { it.toSurrogate() },
            primary = frontFields.primary.map { it.toSurrogate() },
            secondary = frontFields.secondary.map { it.toSurrogate() },
            auxiliary = frontFields.auxiliary.map { it.toSurrogate() },
        ),
        backFields = backFields.map { it.toSurrogate() },
        barcode = barcode?.let {
            BarcodeSurrogate(
                format = it.format,
                message = it.message,
                messageEncoding = it.messageEncoding,
                altText = it.altText,
            )
        },
        logoText = logoText,
        transitType = transitType.takeIf { type == PassType.BoardingPass },
    )

    private fun PassField.toSurrogate(): PassFieldSurrogate =
        PassFieldSurrogate(
            key = key,
            label = label,
            value = value,
            textAlignment = textAlignment,
            valueStyle = valueStyle.takeUnless { it == FieldValueStyle.None }?.let {
                FieldValueStyleSurrogate(
                    dateStyle = it.dateStyle,
                    timeStyle = it.timeStyle,
                    isRelative = it.isRelative,
                    ignoresTimeZone = it.ignoresTimeZone,
                    numberStyle = it.numberStyle,
                    currencyCode = it.currencyCode,
                )
            },
        )

    private fun PassSurrogate.toPass(): Pass = Pass(
        type = type,
        serialNumber = serialNumber,
        description = description,
        organizationName = organizationName,
        expirationDate = expirationEpochMs?.let { PassInstant(it) },
        voided = voided,
        colors = PassColors(
            foreground = colors.foregroundRgb?.let { ColorValue(it) },
            background = colors.backgroundRgb?.let { ColorValue(it) },
            label = colors.labelRgb?.let { ColorValue(it) },
        ),
        frontFields = PassFields(
            header = frontFields.header.map { it.toField() },
            primary = frontFields.primary.map { it.toField() },
            secondary = frontFields.secondary.map { it.toField() },
            auxiliary = frontFields.auxiliary.map { it.toField() },
        ),
        backFields = backFields.map { it.toField() },
        barcode = barcode?.let {
            Barcode(
                format = it.format,
                message = it.message,
                messageEncoding = it.messageEncoding,
                altText = it.altText,
            )
        },
        images = emptyMap(),
        locales = emptyMap(),
        logoText = logoText,
        // As the parser gives it: none off a boarding pass, and generic on one stored before the key existed.
        transitType = if (type == PassType.BoardingPass) transitType ?: TransitType.Generic else null,
        localizedImages = emptyMap(),
    )

    private fun PassFieldSurrogate.toField(): PassField =
        PassField(
            key = key,
            label = label,
            value = value,
            textAlignment = textAlignment,
            valueStyle = valueStyle?.let {
                FieldValueStyle(
                    dateStyle = it.dateStyle,
                    timeStyle = it.timeStyle,
                    isRelative = it.isRelative,
                    ignoresTimeZone = it.ignoresTimeZone,
                    numberStyle = it.numberStyle,
                    currencyCode = it.currencyCode,
                )
            } ?: FieldValueStyle.None,
        )
}
