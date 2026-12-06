# passes-ui trust-claim-bearing UI flows

The trust claim that this repository carries is "every security-and-privacy-critical
behavior Walt makes about pass handling lives in code you can read." For `passes-ui`,
that decomposes into six surfaces. Each lists what the user sees, the trust claim, and
how tests pin it. Where a surface leaves a control to the host, its section says what
the host must do.

## 1. Signature trust badge

**What the user sees.** A small pill on `PassFront`, color-coded by `SignatureStatus`,
in a slot of its own under the signed name's line, unless the host turns it off and
states the status itself (below):

| Status                  | Pill copy           | Meaning                                                                                  |
|-------------------------|---------------------|------------------------------------------------------------------------------------------|
| `Unsigned`              | "Unsigned"          | The archive carried no signature.                                                        |
| `SelfSigned`            | "Self-signed"       | The signing certificate is self-signed and the archive carries no other certificate.     |
| `AppleVerified`         | "Verified"          | The signing certificate chains to a bundled Apple root (`SECURITY.md` says what that covers). |
| `CertChainIncomplete`   | "Signature unknown" | Signed, but the chain reaches no bundled Apple root: another issuer, a missing intermediate or an expired certificate. |

**Trust claim.** The badge reflects the `SignatureStatus` the host passes to
`PassFront`; the UI cannot upgrade or downgrade it. Passing the status
`passes-storage` recorded (`StoredPass`) is a host obligation the kernel cannot
enforce.

`PassFront.showSignatureBadge` (default `true`) is a presentation opt-out for a host
that states the band itself, beside the face or in its Details section. Its telemetry
stays: `onPassRendered(type, band)` fires regardless of the boolean, and the band is
derived from the status the host passes. The host states the band in words on the same
screen, since pass artwork can depict a chip or mark. On a stored pass's detail surface,
`docs/SCANNABLE_CARD_THREAT_MODEL.md`'s signature status concession sets the words and
the host's bounds, and lets the kernel's words sit in a collapsed Details section; on
an import surface they show without interaction. On a stored pass's detail surface a
host never sets the boolean, or picks the surface that shows the pass, by status; and
it routes no pass by status to a save path that states none. A host that opts out
without stating the band breaks the contract.
`ComposableSurfaceLockTest.passFrontHasExactlyTenUserVisibleParameters` forces a
reviewer conversation if anyone adds a further suppression parameter.

**The host's source for the words.** `signatureStatusWords(status, locale)` returns the
kernel's words for a status. Wherever a host states the band in words (its row, an
import surface that shows no badge, a notice that a save replaced a pass), it draws
what the function returns, never a mapping of its own:

| Status                | Words                                   |
|-----------------------|-----------------------------------------|
| `AppleVerified`       | "Verified, Apple-issued certificate"    |
| `SelfSigned`          | "Unverified, self-signed"               |
| `CertChainIncomplete` | "Unverified, certificate not confirmed" |
| `Unsigned`            | "Unverified, no signature"              |

The function takes a `SignatureStatus` and a locale, and no band or words of the host's,
so what it returns follows from the status alone. The words are compiled into the
kernel, not string resources: a host resource of the same name would replace a library's
string. English is the only language the kernel has today, so every locale gets the
words above. When it has more, a locale it has no words for still gets English.

The function returns text and draws nothing, so three things stay host obligations the
kernel cannot enforce: passing the pass's own status (the one `passes-storage` recorded,
or on an import surface the one parsed from the file); passing the user's locale, the
one it gives `PassFront`, never one the pass supplies or one that varies with the
status; and drawing the words whole, unjoined and beside no mark of approval (bound (b)
of the concession). The pill and `PassImportConfirm`'s caption keep their own words.

**How tested.**

- `PublicApiSurfaceTest` pins `SignatureBand` to the four documented bands.
- `SignatureStatusWordsTest` pins the words of each `SignatureStatus`, read from the
  sealed type so that a fifth status cannot go untested; that in English only
  `AppleVerified`'s begin "Verified"; that each language's four are distinct; that a tag
  is matched by its language and any other tag, a malformed one included, gets English;
  and that the words come from one function of a status and a locale, with no default.
  Its source scan finds no other function, property or type declared under that name in
  the module. A function under another name is for review to refuse (ADR 0003 D5).
- No test in this repo pins the pill color to
  `PassesSemantics.signatureBadge.<bandBackground>`, and none can pin that a caller
  displays the stored `SignatureStatus` while `PassFront` takes the status as a
  parameter.
- None can pin that a host which turns the badge off states the band, draws the words
  `signatureStatusWords` returns, or passes it the user's locale; the host's expected
  tests are listed in the signature status concession.

## 2. URL confirmation (B3 sheet family)

**What the user sees.** When the user taps a URL on the back of a pass, a bottom
sheet shows the issuer's `organizationName`, the source field's label, the verbatim
URL the host is about to open, and a "Confirm" / "Cancel" pair.

**Trust claim.** Three parts.

1. *No URL leaves the device without the user seeing the verbatim target.* The host
   does not open `Intent.ACTION_VIEW` for a pass-derived URL except inside the
   confirm callback of `B3UrlConfirmSheet`. This holds for both
   `B3EmphasisStyle.Container` and `B3EmphasisStyle.DomainHero`: the latter places the
   verbatim URL in a smaller monospace "forensic row" rather than the orange
   container, but the string is still on-screen before the user can tap confirm.
2. *The displayed URL is identical to the URL that opens.* The sheet does not show
   `example.com` and open `attacker.example`. The string in [B3UrlIntent.url] IS the
   string the host hands to its `Intent`. The `DomainHero` layout's "hero" line
   shows [B3UrlIntent.registrableDomain] when present, but this is a presentation
   aid above the verbatim row, never a substitute. A `B3UrlIntent` constructed
   with a hero string that disagrees with the URL still routes the URL to the
   `Intent`; the registrable-domain field is structurally non-actionable.
3. *The displayed URL is rendered as it was typed.* The sheet defends against the
   Unicode-bidi class of attacks, where a pass author embeds U+202E
   (Right-to-Left Override), zero-width marks, or other formatting/control
   characters in a URL so the visual rendering of the string differs from the
   bytes that resolve via `Uri.parse`. Two layers:
   - **Detection-stage rejection.** `FieldLinkScanner.containsFieldHazard`
     rejects any field whose value contains a Unicode Cf (format) or Cc (control)
     codepoint, or the line and paragraph separators U+2028 / U+2029. Only line
     feed, tab, and carriage return directly followed by line feed are allowed,
     since they separate lines and columns in real back fields; a lone carriage
     return is rejected because it may render with no width and hide where a link
     ends. The rejection is field-level: a clean URL adjacent to a hostile one in
     the same field becomes non-tappable too, since the surrounding context is
     untrustworthy. This gate is what keeps Cf and Cc codepoints out of every
     match. Every match is then checked again with `containsRenderingHazard`,
     which rejects any Cf or Cc codepoint (line feed, carriage return and tab
     included) and U+2028 / U+2029; no pattern can match the line feed, tab or
     CRLF the field gate admits, so this is defence in depth that becomes
     load-bearing only if a gate or pattern is relaxed. Both checks classify code
     points, not UTF-16 units, so supplementary-plane format characters (e.g. TAG
     characters U+E0001, U+E0020-U+E007F) are caught. URLs end at any Unicode
     White_Space character. Phone numbers use ASCII digits only, so the dialled
     digits are exactly the ones displayed, on any engine; the only whitespace
     admitted between digit groups is U+0020, U+00A0, U+2007, U+2009 or U+202F,
     so a match never crosses a tab or line break. A run (decimal digits plus
     those separators and `+-()`) holding any non-ASCII decimal digit yields no
     link rather than a truncated one; a run joins across a space, so a non-ASCII
     digit one space away drops the whole phone number. Run detection is one
     linear pass per field. An email match starts only where a run of
     local-part characters starts, and never right after an `@`, so a long run
     without a usable `@` is read once rather than once per position. The
     patterns spell out explicit character classes rather than `\s` / `\d`, so
     the JVM unit tests describe which strings match on Android; the timing
     tripwires run on the JVM engine only, not ICU.
   - **Rendering-stage isolation.** The sheet wraps every user-controlled string
     (the URL, the issuer's organization name, the source field's label) in
     U+2068 / U+2069 (FSI / PDI) bidi isolates. Within the isolate, the Unicode
     Bidirectional Algorithm cannot reorder glyphs across the boundary, so any
     residual directional context from chrome cannot reorder the displayed target
     and any directional content within cannot leak outward.

**Formatted values are not scanned.** A back-field value printed through its date or
number formatting keys (`formatFieldValue`) is ICU's text for an instant or a number
the kernel parsed, so it carries no issuer link; scanning it would only offer a date
such as `2026-12-05` as a phone number. `FieldLinkScanner.scanFieldValue` returns a
field's text and its links together, and `PassBack` draws exactly that. A host that
lists back fields in its own rows takes both from it, so its links index the text it
draws; spans from `scan` on the stated value would index a different string.

**How tested.**

- `PublicApiSurfaceTest` pins the three arms of `SecurityIntent`.
- `FieldLinkScannerTest` includes bidi-spoofing cases: U+202E,
  U+200B (zero-width space), U+200E (LTR mark), U+061C (Arabic Letter Mark),
  ASCII control bytes, the same hazards in phone and email positions, and a
  "clean URL adjacent to hostile URL" case that asserts the entire field
  surfaces no links, including when the hazard sits on another line. Multi-line
  cases (LF, CRLF, tab) pin that links in fields split into lines or columns
  stay tappable with exact ranges, that a phone number after a line or column
  ending in a digit is still found, that a URL ends before every Unicode
  White_Space character the field gate admits, that a lone carriage return,
  U+2028 or U+2029 leaves the field with no links, and that a URL containing a
  supplementary-plane TAG character is rejected. Engine-independence cases pin
  phone numbers spaced with U+00A0 / U+202F as one span, and Arabic-Indic,
  fullwidth or mixed ASCII and non-ASCII digit runs as unlinked. Timing
  tripwires catch quadratic regressions in phone and email matching and
  mixed-digit run detection. Plus `urlBytesAreVerbatimNoCfStripping`
  (a clean URL passes through byte-equal, no silent sanitization) and the
  categorization helper test covering Cf and Cc enumerable points.
- `TrustClaimSurfaceTest.securitySheetUrlIsBidiIsolated` and
  `securitySheetIsolatesOrganizationName` verify the sheet's rendered text is
  bracketed by FSI / PDI.
- `FieldValueOnPassTest` pins that a formatted value has no links while the same
  text as a stated value does, and that `scanFieldValue`'s text is
  `formatFieldValue`'s.
- No test in this repo asserts that no `ACTION_VIEW` intent is dispatched without
  the user crossing the sheet; the host builds the intent, so this is a host
  obligation.

## 3. Phone confirmation

**What the user sees.** Identical structure to the URL sheet: organization name,
source field label, verbatim phone digits, confirm/cancel pair.

**Trust claim.** A pass-embedded phone number cannot trigger `Intent.ACTION_DIAL`
without explicit confirmation. The displayed digits are the digits dialled.

**How tested.** Same shape as URL. No test in this repo asserts that no dial
intent fires without confirmation; the host builds the intent, so this is a host
obligation.

## 4. Email confirmation

**What the user sees.** Same structure: organization name, source field label,
verbatim email address, confirm/cancel pair. The composer launched on confirm
contains ONLY the address; the pass-supplied subject line and body are NOT
forwarded into the composer's pre-fill.

**Trust claim.** A pass cannot pre-fill the user's outbound email beyond the
recipient address. (Subject and body could be a phishing vector if pre-filled
under the user's display name.)

**How tested.** No test in this repo asserts that the resulting `Intent`'s extras
contain no `Intent.EXTRA_SUBJECT` or `Intent.EXTRA_TEXT`; the host builds the
intent, so this is a host obligation. `EmailIntent` carries only `emailAddress`
and `sourceField` (`SecurityIntent.kt:64-67`), so the kernel gives the host no
subject or body to forward.

## 5. Expired / voided wash and overlay

**What the user sees.** On `PassFront`, a pass that has passed its `expirationDate` or
is marked `voided: true` is washed. The face is drawn in the host's wash ground with
every issuer string in the host's wash ink, in place of the pass's colours; its background
image is not drawn and its other images are drawn without their colours. The header
carries the kernel's label where the first header field stood, or at the header's end
when the pass has none: "Expired" over the day it expired, as the face's locale writes
a date in the device's zone, or "Voided". The code stays on its white panel, undimmed,
and the badge keeps its colours. The standalone `ExpiredOverlay` instead draws a black
scrim over what it covers and a pill reading "Expired" with that date, or "Voided".

**Trust claim.** A pass whose validity window has closed cannot present as valid
*without the host disclosing that status elsewhere on the same screen*.

- **The state is the kernel's.** `PassFront` computes it from `expirationDate`, `voided`
  and `nowEpochMillis`: voided wins over the date, and an expiry equal to now counts.
  No parameter displays another state. All of this assumes the host passes the current
  time as `nowEpochMillis` (`SECURITY.md`, the app's controls).
- **No issuer colour is left outside the code panel,** apart from what "What it does
  not hold" names. The pass's colours are not drawn, a washed face decodes no
  background, and every other image is drawn through a filter that keeps its greys
  alone. A colour glyph, an emoji, takes no text colour, so issuer text that may hold
  one is drawn black and each pixel then takes the wash ink at the strength of its own
  darkness: letters come out in the ink and the glyph in tones of it. The test is the
  string's code points: one past ASCII that Unicode lists as an emoji or a part of one,
  a private-use one, or one the platform's Unicode does not know. The signed name's
  line is always drawn this way on a washed face.
- **The label has a slot issuer content cannot take.** It is laid out as a header field,
  the word over the date. The header's row measures the logo's slot, at most 109 dp
  wide, and then the label, ahead of the `logoText` and the header fields beside it,
  which are cut to what it leaves. It has no line cap and no ellipsis, so it wraps where
  the row is narrower than it and is never cut. No image shares its slot. The word is in
  the host's small label type and the date in its larger type, as a header field's label
  and value are, so the date is the more prominent of the two. Its words are the
  kernel's, in English in every locale, and its date is ICU's text for the instant, left
  out if it would run past 32 characters or the expiry is before 1970, where a year
  before year 1 would print with no era and read as one to come. It takes the host's
  type but no paint from it: no background, shadow, brush, decoration or outline of the
  host's style, and no selection highlight. TalkBack reads the word and the date as one
  item, in the header.
- **The host's wash cannot hide it.** `ExpiredBadgeStyle` refuses, when it is
  constructed or copied, a wash ground or wash ink that is not opaque and a pair under
  4.5 to one by WCAG's ratio, and the ground is painted as given, with no tint from
  Material's elevation. Every issuer string and the label are in that ink, none
  thinned, and all but the tile's letter and a field over a strip stand on that flat
  ground. The badge's words and a code's `altText` keep the colours they have on any
  face.
- **One switch.** `PassFront.showExpiredOverlay = false` removes the wash and its label
  on `PassFront`, and the face then draws as a current pass's does, for a host whose
  own chrome already presents the expired/voided state (e.g. walt-android's archival
  detail surface with a `PAST PASS` eyebrow and an `Expired {date}` pill). The
  expiration date and voided flag still flow through to the host. A host that turns it
  off without an equivalent disclosure breaks the contract; the bounded opt-in (one
  boolean on one composable, no overload that lets a host *display* an arbitrary expiry
  state) keeps the breach legible in code review. `PassImportConfirm` takes the
  default, so a file already expired or voided is shown washed before it is accepted.

**What it does not hold.** Every issuer string on a washed face is in the label's ink,
so only its slot and its words set the label apart from an issuer header field reading
"Valid through 2030", and an issuer design in greys looks much the same washed as not.
Issuer words can stand beside the kernel's: a `logoText` ends 10 dp before the label and
the next header field starts 16 dp after it, in the same ink, so a `logoText` reading
"Not" or a field reading "Renewed" over a later date sits next to it, and a glyph drawn
through the ink can look like a chip. The first primary field over a strip stands in the
wash ink on the strip's own greys, so over a dark strip a dark ink is hard to read; the
label stands on the flat ground. A colour glyph on a code point the test above passes
over keeps its colours, and so does an emoji in a code's `altText`, as on a current
face. The standalone `ExpiredOverlay` has no `enabled` parameter, but it draws whatever
state its caller passes, and its pill colours and scrim strength are the host's and are
not checked: a host can theme its own overlay faint. Neither reaches the wash on
`PassFront`. The label takes the host's type, so its size and spacing are the host's:
a type scale that draws its text too small to read does the same to the label.

**How tested.**

- `PublicApiSurfaceTest` covers `ExpiredOverlayState.from` end-to-end: voided over
  date, equal epoch as expired, future as none, no expiration as none.
- `ExpiredBadgeStyleTest` pins the wash pair: taken at 4.5 to one, refused just under
  it, refused when either colour is not opaque, held to the same rule through `copy`,
  with no default, and a refusal that names the pair and its ratio.
- `ExpiredWordsTest` pins the words: the date by locale and by zone, "Voided" with no
  date, no date for an expiry before 1970 or for a date over the bound, and that no
  instant, locale tag or zone id throws or lengthens the label.
- `PassFaceWashTest` pins the label on the face: for an expired pass, a voided one
  whatever its date, and an expiry equal to now; removed by `showExpiredOverlay` alone,
  whatever the badge switch, the user label, the cache or the layout direction; in the
  first header field's slot with the next two after it, or at the header's end; the size
  it has beside the widest logo alone when a long `logoText` and four long header fields
  stand beside it too, at twice the font scale and in a narrow face; with no image or
  text over it; read as one item ahead of the signed name. It also pins that a washed
  face neither draws nor decodes a background, still draws its other images, its code,
  its name line and its badge, and is one face at every signature status.
- `PassFaceWashHelpersTest` pins which strings are drawn through the ink and the
  arithmetic that turns black into the ink and white into nothing.
- `TrustClaimSurfaceTest` covers the default label and each opt-out on `PassFront`, the
  label on `PassImportConfirm` for an expired file and a voided one, and the overlay's
  pill for each state and in the locale it is passed.
- `ComposableSurfaceLockTest.passFrontHasExactlyTenUserVisibleParameters` pins the
  widest `PassFront` overload, which has no `ExpiredOverlayState` parameter. No test
  forbids a second `PassFront` overload; review enforces it.
- `PassFaceWashInstrumentedTest` reads pixels on a device: every style's face, expired
  and voided, in the wash ground inside its rounded shape with no pixel in a pass
  colour; the same face in the pass's colours with the switch off; every string, the
  label, the name line, the letter tile and the route line in the wash ink on its
  ground; an emoji in issuer text and in the name line keeping no colour of its own,
  after a control that the device draws it in one; the logo, a strip, a thumbnail and
  a footer in greys alone, each in its slot; an event ticket's background gone and its
  thumbnail grey; the code panel white with black ink and the badge in its colours.
  `PassFaceWashHostThemeInstrumentedTest` reads, under a host theme that would paint
  over the wash: a wash ground in the scheme's surface colour untinted, from its corners
  to the foot of a face taller than its content, on an elevated surface that does take
  the tint, and a label with nothing of a host style's background, shadow, brush,
  shader or solid, decoration or outline. `ExpiredOverlayInstrumentedTest`
  reads the standalone overlay's scrim as black at the host's strength, with the pill
  in the host's pill colour.

## 6. Bounded image rendering

**What the user sees.** Pass images (logo, icon, strip, background, thumbnail, footer,
plus their @2x and @3x variants) are decoded to fit the bounds the caller of
`BoundedImage` passes and drawn there. `PassFront` draws them itself, through the same
decode, each on the styles PassKit shows it on (ADR 0003, face amendment): the pass's
logo in a slot in its header, or its icon when the pass has no logo or the logo is
refused; a boarding pass's footer in a strip under its fields, above the code; a generic
pass's thumbnail at the end of its first primary field; the strip of an event ticket, a
store card or a coupon from edge to edge of the card, with the first primary field over
its foot; and, on an event ticket with no strip, its thumbnail and its background, drawn
soft behind the whole face. With neither logo nor icon, the logo's slot holds a letter
tile: the signed name's first letter or digit in the face's own colours, never an emoji
or a symbol. An image larger than its bounds is scaled down to fit. An image the decoder
refuses draws nothing. In a list that keeps a cache, an image already decoded draws at
once when its row comes back into view. A document's row in the list shows its stored
thumbnail the same way (`SCANNABLE_CARD_THREAT_MODEL.md`, consumer list concession,
condition 4); everything below holds for it as for a pass image. A refusal reaches
`onImageDecodeRejected` as a pass image's does.

**Trust claim.** Four limits apply to every pass image, whatever configuration its
bytes were imported or stored under. No parameter loosens the first three.

- **PNG only, decoded in Kotlin.** `BoundedImage` and `PassFront` decode through one
  function, with `passes-core`'s `PngDecoder`, a PNG decoder written in Kotlin, and
  build the bitmap from the pixels it returns. No platform image codec reads pass image
  bytes: not the platform's PNG reader, and no JPEG, WebP, GIF, HEIF or other codec,
  header included. Bytes that do not start with a PNG signature and IHDR chunk are
  refused as `NotPng`. `passes-ui` does not depend on `passes-image-decode`, and
  `NoPlatformImageCodecTest` holds its sources free of `ImageDecoder` and
  `BitmapFactory`.
- **Picture chunks only.** The decoder walks the chunks from IHDR to the end of the
  image data and reads nothing after it. Ahead of the image data it keeps PLTE, tRNS,
  sRGB, gAMA, cHRM and iCCP. Each kind is decided by its first chunk alone, kept when
  its length is within the range the format sets for the kind, and a later chunk of
  the kind is never looked at. Every other chunk is skipped unread and not remembered:
  text (tEXt, zTXt, iTXt), EXIF, animation, a gain map, nine-patch and unknown chunks.
  The image data is inflated only as far as the header says the picture needs, so data
  past that costs nothing. A colour profile (iCCP) is inflated only when its chunk is
  at most 263,168 bytes and holds one whole stream, with nothing after it, that
  inflates to at most 262,144 bytes and opens with its own inflated length, as an ICC
  profile does. The profile is then read in Kotlin as a matrix and one tone curve, the
  shape of RGB display profiles, and handed to the platform as numbers
  (`android.graphics.ColorSpace`), so no native code parses it. A tone curve stored as
  a table is read as sRGB's curve. The colour space comes, in the format's order, from
  a readable profile, else an sRGB chunk, else gAMA and cHRM, each of those two taking
  sRGB's value when missing or unusable, else sRGB. Numbers no display has are passed
  over the same way: a matrix that is not finite, not invertible, has a value past 2,
  has a colorant with no luminance or does not map white to D50, and a curve the
  platform's own checks refuse or with a gamma at or below 0 (the platform reads -2
  and -3 as HDR curves). A PNG whose header the format does not define, a palette
  image without a whole palette, and image data that is missing, cut short, corrupt,
  asks for a dictionary or names an undefined filter are refused as `Malformed`. No
  chunk's CRC is checked. The stored bytes are not changed.
- **Source ceiling.** A PNG declaring more than 4096 x 4096 pixels of area
  (16,777,216, the parser's default `maxImagePixelCount`) is refused as `ExceedsArea`,
  interlaced or not, and so is one with a side over 65,535 px, which bounds the buffer
  a row needs, or one whose output would not fit one array. All are decided from the
  header, before anything is allocated.
- **Output bound.** The bitmap handed to the UI never exceeds the caller's
  `ImageRenderBounds` (default 1920 x 1920). `PassFront` sets its own: twice the pixels
  of each image's box on this screen (the logo slot at its widest, the footer's strip at
  286 x 15 dp, the thumbnail's box of 80 x 100 dp, a strip's box of 375 x 98 dp on an
  event ticket and 375 x 144 dp on a store card and a coupon), and never over the
  default. An event ticket's background has a fixed box of 18 x 22 pixels instead, far
  under its slot: drawing so small a decode across the face is what blurs it. A larger
  source is decoded at its size divided by the smallest whole number that fits the
  bounds, keeping the middle pixel of each block, as the platform samples when asked for
  that size. On its tighter axis it comes back between half the bounds and the bounds,
  and its aspect ratio is kept up to rounding. A smaller source is never upscaled. A
  host that draws a small tile can pass a small box and decode a small bitmap; with a
  box of twice the drawn size, a source at least as large as the tile comes back at
  least as large as the tile.

The bitmap is `ARGB_8888` in memory, never a hardware bitmap, with 16-bit samples
rounded to 8 bits. It is tagged with the colour space above: the platform's named
space when the numbers match one, as the platform's own decode reports it, else a
space of the PNG's own numbers, and sRGB when the platform refuses those numbers.

A refused image draws nothing. Every input ends in pixels or a refusal; a fault inside
the decode that no check names is refused as `Other`. An `OutOfMemoryError`
propagates.

**On the face.** `PassFront` decodes an image only when it draws it: the icon is not
decoded while the logo draws; a footer is decoded only on a boarding pass; a strip only
on an event ticket, a store card or a coupon; a thumbnail only on a generic pass or an
event ticket with no strip; and a background only on an event ticket with no strip. An
event ticket's strip rules out its background and thumbnail whether the strip decodes or
is refused. Each image is clipped to its slot, the card's shape clips everything the
face draws, and no image is drawn over the signed name's line, the badge, the expired
label or the code panel. The footer sits on the face's ground above the white panel,
never inside it. The strip has the primary fields' place, under the badge. An event
ticket's background lies under the whole face: the name line, the badge and the fields
are drawn over it, and the code panel is opaque white over it. Which image draws depends
on the pass file, the locale, the screen's density and whether the face is washed
(section 5: no background, the others without their colours), never on signature status.
No parameter turns the images off, and only `showExpiredOverlay` changes them: off, an
expired pass draws its own. A refused logo gives its slot to the icon and a refused icon
to the letter tile, and the face then draws as it does for a pass without that image.
Any other refused image leaves its slot empty at the size it had, so nothing else on the
face moves. The footer is fitted whole in its strip. The thumbnail's slot takes the
image's shape from its header, held between 2:3 and 3:2, and an image outside those
shapes is cropped to the slot, never stretched. A strip's slot is as wide as the card
and as high as PassKit's strip box for the style, whatever the image's header says and
however much text stands over it. The image is cropped to it, never stretched, the field
over it keeps the pass's colours, or takes the wash ink on a washed face, and a value
too long for the slot runs on under it over the face's ground. So the largest sharp
picture a pass can put on its face is that box, a row's gap under the badge, or with the
badge off where the badge would stand. No image takes its size from its decoded pixels:
each is measured at the size its slot fixed, so in a host that gives the face no width
bound a strip or a footer, whose width is the face's, is not drawn. The background is
cropped to the card and blurred by its decode alone: decoded inside 18 x 22 pixels and
drawn scaled up with filtering, with no render effect and no other reader of its bytes.
That box bounds the bitmap, not the decode's time: every row of the file is still read,
so a background at the source ceiling costs what any image there costs (Residual risk,
below). The images carry no content description.

The line between a boarding pass's origin and destination, with the pictogram for its
`transitType`, is not a pass image: the kernel draws it from paths compiled into it, in
the pass's label colour or the wash ink on a washed face, and decodes nothing for it.

Issuer text cannot take the kernel's parts of the face either. Every issuer text in the
header has a line cap, so the header is never taller than the logo slot or two lines of
header text, whichever is taller, and that is the most a pass can lower the signed name
and the badge. On a washed face the kernel's label has no cap: where the row is
narrower than the label it wraps, and the header is taller by the label's own lines
(section 5). Every issuer text is cut a little past its own bounds, so marks stacked on a
letter are not drawn over the name line, the badge or another slot; a code's `altText`
is cut short of the symbol above it; and inside the name line a user label and the
signed name are each cut at the gap between them. Field text below the header has no
line cap, and long values or many fields push the code panel down the face, as far as
the face's tallest height (below). The code
panel is literally white with its `altText` painted black, whatever colours the pass
declares and whatever the host's type carries, and the `altText` cannot be selected; a
colour glyph in it, such as an emoji, keeps its own colours. A washed face's panel is
the same white, undimmed (section 5).

Where the host sets the width, a pass's text cannot set a height, or its code a bitmap,
that the platform refuses to lay out or draw. Compose throws on a layout of 16,777,216 px or more on a side, and on a
fixed size over 262,142 px tall beside a width under 8,191 px, which a child that fills
its parent is given, as the face's background is. So where a host leaves the height
open, as a vertical scroll does, `PassFront` is laid out at most 32,766 px tall and
`PassBack` at most 131,071 px; a smaller height from the host stands, and a host that
asks either for its intrinsic height is told no more than the bound. A row that starts
past the bound is given no height and the row that crosses it is cut there: on a face
the fields past it and then the code panel, on a back the fields past it and any link
in them, with nothing to mark the cut. The signed name, the badge and a washed face's
label are among the face's first rows and are drawn as on any face. Android throws on
drawing a bitmap of over 100 MB, and ZXing's Code 128 writer widens its matrix with the
message, so a pass's code is drawn from a bitmap of at most 1,048,576 pixels: a matrix
over that is not made into a bitmap, a Code 128 message too long for any symbol of it
to fit is never encoded, and the panel shows the described blank of a code that cannot
be encoded. Two things these do not hold. The width: a face with no width bound takes
its content's width, so the host gives `PassFront`, `PassBack` and `PassImportConfirm`
a width of its own, never an open one and never their intrinsic width (`SECURITY.md`,
the app's controls). And the work: every field is still composed and
measured, and a code is encoded on the thread that composes it, so the time and memory
a pass costs have no ceiling (`SECURITY.md`, Known residuals; ADR 0003, "a face and a
back have a tallest height").

A host may give `PassesTheme` a display face: a text style and a predicate saying which
code points its font draws (ADR 0003, display face). The face draws `logoText` and
primary field values in it, and nothing else: the signed name's line, a user label, the
letter tile, the badge, the expired label, a code's `altText` and every other field's
text keep the type they have without it. From the host's style it takes the font family,
the weight and the letter spacing, and no colour, size or paint the style states. The
font is the host's own: one with colour glyphs keeps its colours, on a washed face too
(section 5, what it does not hold), so a host gives a display face with none. A string
takes it only when the predicate accepts every code point in it, judged as it is drawn
and without the isolates the face adds; otherwise the whole string keeps the regular
type, so no word mixes two faces, where a glyph from another face could pass for part of
the name. No trust signal rests on it. That the predicate is true to the font is the
host's to hold: one that accepts a code point the font does not draw gets that glyph
from a fallback face. Issuer text in the display face reads as the host's own headings
do where the host sets those in it, and what bounds that is position, as for artwork: it
is inside the card.

**Reuse and concurrency.** At most two pass image decodes run at once in the process. A
host may hoist a `PassImageCache` and pass it to every `BoundedImage` in a list, or to
`PassFront` on a detail screen. It keeps what those decoded or refused, keyed by the
image bytes and the bounds, and drops the least recently used entry once the decoded
pixels and image bytes it holds pass a budget the host sets (32 MiB by default). An
entry over the budget is not kept. Through its public API the host can construct the
cache and clear it, nothing else: it cannot put a bitmap in, take one out or change the
limits above, which every decode meets before its result is kept. A cached image is
drawn without a decode. A cached refusal is not decoded again but is reported to
telemetry each time a row shows it, as a fresh one is, so a host can draw its own
fallback from the event and deduplicates if it wants a count per image. Two rows that
decode the same image at the same moment share the first result kept. A decode that has
started is kept when its row leaves composition, unless the cache was cleared since the
row asked for it; one still waiting for a decode slot then never runs.

**What every host must do.** Draw pass images and stored document thumbnails only
through `BoundedImage`, or leave them to `PassFront`, and decode their bytes with no
platform image codec in its own process (`SECURITY.md`, the app's controls). The claim
that no native image codec reads them holds only then. The host's test: no call site
outside `BoundedImage` hands those bytes to `ImageDecoder`, `BitmapFactory` or an image
loader.

**What a host that keeps a cache must do.** Clear it after the composition that drops a
deleted pass's or document's row, for example from an effect keyed on the list's items.
A `PassImageCache` keeps a deleted item's image bytes and decoded pixels in memory until
then, and the kernel cannot see a deletion. A cache passed to `PassFront` is held to the
same rule. An import surface passes `PassFront` no cache, so the bytes and pixels of a
file the user declines are not kept (ADR 0003, face amendment). A row that composes
after the clear but before that composition decodes and keeps the image again, so
clearing as soon as the list's data drops the item is too early. The host's test: once a
deleted item's row has left composition, the list's cache has been cleared.

**Residual risk.** No native image codec reads a pass image, but native code still sees
its bytes: the platform's zlib (`java.util.zip.Inflater`) inflates the image data and a
kept colour profile in the app process, as it inflates every archive entry on import. A
memory-safety bug in zlib that crafted data reaches is code execution in the app
process, with everything the process can reach (`SECURITY.md`, Known residuals). An
image in a stored pass is inflated each time it is shown and not already cached, so at
least once in each app run that shows it. `PassImportConfirm` draws `PassFront`, so it
inflates the images the face draws (the logo or icon, and what the pass's style draws: a
footer, a strip, a thumbnail, or a thumbnail and a background) of a file the user has
not yet accepted, each time it shows one, with no cache. The decoder itself is Kotlin: a
bug in it is a refusal, a wrong picture, or time and memory within the limits below, not
memory corruption. What a decode costs was measured only for the cases named here:

- Time. On arm64 emulators running the debug test build, against the platform's own
  decode at the same output size. 8-bit images as Android encodes them: a 480 x 150
  RGBA logo took 1 to 2 ms, a 1125 x 369 RGBA strip 12 to 16 ms against 9, a 2048 x
  1536 RGB image 46 to 57 ms against 35, and a 4096 x 4096 RGBA gradient 59 ms on API
  28 and 68 ms on API 34, against 49 and 31. The slowest case measured, 4096 x 4096
  16-bit RGBA with zero-filled rows under the Paeth filter, took 1.5 s non-interlaced
  and 1.3 s interlaced on API 28, against the platform's 1.1 and 2.5 s, and 1.0 and
  1.3 s on API 34, against 0.3 and 0.8 s. Other content can cost more. A slow phone
  takes several times as long. No test pins these figures.
- Memory. Each decode holds its output twice while it builds the bitmap, 4 bytes a
  pixel each: once in an array on the Java heap and once in the bitmap. At the default
  bounds that is up to about 15 MB each. It also holds two rows of the source and no
  full-size copy of it, interlaced or not, and remembers at most the six chunk kinds
  it keeps, however many chunks the file has. Two decodes at once hold two of those. A
  decode that exhausts memory can take the host process down; an `OutOfMemoryError`
  from it propagates to the host.
- A `PassImageCache` holds image bytes, every chunk included, and decoded pixels in
  process memory, never on disk. After eviction or a clear they stay until nothing
  references them: a row still on screen may be drawing the bitmap, and it is not
  recycled. The kernel does not clear the cache on its own, on deletion or under
  memory pressure.
- Image data that inflates and unfilters cleanly draws whatever pixels it holds; no
  CRC is checked. A file the PNG format calls invalid can draw: one that ends after
  its image data, or carries a chunk the decoder skips that the format forbids.
- What the decoder does not apply: an EXIF orientation, a gain map, a `cICP` colour
  description, and a tone curve stored as a table other than sRGB's.

**How tested.**

- `passes-core`'s `PngDecoderTest` pins, on the JVM: for every colour type and bit
  depth the format allows, interlaced or not, at four sizes, that a PNG written from
  known samples with every filter type in turn is read back by `javax.imageio` as
  those samples and decoded by `PngDecoder` to the RGBA they define. Also the tRNS
  keys for grey and RGB, palette transparency and an index past the palette; image
  data split into one-byte and empty chunks; the middle-pixel sampling and the output
  sizes the platform gives; the refusals from the header (not a PNG, over the ceiling,
  over the side cap, an output too large for one array) and of malformed files (an
  undefined header, a missing or ragged palette, an undefined filter, image data
  short, cut, corrupt or asking for a dictionary, a chunk cut short before the image
  data); that nothing after the image data is read, that metadata chunks are skipped
  and that 10,000 chunks of other kinds are walked past; that every cut of a file and
  3,000 corrupted files each end in a result; and the premultiply rounding for every
  value and alpha. `PngHeaderTest` pins the header read.
- `PngColorSpaceTest` pins the colour space: a readable profile first, then an sRGB
  chunk, then gAMA and cHRM each in force without the other, adapted to D50 (sRGB and
  Display P3 primaries held to their known matrices); a matrix profile with each
  parametric function and each curve form; the profile caps at 262,144 bytes and one
  byte over; each profile shape and each set of numbers that is passed over; and 3,000
  corrupted profiles, each read or passed over.
- `BoundedImageDecodeTest` pins, under Robolectric: the ceiling's parity with the
  parser default, the refusals from the header, and the colour space tagged: the named
  space when the numbers match one, the PNG's own numbers otherwise, and sRGB for
  numbers the platform refuses.
- `BoundedImageDecodeInstrumentedTest` runs on devices (CI on API 28, 31, 34 and 36):
  an image over the bounds comes back inside them and reports nothing, an image inside
  them keeps its size, a 4096 x 4096 image decodes to 1365 x 1365, interlaced or not,
  an image one column over the ceiling is refused at bounds below, at and above the
  default, real JPEG, WebP and GIF files are refused as not PNG, and a 16-bit PNG
  decodes to 8 bits a channel at source size and downsampled. Against the platform's
  own decode of the same file into memory: an sRGB PNG with and without alpha gives
  the same pixels, at source size and divided by four; an interlaced 4-bit palette
  image with transparency gives the same pixels; a 16-bit RGBA image comes within 2 of
  each byte, where each rounds 16 bits to 8 its own way (skipped where the platform
  will not decode it to 8 bits); and a Display P3 PNG with metadata gives the same
  pixels and colour space, a fixture that must decode as Display P3 on API 34 and up.
  A PNG carrying 32 MB of inflated text decodes for under 4 MB of native heap; the
  platform's own decode of it must cost over 16 MB on API 34 and up, and the test
  skips on a lower level where it does not. A PNG with a gain map decodes without one;
  the platform's own decode must read one on API 36 and up, and the test skips on API
  34 where it does not. PNGs encoded as the document importers encode them, at 600 x
  800, 600 x 450 and 2048 x 1536, decode inside tile bounds.
- `PassImageCacheTest` pins, under Robolectric: a cached image is not decoded again
  and the same bytes at other bounds are another entry; without a cache every load
  decodes; two loads of one image at once share one result; a decode that started is
  kept when its caller leaves, dropped when the cache is cleared during it, and never
  run when cancelled while waiting; at most two decodes run at once; pixels, image
  bytes and the per-entry overhead count against the budget; a cached image draws in
  the first composition; a refusal is reported on each entry, with a cache or without
  one, and by each of two rows showing the same cached refusal. `ByteBoundedLruTest`
  pins the eviction order, the budget arithmetic, the first value winning and a value
  from before a clear being dropped. Two tests in `BoundedImageDecodeInstrumentedTest`
  run on a device: a decoded bitmap counts at least a byte a pixel against the budget,
  and an image decoded once draws from the cache in the first frame it is shown again.
- `PassFaceTest` pins, under Robolectric: the logo in a slot of its own shape, the icon
  for a missing or refused logo, the letter tile for neither, a cached refusal falling
  back in the first frame and still reported; that the icon is not decoded while the
  logo draws and that a role a style does not draw is never decoded, each read from the
  refusals a decode would report; that a face whose logo, square or wide, is refused for
  its size lays out as the face of a pass with no logo; that the slot overlaps neither
  the name line, the badge nor the code panel; that header text of any length leaves the
  signed name where it was; that the images and the tile are silent to TalkBack; that
  `PassImportConfirm` runs the same decode; and that one pass draws the same face at
  every signature status. `PassFaceBodiesTest` pins the footer and the thumbnail: only a
  boarding pass keeps a slot for a footer and only a generic pass or an event ticket for
  a thumbnail, and each is decoded there; the footer sits under the fields and above the
  code panel, the thumbnail at the end of the first primary field; neither overlaps the
  name line, the badge or the code panel; a refused one leaves its slot empty and moves
  nothing, and one declaring more than the ceiling is refused with the face still inside
  its shape; both are silent to TalkBack and the same at every signature status; and in
  a host with no width bound a footer takes no width from its picture.
  `PassFaceRolesTest` pins the table of the image kinds each style draws: that only an
  event ticket with no strip draws a background, and that a strip found only among one
  locale's images rules the background and thumbnail out for every locale.
  `PassFaceStripTest` pins the strip, and an event ticket's background and thumbnail:
  the strip from edge to edge of the face under the badge, as high as its style's box,
  with the first primary field over its foot inside the face's insets, at the strip's
  right in a right-to-left layout; a long value running on under the strip, uncut, with
  the strip at its own height; a refused strip, or one whose header declares another
  shape, moving nothing; the strip staying under the badge in a face of capped height;
  in a host with no width bound, a strip one pixel high laying the face out as a refused
  one does, with no width of its own; a background across the whole face; beside a
  strip, drawn or refused, an event ticket's background and thumbnail never decoded; a
  refused background or thumbnail moving nothing, and a strip or a background over the
  ceiling refused with the face in its shape; the strip and the thumbnail overlapping
  neither the name line, the badge nor the code panel; all of them silent to TalkBack
  and laid out the same at every signature status. `PassFaceImageBoundsTest` pins the
  face's bounds at twice the slot and never over the default, at any density, the
  thumbnail's slot between 2:3 and 3:2 whatever its header declares, and the
  background's fixed box. `LetterTileTest` pins the tile's letter: a letter or a digit,
  never an emoji. `PassFaceStripInstrumentedTest` reads pixels on a device: a strip's
  own pixels from edge to edge of the face with the primary field over it in the pass's
  colours and nothing between; a strip wider than its slot cropped and not stretched,
  and not mirrored in a right-to-left layout; a refused strip or background leaving the
  face's ground; no ink added to the strip's top edge, the badge or the name line by
  marks stacked on a field that fills its strip; a background's hard edge drawn as a
  ramp at least half as wide as one of its decoded pixels is drawn, inside the card's
  rounded shape; over a background, the badge in its own colours, the code panel white
  and the name line in the pass's label colour; an event ticket's thumbnail over its
  background; no background pixel on an event ticket that has a strip; a strip and a
  background painted the same at every signature status. `PassFaceInstrumentedTest`
  reads pixels on a device: the logo's own pixels inside its slot, the tile in the
  face's colours at any name, one that opens with an emoji included, the face cut to its
  rounded shape, the code panel white with black ink under pass colours, the footer
  fitted on the face's ground with the panel under it still white, a thumbnail wider
  than its slot cropped to its rounded shape and not stretched, the route line in the
  pass's label colour with a pictogram of its own for each transit type, and no ink
  added by eighty marks stacked on one letter: to the badge or the name line from the
  text around them, display type included, to the code from its `altText`, or to the
  signed name from a user label. A control in the same tests holds that the device
  stacks those marks further than the cut allows. `OnlyBoundedImageTakesImageBytesTest`
  reads the sources: `BoundedImage` is the only public function, constructor or property
  in `passes-ui` whose signature names `ImageBytes`.
- `PassSurfaceHeightTest` pins the tallest heights under Robolectric, in a vertical
  scroll: a face with a background, a face and a back whose text is taller than any
  size Compose lays out, and every style with such text in every field, each laid out
  no taller than its bound, and the first three short of it by less than a line; a face
  and a back in a row sized by its least or its greatest intrinsic height, the same,
  and the row told no more; the signed name, the badge
  and a washed face's label drawn inside a face at its bound, and its code panel left
  less than a line; a face and a back under their bounds as tall as what they hold; and
  a host's smaller height standing. `SurfaceHeightTest` pins the bounds against
  Compose: each is a fixed size it takes, the face's beside a width of 65,534 px and
  the back's beside 8,190 px; twice the back's is one too, and a pixel more is not; a
  smaller height from the host stands; an open width is left open; beside a wider
  width the height, and what an intrinsic height is held to, is one Compose pairs with
  it; and a sum of rows that wraps past the largest Int is held as one too tall.
  `PassBarcodeMatrixTest` pins
  the code's budget against the pinned ZXing: a Code 128 symbol over it is refused,
  whether its message is never encoded or the writer's matrix comes back too large; one
  inside it is the writer's own matrix; no QR, Aztec or PDF417 symbol the writer
  returns is refused; and a Code 128 message is refused unencoded only when its
  smallest symbol, all digits, is over the budget. `PassFaceTest` pins that such a code
  leaves the described blank of its size. `PassSurfaceLimitsInstrumentedTest` runs on a
  device, where the platform's refusals are: a face with a Code 128 of the longest
  message, and one whose message changes code set at every character, shows the
  described blank and draws; `BarcodeView` draws a blank of its minimum size for the
  second; a face at its bound over a background draws; and a back at its bound draws.
  None pins a host's width, or the time or memory a pass costs.
- `PassFaceDisplayFaceTest` pins the host's display face under Robolectric, with a
  predicate that refuses everything but printable Basic Latin, the isolates included:
  on `logoText` and every primary value of every style, on `PassImportConfirm`'s face
  and not on the confirm's own words, and on a washed face in the wash ink; a string
  with one refused code point drawn exactly as with no display face, and each string
  judged alone; a string judged after `pass.strings` and after value formatting; only
  family, weight and letter spacing taken from a host style that states every other
  attribute; a route's two ends judged apart and drawn at one size, each end sized in
  the style it is drawn in; a display face handed to a face already shown, and taken
  away again; and no other text on the face taking it, the name line, a user label, the
  letter tile, the badge, the expired label and `altText` included.
  `DisplayFaceStyleTest` pins the pick itself: the line feed that is not asked about, a
  carriage return and a bidi control that are, and a code point past the basic plane
  arriving whole. `DisplayFaceReachTest` reads the sources: `PassesTheme` alone
  provides the display face; one function reads it; only the header's `logoText`, a
  primary field's cell and a route's two ends call that function; and only the primary
  fields draw that cell. `ComposableSurfaceLockTest` pins `PassesTheme` to its three
  parameters and one overload, and `DisplayFace` to a style and a predicate. None can
  pin that a host's predicate is true to its font, or that its font has no colour
  glyphs.
- `PublicApiSurfaceTest` pins `ImageRenderBounds.Default` to 1920 x 1920 and rejects
  non-positive dimensions at construction. It pins `PassImageCache` to a budget-only
  constructor and `clear()` with no companion methods, its 32 MiB default, and its
  refusal of a non-positive budget. `ComposableSurfaceLockTest` pins `BoundedImage` to
  six parameters and one declared overload.

## Out of scope for `passes-ui`

The trust claim "encrypted at rest" is `passes-storage`'s problem; this module does
not re-state it. Signature verification and the chain check behind each status are
`passes-core`'s (`SECURITY.md`); this module displays the result.

This module's contribution to the audit trail is exactly the six surfaces above.
