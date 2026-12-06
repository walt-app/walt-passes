package `is`.walt.passes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.core.lookupOrSelf
import `is`.walt.passes.core.resolveLocalizedStrings
import `is`.walt.passes.ui.internal.CARD_PADDING
import `is`.walt.passes.ui.internal.CARD_RADIUS
import `is`.walt.passes.ui.internal.FACE_ROW_GAP
import `is`.walt.passes.ui.internal.FieldValueContext
import `is`.walt.passes.ui.internal.INK_MASK_SOURCE
import `is`.walt.passes.ui.internal.LocalFieldValueContext
import `is`.walt.passes.ui.internal.LocalLocalizedStrings
import `is`.walt.passes.ui.internal.MAX_FACE_HEIGHT_PX
import `is`.walt.passes.ui.internal.PassCodePanel
import `is`.walt.passes.ui.internal.PassFaceBackground
import `is`.walt.passes.ui.internal.PassFaceContext
import `is`.walt.passes.ui.internal.PassFaceHeader
import `is`.walt.passes.ui.internal.PassFaceTags
import `is`.walt.passes.ui.internal.PassFieldRows
import `is`.walt.passes.ui.internal.PassFooter
import `is`.walt.passes.ui.internal.PassPrimaryFields
import `is`.walt.passes.ui.internal.clipToOwnSlot
import `is`.walt.passes.ui.internal.expiredWords
import `is`.walt.passes.ui.internal.inOneInk
import `is`.walt.passes.ui.internal.noTallerThan
import `is`.walt.passes.ui.internal.passFaceColors
import `is`.walt.passes.ui.internal.toBand
import `is`.walt.passes.ui.internal.washedFaceColors
import `is`.walt.passes.ui.theme.LocalPassesSemantics
import `is`.walt.passes.ui.theme.toComposeColor
import java.util.TimeZone

/**
 * The front of [pass] in its issuer's colours, or in the host's wash once it is expired or voided, with the kernel's
 * name line, signature badge, code panel and expired label. ADR 0003 and `COMPOSABLE_SIGNATURES.md` hold the rules.
 */
@Suppress("LongParameterList")
@Composable
public fun PassFront(
    pass: Pass,
    signatureStatus: SignatureStatus,
    telemetry: UiTelemetryGuard,
    modifier: Modifier = Modifier,
    locale: PassLocale = PassLocale("en"),
    userLabel: String? = null,
    nowEpochMillis: Long = System.currentTimeMillis(),
    showSignatureBadge: Boolean = true,
    showExpiredOverlay: Boolean = true,
    imageCache: PassImageCache? = null,
) {
    val band = signatureStatus.toBand()
    val fieldValues = FieldValueContext(locale, TimeZone.getDefault().id, nowEpochMillis)
    // The state is computed here and nowhere else; the one switch draws an expired pass's face unwashed (D5).
    val state = if (showExpiredOverlay) ExpiredOverlayState.from(pass, nowEpochMillis) else ExpiredOverlayState.None
    val zone = fieldValues.timeZoneId
    val expired = remember(state, locale, zone) { expiredWords(state, locale, zone) }
    // Keyed on what each reads, never the pass: Pass.equals compares every image's bytes.
    val strings = remember(pass.locales, locale) { pass.resolveLocalizedStrings(locale) }
    LaunchedEffect(pass.type, pass.serialNumber, pass.organizationName, band) {
        telemetry.onPassRendered(pass.type, band)
    }

    val colors =
        if (expired != null) {
            washedFaceColors(LocalPassesSemantics.current.expiredBadge)
        } else {
            passFaceColors(pass.colors, MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurface)
        }
    val face = remember(colors, locale, imageCache, telemetry, expired) {
        PassFaceContext(colors, locale, imageCache, telemetry, expired)
    }

    CompositionLocalProvider(LocalLocalizedStrings provides strings, LocalFieldValueContext provides fieldValues) {
        // The surface clips to its shape, so nothing the face draws leaves it.
        Surface(
            modifier = modifier.fillMaxWidth(),
            color = colors.ground,
            contentColor = colors.ink,
            shape = RoundedCornerShape(CARD_RADIUS),
        ) {
            // Material tints a surface of the scheme's surface colour by its elevation; the wash ground takes none.
            Box(if (colors.washed) Modifier.background(colors.ground) else Modifier) {
                PassFaceBackground(pass, face, Modifier.matchParentSize())
                PassFace(pass, band, userLabel, showSignatureBadge, face)
            }
        }
    }
}

/**
 * Header, the signed name on a line of its own, the badge under it, the style's fields, a boarding pass's footer, then
 * the code or a foot.
 */
@Composable
private fun PassFace(
    pass: Pass,
    band: SignatureBand,
    userLabel: String?,
    showSignatureBadge: Boolean,
    face: PassFaceContext,
) {
    // Held twice: the face as a whole, and the rows' column inside its padding. A host that sizes by intrinsic height
    // asks for the rows' sum, and the padding around them cannot pass on one taller than Compose lays out.
    Column(Modifier.noTallerThan(MAX_FACE_HEIGHT_PX)) {
        Column(
            modifier = Modifier
                .padding(start = CARD_PADDING, end = CARD_PADDING, top = FACE_TOP_PADDING)
                .noTallerThan(MAX_FACE_HEIGHT_PX),
            verticalArrangement = Arrangement.spacedBy(FACE_ROW_GAP),
        ) {
            PassFaceHeader(pass, logoTextToDraw(pass, userLabel), face)
            PassNameLine(pass, userLabel, face)
            if (showSignatureBadge) {
                SignatureTrustBadge(band)
            }
            PassPrimaryFields(pass, face)
            PassFieldRows(pass.frontFields.secondary, face.colors)
            PassFieldRows(pass.frontFields.auxiliary, face.colors)
            PassFooter(pass, face)
        }
        val barcode = pass.barcode
        if (barcode != null) {
            PassCodePanel(
                barcode = barcode,
                modifier = Modifier
                    .padding(horizontal = CARD_PADDING)
                    .padding(top = CODE_TOP_GAP, bottom = CARD_PADDING),
            )
        } else {
            Spacer(Modifier.fillMaxWidth().height(CARD_PADDING).testTag(PassFaceTags.FOOT))
        }
    }
}

/**
 * The signed name's line, in the pass's label colour. On a washed face both of its lines are drawn through the wash
 * ink, whatever they hold: the block resolves its own strings, so no string is tested for a colour glyph here.
 */
@Composable
private fun PassNameLine(pass: Pass, userLabel: String?, face: PassFaceContext) {
    val slot = Modifier.fillMaxWidth().testTag(PassFaceTags.NAME)
    val washed = face.colors.washed
    PassIdentityBlock(
        pass = pass,
        userLabel = userLabel,
        modifier = (if (washed) slot.inOneInk(face.colors.ink) else slot).clipToOwnSlot(),
        locale = face.locale,
        primaryColor = if (washed) INK_MASK_SOURCE else face.colors.label,
        eyebrowColor = if (washed) INK_MASK_SOURCE else Color.Unspecified,
    )
}

/**
 * The pass's `logoText` after `pass.strings`, or null when the face draws none: it is blank, or it only repeats the
 * signed name the name line shows as its first line (ADR 0007 D5's comparison).
 */
@Composable
private fun logoTextToDraw(pass: Pass, userLabel: String?): String? {
    val strings = LocalLocalizedStrings.current
    return remember(pass.logoText, pass.organizationName, userLabel, strings) {
        val logoText = strings.lookupOrSelf(pass.logoText)?.takeIf { it.isNotBlank() }
        val signedNameLeads = resolvePassDisplayIdentity(pass.organizationName, userLabel, strings).eyebrow == null
        logoText?.takeUnless { signedNameLeads && isSameName(it, strings.lookupOrSelf(pass.organizationName)) }
    }
}

@Composable
private fun SignatureTrustBadge(band: SignatureBand) {
    val semantics = LocalPassesSemantics.current.signatureBadge
    val (background, foreground, copy) = when (band) {
        SignatureBand.Untrusted ->
            Triple(semantics.unsignedBackground, semantics.unsignedForeground, "Unsigned")
        SignatureBand.SelfSigned ->
            Triple(semantics.selfSignedBackground, semantics.selfSignedForeground, "Self-signed")
        SignatureBand.AppleVerified ->
            Triple(semantics.appleVerifiedBackground, semantics.appleVerifiedForeground, "Verified")
        SignatureBand.Incomplete ->
            Triple(
                semantics.certChainIncompleteBackground,
                semantics.certChainIncompleteForeground,
                "Signature unknown",
            )
    }
    Text(
        text = copy,
        style = MaterialTheme.typography.labelSmall,
        color = foreground.toComposeColor(),
        modifier = Modifier
            .testTag(PassFaceTags.BADGE)
            .clip(RoundedCornerShape(100.dp))
            .background(background.toComposeColor())
            .padding(PaddingValues(horizontal = 12.dp, vertical = 4.dp)),
    )
}

private val FACE_TOP_PADDING = 16.dp
private val CODE_TOP_GAP = 16.dp
