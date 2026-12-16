# Local In-App Purchase (IAP) Validation Client

An Android app with package name **`com.farsitel.bazaar`** that implements a robust,
**offline-first local In-App Purchase validation service** modelled on the
[Cafe Bazaar TrivialDrive](https://github.com/cafebazaar/TrivialDrive) sample.

Instead of binding to a live billing service for every entitlement check, the app:

1. **verifies RSA purchase signatures locally** (`SHA1withRSA` over the UTF-8 JSON receipt,
   the same algorithm TrivialDrive's `Security.java` uses),
2. **persists verified receipts in a Room database** (the "local ledger"), and
3. **serves entitlements instantly** from that ledger - across restarts, reboots and
   network outages - through a clean Jetpack Compose UI.

It also ships a **Token Lab** that mints correctly signed mock receipts so the whole
pipeline can be exercised without a store account, and a debug-only test key pair so the
simulator works immediately after a fresh install.

---

## Feature map (spec -> implementation)

| Requirement | Where |
| --- | --- |
| Local RSA signature verification against a Cafe Bazaar public key | [`billing-core/.../crypto/PurchaseVerifier.kt`](billing-core/src/main/kotlin/com/farsitel/bazaar/core/crypto/PurchaseVerifier.kt), [`RsaKeys.kt`](billing-core/src/main/kotlin/com/farsitel/bazaar/core/crypto/RsaKeys.kt) |
| Configurable test keys for development | Settings screen + [`KeySettingsStore.kt`](app/src/main/kotlin/com/farsitel/bazaar/app/data/KeySettingsStore.kt), debug asset [`dev_signing_key_pkcs8.pem`](app/src/debug/assets/dev_signing_key_pkcs8.pem) |
| Persistent local database (Room/SQLite) | [`LedgerDatabase.kt`](app/src/main/kotlin/com/farsitel/bazaar/app/data/db/LedgerDatabase.kt), [`PurchaseRecordEntity.kt`](app/src/main/kotlin/com/farsitel/bazaar/app/data/db/PurchaseRecordEntity.kt) |
| Entitlements survive restarts / reboots / no network | Ledger re-verification on every resume, `LocalBillingEngine.refresh()`; no `INTERNET` permission at all |
| Immediate "purchased" status without server validation | `LedgerSnapshot.isOwned(sku)` / `entitlementState(sku)` read straight from Room |
| Decoupled billing interface mirroring TrivialDrive | [`LocalBillingEngine.kt`](billing-core/src/main/kotlin/com/farsitel/bazaar/core/ledger/LocalBillingEngine.kt) (`beginPurchase`/`completePurchase`/`consume`/`refund`/`queryPurchases`) |
| Token simulation & generation | [`ReceiptSimulator.kt`](billing-core/src/main/kotlin/com/farsitel/bazaar/core/simulation/ReceiptSimulator.kt), Token Lab screen, headless [`BillingCli.kt`](billing-core/src/main/kotlin/com/farsitel/bazaar/core/tools/BillingCli.kt) |
| Package `com.farsitel.bazaar`, side-by-side or replacement install | `applicationId = "com.farsitel.bazaar"`; `standard` flavor = replacement, `sidecar` flavor adds `.local` suffix |
| Kotlin + Coroutines + Jetpack Compose + Room | See `gradle/libs.versions.toml` |

---

## Project layout

```
billing-core/                     Dependency-free Kotlin/JVM module (testable on any JVM)
  src/main/kotlin/com/farsitel/bazaar/core/
    json/Json.kt                  Strict, tiny JSON parser/serializer (no org.json)
    model/Purchase.kt             PurchasePayload + PurchaseState (TrivialDrive Purchase parity)
    model/Product.kt              ProductDefinition, ProductCatalog, DemoCatalog (gas/premium/infinite_gas)
    crypto/RsaKeys.kt             X.509/PKCS#8 parsing, key generation, fingerprints
    crypto/KeyConfig.kt           VerificationKeyConfig + KeySource (CafeBazaar/Custom/TestKeyOverride)
    crypto/PurchaseVerifier.kt    Local signature + payload verification
    crypto/ReceiptSigner.kt       Signs receipts exactly like the billing backend (SHA1withRSA)
    crypto/Base64Codec.kt         Lenient base64 decoding
    ledger/PurchaseRecord.kt      Ledger row model
    ledger/PurchaseLedgerStore.kt Persistence contract + in-memory implementation
    ledger/LocalBillingEngine.kt  Offline IabHelper: purchase, import, consume, refund
    ledger/LedgerSnapshot.kt      Immutable verified view of the ledger
    ledger/BillingResponse.kt     Response codes (0..8 wire codes + -100x helper codes)
    simulation/ReceiptSimulator.kt Token generation + mock receipts (incl. corrupt/tamper modes)
    tools/BillingCli.kt           `keygen` / `sign` / `verify` / `demo` command line
  src/test/kotlin/.../SelfTest.kt 33 dependency-free checks incl. an OpenSSL-signed golden vector
  src/test/kotlin/.../SelfTestJUnit4.kt  JUnit bridge for `./gradlew test`

app/                              Android application (Compose + Room + ViewModel)
  src/main/kotlin/com/farsitel/bazaar/app/
    IapApplication.kt             Manual DI container
    data/db/                      Room entity, DAO, database
    data/RoomPurchaseLedgerStore.kt  Room-backed PurchaseLedgerStore
    data/KeySettingsStore.kt      Persisted public key / test signing key
    data/BillingRepository.kt     Coroutine bridge between UI and billing-core
    player/PlayerStateStore.kt    TrivialDrive car state (gas tank)
    ui/BillingViewModel.kt        State holder for all screens
    ui/LocalIapApp.kt             Scaffold + bottom navigation
    ui/screens/                   Drive, Ledger, Token Lab, Settings
    ui/components/                Purchase confirmation sheet + shared UI
  src/debug/assets/dev_signing_key_pkcs8.pem   Throwaway DEV key (debug builds only)
  src/test/kotlin/.../KeySettingsTest.kt       JVM unit tests for KeySettings logic

docs/KEY_CONFIGURATION.md         How to configure keys and manage entitlements
docs/ARCHITECTURE.md              Data flow, verification pipeline, threat model
.github/workflows/android.yml     CI: unit tests + debug/release APKs + artifact upload
```

---

## Build & run

Requirements: JDK 17 and the Android SDK (platform 35, build-tools 35.x). Open the
repository in Android Studio, or from a shell:

```bash
./gradlew :billing-core:test          # 33 core checks, no Android SDK needed for the logic
./gradlew :app:assembleDebug          # builds standard + sidecar debug APKs
./gradlew :app:assembleRelease        # builds release APKs (R8/minified)
./gradlew :app:testStandardDebugUnitTest :app:testSidecarDebugUnitTest   # app JVM tests
```

The debug build is self-contained: it ships a throwaway dev key pair in
`app/src/debug/assets/dev_signing_key_pkcs8.pem`, activates it on first launch, and the
Drive screen's **Buy** buttons work immediately (a confirmation sheet appears, the receipt
is signed with the dev key, verified against the derived public key and stored in Room).

> The dev private key is for development only. Release builds do not include it, and the
> Settings screen lets you generate a fresh key pair or paste your real Cafe Bazaar key.

### Using the CLI (no Android device needed)

```bash
# Build the plain JVM module once (or use ./gradlew :billing-core:jar)
./gradlew :billing-core:jar   # -> billing-core/build/libs/billing-core.jar
JAR=billing-core/build/libs/billing-core.jar
STDLIB=$(find ~/.gradle -name 'kotlin-stdlib-2.*.jar' | head -1)

java -cp "$JAR:$STDLIB" com.farsitel.bazaar.core.tools.BillingCli keygen
java -cp "$JAR:$STDLIB" com.farsitel.bazaar.core.tools.BillingCli sign --key <private-pem>
java -cp "$JAR:$STDLIB" com.farsitel.bazaar.core.tools.BillingCli verify --pub <base64> --data <json> --sig <b64>
java -cp "$JAR:$STDLIB" com.farsitel.bazaar.core.tools.BillingCli demo
```

`demo` runs a scripted offline scenario (purchase premium, buy+consume gas, subscribe to
infinite gas, print entitlements, simulate a restart without a signing key, refund) so the
offline validation behaviour can be verified in CI without an emulator.

---

## UI walkthrough

| Tab | What it shows |
| --- | --- |
| **Drive** | The TrivialDrive car: tank gauge, Drive button, and the three catalog products (`gas` consumable, `premium` one-time, `infinite_gas` subscription) with live ownership pills read from the ledger. |
| **Ledger** | Every stored receipt with its live verification status (Owned / Consumed / Refunded / Invalid), signature details, and actions: Consume, Refund, Delete, Clear ledger, and "Re-verify". |
| **Token Lab** | Generate a valid mock receipt, a corrupted-signature receipt, or a tampered-payload receipt; hand-edit the JSON payload and sign it; verify and import any receipt. |
| **Settings** | Configure the trusted Cafe Bazaar public key, signature algorithm, and test signing key; generate a new test key pair, restore the built-in dev key, or clear keys. Shows the public key fingerprint and verifier status. |

---

## How local validation works (short version)

```
            ┌─────────────────────────────── offline ───────────────────────────────┐
 Tap Buy ──▶│ ReceiptSimulator: build canonical JSON payload, sign with test key    │
            │            │                                                          │
            │            ▼                                                          │
            │ PurchaseVerifier: parse X.509 public key, verify SHA1withRSA over the  │
            │ exact UTF-8 signedData bytes; check packageName / productId / token    │
            │            │                                                          │
            │            ▼                                                          │
            │ LocalBillingEngine: reject (>0) or insert into Room ledger             │
            │            │                                                          │
            │            ▼                                                          │
            │ LedgerSnapshot: isOwned(sku), entitlementState(sku)  ──▶ Compose UI    │
            └────────────────────────────────────────────────────────────────────────┘
```

Every time the UI resumes, `LocalBillingEngine.refresh()` re-reads Room, re-verifies each
receipt's signature with the currently configured key, and cross-checks the signed payload
against the denormalized columns. A ledger row that fails verification shows as
**Invalid** and grants nothing; swapping the trusted key immediately re-evaluates the whole
ledger (useful for key rotation and for the test-key override).

### What is verified for each receipt

1. **Signature** - `SHA1withRSA` (default; `SHA256withRSA` / `SHA512withRSA` selectable),
   over the exact `signedData` string as delivered, using the configured RSA public key.
2. **Payload shape** - `packageName`, `productId`, `purchaseTime`, `purchaseState`,
   `purchaseToken` (or legacy `token`), optional `autoRenewing`.
3. **Package binding** - payload `packageName` must equal the app's package name.
4. **Catalog binding** - `productId` must exist in the local `ProductCatalog`.
5. **State sanity** - `purchaseState` must be 0 (purchased), 1 (canceled) or 2 (refunded);
   tokens must be non-blank.
6. **Uniqueness** - `purchaseToken` is the primary key; re-importing an identical receipt is
   idempotent, re-using a token for different contents is rejected (`DUPLICATE_TOKEN`).
7. **Column integrity** - on every refresh, the stored columns (`productId`,
   `purchaseToken`, `packageName`) must match the signed payload.

---

## Integrating the billing module into an existing app

`billing-core` is a plain Kotlin/JVM module with no Android dependencies; the app layer
shows one way to wire it.

```kotlin
// 1. Configure the trusted key
val keyConfig = VerificationKeyConfig.fromCafeBazaarKey(
    publicKeyBase64 = "MIIBIjAN...your app-specific key...",
    expectedPackageName = context.packageName,
)

// 2. Build the engine around a persistent PurchaseLedgerStore (e.g. RoomPurchaseLedgerStore)
val engine = LocalBillingEngine(
    store = ledgerStore,
    verifier = PurchaseVerifier(keyConfig),
    catalog = myCatalog,
    packageName = context.packageName,
    signer = null, // no local signing in production: receipts come from the store
)

// 3. Query entitlements offline - safe on every launch, no network involved
val snapshot = engine.refresh() // call on Dispatchers.IO
if (snapshot.isOwned("premium")) enablePremiumFeatures()

// 4. Verify a receipt that arrives from the store / your backend
when (val result = engine.importReceipt(purchaseData, signature)) {
    is BillingOutcome.Ok -> grant(result.value) // persisted & verified
    is BillingOutcome.Failure -> report(result.code, result.message)
}
```

The app module's `BillingRepository` is a reference implementation of this wiring with
coroutines and Compose `StateFlow`; copy it (or replace it with your DI graph) when
embedding into another app.

---

## Key configuration and entitlement management

See [`docs/KEY_CONFIGURATION.md`](docs/KEY_CONFIGURATION.md) for:

- how to obtain and supply the Cafe Bazaar app-specific public key (`keystore.properties`
  `BAZAAR_PUBLIC_KEY`, Gradle property, or the Settings screen),
- how the debug dev key works and how to generate your own test key pair,
- algorithm choices (`SHA1withRSA` default for Bazaar, `SHA256withRSA` if your backend
  migrated),
- what the ledger stores, how entitlements are derived, and how to consume / refund /
  restore them,
- release-build checklist.

See [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) for the full data flow, the response
code table, and the threat model / known limitations (e.g. a local-only validator cannot
prevent a rooted device from reinstalling the app with an attacker-chosen test key - the
same limitation TrivialDrive documents).

---

## Package & compatibility notes

- **Application id**: `com.farsitel.bazaar` for the `standard` flavor (matches the spec;
  installing it *replaces* a real Cafe Bazaar store client on the device because the ids
  collide - only do that on test devices). The `sidecar` flavor appends `.local`
  (`com.farsitel.bazaar.local`) so it can be installed *next to* the real client.
- **Receipts are package-bound**: `purchasePayload.packageName` is verified against the
  running app's package name, so receipts generated under one flavor will not verify under
  the other. Use the Token Lab to generate receipts for the flavor you are testing.
- The app declares **no permissions** - specifically no `INTERNET` - to make the
  offline-first design explicit.
- `allowBackup=false` and backup exclusion rules keep the ledger and key settings off
  cloud backups so entitlements cannot be cloned onto another device.

---

## Testing

- `billing-core` has 33 dependency-free checks (`SelfTest`), including a receipt signed
  externally with **OpenSSL** (`openssl dgst -sha1 -sign`) that the Kotlin verifier must
  accept, plus tampering/corruption/foreign-key/malformed-input cases. The same checks run
  under JUnit via `SelfTestJUnit4` (`./gradlew :billing-core:test`).
- `app` has JVM tests for the pure key-settings logic (`KeySettingsTest`).
- `.github/workflows/android.yml` runs both test tasks, assembles **debug and release**
  APKs for both flavors, runs lint, and uploads them as workflow artifacts:
  - `debug-apks` - `app-standard-debug.apk`, `app-sidecar-debug.apk`
  - `release-apks` - `app-standard-release.apk`, `app-sidecar-release.apk`
  - `build-logs` - Gradle logs, test reports, lint HTML

### Release signing in CI

`assembleRelease` signs with a real release keystore when one is configured, otherwise the
workflow passes `-PfallbackReleaseSigningToDebug=true` so release APKs are signed with the
debug key and stay installable. To use a real release keystore, add these repository
secrets (the workflow wires them into `keystore.properties`-equivalent env vars that
`app/build.gradle.kts` reads):

| Secret | Meaning |
| --- | --- |
| `RELEASE_KEYSTORE_B64` | base64 of the `.jks`/`.keystore` file (preferred; decoded to `$RUNNER_TEMP/signing/release.keystore`) |
| `RELEASE_KEYSTORE_FILE` | path to the keystore if you provide it another way |
| `RELEASE_KEYSTORE_PASSWORD` | keystore password |
| `RELEASE_KEY_ALIAS` | key alias |
| `RELEASE_KEY_PASSWORD` | key password |

Locally, put the same values in `keystore.properties` (plus `BAZAAR_PUBLIC_KEY=...`).
Release APKs are R8-minified (`isMinifyEnabled = true`, `isShrinkResources = true`) and
never include the debug signing key asset.
