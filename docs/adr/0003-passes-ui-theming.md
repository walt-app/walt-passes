# ADR 0003: passes-ui theming and security composables

- Status: Accepted
- Decision context: `decision-wlt-0tn-q3-2` (in-app B3 confirmation), `decision-wlt-0tn-q5` (library shape), in [`docs/brainstorm-decisions.md`](../brainstorm-decisions.md)

## Context

`passes-ui` is the Android + Compose surface the host wallet calls to render passes and mediate the security-confirmation dialogs that pass-embedded URLs, phone numbers and email addresses require. This ADR fixes the theming contract the host supplies, the composable signatures the host calls, and the trust-claim-bearing flows. `COMPOSABLE_SIGNATURES.md` holds the API shape and `TRUST_CLAIMS.md` the surfaces.

## Decisions

### D1. The host's MaterialTheme is the source of truth for color and typography

`passes-ui` declares no brand palette, typography scale or font family. It reads the host's `MaterialTheme.colorScheme`, `MaterialTheme.typography` and `MaterialTheme.shapes` at composition time. A parallel theming contract that the host populates was rejected:

- **Single source of truth.** The host theme is the only place a designer changes a brand color; a parallel contract is a drift surface where `passes-ui` could be styled inconsistently with the rest of the wallet.
- **Material3-native.** The host already builds on M3, so `passes-ui` composables read `MaterialTheme.colorScheme.surface` like every other Compose surface, with no translation layer.
- **Review value.** A reader auditing this repository sees composables that read `MaterialTheme.X`; duplicating tokens here would force them to verify a copy is in sync.

### D2. `PassesSemantics` adds the slots M3 does not name

A small set of `passes-ui`-specific slots have no Material3 analogue. They are
expressed as a `PassesSemantics` data class and threaded through composition via
a single `LocalPassesSemantics` provided at `PassesTheme(...)` scope:

- `signatureBadge`: per-`SignatureStatusKind` foreground / background pair for
  the trust badge `PassFront` draws unless the host turns it off (D5).
- `expiredBadge`: the wash ground and wash ink `PassFront` draws an expired or
  voided pass in, and the pill foreground / background and scrim alpha of the
  standalone expired / voided overlay.
- `securitySheet`: emphasis, body, confirm, cancel slots for the URL / phone /
  email confirmation sheets, explicitly distinct from chrome dialogs so the
  user does not muscle-memory through.

Color values are packed ARGB integers (`ArgbColor(0xAARRGGBB)`, in `passes-ui-core`), matching `passes-core`'s `ColorValue.rgb` shape with an alpha channel. Compose-side conversion is a one-line `Color(argb.argb.toLong())` at the API boundary. The contract type stays primitive so the JVM `PublicApiSurfaceTest` exercises the whole shape without a device.

### D3. The host MUST scope passes-ui composables in `PassesTheme(semantics) { ... }`

There is no fallback default for `LocalPassesSemantics`. Reading it outside a `PassesTheme` scope throws `IllegalStateException` at first composition.

Why fail-fast: a silent default produces a "looks fine in dev, wrong in prod" hazard where the trust badge renders in a neutral the host did not approve.

### D4. Pass colors override the theme on the pass surface only

The PKPASS spec lets each pass declare its own `foregroundColor`,
`backgroundColor`, and `labelColor` (already surfaced as `PassColors` in
`passes-core`). On the pass surface itself, those colors override the host's
`MaterialTheme.colorScheme.surface` / `onSurface`. Off the pass, wallet list
chrome, bottom sheets, expired overlay, security confirmation sheets, the host
theme is authoritative. An expired or voided pass's face takes the host's wash
colours and none of the pass's (face amendment, "Expired and voided"). In a
consumer's own list only the pass tile takes a pass color, and only
`backgroundColor` (addendum below); the rest of the item is list chrome.

Why scoped: a pass-supplied color does not get to recolor a security confirmation sheet; letting the pass influence them opens an "adversarial pass darkens cancel button into invisibility" attack.

The override is implemented by reading `Pass.colors` inside `PassFront` and
applying it to the pass-front composable's local surface, not by mutating
`MaterialTheme.colorScheme`. Composables outside `PassFront` (the security
sheet family) read `MaterialTheme.colorScheme` and `LocalPassesSemantics`
directly and ignore `Pass.colors` entirely.

### D5. Trust-claim composables have no off switch

Five composable surfaces are trust-claim-bearing: the signature trust badge,
the expired/voided state (the wash and its label on `PassFront`, and the
standalone overlay), the URL confirmation sheet, the phone confirmation
sheet, and the email confirmation sheet. Their public composable signatures
deliberately omit the parameters that would let a caller suppress them:

- `PassFront` does not accept `expiredOverlay: ExpiredOverlayState`. The state
  is computed inside the composable from `Pass.expirationDate`, `Pass.voided`,
  and a `nowEpochMillis` parameter, which the host must set to the current time
  (`SECURITY.md`, the app's controls). It stays a parameter so tests and previews
  can fix the instant, and the kernel cannot tell a fixed instant from a stale one.
  Apart from that clock and the bounded opt-in below, there is no API path that
  lets a host display an expired pass as not-expired.
- `B3UrlConfirmSheet`, `PhoneConfirmSheet`, `EmailConfirmSheet` do not accept a
  `skipConfirmation: Boolean` shortcut. The host's outbound `Intent` fires
  inside `onConfirm`, which the user's tap is the only thing that calls.
- `BoundedImage` does not accept `bounds: ImageRenderBounds? = null`, and no
  parameter reaches its source ceiling. `bounds` sets only the size of the bitmap
  produced, so an `ImageRenderBounds(...)` above the default is a visible signal at
  the call site and still never yields a bitmap larger than its source.
- `PassBack` does not default the `onUrlIntent` / `onPhoneIntent` /
  `onEmailIntent` callbacks. The host must wire all three; missing any one is
  a compile error, not a runtime no-op.

#### Bounded opt-ins for cross-chrome disclosure

Two cases admit a single opt-in boolean each: the host discloses the same signal in its own chrome and the kernel chrome would double-label the user, or, for the band, the host states it in its Details section so that the face carries no kernel pill over the issuer's design. Both are explicit, non-default, and pinned in `ComposableSurfaceLockTest` so they cannot grow without review:

- `PassFront.showSignatureBadge: Boolean = true`. `false` suppresses the pill but not the `onPassRendered(type, band)` telemetry; the band is still derived and recorded. The host then states the band itself, in words on the same screen: pass artwork can depict a chip or mark, so neither alone discloses it. The words are the kernel's: the host draws what `signatureStatusWords` returns for the status and the user's locale, and never maps the status to words of its own. On a stored pass's detail surface, `SCANNABLE_CARD_THREAT_MODEL.md`'s signature status concession sets the words and the host's bounds, and lets the kernel's words sit in a collapsed Details section beside this face; on an import surface they show without interaction. On a stored pass's detail surface a host never sets the boolean, or picks the surface that shows the pass, by signature status; import confirms may differ by status when each states the status in words without interaction, and no pass is routed by status to a save path that states none. A host that opts out without that statement breaches the contract; review at the call site.
- `PassFront.showExpiredOverlay: Boolean = true`. `false` removes the wash and its label only, so the face draws as a current pass's does; the underlying `Pass.expirationDate` / `voided` data is unchanged, the `ExpiredOverlay` composable stays non-suppressible if a host calls it directly, and no API *displays* an arbitrary expiry state. For surfaces where a sibling host eyebrow and pill already present the same status.

`B3UrlConfirmSheet`, `PhoneConfirmSheet` and `EmailConfirmSheet` take `emphasisStyle: B3EmphasisStyle = Container`, a pure layout switch, not a suppression. `Container` and `DomainHero` both render the verbatim target on-screen, fire the same telemetry on the same gestures and block dispatch on an explicit confirm tap. The split exists so the verbatim target does not visually equate with the issuer Verified band on hosts that surface both.

`ScannableCodePanel` takes `showReadback: Boolean = true`. It is not a third bounded opt-in, because the payload readback is not one of the trust-claim surfaces above: it states no provenance and no status, and `ScannableCardView` already draws a code alone. So `false` draws less and states nothing different, and it reaches neither the code, the panel's white nor the ink. `SCANNABLE_CARD_THREAT_MODEL.md`, Threat 4, holds the reasoning and what the host owes in return. `ComposableSurfaceLockTest` pins the panel to three parameters, their types and one overload.

#### What is still forbidden

Removing or weakening any non-opt-out property above is a deliberate
security-policy edit, not a refactor. The bounded opt-ins do NOT open the door
to:

- `PassFront(.., signatureBand: SignatureBand = ...)` or any path that lets a
  host *display* a band different from what `signatureStatus.toBand()` produces.
- An overload of `signatureStatusWords` that takes a `SignatureBand` or words of the
  host's, a default for its locale, or another public function that returns status
  words: one function gives them, from the status alone.
- `PassFront(.., expiredOverlay: ExpiredOverlayState = ...)` or any path that
  lets a host *display* an expiry state different from
  `ExpiredOverlayState.from(pass, nowEpochMillis)`.
- A `skipConfirmation: Boolean` on the security sheets.
- A `PassFront` parameter that turns pass images off or chooses which of them draw, apart
  from `showExpiredOverlay` restoring the unwashed face of an expired or voided pass.
- An overload of `ExpiredOverlay` or `BoundedImage` that elides the existing
  shape.

`ComposableSurfaceLockTest` pins the user-visible parameter count of each
surface's widest overload (`PassFront`'s is ten), so adding a parameter fails the
lock. It forbids a second overload of `BoundedImage`, but not of `PassFront` or
`ExpiredOverlay`; review enforces those. `SignatureStatusWordsTest` pins
`signatureStatusWords` to one function of a status and a locale, and its source
scan finds no other function, property or type of that name in the module;
review refuses one under another name.

### D6. Telemetry follows the `TelemetryGuard` discipline

`UiTelemetryGuard` mirrors the structural-PII-prevention pattern of `TelemetryGuard` and `StorageTelemetryGuard`: every event method takes enums (`PassType`, `SignatureBand`, `SecurityIntentKind`, `ImageDecodeRejection`, `ParseFailureKind`, `BarcodeCreateKind`) and primitives only, never a `String`, `Pass` or `PassField`. `PublicApiSurfaceTest` fails if a free-form `String` parameter is added to an event method.

Events and the signal each carries:

- `onPassRendered(type, signatureBand)`: baseline.
- `onPassBackOpened(type)`: pass-back-tap rate.
- `onSecuritySheetShown` / `Confirmed` / `Dismissed(intentKind, type)`: shown is the denominator, confirmed and dismissed the numerators. A spike in dismissals is the phishing signal: users open the sheet and bail.
- `onImageDecodeRejected(reason)`: refused-image rate, one event each time a `BoundedImage`, or a `PassFront` image slot, showing a refused image starts or restarts its decode effect and gets the refusal, decoded or taken from a `PassImageCache`. A face whose logo and icon are both refused reports both. An image that is only larger than its bounds is downsampled and fires nothing, so a spike means images in the wild that are not PNG, malformed or over their ceiling.
- `onImportConfirmShown` / `Confirmed` / `Dismissed(type, band)`, `onImportRejected(kind)`, and `onBarcodeCreateGateShown` / `Confirmed` / `Dismissed(kind)`: the import-confirm and barcode-create gates.

`NoopUiTelemetryGuard` is provided for hosts that have not wired a guard.

### D7. Contract types are pure Kotlin so the lock tests run on the JVM

Theming data classes, security intents, image bounds, the expired-state ADT and the telemetry interface are plain Kotlin types. `PublicApiSurfaceTest` and `ComposableSurfaceLockTest` pin their shape on the JVM CI host without an Android device.

## Consequences

- A reader can verify the trust-claim surface from `TRUST_CLAIMS.md` (what the surfaces are), `COMPOSABLE_SIGNATURES.md` (the API shape) and this ADR (why each shape is fixed).
- `BoundedImage` decodes with `passes-core`'s Kotlin `PngDecoder`, not a platform codec or Coil's loader ("Amendment to D5: `BoundedImage` decodes in Kotlin").

## Open questions

- Accessibility: every composable takes a `contentDescription: String?` where applicable, and the trust badge, expired pill and barcode altText must pass non-null descriptions. Accessibility-test coverage is incomplete.

## Addendum: class color on any item, issuer color on `PassFront` and the pass tile, palette tint on a pass tile without it (D4)

An item's color has three sources and none depends on signature status. A consumer may color any item by artifact class and let the user reassign it; `PassFront` and a pass tile may instead take colors the pass file declares; and a pass tile without the file's background color may take a palette tint: a color from the fixed palette the consumer draws its class and user colors from, a deterministic function of the file's `serialNumber` and `organizationName`, as the file states them, and of no other input (`SCANNABLE_CARD_THREAT_MODEL.md`, "colour carries no trust meaning").

- **D4's scope rule covers a consumer's list.** `Pass.colors` overrides the theme on `PassFront`. In a consumer's list, the pass tile of a pkpass item may show one image from the pass file on `Pass.colors.background` (without one, on the item's class color or a palette tint), and no other pass color reaches the item (`SCANNABLE_CARD_THREAT_MODEL.md`, consumer list concession, condition 4). The pass mark, the item's text and its controls sit outside the pass tile in the host theme, so a pass-supplied color cannot hide the mark or restyle host text. A consumer that renders its own pass faces applies no pass color outside a pass tile; one that composes `PassFront` gets D4's behavior.
- **Pass colors are the same for every signature status.** They are read from the pass file alone. No item color, face tint or pass tile color is chosen or varied by signature status, verification outcome or signing identity. None is chosen or varied by an identity the pass file claims, except a palette tint on that pass's pass tile, which spreads one claimed issuer's passes over the palette by serial number so that no host color belongs to an issuer. The trust badge's `signatureBadge` colors (D2) are the one status-keyed color and stay on the badge.
- **Class colors reach kernel surfaces as consumer-supplied tints.** `ScannableCardScreen(faceTint)` and `DocumentView(faceTint)` take an already-constructed `Color`; the kernel stores none, parses none and infers nothing from one. Ink on a tinted face is derived from the tint's luminance (`inkOn`), pinned at 4.5:1 or better, so an opaque consumer color cannot render the label or the payload readback illegible; a translucent one composites over host paint the kernel cannot see.
- **The security-sheet family is untouched.** `B3UrlConfirmSheet`, `PhoneConfirmSheet` and `EmailConfirmSheet` read `MaterialTheme.colorScheme` and `LocalPassesSemantics` only. They take no tint parameter and must not: the attack D4 names applies verbatim to a user- or consumer-chosen color.
- **Color carries no trust meaning.** See `SCANNABLE_CARD_THREAT_MODEL.md` ("colour carries no trust meaning") and ADR 0005 D1.C.

Tests: `ScannableCardTrustSurfaceTest` (`inkOnClearsWcagAaAgainstEveryTintIncludingTheWorstCase`; a tint cannot suppress the label or payload; the code panel is literally white) and `ComposableSurfaceLockTest` (parameter-count locks on the three security sheets: adding a tint breaks the count, but swapping one of the six parameters for a color would not, so a reviewer reads the enumeration in each test's comment).

## Amendment to D5: `BoundedImage` downsamples to its bounds

`BoundedImage` first refused any image over 1920 px on a side or 4 MP, while the parser admits images up to 4096 x 4096 px of area, so an image could import and then never draw. `ImageRenderBounds` is now the output box only: a larger source is decoded at a whole-number division of its size that fits the box. The refusal moved to a fixed source ceiling of 4096 x 4096 px of area, equal to the parser's default cap, which `BoundedImage` applies from the header and no parameter raises.

Trade-off: the largest source the in-process decode accepts rose from 1920 x 1920 (3.7 MP) to 16.7 MP. The bitmap produced at the default bounds is no larger than before, and the whole-number division keeps the decoder from scaling down a full-size bitmap to produce it. What the codec itself buffers is the residual risk `TRUST_CLAIMS.md` section 6 states.

## Amendment to D5: `BoundedImage` decodes PNG only

Pass images are PNG by the format's contract, and `BoundedImage` holds them to it. It reads the PNG signature and IHDR chunk from the bytes first (`passes-core`'s `PngHeader`) and refuses anything else as `ImageDecodeRejection.NotPng` before the platform decoder is called; the decode is refused again unless the decoder reports `image/png`. A refused image is not decoded at all.

An interlaced PNG has a lower source ceiling, 1920 x 1920 px of area, because the platform codec holds an interlaced image whole at any output size. This reopens the "imports, then never draws" gap for one case: the parser admits an interlaced PNG up to its 4096 x 4096 default, and `BoundedImage` refuses it above 1920 x 1920 as `ExceedsArea`. Pass images at the sizes the format calls for are far below either.

Trade-off: a pass whose images are JPEG or another format under a `.png` name drew them before and draws nothing now. The parser leaves such an image out of a newly parsed pass (ADR 0001 addendum), so a consumer falls back as for a missing image; a row stored earlier still holds the bytes, and a consumer that wants the same fallback there tests them with `PngHeader.read`.

## Amendment to D5: `BoundedImage` decodes the picture chunks only

The platform PNG reader does work for chunks that draw nothing. Measured on API 34 and 36, it holds a text chunk for the whole decode, inflated when it is compressed, before or after the image data, and on API 36 it decodes a gain map carried in a PNG. The header checks bound pixels, not that work. So `BoundedImage` gives the platform decoder a copy built by `passes-core`'s `PngPicture`, holding IHDR, then sRGB, gAMA, cHRM, iCCP, PLTE and tRNS ahead of the image data, every IDAT and an empty IEND. Each of those kinds is decided by its first chunk alone, kept when its length is within the range the format sets for the kind and left out otherwise. Every other chunk is left out, with no list of chunks to refuse: a chunk the platform starts reading in a later release is left out too.

A filter was chosen over a refusal because design tools write text, XMP and EXIF chunks into ordinary images, and refusing those would stop real pass images from drawing. The colour chunks are kept because dropping them changes how a correctly tagged image is drawn. A colour profile is the one kept chunk besides the image data that is compressed, so it is inflated into a scratch buffer and kept only when its chunk is at most 263,168 bytes and holds one whole stream, with nothing after it, of at most 262,144 bytes that opens with its own inflated length, as an ICC profile does. One that is larger, unreadable or declares another length is left out, and the image draws from the colour chunks that remain.

Trade-offs. Nothing a left-out chunk says is applied: an EXIF orientation, a gain map, a `cICP` colour description. A file the PNG format calls invalid can draw: one cut at a chunk boundary is given its IEND, image data split by other chunks is joined, and a second header, an unknown critical chunk or a chunk left out for its length does not reach the codec to fail there. The pixels are the file's own either way. Each decode holds up to two more copies of the image's bytes while it builds the picture. A PNG that ends inside a chunk is `Malformed` from its bytes and never reaches the codec. The stored bytes stay as imported, since the manifest hashes cover them, so the filter runs at each display and not at import.

The isolated decodes (`passes-barcode`, `passes-image`) do not apply it. They accept other containers as well, and what a file costs there is spent inside a sandbox whose exhaustion or death the host reads as a rejection.

## Amendment to D5: `BoundedImage` decodes in Kotlin

The platform PNG reader is native code in the app process, and a pass image is the easiest hostile input to deliver, since an unsigned pass imports. The [November 2026 Android security bulletin](https://source.android.com/docs/security/bulletin/2026/2026-11-01) lists CVE-2026-58936 as a critical remote code execution in the System component, fixed for the versions it covers, Android 14 to 17. Public reports place it in libpng's tRNS handling, a chunk the filter above keeps; whether a crafted file reaches it through the platform's PNG decode was not established. So pass images no longer reach that reader. `BoundedImage` decodes with `passes-core`'s `PngDecoder`, a decoder written in Kotlin for every colour type, bit depth and interlace the format allows, and builds the bitmap from the premultiplied RGBA it returns. A bug in the decoder is a refusal, a wrong picture, or time and memory within its caps, not memory corruption. `passes-ui` no longer depends on `passes-image-decode`.

This replaces parts of the three amendments above. The second check against the type the platform reports is gone, as no platform decode runs to report one. The interlaced ceiling is gone: the decoder holds its output and two source rows whatever the interlace, so the one 4096 x 4096 ceiling applies, and an interlaced PNG the parser admits now draws. `PngPicture` is gone; the decoder reads the same chunk kinds itself, up to the end of the image data and nothing after it. A side over 65,535 px is refused as well, which bounds a row's buffer.

Alternatives weighed. Decoding pass images in the isolated image sandbox at display costs an IPC on each cache miss and a binding held while a list shows. Decoding them there once at import takes a storage change, a backfill of stored passes and a change at every intake door, and the app process would still run the platform reader on the PNG the kernel re-encodes. Both keep the residual a compromised worker leaves (`SECURITY.md`, Known residuals). Keeping the platform decode as an accepted residual leaves the reader above exposed on the Android versions that never get its fix. PassKit images are PNG by the format's contract, so one decoder for one fixed format costs less than either sandbox route.

Trade-offs. A colour profile is read in Kotlin as a matrix and one tone curve, the shape of RGB display profiles, and handed to the platform as numbers; a profile of another shape is passed over, and a tone curve stored as a table is read as sRGB's. Numbers no display has, such as a matrix that does not map white to D50, a colorant with no luminance or a gamma at or below 0, are passed over too, so they never reach the platform's colour code. 16-bit samples are rounded to 8 bits, where the platform gave a 16-bit PNG a half-float bitmap on API 34 and up. The bitmap is in memory, not a hardware bitmap. A decode takes longer: measured on arm64 emulators running the debug test build, for 8-bit images up to 1.3 times the platform's time on API 28 and up to 2.2 times on API 34, where a 4096 x 4096 8-bit image took 68 ms against 31; the slowest case measured, 16-bit RGBA with zero-filled rows under the Paeth filter, took 1.0 s against 0.3 non-interlaced and 1.3 s against 0.8 interlaced on API 34, and 1.5 s against 1.1 and 1.3 s against 2.5 on API 28. The platform's zlib still inflates the image data in the app process, as it inflates every archive entry (`SECURITY.md`, Known residuals).

## Amendment to D5: `BoundedImage` reuses decodes through a cache the host holds

A list that draws one pass image per row ran every image through a fresh decode each time its row came into view: the row was blank for the decode, nothing limited how many decodes ran together, and a refused image was decoded again on every bind. Measured on an API 34 emulator, twelve interlaced 16-bit images decoding together peaked at about 400 MB of codec buffers.

`BoundedImage` takes an optional `PassImageCache`, which the host constructs, hoists to the list and can clear, and through its public API nothing else. `BoundedImage` reads it while composing, so a cached image draws in the first frame, and stores into it on the decode thread, so a decode that has started is kept when its row leaves; a clear since the row asked drops it instead. Entries are keyed by the image bytes and the bounds and evicted least recently used against a byte budget counting pixels and image bytes. The first result kept for a key wins, so rows decoding the same image at the same moment share one bitmap. A refusal is cached too, so it is not decoded again, but it is still reported each time a row shows it (D6): a host may draw its own fallback from that event, and deduplicates it if it wants a count per image. An evicted bitmap is not recycled, since a row on screen may still draw it. Separately, at most two pass image decodes run at once in the process, with or without a cache, which held that peak to 75 MB.

The shape follows `PdfThumbnailCache` in `passes-document-ui`: the cache is the host's to scope and size, while every decode and every limit stays in the kernel. A cache inside `BoundedImage` alone would keep issuer pixels for the life of the process with no budget or clear the host controls. Handing the host a bitmap or painter to cache would let decoded pixels reach whatever the host draws with them. A kernel pass tile could own the cache later; it would still need one at list scope, so nothing here waits on it.

Trade-offs. Image bytes and decoded pixels stay in memory while cached, also after their pass is deleted, so a host that keeps a cache clears it after the composition that drops a deleted pass's row (an app-held control in `SECURITY.md`); nothing is written to disk. The key is the content of the bytes, so each entry into composition hashes them once on the main thread, and a hit through another `ImageBytes` instance compares them there too. Rows that miss together each decode, and all but the first result are dropped. A refusal is not retried while cached, `Other` included. Two images decoding at once is a cap, not a queue order: a long decode delays the rows behind it.

## Amendment to D1, D2, D4 and D5: `PassFront` draws the issuer's face

`PassFront` has drawn a pass's colours and text with no images, one layout shared by coupon, store card and generic, and a black scrim over an expired or voided pass. A host detail screen that shows a pass as its issuer laid it out needs the images, a layout per style, the code on a white panel and an expired state that leaves the face readable. This amendment sets the policy ahead of the code. Each part lands with its own change, and until it does, `TRUST_CLAIMS.md`, `COMPOSABLE_SIGNATURES.md` and `SECURITY.md` describe what ships. The change that brings the images also rewrites what those, `BoundedImage`'s documentation and D6's `onImageDecodeRejected` text say about the one path from image bytes to pixels. The badge-off duties under "Residual risk" and "Consequences" below now stand in D5's `showSignatureBadge` text, and the statement of the band in `SECURITY.md`'s app-held controls.

Out of scope: `attributedValue` markup (a field value stays plain text, and its links go through `FieldLinkScanner` and the confirmation sheets), and any change to the source ceiling or the decoder.

### What the face reads from `passes-core`

When this amendment was written, `Pass` carried no `logoText`, no `transitType`, no localized images and no value styles, and nothing picked an image variant by density. All have since landed (ADR 0001, "Addendum: what a pass's face reads" and "Addendum: a field's formatting keys"; ADR 0002, the addenda on what they add at rest):

- `logoText` and `transitType` are parser additions under ADR 0001's caps: `logoText` at the cap for names, drawn bidi-isolated like every issuer string on the face; an unknown `transitType` reads as a generic one.
- The density pick is `Pass.pickImage`, over the role variants the parser keeps.
- Localized images are issuer input held to the same PNG test, pixel cap and per-archive caps as top-level images, and stored in a table of their own. `pickImage` chooses between them and the top-level images, a top-level image first, so the face draws what it returns.
- Value styles are parsed into `PassField.valueStyle` and applied by one formatter in this module, below.

### Field values print through one formatter

`formatFieldValue(field, strings, locale, timeZoneId, nowEpochMillis)` is the one text a field's value prints as. `PassFront` and `PassBack` draw it, and a host that lists fields in its own rows calls it with the same arguments, so the face and the rows agree.

- It runs on Android's ICU, the library behind PassKit's formatters, because only ICU has the locale data for relative days ("Today", "Übermorgen") and spelled-out numbers. `passes-core` keeps the model and stays free of it. Output follows the device's ICU version, so the kernel's tests pin Robolectric's ICU and compare the face with the formatter, never with a literal from another platform.
- Date keys apply to an ISO 8601 date-time with an offset. A date shows in the device's zone, or in the value's own offset when `ignoresTimeZone` is set or the zone id is unknown. In its own offset it is drawn as its wall time in GMT, so a long or full time style prints as medium there: no zone name, and in some locales a shorter time. A relative date counts days in the zone it shows in, from the caller's `nowEpochMillis` (`PassFront`'s own; `PassBack` reads the clock once while it is composed), as far as the locale has a word, and otherwise shows the date.
- Number keys apply to a value written as a JSON number, quoted or not, of at most 34 digits each side of the point; `currencyCode` wins over `numberStyle`, so an amount never loses its currency.
- Anything else, a date alone, a time with no offset, a number past the bound, a value over 64 characters, prints as `pass.strings` gives it. The formatter never throws.

What reaches the screen from a formatted value is ICU's text for a number or an instant the kernel parsed; the only issuer characters in it are a currency code's three ASCII letters. On the back such a value is therefore not scanned for links: a short Swedish date reads `2026-12-05`, which the scanner would otherwise offer to dial. Stated values, ISO dates included, are scanned as before. `FieldLinkScanner.scanFieldValue` returns the text and its links together, so a host that lists back fields in its own rows applies the same rule without deciding it.

ICU formatters take milliseconds to build, so each thread keeps its last 64: every format one locale can ask for, in the device's zone and in GMT. Only a pass's currency codes can vary without bound, and a pass keeps at most four (ADR 0001, "Addendum: a field's formatting keys"), so a pass cannot make each field build a format. On an API 34 emulator running a debug build, a cached call cost 0.2 to 1.1 ms and a new currency code 3.7 ms (`FieldValueFormatInstrumentedTest` logs the figures). Before the zone left the key, a pass that gave each field its own offset made each one cost about 10 ms. A pass can still hold thousands of styled back fields, and `PassBack` formats every one it composes, at the cached cost; that adds to the cost ADR 0001 notes for a detail view that composes every field.

### Images

`PassFront` draws pass images itself, through the decode `BoundedImage` uses and no other.

- **One decode.** Every image goes through `passes-core`'s `PngDecoder` by the same function, `PassImageCache` and two-at-once cap as `BoundedImage`, under the limits of `TRUST_CLAIMS.md` section 6, unchanged: PNG only, the picture chunks only, the 4096 x 4096 source ceiling, and an output inside its bounds. The bounds come from the slot the image fills at the screen's density, twice its pixels so that an image decoded at a whole-number division still covers the slot, and never above `ImageRenderBounds.Default`. They are fixed per slot, not measured, since the bounds are part of the cache key. The background alone decodes in a fixed box of pixels far under its slot ("Event ticket, store card and coupon", below).
- **Roles per style.** The face draws the roles PassKit's front layout gives each style: the logo on every style, the footer on a boarding pass, the strip on a coupon, a store card and an event ticket, the thumbnail on a generic pass, and on an event ticket with no strip, the background and the thumbnail. The icon, which PassKit shows only off the pass, takes the logo's slot when the pass has no logo or its logo is refused. With neither, the slot shows a letter tile: the first letter or digit of the signed `organizationName` after `pass.strings`, in the face's ink on its ground, never a colour derived from the name (`SCANNABLE_CARD_THREAT_MODEL.md`, colour concession). Whatever comes before that letter is passed over, a symbol or an emoji included, since an emoji draws in colours of its own; a name with no letter or digit leaves the tile empty. A role the style does not draw is never decoded. Each role draws one image, the variant the density pick chooses.
- **An internal drawing path.** The face draws its images through an internal composable in `passes-ui` over the same decode, not a second public overload of `BoundedImage`, which D5 forbids. `BoundedImage`'s locked parameters take no colour filter, which the wash's desaturation needs, and reach a cropped fill only by oversizing and clipping their frame. A strip fills its slot's width and a background fills the face, cropped and never stretched. Crop, alignment and desaturation apply when the decoded bitmap is drawn, so the cache still holds only what the decode produced or refused.
- **Blur on decoded pixels.** The background is blurred after the decode, with no other decoder: it decodes at bounds well under its slot and is drawn scaled up with filtering, which softens it at every API level the kernel supports. A platform render effect from API 31 was weighed and left out ("Event ticket, store card and coupon", below). Nothing but the decode reads image bytes.
- **Clipped.** Every image is clipped to its slot, and the face's shape clips everything the face draws, so no pixel from a pass image, or derived from one, reaches outside `PassFront`. A slot takes no size from decoded pixels: an image is measured at the size its slot fixed and at none on an axis the slot left open, so a strip or a footer, whose width is the face's, is not drawn in a host that gives the face no width bound.
- **The same for every signature status.** Which images draw, and how, depends on the pass file, the locale, the screen's density and the pass's expired state alone (the wash, below). None is shown, withheld, chosen or varied by signature status, verification outcome or signing identity (addendum above). No parameter turns images off, since a host could set it by status. The one parameter that changes them is `showExpiredOverlay`, which on an expired or voided pass draws the unwashed face; a host never sets it by signature status (D5's bounded opt-in).
- **A refusal draws nothing in its place.** Apart from the logo's fallback above, a refused image leaves its slot empty at the size the layout gives it, so nothing else on the face moves, and it reports to `onImageDecodeRejected` as `BoundedImage` does.
- **Silent to TalkBack.** The face's images carry no content description; the face speaks its text.

### What issuer content cannot take

The face is the issuer's: its colours, text and images can depict anything, a badge, a seal, a code or host chrome included. Four things on it are the kernel's:

- the signature badge, when shown, in `PassesSemantics.signatureBadge` colours;
- the line with the signed `organizationName` (next section), in the pass's label colour on the pass's ground, on its background image where an event ticket draws one, or in the wash's colours on a washed face;
- the expired or voided label, in the host's wash colours (the wash, below);
- the code panel: the barcode on a literally white panel, with its `altText` under it inside the panel in a dark ink the kernel fixes, never a pass colour, at `BarcodeView`'s minimum sizes.

Each has a slot of its own that no image shares and no issuer text takes or covers. Issuer text can move them only this far: the header is never taller than the logo slot or two lines of header text, whichever is taller, so that is the most a pass can lower the name line and the badge; field text and field count lower the code panel without limit ("The parts every style shares", below). The expired label stands in the header, so no field moves it. No image is drawn over any of them; the event ticket's background lies under the whole face, them included, and the code panel is opaque. Every issuer string the face draws is wrapped in bidi isolates, so none reorders the text around it.

Residual risk.

- Issuer artwork can depict any of the four elsewhere on the face: a logo beside the real badge can show a second pill reading "Verified", a strip a stamp reading "valid", a thumbnail a code. Issuer text can do the same in words, `altText` inside the white panel included. What bounds it is position, as on a pass tile (`SCANNABLE_CARD_THREAT_MODEL.md`, consumer list concession): the real ones sit where the kernel puts them, and the pkpass detail surface states the signature status in words.
- When the host turns the badge off (D5's bounded opt-in), nothing on the face contradicts artwork that copies it, or copies a host chip. The bound is then the host's statement of the band in words outside the face, on the same screen; artwork can depict a chip, so only words make one. On a stored pass's detail surface the statement may sit in a collapsed Details section (`SCANNABLE_CARD_THREAT_MODEL.md`, signature status concession), and until the user opens it nothing in view contradicts the artwork.
- The name line is in the issuer's colours, so an issuer can make its own name hard to read. That gains it nothing: `organizationName` is whatever the pass file says (`SECURITY.md`, Known residuals), and an issuer that wants to mislead can write a misleading name in plain sight.

### The signed name on the face (ADR 0007)

The face always draws the signed `organizationName`, after `pass.strings`, in text through `PassIdentityBlock`, in the host's regular typography. It has a line of its own, so no image, `logoText`, header field or badge displaces, covers or narrows it. When `logoText` equals it under ADR 0007 D5's comparison and no `userLabel` is passed, the face draws the name once, on that line. A logo, an icon or a letter tile never stands in for it.

`userLabel` keeps its meaning: when it is non-null, the face shows the label as its primary line with the signed name under it (ADR 0007 D6). A host that shows the label in a row of its own on the same surface passes `null`, so the label shows once and the face still carries the signed name; ADR 0007's amendment sets when that row is allowed.

### The parts every style shares

The first part of the face to land is the frame every style is drawn in. The per-style bodies, the other image roles, the wash and the display face follow, each in a section below.

- **Order.** The header row, the signed name's line, the badge, the primary fields, the secondary and the auxiliary fields, then the code panel or, on a pass with no code, a short foot. The badge has a slot of its own under the name line, so it narrows neither that line nor the header.
- **Header.** The logo slot, `logoText`, then the header fields at the end. The slot is as high as the letter tile and as wide as the image's shape asks, up to the shape of PassKit's logo box. Its width is read from the PNG's header through `PngHeader`, so the row is laid out before the decode ends. The header draws the first three header fields, PassKit's own limit, and they take at most half the row from a `logoText`. A fourth is not drawn on the face, where the earlier code gave every header field an equal share of one row.
- **The header's height has a ceiling.** The name line and the badge sit under the header, so each text in it has a line cap: two lines for `logoText`, one each for a header field's label and its value, cut with an ellipsis. A header value of 8,192 characters leaves the signed name where a short one does. The header is as tall as the tallest of the logo slot, two lines of `logoText` and a header field's label over its value, and no pass can make it taller than that. On a washed face the kernel's label has a header field's shape; where the row is narrower than the label it wraps, and the header grows by the label's own lines. A pass reaches that only through its logo's slot, at most 109 dp wide, which is measured first ("Expired and voided", below). Without the caps a header value would wrap for thousands of dp and push the name and the badge off the first screen, which the earlier face, with those two in its first row, did not allow.
- **Issuer text stays in its slot.** Marks stacked on a letter are drawn past the line that holds it: a platform sizes a line from the font, not from how far the marks reach. Eighty of them on one letter drew over the badge, the name line and the code on a device. So every issuer text on the face is cut a little past its own bounds: 8 dp above and below, where the face's rows are 12 dp apart, and 4 dp to each side. A code's `altText` is cut 4 dp above itself, short of the symbol 6 dp over it, so it can add no ink to the code. The name line is cut the same way as a block, and inside it `PassIdentityBlock` cuts the user label and the signed name at the 2 dp between them, so a label cannot strike through the name it stands over (ADR 0007 D5).
- **Field rows.** Secondary and auxiliary fields are drawn for every style, four to a row in equal columns, each aligned as it states, left and right as the file says them. Every one is drawn: a pass can hold thousands (`SECURITY.md`, Known residuals), and one row for them all would give each no width.
- **Read aloud.** A field's label and value are one item. The code is one item: what it is ("QR code", "Aztec code", "Barcode"), then its `altText`. The `altText` is not also the image's description, which would say it twice. A code that cannot be encoded leaves a blank of its size that says so.
- **The tile's letter.** One code point: the first letter or digit, composed with an accent that follows it, so stacked marks never reach the tile. Its size is set in dp, so it stays inside the tile at any font scale, and the tile is clipped.

What this gives up. The face is taller than the one it replaces: the name line and the badge each take a row where they shared one with each other, so a host puts the face, and `PassImportConfirm`, in a vertical scroll. A header field's label or value that does not fit its share of the row is cut with an ellipsis, where it wrapped before; a host's own rows show it whole. Ink that a letter draws more than the cut allows past its line is lost with the stacked marks: a script whose letters stand taller than the host's line height, a host type scale with a tight line height, tall stacked capitals at a large font scale. The signed name under a user label, one unwrapped line, is cut 4 dp past the name block where it ran to the card's edge. A logo that is refused after its header read as wide gives a narrower slot to the icon or the tile, so a `logoText` beside it can move once. The code is drawn at `BarcodeView`'s minimum and no larger, where `BarcodeView` itself grows with a low-density screen; on a face narrower than 320 dp plus its insets, a wide code is narrower than that minimum. A name that opens with a letter-like emoji shows the letter after it, and one made of symbols alone shows an empty tile. Field text below the header still has no line cap and a pass's field count no limit, so long values or many fields push the code panel down the face, as they did before; an `altText`, at most 256 characters, wraps inside the panel and makes it taller.

### Boarding pass and generic

The bodies of two styles land next. Event ticket, store card and coupon follow in the section after this one.

- **Display type.** A boarding pass's first two primary fields and a generic pass's first are drawn in display type: the host scale's `displayLarge` on a boarding pass, `headlineLarge` on a generic pass (D1). A value too wide for its slot at that size takes the largest smaller size among the host's display and headline styles that holds it on one line, down to `headlineSmall`, the size primary fields had before. A value too long for that size wraps there, with no line cap and no ellipsis. Every size is the host scale's own, and a scale not stated in sp is drawn as it is. Finding the size lays a value out once more than plain text when it wraps, whatever its length, and at most once for each of those six sizes when it fits; a route's two values are sized together, which at most doubles that. Only a style's display values are sized this way: these, and the first primary field of the three styles below.
- **A boarding pass's route.** The first two primary fields are the origin and the destination: at the ends of one row, the origin at its start, each with its label above it. Each takes at most half of what the row leaves after the least width of the line between them. The two values are drawn at one size, the largest that holds each on one line, and stand on one baseline, that of their last lines. A boarding pass with one primary field draws it alone; primary fields past the second are not drawn, as before.
- **The route line.** Between the two the face draws a rule broken by a pictogram for the pass's `transitType`: an aeroplane, a train, a bus, a boat, or an arrow for `Generic`, which also stands for a pass that states none. The kernel draws it, from paths compiled in, so no host resource can replace one (the reason the status words below are compiled in). It takes the pass's label colour, stands on the values' baseline with the rule through its middle, and has the width the two values leave, never less than the pictogram and its insets. Where that leaves room for less than a short rule each side, the pictogram stands alone. It carries no trust signal and says nothing to TalkBack, which reads the two fields in order. In a right-to-left layout the origin is on the right and the pictogram is mirrored to face the destination. No pass image is mirrored.
- **Footer.** A boarding pass's footer is fitted whole in a strip as high as PassKit's footer box, 15 dp, across the face's content, under the field rows and above the code panel. It is on the face's ground, never inside the white panel, and it draws on a pass with no code too.
- **Thumbnail.** A generic pass's thumbnail sits at the end of the row its first primary field starts, their feet level. Its slot takes the image's shape from the PNG header, held between 2:3 and 3:2 as PassKit holds it, as large as a box of 80 x 100 dp takes, with rounded corners. An image outside those shapes fills the slot and is cropped to it, never stretched. Bytes with no PNG header get the whole box, which their refusal leaves empty. Primary fields after the first are stacked under that row at the regular size.
- **Bounds.** Each decodes at twice the pixels of its box, 286 x 15 dp and 80 x 100 dp, never of a measured slot.
- **As every image.** Both go through the one decode, are clipped to their slots and carry no description. Only a boarding pass decodes a footer. A thumbnail is decoded on a generic pass and, as the next section has it, on an event ticket with no strip. A refused one leaves its slot empty at the size it had.

What this gives up. Display type shrinks before it wraps, and a route's two values shrink together, so a long origin makes a short destination small with it. At a large font scale both are drawn well under the display size. Each end of the route has at most half of what the line leaves, even when the other end is short, and a word wider than that at the smallest size breaks inside the word, as it did before. The pictogram is the kernel's reading of five values: an issuer's own mark for a tram or a ferry belongs in its logo or its footer. The footer is 15 dp high whatever the face's width. A thumbnail cropped to its slot is drawn from fewer pixels than the slot has when its shape is far from the box's, and the slot's rounded corners cut the image's own.

### Event ticket, store card and coupon

The other three styles draw a strip when the pass has one. An event ticket without one draws its background and its thumbnail.

- **One table of roles.** One function decides which kinds of image a pass's face draws, from its style and, for an event ticket, from whether it has a strip. PassKit has a pass carry a strip or a background and thumbnail, not both, so a strip rules the other two out whether it decodes or is refused, and neither is decoded beside it.
- **The strip.** It runs from edge to edge of the card where the primary fields are, under the badge: the name line and the badge keep their slots above it, a row's gap away, and no part of it lies over them. Its slot is as wide as the face and as high as PassKit's strip box for the style: 98 dp on an event ticket, 144 dp on a store card and a coupon. The image fills the slot, centred and cropped, never stretched, and no shine is drawn over it. The slot's size comes from the style and the face's width alone, never from the image's header, its decode or the text over it, so a refused strip leaves the same slot in the face's ground and no pass makes its picture larger than that box.
- **The primary field over it.** The first primary field stands over the strip's foot, inside the face's insets: its label above its value, the value in display type, the host scale's `displaySmall`, which shrinks and then wraps as on a generic pass. Both keep the pass's colours, with nothing laid between them and the image. A value too long for the slot starts 10 dp under the strip's top and runs on below its foot, over the face's ground: no line is cut, and the strip keeps its height. A strip that grew with its text would let a pass with a long value in an unseen colour draw a picture of any height under the badge. A field as tall as the strip starts 10 dp under its top, past the 8 dp at which text is cut, so marks stacked on it never rise out of the strip towards the badge; under a value that runs on, they are cut inside the field's own row. Primary fields after the first are stacked under the strip at the regular size.
- **With no strip.** The first primary field is drawn alone in the same display type, and on an event ticket the thumbnail sits at the end of its row, in the slot a generic pass's has.
- **Background.** An event ticket with no strip draws its background behind everything else on the face, filling the card's shape, centred and cropped. It decodes inside a fixed box of 18 x 22 pixels at every density, a tenth of PassKit's background box of 180 x 220 points, and is drawn scaled up with filtering. That is the whole blur: a hard edge in the file is drawn as a ramp as wide as one decoded pixel is drawn, which for a background of PassKit's shape is an eighteenth of the face's width or a twenty-second of its height, whichever is larger. No render effect is added. The background fills the face, a pass's field count sets the face's height, and a blur layer of that size would cost memory in proportion. The small box bounds the bitmap, not the decode's time: the decoder still reads every row of the file, so a background at the source ceiling costs what any image there costs (`TRUST_CLAIMS.md` section 6). The name line, the badge and the fields are drawn over the background in the pass's colours, and the code panel is opaque over it.
- **Bounds.** A strip decodes at twice the pixels of its style's box, 375 x 98 dp or 375 x 144 dp, never of a measured slot.
- **As every image.** All three go through the one decode, are clipped to their slots and to the card, and carry no description. A refused one leaves its slot empty at the size it had. None is mirrored in a right-to-left layout, where the primary field stands at the strip's right.

What this gives up. The strip's slot has one height for a style, so a face much wider than PassKit's 375 points crops a strip at its top and foot, and a narrower one at its sides. In a host that gives the face no width bound the strip has no width to fill and is not drawn, as "Images" has it; the field that stood over it is drawn on the ground. Text over a strip has no shade behind it: an issuer whose foreground colour is close to its strip's colours is hard to read there. A primary value longer than the strip holds is drawn partly over the picture and partly over the ground. The strip is the largest picture a face draws sharp, as wide as the card and a row's gap under the badge, or with the badge off where the badge would stand, so the artwork the residual risk above grants an issuer has that much room there, and on the import confirmation it sits above the buttons. The background's blur is coarse. The decode keeps one pixel of each block where a true blur would average the block, so a pattern finer than a block can come out in colours unlike its average, and the blur is softer on a tall face than on a short one. Over a background the name line stands on the issuer's picture, not on a flat ground, which adds nothing to what the residual risk above already grants an issuer over its own name.

### Expired and voided: a wash replaces the scrim

On `PassFront`, an expired or voided pass is washed instead of scrimmed.

- The face's ground and ink take two new `PassesSemantics.expiredBadge` slots, the wash ground and the wash ink. They are required, with no default, for D3's reason, and must be opaque and at least 4.5:1 apart: `ExpiredBadgeStyle` refuses a pair that is not when it is constructed, and a copy is constructed again. The contrast is WCAG's ratio, computed in plain Kotlin (D7). The ground is painted as the host gave it: Material tints a surface in the scheme's own surface colour by its elevation, and a wash ground of that colour takes no such tint, which could bring a pair at the limit under it.
- The pass's colours are not drawn, and neither is the background image, which a washed face does not decode. Every other image is drawn without its colours in its slot, through a colour filter as the decoded bitmap is drawn, so the cache holds the decode alone.
- Every issuer string takes the wash ink, as the label does: field labels as well as values, the signed name's line, under a user label too, the letter tile and a boarding pass's route line. No string takes a thinned ink, so on the face's flat ground each stands at the pair's contrast. The tile's letter stands on the tile's ground, the ink thinned over the wash ground, as on any face.
- A colour glyph, an emoji, takes no text colour. So issuer text that may hold one is drawn through the ink: it is drawn black, and each pixel then takes the wash ink at the strength of its own darkness. Letters come out in the ink exactly and the glyph in tones of it. The test is the string's code points: one past ASCII that Unicode lists as an emoji or a part of one, a private-use one, or one the platform's Unicode does not know, as an emoji newer than the platform is. The name line is always drawn this way on a washed face, since `PassIdentityBlock` resolves its own strings.
- The first header field gives its slot to a kernel label: "Expired" with the date of `expirationDate` in the face's locale, or "Voided" alone, since the format gives a void no date. A pass with no header field gets the label in the header's end slot. The label lies over no image; no `logoText` or header field displaces, covers or shortens it, no logo covers it, and TalkBack reads it as part of the header. The logo's slot, at most 109 dp wide, is measured ahead of it and so sets the width it wraps in.
- The label is laid out as the header field whose slot it has: the word over the date, read as one item. The header's row measures it ahead of the `logoText` and the header fields beside it, so they take what it leaves, and it has no line cap and no ellipsis: where the row is narrower than the label, it wraps. The second and third header fields follow it, and a fourth is still not drawn. It takes the host's type but no paint from it, as the code panel's text does: a background, a shadow, a brush, a decoration or an outline in the host's style is not drawn, and a selection paints no highlight on it.
- The date is the day of `expirationDate` as the locale writes a medium date, in the device's zone, as a field's value is, or in GMT when the zone's id is unknown. The words are English in every locale, as the badge's are. Nothing in it throws: an instant ICU gives no date for, or one whose date runs past 32 characters, reads "Expired" alone. So does an expiry before 1970, earlier than any pass: a medium date prints a year before year 1 with no era, so the file's `-2030` would read as a date to come.
- The code stays on its white panel, undimmed, with its `altText` in the panel's fixed ink, and the badge keeps its `signatureBadge` colours.
- The state comes from `ExpiredOverlayState.from(pass, nowEpochMillis)` inside `PassFront`, as D5 has it: voided wins over the date, and an expiry equal to now counts. Apart from the clock, no parameter displays another state. The clock is the host's: `nowEpochMillis` must be the current time, its default, and a host that passes an earlier one shows an expired pass as current (D5; `SECURITY.md`, the app's controls).
- `showExpiredOverlay = false` keeps its meaning: no wash and no label, for a host whose own chrome discloses the state (D5's bounded opt-in). A host sets it by how its own surface discloses expiry, never by signature status. `PassImportConfirm` takes the default, so a file that is already expired or voided is shown washed before it is accepted.

What this gives up. The scrim dimmed the whole face, the code included, and centred a pill in colours of its own. The wash dims nothing and its label is header-sized: the word is drawn as a header field's label is, in the host's small label type over the date in its larger type, so of the two the date is the more prominent, and it is the word that states the expiry. A voided pass's word stands alone in the larger type. Every string on a washed face takes the same wash ink, so only its slot and its words set the label apart from an issuer header field reading, say, "Valid through 2030". Issuer words can also stand beside the kernel's: a `logoText` ends 10 dp before the label and the next header field starts 16 dp after it, in the same ink and much the same type, so a `logoText` reading "Not" or a field reading "Renewed" over a later date sits next to it, and a glyph drawn through the ink can look like a chip. A row of its own for the label would end that, and was not taken: the label keeps the header field's slot. An issuer design in greys looks much the same washed as not, so there the label alone carries the state. The first header field's value is hidden while the pass is washed, and the `logoText` and the header fields beside the label are cut to what it leaves them. It holds because the label is the kernel's, in a slot issuer content cannot take, and because the wash replaces every issuer colour outside the code panel, apart from what the next paragraph names, so none it reaches survives to make an expired pass read as current. The code scans as it does on a current face.

What the wash does not reach. The first primary field over a strip stands in the wash ink on the strip's own greys, with no shade behind it, so over a dark strip a dark ink is hard to read; the label stands on the flat ground. A colour glyph on a code point the test above passes over, in a font that colours one Unicode lists as none of those, keeps its colours. An emoji in a code's `altText` keeps its colours, as on a current face: the panel is not washed. A glyph drawn through the ink loses its colours for tones of one ink, which can make two emoji that differ only in colour look alike. Each string drawn through the ink is drawn into an offscreen layer of its own, of its own size, each time the face is redrawn, which no other face costs. Only a string the test above picks takes one, so a pass pays it only where its text holds such a code point, on a washed face; a face whose every field does takes one for each label and value drawn. The cost has not been measured.

The standalone `ExpiredOverlay` keeps its shape and has no switch that hides it, though it draws whatever state its caller passes (on `PassFront` the state comes only from `from`): a scrim at the host's `scrimAlpha`, black in every theme so that no theme colour turns the dim into a tint, and the pill, which gains the date the wash label shows, the word and the date in one string, in the locale the overlay is passed. Its pill colours and its scrim's strength are the host's and are not checked, so a host can theme its own overlay faint; neither reaches the wash.

### Display face (D1)

The host's display face has limited glyph coverage, and `MaterialTheme.typography` has no slot for a face plus what it covers. Drawn glyph by glyph, it would mix faces inside a word, where a fallback glyph can pass for part of the name. This is an added slot, as D2's are, not the parallel contract D1 rejected: the host's colours and type scale stay the only source for everything else.

- **Where.** `PassesTheme` takes an optional display face beside `PassesSemantics`, a `DisplayFace`: a text style and a predicate saying which code points it draws. The face takes the style's font family, weight and letter spacing and nothing else; size, colour and every other attribute stay the face's own, and so does any of the three the style does not state. It is not a `PassesSemantics` slot, since it holds Compose and host code and D7 keeps `PassesSemantics` to plain values the JVM tests read. It is not a `PassFront` parameter, so every kernel surface that draws the face, `PassImportConfirm` included, takes it the same way, and the composition local that carries it is not public, so `PassesTheme` is the one way in. The default is none, and the face then draws as it does without the hook; no trust signal depends on it, so D3's fail-fast does not apply.
- **Which strings.** `logoText` and primary field values: a boarding pass's origin and destination, every other style's display value, a primary over a strip included, and the primaries stacked under the first. On a washed face they take it in the wash ink. Never the signed name's line or a user label above it, the letter tile, field labels, other values, the badge, the expired label, the code's `altText`, or any other kernel surface.
- **Whole strings.** The face uses the display face for a string only when the predicate accepts every code point in it, and the regular style for the whole string otherwise. The check runs on the string as the face draws it, after `pass.strings` and value formatting and before the face wraps it in bidi isolates. A line feed is not asked about: it ends a line and reaches no font. Every other code point is the host's to judge, a carriage return and a bidi control the issuer wrote included, and one past the basic plane is asked about whole. The kernel passes over nothing else, since the regular style is always the safe answer. The predicate chooses a style, never which characters draw.
- **A route's two ends.** Each is judged on its own, so one can stand in the display face beside the other in the regular style. They are still drawn at one size, the largest at which each sits on one line in the style it is drawn in. Any display value is sized in the style it is drawn in, so the display face can step a value to another size than the regular style would.

What this gives up. The predicate is the host's word for its font, and the kernel does not check it: one that accepts a code point the font does not draw gets the platform's glyph-by-glyph fallback, the mixing this rule is there to stop. A `logoText` cut at its second line ends in an ellipsis the platform adds, and a value broken inside a word, where the host's type hyphenates, in a hyphen it adds. The predicate was asked about neither; where the display face has no glyph for one, that one mark comes from another face. The family is the host's font, and one with colour glyphs keeps its colours, on a washed face too: there only a string that may hold a colour glyph by its code points is drawn through the ink ("What the wash does not reach", above). A host gives a display face with no colour glyphs. Letter spacing is drawn as the host states it at every size, so one stated in sp does not shrink with a display value that steps down, and a host states it in em. A string with nothing to draw, an empty value or one of line feeds alone, takes the display face and its line metrics. Issuer text in the display face reads as the host's own headings do, where the host sets those in it; position bounds that as it bounds artwork (residual risk above), and no text of the kernel's on the face takes the display face. The predicate runs in composition, once for each code point of a string, and again when the string, the style or the `DisplayFace` changes: a host keeps it cheap and holds one `DisplayFace`, since one not equal to the last, as one with a newly built predicate is not, has every such string judged again.

### Parameter lock (D5)

`PassFront` goes to ten user-visible parameters, adding `imageCache: PassImageCache? = null` after `showExpiredOverlay`. The cache holds what the face's decodes produced or refused, under section 6's rules, and nothing else: it cannot hand the face a bitmap, change a bound or the ceiling, choose a role, or set a band or an expiry state. Without it, the face decodes its images each time it enters composition. The display face comes through `PassesTheme`, which `ComposableSurfaceLockTest` pins to three parameters and one overload, with `DisplayFace` pinned to a style and a predicate, and the wash colours through `PassesSemantics`, so neither adds a `PassFront` parameter. "What is still forbidden" stands, and gains one entry: no parameter chooses which images draw, apart from `showExpiredOverlay` restoring the unwashed face of an expired or voided pass. `PassImportConfirm` keeps its seven parameters and draws `PassFront` with no cache.

### Consequences

- `PassImportConfirm` draws `PassFront`, so it shows a file's artwork before the user accepts it, from the first image role the face draws, an unsigned file's included, and that artwork can depict a verified affordance. On `PassImportConfirm` the caption in words bounds it. A host import surface that shows no badge, `PassFront`'s turned off or a face of the host's own, must state the band in words on the same screen, visible without interaction (residual risk above; the Details fold is for a stored pass's detail surface only), and passes no list cache, so a declined file's bytes and pixels are not kept.
- What runs before acceptance that did not is the decode above, with the platform's zlib inflating the image data and any kept colour profile, as it already inflates every archive entry at import (`SECURITY.md`, Known residuals).
- A face draws at most three images, one of them the background at small bounds, and a refused logo adds the icon's decode. At most two decode at once.

Tests each part brings:

- the face's images decode through the shared function at bounds no larger than `ImageRenderBounds.Default`; a role the style does not draw is never decoded; the logo falls back to the icon, then the letter tile; a refused image moves nothing;
- one pass file draws the same face at every signature status;
- no public `passes-ui` function other than `BoundedImage` takes `ImageBytes`;
- no image slot overlaps the badge, the name line, the expired label or the code panel, apart from the background, which lies under them and is painted over by each; the panel is literally white and `altText` in its fixed ink; nothing the face draws leaves its shape;
- every issuer string the face draws is bidi-isolated; the face's images carry no content description; the letter tile's colours are the face's at any `organizationName`;
- the name line and `logoText` both show when they differ, and one line shows when they are equal;
- the wash's pixels, and its label for expired, voided and an expiry equal to now, with only `showExpiredOverlay` removing them; `ExpiredBadgeStyle` refusing a wash pair under 4.5:1;
- the display face for covered, uncovered, mixed and right-to-left strings, judged as drawn and without the isolates, and never on the name line, the letter tile, the badge, the expired label or `altText`; one function reading it, called for `logoText` and the primary fields alone;
- `ComposableSurfaceLockTest` at ten for `PassFront`, and a lock on `PassesTheme`'s parameters.

## Amendment to D5: a host's statement of the band may sit in its Details section

D5's `showSignatureBadge` opt-in first asked for "an equivalent disclosure" from "a sibling host chip". Once the face draws images, artwork can depict any chip, so only words disclose the band, and a host's own mapping of the status to words could soften or merge bands with nothing in the kernel to stop it. The opt-in now asks for the band in the kernel's words (`signatureStatusWords`, the amendment below). It also allows one placement that was refused before: on a stored pass's detail surface that draws `PassFront` with the badge off, a "Signature" row in the host's Details section, which may sit collapsed, so that the face carries no kernel pill. `SCANNABLE_CARD_THREAT_MODEL.md`'s signature status concession holds the words, what the placement gives up, the host's bounds and its tests.

What this gives up. With the badge off and Details closed, the detail surface states no status in view, and an unsigned pass's artwork, its text in host-labelled rows, or a sender's user label in the host's Name row, can read as verified with nothing on the screen to contradict it until Details is opened. That is accepted as user deception; the threat model's bounds keep the row's words and place true once Details is opened, and do nothing before. A host that folds the status must tell the user when a save replaces a stored pass at another status, from what the kernel's save returns, though by then the original is gone. An import surface that shows a pass's face with no badge must keep the band in view; a pass added through a confirm that shows no face, or none, need never show its status in view.

## Amendment to D5: the kernel publishes the status words

The amendment above left the words a host states the band in to the kernel. They are now public: `signatureStatusWords(status: SignatureStatus, locale: PassLocale): String` in `passes-ui`, returning the four strings the threat model's signature status concession sets.

- A function, not a composable. A host needs the words as text in more than one place: its "Signature" row, an import surface that shows no badge, and the notice that names two statuses when a save replaces a pass. A composable would draw one of those and leave the others to a mapping of the host's. What it gives up: nothing in the kernel draws the words, so drawing them whole, as one string, beside no mark of approval, stays the host's (bound (b) of the concession).
- It takes a `SignatureStatus`. No overload takes a `SignatureBand` or words of the host's, so the words follow from the status alone, as the pill does. `SignatureStatusWordsTest` pins that one function and scans the module for another function, property or type declared under the name; a function under another name is for review to refuse ("What is still forbidden" above).
- The locale is the user's and has no default. A default would hide a host that forgot to pass it once the kernel has more than one language. A host never passes a locale the pass supplies, or one that varies with the status: a pass could then pick a language its reader does not have, while its artwork reads "Verified" in one they do. The kernel cannot tell where a locale came from, so this is the host's to hold (threat model, bound (b)).
- The words are compiled in, a table per language, not Android string resources. A host resource of the same name replaces a library's string when the app is built, and a resource resolves by the app's configuration, not by the locale the host passes. The strings the kernel already keeps in resources (the create-time confirmation's, a code's spoken name) are unchanged here.
- English is the only language in the table. A tag is matched by its language, the part before the first `-` or `_`, compared exactly as `Pass.resolveLocalizedStrings` compares a pass's own locales; every other tag gets English. A language whose words differ by script or region, as Chinese's do, reopens that rule. A translation is a trust statement and needs a reader of that language to check that only `AppleVerified` reads as verified, so none ships unreviewed. A test holds every language's four strings distinct.
- The pill and `PassImportConfirm`'s caption keep their own words. The pill is a short label on the face; the caption is a title over a sentence. A pass's `CertChainIncomplete` therefore reads "Signature unknown" on the pill, "Issuer chain incomplete" on the import caption and "Unverified, certificate not confirmed" in a host's row.
