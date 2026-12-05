package `is`.walt.passes.ui.internal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageKind
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PngHeader
import `is`.walt.passes.core.lookupOrSelf
import `is`.walt.passes.ui.PassImage
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.rememberPassImage

/**
 * The face's first row: the logo, icon or letter tile, then [logoText] when the face draws it, then up to three
 * header fields at the end. Every issuer text here has a line cap, so no pass can push the signed name down the face.
 */
@Composable
internal fun PassFaceHeader(pass: Pass, logoText: String?, face: PassFaceContext) {
    val expired = face.expired
    // A washed face's label has the first header field's slot, so that field is not drawn.
    val fields = pass.frontFields.header.take(MAX_HEADER_FIELDS).drop(if (expired != null) 1 else 0)
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PassLogo(pass, face)
        if (logoText != null) {
            IssuerText(
                text = logoText,
                style = displayFaceOr(MaterialTheme.typography.titleSmall, logoText),
                color = face.colors.ink,
                washed = face.colors.washed,
                modifier = Modifier.weight(1f).padding(start = LOGO_GAP),
                maxLines = LOGO_TEXT_LINES,
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (expired != null) {
            ExpiredLabel(expired, face.colors.ink, Modifier.padding(start = LOGO_GAP))
        }
        if (fields.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .padding(start = if (expired != null) FIELD_GAP else LOGO_GAP)
                    .widthAtMost(if (logoText != null) HEADER_FIELDS_SHARE else 1f),
                horizontalArrangement = Arrangement.spacedBy(FIELD_GAP),
            ) {
                fields.forEach { field ->
                    PassFieldCell(
                        field = field,
                        colors = face.colors,
                        valueStyle = MaterialTheme.typography.titleMedium,
                        align = field.alignOr(TextAlign.End),
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = HEADER_FIELD_LINES,
                    )
                }
            }
        }
    }
}

/**
 * The kernel's label on a washed face, laid out as the header field whose slot it has: the word over the date, read
 * as one item. The row measures it ahead of the issuer text beside it, and it wraps where it must: it is never cut.
 */
@Composable
private fun ExpiredLabel(words: ExpiredWords, ink: Color, modifier: Modifier = Modifier) {
    // The host's type, but no paint of the host's: not a style's own, nor a selection's highlight.
    val small = MaterialTheme.typography.labelSmall.plainIn(ink)
    val large = MaterialTheme.typography.titleMedium.plainIn(ink)
    DisableSelection {
        Column(
            modifier = modifier.semantics(mergeDescendants = true) { testTag = PassFaceTags.EXPIRED_LABEL },
            horizontalAlignment = Alignment.End,
        ) {
            if (words.date != null) Text(words.word, style = small, textAlign = TextAlign.End)
            Text(words.date ?: words.word, style = large, textAlign = TextAlign.End)
        }
    }
}

/** The pass's logo; without one, or when it is refused, its icon; without either, the letter tile. */
@Composable
private fun PassLogo(pass: Pass, face: PassFaceContext) {
    val density = LocalDensity.current
    val bounds = remember(density) { faceImageBounds(LOGO_MAX_WIDTH, LOGO_HEIGHT, density) }
    val logoBytes = pass.faceImage(ImageKind.Logo, face.locale, density.density)
    val logo = logoBytes?.let { rememberPassImage(it, bounds, face.imageCache, face.telemetry) }
    // The icon is picked, and so decoded, only when it is drawn.
    val iconBytes =
        if (logoBytes == null || logo is PassImage.Refused) {
            pass.faceImage(ImageKind.Icon, face.locale, density.density)
        } else {
            null
        }
    val icon = iconBytes?.let { rememberPassImage(it, bounds, face.imageCache, face.telemetry) }

    val bytes = iconBytes ?: logoBytes
    val image = if (iconBytes != null) icon else logo
    if (bytes == null || image is PassImage.Refused) {
        LetterTile(pass, face.colors)
    } else {
        val width = remember(bytes) { logoSlotWidth(bytes) }
        PassFaceImage(
            image = image,
            washed = face.colors.washed,
            modifier = Modifier.size(width, LOGO_HEIGHT).testTag(PassFaceTags.LOGO),
            alignment = Alignment.CenterStart,
        )
    }
}

/** The slot's width for an image, from its header alone, so the row does not move when the decode ends. */
internal fun logoSlotWidth(bytes: ImageBytes): Dp {
    val header = PngHeader.read(bytes.bytes) ?: return LOGO_HEIGHT
    return (LOGO_HEIGHT * (header.width.toFloat() / header.height.toFloat())).coerceIn(LOGO_MIN_WIDTH, LOGO_MAX_WIDTH)
}

/** The signed name's first letter in the face's ink on its ground; the name line below says the name in full. */
@Composable
private fun LetterTile(pass: Pass, colors: PassFaceColors) {
    val name = LocalLocalizedStrings.current.lookupOrSelf(pass.organizationName)
    val letter = remember(name) { tileLetter(name) }
    Box(
        modifier = Modifier
            .size(LOGO_HEIGHT)
            .clip(RoundedCornerShape(TILE_RADIUS))
            .background(colors.tileGround)
            .clearAndSetSemantics { testTag = PassFaceTags.LETTER_TILE },
        contentAlignment = Alignment.Center,
    ) {
        // Sized in dp: the tile does not grow with the font scale, so its letter must not either.
        val size = with(LocalDensity.current) { TILE_LETTER_SIZE.toSp() }
        Text(
            text = isolated(letter),
            color = colors.ink,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = size, lineHeight = TextUnit.Unspecified),
            maxLines = 1,
        )
    }
}

/** Offers the content at most [fraction] of the width on offer; it still takes only what it needs. */
private fun Modifier.widthAtMost(fraction: Float): Modifier =
    layout { measurable, constraints ->
        val cap = if (constraints.hasBoundedWidth) (constraints.maxWidth * fraction).toInt() else constraints.maxWidth
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = cap))
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }

internal val LOGO_HEIGHT = 34.dp

// PassKit's logo box is 160 x 50 points; this is that shape at the slot's height.
internal val LOGO_MAX_WIDTH = 109.dp
private val LOGO_MIN_WIDTH = 17.dp
private val LOGO_GAP = 10.dp
private val TILE_RADIUS = 8.dp
private val TILE_LETTER_SIZE = 16.dp
private const val LOGO_TEXT_LINES = 2
private const val HEADER_FIELD_LINES = 1

// Of the row after the logo, when a logo text shares it.
private const val HEADER_FIELDS_SHARE = 0.5f

// PassKit draws at most three header fields.
private const val MAX_HEADER_FIELDS = 3
