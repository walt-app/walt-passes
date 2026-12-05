package `is`.walt.passes.ui.internal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageKind
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.PngHeader
import `is`.walt.passes.core.TransitType
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.rememberPassImage

/**
 * The primary fields as the pass's style sets them: a boarding pass's route; else the first field in display type,
 * over the strip of a pass that has one or beside the thumbnail its style draws, and later ones stacked under it.
 */
@Composable
internal fun PassPrimaryFields(pass: Pass, face: PassFaceContext) {
    val fields = pass.frontFields.primary
    if (pass.type == PassType.BoardingPass) {
        BoardingRoute(fields, pass.transitType ?: TransitType.Generic, face.colors)
        return
    }
    val density = LocalDensity.current.density
    val strip = pass.faceImage(ImageKind.Strip, face.locale, density)
    if (strip != null) {
        StripPrimary(strip, fields.firstOrNull(), pass.type, face)
    } else {
        val scale = MaterialTheme.typography
        val display = if (pass.type == PassType.Generic) scale.headlineLarge else scale.displaySmall
        DisplayPrimary(fields.firstOrNull(), display, pass.faceImage(ImageKind.Thumbnail, face.locale, density), face)
    }
    fields.drop(1).forEach { StackedPrimaryField(it, face.colors) }
}

@Composable
private fun StackedPrimaryField(field: PassField, colors: PassFaceColors) {
    val style = MaterialTheme.typography.headlineSmall
    PrimaryFieldCell(field, colors, PrimaryValueType(style, autoSize = null), Modifier.fillMaxWidth())
}

/** A primary field's cell at [type], its value in the host's display face when that draws all of it. */
@Composable
internal fun PrimaryFieldCell(
    field: PassField,
    colors: PassFaceColors,
    type: PrimaryValueType,
    modifier: Modifier = Modifier,
    align: TextAlign = field.alignOr(TextAlign.Start),
) {
    val value = fieldValueText(field)
    val style = displayFaceOr(type.style, value)
    PassFieldCell(field, colors, style, align, modifier, valueAutoSize = type.autoSize, value = value)
}

/**
 * Origin and destination, the first two primary fields, in display type of one size at the row's ends with the route
 * line between them. A lone field is drawn without the line; fields past the second are not drawn.
 */
@Composable
private fun BoardingRoute(fields: List<PassField>, transit: TransitType, colors: PassFaceColors) {
    val origin = fields.firstOrNull() ?: return
    val destination = fields.getOrNull(1)
    val type = primaryValueType(MaterialTheme.typography.displayLarge)
    if (destination == null) {
        PrimaryFieldCell(origin, colors, type, Modifier.fillMaxWidth(), TextAlign.Start)
        return
    }
    // Each end is judged for the display face on its own, so the two can differ in face.
    val originValue = fieldValueText(origin)
    val destinationValue = fieldValueText(destination)
    val originStyle = displayFaceOr(type.style, originValue)
    val destinationStyle = displayFaceOr(type.style, destinationValue)
    // Both values are sized from both texts, each as drawn and in its own style, so the two come out at one size.
    val texts =
        listOf(StyledText(isolated(originValue), originStyle), StyledText(isolated(destinationValue), destinationStyle))
    val measurer = rememberTextMeasurer(cacheSize = ROUTE_SIZES_CACHED)
    val oneSize =
        remember(type, texts, measurer) { type.autoSize?.let { LargestOnOneLineEach(it.sizes, texts, measurer) } }
    Layout(
        content = {
            // Keyed: a text node whose own text has not changed keeps the size it was laid out at.
            key(oneSize) {
                PassFieldCell(
                    field = origin,
                    colors = colors,
                    valueStyle = originStyle,
                    align = TextAlign.Start,
                    valueAutoSize = oneSize,
                    value = originValue,
                )
            }
            RouteLine(transit, colors.label)
            key(oneSize) {
                PassFieldCell(
                    field = destination,
                    colors = colors,
                    valueStyle = destinationStyle,
                    align = TextAlign.End,
                    valueAutoSize = oneSize,
                    value = destinationValue,
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
        measurePolicy = RouteMeasurePolicy,
    )
}

/**
 * Each end takes at most half of what the row leaves after the line's least width, and the line the rest. The two
 * values stand on the baseline of their last lines, and the line stands on it.
 */
private val RouteMeasurePolicy =
    MeasurePolicy { (originCell, lineBox, destinationCell), constraints ->
        val least = ROUTE_LINE_MIN_WIDTH.roundToPx()
        val half = ((constraints.maxWidth - least) / 2).coerceAtLeast(0)
        // The height on offer goes to each part, so a host that caps the face cuts this row as it cuts any other.
        val end =
            Constraints(
                maxWidth = if (constraints.hasBoundedWidth) half else Constraints.Infinity,
                maxHeight = constraints.maxHeight,
            )
        val origin = originCell.measure(end)
        val destination = destinationCell.measure(end)
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else origin.width + least + destination.width
        val between = (width - origin.width - destination.width).coerceAtLeast(0)
        val line = lineBox.measure(end.copy(minWidth = between, maxWidth = between))

        val baseline = maxOf(origin.lastBaseline(), destination.lastBaseline(), line.height)
        val originTop = baseline - origin.lastBaseline()
        val destinationTop = baseline - destination.lastBaseline()
        val height = maxOf(originTop + origin.height, destinationTop + destination.height)
        layout(width, constraints.constrainHeight(height)) {
            origin.placeRelative(0, originTop)
            line.placeRelative(origin.width, baseline - line.height)
            destination.placeRelative(width - destination.width, destinationTop)
        }
    }

private fun Placeable.lastBaseline(): Int = this[LastBaseline].takeUnless { it == AlignmentLine.Unspecified } ?: height

/**
 * A rule from each end towards the transit pictogram at its middle, in the pass's label colour: the kernel's drawing,
 * with nothing for TalkBack to read.
 */
@Composable
private fun RouteLine(transit: TransitType, color: Color) {
    val glyph = rememberVectorPainter(transitGlyph(transit))
    val tint = remember(color) { ColorFilter.tint(color) }
    val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    Spacer(
        Modifier
            .height(ROUTE_LINE_HEIGHT)
            .testTag(PassFaceTags.ROUTE_LINE)
            .drawBehind {
                val box = ROUTE_GLYPH_SIZE.toPx()
                val inset = ROUTE_LINE_INSET.toPx()
                val rule = Size(routeRuleLength(size.width), ROUTE_RULE.toPx())
                if (rule.width > 0f) {
                    val top = (size.height - rule.height) / 2
                    drawRect(color, Offset(inset, top), rule)
                    drawRect(color, Offset(size.width - inset - rule.width, top), rule)
                }
                // The pictogram faces the destination, which a right-to-left layout puts on the left.
                scale(scaleX = if (rightToLeft) -1f else 1f, scaleY = 1f) {
                    translate((size.width - box) / 2, (size.height - box) / 2) {
                        with(glyph) { draw(Size(box, box), colorFilter = tint) }
                    }
                }
            },
    )
}

/** How long each of the line's two rules is in a line [width] wide: zero where a rule would be a stub. */
internal fun Density.routeRuleLength(width: Float): Float {
    val room = (width - ROUTE_GLYPH_SIZE.toPx()) / 2 - ROUTE_GLYPH_GAP.toPx() - ROUTE_LINE_INSET.toPx()
    return if (room >= ROUTE_RULE_MIN_LENGTH.toPx()) room else 0f
}

/**
 * The [first] primary field in display type, [display] at its largest, with the [thumbnail] of a style that draws
 * one at the row's end, their feet level.
 */
@Composable
private fun DisplayPrimary(first: PassField?, display: TextStyle, thumbnail: ImageBytes?, face: PassFaceContext) {
    if (first == null && thumbnail == null) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(FIELD_GAP),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (first != null) {
            PrimaryFieldCell(first, face.colors, primaryValueType(display), Modifier.weight(1f))
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (thumbnail != null) PassThumbnail(thumbnail, face)
    }
}

@Composable
private fun PassThumbnail(bytes: ImageBytes, face: PassFaceContext) {
    val density = LocalDensity.current
    val bounds = remember(density) { faceImageBounds(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT, density) }
    val image = rememberPassImage(bytes, bounds, face.imageCache, face.telemetry)
    val slot = remember(bytes) { thumbnailSlotSize(bytes) }
    PassFaceImage(
        image = image,
        washed = face.colors.washed,
        modifier = Modifier.size(slot).clip(RoundedCornerShape(THUMBNAIL_RADIUS)).testTag(PassFaceTags.THUMBNAIL),
        contentScale = ContentScale.Crop,
    )
}

/**
 * The thumbnail's slot, from the image's header alone: its shape, held between 2:3 and 3:2 as PassKit holds it, as
 * large as the box takes. An image outside those shapes is cropped to the slot. Bytes with no header get the box.
 */
internal fun thumbnailSlotSize(bytes: ImageBytes): DpSize {
    val header = PngHeader.read(bytes.bytes) ?: return DpSize(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)
    val shape = (header.width.toFloat() / header.height.toFloat()).coerceIn(THUMBNAIL_NARROWEST, THUMBNAIL_WIDEST)
    val widthAtFullHeight = THUMBNAIL_HEIGHT * shape
    return if (widthAtFullHeight <= THUMBNAIL_WIDTH) {
        DpSize(widthAtFullHeight, THUMBNAIL_HEIGHT)
    } else {
        DpSize(THUMBNAIL_WIDTH, THUMBNAIL_WIDTH / shape)
    }
}

/**
 * A boarding pass's footer image, fitted in a strip as high as PassKit's footer box, under the fields. No other style
 * draws one, so none decodes one.
 */
@Composable
internal fun PassFooter(pass: Pass, face: PassFaceContext) {
    val density = LocalDensity.current
    val bytes = pass.faceImage(ImageKind.Footer, face.locale, density.density) ?: return
    val bounds = remember(density) { faceImageBounds(FOOTER_WIDTH, FOOTER_HEIGHT, density) }
    val image = rememberPassImage(bytes, bounds, face.imageCache, face.telemetry)
    val slot = Modifier.fillMaxWidth().height(FOOTER_HEIGHT).testTag(PassFaceTags.FOOTER)
    PassFaceImage(image, face.colors.washed, slot)
}

// Two texts at each of the six sizes a route's values can take.
private const val ROUTE_SIZES_CACHED = 12

// The least the line takes: the pictogram between its two insets.
internal val ROUTE_LINE_MIN_WIDTH = 44.dp
private val ROUTE_LINE_HEIGHT = 24.dp
private val ROUTE_LINE_INSET = 12.dp
private val ROUTE_GLYPH_SIZE = 20.dp
private val ROUTE_GLYPH_GAP = 4.dp
private val ROUTE_RULE = 2.dp
private val ROUTE_RULE_MIN_LENGTH = 12.dp

// PassKit's footer box is 286 x 15 points.
internal val FOOTER_WIDTH = 286.dp
internal val FOOTER_HEIGHT = 15.dp

// The largest slot, a portrait box where PassKit's is 90 x 90 points; other shapes get a smaller slot inside it.
internal val THUMBNAIL_WIDTH = 80.dp
internal val THUMBNAIL_HEIGHT = 100.dp
private val THUMBNAIL_RADIUS = 8.dp
private const val THUMBNAIL_NARROWEST = 2f / 3f
private const val THUMBNAIL_WIDEST = 3f / 2f
