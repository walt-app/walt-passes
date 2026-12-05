package `is`.walt.passes.ui.internal

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageKind
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.PassType
import `is`.walt.passes.ui.PassFaceFixtures
import org.junit.Test

/** Which of a pass's images its face may draw, by style: the table ADR 0003's face amendment sets. */
class PassFaceRolesTest {
    private val image = PassFaceFixtures.solidPng(1, 1, Color.Red)
    private val everyRole = ImageRole.entries.filter { it.scale == 1 }.associateWith { image }

    @Test
    fun eachStyleDrawsTheRolesPassKitGivesItAndNoOther() {
        val expected =
            mapOf(
                PassType.BoardingPass to setOf(ImageKind.Logo, ImageKind.Icon, ImageKind.Footer),
                PassType.Generic to setOf(ImageKind.Logo, ImageKind.Icon, ImageKind.Thumbnail),
                PassType.StoreCard to setOf(ImageKind.Logo, ImageKind.Icon, ImageKind.Strip),
                PassType.Coupon to setOf(ImageKind.Logo, ImageKind.Icon, ImageKind.Strip),
                PassType.EventTicket to setOf(ImageKind.Logo, ImageKind.Icon, ImageKind.Strip),
            )

        for (type in PassType.entries) {
            assertWithMessage(type.name).that(drawnOf(type, everyRole)).isEqualTo(expected.getValue(type))
        }
    }

    @Test
    fun onlyAnEventTicketWithNoStripDrawsABackgroundAndItsThumbnail() {
        val noStrip = everyRole - ImageRole.Strip

        assertWithMessage("event ticket")
            .that(drawnOf(PassType.EventTicket, noStrip))
            .isEqualTo(setOf(ImageKind.Logo, ImageKind.Icon, ImageKind.Background, ImageKind.Thumbnail))
        for (type in listOf(PassType.StoreCard, PassType.Coupon, PassType.BoardingPass, PassType.Generic)) {
            assertWithMessage(type.name).that(drawnOf(type, noStrip)).doesNotContain(ImageKind.Background)
        }
        for (type in listOf(PassType.StoreCard, PassType.Coupon, PassType.BoardingPass)) {
            assertWithMessage(type.name).that(drawnOf(type, noStrip)).doesNotContain(ImageKind.Thumbnail)
        }
    }

    /** `pickImage` falls back to a localized strip for any locale, so it rules the other two out for every one. */
    @Test
    fun aStripAmongOneLocalesImagesRulesOutAnEventTicketsBackgroundAndThumbnailForEveryLocale() {
        val ticket =
            PassFaceFixtures.pass(type = PassType.EventTicket, images = everyRole - ImageRole.Strip)
                .copy(localizedImages = mapOf(PassLocale("de") to mapOf(ImageRole.Strip to image)))

        for (locale in listOf("de", "fr", "en").map(::PassLocale)) {
            assertWithMessage(locale.tag).that(ticket.faceImage(ImageKind.Strip, locale, density = 1f)).isEqualTo(image)
            assertWithMessage(locale.tag).that(ticket.faceImage(ImageKind.Background, locale, density = 1f)).isNull()
            assertWithMessage(locale.tag).that(ticket.faceImage(ImageKind.Thumbnail, locale, density = 1f)).isNull()
        }
    }

    private fun drawnOf(type: PassType, images: Map<ImageRole, ImageBytes>): Set<ImageKind> {
        val pass = PassFaceFixtures.pass(type = type, images = images)
        return ImageKind.entries.filter { pass.faceImage(it, PassLocale("en"), density = 1f) != null }.toSet()
    }
}
