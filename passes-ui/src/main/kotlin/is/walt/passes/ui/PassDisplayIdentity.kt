package `is`.walt.passes.ui

import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.lookupOrSelf
import `is`.walt.passes.core.resolveLocalizedStrings
import `is`.walt.passes.ui.core.isolated

/**
 * A pkpass's visible identity, each string already bidi-isolated: [primary] alone, or a user label over the signed
 * name as [eyebrow]. Draw both, except in a host's own name row beside `PassFront` (ADR 0007 D5, D6 amendment).
 */
public data class PassDisplayIdentity(
    public val primary: String,
    public val eyebrow: String?,
)

/**
 * ADR 0007 D5's rule, the one copy. [userLabel] counts when, trimmed, it is not empty and not [organizationName]
 * after [localizedStrings]; then it is [PassDisplayIdentity.primary] and the signed name the eyebrow.
 */
public fun resolvePassDisplayIdentity(
    organizationName: String,
    userLabel: String?,
    localizedStrings: LocalizedStrings = LocalizedStrings.Empty,
): PassDisplayIdentity {
    val displayOrganizationName = localizedStrings.lookupOrSelf(organizationName)

    val override = userLabel
        ?.trim()
        ?.takeIf { it.isNotEmpty() && !isSameName(it, displayOrganizationName) }

    return if (override == null) {
        PassDisplayIdentity(primary = isolated(displayOrganizationName), eyebrow = null)
    } else {
        PassDisplayIdentity(primary = isolated(override), eyebrow = isolated(displayOrganizationName))
    }
}

/** D5's comparison, also what decides that a pass's `logoText` only repeats its signed name. */
internal fun isSameName(name: String, displayOrganizationName: String): Boolean =
    name.trim().equals(displayOrganizationName.trim(), ignoreCase = true)

/** The same for a parsed [pass], with its strings resolved for [locale]. */
public fun resolvePassDisplayIdentity(
    pass: Pass,
    userLabel: String?,
    locale: PassLocale = PassLocale("en"),
): PassDisplayIdentity = resolvePassDisplayIdentity(
    organizationName = pass.organizationName,
    userLabel = userLabel,
    localizedStrings = pass.resolveLocalizedStrings(locale),
)
