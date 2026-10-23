# Bank Webhook Forwarder

A lightweight Android app (Kotlin + Jetpack Compose, single module) that listens
for banking-app notifications and forwards **deposit alerts** to your own
webhook URL as JSON.

When a notification from a selected bank looks like money coming in, the app POSTs:

```json
{"package":"com.mbmobile","title":"MBBank","text":"NAP 500000 VND vao tai khoan ***1234. So du: 1.500.000 VND","timestamp":1729670400000,"amount":500000,"balance":1500000,"rule":"NAP"}
```

`timestamp` is the notification's post time in epoch milliseconds. `amount`,
`balance` and `rule` are enrichment fields (v1.1+) and are omitted when they
could not be extracted.

## What's new in 1.1.0

- **More deposit patterns** — besides `NAP …`: balance-increase phrasing
  ("Số dư tăng …", diacritics-insensitive), explicit credits (`+500,000 VND`),
  and "tiền vào / nhận tiền" phrasing. Expenses (`-500,000 VND`) never match.
  The matched rule's name travels in the payload's `rule` field.
- **Balance extraction** — "So du: 1.500.000" is parsed into `balance`.
- **HMAC signing** — optional secret; deliveries carry
  `X-Bank-Forwarder-Signature: sha256=<HMAC-SHA256 of the JSON body>`.
- **Fallback webhook URL** — tried automatically when the primary fails
  after all retries.
- **Forward all notifications** toggle — forward everything from the
  listened apps, not only deposits.
- **De-duplication** — the same notification re-posted by Android within
  5 minutes is forwarded only once.
- **Bigger, smarter log** — keeps the last 50 entries, with All / Success /
  Failed filters and a per-entry **Resend** button.

## Features

- **NotificationListenerService** (`service/BankNotificationListener.kt`)
  - Package filter: selected banks, custom packages, or *all apps*.
  - Extracts title / text (incl. big text) / `postTime`.
  - Deposit detection with the regex `NAP\s*([0-9][0-9.,]*)` (case-insensitive;
    thousand separators `.` / `,` are tolerated, see `core/DepositDetector.kt`).
  - Async OkHttp POST with **retry: max 3 attempts**, 1 s / 2 s backoff,
    retrying only IO failures, HTTP 429 and 5xx (`net/RetryPolicy.kt`).
  - Every outcome is written to the activity log; the service asks the system
    to rebind if the listener connection is dropped.
- **Compose UI** (single screen)
  - Status card: notification-access granted or not (1-click button opening
    `Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS`), plus a
    battery-optimisation exemption prompt
    (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`).
  - Webhook URL field, persisted with **DataStore Preferences**.
  - Bank checklist: MBBank, Vietcombank, Techcombank, ACB + custom packages,
    or a **"Listen to all apps"** toggle.
  - Live activity log: last **10** forwarded notifications with their HTTP
    status and attempt count.
  - **Test webhook** button sending a mock MBBank deposit through the real
    sending path.
- **Zero unnecessary dependencies**: Compose Material 3, DataStore, OkHttp,
  coroutines. JSON is serialised by hand; settings/log storage is
  dependency-free.

## Built-in bank packages

Verified against Google Play / AppBrain listings on 2026-10-23:

| Bank | App | Package |
|---|---|---|
| MBBank | MB Bank | `com.mbmobile` |
| Vietcombank | VCB Digibank | `com.VCB` |
| Techcombank | Techcombank Mobile | `vn.com.techcombank.bb.app` |
| ACB | ACB ONE | `mobile.acb.com.vn` |

Any other bank can be added in the UI by package name.

## Project structure

```
app/src/main/java/com/bankforwarder/app/
├── MainActivity.kt / BankForwarderApp.kt   (entry point + tiny service locator)
├── core/
│   ├── BankApps.kt                         (built-in bank catalogue)
│   └── DepositDetector.kt                  (NAP regex, pure Kotlin)
├── data/
│   ├── SettingsStore.kt                    (DataStore: settings + log, cached snapshot)
│   └── LogEntry.kt                         (log model + dependency-free codec)
├── net/
│   ├── WebhookClient.kt                    (OkHttp POST + retry)
│   ├── WebhookPayload.kt                   (exact JSON payload, pure Kotlin)
│   └── RetryPolicy.kt                      (max 3 attempts, pure Kotlin)
├── service/
│   └── BankNotificationListener.kt         (NotificationListenerService)
└── ui/
    ├── MainScreen.kt                       (Compose UI)
    ├── MainViewModel.kt
    ├── Permissions.kt                      (settings intents + permission checks)
    └── theme/Theme.kt
app/src/test/…                              (JUnit tests for the pure-Kotlin core)
.github/workflows/build-apk.yml             (CI: unit tests + debug APK)
```

## Build

### Android Studio (Windows — recommended)

1. Open this folder in Android Studio and let Gradle sync.
2. Run the `app` configuration on your phone, or *Build → Build APK(s)*.

### Command line

Requires JDK 17 and Gradle 8.7+ (or Android Studio's bundled Gradle):

```powershell
gradle testDebugUnitTest   # unit tests
gradle assembleDebug       # APK -> app\build\outputs\apk\debug\app-debug.apk
```

### GitHub Actions

Push this repo to GitHub and the included workflow builds the debug APK and
runs the unit tests on every push, uploading the APK as a build artifact.

## Set up on the phone

1. Install the APK and open the app.
2. Tap **Grant notification access** and enable *Bank Webhook Forwarder*.
3. Tap **Ignore battery optimisation** so the listener is not killed in the
   background (on Xiaomi/Oppo/Vivo also set the app's battery mode to
   "No restrictions" in system settings).
4. Paste your **Webhook URL**, tap **Save**.
5. Choose the banks to listen to (or enable *Listen to all apps*).
6. Tap **Test webhook** and check the activity log shows `HTTP 200`.

## Webhook receiver example (Node.js)

```js
import express from "express";
const app = express();
app.use(express.json());
app.post("/webhook", (req, res) => {
  const { package: pkg, title, text, timestamp } = req.body;
  console.log(new Date(timestamp), pkg, title, text);
  res.sendStatus(200);           // any 2xx counts as delivered
});
app.listen(3000);
```

Return `2xx` for success. `429`/`5xx` and network errors are retried up to
3 attempts; other `4xx` responses are treated as final.

## Notes & limits

- Detection covers the patterns listed above. A bank inventing yet another
  phrasing will need a new rule in `DepositDetector` (it's a small ordered
  list of regexes — PRs welcome).
- Cleartext HTTP is allowed because webhook endpoints are often LAN servers
  (n8n, Home Assistant, …). Prefer `https://` whenever possible.
- The listener only sees notifications posted *while access is granted*;
  Android does not replay old notifications.
- On aggressive OEM ROMs, locking the app in Recents also helps it survive.

## Verification status

- All Kotlin sources type-check and compile (Kotlin 2.0.20 + Compose compiler,
  against android-34 and the exact dependency versions in
  `gradle/libs.versions.toml`).
- 17 JVM unit tests pass (detector, payload JSON, retry policy, log codec).
- The full APK packaging step is done by Android Studio / the GitHub Actions
  workflow above.
