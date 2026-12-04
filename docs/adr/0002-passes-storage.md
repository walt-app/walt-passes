# ADR 0002: passes-storage architecture

- Status: Accepted
- Decision context: `decision-wlt-0tn-q3-4` (deletion mechanism, no VACUUM), `decision-wlt-0tn-q5` (library shape), `decision-wlt-0tn-q3-3` (full localization), in [`docs/brainstorm-decisions.md`](../brainstorm-decisions.md)

## Context

`passes-storage` is the Android-only Gradle module that owns the at-rest representation of imported passes. Its scope is limited and deliberate:

- **Persist** parsed `Pass` values from `passes-core` so the wallet UI does not re-parse on every cold start.
- **Encrypt** that data at rest with a Keystore-wrapped key, hardware-backed where the device offers it, so a physical-recovery attempt on the storage cannot recover pass content without the device's key store. The key needs no unlock (D2), so it does not hold against code running as the app on a device that has been unlocked since boot.
- **Exclude** the passes database from Android Auto Backup and device-to-device transfer, so cloud-side compromise of a backup blob does not surface pass content.
- **Delete irreversibly** with no soft-delete, no trash bin, no undo, and with the row's stored children removed in the same operation (scope: addendum below).
- **Surface** trust-relevant storage events (`PassImported`, `PassDeleted`, `KeyUnwrapFailed`) through a `StorageTelemetryGuard` whose method signatures structurally forbid PII, mirroring the `passes-core` `TelemetryGuard` discipline.

Out of scope: pass acquisition (`passes-core`), rendering and confirmation dialogs (`passes-ui`), Hilt wiring (the consumer app).

## Decisions

### D1. Single SQLCipher database, single page-level key

The persistent store is one SQLCipher database, `walt_passes.db`, encrypted at the page level with one 32-byte raw key. The library does not maintain per-pass keys.

Rationale: a per-pass key scheme would add complexity (key directory, per-row unwrap-on-read, separate IV/AAD discipline) without changing the threat model. A process-compromise adversary that can read SQLCipher's in-memory key material can read every pass key the same way; a physical-recovery adversary that cannot reach the Keystore master key cannot reach either layer. The only place per-pass keys would help is "selective leak of a single pass key without leaking the database," which is not a threat model `passes-storage` defends against.

### D2. The database key is wrapped, not derived

The DB key is generated once at first open as 32 random bytes from `SecureRandom`, then wrapped (AES-256-GCM) with a master key resident in Android Keystore. The wrapped blob and its IV are persisted in a private SharedPreferences file (`is.walt.passes.storage.key_envelope`) outside the SQLCipher database itself. On subsequent opens, the wrapped blob is unwrapped via Keystore and the resulting raw bytes are passed to SQLCipher's `PRAGMA key`.

The envelope lives outside the encrypted database it unlocks: stored inside `schema_meta` it would need the DB key to be read. The envelope is itself ciphertext under a Keystore-resident, non-exportable master, so the SharedPreferences file's lack of file-level encryption does not weaken the trust claim. The same `walt_passes_backup_rules.xml` / `walt_passes_data_extraction_rules.xml` rules exclude this preferences file from cloud backup and device-to-device transfer (the SharedPreferences domain is opted out alongside the database).

The envelope is written synchronously (`commit()`, not async `apply()`) before the unwrapped DB key is handed to SQLCipher. A crash between an async write and the disk flush would leave SQLCipher pages encrypted with a key whose envelope was never persisted, irreversibly bricking the at-rest data on next launch.

Why wrapped, not Keystore-derived directly: Android Keystore does not export raw symmetric key bytes for AES keys (the keys are non-exportable by design). SQLCipher requires a raw 32-byte key to derive its page key via PBKDF2. Wrapping is the bridge: the master key never leaves Keystore (so its backing, hardware where the device has it, applies), and the unwrapped DB key is held in process memory only as long as the database is open.

StrongBox is requested via `KeyGenParameterSpec.Builder.setIsStrongBoxBacked(true)`, and without StrongBox the library takes whatever backing Keystore gives: TEE where there is one, software otherwise (emulators, some devices). A StrongBox attempt that throws a `ProviderException` (`StrongBoxUnavailableException` included) is retried once without StrongBox, and the key keeps that backing; StrongBox is tried again only if the key is lost and re-created. It does not refuse a software-backed key. The key requires neither user authentication nor an unlocked device. The `StorageTelemetryGuard.onKeyProviderInitialized` event reports which backing was actually used (via the `KeyBacking` enum), so consumers can surface `StrongBox` / `Tee` / `Software` to the user without inspecting strings.

### D3. Schema separates query columns, blob, images, locales and archives

`Schema.kt` owns the DDL (`Schema.VERSION` = 9). The pass tables:

| Table | Holds |
|---|---|
| `schema_meta` | `schema_version` and other bookkeeping keys, text key to blob value |
| `passes` | One row per pass: query columns (`type`, `serial_number`, `organization_name`, `description`, `expiration_epoch_ms`, `voided`, `signature_status_kind`), `pass_json` (kotlinx-serialized `Pass` minus images and locales), created/updated timestamps |
| `pass_images` | `(pass_id, role)` to image bytes, `ON DELETE CASCADE` |
| `pass_localized_images` | `(pass_id, locale_tag, role)` to the bytes of an image under `<locale>.lproj/`, `ON DELETE CASCADE` (addendum below) |
| `pass_locales` | `(pass_id, locale_tag)` to serialized `LocalizedStrings`, `ON DELETE CASCADE` |
| `pass_archives` | `pass_id` to the original `.pkpass` bytes, `ON DELETE CASCADE`; read only by `PassRepository.loadArchiveBytes` (D9) |

The same database also holds the document and scannable-card tables; see `Schema.kt`.

Why split: the wallet list query needs only the query columns for tens to low hundreds of passes. Separating images and locales keeps that query to the `passes` row. `load(id)` materializes a pass's images and locales; the detail view calls it, and so does a list that draws pass tiles, once per pkpass item.

`pass_json` carries the structured `Pass` body so the renderer reconstructs the parser's object without re-running PKCS#7 verification. `signature_status_kind` captures the trust band at import time so the badge stays visible without re-parsing.

A unique index on `(type, serial_number, organization_name)` enforces PKPASS identity: a re-imported pass with the same identity replaces the prior row (transactional UPSERT in `PassRepository.upsert`).

### D4. Decoded summary cache is the row itself, not a separate cache layer

The parser-decoded query columns ARE the summary cache. There is no separate Room `@Entity`-style cache, no in-memory `LruCache`, no second source of truth.

Why: a separate cache layer creates two consistency surfaces and failure modes (cache stale, cache evicted while DB updated). Denormalizing into the row at insert time lets a single transaction maintain both the canonical blob and the queryable summary.

A schema-migration breakage in the decoder (e.g. `pass_json` format changes) is recovered by re-deserializing every `pass_json` blob during the migration; if a row fails to migrate, the migration logs the failure through `StorageTelemetryGuard.onMigrationRowDropped(MigrationFailureKind)` and drops the row. Pass content is recoverable by re-import from the user's original `.pkpass` file; the database is not the system of record.

### D5. Backup exclusion is library-shipped rules + a documented consumer contract

`passes-storage` ships two manifest-merged XML resources:

- `res/xml/walt_passes_backup_rules.xml`: `<full-backup-content>` excluding the passes database for API 23 - 30.
- `res/xml/walt_passes_data_extraction_rules.xml`: `<data-extraction-rules>` excluding the passes database for API 31+ (covers both cloud backup and device-to-device transfer).

The library manifest declares both via `android:fullBackupContent` and `android:dataExtractionRules` on a `<application>` placeholder. Manifest merge applies these to the consumer.

The library does NOT set `android:allowBackup="false"` on the consumer, because that is a process-wide setting and walt-android may legitimately back up other data. The trust claim "pass data is excluded from cloud backup" is delivered by the rules files; consumers are documented to verify their merged manifest includes them.

A consumer-side `assertBackupRulesApplied()` helper is exposed from `passes-storage` for use in instrumentation tests, so the trust claim is checkable in CI rather than relying on documentation review.

Two consumer postures are valid and the assertion accepts both:

1. **Inherit.** The consumer lets the library's manifest contributions reach the merged manifest unchanged. `ApplicationInfo.fullBackupContent` and `ApplicationInfo.dataExtractionRulesRes` then reference `walt_passes_backup_rules` and `walt_passes_data_extraction_rules` directly.
2. **Mirror.** The consumer overrides the library contributions with `tools:replace="android:fullBackupContent,android:dataExtractionRules"` and points the manifest at a consumer-owned XML resource that mirrors the library's required `<exclude>` entries (and optionally adds its own). Walt-android takes this posture so it can manage backup posture for the whole app from a single resource.

The assertion validates by content, not resource identity. It opens whichever XML resource the merged manifest points at and checks that every entry in `BackupRulesContract.REQUIRED_EXCLUDES` is present in every backup-relevant section of that resource (`<full-backup-content>` for the API 23 - 30 path; both `<cloud-backup>` and `<device-transfer>` for the API 31+ path). Consumers may add additional excludes; only the pass-related entries are required for the trust claim. Setting `android:allowBackup="false"` app-wide trivially satisfies the claim and short-circuits the assertion.

### D6. Deletion follows `decision-wlt-0tn-q3-4`

`PassRepository.delete(id)`:

1. Issues a single `DELETE FROM passes WHERE id = ?`, which SQLite applies atomically with its cascades to `pass_images`, `pass_localized_images`, `pass_locales` and `pass_archives`.
2. Updates the in-memory `StateFlow<List<PassSummary>>` to remove the deleted entry, before returning.
3. Emits `StorageTelemetryGuard.onPassDeleted(PassType, SignatureStatusKind)` (no PII).

What is intentionally NOT included:

- No `VACUUM` (Q3.4): SQLCipher's page encryption + non-exportable Keystore master + Android FBE + backup opt-out is the load-bearing protection, though it encrypts rather than erases; `VACUUM` cannot reach flash wear-leveled physical bits anyway. SQLCipher also turns on `secure_delete` for every keyed connection, so the deleted content is zeroed in its pages before they are re-encrypted and written at commit. The rollback journal for the delete holds the old pages, encrypted under the same key, and is unlinked, not overwritten (`SecureDeleteInstrumentedTest` pins `secure_delete` on and the journal mode `delete`).
- No undo, no trash bin, no soft-delete column: the row goes; "unscheduled un-deletion" is a feature gap, not a defect.
- No confirmation dialog: that lives in `passes-ui` (the `B3 URL confirmation sheet` family). `passes-storage` trusts callers; the UI owns intent-confirmation.

### D7. The repository surface is `Result<T, StorageError>`-style, not exceptions

`PassRepository` returns `StorageResult<T>`, a sealed interface (`Success`, `Failure(StorageError)`), where `StorageError` is itself sealed (arms include `KeyUnavailable`, `KeyUnwrapFailed`, `DatabaseLocked` and `IntegrityViolation`).

Rationale: matches the repo's `Result<T>` over exceptions rule and gives the consumer the same partition `passes-core` already provides for parse failures. `KeyUnwrapFailed` in particular is a security-relevant signal (possible Keystore tampering / deleted key) and must be distinguishable from `DatabaseLocked` (concurrent open).

### D8. `passes-storage` exposes interfaces, not Android types, at its API boundary

Public-API types of `passes-storage`:

- `PassRepository` interface
- `PassKeyProvider` interface (the Keystore-backed implementation is the `AndroidKeystorePassKeyProvider` class, public-but-only-constructable-via-`create(context)`)
- `StorageResult`, `StorageError` sealed interfaces
- `StoredPass`, `PassSummary` data classes
- `StorageTelemetryGuard` interface and its event types
- `KeyBacking` enum
- `BackupRulesAssertion.assertBackupRulesApplied(context)`, so the trust claim "rules are applied" is checkable from consumer instrumentation tests

Internal-only: SQLCipher cursor handling, PRAGMA invocation, the `AndroidKeystorePassKeyProvider` class body, the `SqlCipherPassRepository` class body.

Rationale: walt-android's `core/data-passes` wraps `PassRepository` behind a Hilt-provided binding; if `passes-storage` leaks `SQLiteDatabase` or `Cursor` into the public API, walt-android picks up an incidental dependency on those types and the contract gets harder to swap (e.g. for an in-memory test double). Keeping the surface narrow keeps the contract testable on the JVM with a fake `PassKeyProvider` and an in-memory SQLite.

## Key flow

```mermaid
sequenceDiagram
    participant UI as walt-android UI
    participant Repo as PassRepository (passes-storage)
    participant KP as AndroidKeystorePassKeyProvider
    participant KS as Android Keystore
    participant DB as SQLCipher DB

    UI->>Repo: open()
    Repo->>KP: provideDatabaseKey()
    KP->>KP: read SharedPreferences(envelope)
    alt first launch
        KP->>KS: getOrCreateMasterKey(alias, StrongBox preferred)
        KS-->>KP: SecretKey handle (non-exportable)
        KP->>KP: dbKey = SecureRandom 32 bytes
        KP->>KS: AES-256-GCM wrap(dbKey)
        KS-->>KP: wrappedBlob, iv
        KP->>KP: SharedPreferences.commit(envelope)  // synchronous, fsync-bounded
    else subsequent launches
        KP->>KS: AES-256-GCM unwrap(wrappedBlob, iv)
        KS-->>KP: dbKey (raw 32 bytes, in-process)
    end
    KP-->>Repo: dbKey
    Repo->>Repo: copy dbKey into a RetainedKeyBuffer, zero the original
    Repo->>DB: openOrCreateDatabase(path, retained copy), postKey: PRAGMA cipher_compatibility = 4
    Repo->>DB: PRAGMA foreign_keys = ON
    Note over Repo,DB: Repo holds an open SQLiteDatabase handle;<br/>the retained copy stays in process memory until close.
```

The raw DB key stays in app-process memory for as long as the database is open. The SQLCipher binding holds the key array by reference and re-reads it for every pool connection it opens, so the kernel hands it a private copy (`RetainedKeyBuffer`) and zeros that copy only when the repository closes. SQLCipher keeps its own key material for each open connection, which the library does not control. Code running in the app process can read both.

## Consequences

- The decoded summary cache is the row itself, so a richer summary (for example event ticket subtype) needs a column add and a schema migration, not a new cache layer.
- `StorageTelemetryGuard` carries the same review gate as `TelemetryGuard`: adding a `String`, `Pass` or `PassField` parameter is a security-policy change, not an API addition.
- Contract types and schema DDL are testable on the JVM with a fake `PassKeyProvider` and in-memory SQLite.

## Open questions

- Schema candidates (event ticket subtype indexing, barcode message search) wait until the wallet needs them.
- StrongBox availability across the consumer's device population is a deployment question for the consumer.
- Work-profile installs rely on per-profile Keystore alias isolation; instrumentation coverage is wanted once.

## Addendum: original archive bytes retained at rest

D3's table list and D6's cascade include `pass_archives`; the at-rest decision is D9.

### D9. The original `.pkpass` is retained verbatim, readable only by the export path

`PassRepository.upsert(pass, signatureStatus, archiveBytes)` stores the archive the pass was parsed from, byte-exact, in the `pass_archives` sidecar. `PassRepository.loadArchiveBytes(id)` reads it back. Purpose: a consumer can export a pass as the issuer signed it, and re-import runs the real signature check, instead of carrying trust state in a backup file.

**What this adds at rest.** `StoredPass` is a lossy parse. The sidecar is not: it holds the entire archive, images included, and with it the whole `pass.json`, including every key the parser reads and discards (`webServiceURL`, `authenticationToken`, `nfc`, `personalization`, and keys it never models), plus `manifest.json` and the PKCS#7 `signature`. `authenticationToken` is a per-pass bearer credential for the issuer's update service.

**What protects it.** Nothing new, by construction. The sidecar is a table in `walt_passes.db`, so D1's page-level encryption, D2's Keystore-wrapped envelope and D5's backup exclusion cover it unchanged. `BackupRulesContract.REQUIRED_EXCLUDES` names the database file, not tables, so both the Inherit and Mirror postures exclude the sidecar. `PassArchiveBounds.MAX_BYTES` (10 MiB, `ParserConfig.DEFAULT_MAX_ARCHIVE_BYTES`) is a storage-side hard ceiling independent of the consumer's `ParserConfig.maxArchiveBytes`; an empty or oversized archive is refused before any write as `StorageError.PassRejected(PassUpdateRejectedKind.ArchiveEmpty | ArchiveOversized)`, mirroring `DocumentBounds` on the document path.

**What reads it.** Only `loadArchiveBytes`. The `passes` StateFlow, `load` and `summaryOf` never reference the sidecar. It is a sidecar table rather than a column on `passes` so that "never materialized by the hot path" is a property of the SQL, pinned by a query-shape test, rather than of column-selection discipline.

**Legacy rows.** A row stored before the sidecar existed, or through the two-argument `upsert` earlier kernels offered, has no archive; `loadArchiveBytes` returns `Success(null)` and nothing can backfill it. Every `upsert` now takes the archive, so a replace gives such a row one.

**Consumer obligation.** `loadArchiveBytes` returns a credential-bearing blob. The export path must not log it, hash-and-report it, or hand it to telemetry, and the consumer must tell the user that a shared `.pkpass` carries the issuer's update token. `StorageTelemetryGuard` cannot enforce this across the boundary; it is recorded here as a review gate for the export feature.

### Backup and sidecar formats stay out of the kernel

The kernel defines no wallet backup container, sidecar schema or file encryption. Those are consumer concerns, and the kernel keeps its posture for every import: it sees bytes, not provenance. `PassBundleReader` (ADR 0001 D7) reads the outer layer of any such container and `upsert` stores what `PassParser` accepted; where the bytes came from, and whether the file around them was encrypted, is invisible to both.

## Tests

`PassRepositoryContractTest` (round trip, replace, delete cascade, cap, legacy null, hot path never reads the archive), `SqlCipherPassStoreQueryShapeTest` (list, detail and summary SQL name no `pass_archives`), `CipherCompatReopenTest` (real SQLCipher, instrumentation), `SecureDeleteInstrumentedTest` (real SQLCipher: `secure_delete` and foreign keys on, journal mode `delete`), `PassArchivesMigrationTest`.

## Addendum: what a delete covers

A delete covers what `passes-storage` holds: the row and the rows stored beside it (images, localized ones included, locales, the archive, a document's thumbnail). A pass image a host keeps decoded in memory through `passes-ui`'s `PassImageCache` is outside it; such a host must clear that cache after the composition that drops a deleted pass's or document's row (`passes-ui/TRUST_CLAIMS.md` section 6).

## Addendum: a ceiling on stored pass text

`upsert` encodes a pass's `pass_json`, its locale tags and every locale's `strings_json`, and refuses the pass before any write when they total more than `PassTextBounds.MAX_ENCODED_BYTES` (4 MiB), as `StorageError.PassRejected(PassUpdateRejectedKind.TextOversized)`. These rows are read at every load. The parser's caps (ADR 0001, "Addendum: caps on what a parsed pass keeps") bound characters, but storage writes some characters as several bytes, a control character as six, and adds field names per field, so a pass within every parser cap can still encode to well over 4 MiB. Real passes encode to a few KB. Rows stored before the ceiling are not re-checked. A consumer with an exhaustive `when` over `PassUpdateRejectedKind` gains one arm.

## Addendum: `logoText`, `transitType` and localized images at rest

`Pass` gained `logoText`, `transitType` and `localizedImages` (ADR 0001, "Addendum: what a pass's face reads"). `load` returns the pass the parser produced, so storage keeps all three.

- `logoText` and `transitType` are two keys in `pass_json`. Both read as absent when a row lacks them, so a row written before they existed still decodes. Such a row has no `logoText`, and a boarding pass among them reads as `TransitType.Generic`, which is what the parser gives a pass that names no type. A `transitType` on another style is not kept, as the parser gives none. `logoText` counts toward the stored-text ceiling as part of `pass_json`.
- Localized images go in a table of their own, `pass_localized_images`, keyed `(pass_id, locale_tag, role)` with `ON DELETE CASCADE` (schema v9). `pass_images` is keyed by role alone, and widening its key would mean rewriting that table and every row in it; a new table is a pure addition that no existing row can fail. `load` reads these rows with the other images. A replace clears them with the pass's other children, and a delete cascades to them (D6). Each row's locale tag counts toward the stored-text ceiling; the image bytes do not, as top-level ones do not.

**What this adds at rest.** No content the database did not already hold. Since v8 the retained archive carries every localized image, and the new rows hold the same bytes a second time, under the same encryption and backup exclusion (D1, D2, D5). Storage sets no ceiling of its own on image bytes, for top-level images or for these. What bounds them is the parser's inflated-size cap on the archive they came from; a consumer that stores a `Pass` it built by hand is bounded by nothing here, as before.

**Rows stored before v9.** The migration adds an empty table and touches no row, so nothing is backfilled. Such a pass has no `logoText`, on a boarding pass a generic transit type, and its top-level images only, until it is imported again. Its retained archive (D9) holds what a re-parse would need. A re-parse is a re-import: it checks the signature again as of that day and sets the stored status from the result, so an `AppleVerified` pass can come back `CertChainIncomplete`, and it can refuse a pass the earlier caps accepted (ADR 0001, the addendum above). Whether and when to do one is the consumer's decision.

Tests: `PassLocalizedImagesMigrationTest` (the v8 to v9 hop), `SchemaDdlTest`, `PassJsonCodecTest` (a row from before the two keys), `SqlCipherPassStoreQueryShapeTest` (a replace clears every table that references a pass), `CipherCompatReopenTest` (real SQLCipher: round trip and replace).

## Addendum: a field's value style at rest

`PassField` gained `valueStyle` (ADR 0001, "Addendum: a field's formatting keys"). It is one optional object on each field in `pass_json`, written only for a field that has a style, so an unstyled field encodes exactly as before and adds nothing toward the stored-text ceiling. A styled field adds about 130 bytes, so the ceiling holds fewer styled fields than unstyled ones. A row written before the key existed reads as unstyled: its values print as stated until the pass is imported again, with the re-import consequences the addendum above describes.

Tests: `PassJsonCodecTest` (round trip on the front and the back, the unchanged encoding, a styled row as stored, a row from before the key).
