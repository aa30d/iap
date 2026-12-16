# Key configuration and local entitlement management

This document explains how the local verifier decides what to trust, how to configure
keys for development and production, and how entitlements are stored and changed over
time.

## 1. The two keys

The app deals with two distinct RSA key pairs:

| Key | Purpose | Where it lives |
| --- | --- | --- |
| **Trusted public key** | Verifies every receipt's signature. This is your app-specific *Cafe Bazaar public key* in production (the same base64 string TrivialDrive pastes into `base64EncodedPublicKey`). | Stored in app-private `SharedPreferences` (`billing_settings`), seeded from `BuildConfig.BAZAAR_PUBLIC_KEY` when present. |
| **Test signing key** (private) | Signs receipts produced by the simulator and Token Lab. Optionally *activates* an override that verifies against the derived public key. | App-private `SharedPreferences`; in debug builds seeded from the throwaway asset `app/src/debug/assets/dev_signing_key_pkcs8.pem`. Never present in release builds. |

The verifier never needs the private key to validate receipts, and the private test key
is never required to read existing entitlements: a release build with only the trusted
public key verifies and serves everything in the ledger; it just cannot create *new*
simulated purchases.

## 2. Supplying the Cafe Bazaar public key

The key is **not committed**. Provide it in one of these ways (checked in this order):

1. `keystore.properties` in the repository root:

   ```properties
   BAZAAR_PUBLIC_KEY=MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA...
   ```

   (`keystore.properties` is not ignored by default in this repo; add it to your own
   `.gitignore` if you consider the key sensitive. It is a public key, but keeping it out
   of public repos is good practice.)
2. A Gradle property: `./gradlew assembleDebug -PBAZAAR_PUBLIC_KEY=MIIB...`
   or `BAZAAR_PUBLIC_KEY=...` in `~/.gradle/gradle.properties`.
3. At runtime: **Settings → Trusted billing public key** → paste → **Save keys**.

`app/build.gradle.kts` turns the resolved value into
`BuildConfig.BAZAAR_PUBLIC_KEY`. When it is blank, the app starts in a "Key missing"
state: entitlements cannot be verified until you paste a key or generate a test key pair.

The key may be given as one-line base64 (what the Bazaar developer console shows) or as a
PEM block (`-----BEGIN PUBLIC KEY----- ...`); whitespace and line breaks are ignored.

### Validating a key before using it

- Settings shows a SHA-256 **fingerprint** (first 128 bits, grouped) for the key currently
  configured, so you can compare it with `BillingCli keygen` output or your console.
- `BillingCli verify --pub <base64>` or `RsaKeys.parsePublicKey(...)` fail fast on
  malformed base64 or non-RSA keys.
- Keys smaller than 1024 bits are rejected by `BillingRepository.applyKeySettings`.

## 3. Signature algorithms

`VerificationKeyConfig.SUPPORTED_SIGNATURE_ALGORITHMS`:

| Algorithm | When to use |
| --- | --- |
| `SHA1withRSA` (default) | What the Cafe Bazaar billing service signs with, and what TrivialDrive's `Security.verifyPurchase` expects. |
| `SHA256withRSA` | If your backend or a white-label store has migrated to SHA-256 receipts. |
| `SHA512withRSA` | Same, for SHA-512. |

The algorithm is part of the key configuration (`KeySettings.algorithm` / Settings UI) and
is applied uniformly to every receipt check. A receipt signed with SHA-1 will fail under
`SHA256withRSA` (and vice versa), so set it to match whoever produces your receipts.

## 4. Development / test keys

- **Built-in dev key (debug only):** `app/src/debug/assets/dev_signing_key_pkcs8.pem` and
  the matching public key are throwaway material generated for this project. On first
  launch, a debug build with no saved settings activates this pair
  (`useTestKeyOverride = true`) so the simulator works immediately.
- **Generate a fresh pair:** Settings → **Generate test key**. The app creates a 2048-bit
  RSA key pair, derives the public key, stores the PKCS#8 private key in app-private
  preferences and switches the verifier to the derived key. The Token Lab and the Buy
  buttons now sign with that key.
- **Bring your own key:** paste a PKCS#8 PEM/base64 private key into
  **Settings → Test signing key**. Convert a traditional PKCS#1 key first:
  `openssl pkcs8 -topk8 -nocrypt -in rsa_pkcs1.pem -out rsa_pkcs8.pem`.
- **Restore built-in key:** returns to the debug dev pair (button is disabled when no dev
  key is bundled, e.g. in release builds).
- **Clear keys:** empties the configuration (falls back to built-in defaults when
  available). Every ledger row is then re-verified against the new configuration and will
  show **Invalid** when no key is configured - nothing is trusted without a key.

Test-key override semantics (`KeySettings.effectiveVerificationConfig`):

1. If `useTestKeyOverride` is true **or** no trusted key is set, and a test signing key is
   present, derive the public key from it and verify against that (`KeySource.TestKeyOverride`).
2. Otherwise use the trusted public key (`KeySource.CafeBazaar` / `KeySource.Custom`).
3. If neither is usable, there is no configuration and nothing verifies.

## 5. The local purchase ledger

Storage: Room/SQLite database `ledger.db` in the app-private database directory.

Each row (`purchase_records`) holds:

- the **verbatim signed receipt**: `signedData` (canonical JSON) + `signature` (base64);
- denormalized query columns: `productId`, `productType` (`inapp`/`subs`),
  `purchaseTime`, `purchaseState`, `developerPayload`, `autoRenewing`, `orderId`,
  `packageName`, `purchaseToken` (primary key), `origin`;
- lifecycle timestamps: `storedAt`, `consumedAt`, `refundedAt`.

The signed receipt is the source of truth. On every refresh the engine re-verifies the
signature and requires the columns `productId`, `purchaseToken`, `packageName` to equal
the signed payload; any mismatch marks the row **Invalid**, and invalid rows grant nothing.

### Entitlement states

| State | Meaning | Grants ownership? |
| --- | --- | --- |
| `OWNED` | Signature valid, `purchaseState == PURCHASED (0)`, not consumed, not refunded. | Yes |
| `CONSUMED` | Verified consumable that was consumed (`consumedAt != null`). | No |
| `REFUNDED` | Verified receipt marked refunded/canceled (`purchaseState == 2` or `refundedAt != null`). | No |
| `INVALID` | Row exists but signature/payload/column check failed with the current key. | No |
| `NOT_OWNED` | No row for the SKU. | No |

`LedgerSnapshot.isOwned(sku)` is true exactly when at least one row for the SKU is
`OWNED`. `entitlementState(sku)` returns the state the UI should display (active row
wins; otherwise the most relevant non-active row).

### Lifecycle operations

| Operation | API | Effect on ledger |
| --- | --- | --- |
| Simulated purchase | `beginPurchase` + `completePurchase` (or `purchase`) | New row with `origin = SIMULATED` if verification succeeds. |
| Import / restore receipt | `importReceipt(signedData, signature)` | New row (`origin = IMPORTED`) if valid; identical replay is idempotent; conflicting replay of the same token is rejected (`DUPLICATE_TOKEN`). |
| Consume | `consume(purchaseToken)` | Sets `consumedAt`; row retained for audit. Requires a currently valid signature. |
| Refund | `refund(purchaseToken)` | Sets `purchaseState = 2` and `refundedAt`; row retained. |
| Delete row | `deleteRecord(purchaseToken)` | Removes the row (debug tool). |
| Clear ledger | `clearLedger()` | Removes all rows (debug tool). |

Business rules enforced by `LocalBillingEngine`:

- **Consumables** (`ProductDefinition.consumable == true`, e.g. `gas`) may be bought again
  after being consumed; each purchase is a new row with a new token.
- **Non-consumables** (e.g. `premium`) can have only one `OWNED` receipt at a time. A
  second purchase or import is rejected with `ITEM_ALREADY_OWNED (7)` until the existing
  receipt is refunded or deleted.
- **Subscriptions** (`type = subs`, e.g. `infinite_gas`) are treated as non-consumables
  while active and carry `autoRenewing` in the signed payload.
- **Unknown SKUs** are rejected (`ITEM_UNAVAILABLE (4)`) - the catalog is the allow-list.
- **Canceled purchases** are not recorded (`USER_CANCELED (1)`).

### Restoring entitlements on a new install

Because receipts are package-bound and stored only locally, a reinstall starts with an
empty ledger. To restore, feed the stored `signedData` + `signature` pairs back through
`importReceipt` (the Token Lab's "Verify & import" is the manual equivalent). In a real
integration these strings come from your backend or from a `getPurchases` response - the
verification path is identical.

## 6. Release-build checklist

1. Provide the real Cafe Bazaar public key via `keystore.properties` or
   `-PBAZAAR_PUBLIC_KEY=...`; do not hardcode it in source.
2. Do **not** ship a test signing key. The release variant has no
   `dev_signing_key_pkcs8.pem` asset, and Settings is the only way to add one - leave it
   blank. (If you keep the Settings UI in a store build, consider hiding the test-key
   fields behind a debug flag.)
3. Keep `allowBackup="false"` and the backup exclusion rules: the ledger should not be
   cloneable onto another device.
4. Remember the validator is **local**: it proves a receipt was signed by the private key
   matching the configured public key, and that the payload matches this package. It
   cannot stop a user on a rooted device who replaces the APK with one that trusts their
   own key. The mitigation - the one TrivialDrive itself recommends - is to verify
   receipts on a server you control when the stakes require it; `billing-core`'s verifier
   can be reused there verbatim because it has no Android dependencies.
