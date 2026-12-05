package `is`.walt.passes.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.em
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.ui.PassFaceFixtures.DISPLAY_FACE
import `is`.walt.passes.ui.PassFaceFixtures.DISPLAY_FAMILY
import `is`.walt.passes.ui.PassFaceFixtures.field
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.PassFaceFixtures.qr
import `is`.walt.passes.ui.core.FSI
import `is`.walt.passes.ui.core.PDI
import `is`.walt.passes.ui.theme.DisplayFace
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Where [PassFront] draws the host's display face and where it never does (ADR 0003, display face). The fixture's
 * face draws printable Basic Latin alone, so a test that finds it on a string also holds that no isolate was judged.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w480dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PassFaceDisplayFaceTest : PassFaceTestBase() {

    override val displayFace = DISPLAY_FACE

    // -- Which strings take it --------------------------------------------------------------------

    @Test
    fun logoTextAndEveryPrimaryValueTakeItOnAGenericPass() {
        show(pass(logoText = "Harbour Line", fields = primaries("Gold", "Silver", "Bronze")))

        assertThat(textsInTheDisplayFace()).containsExactly("Harbour Line", "Gold", "Silver", "Bronze")
    }

    @Test
    fun aBoardingPasssRouteTakesItAtBothEndsAndALoneOriginDoes() {
        show(pass(PassType.BoardingPass, logoText = "Harbour Line", fields = primaries("LIS", "OPO")))
        assertThat(textsInTheDisplayFace()).containsExactly("Harbour Line", "LIS", "OPO")

        show(pass(PassType.BoardingPass, fields = primaries("LIS")))
        assertThat(textsInTheDisplayFace()).containsExactly("LIS")
    }

    @Test
    fun aPrimaryOverAStripTakesItAndSoDoThoseStackedUnderIt() {
        for (type in listOf(PassType.EventTicket, PassType.StoreCard, PassType.Coupon)) {
            show(pass(type, fields = primaries("Front row", "Balcony"), images = mapOf(ImageRole.Strip to STRIP)))

            assertWithMessage(type.name).that(textsInTheDisplayFace()).containsExactly("Front row", "Balcony")
        }
    }

    @Test
    fun aPrimaryWithNoStripTakesItOnEveryStyle() {
        for (type in PassType.entries) {
            show(pass(type, fields = primaries("Front row")))

            assertWithMessage(type.name).that(textsInTheDisplayFace()).containsExactly("Front row")
        }
    }

    @Test
    fun aWashedFaceTakesItInTheWashInk() {
        show(pass(logoText = "Harbour Line", expirationDate = PassInstant(EXPIRY)), now = EXPIRY + 1)

        assertThat(textsInTheDisplayFace()).containsExactly("Harbour Line", "primary value")
        assertThat(styleOf("Harbour Line").color).isEqualTo(PassFaceFixtures.WASH_INK)
        assertThat(styleOf("primary value").color).isEqualTo(PassFaceFixtures.WASH_INK)
    }

    @Test
    fun theImportConfirmsFaceTakesItAndTheConfirmsOwnWordsDoNot() {
        composeRule.setContent {
            PassFaceHost(DISPLAY_FACE) {
                val unsaved = pass(logoText = "Harbour Line", fields = primaries("Gold"))
                PassImportConfirm(unsaved, SignatureStatus.Unsigned, telemetry, onConfirm = {}, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        assertThat(textsInTheDisplayFace()).containsExactly("Harbour Line", "Gold")
        assertThat(textsShown()).containsAtLeast("Add this pass?", "Acme Rail", "Unsigned")
    }

    // -- Whole strings ----------------------------------------------------------------------------

    @Test
    fun aStringItDoesNotDrawWholeIsDrawnAsWithNoDisplayFace() {
        val uncovered = pass(logoText = "東京駅", fields = primaries("大阪", "Café"))
        show(uncovered, displayFace = null)
        val regular = listOf("東京駅", "大阪", "Café").map(::styleOf)

        show(uncovered)

        assertThat(textsInTheDisplayFace()).isEmpty()
        assertThat(listOf("東京駅", "大阪", "Café").map(::styleOf)).isEqualTo(regular)
    }

    @Test
    fun eachStringIsJudgedOnItsOwn() {
        show(pass(logoText = "Café Line", fields = primaries("Gold", "Zürich", "Bronze")))

        assertThat(textsInTheDisplayFace()).containsExactly("Gold", "Bronze")
    }

    @Test
    fun aRightToLeftStringTakesAFaceThatDrawsIt() {
        val hebrew = DisplayFace(DISPLAY_FACE.style) { it in 0x05D0..0x05EA || it == ' '.code }
        val rightToLeft = pass(logoText = "תל אביב", fields = primaries("חיפה", "Haifa"))

        for (direction in LayoutDirection.entries) {
            show(rightToLeft, direction = direction, displayFace = hebrew)
            assertWithMessage(direction.name).that(textsInTheDisplayFace()).containsExactly("תל אביב", "חיפה")

            show(rightToLeft, direction = direction)
            assertWithMessage(direction.name).that(textsInTheDisplayFace()).containsExactly("Haifa")
        }
    }

    @Test
    fun aLineBreakInAValueDoesNotLoseItTheFace() {
        show(pass(fields = primaries("Front\nrow")))

        assertThat(textsInTheDisplayFace()).containsExactly("Front\nrow")
    }

    // -- The string judged is the string drawn ----------------------------------------------------

    @Test
    fun logoTextIsJudgedAfterThePasssStrings() {
        val strings = LocalizedStrings(mapOf("LOGO" to "東京駅", "ロゴ" to "Harbour Line"))

        show(pass(logoText = "LOGO", locales = mapOf(PassLocale("en") to strings)))
        assertThat(textsShown()).contains("東京駅")
        assertThat(textsInTheDisplayFace()).containsExactly("primary value")

        show(pass(logoText = "ロゴ", locales = mapOf(PassLocale("en") to strings)))
        assertThat(textsInTheDisplayFace()).containsExactly("Harbour Line", "primary value")
    }

    @Test
    fun aPrimaryValueIsJudgedAfterThePasssStrings() {
        val strings = LocalizedStrings(mapOf("CITY" to "大阪", "都市" to "Osaka"))

        show(pass(fields = primaries("CITY", "都市"), locales = mapOf(PassLocale("en") to strings)))

        assertThat(textsShown()).contains("大阪")
        assertThat(textsInTheDisplayFace()).containsExactly("Osaka")
    }

    @Test
    fun aPrimaryValueIsJudgedAsItIsFormatted() {
        // Both are written "12.5", which the face draws; only the dollar's printed form stays inside what it draws.
        val euros = PassField("euros", "Fare", "12.5", valueStyle = FieldValueStyle(currencyCode = "EUR"))
        val dollars = PassField("dollars", "Fare", "12.5", valueStyle = FieldValueStyle(currencyCode = "USD"))

        show(pass(fields = PassFields(primary = listOf(euros, dollars))))

        assertThat(textsShown()).containsAtLeast("€12.50", "$12.50")
        assertThat(textsInTheDisplayFace()).containsExactly("$12.50")
    }

    // -- What it takes from the host's style ------------------------------------------------------

    @Test
    fun onlyFamilyWeightAndLetterSpacingCross() {
        val texts = listOf("Harbour Line", "AB", "CD")
        val fields = primaries(texts[1], texts[2])
        val shown = pass(logoText = texts[0], fields = fields, expirationDate = PassInstant(EXPIRY))
        // Once current and once washed, where the ink is the host's and must stay the wash's.
        for (now in listOf(0L, EXPIRY + 1)) {
            show(shown, now = now, displayFace = null)
            val regular = texts.map(::styleOf)

            show(shown, now = now, displayFace = LOUD)

            val expected =
                regular.map {
                    it.copy(fontFamily = DISPLAY_FAMILY, fontWeight = FontWeight.Black, letterSpacing = 0.05.em)
                }
            assertWithMessage("at $now").that(texts.map(::styleOf)).isEqualTo(expected)
        }
    }

    // -- A route's two ends -----------------------------------------------------------------------

    @Test
    fun aRoutesEndsAreJudgedApartAndStillDrawnAtOneSize() {
        show(pass(PassType.BoardingPass, fields = primaries("LIS", "Åbo")))

        assertThat(textsInTheDisplayFace()).containsExactly("LIS")
        assertThat(lineHeightOf("Åbo")).isEqualTo(lineHeightOf("LIS"))
    }

    @Test
    fun aRoutesSizeIsTheOneEachEndFitsAtInItsOwnFace() {
        val route = pass(PassType.BoardingPass, fields = primaries("LIS", "Åbo"))
        show(route, displayFace = null)
        val regularHeight = lineHeightOf("LIS")

        // Spaced this far apart the origin no longer fits at the size both ends fit at in the regular type.
        show(route, displayFace = SPACED)

        assertThat(layoutOfText("LIS").lineCount).isEqualTo(1)
        assertThat(lineHeightOf("LIS")).isLessThan(regularHeight)
        assertThat(lineHeightOf("Åbo")).isEqualTo(lineHeightOf("LIS"))
    }

    @Test
    fun anEndTheFaceDoesNotDrawIsSizedInTheRegularType() {
        // The long end sets the route's size, under the size a short one leaves it at.
        val route = pass(PassType.BoardingPass, fields = primaries("LI", "Ålesund"))
        show(pass(PassType.BoardingPass, fields = primaries("LI", "Åbo")), displayFace = null)
        val largest = lineHeightOf("Åbo")
        show(route, displayFace = null)
        val regularHeight = lineHeightOf("Ålesund")
        assertThat(regularHeight).isLessThan(largest)

        // Sized as the spaced face would draw it, the long end would fit only at a smaller size.
        show(route, displayFace = SPACED)

        assertThat(textsInTheDisplayFace()).containsExactly("LI")
        assertThat(lineHeightOf("Ålesund")).isEqualTo(regularHeight)
        assertThat(lineHeightOf("LI")).isEqualTo(regularHeight)
    }

    @Test
    fun aDisplayFaceHandedToAFaceAlreadyShownIsTakenAndGivenUp() {
        var face by mutableStateOf<DisplayFace?>(null)
        val route = pass(PassType.BoardingPass, logoText = "Harbour Line", fields = primaries("LIS", "Åbo"))
        composeRule.setContent {
            PassFaceHost(face) {
                Box(Modifier.width(FACE_WIDTH)) { PassFront(route, SignatureStatus.Unsigned, telemetry) }
            }
        }
        composeRule.waitForIdle()
        assertThat(textsInTheDisplayFace()).isEmpty()
        val regularHeight = lineHeightOf("LIS")

        face = DISPLAY_FACE
        composeRule.waitForIdle()
        assertThat(textsInTheDisplayFace()).containsExactly("Harbour Line", "LIS")

        // The same strings in another face: the route is sized again, both ends still as one.
        face = SPACED
        composeRule.waitForIdle()
        assertThat(textsInTheDisplayFace()).containsExactly("Harbour Line", "LIS")
        assertThat(lineHeightOf("LIS")).isLessThan(regularHeight)
        assertThat(lineHeightOf("Åbo")).isEqualTo(lineHeightOf("LIS"))

        face = null
        composeRule.waitForIdle()
        assertThat(textsInTheDisplayFace()).isEmpty()
        assertThat(lineHeightOf("LIS")).isEqualTo(regularHeight)
        assertThat(lineHeightOf("Åbo")).isEqualTo(regularHeight)
    }

    // -- Where it never goes ----------------------------------------------------------------------

    @Test
    fun noOtherTextOnTheFaceTakesIt() {
        show(everyPart(), userLabel = "My ticket")

        assertThat(textsInTheDisplayFace()).containsExactly("Harbour Line", "Front row")
        // Not for want of drawing them: each is on the face, in letters the display face draws.
        assertThat(textsShown()).containsAtLeast(
            "My ticket", "Acme Rail", "Unsigned", "Gate", "12", "Event", "Seat", "21A", "Doors", "19:00", "ALT 123",
        )
        assertThat(textsShown().filterNot { text -> text.codePoints().allMatch { DISPLAY_FACE.draws(it) } }).isEmpty()
    }

    @Test
    fun noOtherTextOnAWashedFaceTakesIt() {
        show(everyPart().copy(voided = true))

        assertThat(textsInTheDisplayFace()).containsExactly("Harbour Line", "Front row")
        assertThat(textsShown()).containsAtLeast("Voided", "Acme Rail", "Unsigned", "Event", "Seat", "21A", "ALT 123")
    }

    @Test
    fun theLetterTileNeverTakesIt() {
        show(pass(organizationName = "Acme Rail"))

        assertThat(textsShown()).contains("A")
        assertThat(textsInTheDisplayFace()).containsExactly("primary value")
    }

    @Test
    fun withNoDisplayFaceNoTextTakesOne() {
        show(everyPart(), displayFace = null)

        assertThat(textsInTheDisplayFace()).isEmpty()
    }

    // -- helpers ----------------------------------------------------------------------------------

    private fun primaries(vararg values: String) =
        PassFields(primary = values.mapIndexed { index, value -> field("primary$index", value = value) })

    /** A face with a string in every slot, each in letters the fixture's display face draws. */
    private fun everyPart(): Pass =
        pass(
            type = PassType.EventTicket,
            logoText = "Harbour Line",
            fields =
                PassFields(
                    header = listOf(field("gate", "Gate", "12")),
                    primary = listOf(field("event", "Event", "Front row")),
                    secondary = listOf(field("seat", "Seat", "21A")),
                    auxiliary = listOf(field("doors", "Doors", "19:00")),
                ),
            barcode = qr("ALT 123"),
        )

    private fun styleOf(text: String): TextStyle = layoutOfText(text).layoutInput.style

    /** Every text laid out in the display face's family, without the isolates the face wraps it in. */
    private fun textsInTheDisplayFace(): List<String> =
        allNodes()
            .filter { it.textLayout()?.layoutInput?.style?.fontFamily == DISPLAY_FAMILY }
            .flatMap { it.texts() }
            .map { it.bare() }

    private fun textsShown(): List<String> = allNodes().flatMap { it.texts() }.map { it.bare() }

    private fun String.bare(): String = removeSurrounding(FSI.toString(), PDI.toString())

    private companion object {
        const val EXPIRY = 1_797_768_000_000L
        val STRIP = PassFaceFixtures.solidPng(375, 144, Color.Magenta)

        val LOUD = DisplayFace(PassFaceFixtures.LOUD_DISPLAY_STYLE, DISPLAY_FACE.draws)

        // The fixture's face spaced so far apart that a short covered value is as wide as a long one.
        val SPACED = DisplayFace(TextStyle(fontFamily = DISPLAY_FAMILY, letterSpacing = 0.5.em), DISPLAY_FACE.draws)
    }
}
