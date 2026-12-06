# passes-ui composable signatures

The public-API contract for the composables the host (walt-android's `feature/passes`)
calls, with the properties that carry trust claims (see `TRUST_CLAIMS.md`). The code is
authoritative for exact signatures; imports assumed below:

```kotlin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import is.walt.passes.core.Barcode
import is.walt.passes.core.ImageBytes
import is.walt.passes.core.LocalizedStrings
import is.walt.passes.core.Pass
import is.walt.passes.core.PassField
import is.walt.passes.core.PassInstant
import is.walt.passes.core.PassLocale
import is.walt.passes.core.ScannableCard
import is.walt.passes.core.SignatureStatus
import is.walt.passes.ui.B3UrlIntent
import is.walt.passes.ui.EmailIntent
import is.walt.passes.ui.ExpiredOverlayState
import is.walt.passes.ui.ImageRenderBounds
import is.walt.passes.ui.PhoneIntent
import is.walt.passes.ui.SecurityIntent
import is.walt.passes.ui.UiTelemetryGuard
import is.walt.passes.ui.theme.DisplayFace
import is.walt.passes.ui.theme.PassesSemantics
```

## Theming entry point

```kotlin
/**
 * Provides the host's [PassesSemantics] to every passes-ui composable underneath, and
 * its [DisplayFace], when it has one, to the pass face. The host is expected to call
 * this inside its own theme scope (e.g. inside walt-android's WaltTheme).
 */
@Composable
public fun PassesTheme(
    semantics: PassesSemantics,
    displayFace: DisplayFace? = null,
    content: @Composable () -> Unit,
)

/** CompositionLocal accessor for the semantics. Reads default to an error in release. */
public val LocalPassesSemantics: ProvidableCompositionLocal<PassesSemantics>

/**
 * The host's display face, a font with limited glyph coverage, for a pass face's
 * `logoText` and primary values. [draws] says which code points [style]'s font draws.
 */
public data class DisplayFace(
    public val style: TextStyle,
    public val draws: (codePoint: Int) -> Boolean,
)
```

The host MUST wrap pass-rendering composables in `PassesTheme(...)`. Reading
`LocalPassesSemantics.current` outside a `PassesTheme` scope is a programmer error and
fails fast.

`displayFace` is optional. Without one the pass face draws every string in the host's
type scale. With one (ADR 0003, display face):

- **Which strings.** The pass face draws `logoText` and primary field values in it: a
  boarding pass's origin and destination, every other style's display value, over a
  strip or not, and the primaries stacked under the first. `PassImportConfirm` draws
  the same face, so its face takes it too. Nothing else does: not the signed name's
  line or a user label, the letter tile, a field's label, a header, secondary or
  auxiliary value, the badge, the expired label, a code's `altText`, or any other
  surface. No public composition local carries it, so `PassesTheme` is the one way in.
- **What it takes.** From `style`, the font family, the weight and the letter spacing,
  each only where the style states it. Size, colour, line height and everything else
  stay the face's own. Letter spacing is drawn as stated at every size a display value
  steps to, so state it in em.
- **Whole strings.** A string takes the display face only when `draws` accepts every
  code point in it. Otherwise the whole string is drawn in the regular style, so no
  word mixes two faces. The string judged is the one drawn: after `pass.strings` and
  value formatting, without the bidi isolates the face wraps it in. A line feed is not
  asked about. Every other code point is, a carriage return and a bidi control inside
  the string included, and one past the basic plane arrives whole. A boarding pass's
  two ends are judged apart.
- **What the host holds.** `draws` must be true to the font. The kernel cannot check
  it, and a code point it accepts that the font does not draw comes from a fallback
  face inside the word. The font has no colour glyphs: one that does keeps its colours
  on a washed face. `draws` is called during composition, once for each code point, so
  keep it cheap, and keep one `DisplayFace` across recompositions: one that is not
  equal to the last, as one with a newly built predicate is not, has every such string
  judged again.

## Pass front

```kotlin
/**
 * The front of a pass in its issuer's colours (`Pass.colors`, ADR 0003 D4), on a rounded
 * card that clips everything drawn on it. From the top:
 *
 * - Header row. The logo; without one, or when it is refused, the icon; without either,
 *   a letter tile: the signed name's first letter or digit in the face's ink, never an
 *   emoji. Then `logoText` on at most two lines, then up to three header fields at the
 *   end, label and value on one line each. Header fields past the third are not drawn
 *   on the face.
 * - The signed `organizationName`, after `pass.strings`, on a line of its own through
 *   `PassIdentityBlock`, under `userLabel` when one is passed. A `logoText` that only
 *   repeats the signed name is not drawn, unless a user label leads that line.
 * - The signature badge, under the name line, unless the host turns it off.
 * - Primary fields. A boarding pass's first two are its origin and destination: in
 *   display type at the ends of one row, their labels above them, with a rule and a
 *   pictogram for its `transitType` between them. A lone one is drawn without the rule,
 *   and those past the second are not drawn. Every other style's first is in display
 *   type, and later ones are stacked under it. On an event ticket, a store card or a
 *   coupon with a strip, the strip runs from edge to edge of the card, cropped to a
 *   slot as high as PassKit's strip box for the style, and that first field stands
 *   over its foot in the pass's colours; a value too long for the slot runs on under
 *   it, and the strip keeps its height. With no strip the field is drawn alone, with
 *   the thumbnail at the row's end on a generic pass and an event ticket. A display
 *   value too wide for its slot steps down the host's type scale until it sits on
 *   one line, and wraps at `headlineSmall`'s size; a boarding pass's two are drawn
 *   at one size.
 * - Secondary and auxiliary fields for every style, four to a row, each aligned as it
 *   states, then a boarding pass's footer image.
 * - The code on a literally white panel, at `BarcodeView`'s minimum sizes and narrower
 *   only where the face is, with its `altText` under it in black. A pass without a code
 *   ends in a short foot.
 *
 * Where the host leaves the height open, as a vertical scroll does, the face is laid
 * out at most 32,766 px tall, so no text of a pass's makes it taller than Compose can
 * lay out. Rows past that, the code panel last, are not drawn (ADR 0003, "a face and
 * a back have a tallest height"). The host gives the face a width of its own, never an
 * open one and never its intrinsic width (`SECURITY.md`, the app's controls).
 *
 * Of a pass's images the face draws the logo or the icon; a boarding pass's footer; a
 * generic pass's thumbnail; the strip of an event ticket, a store card or a coupon;
 * and, on an event ticket with no strip, its thumbnail and its background, which lies
 * soft behind the whole face (ADR 0003, face amendment). They decode as
 * `BoundedImage`'s do, at bounds the slot sets, the background in a fixed box of 18 x
 * 22 pixels, and a refusal reports to `onImageDecodeRejected`. They carry no content
 * description, nor do the route's rule and pictogram, which the kernel draws itself.
 * Every issuer string is drawn inside bidi isolates and cut near its own bounds, so
 * it reorders nothing beside it and is drawn over no other slot. Field values print as
 * `formatFieldValue` gives them for `locale`, the device's zone and `nowEpochMillis`.
 * `logoText` and a primary value are drawn in the host's display face where
 * `PassesTheme` has one and it draws the whole string ("Theming entry point", above).
 * TalkBack reads a field's label with its value, and the code as what it is ("QR code")
 * followed by its `altText`.
 *
 * An expired or voided pass is washed (ADR 0003, face amendment): the face takes the
 * host's wash ground and wash ink in place of the pass's colours, draws no background
 * image and its other images without their colours, and gives the first header
 * field's slot, or the header's end, to the kernel's label: "Expired" over the date,
 * or "Voided". The code panel and the badge are as on any face.
 */
@Composable
public fun PassFront(
    pass: Pass,
    signatureStatus: SignatureStatus,
    telemetry: UiTelemetryGuard,
    modifier: Modifier = Modifier,
    locale: PassLocale = PassLocale("en"),
    userLabel: String? = null,
    nowEpochMillis: Long = System.currentTimeMillis(),
    showSignatureBadge: Boolean = true,
    showExpiredOverlay: Boolean = true,
    imageCache: PassImageCache? = null,
)
```

What each optional parameter is for:

- `locale` picks the `pass.strings` table, the localized images and the value formats.
  The default is for tests and previews: a host passes the device's locale, or its user
  reads English labels whatever the system language.
- `userLabel` is the user's own name for the pass (ADR 0007). The face draws it over the
  signed name. A host that shows the label in a row of its own passes `null`.
- `nowEpochMillis` is the current time (`SECURITY.md`, the app's controls). It is a
  parameter so that tests and previews can fix the instant.
- `showSignatureBadge` and `showExpiredOverlay` are the two bounded opt-outs of ADR 0003
  D5, for a host that states that signal itself. Neither is ever set by signature status.
  A host that turns the badge off states the status in the words `signatureStatusWords`
  returns (below). With `showExpiredOverlay` off, an expired or voided pass is drawn
  unwashed and unlabelled, as a current one is.
- `imageCache` keeps what the face's own decodes produced or refused, so a face shown
  again draws its images in the first frame. A host that passes one clears it as
  `TRUST_CLAIMS.md` section 6 says, and an import surface passes none.

## Signature status words

Not a composable: the kernel's words for a pass's signature status, wherever a host
that shows no `PassFront` badge states the status in words: its own row, an import
surface, a notice that a save replaced a pass (`TRUST_CLAIMS.md` section 1). The host
passes the pass's own status and the user's locale, as it does to `PassFront`, never a
locale the pass supplies or one that varies with the status, and draws the result whole,
as one string. It never maps a status to words itself. English is the only language so
far, and any other locale gets it.

```kotlin
public fun signatureStatusWords(status: SignatureStatus, locale: PassLocale): String
```

## Pass back

```kotlin
/**
 * Renders the back of a pass: the list of `Pass.backFields`, with detected URLs,
 * phone numbers, and email addresses rendered as tappable affordances.
 *
 * Tapping such an affordance fires the matching callback with the parsed
 * [SecurityIntent]; passes-ui never invokes the host's outbound Intent directly. The
 * host's expected wiring is to display the corresponding confirmation sheet and call
 * `Intent.ACTION_VIEW` (or `ACTION_DIAL`, `ACTION_SENDTO`) only on confirm.
 *
 * Where the host leaves the height open, the back is laid out at most 131,071 px
 * tall; fields past that are not drawn. The host gives the back a width of its own,
 * never an open one and never its intrinsic width (`SECURITY.md`, the app's controls).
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
)
```

## Field values

Not a composable: the one text a field's value prints as. `PassFront` and `PassBack`
draw it, and a host that lists a pass's fields in its own rows calls it with the same
locale, the device's zone and the current time, so its rows print what the face prints.
It applies the field's `FieldValueStyle` on Android's ICU and never throws:

- Date keys apply to an ISO 8601 date-time with an offset, such as
  `2026-12-04T19:30-05:00`. It shows in `timeZoneId`, an IANA id such as
  `java.util.TimeZone.getDefault().id`, or as its own wall time when the field ignores
  time zones or the id is unknown; a long or full time then names no zone. A relative
  date counts days from `nowEpochMillis`.
- Number keys apply to a value written as a JSON number, quoted or not, with at most
  34 digits each side of the point. `currencyCode` wins over `numberStyle`.
- Any other value, and one that cannot be formatted, is looked up in `strings`
  (`Pass.resolveLocalizedStrings`). A formatted value is not.

On the back, a value its style formatted is not scanned for links: a host that links
values takes text and links together from `FieldLinkScanner.scanFieldValue`. Each
calling thread keeps up to 64 ICU formatters, so a host calls both from the main thread
or a small fixed pool.

```kotlin
public fun formatFieldValue(
    field: PassField,
    strings: LocalizedStrings,
    locale: PassLocale,
    timeZoneId: String,
    nowEpochMillis: Long,
): String
```

## Back-field link scanner

Public so consumers that render their own back-field layouts (no kernel `Surface`
card, flat rows on a host-owned gradient, etc.) can route through the canonical
detector instead of hand-rolling regex. The scanner returns spans whose intents
carry the *verbatim* substring from the field (no normalization, no scheme
injection), so a confirmation sheet built from a span shows the user exactly the
string that will leave the device. The trust contract (bidi-spoofing rejection,
RFC 3986 URL class, phone digit-count + adjacency hints, email shape) lives
entirely inside [FieldLinkScanner.scan], and `LinkSpan`'s constructor is
`internal`, so every span a consumer holds has been through that validation.
`copy(...)` on a scanner-produced span still works for styling needs.

`start` / `endExclusive` are UTF-16 char offsets into the field string passed to
`scan`, the same units `Regex`, `String.substring`, and `AnnotatedString` use.

`scanFieldValue` is the same for a whole field: the text `formatFieldValue` gives, and
its links, none when the field's style formatted the value. `PassBack` draws it, and a
host's own back-field rows call it with the same arguments so they link what the kernel
links.

```kotlin
public object FieldLinkScanner {
    public fun scan(fieldValue: String, source: SourceField): List<LinkSpan>

    public fun scanFieldValue(
        field: PassField,
        strings: LocalizedStrings,
        locale: PassLocale,
        timeZoneId: String,
        nowEpochMillis: Long,
        source: SourceField,
    ): ScannedFieldValue
}

public data class ScannedFieldValue internal constructor(
    public val text: String,
    public val links: List<LinkSpan>,
)

public data class LinkSpan internal constructor(
    public val start: Int,
    public val endExclusive: Int,
    public val intent: SecurityIntent,
)
```

## Barcode

```kotlin
/**
 * Renders [barcode] using ZXing. The composable enforces a minimum on-screen size
 * (240 dp x 240 dp for QR / Aztec; 320 dp x 96 dp for PDF417 / Code128) so the
 * barcode is reliably scannable at gate distance.
 *
 * `altText`, when present in the [Barcode], is rendered below the barcode for
 * accessibility and as a fallback for scanners that fail.
 *
 * A message that cannot be encoded as declared, or whose matrix is over 1,048,576
 * pixels, draws a blank of the minimum size, never an altered payload.
 */
@Composable
public fun BarcodeView(
    barcode: Barcode,
    modifier: Modifier = Modifier,
)
```

## Scannable code panel

For a host that draws a card's or a composite document's face itself. The panel is the
code and nothing around it: no card, no margin, no label, no provenance.

```kotlin
/**
 * [card]'s code on a literally white panel with its payload read back under it, for a
 * face the host draws. From the top:
 *
 * - The code, at `ScannableCardView`'s minimum sizes (240 dp square for QR and Aztec,
 *   320 x 80 dp for PDF417, 320 x 96 dp for the linear formats) and no larger; on a
 *   panel narrower than that it narrows and keeps its shape.
 * - The payload, verbatim, inside bidi isolates, in monospace painted black, on as
 *   many lines as it needs, unless `showReadback` is false. It is cut short of the
 *   code above it and at the panel's edge. A colour glyph in it, such as an emoji,
 *   keeps its own colours.
 *
 * The panel is as wide as it is given and as tall as what it holds. The host gives it
 * a bounded width and no height: a height bound shrinks the code and cuts the readback
 * at the panel's edge, so the panel belongs in a vertical scroll. The text takes the
 * host's type and no paint from it, and it cannot be selected, even inside a host's
 * `SelectionContainer`.
 *
 * TalkBack reads the panel as one item: what the code is ("QR code", "Aztec code",
 * "Barcode"), then the payload when it shows. The card's label is neither drawn nor
 * spoken; the host draws the name beside the panel. A code that cannot be encoded
 * leaves a described blank of the same size.
 */
@Composable
public fun ScannableCodePanel(
    card: ScannableCard,
    modifier: Modifier = Modifier,
    showReadback: Boolean = true,
)
```

For a composite document's code the host builds the card from the stored payload and
format through `ScannableCardInputValidator.validate`, as it does for
`ScannableCardView`, under a fixed label of its own: the panel draws no label, and the
card's label rule can refuse a document's display label. A payload the validator
refuses gets no panel. The validator trims the payload, so a decoded value with
surrounding whitespace is drawn without it. A host that shows the panel holds the
bounds of `docs/SCANNABLE_CARD_THREAT_MODEL.md`, C2, for a card, or of ADR 0005 D5.T
for a composite. Where it shows a code it draws no payload text of its own, on a
detail or scan surface or on a composite's import confirmation (the same threat
model, Threat 4).

## Security confirmation sheets

Each sheet displays the verbatim target string from its [SecurityIntent], the source
field's label and the issuer's `organizationName`, then a confirm button.
`emphasisStyle` chooses between the original `Container` layout and the
`DomainHero` layout; both display the verbatim target, fire the same telemetry, and
block dispatch on explicit confirm. See ADR 0003 D5.

```kotlin
public sealed interface B3EmphasisStyle {
    public data object Container : B3EmphasisStyle
    public data object DomainHero : B3EmphasisStyle
}

@Composable
public fun B3UrlConfirmSheet(
    intent: B3UrlIntent,
    passType: PassType,
    telemetry: UiTelemetryGuard,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    emphasisStyle: B3EmphasisStyle = B3EmphasisStyle.Container,
)

@Composable
public fun PhoneConfirmSheet(
    intent: PhoneIntent,
    passType: PassType,
    telemetry: UiTelemetryGuard,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    emphasisStyle: B3EmphasisStyle = B3EmphasisStyle.Container,
)

@Composable
public fun EmailConfirmSheet(
    intent: EmailIntent,
    passType: PassType,
    telemetry: UiTelemetryGuard,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    emphasisStyle: B3EmphasisStyle = B3EmphasisStyle.Container,
)
```

The sheets fire `telemetry.onSecuritySheetShown` on first composition,
`telemetry.onSecuritySheetConfirmed` on confirm tap, and
`telemetry.onSecuritySheetDismissed` on any other dismissal. Confirming closes the
sheet AND calls `onConfirm`; dismissal closes WITHOUT firing `onConfirm`.

## Create-time URI confirmation gate (byte-capable formats)

```kotlin
/**
 * Create-time URI-scheme confirmation gate for a `ScannableCard`. Shown by the
 * consumer's create flow between input validation and persistence whenever the
 * classified [QrPayloadKind] would auto-act on a future scanner phone. Cancel is
 * the focused, filled action; Confirm is the lower-emphasis text button - inverted
 * from B3UrlConfirmSheet by design. Payload renders verbatim, wrapped in FSI/PDI
 * via `isolated()`; crypto addresses (Bitcoin / Ethereum) render in full with
 * monospace + wrap so create-time transcription review can see every character.
 *
 * [QrPayloadKind.PlainText] short-circuits to no output, so callers can keep the
 * gate unconditional; [requiresCreateConfirmation] lets callers branch when they
 * want to skip the composable entirely.
 *
 * Fires `telemetry.onBarcodeCreateGateShown` on first composition (per non-PlainText
 * payload kind), `onBarcodeCreateGateConfirmed` on confirm tap, and
 * `onBarcodeCreateGateDismissed` on cancel tap or any sheet dismissal. The kind
 * dimension is the coarse [BarcodeCreateKind] family of the underlying payload; the
 * user-typed string never crosses the boundary, matching the PII discipline pinned
 * by `PublicApiSurfaceTest`.
 */
@Composable
public fun BarcodeCreateConfirmSheet(
    payloadKind: QrPayloadKind,
    telemetry: UiTelemetryGuard,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
)

/**
 * Returns `false` for [QrPayloadKind.PlainText] and for the 1D symbologies, which
 * no scanner auto-acts on. Consumer create flows branch on this to persist
 * directly without invoking the gate. [format] is a parameter rather than an
 * assumed `Qr` so that a roster member added later is a compile error here rather
 * than a gate that quietly stops covering a format (C4).
 */
public fun QrPayloadKind.requiresCreateConfirmation(format: ScannableFormat): Boolean

/**
 * Test tags for the two action buttons on `BarcodeCreateConfirmSheet`. Exposed
 * so per-arm focus and click assertions can target the buttons structurally
 * rather than by their localized labels.
 */
public object BarcodeCreateConfirmTestTags {
    public const val Cancel: String
    public const val Confirm: String
}
```

## Expired badge

```kotlin
/**
 * Renders the expired/voided scrim and pill for [state], from [ExpiredOverlayState.from].
 * The pill reads "Expired" with the date as [locale] writes it, or "Voided". It has no
 * `enabled` parameter. [PassFront] does not draw it: an expired pass's face is washed,
 * and the one host opt-out there is `showExpiredOverlay` (ADR 0003 D5).
 */
@Composable
public fun ExpiredOverlay(
    state: ExpiredOverlayState,
    modifier: Modifier = Modifier,
    locale: PassLocale = PassLocale("en"),
)

/**
 * The host's colours for an expired or voided pass: the wash `PassFront` draws, and the
 * overlay's pill and the strength of its black scrim. Construction throws unless the
 * wash ground and wash ink are opaque and at least 4.5 to one apart.
 */
public data class ExpiredBadgeStyle(
    public val pillBackground: ArgbColor,
    public val pillForeground: ArgbColor,
    public val scrimAlpha: Int,
    public val washGround: ArgbColor,
    public val washInk: ArgbColor,
)
```

## Bounded image

```kotlin
/**
 * A host's one path from pass image bytes, or a document's stored thumbnail, to pixels: a PNG decoded in Kotlin to at
 * most [bounds], kept in [cache] if given. A refusal draws nothing and reports to [telemetry].
 */
@Composable
public fun BoundedImage(
    bytes: ImageBytes,
    contentDescription: String?,
    telemetry: UiTelemetryGuard,
    modifier: Modifier = Modifier,
    bounds: ImageRenderBounds = ImageRenderBounds.Default,
    cache: PassImageCache? = null,
)

/**
 * What [BoundedImage] and `PassFront` decoded or refused, up to [maxBytes] of pixels and image bytes; only clearing
 * is public. Hoist one per list or detail screen; clear it after the composition that drops a deleted item.
 */
public class PassImageCache(maxBytes: Int = DEFAULT_MAX_BYTES) {
    public fun clear()

    public companion object {
        public const val DEFAULT_MAX_BYTES: Int = 32 * 1024 * 1024
    }
}
```

## What must not change

These signature properties are the trust-claim interface. Changing any of them is a
security-policy edit, not a refactor:

1. `onUrlIntent`, `onPhoneIntent`, `onEmailIntent` on `PassBack` are NOT defaulted to
   no-op. The host must supply them explicitly. This forces a conversation if a
   future host author "forgets" to wire confirmation sheets.
2. `ExpiredOverlay` has no `enabled` / `suppress` parameter. On `PassFront` the state
   comes only from `ExpiredOverlayState.from`; `showExpiredOverlay = false` is the
   single bounded host opt-out (ADR 0003 D5, TRUST_CLAIMS section 5), and the state
   assumes the current time as `nowEpochMillis` (`SECURITY.md`, the app's controls).
   `ExpiredBadgeStyle`'s wash ground and wash ink have no default and are refused
   unless opaque and 4.5 to one apart, so no theme puts the wash ink under 4.5 to one
   on the wash ground.
3. The signature badge has no suppress parameter other than
   `PassFront.showSignatureBadge`, the single bounded host opt-out, after which the
   host states the band in the words `signatureStatusWords` returns (ADR 0003 D5);
   `onPassRendered(type, band)` fires either way and the color comes from
   `PassesSemantics.signatureBadge`. `signatureStatusWords` takes a `SignatureStatus`
   and a locale, with no overload and no default, and no other public function returns
   the words.
4. `BoundedImage` has no nullable `bounds` and no parameter that reaches the source
   ceiling. `bounds` sets only the size of the bitmap produced: a larger
   `ImageRenderBounds(...)` yields a larger bitmap, never one larger than its source.
   `cache` holds only what the kernel's own decodes produced or refused: `PassImageCache`
   has no public API (its other members are Kotlin `internal`) to put a bitmap in,
   take one out or change a limit, and no parameter hands `BoundedImage` pixels.
   `PassFront.imageCache` is the same cache under the same rule: no parameter hands the
   face a bitmap, turns its images off or chooses which draw. `BoundedImage` is the only
   public function here that takes `ImageBytes`.
5. The security confirmation sheets do not accept a "skip confirmation" parameter.
   The host's outbound `Intent` fires only on user confirm.
6. `BarcodeCreateConfirmSheet` does not accept a `skipConfirmation`, per-arm
   silence flag, or "auto-confirm safe arms" toggle. PlainText is the only arm
   that short-circuits the gate, and that branch lives in the composable, not
   in a caller-visible parameter.
7. `ScannableCodePanel` takes a `ScannableCard` and never a raw payload, so its
   readback draws only what the validator passed. It has no colour parameter, and its
   text takes the host's type but no paint from it and cannot be selected: the panel
   is white and its text painted black, a colour glyph in the payload aside.
   `showReadback` hides the payload text and nothing else; the readback states
   no claim, so turning it off suppresses none
   (`docs/SCANNABLE_CARD_THREAT_MODEL.md`, Threat 4). No parameter hides the code.
   What a host's own `modifier` draws over or says about the panel is outside this, as
   on every composable here.
