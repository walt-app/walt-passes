package `is`.walt.passes.ui.internal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageKind
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.pickImage
import `is`.walt.passes.ui.ImageRenderBounds
import `is`.walt.passes.ui.rememberPassImage

/**
 * The image of [kind] this pass's face draws, or null when it has none or its style draws none: the one table of
 * the roles each style draws. A strip rules out an event ticket's background and thumbnail, drawn or refused.
 */
internal fun Pass.faceImage(kind: ImageKind, locale: PassLocale, density: Float): ImageBytes? {
    val insteadOfAStrip = type == PassType.EventTicket && pickImage(ImageKind.Strip, locale, density) == null
    val drawn =
        when (kind) {
            ImageKind.Logo, ImageKind.Icon -> true
            ImageKind.Footer -> type == PassType.BoardingPass
            ImageKind.Strip -> type == PassType.EventTicket || type == PassType.StoreCard || type == PassType.Coupon
            ImageKind.Thumbnail -> type == PassType.Generic || insteadOfAStrip
            ImageKind.Background -> insteadOfAStrip
        }
    return if (drawn) pickImage(kind, locale, density)?.bytes else null
}

/**
 * [strip] from edge to edge of the card, cropped to a slot as high as PassKit's strip box for the style, with the
 * first primary field in display type over its foot. A value too long for the slot makes it taller.
 */
@Composable
internal fun StripPrimary(strip: ImageBytes, first: PassField?, style: PassType, face: PassFaceContext) {
    val density = LocalDensity.current
    val height = if (style == PassType.EventTicket) EVENT_STRIP_HEIGHT else STRIP_HEIGHT
    val bounds = remember(height, density) { faceImageBounds(STRIP_WIDTH, height, density) }
    val image = rememberPassImage(strip, bounds, face.imageCache, face.telemetry)
    Box(Modifier.toTheCardsEdges().heightIn(min = height)) {
        PassFaceImage(
            image = image,
            modifier = Modifier.matchParentSize().testTag(PassFaceTags.STRIP),
            contentScale = ContentScale.Crop,
        )
        if (first != null) {
            val type = primaryValueType(MaterialTheme.typography.displaySmall)
            PassFieldCell(
                field = first,
                colors = face.colors,
                valueStyle = type.style,
                align = first.alignOr(TextAlign.Start),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = CARD_PADDING, vertical = STRIP_TEXT_INSET),
                valueAutoSize = type.autoSize,
            )
        }
    }
}

/**
 * An event ticket's background when it has no strip, behind everything else on the face and filling it. Decoded far
 * under the face's size and drawn scaled up with filtering, which is the blur; no other style decodes one.
 */
@Composable
internal fun PassFaceBackground(pass: Pass, face: PassFaceContext, modifier: Modifier = Modifier) {
    val bytes = pass.faceImage(ImageKind.Background, face.locale, LocalDensity.current.density) ?: return
    val image = rememberPassImage(bytes, BACKGROUND_DECODE_BOUNDS, face.imageCache, face.telemetry)
    PassFaceImage(image, modifier.testTag(PassFaceTags.BACKGROUND), contentScale = ContentScale.Crop)
}

/** Widens a row of the face's inset column to the card's own edges, [CARD_PADDING] past the column on each side. */
private fun Modifier.toTheCardsEdges(): Modifier =
    layout { measurable, constraints ->
        // A row of unbounded width has no edge to reach.
        val inset = if (constraints.hasBoundedWidth) CARD_PADDING.roundToPx() else 0
        val width = constraints.maxWidth + 2 * inset
        val wide = if (inset > 0) constraints.copy(minWidth = width, maxWidth = width) else constraints
        val placeable = measurable.measure(wide)
        layout(placeable.width - 2 * inset, placeable.height) { placeable.place(-inset, 0) }
    }

// PassKit's strip box is 375 points wide: 98 high on an event ticket, 144 on a store card and a coupon.
internal val STRIP_WIDTH = 375.dp
internal val STRIP_HEIGHT = 144.dp
internal val EVENT_STRIP_HEIGHT = 98.dp

// Above and below a primary field over a strip: more than the cut around its text, so the cut stays in the strip.
internal val STRIP_TEXT_INSET: Dp = 10.dp

/**
 * A tenth of PassKit's background box of 180 x 220 points, in pixels at any density: drawn across a face, a
 * decode this small is the blur, and as soft on every screen.
 */
internal val BACKGROUND_DECODE_BOUNDS = ImageRenderBounds(maxWidthPx = 18, maxHeightPx = 22)
