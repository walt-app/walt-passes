package `is`.walt.passes.ui.internal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import `is`.walt.passes.core.TransitType

/**
 * The pictogram a boarding pass's route line shows for its `transitType`, facing the destination. Compiled in, so no
 * host resource can replace one. The paths are Material Icons' (Apache-2.0).
 */
internal fun transitGlyph(type: TransitType): ImageVector =
    when (type) {
        TransitType.Air -> AIR
        TransitType.Boat -> BOAT
        TransitType.Bus -> BUS
        TransitType.Train -> TRAIN
        TransitType.Generic -> ARROW
    }

private fun glyph(name: String, path: String, turned: Float = 0f): ImageVector =
    ImageVector.Builder(name, GLYPH_BOX.dp, GLYPH_BOX.dp, GLYPH_BOX, GLYPH_BOX)
        .addGroup(rotate = turned, pivotX = GLYPH_BOX / 2, pivotY = GLYPH_BOX / 2)
        .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.Black))
        .clearGroup()
        .build()

private const val GLYPH_BOX = 24f

// Drawn nose up; a quarter turn points it along the route.
private val AIR =
    glyph(
        name = "air",
        path =
            "M21 16v-2l-8-5V3.5c0-.83-.67-1.5-1.5-1.5S10 2.67 10 3.5V9l-8 5v2l8-2.5V19l-2 1.5V22l3.5-1 3.5 " +
                "1v-1.5L13 19v-5.5l8 2.5z",
        turned = 90f,
    )

private val TRAIN =
    glyph(
        name = "train",
        path =
            "M12 2c-4 0-8 .5-8 4v9.5C4 17.43 5.57 19 7.5 19L6 20.5v.5h2.23l2-2H14l2 2h2v-.5L16.5 19c1.93 0 " +
                "3.5-1.57 3.5-3.5V6c0-3.5-3.58-4-8-4zM7.5 17c-.83 0-1.5-.67-1.5-1.5S6.67 14 7.5 14s1.5.67 1.5 " +
                "1.5S8.33 17 7.5 17zm3.5-7H6V6h5v4zm2 0V6h5v4h-5zm3.5 7c-.83 0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 " +
                "1.5.67 1.5 1.5-.67 1.5-1.5 1.5z",
    )

private val BUS =
    glyph(
        name = "bus",
        path =
            "M4 16c0 .88.39 1.67 1 2.22V20c0 .55.45 1 1 1h1c.55 0 1-.45 1-1v-1h8v1c0 .55.45 1 1 1h1c.55 0 " +
                "1-.45 1-1v-1.78c.61-.55 1-1.34 1-2.22V6c0-3.5-3.58-4-8-4s-8 .5-8 4v10zm3.5 1c-.83 " +
                "0-1.5-.67-1.5-1.5S6.67 14 7.5 14s1.5.67 1.5 1.5S8.33 17 7.5 17zm9 0c-.83 " +
                "0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 1.5.67 1.5 1.5-.67 1.5-1.5 1.5zm1.5-6H6V6h12v5z",
    )

private val BOAT =
    glyph(
        name = "boat",
        path =
            "M20 21c-1.39 0-2.78-.47-4-1.32-2.44 1.71-5.56 1.71-8 0C6.78 20.53 5.39 21 4 21H2v2h2c1.38 0 " +
                "2.74-.35 4-.99 2.52 1.29 5.48 1.29 8 0 1.26.65 2.62.99 4 .99h2v-2h-2zM3.95 19H4c1.6 0 3.02-.88 " +
                "4-2 .98 1.12 2.4 2 4 2s3.02-.88 4-2c.98 1.12 2.4 2 4 " +
                "2h.05l1.89-6.68c.08-.26.06-.54-.06-.78s-.34-.42-.6-.5L20 10.62V6c0-1.1-.9-2-2-2h-3V1H9v3H6c-1.1 " +
                "0-2 .9-2 2v4.62l-1.29.42c-.26.08-.48.26-.6.5s-.15.52-.06.78L3.95 19zM6 6h12v3.97L12 8 6 9.97V6z",
    )

private val ARROW = glyph(name = "arrow", path = "M12 4l-1.41 1.41L16.17 11H4v2h12.17l-5.58 5.59L12 20l8-8z")
