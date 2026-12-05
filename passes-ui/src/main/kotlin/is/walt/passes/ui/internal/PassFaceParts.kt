package `is`.walt.passes.ui.internal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.TextAlignment
import `is`.walt.passes.core.lookupOrSelf
import `is`.walt.passes.ui.PassImageCache
import `is`.walt.passes.ui.UiTelemetryGuard
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.formatFieldValue

/** What every part of one pass face draws with; [expired] holds the kernel's label on a washed face, else null. */
internal data class PassFaceContext(
    val colors: PassFaceColors,
    val locale: PassLocale,
    val imageCache: PassImageCache?,
    val telemetry: UiTelemetryGuard,
    val expired: ExpiredWords?,
) {
    init {
        require(colors.washed == (expired != null)) { "A face is washed exactly when it carries the expired label." }
    }
}

/** Semantics tags on the parts of the face a test has no text to find by. */
internal object PassFaceTags {
    const val LOGO = "pass-face-logo"
    const val LETTER_TILE = "pass-face-letter-tile"
    const val NAME = "pass-face-name"
    const val BADGE = "pass-face-badge"
    const val EXPIRED_LABEL = "pass-face-expired-label"
    const val ROUTE_LINE = "pass-face-route-line"
    const val STRIP = "pass-face-strip"
    const val BACKGROUND = "pass-face-background"
    const val THUMBNAIL = "pass-face-thumbnail"
    const val FOOTER = "pass-face-footer"
    const val CODE_PANEL = "pass-face-code-panel"
    const val FOOT = "pass-face-foot"
}

/**
 * Issuer text on the face: inside bidi isolates, so it cannot reorder what is drawn beside it, and cut near its own
 * bounds, so marks stacked on a letter cannot be drawn over the slot above or below. [washed] is the face's.
 */
@Suppress("LongParameterList")
@Composable
internal fun IssuerText(
    text: String,
    style: TextStyle,
    color: Color,
    washed: Boolean,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    autoSize: TextAutoSize? = null,
) {
    // A colour glyph takes no text colour, so on a washed face a string that may hold one is drawn through the ink.
    val throughTheInk = washed && remember(text) { mayDrawInColour(text) }
    Text(
        text = isolated(text),
        style = style,
        color = if (throughTheInk) INK_MASK_SOURCE else color,
        modifier = (if (throughTheInk) modifier.inOneInk(color) else modifier).clipToOwnSlot(),
        autoSize = autoSize,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Cuts what is drawn a little past its own bounds: room for a tall letter, and less than the gap to the next slot
 * on that side, so that marks stacked on a letter never reach it.
 */
internal fun Modifier.clipToOwnSlot(above: Dp = SLOT_RISE, below: Dp = SLOT_RISE, beside: Dp = SLOT_SIDE): Modifier =
    drawWithContent {
        val reach = slotReach(size, above, below, beside)
        clipRect(reach.left, reach.top, reach.right, reach.bottom) { this@drawWithContent.drawContent() }
    }

/** How far past a slot of [size] its content is drawn: where [clipToOwnSlot] cuts, and what a layer over it holds. */
internal fun Density.slotReach(size: Size, above: Dp = SLOT_RISE, below: Dp = SLOT_RISE, beside: Dp = SLOT_SIDE): Rect {
    // Rounded as layout rounds a gap, so a cut that is a whole gap ends where the next box begins.
    val side = beside.roundToPx().toFloat()
    return Rect(-side, -above.roundToPx().toFloat(), size.width + side, size.height + below.roundToPx().toFloat())
}

/**
 * A field's label over [value], read by TalkBack as one item; [valueAutoSize], when given, picks the value's size.
 * A caller that passes [value] passes `fieldValueText(field)`: a primary field does, to judge and size what it draws.
 */
@Suppress("LongParameterList")
@Composable
internal fun PassFieldCell(
    field: PassField,
    colors: PassFaceColors,
    valueStyle: TextStyle,
    align: TextAlign,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    valueAutoSize: TextAutoSize? = null,
    value: String = fieldValueText(field),
) {
    val label = LocalLocalizedStrings.current.lookupOrSelf(field.label)
    Column(
        modifier = modifier.semantics(mergeDescendants = true) {},
        horizontalAlignment = align.toHorizontal(),
    ) {
        label?.takeIf { it.isNotBlank() }?.let {
            val style = MaterialTheme.typography.labelSmall
            IssuerText(it, style, colors.label, colors.washed, textAlign = align, maxLines = maxLines)
        }
        IssuerText(
            text = value,
            style = valueStyle,
            color = colors.ink,
            washed = colors.washed,
            textAlign = align,
            maxLines = maxLines,
            autoSize = valueAutoSize,
        )
    }
}

/** The field's value as `formatFieldValue` prints it for the face's locale, zone and clock. */
@Composable
internal fun fieldValueText(field: PassField): String {
    val strings = LocalLocalizedStrings.current
    val fieldValues = LocalFieldValueContext.current
    // Only a relative date reads the clock, so only it reformats when the host's now moves.
    val now = if (field.valueStyle.isRelative) fieldValues.nowEpochMillis else 0L
    return remember(field, strings, fieldValues.locale, fieldValues.timeZoneId, now) {
        formatFieldValue(field, strings, fieldValues.locale, fieldValues.timeZoneId, now)
    }
}

/** One kind's fields in rows of equal columns, four to a row, so a pass with hundreds still draws each one. */
@Composable
internal fun PassFieldRows(fields: List<PassField>, colors: PassFaceColors) {
    val rows = remember(fields) { fields.chunked(FIELDS_PER_ROW) }
    rows.forEach { row ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FIELD_GAP),
        ) {
            row.forEach { field ->
                PassFieldCell(
                    field = field,
                    colors = colors,
                    valueStyle = MaterialTheme.typography.bodyMedium,
                    align = field.alignOr(TextAlign.Start),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The field's stated alignment, left and right as the file says them, or [natural] when it states none. */
internal fun PassField.alignOr(natural: TextAlign): TextAlign =
    when (textAlignment) {
        TextAlignment.Natural -> natural
        TextAlignment.Left -> TextAlign.Left
        TextAlignment.Center -> TextAlign.Center
        TextAlignment.Right -> TextAlign.Right
    }

private fun TextAlign.toHorizontal(): Alignment.Horizontal =
    when (this) {
        TextAlign.Left -> AbsoluteAlignment.Left
        TextAlign.Right -> AbsoluteAlignment.Right
        TextAlign.Center -> Alignment.CenterHorizontally
        TextAlign.End -> Alignment.End
        else -> Alignment.Start
    }

internal val FIELD_GAP = 16.dp

/** Between the face's rows: header, name line, badge and each row of fields. */
internal val FACE_ROW_GAP = 12.dp

// Less than the row gap above and below, and than the 10 dp or more between columns.
private val SLOT_RISE = 8.dp
private val SLOT_SIDE = 4.dp
private const val FIELDS_PER_ROW = 4
