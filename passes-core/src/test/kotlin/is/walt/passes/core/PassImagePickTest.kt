package `is`.walt.passes.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** [pickImage]: the variant by density, a top-level image over localized ones, the locale chain. */
class PassImagePickTest {
    @Test
    fun everyKindHasItsThreeScales() {
        assertThat(ImageRole.entries.map { it.kind }.toSet()).containsExactlyElementsIn(ImageKind.entries)
        for (kind in ImageKind.entries) {
            val scales = ImageRole.entries.filter { it.kind == kind }.map { it.scale }
            assertThat(scales).containsExactly(1, 2, 3).inOrder()
        }
        assertThat(ImageRole.StripRetina.kind).isEqualTo(ImageKind.Strip)
        assertThat(ImageRole.FooterSuperRetina.scale).isEqualTo(3)
    }

    @Test
    fun theSmallestVariantAtOrAboveTheDensityIsPicked() {
        val pass = pass(images = images(ImageRole.Logo, ImageRole.LogoRetina, ImageRole.LogoSuperRetina))
        assertThat(pickedRole(pass, density = 1f)).isEqualTo(ImageRole.Logo)
        assertThat(pickedRole(pass, density = 1.5f)).isEqualTo(ImageRole.LogoRetina)
        assertThat(pickedRole(pass, density = 2f)).isEqualTo(ImageRole.LogoRetina)
        assertThat(pickedRole(pass, density = 2.625f)).isEqualTo(ImageRole.LogoSuperRetina)
        assertThat(pickedRole(pass, density = 4f)).isEqualTo(ImageRole.LogoSuperRetina)
    }

    @Test
    fun aMissingVariantFallsToTheNextLargerThenToTheLargestSmaller() {
        val sparse = pass(images = images(ImageRole.Logo, ImageRole.LogoSuperRetina))
        assertThat(pickedRole(sparse, density = 2f)).isEqualTo(ImageRole.LogoSuperRetina)

        val noLarge = pass(images = images(ImageRole.Logo, ImageRole.LogoRetina))
        assertThat(pickedRole(noLarge, density = 3f)).isEqualTo(ImageRole.LogoRetina)

        val onlyRetina = pass(images = images(ImageRole.LogoRetina))
        assertThat(pickedRole(onlyRetina, density = 1f)).isEqualTo(ImageRole.LogoRetina)
    }

    @Test
    fun aDensityThatIsNoUsableNumberStillPicks() {
        val pass = pass(images = images(ImageRole.Logo, ImageRole.LogoRetina, ImageRole.LogoSuperRetina))
        for (density in listOf(Float.NaN, 0f, -2f, Float.NEGATIVE_INFINITY)) {
            assertThat(pickedRole(pass, density)).isEqualTo(ImageRole.Logo)
        }
        assertThat(pickedRole(pass, Float.POSITIVE_INFINITY)).isEqualTo(ImageRole.LogoSuperRetina)
    }

    @Test
    fun theBytesReturnedAreTheChosenVariants() {
        val retina = ImageBytes(byteArrayOf(2))
        val pass = pass(images = mapOf(ImageRole.Icon to ImageBytes(byteArrayOf(1)), ImageRole.IconRetina to retina))
        assertThat(pass.pickImage(ImageKind.Icon, EN, density = 2f))
            .isEqualTo(PickedImage(ImageRole.IconRetina, retina))
    }

    @Test
    fun aKindThePassDoesNotCarryGivesNull() {
        val pass = pass(images = images(ImageRole.Logo), localized = mapOf(EN to images(ImageRole.Icon)))
        assertThat(pass.pickImage(ImageKind.Strip, EN, density = 2f)).isNull()
    }

    @Test
    fun aTopLevelImageOverridesEveryLocalizedOneOfItsKind() {
        val topLevel = ImageBytes(byteArrayOf(1))
        val pass =
            pass(
                images = mapOf(ImageRole.Logo to topLevel),
                localized = mapOf(DE to images(ImageRole.Logo, ImageRole.LogoRetina, ImageRole.LogoSuperRetina)),
            )
        // The sharper German variants are not mixed in: the top-level picture is the one drawn.
        assertThat(pass.pickImage(ImageKind.Logo, DE, density = 3f)).isEqualTo(PickedImage(ImageRole.Logo, topLevel))
    }

    @Test
    fun aLocalizedImageFillsAKindWithNoTopLevelImage() {
        val german = ImageBytes(byteArrayOf(7))
        val pass =
            pass(
                images = images(ImageRole.Icon),
                localized = mapOf(DE to mapOf(ImageRole.LogoRetina to german), EN to images(ImageRole.LogoRetina)),
            )
        assertThat(pass.pickImage(ImageKind.Logo, DE, density = 2f))
            .isEqualTo(PickedImage(ImageRole.LogoRetina, german))
    }

    @Test
    fun theLocaleChainIsTheStringsChain() {
        val byTag = listOf("de", "en", "sv").associate { PassLocale(it) to mapOf(ImageRole.Strip to bytesOf(it)) }
        val pass = pass(localized = byTag)
        // Exact, language only (both separators), then `en`.
        assertThat(pickedBytes(pass, "sv")).isEqualTo(bytesOf("sv"))
        assertThat(pickedBytes(pass, "sv-FI")).isEqualTo(bytesOf("sv"))
        assertThat(pickedBytes(pass, "de_AT")).isEqualTo(bytesOf("de"))
        assertThat(pickedBytes(pass, "fr")).isEqualTo(bytesOf("en"))

        // With no `en`, the smallest tag.
        val noEnglish = pass(localized = byTag - EN)
        assertThat(pickedBytes(noEnglish, "fr")).isEqualTo(bytesOf("de"))
    }

    @Test
    fun theChainRunsOverTheLocalesThatCarryTheKind() {
        val pass =
            pass(
                localized =
                    mapOf(
                        EN to images(ImageRole.Logo),
                        PassLocale("fr") to images(ImageRole.Logo),
                        PassLocale("sv") to mapOf(ImageRole.Strip to bytesOf("sv")),
                    ),
            )
        // `fr` and `en` exist but hold no strip, so neither ends the chain with nothing.
        assertThat(pickedBytes(pass, "fr")).isEqualTo(bytesOf("sv"))
    }

    @Test
    fun variantsAreNeverMixedAcrossLocales() {
        val german = ImageBytes(byteArrayOf(1))
        val pass =
            pass(
                localized =
                    mapOf(DE to mapOf(ImageRole.Thumbnail to german), EN to images(ImageRole.ThumbnailSuperRetina)),
            )
        assertThat(pass.pickImage(ImageKind.Thumbnail, DE, density = 3f))
            .isEqualTo(PickedImage(ImageRole.Thumbnail, german))
    }

    @Test
    fun aLocaleWithNoImagesIsSkipped() {
        val pass = pass(localized = mapOf(DE to emptyMap(), EN to mapOf(ImageRole.Footer to bytesOf("en"))))
        assertThat(pass.pickImage(ImageKind.Footer, DE, density = 1f)?.bytes).isEqualTo(bytesOf("en"))
    }

    private fun pickedRole(
        pass: Pass,
        density: Float,
    ): ImageRole? = pass.pickImage(ImageKind.Logo, EN, density)?.role

    private fun pickedBytes(
        pass: Pass,
        tag: String,
    ): ImageBytes? = pass.pickImage(ImageKind.Strip, PassLocale(tag), density = 1f)?.bytes

    private fun images(vararg roles: ImageRole): Map<ImageRole, ImageBytes> =
        roles.associateWith { ImageBytes(byteArrayOf(it.ordinal.toByte())) }

    private fun bytesOf(tag: String): ImageBytes = ImageBytes(tag.toByteArray())

    private fun pass(
        images: Map<ImageRole, ImageBytes> = emptyMap(),
        localized: Map<PassLocale, Map<ImageRole, ImageBytes>> = emptyMap(),
    ): Pass =
        Pass(
            type = PassType.Generic,
            serialNumber = "S",
            description = "D",
            organizationName = "O",
            expirationDate = null,
            voided = false,
            colors = PassColors(foreground = null, background = null, label = null),
            frontFields = PassFields(),
            backFields = emptyList(),
            barcode = null,
            images = images,
            locales = emptyMap(),
            logoText = null,
            transitType = null,
            localizedImages = localized,
        )

    private companion object {
        val EN = PassLocale("en")
        val DE = PassLocale("de")
    }
}
