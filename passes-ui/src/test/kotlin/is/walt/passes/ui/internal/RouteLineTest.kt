package `is`.walt.passes.ui.internal

import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RouteLineTest {
    private val density = Density(1f)

    @Test
    fun aLineWithRoomDrawsARuleFromEachInsetToThePictogramsGap() {
        // Half of what the 20 dp pictogram leaves, less its 4 dp gap and the 12 dp inset.
        assertThat(density.routeRuleLength(129f)).isEqualTo(38.5f)
        assertThat(density.routeRuleLength(76f)).isEqualTo(12f)
    }

    @Test
    fun aLineWithRoomForLessThanAShortRuleDrawsThePictogramAlone() {
        assertThat(density.routeRuleLength(75f)).isEqualTo(0f)
        assertThat(density.routeRuleLength(44f)).isEqualTo(0f)
        assertThat(density.routeRuleLength(0f)).isEqualTo(0f)
    }
}
