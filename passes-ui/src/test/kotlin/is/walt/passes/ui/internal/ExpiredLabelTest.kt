package `is`.walt.passes.ui.internal

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.ui.ExpiredOverlayState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The kernel's words for an expired or voided pass, on Robolectric's ICU; a device's date may differ in spacing. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ExpiredLabelTest {

    @Test
    fun anExpiredPassReadsExpiredWithTheDateInTheLocale() {
        assertThat(label(EXPIRED, "en-GB")).isEqualTo("Expired 20 Dec 2026")
        assertThat(label(EXPIRED, "en-US")).isEqualTo("Expired Dec 20, 2026")
        assertThat(label(EXPIRED, "de-DE")).isEqualTo("Expired 20.12.2026")
        // A tag as an .lproj names it, with an underscore.
        assertThat(label(EXPIRED, "en_GB")).isEqualTo("Expired 20 Dec 2026")
    }

    @Test
    fun theDateIsTheDayInTheZoneGiven() {
        // 23:30 UTC on the 20th is already the 21st in Berlin and still the 20th in New York.
        assertThat(label(EXPIRED, "en-GB", zone = "Europe/Berlin")).isEqualTo("Expired 21 Dec 2026")
        assertThat(label(EXPIRED, "en-GB", zone = "America/New_York")).isEqualTo("Expired 20 Dec 2026")
        assertThat(label(EXPIRED, "en-GB", zone = "No/Such_Zone")).isEqualTo("Expired 20 Dec 2026")
    }

    @Test
    fun aVoidedPassReadsVoidedWithNoDate() {
        assertThat(label(ExpiredOverlayState.Voided, "en-GB")).isEqualTo("Voided")
    }

    @Test
    fun aCurrentPassHasNoLabel() {
        assertThat(label(ExpiredOverlayState.None, "en-GB")).isNull()
    }

    /** `PassImportConfirm` draws the label for a file not yet accepted, so no instant or tag may throw. */
    @Test
    fun noInstantLocaleOrZoneThrowsOrMakesTheLabelLong() {
        val instants = listOf(Long.MIN_VALUE, Long.MIN_VALUE + 1, -1L, 0L, 1L, Long.MAX_VALUE - 1, Long.MAX_VALUE)
        val tags = listOf("en", "", "x", "zz-ZZ", "ar-SA", "th-TH-u-ca-buddhist", "ja-JP-u-ca-japanese", "-", "\u0000")
        val zones = listOf("UTC", "", "No/Such_Zone", "GMT+99:99")
        for (instant in instants) for (tag in tags) for (zone in zones) {
            val text = expiredLabel(ExpiredOverlayState.Expired(PassInstant(instant)), PassLocale(tag), zone)

            assertWithMessage("$instant $tag $zone").that(text).startsWith("Expired")
            assertWithMessage("$instant $tag $zone").that(text!!.length).isAtMost(MAX_LABEL_CHARS)
        }
    }

    private fun label(state: ExpiredOverlayState, tag: String, zone: String = "UTC"): String? =
        expiredLabel(state, PassLocale(tag), zone)

    private companion object {
        // 2026-12-20T23:30:00Z
        val EXPIRED = ExpiredOverlayState.Expired(PassInstant(1_797_809_400_000L))

        // "Expired", a space and the longest date the label keeps.
        const val MAX_LABEL_CHARS = 8 + 32
    }
}
