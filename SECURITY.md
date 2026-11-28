# Security policy

## Reporting a vulnerability

If you think you have found a security issue in walt-passes-android, please email **cole@walt.is** instead of opening a public GitHub issue.

Helpful things to include:

- A description of the issue and its impact.
- Steps to reproduce, ideally with a minimal `.pkpass` or code sample.
- Affected version (commit hash or release tag).
- Whether you would like to be credited if a fix ships.

## Scope

walt-passes-android is the open-source pass-handling kernel that ships inside the [Walt](https://walt.is) Android wallet. The most useful reports target one of:

- The PKPASS parser (`passes-core`): ZIP, JSON, image, signature, manifest verification, `.strings` parsing, locale handling, and the `.pkpasses` bundle reader.
- The document import surface (`passes-document-core`, `passes-pdf`, `passes-image`, `passes-document`): see `docs/PDF_THREAT_MODEL.md`.
- The ScannableCard generator (user-typed barcode / QR cards): see `docs/SCANNABLE_CARD_THREAT_MODEL.md`.
- Pass data storage (`passes-storage`): encryption-at-rest, key management, deletion, backup exclusion.
- Security-relevant UI flows (`passes-ui`): back-field link detection and the URL confirmation sheet, the signature badge, bounded image rendering.

Out of scope:

- Issues in the closed-source Walt Android app outside `core/data-passes` and `feature/passes`.
- Issues that require a rooted, unlocked-bootloader, or otherwise compromised device.
- Issues in third-party PKPASS files (issuer-side mistakes).

## Security-relevant design decisions

Intentional choices a reviewer should know up front. If the code does something different, that is a bug worth reporting.

- **Signature policy is lenient with provenance display.** PKCS#7 signatures and `manifest.json` hashes are verified mathematically; tampered passes are rejected. The certificate chain is checked for *display*, not for gating: self-signed and non-Apple-issuer passes are allowed to import, and the UI surfaces the verification result. `AppleVerified` means the signing certificate chains, through the certificates in the archive or the bundled WWDR intermediates, to one of the three bundled Apple root certificates (`passes-core/src/main/resources/is/walt/passes/core/internal/certs/SECURITY-CERTS.md`). The chain is checked when the pass is parsed, against the current date and with no revocation check: under the default lenient config a pass whose signing certificate has expired by then parses as `CertChainIncomplete`, and strict mode rejects it. `passes-storage` keeps the status it is given and never re-checks it. What `AppleVerified` does not establish is under Known residuals below. The load-bearing security control for malicious passes is the parser hardening below, not the signature check - a valid signature does not imply the pass content is safe to render or store. Lives in `passes-core`.
- **Parser is hardened against malicious input.** ZIP extraction is in-memory with bounded archive size, entry count, and per-entry size; entry names are canonicalized and zip-slip is rejected; the archive's allowed file types are limited to `.json`, `.png`, `.strings`, plus the root-level `signature` file. JSON parsing is strict (no polymorphic open types, no reflection, recursion-depth bound). A pass image is kept only when it starts with a PNG signature and header, and its declared pixel count is capped from that header; an entry under an image name that is anything else is left out of the parsed pass. `passes-core` decodes no image. Lives in `passes-core`.
- **Pass images decode as PNG only, in the app process.** `BoundedImage` reads the PNG signature and header from the bytes before the platform decoder is given them, so no other image codec parses pass bytes, whatever the bytes were stored under. The platform decoder is then given only the chunks that carry the picture (header, palette, transparency, colour space, image data): text, metadata, gain map and unknown chunks never reach it. A PNG declaring more than 4096 x 4096 pixels of area is refused, an interlaced one above 1920 x 1920, and a refused image is never decoded. The decode runs in the app process, not in an isolated one, at most two at a time. What that leaves exposed is under Known residuals below. A host may keep decode results in a `PassImageCache`, which holds image bytes and pixels in process memory only. A document's list tile takes the same path: it draws the PNG thumbnail the kernel encoded at import (at most 600 x 800, or up to 2048 px a side for an image or composite stored by an earlier kernel) and never the document's original bytes, which decode only in an isolated process. `passes-ui/TRUST_CLAIMS.md` section 6 states the limits and the residual risk. Lives in `passes-ui`.
- **Bundles of archives are capped at the outer layer.** A `.pkpasses` file is a ZIP of ZIPs, and the per-archive limits above bound only one archive. `PassBundleReader` applies `BundleConfig` caps (entry count, per-entry and cumulative decompressed bytes, outer compressed bytes) before any inner `.pkpass` is opened, then delivers each inner archive as bytes for the caller to run through `PassParser`, so the single-archive hardening and signature check run unchanged on every inner pass. Entry names never reach a result or telemetry. See ADR 0001 D5 amendment and D7.
- **`nfc` fields in a pass are parsed-and-ignored.** Importing a `.pkpass` cannot cause Walt to register a payment AID. The field is read for structural validity only; no code path exists to act on it. Deliberate, to avoid HCE conflict with Walt's payment feature.
- **`webServiceURL` is parsed-and-ignored.** Passes never trigger network calls from this library. No OTA pass updates, no push provisioning, no telemetry to issuers. `passes-core` and `passes-storage` make no network calls at all. Since schema v8 the original archive, including `webServiceURL` and `authenticationToken`, is retained at rest for byte-exact export, under the same encryption and backup exclusion as the parsed row; only `PassRepository.loadArchiveBytes` reads it (ADR 0002 D9).
- **Back-field URLs go through a visible confirmation sheet.** Only `http` and `https` URLs, phone numbers and email addresses in a pass's back fields are made tappable (`FieldLinkScanner`). A tap hands the host a typed intent (`B3UrlIntent`, `PhoneIntent`, `EmailIntent`), and the host shows the matching sheet (`B3UrlConfirmSheet`, `PhoneConfirmSheet`, `EmailConfirmSheet`), which displays the full destination before any external app is opened. The kernel builds no outbound `Intent` and opens nothing: the host opens the destination, and only from the sheet's confirm callback (see the app-held controls below). Lives in `passes-ui`.
- **No WebView and no HTML.** Back-field values render as plain text: markup in a value shows as its literal characters. The kernel contains no WebView and no HTML renderer, so there is no JavaScript, no CSS and no external image loading.
- **Pass data is excluded from Android Auto Backup.** The passes database is configured out of cloud backup and device-to-device transfer. Lives in `passes-storage` manifest rules.
- **Deletion is irreversible.** No trash bin, no undo. A delete removes the row and everything stored with it (images, locales, the archive, a document's thumbnail) in one transaction. SQLCipher turns on `secure_delete` for every keyed connection, so the deleted content is zeroed in its pages before they are re-encrypted and written at commit. The kernel sets no pragma for this; `SecureDeleteInstrumentedTest` pins that `secure_delete` is on and that the journal mode is the rollback journal (`delete`), not WAL. What can survive a delete is under Known residuals below. Pass images and document thumbnails the app keeps decoded in a `PassImageCache` are the app's to clear; see the app-held controls below.
- **Storage is encrypted with a Keystore-wrapped key.** SQLCipher database; its random 32-byte key is wrapped by an Android Keystore AES key, StrongBox-backed when the device offers it and TEE-backed otherwise. On a device with neither, the Keystore key is software-backed and the kernel does not refuse to run. It reports the backing it detects (`PassKeyProvider.keyBacking`), which can understate it (below API 31 a StrongBox key reads as `Tee`) but never overstates it. The Keystore key requires neither user authentication nor an unlocked device. While the database is open, its raw key is in app-process memory (ADR 0002, D2).
- **No pass content in logs or telemetry.** The `TelemetryGuard` interface in `passes-core` accepts only enum events and bounded numeric/categorical fields, never user-content strings. Enforced by API shape, not reviewer discipline.
- **walt-android consumes this code directly.** The closed-source Walt app does not parallel-implement any trust-claim-bearing logic. What you audit here is what ships on the device, apart from the app-held controls in the next item.
- **Some controls are the app's, documented here but not enforceable here.** The kernel cannot check these at runtime; each source named below states the test the app pins it with, or is expected to. Other obligations on the app are stated in the ADR, threat model or `passes-ui/TRUST_CLAIMS.md` section that sets them.
  - The kernel draws no provenance signal for a user-created card or a document on any surface, full screen included; the signal is the host's "Pass type" row, and the app must open a card's or document's detail surface only from its list or straight after creation or import, and the full-screen document view only from that detail surface (`docs/SCANNABLE_CARD_THREAT_MODEL.md`, C2; ADR 0005 D5.T).
  - Every path that saves a card, a wallet-file restore and a format change included, must hold a code C4 flags until the user confirms it, one listing confirmation for a restore qualifying (C4 in the same threat model); the code of a composite document restored from a wallet file is an accepted exception (Threat 14 there).
  - The list that shows passes, cards and documents is the host's (the consumer list concession in the same threat model).
  - A host that draws a document's display label must bidi-isolate it (`docs/PDF_THREAT_MODEL.md`, threat 13).
  - A host that keeps a `PassImageCache` must clear it after the composition that drops a deleted pass's or document's row, since the cache holds that item's image in memory until then (`passes-ui/TRUST_CLAIMS.md` section 6).
  - For every tap on a back-field link, phone number or email, the host must show the matching confirmation sheet, build the outbound `Intent` only inside that sheet's confirm callback, and put nothing in it beyond the target the sheet showed (`passes-ui/TRUST_CLAIMS.md` sections 2 to 4). The host is expected to pin each of these with its own tests.
  - The host must run `BackupRulesAssertion` in its tests, and a host that overrides the kernel's backup rules must mirror every required exclude in its own (`BackupRulesAssertion` KDoc in `passes-storage`).
  - The host must hand a stored document to `DocumentView` or `FullScreenDocumentView` only as a sealed in-memory descriptor (`MemfdPfdFactory`) holding the bytes from `PassRepository.loadDocumentBytes`, never as a file on disk, and must not decode those bytes in its own process (ADR 0005 F.1). The host is expected to pin this with its own test.
  - How long the host holds a binding to an isolated worker for display is the host's; see Known residuals.
  - A host export that carries documents, such as a wallet file, is an egress path the host owns (ADR 0005 D8).

## Known residuals

What the controls above leave exposed, as the code stands. They are stated so a reviewer can weigh them, not as settled trade-offs.

- **Pass images decode in the app process.** A memory-safety bug in the platform PNG codec that a crafted image's kept chunks can reach is code execution in the app process. Code running there can read the open passes database and its raw key, use the Keystore key that wraps that key (it needs no user authentication), and reach whatever else the host app keeps in the process: a non-exportable Keystore key cannot be read out, but code in the process can use it. A hostile image in a stored pass reaches the codec each time it is shown and not already decoded in a `PassImageCache`, so at least once per app start (`passes-ui/TRUST_CLAIMS.md` section 6).
- **`AppleVerified` carries no identity.** Nothing checks the signing certificate's extended key usage or ties it to the pass's `passTypeIdentifier` or `teamIdentifier`, so any certificate that chains to the bundled Apple roots qualifies, whatever it was issued for. The "Verified" pill says an Apple-issued certificate signed the pass, not that the organisation the pass names did. A pass stored as `AppleVerified` keeps that status after its certificate expires.
- **Isolated workers are shared while bound.** The PDF renderer, the image decoder and the barcode decoder each run as one isolated service, so every session of a kind shares one process for as long as any binding to it is held. A worker compromised by one input sees, and can forge the output for, every later input of its kind in that time, including a thumbnail stored at a later import (`docs/PDF_THREAT_MODEL.md`, threat 7). The watchdogs run inside the workers, so they bound a hung worker, not a compromised one.
- **Deleted content can survive below the database file.** The rollback journal for a delete holds the old pages and is unlinked, not overwritten, at commit, and flash storage may keep earlier versions of any block, the overwritten database pages included. Both are encrypted under the database key, which outlives the delete.

## Supported versions

walt-passes-android is pre-alpha. Until a v1.0 release, only the latest commit on `main` is supported.
