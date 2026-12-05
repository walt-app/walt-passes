package `is`.walt.passes.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import `is`.walt.passes.core.Barcode
import `is`.walt.passes.core.BarcodeFormat
import `is`.walt.passes.core.ColorValue
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassColors
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.core.TransitType
import `is`.walt.passes.ui.theme.ArgbColor
import `is`.walt.passes.ui.theme.DisplayFace
import `is`.walt.passes.ui.theme.ExpiredBadgeStyle
import `is`.walt.passes.ui.theme.PassesSemantics
import `is`.walt.passes.ui.theme.PassesTheme
import `is`.walt.passes.ui.theme.SecuritySheetStyle
import `is`.walt.passes.ui.theme.SignatureBadgeColors
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** Fixtures for the pass face, shared by its Robolectric tests and its device tests. */
internal object PassFaceFixtures {
    // Off-palette on purpose, so no assertion passes on a Material default.
    val GROUND = Color(0xFF14503C)
    val INK = Color(0xFFF2E6C8)
    val LABEL = Color(0xFFE08A3C)
    val HOST_SURFACE = Color(0xFF3B2E57)

    // The host's wash: neither is a grey, so an image without its colours is told from the ground it sits on.
    val WASH_GROUND = Color(0xFFDDE6EE)
    val WASH_INK = Color(0xFF1E2A4A)

    // A family no Material default uses. It draws printable Basic Latin alone: no accent, no isolate, no other script.
    val DISPLAY_FAMILY = FontFamily.Serif
    val DISPLAY_FACE =
        DisplayFace(
            style = TextStyle(fontFamily = DISPLAY_FAMILY, fontWeight = FontWeight.Black, letterSpacing = 0.05.em),
            draws = { it in 0x20..0x7E },
        )

    // The same three, in a host style that states every other attribute too: none of those may reach the face.
    val LOUD_DISPLAY_STYLE =
        DISPLAY_FACE.style.copy(
            color = Color.Green,
            fontSize = 96.sp,
            fontStyle = FontStyle.Italic,
            fontSynthesis = FontSynthesis.None,
            fontFeatureSettings = "smcp",
            baselineShift = BaselineShift.Superscript,
            textGeometricTransform = TextGeometricTransform(scaleX = 2f),
            background = Color.Yellow,
            textDecoration = TextDecoration.Underline,
            shadow = Shadow(Color.Blue, Offset(4f, 4f), blurRadius = 4f),
            drawStyle = Stroke(width = 2f),
            textAlign = TextAlign.Center,
            textDirection = TextDirection.Rtl,
            lineHeight = 120.sp,
            textIndent = TextIndent(firstLine = 24.sp),
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Top, LineHeightStyle.Trim.Both),
            lineBreak = LineBreak.Heading,
            hyphens = Hyphens.Auto,
            textMotion = TextMotion.Animated,
        )

    fun field(
        key: String,
        label: String? = key.replaceFirstChar { it.uppercase() },
        value: String = "$key value",
    ) = PassField(key = key, label = label, value = value)

    fun qr(altText: String? = "ALT 123") =
        Barcode(format = BarcodeFormat.QR, message = "message", messageEncoding = "iso-8859-1", altText = altText)

    @Suppress("LongParameterList")
    fun pass(
        type: PassType = PassType.Generic,
        organizationName: String = "Acme Rail",
        logoText: String? = null,
        fields: PassFields = PassFields(primary = listOf(field("primary"))),
        barcode: Barcode? = null,
        images: Map<ImageRole, ImageBytes> = emptyMap(),
        locales: Map<PassLocale, LocalizedStrings> = emptyMap(),
        expirationDate: PassInstant? = null,
        colors: PassColors = PassColors(INK.toValue(), GROUND.toValue(), LABEL.toValue()),
        transitType: TransitType? = null,
        voided: Boolean = false,
    ): Pass =
        Pass(
            type = type,
            serialNumber = "0",
            description = "fixture",
            organizationName = organizationName,
            expirationDate = expirationDate,
            voided = voided,
            colors = colors,
            frontFields = fields,
            backFields = emptyList(),
            barcode = barcode,
            images = images,
            locales = locales,
            logoText = logoText,
            transitType = transitType,
            localizedImages = emptyMap(),
        )

    /** A PNG of one opaque colour, written here so that no platform encoder stands between a test and the decode. */
    fun solidPng(width: Int, height: Int, color: Color): ImageBytes = bandedPng(width, height, listOf(color))

    /** A PNG of upright bands of equal width, one for each of [colors] from the left. */
    fun bandedPng(width: Int, height: Int, colors: List<Color>): ImageBytes {
        val bands = colors.map { color -> color.toArgb().let { listOf(it shr 16, it shr 8, it).map(Int::toByte) } }
        val header =
            ByteArrayOutputStream().also {
                DataOutputStream(it).apply {
                    writeInt(width)
                    writeInt(height)
                    write(byteArrayOf(8, RGB_COLOR_TYPE, 0, 0, 0))
                }
            }.toByteArray()
        val rows =
            ByteArrayOutputStream().also { out ->
                DeflaterOutputStream(out).use { deflater ->
                    val row =
                        ByteArray(1) +
                            ByteArray(width * RGB_BYTES) { bands[it / RGB_BYTES * bands.size / width][it % RGB_BYTES] }
                    repeat(height) { deflater.write(row) }
                }
            }.toByteArray()
        return ImageBytes(
            ByteArrayOutputStream().also { out ->
                out.write(PNG_SIGNATURE)
                out.writeChunk("IHDR", header)
                out.writeChunk("IDAT", rows)
                out.writeChunk("IEND", ByteArray(0))
            }.toByteArray(),
        )
    }

    /** A PNG that ends after a header declaring [width] by [height]: sized from that header, then refused. */
    fun headerOnlyPng(width: Int, height: Int): ImageBytes {
        val bytes = solidPng(1, 1, Color.Black).bytes.copyOf(PNG_HEADER_BYTES)
        ByteBuffer.wrap(bytes, PNG_SIGNATURE.size + CHUNK_PREFIX_BYTES, 2 * Int.SIZE_BYTES).putInt(width).putInt(height)
        return ImageBytes(bytes)
    }

    /** Bytes no PNG test admits. */
    fun notAPng(seed: Int = 0): ImageBytes = ImageBytes(ByteArray(64) { (it + seed).toByte() })

    private fun ByteArrayOutputStream.writeChunk(type: String, data: ByteArray) {
        val typed = type.toByteArray(Charsets.US_ASCII) + data
        DataOutputStream(this).apply {
            writeInt(data.size)
            write(typed)
            writeInt(CRC32().apply { update(typed) }.value.toInt())
        }
    }

    fun Color.toValue() = ColorValue(toArgb() and 0xFFFFFF)

    val semantics =
        PassesSemantics(
            signatureBadge =
                SignatureBadgeColors(
                    unsignedBackground = ArgbColor(0xFFFFE0E0.toInt()),
                    unsignedForeground = ArgbColor(0xFF101010.toInt()),
                    selfSignedBackground = ArgbColor(0xFFFFF0E0.toInt()),
                    selfSignedForeground = ArgbColor(0xFF101010.toInt()),
                    appleVerifiedBackground = ArgbColor(0xFFE0FFE0.toInt()),
                    appleVerifiedForeground = ArgbColor(0xFF101010.toInt()),
                    certChainIncompleteBackground = ArgbColor(0xFFFFFFE0.toInt()),
                    certChainIncompleteForeground = ArgbColor(0xFF101010.toInt()),
                ),
            expiredBadge =
                ExpiredBadgeStyle(
                    pillBackground = ArgbColor(0xFF202020.toInt()),
                    pillForeground = ArgbColor(0xFFFFFFFF.toInt()),
                    scrimAlpha = 96,
                    washGround = ArgbColor(WASH_GROUND.toArgb()),
                    washInk = ArgbColor(WASH_INK.toArgb()),
                ),
            securitySheet =
                SecuritySheetStyle(
                    sheetBackground = ArgbColor(0xFFFFFFFF.toInt()),
                    emphasisBackground = ArgbColor(0xFFEFEFEF.toInt()),
                    emphasisForeground = ArgbColor(0xFF000000.toInt()),
                    bodyForeground = ArgbColor(0xFF202020.toInt()),
                    confirmContainer = ArgbColor(0xFF202020.toInt()),
                    confirmForeground = ArgbColor(0xFFFFFFFF.toInt()),
                    cancelForeground = ArgbColor(0xFF202020.toInt()),
                ),
        )

    val STATUSES =
        listOf(
            SignatureStatus.Unsigned,
            SignatureStatus.SelfSigned,
            SignatureStatus.CertChainIncomplete,
            SignatureStatus.AppleVerified,
        )

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private const val RGB_COLOR_TYPE: Byte = 2
    private const val RGB_BYTES = 3

    // A chunk's length and type; then the signature, IHDR with its length, type, data and CRC.
    private const val CHUNK_PREFIX_BYTES = 8
    private const val PNG_HEADER_BYTES = 33
}

/** The host theme the face is drawn in, with a surface no pass fixture uses and [displayFace] when one is given. */
@Composable
internal fun PassFaceHost(displayFace: DisplayFace? = null, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(surface = PassFaceFixtures.HOST_SURFACE)) {
        PassesTheme(semantics = PassFaceFixtures.semantics, displayFace = displayFace, content = content)
    }
}

/** Records the image refusals a face reports; every other event is dropped. */
class RefusalRecorder : UiTelemetryGuard by NoopUiTelemetryGuard {
    val refusals = CopyOnWriteArrayList<ImageDecodeRejection>()

    override fun onImageDecodeRejected(reason: ImageDecodeRejection) {
        refusals += reason
    }
}
