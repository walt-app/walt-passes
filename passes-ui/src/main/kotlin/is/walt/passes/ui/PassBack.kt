package `is`.walt.passes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.ClickableText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.lookupOrSelf
import `is`.walt.passes.core.resolveLocalizedStrings
import `is`.walt.passes.ui.internal.FieldValueContext
import `is`.walt.passes.ui.internal.LocalFieldValueContext
import `is`.walt.passes.ui.internal.LocalLocalizedStrings
import java.util.TimeZone

/**
 * Renders the back of a pass: the list of [Pass.backFields], with detected URLs,
 * phone numbers, and email addresses rendered as tappable affordances. Tapping such
 * an affordance fires the matching callback with the parsed [SecurityIntent];
 * `passes-ui` never invokes the host's outbound `Intent` directly. The host's
 * expected wiring is to display the corresponding confirmation sheet (see
 * [B3UrlConfirmSheet], [PhoneConfirmSheet], [EmailConfirmSheet]) and call
 * `Intent.ACTION_VIEW` (or `ACTION_DIAL`, `ACTION_SENDTO`) only on confirm.
 *
 * The three callbacks are NOT defaulted to no-op — see ADR 0003 D5. A host that
 * forgets to wire one of them is a compile error, not a runtime swallow.
 *
 * Values print as [formatFieldValue] gives them for [locale], the device's zone and the time
 * the pass was first drawn; a value its style formatted is not scanned for links.
 *
 * @param locale Drives `pass.strings` substitution via [Pass.resolveLocalizedStrings]
 *   and value formatting.
 *   The default `PassLocale("en")` is a *fallback for tests and previews*; production
 *   callers (walt-android) MUST thread the device locale through, or the user sees
 *   English labels regardless of system language.
 */
@Composable
public fun PassBack(
    pass: Pass,
    onUrlIntent: (B3UrlIntent) -> Unit,
    onPhoneIntent: (PhoneIntent) -> Unit,
    onEmailIntent: (EmailIntent) -> Unit,
    telemetry: UiTelemetryGuard,
    modifier: Modifier = Modifier,
    locale: PassLocale = PassLocale("en"),
) {
    LaunchedEffect(pass) { telemetry.onPassBackOpened(pass.type) }
    // Narrow the remember key to the locales map; Pass.equals walks every image's
    // contentEquals which is wasted work for a function that only consults locales.
    val strings = remember(pass.locales, locale) { pass.resolveLocalizedStrings(locale) }
    // wpass-38y: substitute organizationName here (not just inside BackFieldRow) so
    // the security confirmation sheets — which read SourceField.organizationName —
    // see the same display string the front of the pass shows. Without this the
    // front would render "Tixly" while a tap on a back-field URL would surface
    // "#ORGNAME#" in the confirm copy.
    val displayOrganizationName = strings.lookupOrSelf(pass.organizationName)
    // Read once per pass, so a relative date does not flip mid-composition.
    val now = remember(pass) { System.currentTimeMillis() }
    val fieldValues = FieldValueContext(locale, TimeZone.getDefault().id, now)

    CompositionLocalProvider(LocalLocalizedStrings provides strings, LocalFieldValueContext provides fieldValues) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                pass.backFields.forEach { field ->
                    BackFieldRow(
                        field = field,
                        organizationName = displayOrganizationName,
                        onUrlIntent = onUrlIntent,
                        onPhoneIntent = onPhoneIntent,
                        onEmailIntent = onEmailIntent,
                    )
                }
            }
        }
    }
}

@Composable
private fun BackFieldRow(
    field: PassField,
    organizationName: String,
    onUrlIntent: (B3UrlIntent) -> Unit,
    onPhoneIntent: (PhoneIntent) -> Unit,
    onEmailIntent: (EmailIntent) -> Unit,
) {
    // The label goes through pass.strings; organizationName already has, at the PassBack boundary.
    val strings = LocalLocalizedStrings.current
    val fieldValues = LocalFieldValueContext.current
    val displayLabel = strings.lookupOrSelf(field.label)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        displayLabel?.takeIf { it.isNotBlank() }?.let { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val source = SourceField(
            fieldKey = field.key,
            fieldLabel = displayLabel,
            organizationName = organizationName,
        )
        val value = remember(field, strings, fieldValues, source) { backFieldText(field, strings, fieldValues, source) }
        val spans = value.links
        val annotated = remember(value) { buildAnnotatedFieldValue(value.text, spans) }

        @Suppress("DEPRECATION")
        ClickableText(
            text = annotated,
            style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            onClick = { offset ->
                val span = spans.firstOrNull { offset >= it.start && offset < it.endExclusive }
                when (val intent = span?.intent) {
                    is B3UrlIntent -> onUrlIntent(intent)
                    is PhoneIntent -> onPhoneIntent(intent)
                    is EmailIntent -> onEmailIntent(intent)
                    null -> Unit
                }
            },
        )
    }
}

/** A back field's text, as `formatFieldValue` gives it, and the links in it. */
internal data class BackFieldText(val text: String, val links: List<LinkSpan>)

/** A value its style formatted is a date or a number, so it is not scanned: `2026-12-05` is no phone number. */
internal fun backFieldText(
    field: PassField,
    strings: LocalizedStrings,
    fieldValues: FieldValueContext,
    source: SourceField,
): BackFieldText {
    val styled = fieldValues.styled(field)
    val text = styled ?: strings.lookupOrSelf(field.value)
    return BackFieldText(text, if (styled != null) emptyList() else FieldLinkScanner.scan(text, source))
}

private fun buildAnnotatedFieldValue(text: String, spans: List<LinkSpan>): AnnotatedString =
    buildAnnotatedString {
        if (spans.isEmpty()) {
            append(text)
            return@buildAnnotatedString
        }
        var cursor = 0
        for (span in spans) {
            if (span.start > cursor) append(text.substring(cursor, span.start))
            withStyle(
                SpanStyle(
                    fontWeight = FontWeight.Medium,
                    textDecoration = TextDecoration.Underline,
                ),
            ) {
                append(text.substring(span.start, span.endExclusive))
            }
            cursor = span.endExclusive
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
