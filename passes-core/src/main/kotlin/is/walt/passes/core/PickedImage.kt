package `is`.walt.passes.core

import kotlin.math.ceil

/** One image [pickImage] chose: its bytes, and the [role] that says which resolution they are. */
public data class PickedImage(
    public val role: ImageRole,
    public val bytes: ImageBytes,
)

/**
 * The image of [kind] for [locale] at [density] (1.0 is `@1x`), or null: a top-level image before localized ones,
 * then the [resolveLocalizedStrings] chain, then the smallest scale at or above [density], else the largest below.
 */
public fun Pass.pickImage(
    kind: ImageKind,
    locale: PassLocale,
    density: Float,
): PickedImage? {
    val variants = images.filterKeys { it.kind == kind }.ifEmpty { localizedVariants(kind, locale) }
    // NaN and anything below one read as 1; the cast saturates, so an infinite density reads as 3.
    val wanted = ceil(density).toInt().coerceIn(MIN_SCALE, MAX_SCALE)
    val role =
        variants.keys.filter { it.scale >= wanted }.minByOrNull { it.scale }
            ?: variants.keys.maxByOrNull { it.scale }
    return role?.let { PickedImage(it, variants.getValue(it)) }
}

private fun Pass.localizedVariants(
    kind: ImageKind,
    locale: PassLocale,
): Map<ImageRole, ImageBytes> {
    val carrying =
        localizedImages
            .mapValues { (_, images) -> images.filterKeys { it.kind == kind } }
            .filterValues { it.isNotEmpty() }
    return pickLocale(carrying.keys, locale)?.let(carrying::get).orEmpty()
}

private const val MIN_SCALE = 1
private const val MAX_SCALE = 3
