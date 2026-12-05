# Tutu Passes (Android)

> The open-sourced pass-handling implementation that ships in the [Tutu](https://tutu.is) Android wallet app. Tutu was previously called Walt, and the code keeps its `is.walt` package names.

## Why this repository exists

Tutu is a privacy-focused NFC tap-to-pay wallet. Its core promise is that user data stays on the device. As Tutu adds support for boarding passes, event tickets, loyalty cards, and other pass types (mirroring Apple Wallet and Google Wallet's "pass" concept), users have a reasonable question: *what does Tutu actually do with my pass data?*

This repository answers that question by being the auditable source of truth for Tutu's pass handling. Tutu's main app is closed source. The pass-handling code is not. Every security-and-privacy claim Tutu makes about pass handling is implemented in code that lives here. Where a claim rests on a control only the app can enforce, that control is written here as an obligation the app must meet: see "Some controls are the app's" in [`SECURITY.md`](SECURITY.md#security-relevant-design-decisions).

This repository exists for transparency, not for library reuse. Reuse is welcome as a side effect; the primary commitment is the audit trail.

## Status

Pre-alpha. No releases yet.

## Trust claim audit map

| Tutu claim | Where to look |
|---|---|
| PKPASS parser is hardened against malicious input | `passes-core` - `PassParser`, `ParserConfig`, ZIP/JSON/PNG hardening |
| Signature verification rejects tampering; provenance is shown to the user | `passes-core` - `SignatureVerifier`, `SignatureStatus` |
| Bundles of passes (`.pkpasses`) are capped at the outer layer before any inner pass is parsed | `passes-core` - `PassBundleReader`, `BundleConfig` (entry count, per-entry and cumulative decompressed bytes) |
| Pass blob storage is encrypted at rest with a Keystore-wrapped key (StrongBox or TEE when the device has one; software otherwise, and reported) | `passes-storage` - SQLCipher integration, Keystore key provider |
| Pass data is excluded from Android Auto Backup | `passes-storage` - backup rules / manifest config |
| Pass content never appears in logs or telemetry | `passes-core` - `TelemetryGuard` interface; structurally PII-forbidden by API shape |
| Back-field URLs go through a visible-confirmation flow before opening | `passes-ui` - `B3UrlConfirmSheet` composable; the host shows it and opens the target only on confirm |
| Pass deletion is irreversible; deleted content is overwritten in the database file (what can survive: `SECURITY.md`, Known residuals) | `passes-storage` - deletion logic; SQLCipher's `secure_delete` |
| Expired and voided passes are marked "Expired" or "Voided" but are not auto-deleted | `passes-ui` + `passes-storage` |
| PDF document import is contained in an isolated renderer process; the kernel never extracts or parses fields from the bytes and builds no share intent for them | [`docs/PDF_THREAT_MODEL.md`](docs/PDF_THREAT_MODEL.md); [`docs/adr/0005-pdf-document-support.md`](docs/adr/0005-pdf-document-support.md); `passes-pdf` |

## Modules

Thirteen Gradle modules; [`docs/module-map.md`](docs/module-map.md) holds each one's contract. `passes-ui`'s trust claims are in [`passes-ui/TRUST_CLAIMS.md`](passes-ui/TRUST_CLAIMS.md); [`SECURITY.md`](SECURITY.md) and the threat models in `docs/` cover the rest.

## Scope (v1)

**In:**
- All five PKPASS types: boarding pass, event ticket, coupon, store card, generic.
- PKPASS file import via OS-level intent filter and in-app file picker.
- Front + back fields displayed, values formatted by their date, number and currency styles; barcode/QR rendering; full localization (all locales retained, re-render on locale change); expired / voided wash and label; visible-URL confirmation for back-field actionables.
- Encrypted local storage; irreversible deletion.
- PDF document import (e.g., concert tickets distributed as PDF) as a sibling concept to PKPASS. Rendering happens in an isolated process; the kernel never extracts or parses fields from PDF bytes and builds no share intent for them. A host export that carries documents is the host's (ADR 0005 D8). See [`docs/PDF_THREAT_MODEL.md`](docs/PDF_THREAT_MODEL.md) and [`docs/adr/0005-pdf-document-support.md`](docs/adr/0005-pdf-document-support.md).
- Image document import (PNG, JPEG, WebP). The original bytes decode only in an isolated process, as does reading a barcode out of the image.
- User-created barcode cards, typed in or read from a photo or the live camera. See [`docs/SCANNABLE_CARD_THREAT_MODEL.md`](docs/SCANNABLE_CARD_THREAT_MODEL.md).

**Out:**
- NFC / transit passes (HCE conflict with payment).
- Dynamic server-pushed updates (`webServiceURL`).
- Multi-device sync, cloud backup of pass data.
- Lock screen integration (deferred to v1.5).

## Verifying a downloaded APK

> These steps apply to the shipped Tutu Android app. For an APK of the old app,
> Walt, use [its fingerprint](#the-old-app-walt) instead. This repository's own
> library modules are still pre-alpha (see Status).

Every Tutu Android build is signed with the same key, so its SHA-256
signing-certificate fingerprint is stable across releases. The canonical
download is [tutu.is/downloads](https://tutu.is/downloads); this fingerprint is
published here as a second, independent source so it can be cross-checked
against the website rather than trusted on the website's word alone.

**SHA-256 signing-certificate fingerprint**, as printed by `apksigner`
(lowercase, no colons):

```
fcfcb7b1cdc05133175381310ddb408647afbb0adfe1281efd4bcb589cd35ad8
```

The same value in `keytool` / Play Console format (uppercase, colon-separated):

```
FC:FC:B7:B1:CD:C0:51:33:17:53:81:31:0D:DB:40:86:47:AF:BB:0A:DF:E1:28:1E:FD:4B:CB:58:9C:D3:5A:D8
```

Before installing a directly downloaded APK, run `apksigner` (from the Android
SDK build-tools) against the file:

```
apksigner verify --print-certs tutu-<version>.apk
```

The APK is genuine only if **both** hold: the command exits successfully (the
signature is valid) and the printed `certificate SHA-256 digest` matches the
apksigner fingerprint above. If either check fails, do not install the file.

### The old app, Walt

The old app, Walt (`is.walt.app`), is a separate app from Tutu (`is.tutu.app`),
signed with a different key. An APK of it, from
[walt.is/releases](https://walt.is/releases), verifies against this fingerprint
instead:

```
6c8d5053eb9d0a4a8472ca7d92f2529efba94c24e4901d99d16bb85a79346499
```

## Security policy

See [`SECURITY.md`](SECURITY.md) for vulnerability disclosure.

## License

Apache 2.0. See `LICENSE`.
