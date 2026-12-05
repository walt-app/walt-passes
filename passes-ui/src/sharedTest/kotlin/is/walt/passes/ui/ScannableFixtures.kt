package `is`.walt.passes.ui

import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.ScannableCard
import `is`.walt.passes.core.ScannableCardCreateInput
import `is`.walt.passes.core.ScannableCardCreateResult
import `is`.walt.passes.core.ScannableCardId
import `is`.walt.passes.core.ScannableCardInputValidator
import `is`.walt.passes.core.ScannableFormat

/** Cards for the code panel's Robolectric and device tests, built by the validator as a host builds them. */
internal object ScannableFixtures {
    const val LABEL = "Library card"

    /** A payload each format's rules admit. */
    val PAYLOADS: Map<ScannableFormat, String> =
        mapOf(
            ScannableFormat.Qr to "WALT-MEMBER-12345",
            ScannableFormat.Aztec to "WALT-MEMBER-12345",
            ScannableFormat.Pdf417 to "M1DOE/JOHN E7KQ2B",
            ScannableFormat.Code128 to "ABCDE12345",
            ScannableFormat.Code39 to "ABC123",
            ScannableFormat.Ean13 to "4006381333931",
            ScannableFormat.UpcA to "036000291452",
        )

    fun card(
        format: ScannableFormat = ScannableFormat.Qr,
        payload: String = PAYLOADS.getValue(format),
        label: String = LABEL,
    ): ScannableCard {
        val result =
            ScannableCardInputValidator.validate(
                input = ScannableCardCreateInput(payload = payload, format = format, label = label),
                id = ScannableCardId("test"),
                createdAt = PassInstant(0L),
            )
        return (result as ScannableCardCreateResult.Success).card
    }
}
