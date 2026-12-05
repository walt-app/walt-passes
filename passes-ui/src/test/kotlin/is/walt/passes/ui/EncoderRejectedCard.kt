package `is`.walt.passes.ui

import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.ScannableCard
import `is`.walt.passes.core.ScannableCardId
import `is`.walt.passes.core.ScannableFormat
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

/**
 * A card whose payload ZXing's writer refuses, built past the validator by reflection: the one way to the
 * encoder-failure branch. Arguments bind by name, so a changed constructor fails here and not as a swapped field.
 */
internal fun encoderRejectedEan13Card(): ScannableCard {
    val ctor = requireNotNull(ScannableCard::class.primaryConstructor) {
        "ScannableCard has no primary constructor"
    }
    ctor.isAccessible = true
    val args = mapOf(
        "id" to ScannableCardId("test"),
        "payload" to "12345678901",
        "format" to ScannableFormat.Ean13,
        "label" to "Library card",
        "createdAt" to PassInstant(0L),
    )
    val byName = ctor.parameters.associateBy { it.name }
    val missing = args.keys - byName.keys
    require(missing.isEmpty()) {
        "ScannableCard primary constructor drifted; unknown params: $missing. " +
            "Update encoderRejectedEan13Card before changing the data class."
    }
    return ctor.callBy(args.mapKeys { (name, _) -> byName.getValue(name) })
}
