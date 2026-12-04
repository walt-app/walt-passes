package `is`.walt.passes.core.internal

import `is`.walt.passes.core.Barcode
import `is`.walt.passes.core.BarcodeFormat
import `is`.walt.passes.core.BarcodeMessageEncoding
import `is`.walt.passes.core.ColorValue
import `is`.walt.passes.core.DateStyle
import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.NumberStyle
import `is`.walt.passes.core.ParserConfig
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassColors
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.TextAlignment
import `is`.walt.passes.core.TransitType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.time.OffsetDateTime

/**
 * `pass.json` as a [Pass] without images or locales: limits before kotlinx sees the bytes, a strict parse, then text
 * caps. The keys `SECURITY.md` lists as parsed and ignored have no field on [Pass] to hold them.
 */
internal fun decodePassJson(
    entries: Map<String, ByteArray>,
    config: ParserConfig,
): PassJsonDecodeResult {
    val bytes =
        entries[PASS_JSON_FILE_NAME]
            ?: return PassJsonDecodeResult.Failed(PassJsonFailure.Missing)
    val decoded = enforceJsonLimits(bytes, config)?.let { PassJsonDecodeResult.Failed(it) } ?: parseAndMap(bytes)
    val textLimit = (decoded as? PassJsonDecodeResult.Ok)?.let { passTextLimit(it.pass, config) }
    return textLimit?.let { PassJsonDecodeResult.Failed(PassJsonFailure.TextTooLong(it)) } ?: decoded
}

private fun parseAndMap(bytes: ByteArray): PassJsonDecodeResult {
    val root =
        runCatching { PASS_JSON.parseToJsonElement(bytes.decodeToString()) as? JsonObject }
            .getOrNull()
            ?: return PassJsonDecodeResult.Failed(PassJsonFailure.InvalidJson)
    val versionFailure = checkVersion(root)
    return versionFailure?.let { PassJsonDecodeResult.Failed(it) }
        ?: resolveAndAssemble(root)
}

private fun checkVersion(root: JsonObject): PassJsonFailure? {
    val version = (root[FIELD_FORMAT_VERSION] as? JsonPrimitive)?.intOrNull
    return if (version == PKPASS_FORMAT_VERSION) null else PassJsonFailure.UnknownFormatVersion(version ?: 0)
}

private fun resolveAndAssemble(root: JsonObject): PassJsonDecodeResult =
    when (val style = resolveStyle(root)) {
        is StyleResolution.Multiple -> PassJsonDecodeResult.Failed(PassJsonFailure.InvalidShape)
        is StyleResolution.Unknown -> PassJsonDecodeResult.Failed(PassJsonFailure.UnknownPassStyle(style.raw))
        is StyleResolution.Found ->
            assemblePass(root, style)
                ?.let { PassJsonDecodeResult.Ok(it) }
                ?: PassJsonDecodeResult.Failed(PassJsonFailure.InvalidShape)
    }

private fun assemblePass(
    root: JsonObject,
    style: StyleResolution.Found,
): Pass? {
    val expiration = parseExpiration(root[FIELD_EXPIRATION_DATE])
    val requireds = readRequiredFields(root)
    if (requireds == null || expiration is ExpirationParse.Malformed) return null
    return Pass(
        type = style.type,
        serialNumber = requireds.serial,
        description = requireds.description,
        organizationName = requireds.organization,
        expirationDate = (expiration as? ExpirationParse.Ok)?.instant,
        voided = (root[FIELD_VOIDED] as? JsonPrimitive)?.booleanOrNull ?: false,
        colors =
            PassColors(
                foreground = parseColor(root.stringFieldOrNull(FIELD_FOREGROUND_COLOR)),
                background = parseColor(root.stringFieldOrNull(FIELD_BACKGROUND_COLOR)),
                label = parseColor(root.stringFieldOrNull(FIELD_LABEL_COLOR)),
            ),
        frontFields =
            PassFields(
                header = parseFieldList(style.node[FIELD_HEADER_FIELDS]),
                primary = parseFieldList(style.node[FIELD_PRIMARY_FIELDS]),
                secondary = parseFieldList(style.node[FIELD_SECONDARY_FIELDS]),
                auxiliary = parseFieldList(style.node[FIELD_AUXILIARY_FIELDS]),
            ),
        backFields = parseFieldList(style.node[FIELD_BACK_FIELDS]),
        barcode = parseBarcode(root),
        images = emptyMap(),
        locales = emptyMap(),
        logoText = root.stringFieldOrNull(FIELD_LOGO_TEXT),
        transitType = style.transitType(),
        localizedImages = emptyMap(),
    )
}

private fun readRequiredFields(root: JsonObject): RequiredFields? {
    val serial = root.stringFieldOrNull(FIELD_SERIAL_NUMBER)
    val description = root.stringFieldOrNull(FIELD_DESCRIPTION)
    val organization = root.stringFieldOrNull(FIELD_ORGANIZATION_NAME)
    return if (serial != null && description != null && organization != null) {
        RequiredFields(serial, description, organization)
    } else {
        null
    }
}

private data class RequiredFields(
    val serial: String,
    val description: String,
    val organization: String,
)

/**
 * Returns the resolved style with its sub-object, or a discriminated reason it could
 * not be resolved. Keeping the four-state outcome (Found / Multiple / Unknown-with-hint
 * / no-hint) in one type lets the caller map cleanly to the right [PassJsonFailure]
 * arm without re-scanning the JSON.
 *
 * In the no-style branch, the first object-valued top-level key not on the known-style
 * or known-non-style allowlist is surfaced as the unknown-style hint. `firstNotNullOf`
 * over the entries gives the first-in-iteration-order semantics required for stable
 * UnknownPassStyle reporting and avoids a multi-jump loop body.
 */
private fun resolveStyle(root: JsonObject): StyleResolution {
    val present = STYLE_KEY_TO_TYPE.entries.filter { root[it.key] is JsonObject }
    return when {
        present.size == 1 -> {
            val entry = present.single()
            StyleResolution.Found(entry.value, root[entry.key] as JsonObject)
        }
        present.size > 1 -> StyleResolution.Multiple
        else -> {
            val hint =
                root.entries.firstNotNullOfOrNull { (k, v) ->
                    val isStyleCandidate =
                        v is JsonObject && k !in STYLE_KEY_TO_TYPE && k !in KNOWN_NON_STYLE_OBJECT_KEYS
                    if (isStyleCandidate) k else null
                } ?: ""
            StyleResolution.Unknown(hint)
        }
    }
}

/**
 * Three-state expiration parse: distinguishes "absent" from "present-but-malformed",
 * which [assemblePass] needs in order to fail an unparseable expirationDate as
 * [PassJsonFailure.InvalidShape] (rather than silently dropping a security-relevant
 * validity window).
 */
private fun parseExpiration(probe: JsonElement?): ExpirationParse {
    if (probe == null || probe is JsonNull) return ExpirationParse.Absent
    val text = (probe as? JsonPrimitive)?.takeIf { it.isString }?.content
    return text?.let {
        runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }
            .map { ms -> ExpirationParse.Ok(PassInstant(ms)) as ExpirationParse }
            .getOrDefault(ExpirationParse.Malformed)
    } ?: ExpirationParse.Malformed
}

/**
 * Accepts both `rgb(R,G,B)` (Apple's preferred encoding for `*Color` fields) and
 * `#RRGGBB` (legacy / hand-authored passes). Returns `null` for `null` input or any
 * unrecognized form so the caller can default to "no color set" without a try/catch.
 */
private fun parseColor(text: String?): ColorValue? {
    val trimmed = text?.trim() ?: return null
    val rgb = RGB_REGEX.matchEntire(trimmed)?.let(::rgbMatchToColor)
    return rgb
        ?: HEX_REGEX.matchEntire(trimmed)?.groupValues?.get(1)?.toIntOrNull(HEX_RADIX)?.let(::ColorValue)
}

private fun rgbMatchToColor(match: MatchResult): ColorValue? {
    val r = match.groupValues[1].toIntOrNull()?.takeIf { it in 0..MAX_COLOR_COMPONENT }
    val g = match.groupValues[2].toIntOrNull()?.takeIf { it in 0..MAX_COLOR_COMPONENT }
    val b = match.groupValues[3].toIntOrNull()?.takeIf { it in 0..MAX_COLOR_COMPONENT }
    if (r == null || g == null || b == null) return null
    val red = r shl RED_SHIFT
    val green = g shl GREEN_SHIFT
    return ColorValue(red or green or b)
}

private fun parseFieldList(node: JsonElement?): List<PassField> {
    val array = node as? JsonArray ?: return emptyList()
    return array.mapNotNull { element ->
        val obj = element as? JsonObject
        val key = obj?.stringFieldOrNull(FIELD_KEY)
        val rawValue = obj?.get(FIELD_VALUE) as? JsonPrimitive
        val value = rawValue?.takeIf { it !is JsonNull }?.content
        if (obj == null || key == null || value == null) {
            null
        } else {
            PassField(
                key = key,
                label = obj.stringFieldOrNull(FIELD_LABEL),
                value = value,
                textAlignment =
                    obj.stringFieldOrNull(FIELD_TEXT_ALIGNMENT)
                        ?.let(TEXT_ALIGNMENT_MAP::get)
                        ?: TextAlignment.Natural,
                valueStyle = parseValueStyle(obj),
            )
        }
    }
}

/** A key that is missing, of the wrong type or an unknown name reads as absent, as `textAlignment` does. */
private fun parseValueStyle(obj: JsonObject): FieldValueStyle =
    FieldValueStyle(
        dateStyle = obj.stringFieldOrNull(FIELD_DATE_STYLE)?.let(DATE_STYLE_MAP::get) ?: DateStyle.None,
        timeStyle = obj.stringFieldOrNull(FIELD_TIME_STYLE)?.let(DATE_STYLE_MAP::get) ?: DateStyle.None,
        isRelative = obj.booleanFieldOrFalse(FIELD_IS_RELATIVE),
        ignoresTimeZone = obj.booleanFieldOrFalse(FIELD_IGNORES_TIME_ZONE),
        numberStyle = obj.stringFieldOrNull(FIELD_NUMBER_STYLE)?.let(NUMBER_STYLE_MAP::get),
        currencyCode = currencyCodeOrNull(obj.stringFieldOrNull(FIELD_CURRENCY_CODE)),
    )

/** An ISO 4217 code in upper case, or null for anything but three ASCII letters. Shared with the encoder. */
internal fun currencyCodeOrNull(raw: String?): String? = raw?.takeIf(CURRENCY_CODE_REGEX::matches)?.uppercase()

private fun JsonObject.booleanFieldOrFalse(name: String): Boolean =
    (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: false

/**
 * The first barcode entry that maps, else the legacy `barcode`, else null. An entry with an unknown
 * format, a missing field or an encoding [BarcodeMessageEncoding.of] refuses is skipped.
 */
private fun parseBarcode(root: JsonObject): Barcode? {
    val fromArray =
        (root[FIELD_BARCODES] as? JsonArray)
            ?.firstNotNullOfOrNull { (it as? JsonObject)?.let(::parseBarcodeNode) }
    return fromArray ?: (root[FIELD_BARCODE] as? JsonObject)?.let(::parseBarcodeNode)
}

private fun parseBarcodeNode(node: JsonObject): Barcode? {
    val format = node.stringFieldOrNull(FIELD_FORMAT)?.let(BARCODE_FORMAT_MAP::get)
    val message = node.stringFieldOrNull(FIELD_MESSAGE)
    val encoding = node.stringFieldOrNull(FIELD_MESSAGE_ENCODING)?.takeIf { BarcodeMessageEncoding.of(it) != null }
    if (format == null || message == null || encoding == null) return null
    return Barcode(
        format = format,
        message = message,
        messageEncoding = encoding,
        altText = node.stringFieldOrNull(FIELD_ALT_TEXT),
    )
}

private fun JsonObject.stringFieldOrNull(name: String): String? {
    val v = this[name] as? JsonPrimitive ?: return null
    return if (v.isString) v.content else null
}

private sealed interface StyleResolution {
    data class Found(val type: PassType, val node: JsonObject) : StyleResolution {
        /** Null off a boarding pass. On one, a missing or unknown value reads as [TransitType.Generic]. */
        fun transitType(): TransitType? {
            if (type != PassType.BoardingPass) return null
            return node.stringFieldOrNull(FIELD_TRANSIT_TYPE)?.let(TRANSIT_TYPE_MAP::get) ?: TransitType.Generic
        }
    }

    data class Unknown(val raw: String) : StyleResolution

    data object Multiple : StyleResolution
}

private sealed interface ExpirationParse {
    data object Absent : ExpirationParse

    data object Malformed : ExpirationParse

    data class Ok(val instant: PassInstant) : ExpirationParse
}

private val PASS_JSON: Json =
    Json {
        isLenient = false
        ignoreUnknownKeys = true
    }

internal val STYLE_KEY_TO_TYPE: Map<String, PassType> =
    linkedMapOf(
        "boardingPass" to PassType.BoardingPass,
        "eventTicket" to PassType.EventTicket,
        "coupon" to PassType.Coupon,
        "storeCard" to PassType.StoreCard,
        "generic" to PassType.Generic,
    )

/**
 * Top-level pass.json keys whose values are JSON objects but which are not pass-style
 * keys. Used to skip past these when scanning for an unknown-style key, so a payload
 * that omits all five known styles surfaces a meaningful raw key in
 * [PassJsonFailure.UnknownPassStyle] rather than e.g. "userInfo".
 *
 * The list is intentionally narrow: only keys we know to be object-valued in real
 * PKPASS payloads. A future Apple-spec'd object-valued metadata key not on the list
 * would surface here as an unknown style — a tolerable false positive (UI says
 * "this parser is too old"), and far less harmful than the false-negative direction
 * (silently lose a future pass style entirely).
 */
private val KNOWN_NON_STYLE_OBJECT_KEYS: Set<String> =
    setOf(
        "nfc",
        "personalization",
        "personalizationToken",
        "userInfo",
        "semantics",
        "barcode",
    )

internal val BARCODE_FORMAT_MAP: Map<String, BarcodeFormat> =
    mapOf(
        "PKBarcodeFormatQR" to BarcodeFormat.QR,
        "PKBarcodeFormatPDF417" to BarcodeFormat.PDF417,
        "PKBarcodeFormatAztec" to BarcodeFormat.Aztec,
        "PKBarcodeFormatCode128" to BarcodeFormat.Code128,
    )

internal val TEXT_ALIGNMENT_MAP: Map<String, TextAlignment> =
    mapOf(
        "PKTextAlignmentLeft" to TextAlignment.Left,
        "PKTextAlignmentCenter" to TextAlignment.Center,
        "PKTextAlignmentRight" to TextAlignment.Right,
        "PKTextAlignmentNatural" to TextAlignment.Natural,
    )

internal val TRANSIT_TYPE_MAP: Map<String, TransitType> =
    mapOf(
        "PKTransitTypeAir" to TransitType.Air,
        "PKTransitTypeBoat" to TransitType.Boat,
        "PKTransitTypeBus" to TransitType.Bus,
        "PKTransitTypeTrain" to TransitType.Train,
        "PKTransitTypeGeneric" to TransitType.Generic,
    )

internal val DATE_STYLE_MAP: Map<String, DateStyle> =
    mapOf(
        "PKDateStyleNone" to DateStyle.None,
        "PKDateStyleShort" to DateStyle.Short,
        "PKDateStyleMedium" to DateStyle.Medium,
        "PKDateStyleLong" to DateStyle.Long,
        "PKDateStyleFull" to DateStyle.Full,
    )

internal val NUMBER_STYLE_MAP: Map<String, NumberStyle> =
    mapOf(
        "PKNumberStyleDecimal" to NumberStyle.Decimal,
        "PKNumberStylePercent" to NumberStyle.Percent,
        "PKNumberStyleScientific" to NumberStyle.Scientific,
        "PKNumberStyleSpellOut" to NumberStyle.SpellOut,
    )

private val CURRENCY_CODE_REGEX = Regex("[A-Za-z]{3}")
private val RGB_REGEX = Regex("""rgb\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*\)""")
private val HEX_REGEX = Regex("""#([0-9a-fA-F]{6})""")

internal const val PASS_JSON_FILE_NAME = "pass.json"
internal const val PKPASS_FORMAT_VERSION = 1
private const val MAX_COLOR_COMPONENT = 255
private const val HEX_RADIX = 16

internal const val FIELD_FORMAT_VERSION = "formatVersion"
internal const val FIELD_SERIAL_NUMBER = "serialNumber"
internal const val FIELD_DESCRIPTION = "description"
internal const val FIELD_ORGANIZATION_NAME = "organizationName"
internal const val FIELD_LOGO_TEXT = "logoText"
internal const val FIELD_TRANSIT_TYPE = "transitType"
internal const val FIELD_EXPIRATION_DATE = "expirationDate"
internal const val FIELD_VOIDED = "voided"
internal const val FIELD_FOREGROUND_COLOR = "foregroundColor"
internal const val FIELD_BACKGROUND_COLOR = "backgroundColor"
internal const val FIELD_LABEL_COLOR = "labelColor"
internal const val FIELD_HEADER_FIELDS = "headerFields"
internal const val FIELD_PRIMARY_FIELDS = "primaryFields"
internal const val FIELD_SECONDARY_FIELDS = "secondaryFields"
internal const val FIELD_AUXILIARY_FIELDS = "auxiliaryFields"
internal const val FIELD_BACK_FIELDS = "backFields"
internal const val FIELD_KEY = "key"
internal const val FIELD_VALUE = "value"
internal const val FIELD_LABEL = "label"
internal const val FIELD_TEXT_ALIGNMENT = "textAlignment"
internal const val FIELD_DATE_STYLE = "dateStyle"
internal const val FIELD_TIME_STYLE = "timeStyle"
internal const val FIELD_IS_RELATIVE = "isRelative"
internal const val FIELD_IGNORES_TIME_ZONE = "ignoresTimeZone"
internal const val FIELD_NUMBER_STYLE = "numberStyle"
internal const val FIELD_CURRENCY_CODE = "currencyCode"
internal const val FIELD_BARCODE = "barcode"
internal const val FIELD_BARCODES = "barcodes"
internal const val FIELD_FORMAT = "format"
internal const val FIELD_MESSAGE = "message"
internal const val FIELD_MESSAGE_ENCODING = "messageEncoding"
internal const val FIELD_ALT_TEXT = "altText"
