package `is`.walt.passes.ui

import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassInstant

/**
 * A pass's expired / voided state at the host's clock, computed by [from]; `PassFront` takes no state from its host
 * (ADR 0003 D5). Voided wins over the date, and an expiry equal to now counts as expired.
 */
public sealed interface ExpiredOverlayState {

    /** The pass is currently valid; no overlay is rendered. */
    public data object None : ExpiredOverlayState

    /** The pass's `expirationDate` is at or before now. */
    public data class Expired(public val expiredAt: PassInstant) : ExpiredOverlayState

    /** The pass was marked `voided` by the issuer. */
    public data object Voided : ExpiredOverlayState

    public companion object {

        /**
         * Compute the overlay state for a pass at the given moment. `nowEpochMillis`
         * is supplied by the host (typically `System.currentTimeMillis()` or, in tests,
         * a fake clock) so this function stays JVM-pure and deterministic.
         */
        @JvmStatic
        public fun from(pass: Pass, nowEpochMillis: Long): ExpiredOverlayState {
            if (pass.voided) return Voided
            val expiration = pass.expirationDate ?: return None
            return if (expiration.epochMillis <= nowEpochMillis) {
                Expired(expiration)
            } else {
                None
            }
        }
    }
}
