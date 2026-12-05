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
import java.time.OffsetDateTime

/** The kernel's words for an expired or voided pass, on Robolectric's ICU; a device's date may differ in spacing. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ExpiredWordsTest {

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
        assertThat(expiredWords(ExpiredOverlayState.Voided, PassLocale("en-GB"), "UTC"))
            .isEqualTo(ExpiredWords("Voided", date = null))
        assertThat(label(ExpiredOverlayState.Voided, "en-GB")).isEqualTo("Voided")
    }

    @Test
    fun theWordAndTheDateAreHeldApartForTheFaceAndJoinedForThePill() {
        val words = expiredWords(EXPIRED, PassLocale("en-GB"), "UTC")

        assertThat(words).isEqualTo(ExpiredWords("Expired", "20 Dec 2026"))
        assertThat(words?.onOneLine).isEqualTo("Expired 20 Dec 2026")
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
            val words = expiredWords(ExpiredOverlayState.Expired(PassInstant(instant)), PassLocale(tag), zone)

            assertWithMessage("$instant $tag $zone").that(words?.word).isEqualTo("Expired")
            assertWithMessage("$instant $tag $zone").that(words?.date.orEmpty().length)
                .isAtMost(MAX_EXPIRED_DATE_CHARS)
        }
    }

    /** A year before year 1 prints with no era, so "-2030" would read as a date nineteen years on. */
    @Test
    fun anExpiryBeforeNineteenSeventyIsStatedWithNoDate() {
        val beforeYearOne = OffsetDateTime.parse("-2030-06-15T00:00:00Z").toInstant().toEpochMilli()

        for (instant in listOf(Long.MIN_VALUE, beforeYearOne, -1L)) {
            val words = expiredWords(ExpiredOverlayState.Expired(PassInstant(instant)), PassLocale("en-GB"), "UTC")

            assertWithMessage("$instant").that(words).isEqualTo(ExpiredWords("Expired", date = null))
        }
        assertThat(expiredWords(ExpiredOverlayState.Expired(PassInstant(0L)), PassLocale("en-GB"), "UTC"))
            .isEqualTo(ExpiredWords("Expired", "1 Jan 1970"))
    }

    /** No medium date is this long, so the bound is tested on a date written here. */
    @Test
    fun aDateOverTheBoundIsLeftOutAndOneAtItIsKept() {
        val atTheBound = "9".repeat(MAX_EXPIRED_DATE_CHARS)

        assertThat(expiredOn(atTheBound)).isEqualTo(ExpiredWords("Expired", atTheBound))
        assertThat(expiredOn(atTheBound + "9")).isEqualTo(ExpiredWords("Expired", date = null))
        assertThat(expiredOn(null)).isEqualTo(ExpiredWords("Expired", date = null))
    }

    private fun label(state: ExpiredOverlayState, tag: String, zone: String = "UTC"): String? =
        expiredWords(state, PassLocale(tag), zone)?.onOneLine

    private companion object {
        // 2026-12-20T23:30:00Z
        val EXPIRED = ExpiredOverlayState.Expired(PassInstant(1_797_809_400_000L))
    }
}
