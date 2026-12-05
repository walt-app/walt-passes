# ADR 0001: passes-core public API

- Status: Accepted
- Decision context: `decision-wlt-0tn-q1` (lenient signature policy), `decision-wlt-0tn-q3` (full localization, secure deletion), `decision-wlt-0tn-q5` (library shape), in [`docs/brainstorm-decisions.md`](../brainstorm-decisions.md)

## Context

`passes-core` is the pure-Kotlin/JVM module that performs all PKPASS parsing, signature verification, and modeling for Walt's pass handling. It must:

- Run identically on Android (Walt's wallet) and on a JVM CI host (audit tooling, fuzzers), so it cannot import `android.*` or `java.util.Locale`.
- Surface trust-relevant information without forcing the consumer to inspect exception messages, since the UI must distinguish *tampered* from *malformed* from *unsupported*.
- Make it structurally impossible for a consumer to log pass content through the telemetry hook, so the trust claim "pass content never appears in logs or telemetry" survives careless integration.
- Apply lenient signature defaults (accept unsigned and self-signed archives, surface their status) per the q1 decision, while keeping a strict mode reachable for tests and audit tooling.

## Decisions

### D1. Sealed-interface result type, not `Result<Pass, Throwable>`

`PassParser.parse` returns `ParseResult`, a sealed interface with four arms: `Success`, `Tampered`, `Malformed`, `Unsupported`. Each failure arm carries a typed reason (e.g. `MalformedReason.ResourceLimitExceeded(ResourceLimit.JsonDepth)`).

Rationale: CLAUDE.md's rule of "Result<T> over exceptions" was written against typical I/O failure spaces. The PKPASS failure space is rich enough that a `Throwable` would erase the partition the UI needs. Tampered and malformed must render differently (a tampered pass is a security event; a malformed one is a corrupt download), and both must be distinguishable from "your build of Walt doesn't know this pass style yet." Sealed interfaces preserve that partition at the type level.

### D2. `SignatureStatus` is the *successful-parse* trust band, not a failure type

Cryptographic *failures* during signature verification produce `ParseResult.Tampered`, not a `SignatureStatus.Invalid` arm. `SignatureStatus` only describes what level of provenance a successfully parsed archive carried: `Unsigned`, `SelfSigned`, `AppleVerified`, `CertChainIncomplete`.

Rationale: collapsing "tampered" and "weak signature" into one type would make it easy for a consumer UI to render them identically and forfeit the q1 lenient policy's purpose. The q1 policy is "accept and warn"; that requires a distinct type for "accepted but warn-worthy."

### D3. `TelemetryGuard` enforces PII safety structurally

`ParseSucceededEvent` and `ParseFailedEvent` contain only enums, counts, and durations. There is no `String` parameter anywhere in the `TelemetryGuard` interface. A consumer cannot call `guard.onParseSucceeded(serialNumber = pass.serialNumber, ...)` because the method signature refuses to accept it.

Rationale: this is the load-bearing implementation of the README trust claim. Documentation-only PII rules drift; type signatures don't. Reviewers should treat any future addition of a `String` (or `Pass`, or `PassField`) parameter to a `TelemetryGuard` method as a security-policy change.

The flattened `SignatureStatusKind` and `ParseFailureKind` enums exist so this telemetry contract can travel through metric backends that prefer string dimensions, without expanding the interface to take arbitrary strings.

### D4. No Android, no `java.util.Locale`, no `java.time` on the public surface

`passes-core` has no Android dependency. It depends on the Kotlin stdlib, `kotlinx.serialization`, BouncyCastle (PKCS#7 and X.509) and ZXing core (barcode encoding). Time is `PassInstant(epochMillis: Long)`; locales are `PassLocale(tag: String)` carrying a BCP-47 tag verbatim. Color is `ColorValue(rgb: Int)`.

Rationale: keeps platform types off the public surface, so the same module compiles for Android and a plain JVM without per-target shims. Consumers that already depend on Android or kotlinx-datetime do the conversion at the module boundary.

`java.time` is used internally on the JVM path (`OffsetDateTime` in the pass.json decoder, `Instant` / `LocalDateTime` / `ZoneId` in the encoder); the repo-wide minSdk is 28, where it needs no desugaring. The public surface carries `PassInstant`, never `java.time` types. A non-JVM target would also need replacements for the JVM-only pieces the implementation uses: `java.time`, `java.util.zip`, `java.security`, BouncyCastle and ZXing.

### D5. `ParserConfig` defaults are lenient on trust, restrictive on resources

Trust toggles default to accept-and-surface (`acceptUnsignedArchives = true`, `acceptSelfSignedCertificates = true`). Resource limits default to values that fit any legitimate pass observed in the FOSS field survey but cut off zip-bomb / JSON-bomb shapes far below process-OOM (10 MB archive, 256 entries, 16-deep JSON, 16M-pixel images, 32 MiB total inflated bytes).

Rationale: q1 establishes the trust posture; the threat model establishes the resource posture. They live in the same config object because a future "strict" mode (audit tooling) wants to flip both kinds of toggle together, and `ParserConfig.Strict` is a single named alternative.

### D6. `explicitApi()` and `public` everywhere

The Kotlin compiler is configured with `explicitApi()`. Every API element carries an explicit `public` modifier so that accidental visibility loss surfaces as a build failure rather than as a slow-burn breakage in a downstream consumer.

Rationale: walt-android imports this module directly. A removed `public` modifier becomes a downstream compile error rather than a silent API change.

## Consequences

- `passes-storage` and `passes-ui` depend on `Pass`, `ParseResult` and `SignatureStatus`.
- Adding a parameter to `TelemetryGuard` needs a security-policy review. That review gate is the point.
- KMP targets are not enabled, but nothing in the API surface forbids them.

## Open questions

- `BarcodeFormat` includes `Code128`; revisit if it complicates renderer surface area.

## Addendum: bundle reader and nested archives

D1 through D6 stand; D5 gains a nested-archive amplification row and D7 freezes the bundle surface.

### Amendment to D5: nested archives are a separate amplification class

A `.pkpasses` bundle, and any consumer superset of it, is a ZIP of ZIPs. D5's limits bound one archive and nothing bounds the sum across inner archives: a bundle of a few hundred inner entries each just under the per-archive cap inflates to gigabytes while every one is individually legitimate. Symlinks are not a vector at either layer: `java.util.zip` exposes no symlink attribute and neither reader touches the file system, so a symlink-shaped entry is plain bytes.

`PassBundleReader` reads the outer layer once and applies the `BundleConfig` caps before any inner archive is opened:

| Cap | Meaning | Default |
|---|---|---|
| `maxArchiveBytes` | outer compressed bytes, pre-checked against the declared size, then bounded while streaming | 256 MiB |
| `maxEntries` | entries in the bundle | 200 |
| `maxEntryBytes` | inflated bytes per entry (`ParserConfig.DEFAULT_MAX_ARCHIVE_BYTES`) | 10 MiB |
| `maxCumulativeBytes` | inflated bytes summed over every file entry | 256 MiB |

Both inflation caps are checked after every chunk, so a bomb stops mid-entry before a buffer materializes. Entries the allowlist declines and payloads behind a directory (`/`) name are drained through the same caps: counted, never handed out. Zip-slip names and duplicate names reject the bundle. Every input-driven failure is a typed `BundleRejection` arm (`NotAZipArchive`, `SourceUnreadable`, `UnsafeEntryName`, `DuplicateEntryName`, `LimitExceeded(BundleLimit)`), and a `BundleReadResult` carries counts only, so an entry name, which is attacker-controlled text, never reaches a result or telemetry.

The reader does not open, parse or validate an inner archive. Each accepted entry is delivered as bytes and the caller runs `PassParser` on it, so D5's per-archive limits and the D2 signature path apply to every inner pass unchanged.

Consumers: under the default config a skipped entry larger than `maxEntryBytes` rejects the whole bundle, since draining it costs what accepting it would. A consumer superset that carries documents next to passes must raise `maxEntryBytes` deliberately, and one that raises `ParserConfig.maxArchiveBytes` must raise `BundleConfig.maxEntryBytes` with it.

The stream chain lives in `internal/ArchiveStreams.kt`, shared by `extractSafely` and the bundle reader. A payload behind a directory-entry name pays `maxEntryBytes`. An `IOException` from the caller's stream during the magic sniff folds into `MalformedReason.NotAZipArchive` (the frozen `MalformedReason` has no `SourceUnreadable` arm).

### D7. `PassBundleReader` is the frozen outer-layer surface

Public in `is.walt.passes.core` and frozen the way D1 through D6 freeze the parser surface:

- `PassBundleReader` (fun interface; `read(PassSource, BundleEntrySink): BundleReadResult`). Companion: `MIME_TYPE` (`application/vnd.apple.pkpasses`), `FILE_EXTENSION` (`pkpasses`), `PASS_ENTRY_EXTENSION` (`pkpass`), `create(BundleConfig = BundleConfig())`.
- `BundleEntrySink` (fun interface) returning `BundleVisit` (`Continue`, `Stop`).
- `BundleEntry` (sealed): `Accepted(name, ordinal, bytes)` and `Skipped(name, ordinal)`. Plain classes, not data classes, so `toString` never prints the name.
- `PassBundleSniff` (`Bundle`, `NotBundle`, `Undetermined`; `RECOMMENDED_HEADER_BYTES` = 285) with `sniffPassBundle(header)`. A dispatch hint that judges the first local file header's name by `BundleEntryAllowlist.PkpassOnly`; never a trust decision.
- `BundleConfig` (data class) with the `DEFAULT_MAX_*` constants above.
- `BundleEntryAllowlist` (fun interface; sees the name only, never bytes) and `BundleEntryAllowlist.PkpassOnly`: root-level `<non-empty stem>.pkpass`, ASCII-only case fold.
- `BundleLimit` (`ArchiveSize`, `EntryCount`, `EntrySize`, `CumulativeSize`) and `BundleLimit.limitFrom(BundleConfig)`.
- `BundleReadResult` (sealed): `Completed`, `Stopped`, `Rejected(reason)`, each carrying `accepted` and `skipped` counts and nothing else.
- `BundleRejection` (sealed) and `BundleFailureReason` (eight values, one per arm and per limit) with `BundleRejection.toFailureReason()`.

Rationale, in the D3 spirit: no `String` travels in any result or failure type, so the "pass content never appears in logs or telemetry" claim extends to bundle entry names without a new `TelemetryGuard` method. No bundle event is added to `TelemetryGuard`. Adding a name, path or bytes field to `BundleReadResult` or `BundleRejection` is a security-policy change, not an API addition.

### D8. `PassEncoder` writes an unsigned archive; it never writes a `signature`

`PassEncoder.encode(pass, config)` turns a parsed `Pass` back into a `.pkpass` containing `pass.json`, `manifest.json`, the top-level role images, one `<tag>.lproj/pass.strings` per locale, and each localized image as `<tag>.lproj/<role>.png`. It returns `PassEncodeResult`, a sealed interface: `Success(bytes)`, `LimitExceeded(ResourceLimit)`, `InvalidLocaleTag` (payload-free, so no pass-derived text reaches `toString`; only a hand-built `Pass` can trip it). It exists for rows stored before ADR 0002 D3 retained archive bytes (`pass_archives`; at-rest consequences in ADR 0002 D9); a pass whose original bytes exist is exported byte-exact and never re-encoded.

Rationale: Walt's export container requires every pass entry to be a `.pkpass`, and a JSON projection of the model would be a second, Walt-only pass shape with its own parser, which the parallel-implementation rule forbids. The encoder is lossy by construction (it emits only what `Pass` keeps; `passTypeIdentifier`, `teamIdentifier`, `webServiceURL`, `authenticationToken`, `nfc` and extra barcodes are absent; lone surrogates in any string field become `?`) and the parser requires none of the dropped keys. `manifest.json` is written because the parser rejects an archive without one and rejects entries it does not list; it is the SHA-1 integrity index, not provenance (D2). No `signature` is ever written, so re-import is `SignatureStatus.Unsigned` under the default policy and `Tampered(SignatureCryptoFailure)` under `Strict`: nothing the kernel produces can be mistaken for issuer-signed. Output is checked against the same `ParserConfig` the parser enforces and is byte-deterministic for an equal `Pass` on the same device (fixed entry order, sorted keys, fixed local-calendar timestamp; deflate output can differ across zlib versions) so a consumer can hash it. Control characters are written as `\Uxxxx`, so output never holds a NUL byte the UTF-16 sniff could misread.

## Addendum: single-archive inflated-size cap (amendment to D5)

Per-entry (`maxEntryBytes`) and count (`maxEntries`) caps alone leave their product, about 1 GiB at defaults, as the ceiling on retained bytes: a small archive of many highly compressible entries could exhaust the host heap before manifest or signature checks ran. `ParserConfig.maxInflatedBytes` (default 32 MiB) bounds the sum of every entry's decompressed bytes, directory payloads included, checked while inflating. A breach is `MalformedReason.ResourceLimitExceeded(ResourceLimit.InflatedSize)`, flattened to `ParseFailureReason.InflatedSizeLimit`. `PassEncoder` honours the same cap.

The default is about three times the compressed cap, since pass members are mostly PNGs that barely compress. A consumer that raises `maxArchiveBytes` past `maxInflatedBytes` must raise `maxInflatedBytes` with it. A consumer with an exhaustive `when` over `ResourceLimit` or `ParseFailureReason` gains one arm.

## Addendum: a bad `.strings` file drops its locale, not the pass

A `<locale>.lproj/pass.strings` that fails to decode or parse is left out of `Pass.locales`; the pass still parses, and the renderer falls back as for any missing locale. Integrity is untouched: manifest and signature checks run over every archive entry before any `.strings` file is parsed, so a tampered file is still `Tampered(FileHashMismatch)` whatever its content. Resource limits still fail the whole pass: `maxLocaleCount` is checked before parsing, a value over `maxJsonStringBytes` is `ResourceLimitExceeded(JsonStringSize)`, and the caps on what a pass keeps (addendum below) apply to every key and value. `MalformedReason.InvalidStrings` and `ParseFailureReason.InvalidStrings` stay on the surface so consumers' exhaustive `when`s compile, but the default parser no longer returns them.

Amendment to D3: `ParseSucceededEvent` has `droppedLocaleCount: Int = 0`, a count like `localeCount` that carries no locale tag or file content.

Grammar: the `.strings` parser reads a subset of Apple's old-style property-list strings grammar wider than `"key" = "value";`: `'`-quoted and unquoted tokens (`[A-Za-z0-9_$/:.-]`), the `"key";` shorthand, an optional enclosing `{ }`, ASCII-range octal escapes, `\a \b \f \v \'`, a backslash before a line break, UTF-32 BOMs, and BOM-less UTF-16 recognised by its NUL-byte pattern. The value cap also applies to a shorthand key that becomes its value and to unquoted values.

Deliberate divergences, where Apple's parser accepts input this one rejects (the locale is dropped): unknown escapes such as `\x`, `\U` with fewer than four hex digits, octal `\200` to `\377`, an unterminated block comment, trailing text after the last entry, XML and binary-plist `.strings` files, and BOM-less files that are not UTF-8 or UTF-16 (no single-byte fallback, which would bring back the silent mis-rendering the strict decoder exists to prevent). Also rejected: lone surrogates, unterminated strings and non-string values.

## Addendum: an image that is not a PNG is left out, not the pass

A top-level `*.png` entry is kept in `Pass.images` only when it starts with the PNG signature and an IHDR chunk declaring non-zero sides. Any other bytes under an image name (another container, a truncated file, an empty entry) are left out; the pass still parses and the renderer falls back as for any missing image. Every image kept therefore has a readable header for the pixel cap. Integrity is untouched: manifest and signature checks run over every archive entry first. The resource limit still fails the whole pass: a PNG over `maxImagePixelCount` is `ResourceLimitExceeded(ImagePixelCount)`.

Amendment to D3: `ParseSucceededEvent` has `droppedImageCount: Int = 0`, a count like `imageCount` that carries no entry name or content.

`PngHeader` is public: `PngHeader.read(bytes)` returns the declared width, height and interlace flag, or null, and decodes nothing. It is the parser's test, and `PngDecoder` applies the same one first. The parser is not the control for what gets decoded, since rows stored before this rule and `ImageBytes` a consumer builds never pass through it; `BoundedImage` is (`passes-ui/TRUST_CLAIMS.md` section 6).

`PngDecoder` is public: `PngDecoder.decode(bytes, maxWidthPx, maxHeightPx, maxSourcePixels)` decodes a PNG in Kotlin to premultiplied RGBA at a whole-number division that fits the box, with the colour space the PNG declares as numbers (`PngColorSpace`), or returns a `PngRefusal`. It is the one decode of a pass image to pixels, so that no native image codec reads pass image bytes; `passes-ui` builds its bitmap from the result (ADR 0003, "Amendment to D5: `BoundedImage` decodes in Kotlin"). It lives here, not in `passes-ui`, because it needs no Android type and is tested on the JVM against `javax.imageio`. The parser does not decode: `Pass.images` holds each entry's bytes as the archive carried them.

`PassEncoder` writes whatever images a `Pass` holds. One that is not a PNG carries no pixel cap there and is left out again when the archive is parsed.

## Addendum: caps on what a parsed pass keeps (amendment to D5)

The byte caps bound what the parser reads, not what that text becomes once stored and loaded, and the consuming app loads every stored pass at launch. Measured before these caps: seven `.strings` files of control characters, a 30 KB archive, stored as 166 MB of JSON and took 5.9 s to load on an API 34 emulator at every launch; a `.strings` file of short keys held 706,000 entries, and seven of them retained 452 MB and exhausted the heap; drawing a 1 MiB name on one line took 1.76 s on the main thread; a signature carrying 9,000 certificates peaked at 105 MB (41 MB with the cap, almost all of it BouncyCastle's ASN.1 parse of the blob).

| Cap | Default | Applies to | Over the cap |
|---|---|---|---|
| `maxNameChars` | 256 chars | serial, organisation, description, `logoText`, field keys and labels, barcode alt text, locale tags | `NameLength` |
| `maxValueChars` | 8,192 chars | field values, barcode message, each `.strings` key and value | `ValueLength` |
| `maxStringsEntries` | 1,024 | distinct keys in one `.strings` file | `StringsEntryCount` |
| `maxStringsChars` | 1,048,576 chars | keys and values of every locale together | `StringsSize` |
| `maxCertificates` | 8 | certificates in the signature, counted before any is built | `CertificateCount` |

Text caps count UTF-16 chars. A pass over any cap fails whole as `Malformed(ResourceLimitExceeded(limit))`, like every other limit; nothing is truncated or dropped. Each `ResourceLimit` arm has a matching `ParseFailureReason`. `maxJsonStringBytes` still bounds each `pass.json` string token before kotlinx parses it, and each `.strings` value's UTF-8 size. `PassEncoder` checks the same caps, so a row stored before them that breaks one now gets `LimitExceeded` when re-encoded. Real passes sit far below them.

Not capped: how many fields a pass holds. A 4 MiB `pass.json` held 153,000 short fields when measured; storage's text ceiling stops that at about 66,000, few enough to load at launch but not to draw at once in a detail view that composes every field.

A barcode's `messageEncoding` must name UTF-8, ISO-8859-1, US-ASCII or UTF-16, by its name or a common alias, in any case (`BarcodeMessageEncoding.of`). On Android every charset, these four included, is an ICU converter in native code (each is `CharsetICU` on an API 34 emulator); the allowlist keeps pass input from choosing among the roughly two hundred others, stateful multi-byte converters such as ISO-2022 and HZ among them, that only this path would reach. A barcode naming another is dropped like one with an unknown format, and the next entry is tried. `passes-ui` resolves the charset through the same enum, so rows stored before this rule never reach `Charset.forName` either; such a row's barcode renders the placeholder, and survives export only to be dropped on re-import. A barcode declared in a legacy charset such as windows-1251 no longer renders.

`PassParser.parse` catches any `Throwable` the pipeline raises, an `OutOfMemoryError` included, and returns `Malformed(InvalidPassJson)`. A throw from the consumer's own `TelemetryGuard` is not caught. No new `MalformedReason` arm, so consumers' exhaustive `when`s compile; with the caps in place, the catch firing means a kernel bug.

Not adopted: JSON limits on `manifest.json`. A 1.9-million-deep manifest fails to parse in 1 to 3 ms.

A consumer with an exhaustive `when` over `ResourceLimit` or `ParseFailureReason` gains five arms. Storage adds its own ceiling on encoded text (ADR 0002, "Addendum: a ceiling on stored pass text").

## Addendum: what a pass's face reads (`logoText`, `transitType`, localized images, the image pick)

`Pass` gains three fields. They are appended and required like the rest, so a caller that builds a `Pass` cannot drop one without saying so.

- `logoText`: the root `logoText` as the file states it, null when absent or not a string. It is a name under `maxNameChars`, and a renderer looks it up in `pass.strings` as it does `organizationName`.
- `transitType`: `Air`, `Boat`, `Bus`, `Train` or `Generic`, read from the `boardingPass` node. A missing value, a value that is not a string and a name this kernel does not know all read as `Generic`. On every other style it is null and the key is not read. This replaces the earlier note on `PassType` that left a boarding pass's subtype to the localized strings.
- `localizedImages`: the images under `<locale>.lproj/`, by locale and role.

### Localized images are held to the rules for top-level images

An entry is a localized image when its name is `<locale>.lproj/<role>.png`: one directory below the root, a non-empty locale, and a basename from the role table in any ASCII case. Nothing else under a `.lproj` directory is read as an image. The fold is ASCII-only for top-level names too, as D7's bundle allowlist is, so a non-ASCII letter such as U+212A, which Unicode lowercases to `k`, names no image.

These entries were already extracted and checked. The archive, entry-count, entry-size and inflated-size caps, the zip-slip rules, and the manifest and signature checks run over every entry before any is kept, so a localized image adds no bytes that the per-archive caps did not already bound, and a tampered one is `Tampered(FileHashMismatch)`.

What is new is that the parser keeps them, under the tests a top-level image meets. One is kept only when `PngHeader` reads it and is left out otherwise; a header that declares more than `maxImagePixelCount` fails the pass as `ResourceLimitExceeded(ImagePixelCount)`. `maxLocaleCount` now counts every locale that holds a `pass.strings` or an entry under an image name, once, before any PNG test, and a locale tag over `maxNameChars` fails the pass whichever kind of entry carries it. A locale whose images were all left out is no key of `localizedImages`.

So some archives that parsed before now fail whole: one with a localized PNG over the pixel cap, one whose image-only locales take it past `maxLocaleCount`, one with an image-only locale tag over `maxNameChars`, and one with a `logoText` over `maxNameChars`.

Amendment to D3: `imageCount` and `droppedImageCount` count top-level and localized images together. No field is added.

`PassEncoder` writes all three fields (D8), `transitType` on a boarding pass only, where a null one re-parses as `Generic`. It checks the tag of a locale that holds an image as it checks a strings locale's, and applies the same pixel, locale-count and name caps, so its output is still accepted at the config it was encoded under.

### `pickImage` chooses one image for a kind, a locale and a density

`ImageRole` now states its `kind` (`ImageKind`: logo, icon, strip, background, thumbnail, footer) and its `scale` (1, 2 or 3). `Pass.pickImage(kind, locale, density)` returns one `PickedImage(role, bytes)`, or null when the pass carries no image of the kind:

1. A top-level image of the kind overrides every localized one of that kind. PassKit's documentation gives the same precedence to a top-level file over localized files of its name; here it is applied per kind, so a top-level `logo.png` also overrides a localized `logo@2x.png`. A kind with a top-level image draws what it drew before.
2. With no top-level image of the kind, the locale comes from the chain `resolveLocalizedStrings` uses (exact tag, language, `en`, smallest tag), run over the locales that carry the kind. PassKit documents no fallback for images; this one draws an image whenever the pass has one of the kind in any locale.
3. Within that one source the smallest scale at or above the density wins, else the largest below it. Variants are never mixed across sources, so a sharper variant from another locale is never drawn in place of the chosen locale's.

The pick reads no image bytes and decides nothing about trust: which image draws depends on the pass file, the locale and the density alone (ADR 0003, "The same for every signature status"). It is the one place the choice is made: a host that draws pass images takes them from it, and then draws what `PassFront` will (ADR 0003, "Images").

Consumers: every `Pass(...)` call site gains three arguments. A pass stored before this change holds none of the three (ADR 0002, "Addendum: `logoText`, `transitType` and localized images at rest").

## Addendum: a field's formatting keys

`PassField` gains `valueStyle: FieldValueStyle`, defaulted to `FieldValueStyle.None`, so a caller that builds a field positionally still compiles. It holds the six keys PassKit gives a field for printing its value: `dateStyle` and `timeStyle` (`DateStyle`: none, short, medium, long, full, from the `PKDateStyle*` names both keys share), `isRelative`, `ignoresTimeZone`, `numberStyle` (`NumberStyle`: decimal, percent, scientific, spell-out) and `currencyCode`. The value itself is unchanged: a JSON number's value is its JSON text, as before.

- A key that is missing, not of its JSON type or a name this kernel does not know reads as absent, as `textAlignment` does. A flag must be a JSON boolean; the string `"true"` reads as false.
- `currencyCode` is kept only as three ASCII letters, upper-cased, so it adds no issuer text and needs no cap of its own. Anything else, a non-ASCII letter that upper-cases to ASCII included, reads as absent.
- A pass keeps its first four distinct currency codes, in field order (header, primary, secondary, auxiliary, back); a field naming a fifth reads as having none. Each code builds a formatter when the pass is drawn, about 4 ms on an emulator, so without the cap a pass naming a new code on every field would make every field pay that (ADR 0003, "Field values print through one formatter"). Real passes name one.
- `PassEncoder` writes the keys the parser keeps, a currency code only in that shape and within that count, so a re-parse reads back the same style.

`passes-core` applies none of them. Formatting needs locale data the JVM does not have, the words for "today" and spelled-out numbers among them, so `passes-ui`'s `formatFieldValue` applies them on Android's ICU, and D4 is unchanged (ADR 0003, "Field values print through one formatter").

## Addendum: the encodings `manifest.json` and `pass.json` are read in

Both files were decoded as UTF-8 with no byte order mark, so a pass whose JSON starts with a UTF-8 BOM (#360) or is written in UTF-16 (#301) was refused as `Malformed(InvalidManifest)` or `Malformed(InvalidPassJson)`. Foundation's `JSONSerialization` documents UTF-8, UTF-16 and UTF-32 as its input, with or without a BOM, and passes in the first two shapes are in circulation. Both files now go through the decoder the `.strings` parser already used (`internal/TextDecoding.kt`): the encoding a BOM names (UTF-8, UTF-16 or UTF-32, either byte order), else UTF-16 where the NUL-byte pattern shows it, else UTF-8.

- Integrity is untouched. Each manifest hash is computed over the entry's bytes as the archive carries them, and the signature is verified over `manifest.json` as shipped, BOM included. Only the text handed to the JSON parser changes.
- The decode is strict: bytes that are not valid in the encoding fail the file, nothing is replaced with U+FFFD, and no single-byte charset is tried. This tightens `pass.json`. Malformed UTF-8 there used to be read with U+FFFD in its place and the pass imported with a wrong character; it is now `Malformed(InvalidPassJson)`. A manifest with such bytes is `Malformed(InvalidManifest)`. A pass stored from such an import is refused if its retained archive is parsed again (ADR 0002, "Rows stored before v9"). One leniency is the platform decoder's: the JDK reads UTF-32 that writes one character as two surrogate code points as that character; a lone surrogate fails.
- `maxJsonDepth` and `maxJsonStringBytes` are checked over the UTF-8 form of the decoded `pass.json`, not over the entry's bytes. The check scans bytes, and only in UTF-8 can no multi-byte sequence hold a quote, backslash, bracket or brace. In UTF-16 one letter can (U+2022 is `22 20` in UTF-16LE), which would hide nesting or a long string from the scan. `maxJsonStringBytes` therefore counts a string's UTF-8 bytes whatever the file is written in. The decode runs before the limits and is bounded by `maxEntryBytes`.
- Not read: UTF-32 without a BOM, which `JSONSerialization` takes and which fails as before; UTF-16 without a BOM whose first 64 bytes do not show the pattern, as when a letter with a zero low byte (U+4E00) sits there; and any legacy single-byte charset. A single-byte file is read as UTF-8 and, under the strict decode, fails unless its bytes above 0x7F are also valid UTF-8.

No public type changes. `PassEncoder` still writes UTF-8 without a BOM, and the original archive kept for export (ADR 0002 D9) holds the bytes as imported.

## Tests

`PassBundleReaderTest`, `PassBundleReaderSourceTest` and `PassBundleSurfaceTest` (D5 nested caps, D7); `SafeArchiveExtractorTest` and `PassParserTest` (inflated cap, locale drop, image drop); `PngHeaderTest` (the header read); `PngDecoderTest` and `PngColorSpaceTest` (the decode, held to `javax.imageio`, and the colour space); `PassEncoderTest` (D8); `StringsParserTest` (grammar); `PassContentBoundsTest` (caps on what a pass keeps, barcode encodings, the never-throw boundary); `PassImagePickTest` (the image pick); `PassParserFaceTest` (`logoText`, `transitType`, localized images and the ASCII name fold), with `PassEncoderTest` covering their encoding; `FieldValueStyleDecodeTest` (the formatting keys), with `PassEncoderTest` covering their encoding. `PassJsonEncodingTest`, with `ManifestVerifierTest` and `PassParserTest` (the encodings of the two JSON files, the `pass.json` limits in each, raw bytes for hash and signature).
