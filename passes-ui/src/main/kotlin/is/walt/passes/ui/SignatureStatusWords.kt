package `is`.walt.passes.ui

import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.ui.internal.signatureWordsFor

/**
 * The kernel's words for [status], for a host to draw wherever it states the status and no [PassFront] badge shows.
 * [locale] is the user's, never one a pass supplies; only English exists so far (`TRUST_CLAIMS.md` section 1).
 */
public fun signatureStatusWords(status: SignatureStatus, locale: PassLocale): String =
    signatureWordsFor(locale).of(status)
