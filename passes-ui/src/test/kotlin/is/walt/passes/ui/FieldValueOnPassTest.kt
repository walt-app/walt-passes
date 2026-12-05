package `is`.walt.passes.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.ColorValue
import `is`.walt.passes.core.DateStyle
import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.ParseFailureKind
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassColors
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.theme.ArgbColor
import `is`.walt.passes.ui.theme.ExpiredBadgeStyle
import `is`.walt.passes.ui.theme.PassesSemantics
import `is`.walt.passes.ui.theme.PassesTheme
import `is`.walt.passes.ui.theme.SecuritySheetStyle
import `is`.walt.passes.ui.theme.SignatureBadgeColors
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.OffsetDateTime
import java.util.TimeZone

/** [PassFront] and [PassBack] draw the text [formatFieldValue] gives a host for a field, the face inside isolates. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FieldValueOnPassTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val departs = PassField(
        key = "departs",
        label = "Departs",
        value = "2026-12-05T19:30:00+01:00",
        valueStyle = FieldValueStyle(dateStyle = DateStyle.Medium, timeStyle = DateStyle.Short, isRelative = true),
    )
    private val fare = PassField(
        key = "fare",
        label = "Fare",
        value = "1234.5",
        valueStyle = FieldValueStyle(currencyCode = "EUR"),
    )

    @Test
    fun theFaceDrawsWhatAHostIsGivenForEachField() {
        val pass = pass(front = PassFields(primary = listOf(departs), secondary = listOf(fare)))
        composeRule.setContent {
            ThemedHost {
                PassFront(
                    pass = pass,
                    signatureStatus = SignatureStatus.Unsigned,
                    telemetry = QuietGuard,
                    locale = GERMAN,
                    nowEpochMillis = NOW,
                )
            }
        }
        for (field in listOf(departs, fare)) {
            val expected = hostText(field, NOW)
            assertThat(expected).isNotEqualTo(field.value)
            composeRule.onNodeWithText(isolated(expected)).assertExists()
        }
    }

    /** A relative date follows the host's now, which the face reads through a dynamic local. */
    @Test
    fun aRelativeDateOnTheFaceFollowsTheHostsNow() {
        var now by mutableStateOf(NOW)
        composeRule.setContent {
            ThemedHost {
                PassFront(
                    pass = pass(front = PassFields(primary = listOf(departs))),
                    signatureStatus = SignatureStatus.Unsigned,
                    telemetry = QuietGuard,
                    locale = GERMAN,
                    nowEpochMillis = now,
                )
            }
        }
        val before = hostText(departs, NOW)
        composeRule.onNodeWithText(isolated(before)).assertExists()
        now = NOW + DAY_MILLIS
        val after = hostText(departs, NOW + DAY_MILLIS)
        assertThat(after).isNotEqualTo(before)
        composeRule.onNodeWithText(isolated(after)).assertExists()
    }

    @Test
    fun theBackDrawsWhatAHostIsGivenForEachField() {
        val issued = departs.copy(key = "issued", valueStyle = FieldValueStyle(dateStyle = DateStyle.Long))
        composeRule.setContent {
            ThemedHost { PassBack(pass(back = listOf(issued, fare)), {}, {}, {}, QuietGuard, locale = GERMAN) }
        }
        for (field in listOf(issued, fare)) {
            composeRule.onNodeWithText(hostText(field, System.currentTimeMillis())).assertExists()
        }
    }

    /** Swedish writes a short date as `2026-12-05`, which the link scan reads as a phone number. */
    @Test
    fun aFormattedBackValueIsNeverALink() {
        val shortDate = PassField(
            key = "date",
            label = "Date",
            value = "2026-12-05T12:00:00+01:00",
            valueStyle = FieldValueStyle(dateStyle = DateStyle.Short),
        )
        fun scanned(field: PassField) = FieldLinkScanner.scanFieldValue(
            field,
            LocalizedStrings.Empty,
            PassLocale("sv-SE"),
            "Europe/Stockholm",
            NOW,
            SOURCE,
        )
        val formatted = scanned(shortDate)
        assertThat(formatted.text).isEqualTo("2026-12-05")
        assertThat(formatted.links).isEmpty()
        // The same text as the issuer's own string is linked, so the check above is not vacuous.
        val unstyled = scanned(PassField("raw", "Raw", "2026-12-05"))
        assertThat(unstyled.links.map { it.intent }).containsExactly(PhoneIntent("2026-12-05", SOURCE))
    }

    @Test
    fun aScannedValueIsTheTextFormatFieldValueGives() {
        val strings = LocalizedStrings(mapOf("#KEY#" to "Schlüssel"))
        for (field in listOf(departs, fare, PassField("plain", null, "#KEY#"))) {
            assertThat(FieldLinkScanner.scanFieldValue(field, strings, GERMAN, "Europe/Berlin", NOW, SOURCE).text)
                .isEqualTo(formatFieldValue(field, strings, GERMAN, "Europe/Berlin", NOW))
        }
    }

    private fun hostText(field: PassField, now: Long): String =
        formatFieldValue(field, LocalizedStrings.Empty, GERMAN, TimeZone.getDefault().id, now)

    @Composable
    private fun ThemedHost(content: @Composable () -> Unit) {
        MaterialTheme { PassesTheme(semantics = semantics, content = content) }
    }

    private fun pass(front: PassFields = PassFields(), back: List<PassField> = emptyList()): Pass = Pass(
        type = PassType.Generic,
        serialNumber = "0",
        description = "fixture",
        organizationName = "Acme",
        expirationDate = null,
        voided = false,
        colors = PassColors(foreground = ColorValue(0x000000), background = ColorValue(0xFFFFFF), label = null),
        frontFields = front,
        backFields = back,
        barcode = null,
        images = emptyMap(),
        locales = emptyMap(),
        logoText = null,
        transitType = null,
        localizedImages = emptyMap(),
    )

    private val semantics = PassesSemantics(
        signatureBadge = SignatureBadgeColors(
            unsignedBackground = ArgbColor(0xFFFFE0E0.toInt()),
            unsignedForeground = ArgbColor(0xFF101010.toInt()),
            selfSignedBackground = ArgbColor(0xFFFFF0E0.toInt()),
            selfSignedForeground = ArgbColor(0xFF101010.toInt()),
            appleVerifiedBackground = ArgbColor(0xFFE0FFE0.toInt()),
            appleVerifiedForeground = ArgbColor(0xFF101010.toInt()),
            certChainIncompleteBackground = ArgbColor(0xFFFFFFE0.toInt()),
            certChainIncompleteForeground = ArgbColor(0xFF101010.toInt()),
        ),
        expiredBadge = ExpiredBadgeStyle(
            pillBackground = ArgbColor(0xFF202020.toInt()),
            pillForeground = ArgbColor(0xFFFFFFFF.toInt()),
            scrimAlpha = 96,
            washGround = ArgbColor(0xFFFFFFFF.toInt()),
            washInk = ArgbColor(0xFF000000.toInt()),
        ),
        securitySheet = SecuritySheetStyle(
            sheetBackground = ArgbColor(0xFFFFFFFF.toInt()),
            emphasisBackground = ArgbColor(0xFFEFEFEF.toInt()),
            emphasisForeground = ArgbColor(0xFF000000.toInt()),
            bodyForeground = ArgbColor(0xFF202020.toInt()),
            confirmContainer = ArgbColor(0xFF202020.toInt()),
            confirmForeground = ArgbColor(0xFFFFFFFF.toInt()),
            cancelForeground = ArgbColor(0xFF202020.toInt()),
        ),
    )

    private object QuietGuard : UiTelemetryGuard {
        override fun onPassRendered(type: PassType, signatureBand: SignatureBand) = Unit
        override fun onPassBackOpened(type: PassType) = Unit
        override fun onSecuritySheetShown(intentKind: SecurityIntentKind, type: PassType) = Unit
        override fun onSecuritySheetConfirmed(intentKind: SecurityIntentKind, type: PassType) = Unit
        override fun onSecuritySheetDismissed(intentKind: SecurityIntentKind, type: PassType) = Unit
        override fun onImageDecodeRejected(reason: ImageDecodeRejection) = Unit
        override fun onImportConfirmShown(type: PassType, signatureBand: SignatureBand) = Unit
        override fun onImportConfirmed(type: PassType, signatureBand: SignatureBand) = Unit
        override fun onImportDismissed(type: PassType, signatureBand: SignatureBand) = Unit
        override fun onImportRejected(kind: ParseFailureKind) = Unit
        override fun onBarcodeCreateGateShown(kind: BarcodeCreateKind) = Unit
        override fun onBarcodeCreateGateConfirmed(kind: BarcodeCreateKind) = Unit
        override fun onBarcodeCreateGateDismissed(kind: BarcodeCreateKind) = Unit
    }

    private companion object {
        val GERMAN = PassLocale("de-DE")
        const val DAY_MILLIS = 24 * 60 * 60 * 1000L
        val SOURCE = SourceField(fieldKey = "k", fieldLabel = "L", organizationName = "Acme")
        val NOW: Long = OffsetDateTime.parse("2026-12-04T12:00:00+01:00").toInstant().toEpochMilli()
    }
}
