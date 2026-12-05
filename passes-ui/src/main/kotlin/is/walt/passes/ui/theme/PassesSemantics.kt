package `is`.walt.passes.ui.theme

import java.util.Locale
import kotlin.math.pow

/**
 * Semantic slots a host supplies to `passes-ui` that Material 3 has no analogue for; all other
 * chrome comes from the host's `MaterialTheme` (ADR 0003). Colours are packed [ArgbColor]s.
 */
public data class PassesSemantics(
    public val signatureBadge: SignatureBadgeColors,
    public val expiredBadge: ExpiredBadgeStyle,
    public val securitySheet: SecuritySheetStyle,
)

/**
 * Color slots for the trust badge `PassFront` draws unless the host turns it off. The
 * four slots mirror `passes-core`'s `SignatureStatusKind`; adding an arm to
 * `SignatureStatusKind` forces a corresponding addition here, making "what color does
 * the new trust band wear?" a deliberate design choice rather than an unspecified default.
 *
 * `appleVerified` is the only slot that should read as positive / trusted; the others
 * read as informational, cautionary, or warning depending on the host's palette.
 * Concrete color values are the host theme's responsibility.
 */
public data class SignatureBadgeColors(
    public val unsignedBackground: ArgbColor,
    public val unsignedForeground: ArgbColor,
    public val selfSignedBackground: ArgbColor,
    public val selfSignedForeground: ArgbColor,
    public val appleVerifiedBackground: ArgbColor,
    public val appleVerifiedForeground: ArgbColor,
    public val certChainIncompleteBackground: ArgbColor,
    public val certChainIncompleteForeground: ArgbColor,
)

/**
 * An expired or voided pass's colours, the host's and never the pass's: the wash `PassFront` draws, and the pill and
 * black scrim of `ExpiredOverlay`. The wash pair must be opaque and 4.5 to one apart, or construction throws.
 */
public data class ExpiredBadgeStyle(
    public val pillBackground: ArgbColor,
    public val pillForeground: ArgbColor,
    public val scrimAlpha: Int,
    public val washGround: ArgbColor,
    public val washInk: ArgbColor,
) {
    init {
        require(washGround.isOpaque() && washInk.isOpaque()) { "Both wash colours must be opaque: ${washPair()}." }
        val contrast = wcagContrast(washGround, washInk)
        require(contrast >= MIN_WASH_CONTRAST) {
            val ratio = "%.2f".format(Locale.ROOT, contrast)
            "The wash ink must stand $MIN_WASH_CONTRAST to one on its ground: ${washPair()} is $ratio."
        }
    }

    private fun washPair(): String =
        "wash ground %08X, wash ink %08X".format(Locale.ROOT, washGround.argb, washInk.argb)
}

/** WCAG 2's contrast ratio between two opaque colours, from 1 to 21. Plain arithmetic, so JVM tests read it (D7). */
internal fun wcagContrast(first: ArgbColor, second: ArgbColor): Double {
    val lighter = maxOf(first.relativeLuminance(), second.relativeLuminance())
    val darker = minOf(first.relativeLuminance(), second.relativeLuminance())
    return (lighter + LUMINANCE_OFFSET) / (darker + LUMINANCE_OFFSET)
}

private fun ArgbColor.isOpaque(): Boolean = argb ushr ALPHA_SHIFT == CHANNEL_MAX

private fun ArgbColor.relativeLuminance(): Double =
    RED_WEIGHT * linear(argb shr RED_SHIFT) + GREEN_WEIGHT * linear(argb shr GREEN_SHIFT) + BLUE_WEIGHT * linear(argb)

/** One sRGB channel, the low eight bits of [channel], as linear light. */
private fun linear(channel: Int): Double {
    val encoded = (channel and CHANNEL_MAX) / CHANNEL_MAX.toDouble()
    return if (encoded <= SRGB_LINEAR_BELOW) {
        encoded / SRGB_LINEAR_DIVISOR
    } else {
        ((encoded + SRGB_A) / (1 + SRGB_A)).pow(SRGB_GAMMA)
    }
}

private const val MIN_WASH_CONTRAST = 4.5
private const val LUMINANCE_OFFSET = 0.05
private const val RED_WEIGHT = 0.2126
private const val GREEN_WEIGHT = 0.7152
private const val BLUE_WEIGHT = 0.0722
private const val SRGB_LINEAR_BELOW = 0.04045
private const val SRGB_LINEAR_DIVISOR = 12.92
private const val SRGB_A = 0.055
private const val SRGB_GAMMA = 2.4
private const val CHANNEL_MAX = 0xFF
private const val ALPHA_SHIFT = 24
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8

/**
 * Styling for the URL / phone / email confirmation sheets. These sheets present the
 * *visible* target of an outbound action (the actual URL, phone number, or address)
 * before the user confirms. The styling exists so the sheets visibly differ from
 * chrome dialogs and bottom sheets used elsewhere in walt-android, reducing the chance
 * of muscle-memory dismissal.
 *
 * [emphasisBackground] / [emphasisForeground] style the panel that contains the
 * to-be-actioned target string itself; [bodyForeground] styles the explanatory copy.
 *
 * [eyebrowForeground] and [mutedForeground] are consumed by the [B3EmphasisStyle.DomainHero]
 * layout (wpass-48v) for the `LEAVING THIS APP` / `CALLING` / `EMAILING` eyebrow and the
 * forensic / provenance / hairline chrome respectively. Defaults approximate M3
 * `colorScheme.outline` (eyebrow) and `outlineVariant` (muted) so a host that has not
 * yet wired R2 tokens still gets a reasonable hierarchy; production callers
 * (walt-android) override both to flow the brand palette through the same way
 * [bodyForeground] already does.
 */
public data class SecuritySheetStyle(
    public val sheetBackground: ArgbColor,
    public val emphasisBackground: ArgbColor,
    public val emphasisForeground: ArgbColor,
    public val bodyForeground: ArgbColor,
    public val confirmContainer: ArgbColor,
    public val confirmForeground: ArgbColor,
    public val cancelForeground: ArgbColor,
    public val eyebrowForeground: ArgbColor = ArgbColor(0xFF73777F.toInt()),
    public val mutedForeground: ArgbColor = ArgbColor(0xFFC4C7C5.toInt()),
)
