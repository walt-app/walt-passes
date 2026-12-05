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
            "M21,16v-2l-8,-5V3.5C13,2.67 12.33,2 11.5,2S10,2.67 10,3.5V9l-8,5v2l8,-2.5V19l-2,1.5V22l3.5,-1 " +
                "3.5,1v-1.5L13,19v-5.5L21,16z",
        turned = 90f,
    )

private val TRAIN =
    glyph(
        name = "train",
        path =
            "M12,2c-4,0 -8,0.5 -8,4v9.5C4,17.43 5.57,19 7.5,19L6,20.5v0.5h2.23l2,-2H14l2,2h2v-0.5L16.5,19" +
                "c1.93,0 3.5,-1.57 3.5,-3.5V6c0,-3.5 -3.58,-4 -8,-4zM7.5,17C6.67,17 6,16.33 6,15.5S6.67,14 7.5,14 " +
                "9,14.67 9,15.5 8.33,17 7.5,17zM11,10H6V6h5v4zM13,10V6h5v4h-5zM16.5,17c-0.83,0 -1.5,-0.67 " +
                "-1.5,-1.5s0.67,-1.5 1.5,-1.5 1.5,0.67 1.5,1.5 -0.67,1.5 -1.5,1.5z",
    )

private val BUS =
    glyph(
        name = "bus",
        path =
            "M4,16c0,0.88 0.39,1.67 1,2.22V20c0,0.55 0.45,1 1,1h1c0.55,0 1,-0.45 1,-1v-1h8v1c0,0.55 0.45,1 1,1h1" +
                "c0.55,0 1,-0.45 1,-1v-1.78c0.61,-0.55 1,-1.34 1,-2.22V6c0,-3.5 -3.58,-4 -8,-4s-8,0.5 -8,4v10z" +
                "M7.5,17C6.67,17 6,16.33 6,15.5S6.67,14 7.5,14 9,14.67 9,15.5 8.33,17 7.5,17zM16.5,17" +
                "c-0.83,0 -1.5,-0.67 -1.5,-1.5s0.67,-1.5 1.5,-1.5 1.5,0.67 1.5,1.5 -0.67,1.5 -1.5,1.5zM18,11H6V6h12v5z",
    )

private val BOAT =
    glyph(
        name = "boat",
        path =
            "M20,21c-1.39,0 -2.78,-0.47 -4,-1.32 -2.44,1.71 -5.56,1.71 -8,0C6.78,20.53 5.39,21 4,21H2v2h2" +
                "c1.38,0 2.74,-0.35 4,-0.99 2.52,1.29 5.48,1.29 8,0 1.26,0.65 2.62,0.99 4,0.99h2v-2h-2z" +
                "M3.95,19H4c1.6,0 3.02,-0.88 4,-2 0.98,1.12 2.4,2 4,2s3.02,-0.88 4,-2c0.98,1.12 2.4,2 4,2h0.05" +
                "l1.89,-6.68c0.08,-0.26 0.06,-0.54 -0.06,-0.78s-0.34,-0.42 -0.6,-0.5L20,10.62V6c0,-1.1 -0.9,-2 -2,-2" +
                "h-3V1H9v3H6c-1.1,0 -2,0.9 -2,2v4.62l-1.29,0.42c-0.26,0.08 -0.48,0.26 -0.6,0.5s-0.15,0.52 -0.06,0.78" +
                "L3.95,19zM6,6h12v3.97L12,8 6,9.97V6z",
    )

private val ARROW = glyph(name = "arrow", path = "M12,4l-1.41,1.41L16.17,11H4v2h12.17l-5.58,5.59L12,20l8,-8z")
