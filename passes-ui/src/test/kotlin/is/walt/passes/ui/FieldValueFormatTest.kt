package `is`.walt.passes.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.DateStyle
import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.NumberStyle
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.ui.internal.formatterBuildsOnThisThread
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.OffsetDateTime
import kotlin.random.Random

/** [formatFieldValue] per key, style and locale on Robolectric's ICU; a device's may differ in spacing or wording. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FieldValueFormatTest {

    @Test
    fun dateAndTimeStylesInEnglish() {
        val cases = mapOf(
            style(date = DateStyle.Short) to "12/5/26",
            style(date = DateStyle.Medium) to "Dec 5, 2026",
            style(date = DateStyle.Long) to "December 5, 2026",
            style(date = DateStyle.Full) to "Saturday, December 5, 2026",
            style(time = DateStyle.Short) to "1:30 AM",
            style(time = DateStyle.Full) to "1:30:00 AM Central European Standard Time",
            style(date = DateStyle.Medium, time = DateStyle.Short) to "Dec 5, 2026, 1:30 AM",
            style(date = DateStyle.Long, time = DateStyle.Short) to "December 5, 2026 at 1:30 AM",
        )
        for ((style, expected) in cases) {
            assertWithMessage("$style").that(format(EVENING_IN_NEW_YORK, style, "en-US")).isEqualTo(expected)
        }
    }

    @Test
    fun dateAndTimeStylesFollowTheLocale() {
        val mediumShort = style(date = DateStyle.Medium, time = DateStyle.Short)
        assertThat(format(EVENING_IN_NEW_YORK, mediumShort, "de-DE")).isEqualTo("05.12.2026, 01:30")
        assertThat(format(EVENING_IN_NEW_YORK, style(date = DateStyle.Full), "de-DE"))
            .isEqualTo("Samstag, 5. Dezember 2026")
        assertThat(format(EVENING_IN_NEW_YORK, style(date = DateStyle.Long), "ja-JP")).isEqualTo("2026年12月5日")
        // A tag as an .lproj names it, with an underscore.
        assertThat(format(EVENING_IN_NEW_YORK, mediumShort, "en_GB")).isEqualTo("5 Dec 2026, 01:30")
    }

    @Test
    fun aDateShowsInTheDeviceZoneUnlessTheFieldIgnoresTimeZones() {
        val mediumShort = style(date = DateStyle.Medium, time = DateStyle.Short)
        assertThat(format(EVENING_IN_NEW_YORK, mediumShort, "en-US")).isEqualTo("Dec 5, 2026, 1:30 AM")
        assertThat(format(EVENING_IN_NEW_YORK, mediumShort.copy(ignoresTimeZone = true), "en-US"))
            .isEqualTo("Dec 4, 2026, 7:30 PM")
        assertThat(format("2026-12-04T19:30+05:45", mediumShort.copy(ignoresTimeZone = true), "en-US"))
            .isEqualTo("Dec 4, 2026, 7:30 PM")
    }

    /** In the value's own offset the time is drawn as wall time, so a long or full time names no zone. */
    @Test
    fun aLongTimeNamesTheDeviceZoneButNotTheValuesOwn() {
        val longTime = style(date = DateStyle.Medium, time = DateStyle.Long)
        assertThat(format(EVENING_IN_NEW_YORK, longTime, "en-US")).isEqualTo("Dec 5, 2026, 1:30:00 AM GMT+1")
        assertThat(format(EVENING_IN_NEW_YORK, longTime.copy(ignoresTimeZone = true), "en-US"))
            .isEqualTo("Dec 4, 2026, 7:30:00 PM")
        val fullTime = longTime.copy(timeStyle = DateStyle.Full, ignoresTimeZone = true)
        assertThat(format(EVENING_IN_NEW_YORK, fullTime, "en-US")).isEqualTo("Dec 4, 2026, 7:30:00 PM")
    }

    @Test
    fun aZoneIdThePlatformDoesNotKnowShowsTheValuesOwnWallTime() {
        val mediumShort = style(date = DateStyle.Medium, time = DateStyle.Short)
        assertThat(format(EVENING_IN_NEW_YORK, mediumShort, "en-US", zone = "Not/AZone"))
            .isEqualTo("Dec 4, 2026, 7:30 PM")
    }

    /** A pass that gives every field its own offset makes the cache build nothing more. */
    @Test
    fun theValuesOwnOffsetIsNeverACacheKey() {
        val style = style(date = DateStyle.Short, time = DateStyle.Long, relative = true, ignoresTimeZone = true)
        format("2026-12-04T19:30+00:00", style, "en-US")
        val before = formatterBuildsOnThisThread()
        for (minutes in 1..OFFSETS) {
            val offset = "+%02d:%02d".format(minutes / 60, minutes % 60)
            format("2026-12-04T19:30$offset", style, "en-US")
        }
        assertThat(formatterBuildsOnThisThread()).isEqualTo(before)
    }

    /** Every style one locale can ask for, with a pass's four currency codes, fits in the cache. */
    @Test
    fun everyStyleOfOneLocaleStaysCached() {
        val values = listOf(EVENING_IN_NEW_YORK, "1234.5")
        val styles = DateStyle.entries.flatMap { date ->
            DateStyle.entries.flatMap { time ->
                listOf(false, true).flatMap { relative ->
                    listOf(false, true).map { style(date, time, relative, ignoresTimeZone = it) }
                }
            }
        } + NumberStyle.entries.map { FieldValueStyle(numberStyle = it) } +
            listOf("EUR", "USD", "NOK", "JPY").map { FieldValueStyle(currencyCode = it) }
        repeat(2) { round ->
            val before = formatterBuildsOnThisThread()
            for (style in styles) for (value in values) format(value, style, "de-DE")
            if (round == 1) assertThat(formatterBuildsOnThisThread()).isEqualTo(before)
        }
    }

    @Test
    fun aRelativeDateNamesTheDayWhenTheLocaleHasAWordForIt() {
        val relative = style(date = DateStyle.Medium, relative = true)
        val english = (2..7).map { day -> format("2026-12-0${day}T19:30:00+01:00", relative, "en-US") }
        assertThat(english)
            .containsExactly("Dec 2, 2026", "Yesterday", "Today", "Tomorrow", "Dec 6, 2026", "Dec 7, 2026")
            .inOrder()
        val german = (2..7).map { day -> format("2026-12-0${day}T19:30:00+01:00", relative, "de-DE") }
        assertThat(german)
            .containsExactly("Vorgestern", "Gestern", "Heute", "Morgen", "Übermorgen", "07.12.2026")
            .inOrder()
    }

    @Test
    fun aRelativeDateKeepsItsTime() {
        val relative = style(date = DateStyle.Medium, time = DateStyle.Short, relative = true)
        assertThat(format("2026-12-05T19:30:00+01:00", relative, "en-US")).isEqualTo("Tomorrow, 7:30 PM")
        assertThat(format("2026-12-04T19:30:00+01:00", relative, "fr-FR")).isEqualTo("Aujourd’hui, 19:30")
    }

    /** 04:30 on the 5th in UTC is the 4th in New York and the 5th in Oslo. */
    @Test
    fun aRelativeDayIsCountedInTheZoneTheDateShowsIn() {
        val relative = style(date = DateStyle.Medium, relative = true)
        val value = "2026-12-04T23:30-05:00"
        assertThat(format(value, relative, "en-US")).isEqualTo("Tomorrow")
        assertThat(format(value, relative.copy(ignoresTimeZone = true), "en-US")).isEqualTo("Today")
    }

    @Test
    fun aRelativeFlagWithoutADateStyleShowsTheTimeAlone() {
        assertThat(format("2026-12-04T19:30:00+01:00", style(time = DateStyle.Short, relative = true), "en-US"))
            .isEqualTo("7:30 PM")
    }

    @Test
    fun aRelativeDateCountsFromTheGivenNow() {
        val relative = style(date = DateStyle.Medium, relative = true)
        val dayLater = NOW + 24 * 60 * 60 * 1000L
        assertThat(format("2026-12-05T19:30:00+01:00", relative, "en-US", now = dayLater)).isEqualTo("Today")
    }

    @Test
    fun numberStylesInThreeLocales() {
        val value = "1234567.891"
        val cases = mapOf(
            NumberStyle.Decimal to listOf("1,234,567.891", "1.234.567,891", "1 234 567,891"),
            NumberStyle.Percent to listOf("123,456,789%", "123.456.789 %", "123 456 789 %"),
            NumberStyle.Scientific to listOf("1.234567891E6", "1,234567891E6", "1,234567891E6"),
        )
        for ((numberStyle, expected) in cases) {
            val actual = listOf("en-US", "de-DE", "fr-FR").map { locale ->
                format(value, FieldValueStyle(numberStyle = numberStyle), locale)
            }
            assertWithMessage("$numberStyle").that(actual).isEqualTo(expected)
        }
        assertThat(format("0.25", FieldValueStyle(numberStyle = NumberStyle.Percent), "en-US")).isEqualTo("25%")
    }

    @Test
    fun spellOutWritesTheNumberInWords() {
        val spellOut = FieldValueStyle(numberStyle = NumberStyle.SpellOut)
        assertThat(format("42", spellOut, "en-US")).isEqualTo("forty-two")
        assertThat(format("-3", spellOut, "en-US")).isEqualTo("minus three")
        assertThat(format("42", spellOut, "fr-FR")).isEqualTo("quarante-deux")
        // German marks its break points with soft hyphens.
        assertThat(format("42", spellOut, "de-DE").replace("\u00AD", "")).isEqualTo("zweiundvierzig")
    }

    @Test
    fun aCurrencyCodeFormatsTheAmountInThatCurrency() {
        val euro = FieldValueStyle(currencyCode = "EUR")
        assertThat(format("1234.5", euro, "en-US")).isEqualTo("€1,234.50")
        assertThat(format("1234.5", euro, "de-DE")).isEqualTo("1.234,50 €")
        assertThat(format("1234.5", FieldValueStyle(currencyCode = "JPY"), "en-US")).isEqualTo("¥1,234")
    }

    @Test
    fun aCurrencyCodeWinsOverANumberStyle() {
        val both = FieldValueStyle(numberStyle = NumberStyle.Percent, currencyCode = "NOK")
        assertThat(format("12.5", both, "en-US")).isEqualTo("NOK 12.50")
    }

    @Test
    fun dateKeysOnANumberFallThroughToTheNumberKeys() {
        val both = FieldValueStyle(dateStyle = DateStyle.Short, numberStyle = NumberStyle.Decimal)
        assertThat(format("1234", both, "en-US")).isEqualTo("1,234")
        assertThat(format("1234", style(date = DateStyle.Short), "en-US")).isEqualTo("1234")
    }

    @Test
    fun aDateThatDoesNotReadAsAnOffsetDateTimeStaysRaw() {
        val mediumShort = style(date = DateStyle.Medium, time = DateStyle.Short)
        val raw = listOf(
            "2026-12-04",
            "2026-12-04T19:30:00",
            "2026-02-30T10:00:00Z",
            "tomorrow",
            "+999999999-12-31T23:59:59Z",
            "-999999999-01-01T00:00:00Z",
            "2026-12-04T19:30:00+05:30" + " ".repeat(64),
        )
        for (value in raw) assertWithMessage(value).that(format(value, mediumShort, "en-US")).isEqualTo(value)
    }

    @Test
    fun bothDateStylesNoneLeaveTheValueRaw() {
        val none = FieldValueStyle(isRelative = true, ignoresTimeZone = true)
        assertThat(format(EVENING_IN_NEW_YORK, none, "en-US")).isEqualTo(EVENING_IN_NEW_YORK)
    }

    /** `1e999999999` is twelve characters that would print a billion digits; past the bound it stays as stated. */
    @Test
    fun aNumberPastTheBoundOrNotAJsonNumberStaysRaw() {
        val decimal = FieldValueStyle(numberStyle = NumberStyle.Decimal)
        val raw = listOf(
            "1e999999999", "1e2147483647", "1e-40", "1e34", "1" + "0".repeat(34),
            "007", " 42", "42 ", "+42", "NaN", "Infinity", "0x10", "1.", ".5", "1,5", "١٢",
        )
        for (value in raw) assertWithMessage(value).that(format(value, decimal, "en-US")).isEqualTo(value)
        assertThat(format("1e33", decimal, "en-US")).isEqualTo("1,000,000,000,000,000,000,000,000,000,000,000")
        assertThat(format("1E5", decimal, "en-US")).isEqualTo("100,000")
    }

    @Test
    fun aCurrencyCodeICUWouldRefuseLeavesTheValueRawAndBuildsNothing() {
        val before = formatterBuildsOnThisThread()
        assertThat(format("1", FieldValueStyle(currencyCode = "DOLLAR"), "en-US")).isEqualTo("1")
        assertThat(formatterBuildsOnThisThread()).isEqualTo(before)
    }

    @Test
    fun aValueNoKeyFormatsIsLookedUpAndAFormattedOneIsNot() {
        val strings = LocalizedStrings(mapOf("#SEAT#" to "Window", "42" to "forty-two looked up"))
        val seat = PassField("k", null, "#SEAT#", valueStyle = FieldValueStyle(numberStyle = NumberStyle.Decimal))
        val count = PassField("k", null, "42", valueStyle = FieldValueStyle(numberStyle = NumberStyle.Decimal))
        val plain = PassField("k", null, "42")
        assertThat(formatFieldValue(seat, strings, PassLocale("en-US"), ZONE, NOW)).isEqualTo("Window")
        assertThat(formatFieldValue(count, strings, PassLocale("en-US"), ZONE, NOW)).isEqualTo("42")
        assertThat(formatFieldValue(plain, strings, PassLocale("en-US"), ZONE, NOW)).isEqualTo("forty-two looked up")
    }

    @Test
    fun neverThrowsOnArbitraryValues() {
        val random = Random(SEED)
        val alphabet = "0123456789eE.-+:TZ "
        val styles = listOf(
            style(date = DateStyle.Full, time = DateStyle.Full, relative = true),
            style(date = DateStyle.Short, ignoresTimeZone = true),
            FieldValueStyle(numberStyle = NumberStyle.SpellOut),
            FieldValueStyle(numberStyle = NumberStyle.Scientific),
            FieldValueStyle(currencyCode = "EUR"),
        )
        repeat(FUZZ_ROUNDS) {
            val value = String(CharArray(random.nextInt(1, 40)) { alphabet[random.nextInt(alphabet.length)] })
            for (style in styles) {
                for (locale in listOf("en-US", "ar-EG", "x-bogus", "")) format(value, style, locale)
            }
        }
    }

    private fun format(
        value: String,
        style: FieldValueStyle,
        locale: String,
        zone: String = ZONE,
        now: Long = NOW,
    ): String =
        formatFieldValue(
            PassField("k", null, value, valueStyle = style),
            LocalizedStrings.Empty,
            PassLocale(locale),
            zone,
            now,
        )
            .replace('\u202F', ' ')
            .replace('\u00A0', ' ')

    private fun style(
        date: DateStyle = DateStyle.None,
        time: DateStyle = DateStyle.None,
        relative: Boolean = false,
        ignoresTimeZone: Boolean = false,
    ) = FieldValueStyle(dateStyle = date, timeStyle = time, isRelative = relative, ignoresTimeZone = ignoresTimeZone)

    private companion object {
        const val ZONE = "Europe/Oslo"
        const val EVENING_IN_NEW_YORK = "2026-12-04T19:30:00-05:00"
        val NOW: Long = OffsetDateTime.parse("2026-12-04T12:00:00Z").toInstant().toEpochMilli()
        const val SEED = 2_026_12_04
        const val FUZZ_ROUNDS = 300
        const val OFFSETS = 500
    }
}
