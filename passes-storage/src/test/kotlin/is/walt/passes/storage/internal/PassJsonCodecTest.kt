package `is`.walt.passes.storage.internal

import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassColors
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.TransitType
import org.junit.Test

/** The `pass_json` blob: what it round-trips, and that a row written before a field existed still reads. */
class PassJsonCodecTest {

    @Test
    fun logoTextTransitTypeAndAuxiliaryFieldsRoundTrip() {
        val pass = pass(type = PassType.BoardingPass, logoText = "Example Air", transitType = TransitType.Boat).copy(
            frontFields = PassFields(
                auxiliary = listOf(
                    PassField(key = "gate", label = "Gate", value = "B"),
                    PassField(key = "seat", label = "Seat", value = "12"),
                ),
            ),
        )
        assertThat(PassJsonCodec.decode(PassJsonCodec.encode(pass))).isEqualTo(pass)
    }

    @Test
    fun aRowStoredBeforeLogoTextAndTransitTypeStillDecodes() {
        val decoded = PassJsonCodec.decode(rowWithoutTheNewKeys("EventTicket").encodeToByteArray())
        assertThat(decoded).isEqualTo(pass(type = PassType.EventTicket, logoText = null, transitType = null))
    }

    @Test
    fun aBoardingPassStoredWithoutATransitTypeReadsAsGeneric() {
        val decoded = PassJsonCodec.decode(rowWithoutTheNewKeys("BoardingPass").encodeToByteArray())
        assertThat(decoded.transitType).isEqualTo(TransitType.Generic)
        assertThat(decoded.logoText).isNull()
    }

    @Test
    fun aTransitTypeOffABoardingPassIsNotKept() {
        val generic = pass(type = PassType.Generic, logoText = null, transitType = TransitType.Air)
        val blob = PassJsonCodec.encode(generic)
        assertThat(blob.decodeToString()).doesNotContain("Air")
        assertThat(PassJsonCodec.decode(blob).transitType).isNull()
    }

    @Test
    fun aLocalizedImageRowsTagCountsTowardTheStoredTextCeiling() {
        val image = ImageBytes(byteArrayOf(1))
        fun bytesWith(tag: String, roles: Int) = PassJsonCodec.encodedTextBytes(
            pass(PassType.Generic, logoText = null, transitType = null).copy(
                localizedImages = mapOf(PassLocale(tag) to ImageRole.entries.take(roles).associateWith { image }),
            ),
        )
        // One tag per stored row: three images under a ten-char tag add thirty bytes, the image bytes none.
        assertThat(bytesWith("t".repeat(10), roles = 3) - bytesWith("", roles = 0)).isEqualTo(30L)
    }

    @Test
    fun logoTextCountsTowardTheStoredTextCeiling() {
        fun bytesWith(logoText: String) =
            PassJsonCodec.encodedTextBytes(pass(PassType.Generic, logoText = logoText, transitType = null))
        assertThat(bytesWith("x".repeat(101)) - bytesWith("x")).isEqualTo(100L)
    }

    /** The blob exactly as the codec wrote it before the two keys existed. */
    private fun rowWithoutTheNewKeys(type: String): String =
        """{"type":"$type","serialNumber":"S","description":"D","organizationName":"O",""" +
            """"expirationEpochMs":null,"voided":false,""" +
            """"colors":{"foregroundRgb":null,"backgroundRgb":null,"labelRgb":null},""" +
            """"frontFields":{"header":[],"primary":[],"secondary":[],"auxiliary":[]},""" +
            """"backFields":[],"barcode":null}"""

    private fun pass(type: PassType, logoText: String?, transitType: TransitType?): Pass = Pass(
        type = type,
        serialNumber = "S",
        description = "D",
        organizationName = "O",
        expirationDate = null,
        voided = false,
        colors = PassColors(foreground = null, background = null, label = null),
        frontFields = PassFields(),
        backFields = emptyList(),
        barcode = null,
        images = emptyMap(),
        locales = emptyMap(),
        logoText = logoText,
        transitType = transitType,
        localizedImages = emptyMap(),
    )
}
