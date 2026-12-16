# Architecture

## Module dependency graph

```
        app (Android, Compose, Room, ViewModel)
          │  depends on
          ▼
     billing-core (pure Kotlin/JVM, zero runtime dependencies)
          ├─ json/        strict JSON parse/serialize
          ├─ model/       PurchasePayload, ProductCatalog, DemoCatalog
          ├─ crypto/      RsaKeys, VerificationKeyConfig, PurchaseVerifier, ReceiptSigner
          ├─ ledger/      PurchaseRecord, PurchaseLedgerStore, LocalBillingEngine, LedgerSnapshot
          ├─ simulation/  TokenGenerator, ReceiptSimulator
          └─ tools/       BillingCli (keygen / sign / verify / demo)
```

`billing-core` uses only `java.security` and `java.util.Base64`, so it is directly usable
from the Android app, from desktop JVM tooling, from unit tests, and (should you choose)
from a server that re-validates receipts.

## Runtime objects in the app

```
IapApplication
 └─ AppContainer
     ├─ LedgerDatabase (Room)            ──▶  RoomPurchaseLedgerStore : PurchaseLedgerStore
     ├─ KeySettingsStore (SharedPrefs)   ──▶  KeySettings (trusted public key, test key, algorithm)
     ├─ PlayerStateStore (SharedPrefs)   ──▶  gas tank StateFlow
     └─ BillingRepository
          ├─ PurchaseVerifier            (single instance, key swapped via updateConfig)
          ├─ LocalBillingEngine          (rebuilt when key settings change)
          └─ StateFlow<BillingUiState>   ──▶  BillingViewModel  ──▶  Compose screens
```

All `LocalBillingEngine` calls run on `Dispatchers.IO` inside `BillingRepository` because
Room forbids main-thread queries and signature verification is CPU work.

## Purchase flow (offline)

1. **Buy tapped** (`DriveScreen`) → `BillingViewModel.beginPurchase(sku)` →
   `BillingRepository.beginPurchase` → `LocalBillingEngine.beginPurchase`.
2. Engine checks the catalog, rejects non-consumables that are already owned
   (`ITEM_ALREADY_OWNED`) and asks `ReceiptSimulator` for a receipt:
   - builds a `PurchasePayload` (order id, package, sku, purchase time, state, developer
     payload, 256-bit random token, `autoRenewing` for subs),
   - serialises it to canonical JSON and signs the UTF-8 bytes with the configured test
     key (`SHA1withRSA` by default) → `SignedReceipt`.
3. `PurchaseSheetState.Confirming` shows the payload and **Cancel / Pay** buttons.
4. **Pay** → `completePurchase(intent, accepted = true)` → `importReceipt(...)`:
   - `PurchaseVerifier.verifyPurchase(signedData, signature)` → either
     `VerificationResult.Invalid(reason, detail)` or `Valid(payload, keySource, algorithm)`;
   - payload checks: expected SKU, catalog membership, non-blank token, valid state,
     package binding;
   - uniqueness: token must be new, or an identical replay (idempotent);
   - non-consumable exclusivity: only one live receipt per SKU;
   - `store.insert(record)` → Room.
5. `BillingViewModel.deliverEntitlement(record)` applies product effects:
   - `gas`: `consume(token)` immediately (row kept, `consumedAt` set) and +1 gas unit;
   - `premium`: tank refilled, car upgraded (ownership query);
   - `infinite_gas`: ownership query makes `drive()` free.
6. Sheet shows **Purchase complete** or the failure reason (with `BillingResponse` code).

If the app dies between step 4 and the consume in step 5, the ledger still contains an
active `gas` receipt. On next resume `recoverPendingConsumables()` finds it and delivers +
consumes it once - the offline equivalent of TrivialDrive's "Check for gas delivery".

## Verification pipeline details

`PurchaseVerifier.verifyPurchase(signedData, signature)` returns a typed result:

| Failure reason | Trigger |
| --- | --- |
| `MISSING_DATA` | `signedData`, `signature` or public key is null/blank |
| `BAD_SIGNATURE_ENCODING` | signature is not decodable base64 or decodes to zero bytes |
| `SIGNATURE_MISMATCH` | RSA verification fails (wrong key, wrong algorithm, modified payload or signature) |
| `MALFORMED_PAYLOAD` | signature valid but JSON is not a purchase payload (or columns disagree) |
| `WRONG_PACKAGE` | payload `packageName` differs from the configured expected package |
| `KEY_ERROR` | configured public key cannot be parsed as RSA X.509 |

`BillingResponse` mirrors the wire protocol so integrators can reason about codes exactly
as with `IInAppBillingService` / `IabHelper`:

| Source | Codes |
| --- | --- |
| Wire (`IInAppBillingService`) | `0 OK`, `1 USER_CANCELED`, `3 BILLING_UNAVAILABLE`, `4 ITEM_UNAVAILABLE`, `5 DEVELOPER_ERROR`, `6 ERROR`, `7 ITEM_ALREADY_OWNED`, `8 ITEM_NOT_OWNED` |
| TrivialDrive `IabHelper` parity | `-1001 REMOTE_EXCEPTION`, `-1002 SEND_INTENT_FAILED`, `-1003 VERIFICATION_FAILED`, `-1004 SUBSCRIPTIONS_NOT_AVAILABLE`, `-1005 MISSING_TOKEN`, `-1006`..`-1009` |
| Local-IAP specific | `-1010 LOCAL_SIGNER_UNAVAILABLE` (no test key configured), `-1011 DUPLICATE_TOKEN` |

## Threat model and limits

What local verification **does** prove:

- the receipt bytes were signed by the holder of the private key matching the trusted
  public key (RSA PKCS#1 v1.5 with SHA-1/256/512 over the exact UTF-8 payload);
- the payload is for this package and a SKU in this catalog;
- the database row has not been tampered with since it was written (signature re-check +
  column cross-check on every refresh).

What it **cannot** do (inherent to any on-device-only design, acknowledged by TrivialDrive
as well):

- an attacker who can re-package / patch the APK (rooted device) can substitute their own
  public key or stub the verifier. Obfuscation (`isMinifyEnabled` for release, keep rules
  in `proguard-rules.pro`) raises the bar but is not a cryptographic defence;
- receipts are trusted locally, so a refund issued on the store side is only reflected if
  something tells the app (the Ledger screen's **Refund** action mirrors that
  notification; a server integration would call it when the refund webhook fires);
- backup is disabled and excluded, so restoring to a new device requires re-importing
  receipts.

## Why a custom JSON parser?

`billing-core` is a pure Kotlin/JVM module without `org.json` or third-party
serializers so it can run unchanged in JVM tests, CLI tools and on a server. The parser in
`json/Json.kt` implements the RFC 8259 grammar strictly (no trailing commas, bounded
nesting depth of 32, rejects control characters, validates escapes), and
`Json.stringify(Json.parse(x))` is the identity on canonical receipts, so
`signedData` round-trips byte-for-byte - which matters because the signature covers those
exact bytes.

## Why no `INTERNET` permission?

The spec asks for an offline-first client where entitlements do not depend on real-time
server validation. Declaring no network permission makes that guarantee structural rather
than incidental: no code path in this app can reach the network. Apps that add server-side
receipt validation should add the permission in their own module.
