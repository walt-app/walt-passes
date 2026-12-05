package `is`.walt.passes.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.PassType
import `is`.walt.passes.ui.PassFaceFixtures.field
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.PassFaceFixtures.qr
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.internal.BACKGROUND_DECODE_BOUNDS
import `is`.walt.passes.ui.internal.LOGO_HEIGHT
import `is`.walt.passes.ui.internal.LOGO_MAX_WIDTH
import `is`.walt.passes.ui.internal.PassFaceTags
import `is`.walt.passes.ui.internal.STRIP_HEIGHT
import `is`.walt.passes.ui.internal.STRIP_WIDTH
import `is`.walt.passes.ui.internal.THUMBNAIL_HEIGHT
import `is`.walt.passes.ui.internal.THUMBNAIL_WIDTH
import `is`.walt.passes.ui.internal.expiredWords
import `is`.walt.passes.ui.internal.faceImageBounds
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TimeZone

/**
 * The wash [PassFront] gives an expired or voided pass, as ADR 0003's face amendment sets it: where its label stands
 * and what removes it, and which images it draws. What it paints is read from pixels on a device.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w480dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PassFaceWashTest : PassFaceTestBase() {

    override val cache = PassImageCache()

    // -- The label's words and state -----------------------------------------------------------

    @Test
    fun anExpiredPassReadsExpiredWithItsDate() {
        show(pass(expirationDate = PassInstant(EXPIRY)), now = EXPIRY + 1)

        assertThat(labelWords()).containsExactly("Expired", EXPIRED_ON).inOrder()
        assertThat(EXPIRED_ON).contains("2026")
    }

    @Test
    fun anExpiryEqualToNowCountsAndOneAfterItDoesNot() {
        show(pass(expirationDate = PassInstant(EXPIRY)), now = EXPIRY)
        assertThat(labelWords()).containsExactly("Expired", EXPIRED_ON).inOrder()

        shown = pass(expirationDate = PassInstant(EXPIRY + 1))
        composeRule.waitForIdle()
        assertThat(isDrawn(PassFaceTags.EXPIRED_LABEL)).isFalse()
    }

    @Test
    fun aVoidedPassReadsVoidedWhateverItsDate() {
        val dates = listOf(null, PassInstant(EXPIRY - 1), PassInstant(EXPIRY + 1))
        show(pass(), now = EXPIRY)

        for (date in dates) {
            shown = pass(expirationDate = date, voided = true)
            composeRule.waitForIdle()

            assertWithMessage("$date").that(labelWords()).containsExactly("Voided")
        }
    }

    @Test
    fun aCurrentPassHasNoLabelAndKeepsItsFirstHeaderField() {
        show(pass(fields = HEADER, expirationDate = PassInstant(EXPIRY + 1)), now = EXPIRY)

        assertThat(isDrawn(PassFaceTags.EXPIRED_LABEL)).isFalse()
        composeRule.onNodeWithText(isolated("gate value")).assertExists()
    }

    /** No other parameter reaches the label: not the badge switch, a user label, a cache or the layout. */
    @Test
    fun onlyShowExpiredOverlayRemovesTheLabel() {
        val expired = pass(fields = HEADER, expirationDate = PassInstant(EXPIRY))
        val hosts =
            listOf(true, false).flatMap { showBadge ->
                listOf(null, "Trip home").flatMap { userLabel ->
                    listOf(null, PassImageCache()).map { cache -> Triple(showBadge, userLabel, cache) }
                }
            }
        for ((showBadge, userLabel, cache) in hosts) for (direction in LayoutDirection.entries) {
            show(expired, userLabel, cache, direction = direction, now = EXPIRY, showBadge = showBadge)

            val which = "$showBadge $userLabel $cache $direction"
            assertWithMessage(which).that(labelWords()).containsExactly("Expired", EXPIRED_ON).inOrder()
        }

        show(expired, now = EXPIRY, showExpired = false)

        assertThat(isDrawn(PassFaceTags.EXPIRED_LABEL)).isFalse()
        composeRule.onNodeWithText(isolated("gate value")).assertExists()
    }

    @Test
    fun aWashedFaceIsTheSameAtEverySignatureStatus() {
        val images = mapOf(ImageRole.Logo to LOGO, ImageRole.Strip to STRIP)
        show(pass(PassType.Coupon, fields = HEADER, barcode = qr(), images = images, expirationDate = PassInstant(0L)))
        awaitDecodeOf(STRIP, cache, faceImageBounds(STRIP_WIDTH, STRIP_HEIGHT, composeRule.density))

        assertOneFaceAtEveryStatus()
    }

    // -- The label's slot ----------------------------------------------------------------------

    @Test
    fun theLabelTakesTheFirstHeaderFieldsSlotAndTheNextTwoFollowIt() {
        show(pass(fields = HEADER, expirationDate = PassInstant(0L)))

        val label = boundsOf(PassFaceTags.EXPIRED_LABEL)
        val texts = allNodes().flatMap { it.texts() }
        assertThat(texts).containsNoneOf(isolated("Gate"), isolated("gate value"))
        // PassKit's limit of three header fields holds: the label is one of them, and a fourth is still not drawn.
        assertThat(texts).containsNoneOf(isolated("Row"), isolated("row value"))
        assertThat(label.right).isAtMost(boundsOfText("seat value").left)
        assertThat(boundsOfText("seat value").right).isAtMost(boundsOfText("zone value").left)
        assertThat(label.bottom).isAtMost(boundsOf(PassFaceTags.NAME).top)
        assertThat(label.left).isAtLeast(boundsOf(PassFaceTags.LETTER_TILE).right)
    }

    @Test
    fun withNoHeaderFieldTheLabelTakesTheHeadersEndSlot() {
        show(pass(logoText = "Harbour Line", expirationDate = PassInstant(0L)))

        val label = boundsOf(PassFaceTags.EXPIRED_LABEL)
        val content = boundsOf(PassFaceTags.NAME)
        assertThat(label.right).isWithin(1f).of(content.right)
        assertThat(label.bottom).isAtMost(content.top)
        assertThat(boundsOfText("Harbour Line").right).isAtMost(label.left)

        show(pass(expirationDate = PassInstant(0L)), direction = LayoutDirection.Rtl)

        assertThat(boundsOf(PassFaceTags.EXPIRED_LABEL).left).isWithin(1f).of(boundsOf(PassFaceTags.NAME).left)
    }

    /** The label is measured ahead of what stands beside it, so issuer content takes what it leaves. */
    @Test
    fun noLogoLogoTextOrHeaderFieldCutsCoversOrShortensTheLabel() {
        val long = "Harbour Line and Northern Ferries Joint Ticketing Office ".repeat(8)
        val crowded =
            pass(
                logoText = long,
                fields = PassFields(header = List(4) { field("f$it", label = long, value = long) }),
                images = mapOf(ImageRole.Logo to LOGO),
                expirationDate = PassInstant(0L),
            )
        val alone = pass(expirationDate = PassInstant(0L))
        show(alone)
        val whole = boundsOf(PassFaceTags.EXPIRED_LABEL).width

        for (fontScale in listOf(1f, 2f)) for (width in listOf(FACE_WIDTH, 260.dp)) {
            show(alone, width = width, fontScale = fontScale)
            val uncrowded = boundsOf(PassFaceTags.EXPIRED_LABEL)
            show(crowded, width = width, fontScale = fontScale)
            awaitDecodeOf(LOGO, cache, faceImageBounds(LOGO_MAX_WIDTH, LOGO_HEIGHT, composeRule.density))
            val which = "at $fontScale in $width"
            val label = boundsOf(PassFaceTags.EXPIRED_LABEL)

            for (layout in labelLayouts()) {
                val widest = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
                assertWithMessage("cut $which").that(layout.isCut()).isFalse()
                assertWithMessage("lines in its box $which").that(widest).isAtMost(label.width + 1f)
            }
            assertWithMessage("in the face $which").that(boundsOf(FACE).holds(label)).isTrue()
            // The widest logo takes its slot first; beyond that, a crowded header leaves the label what it had alone.
            if (width == FACE_WIDTH && fontScale == 1f) {
                assertWithMessage("whole $which").that(label.width).isWithin(1f).of(whole)
            } else {
                assertWithMessage("lines $which").that(label.height).isAtLeast(uncrowded.height)
            }
            val beside = allNodes().filter { it.texts().isNotEmpty() && it.id !in labelNodes().map { own -> own.id } }
            for (node in beside) {
                val over = node.laidOut().overlaps(label)
                assertWithMessage("${node.describe()} over the label $which").that(over).isFalse()
            }
            assertWithMessage("logo $which").that(boundsOf(PassFaceTags.LOGO).overlaps(label)).isFalse()
            assertNothingLeavesTheFace()
        }
    }

    @Test
    fun noImageSharesTheLabelsSlot() {
        val all =
            mapOf(
                ImageRole.Logo to LOGO,
                ImageRole.Strip to STRIP,
                ImageRole.Thumbnail to THUMBNAIL,
                ImageRole.Footer to FOOTER,
            )
        show(pass())

        for (type in PassType.entries) for (images in listOf(all, all - ImageRole.Strip)) {
            shown = pass(type, fields = HEADER, barcode = qr(), images = images, expirationDate = PassInstant(0L))
            composeRule.waitForIdle()

            val drawn = PassFaceTags.run { listOf(LOGO, STRIP, THUMBNAIL, FOOTER) }.filter(::isDrawn)
            assertWithMessage(type.name).that(drawn).isNotEmpty()
            for (slot in drawn) assertNoOverlapWithTheKernelsSlots(slot)
        }
    }

    // -- What a washed face draws --------------------------------------------------------------

    /** A refusal is the one trace a decode leaves, so the background holds bytes that every decode refuses. */
    @Test
    fun aWashedFaceNeitherDrawsNorDecodesABackgroundAndStillDrawsTheThumbnail() {
        val images = mapOf(ImageRole.Background to PassFaceFixtures.notAPng(), ImageRole.Thumbnail to THUMBNAIL)
        val ticket = pass(PassType.EventTicket, images = images, expirationDate = PassInstant(0L))

        show(ticket)
        awaitDecodeOf(THUMBNAIL, cache, faceImageBounds(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT, composeRule.density))
        awaitDecodesAskedFor()

        assertThat(isDrawn(PassFaceTags.BACKGROUND)).isFalse()
        assertThat(isDrawn(PassFaceTags.THUMBNAIL)).isTrue()
        assertThat(telemetry.refusals).isEmpty()

        show(ticket, showExpired = false)
        awaitRefusals(1)

        assertThat(isDrawn(PassFaceTags.BACKGROUND)).isTrue()
        assertThat(telemetry.refusals).containsExactly(ImageDecodeRejection.NotPng)
    }

    @Test
    fun aWashedFaceKeepsItsBackgroundOutOfTheCache() {
        val background = PassFaceFixtures.solidPng(180, 220, Color.Red)
        val ticket = pass(PassType.EventTicket, images = mapOf(ImageRole.Background to background))

        show(ticket.copy(expirationDate = PassInstant(0L)))
        awaitDecodesAskedFor()

        assertThat(cache.lookup(background, BACKGROUND_DECODE_BOUNDS).cached()).isNull()
    }

    @Test
    fun aWashedFaceStillDrawsItsCodeItsNameLineAndItsBadge() {
        show(pass(barcode = qr(altText = "ALT 123"), expirationDate = PassInstant(0L)), userLabel = "Trip home")

        composeRule.onNodeWithTag(PassFaceTags.CODE_PANEL).assertExists()
        composeRule.onNodeWithContentDescription("QR code").assertExists()
        composeRule.onNodeWithText(isolated("ALT 123"), useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(isolated("Acme Rail")).assertExists()
        composeRule.onNodeWithText(isolated("Trip home")).assertExists()
        composeRule.onNodeWithText("Unsigned").assertExists()
        assertNothingLeavesTheFace()
    }

    /** TalkBack reads the label where it stands, in the header, as one item. */
    @Test
    fun theLabelIsReadInTheHeaderAheadOfTheSignedName() {
        show(pass(fields = HEADER, expirationDate = PassInstant(EXPIRY)), now = EXPIRY)

        val read = allNodes().flatMap { it.texts() }
        val merged = composeRule.onNodeWithTag(PassFaceTags.EXPIRED_LABEL).fetchSemanticsNode()

        // One item, the word then the date, as a header field's label and value are.
        assertThat(merged.texts()).containsExactly("Expired", EXPIRED_ON).inOrder()
        assertThat(read.indexOf("Expired")).isAtLeast(0)
        assertThat(read.indexOf(EXPIRED_ON)).isLessThan(read.indexOf(isolated("Acme Rail")))
        assertThat(read.indexOf(EXPIRED_ON)).isLessThan(read.indexOf(isolated("seat value")))
    }

    // -- helpers -------------------------------------------------------------------------------

    /** The label's texts, the word and then the date, in the unmerged tree. */
    private fun labelNodes(): List<SemanticsNode> =
        composeRule.onNodeWithTag(PassFaceTags.EXPIRED_LABEL, useUnmergedTree = true).fetchSemanticsNode().children

    private fun labelWords(): List<String> = labelNodes().flatMap { it.texts() }

    private fun labelLayouts(): List<TextLayoutResult> = labelNodes().map { checkNotNull(it.textLayout()) }

    private companion object {
        // 2026-12-20T12:00:00Z: the 20th in every zone a test host is likely to be in.
        const val EXPIRY = 1_797_768_000_000L

        // The face's own function gives the date, in the default locale and this host's zone; never a literal one.
        val EXPIRED_ON: String =
            ExpiredOverlayState.Expired(PassInstant(EXPIRY))
                .let { checkNotNull(expiredWords(it, PassLocale("en"), TimeZone.getDefault().id)?.date) }

        val HEADER = PassFields(header = listOf(field("gate"), field("seat"), field("zone"), field("row")))

        val LOGO = PassFaceFixtures.solidPng(320, 100, Color.Red)
        val STRIP = PassFaceFixtures.solidPng(375, 144, Color.Blue)
        val THUMBNAIL = PassFaceFixtures.solidPng(90, 90, Color.Green)
        val FOOTER = PassFaceFixtures.solidPng(286, 15, Color.Magenta)
    }
}
