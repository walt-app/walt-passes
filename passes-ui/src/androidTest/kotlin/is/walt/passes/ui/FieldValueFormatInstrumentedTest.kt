package `is`.walt.passes.ui

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.DateStyle
import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.NumberStyle
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassLocale
import org.junit.Test
import org.junit.runner.RunWith
import java.time.OffsetDateTime

/** Every formatting key applies on this device's ICU, where a failure would fall back to raw text silently. */
@RunWith(AndroidJUnit4::class)
class FieldValueFormatInstrumentedTest {

    @Test
    fun everyKeyChangesTheTextOnThisDevice() {
        for ((name, field) in CASES) {
            val text = format(field)
            assertWithMessage(name).that(text).isNotEqualTo(field.value)
            assertWithMessage(name).that(text.isNotBlank()).isTrue()
        }
    }

    @Test
    fun aRelativeDateNamesTheDayAndADistantOneDoesNot() {
        val relative = FieldValueStyle(dateStyle = DateStyle.Medium, isRelative = true)
        val absolute = relative.copy(isRelative = false)
        val today = PassField("k", null, "2026-12-04T13:00:00Z", valueStyle = relative)
        val distant = today.copy(value = "2026-12-20T13:00:00Z")
        assertThat(format(today)).isNotEqualTo(format(today.copy(valueStyle = absolute)))
        assertThat(format(distant)).isEqualTo(format(distant.copy(valueStyle = absolute)))
    }

    @Test
    fun ignoringTimeZonesShowsTheValuesOwnWallTime() {
        val style = FieldValueStyle(timeStyle = DateStyle.Short)
        val inNewYork = PassField("k", null, DATE, valueStyle = style)
        assertThat(format(inNewYork.copy(valueStyle = style.copy(ignoresTimeZone = true))))
            .isNotEqualTo(format(inNewYork))
    }

    @Test
    fun spellOutWritesNoDigits() {
        val text = format(PassField("k", null, "42", valueStyle = FieldValueStyle(numberStyle = NumberStyle.SpellOut)))
        assertThat(text.none { it.isDigit() }).isTrue()
    }

    /** Logged for the ADR's cost figures; not asserted, as emulator speed varies. */
    @Test
    fun logsWhatACallCosts() {
        for ((name, field) in CASES) {
            repeat(WARM_UP) { format(field) }
            logCost(name) { format(field) }
        }
        // Each new currency code builds a format; the parser lets a pass name four.
        val codes = ('A'..'Z').flatMap { a -> ('A'..'Z').map { b -> "Q$a$b" } }.take(TIMED)
        logCost("currencyCode, a new code each call") { i ->
            format(PassField("k", null, "1234.5", valueStyle = FieldValueStyle(currencyCode = codes[i])))
        }
    }

    private fun logCost(name: String, call: (Int) -> Unit) {
        val start = System.nanoTime()
        repeat(TIMED) { call(it) }
        Log.i(TAG, "$name: ${(System.nanoTime() - start) / TIMED / NANOS_PER_MICRO} us per call")
    }

    private fun format(field: PassField): String =
        formatFieldValue(field, LocalizedStrings.Empty, PassLocale("de-DE"), "Europe/Berlin", NOW)

    private companion object {
        const val TAG = "FieldValueFormat"
        const val WARM_UP = 20
        const val TIMED = 200
        const val NANOS_PER_MICRO = 1_000
        val NOW: Long = OffsetDateTime.parse("2026-12-04T12:00:00Z").toInstant().toEpochMilli()
        const val DATE = "2026-12-04T19:30:00-05:00"

        val CASES: Map<String, PassField> = mapOf(
            "dateStyle" to field(DATE, FieldValueStyle(dateStyle = DateStyle.Full)),
            "timeStyle" to field(DATE, FieldValueStyle(timeStyle = DateStyle.Short)),
            "isRelative" to field(
                "2026-12-05T10:00:00Z",
                FieldValueStyle(dateStyle = DateStyle.Medium, timeStyle = DateStyle.Short, isRelative = true),
            ),
            "ignoresTimeZone" to field(DATE, FieldValueStyle(timeStyle = DateStyle.Long, ignoresTimeZone = true)),
            "decimal" to field("1234567.891", FieldValueStyle(numberStyle = NumberStyle.Decimal)),
            "percent" to field("0.25", FieldValueStyle(numberStyle = NumberStyle.Percent)),
            "scientific" to field("1234.5", FieldValueStyle(numberStyle = NumberStyle.Scientific)),
            "spellOut" to field("1234567.891", FieldValueStyle(numberStyle = NumberStyle.SpellOut)),
            "currencyCode" to field("1234.5", FieldValueStyle(currencyCode = "EUR")),
        )

        fun field(value: String, style: FieldValueStyle) = PassField("k", null, value, valueStyle = style)
    }
}
