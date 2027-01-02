# Changelog

All notable changes to HomeConnect will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## [Unreleased]

### Added
- Optional Health Connect history access for older exports (#95, thanks @veelck). On supported devices the app offers access once per session when the range starts more than 30 days ago. Declining still allows export within the default window if the selected types are authorized.
- The warning explains the 30 days before the first grant and updates after returning from settings.

---

## [1.27] — 2027-01-02

### Fixed
- Screen-time minutes are tracked per **resumed activity** (package + class) instead of per package: an in-app activity switch (old activity pauses, new one resumes) followed by the old activity's `ACTIVITY_STOPPED` event used to close the session — most of the time spent on multi-activity apps (Instagram, Reddit, Swiggy…) was silently dropped, making the day read ~25–30% lower than Digital Wellbeing. A pause/stop now only ends the session when it belongs to the activity that is actually resumed. +2 unit tests.

---

## [1.26] — 2027-01-02

### Added
- Installed PWAs (Chrome WebAPKs) are split out of Chrome in the `usage` section, matching Digital Wellbeing: events from Chrome's web app activities (`org.chromium.chrome.browser.webapps.*`) are attributed to the web app's own `org.chromium.webapk.*` package (task root, via the hidden `getTaskRootPackageName()`), so the PWA shows under its own label instead of folding into Chrome. Regular tabs and custom tabs stay Chrome; if the task root cannot be read the time stays on Chrome as before.

---

## [1.25] — 2027-01-02

### Fixed
- Screen-time minutes now come from usage **events** — `ACTIVITY_RESUMED` → `ACTIVITY_PAUSED` / `ACTIVITY_STOPPED` durations clipped to the local day — instead of `queryUsageStats(INTERVAL_DAILY)`, whose OS buckets do not line up with the calendar day (today read 216 min against 23 min in Digital Wellbeing). Minutes, opens and unlocks all come from one `queryEvents` pass per day: a session already open at midnight is credited from 00:00, one still open at the export moment up to that moment, screen-off closes it, and `com.android.systemui` events are ignored.

---

## [1.24] — 2027-01-02

### Fixed
- Screen-time export resolves real app labels: `QUERY_ALL_PACKAGES` was missing, so Android 11+ package-visibility filtering turned every `getApplicationLabel` lookup into the raw package name (and hid the launcher from the exclusion list). Both work again.
- `launches` now counts app opens — the first `ACTIVITY_RESUMED` of a foreground stretch (previous foreground app was different, or the screen had been off; `com.android.systemui` ignored) — instead of every activity resume, which over-counted multi-activity apps (e.g. Chrome tabs) and the launcher.

---

## [1.23] — 2027-01-02

### Added
- Screen-time export: opt-in "Screen time" card on the Export tab adds a `usage` section to the daily record — `total_minutes`, `unlocks` and a per-app list `apps: [{package, app, minutes, launches}]` (foreground minutes sorted by usage; apps under a minute, the launcher, System UI and this app are left out). Reads Android's `UsageStatsManager` (`INTERVAL_DAILY` totals + `KEYGUARD_HIDDEN` events for unlocks); needs the "Usage access" special permission (`PACKAGE_USAGE_STATS`), granted on the system settings screen — the card has an "Open usage access settings" button while the grant is missing and the export refuses to run without it. Wired into the manual export, the daily worker, the frequent webhook worker, catch-up and server-commanded exports (`ExportConfig.includeUsage`, pref `include_usage`, refreshed at worker run time).

---

## [1.22] — 2027-01-01

### Changed
- New launcher icon: a circular anime girl badge with green headphones, antennae and a home/health emblem (source: `icon-source.png`). Adaptive icon added (`mipmap-anydpi-v26/ic_launcher.xml` + `ic_launcher_round.xml`, black background `@color/ic_launcher_background`, 108dp foreground with the badge at 70dp so the black ring stays flush with the launcher mask) plus refreshed legacy `ic_launcher.png` / `ic_launcher_round.png` mipmaps (48–192px). Regenerate with `python3 scripts/make_app_icons.py`.

---

## [1.21] — 2027-01-01

### Added
- Configurable frequent webhook sync: the "sync periodically" checkbox now has an interval picker (15 min / 30 min / 1 h / 2 h / 6 h), persisted as `frequent_webhook_minutes` and carried in `ExportConfig.frequentWebhookMinutes` (default 120). The periodic worker is re-scheduled with the chosen interval (`PeriodicWorkRequest` in minutes, clamped to 15–1440 — WorkManager's minimum for periodic work is 15 minutes). The checkbox label and toast now read "frequent webhook sync" instead of "every 2 hours".

---

## [1.20] — 2027-01-01

### Added
- Server-requested exports: optional "Command URL" on the Integrations tab. A 30-minute worker polls it (`GET`, `Bearer` = webhook token) for `{commands:[{id,start,end,include_sms?,otp_mode?}]}`, exports each requested range (health + SMS, per-command OTP mode and the current OTP rules), saves it locally and POSTs it to the webhook with `command_id`. Empty ranges are posted too so the server can confirm those days really have no data. Executed ids are kept (last 100); upload/permission failures retry with WorkManager backoff.
- `WebhookPayload.commandId` (`command_id`, omitted unless set).

### Changed
- `SmsRulesRepository` sends the webhook Bearer token with the rules request.

---

## [1.19] — 2026-01-01

### Added
- Server-provided OTP rules: an optional "OTP rules URL" field on the SMS card. Before each export that masks or excludes OTPs the app `GET`s a JSON rule set (`{version, detect[], mask[]}`), applies it, and caches the last good response; a failed fetch falls back to the cached set, then to the built-in rules. `detect` regexes run against `sender + "\n" + body`; `mask` regexes rewrite the body of OTP messages. Invalid/oversized patterns are skipped, an empty rule set is ignored. Defaults are the previous built-in heuristic.

---

## [1.18] — 2026-01-01

### Added
- OTP handling on the SMS card: **Mask OTP codes** (OTP messages stay, every 4+ digit group in the body becomes `****`) and **Exclude OTP messages** (OTP messages are dropped). One exclusive mode (`sms_otp_mode`: `FULL` default / `MASK` / `EXCLUDE`), persisted and refreshed by background workers like the SMS switch. Detection is a keyword-plus-code heuristic (OTP, one-time password, verification code, login code, security code, 2FA, passcode + a 4–8 digit code).

---

## [1.17.1] — 2026-01-01

### Security
- `android:allowBackup="false"`: the Android auto-backup no longer uploads the app's SharedPreferences (webhook URL and Bearer token) or fallback export files.
- The debug-signed APK is built with `debuggable=false`, so `adb run-as` cannot read app data (webhook token, exported health/SMS JSON).

---

## [1.17] — 2026-01-01

### Removed
- Google Drive sync is gone: Drive sign-in, the Drive upload worker path, the Google Cloud project/client ID settings, the `auto_sync_drive` setting, the Drive dependencies (play-services-auth, credentials, google-api-client, google-api-services-drive, google-http-client-gson) and the related UI cards and strings. The webhook (Integrations tab: URL + optional Bearer token) is the only delivery path besides local files.

---

## [1.16] — 2026-01-01

### Added
- SMS export: an opt-in switch on the Export tab adds each day's SMS messages (sender, text, ISO time, type) to the daily JSON as the `sms` section, so they are saved locally and delivered to Google Drive and webhooks together with the health data. The `READ_SMS` runtime permission is requested when the switch is turned on; without it (or with the switch off) an export is unchanged.
- CSV carries the daily count as `sms_total_messages`.

### Changed
- The app is now **HomeConnect** (application id `com.yesh.homeconnect`), forked from `kas-cor/healthconnect-export`; update check and repository links point at `xYesh/HomeConnect`.

---

## [1.14] — 2026-12-14

### Fixed
- Corrected sleep stage labels, glucose specimen sources and meal types, and body temperature measurement sites (#108, #109). Deep sleep no longer appears as “Out of bed”, and REM no longer appears as “Other (6)”. Re-export affected dates to correct existing files.
- The History viewer now formats JSON off the UI thread and renders only visible rows (#110). Long rows are split for display without truncating the text used for copying.

### Changed
- Updated Kotlin to 2.5.0, Compose BOM to 2026.12.00, AGP to 9.5.3 and Gradle to 9.9.3. The build uses Android SDK 37.1; minimum and target SDKs are unchanged.
- Added viewer tests for 2,000 heart-rate samples and long CSV rows (459 tests total).

---

## [1.13] — 2026-11-19

### Added

- **Own Google Cloud project, set inside the app (#89):** the OAuth server client ID is no longer a build-time constant. The Integrations tab has a "Google Cloud project" card: it shows the package name and the signing SHA-1 of the installed APK (with copy buttons) and takes a Web application client ID from the user's own project, so the released APK can sign in to Drive without being rebuilt — register an Android OAuth client for that package/SHA-1 pair, enable the Drive API, add yourself as a test user, paste the client ID. Switching the project signs the account of the previous project out, because its tokens are meaningless elsewhere; `Reset` goes back to the bundled project. Malformed values are rejected in place, and the bundled project is never stored as an override
- **Tests:** `GoogleClientIdStoreTest` (default fallback, normalization, override lifecycle, validation), `AppSignatureTest` (SHA-1 formatting, missing package/signer) and ViewModel coverage for switching, rejecting and resetting the project — 436 → 457 tests

---

## [1.12] — 2026-11-18

### Added
- **Detailed readings next to the daily aggregates (#85, by @ChathamDaleJ):** blood pressure, blood glucose, oxygen saturation, weight, body fat and heart rate now carry the individual measurements their aggregate was computed from — `readings` for the first five and `samples` for heart rate. Each entry has `time` (ISO-8601 local time with the offset the record was written in), the values and `source` (data-origin package name). The lists are oldest-first, default to `[]`, so JSON written by older versions still decodes, and only JSON carries them — CSV keeps daily totals. A day with more than 2000 readings of one type (a device writing heart rate every second) is evenly subsampled, so a day file and the every-2-hour webhook body stay bounded while `records_count` and the aggregates still count every record

### Fixed
- **Exercise type names came from a dense table, not from Health Connect's ids (#84):** 54 of the 61 official `ExerciseSessionRecord` ids were shifted by the gaps in the platform list (a `56 Running` session was exported as "Kite skiing", `70 Strength training` as "Table tennis", `37 Hiking` as "Meditation"), five ids (`79 Walking`, `80 Water polo`, `81 Weightlifting`, `82 Wheelchair`, `83 Yoga`) were missing and 18 ids that do not exist were invented. The mapper now follows the platform constants one-to-one and unknown ids fall back to `Other (<id>)` instead of losing the number. New data only — files exported before this fix keep their old labels

---

## [1.11] — 2026-11-18

### Added
- **`READ_HEALTH_DATA_IN_BACKGROUND`:** the app now declares and requests Health Connect's background read permission — Android 14+ rejects every read made from a scheduled worker without it. It is requested together with the per-type permissions, whenever a background delivery path is switched on, and at launch while automatic delivery is enabled (existing installs never saw a Health Connect dialog again)
- **`DeliveryAlertNotifier`:** one user-visible notification per delivery outage ("Delivery problems" channel), dismissed by the next successful send, so a broken pipeline is no longer silent. `POST_NOTIFICATIONS` is declared and requested as soon as an automatic delivery path is enabled (Android 13+), so the alert can actually be shown
- **`DeliveryOutcome`:** shared retry/notify policy for the delivery workers
- **`DailyHealthRecord.hasAnyData()`:** a day counts as delivered only when it carries at least one record
- **Tests:** background-permission handling (granted/missing), 4xx without retry, empty-day filtering, `WebhookResult.Error.isRetryable`, `ExportSettings.hasStoredWebhookUrl`, full `DeliveryLog.clear()`, permission string ↔ manifest check — 397 → 426 tests

### Changed
- **Foreground-service promotion is best effort:** Android 12+ forbids starting an FGS from the background, so `ExportForegroundNotifier.promoteToForeground()` reports its outcome and no worker depends on it any more
- **Retry policy:** HTTP 4xx answers are no longer retried (only network errors, 408/429 and 5xx); a `SecurityException` retries only while the background permission is actually granted
- **Catch-up:** also runs when nothing was ever delivered, requires an enabled automatic delivery path, and the watchdog alarm now fills only a real gap instead of queueing a run every six hours
- **Worker configuration:** a saved (even empty) webhook URL wins over the snapshot stored in the work request
- **Toolchain:** AGP 9.4.1 → 9.5.1, Gradle 9.8.0 → 9.9.1, Kotlin 2.4.21, WorkManager 2.12.0, kotlinx-serialization-json 1.13.0, Robolectric 4.18, Mockito 5.24.0, mockito-kotlin 6.4.0

### Fixed
- **Scheduled delivery was dead in the background:** Health Connect rejected every background read with `SecurityException`, the foreground-service workaround could not start (`mAllowStartForeground false`), and the workers retried forever with exponential backoff without delivering anything — the cause of the multi-day gaps between deliveries
- **Empty days advanced the resume point:** days pre-seeded by the batch reader without a single record were counted as delivered, so the catch-up believed it was up to date
- **`DeliveryLog.clear()`** left the last attempt/success timestamps and the resume point behind
- **Build:** the Dependabot bump of `kotlinx-coroutines-test` to 1.12.0 is not published in any configured repository and broke the build; pinned back to 1.11.0

---

## [1.10] — 2026-09-27

### Added
- **`GoogleAuthProvider`:** abstraction over Credential Manager sign-in and `AuthorizationClient` Drive authorization, with a `FakeGoogleAuthProvider` test double
- **`DriveSessionStore`:** remembers the connected Google account (SharedPreferences), because Credential Manager has no synchronous "last signed-in account" query
- **Tests:** Credential Manager sign-in scenarios (connected, cancelled, no Activity, lazy Drive scope, session restore, sign-out) and token-based `GoogleDriveRepositoryTest` cases (397 tests total)
- **Strings:** `vm_drive_access_required` / `vm_drive_access_denied` (211 strings per locale)

### Changed
- **Google Sign-In migration:** authentication now uses Credential Manager (`androidx.credentials` + `googleid`) instead of the legacy `GoogleSignIn` API, which allowed `play-services-auth` to move from `21.6.0` to `22.0.0`. The Drive OAuth scope is authorized separately through `AuthorizationClient` and requested **lazily** — connecting an account no longer asks for Drive access up front
- **Drive token handling:** `GoogleDriveRepository` authorizes requests with an OAuth access token (Bearer header) and refreshes it once on HTTP 401; the Drive scope consent screen is launched from `MainActivity` via an `IntentSender` launcher
- **Toolchain:** Android Gradle Plugin `9.4.0` → `9.4.1`

### Fixed
- **Missed deliveries caught up on app open:** days that were not delivered while the app was closed are sent when the app is opened

---

## [1.9] — 2026-09-25

### Fixed
- **Background delivery stopped silently:** a periodic run that threw `SecurityException`/`IllegalStateException` reported `failure`, and WorkManager terminates a failed periodic job permanently — delivery then stayed dead until the app was opened by hand
- **Reboot / app update lost the schedule:** `RECEIVE_BOOT_COMPLETED` was declared in the manifest but no receiver existed; `DeliveryBootReceiver` now re-enqueues the schedule and a catch-up after boot, package replace and MIUI `QUICKBOOT_POWERON`
- **Low-battery gate:** `setRequiresBatteryNotLow(true)` on both periodic workers silently blocked every run while the phone reported a low battery
- **Manual frequency cancelled the every-2-hours webhook** and the frequency itself was never persisted, so each launch reset it to Daily
- **Frozen configuration:** the daily job used `ExistingPeriodicWorkPolicy.KEEP` and kept the webhook URL/token from its first enqueue

### Added
- **`DeliveryWatchdog`** — inexact Doze-allowed alarm (every 6 h) that re-enqueues both periodic jobs and queues a one-shot catch-up
- **`CatchUpWebhookWorker`** — resumes from the newest day that was really delivered and sends every missed day in one payload (window 7 days on the first run, capped at 30)
- **`DeliveryLog`** — last attempt, last success and a 100-entry ring buffer in SharedPreferences
- **Schedule tab diagnostics** — "Background delivery" block (last attempt/result/success), delivery log dialog, battery-optimization state and an opt-in Doze exemption
- Tests: `CatchUpWebhookWorkerTest`, `DeliveryWatchdogTest`, `DeliveryLogTest`, `ExportSettingsTest`, `BatteryOptimizationTest`, `DeliveryBootReceiverTest`, `WatchdogAlarmReceiverTest`

### Changed
- Both periodic workers read the webhook settings from SharedPreferences at run time and return `retry` instead of `failure`
- Export frequency is persisted and restored; both periodic jobs use `ExistingPeriodicWorkPolicy.UPDATE`

## [1.8] — 2026-08-10

### Added
- **File actions in History:** every exported file can now be shared via the system share sheet (FileProvider) or deleted (with a confirmation dialog)
- **Export format selection:** JSON or CSV output, switchable in Settings; CSV is a flat summary (one row per day) with RFC 4180 escaping; switching formats removes the counterpart file for the same day
- **Auto-cleanup:** "Keep files for N days" retention setting in Settings — old exports are deleted on app start and after each export
- **Schedule time of day:** pick the hour for daily/weekly exports (hour dropdown in the Schedule card); the first run is delayed until the next occurrence of that hour
- **CSV mapper:** `CsvMapper` flattens `DailyHealthRecord` into a single CSV row with a fixed header, keeping header and row in sync
- **Tests:** CSV mapper, repository CSV format, file actions, retention, schedule hour (13 new CsvMapperTest, +8 LocalExportRepositoryTest, +9 ExportViewModelTest, +2 DailyExportWorkerTest, +3 DataModelsSerializationTest); `DateRangeCardTest` re-enabled (3 Compose tests now run)

### Changed
- **File listing:** `listExportedFiles` includes both `.json` and `.csv`; `deleteExport` removes both variants of a day; `isExported`/`getFilenameForDate` honor the configured format
- **Schedule:** `ScheduleManager.rescheduleExport` re-creates the periodic work silently when the hour changes

### Fixed
- **Locale validator:** `CSV` added to the allowlist of English abbreviations allowed in the Russian locale

---

## [1.7] — 2026-08-10

### Added
- **Update check:** New version check against GitHub Releases with a notification dot in the app bar; `What's new` dialog shows the latest release notes, with a download button
- **Tabbed navigation:** App redesigned with a bottom navigation bar (Export / History / Integrations / Schedule / Settings)
- **Google Drive auto sign-in:** Previous session is restored silently at app start — no extra "Sign in to Google" tap; a session-only signed-out flag prevents silent reconnection after an explicit sign-out
- **History:** "Show all files (N)" toggle reveals every exported file (all rows clickable), rendered lazily with a bounded-height list; card header now shows total file count and combined size
- **Settings tab:** Theme (system/light/dark) and language selection moved to a dedicated Settings screen; About card with GitHub link and update check
- **Tests:** silent sign-in / signed-out flag / update check / release notes / file-slicing tests (ExportViewModelTest, ExportedFilesCardTest)

### Changed
- **Drive status:** `ExportViewModel` now collects `DriveManager` state, so the connection status is correct immediately at launch
- **Schedule:** No "Scheduled export set" snackbar at every app start — confirmation appears only on explicit action
- **History:** Shows the newest 10 files with an expand toggle (previously a fixed list with "… and N more")

### Fixed
- **"Show all files" button:** The `%1$d` placeholder now shows the actual file count

---

## [1.6] — 2026-07-17

### Added
- **Build script (`build.sh`):** Multi-purpose CLI with `--run`, `--release`, `--install`, `--pull`, `--test`, `--logs`, `--help` flags
- **Russian README (`README.ru.md`):** Full 437-line translation of README into Russian
- **README sync validator:** `scripts/locale-validator.py` now checks section alignment between `README.md` and `README.ru.md`
- **English badge in README.ru.md:** Symmetric `[![English](README.md)](README.md)` link

### Changed
- **README.md:** Added Russian badge, `build.sh` documentation table, step-by-step translation guide for new locales
- **AGENTS.md:** Updated build command references from `./build` to `./build.sh`

---

## [1.5.1] — 2026-06-15

### Added
- **Full localization via `stringResource()`:** All hardcoded English strings in UI components replaced with `stringResource()` calls:
  - `DataTypeCard` — 25+ strings (categories, data type names, buttons, content descriptions)
  - `DateRangeCard` — export period labels, date picker, 30-day limit warning
  - `DriveStatusCard` — connection status, sync state, sign-in/sync/sign-out buttons
  - `ScheduleCard` — scheduling mode labels, enable/disable, every-2-hours checkbox
  - `ExportScreen` — progress page counter ("page" / "стр.")
- **Russian localization section in README:** Full documentation section in Russian for Russian-speaking users
- **Locale validation script:** `scripts/locale-validator.py` added for CI
- **Locale validation job in CI:** New `locale` workflow step that validates translations on every push

### Changed
- **String length optimization:** Shortened `health_connect_access_limit` and `every_2_hours_webhook` to prevent layout breaking on narrow screens
- **ExportScreen:** `ExportScreen` refactored to use separate manager classes (`DriveManager`, `WebhookManager`, `ScheduleManager`) and `ExportDataUseCase` — cleaner MVVM
- **HealthConnectRepository:** TypeHandler pattern introduced for batch data type processing, `onPageProgress` callback, protection against 100+ page pagination loops
- **UI:** File refresh now reads from disk after export to show all files immediately
- **Tests:** `DateRangeCardTest` added — 8 Compose UI tests for presets, custom dates, date picker interaction; total test count **262 → 323**
- **Docs:** AGENTS.md fully synced with current architecture, README.md localization section updated

### Fixed
- **Git stash corruption:** Restored 5 files corrupted by `git stash pop` during development (`HealthConnectRepository.kt`, `DailyExportWorker.kt`, `ExportViewModel.kt`, `ExportScreen.kt`, `ExportViewModelTest.kt`)
- **Hardcoded Russian string:** `"стр."` → `stringResource(R.string.export_progress_page)` in `ExportScreen.kt`
- **Stale files:** Cleaned up orphaned `HealthConnectRepositoryTest.kt`

### Removed
- `HealthConnectRepositoryTest.kt` (53 tests) — old API (`readPeriod`) replaced by day-by-day `readDay` loop

## [1.5] — 2026-06-08

### Added
- **Every-2-hours webhook:** New `Every2HoursWebhookWorker` that reads today's data and sends to webhook every 2 hours (no local save, no Drive sync)
- **Test webhook button:** Manual test of webhook connection with success/failure feedback
- **File sorting descending:** Exported files list now shows newest files first (by `lastModified()`)
- **Health Connect access limit warning:** Info text in DateRangeCard about 30-day data access limit for Health Connect
- **Tests:** `Every2HoursWebhookWorkerTest` — 18 tests covering happy path, blank URL, exceptions, scheduling, constants
- **HealthConnectRepository improvements:** Logging, `onPageProgress` callback, protection against 100+ page pagination loops

### Fixed
- **Webhook URL validation:** `setAutoSendWebhookEvery2Hours()` now checks for blank webhook URL before enabling with a helpful message
- **Schedule cancellation:** `DailyExportWorker.cancel()` now also cancels the 2-hour webhook worker (was orphaned before)

### Dependencies
- Kotlin `2.1.20` → `2.3.21`
- Gradle wrapper `9.4.1` → `9.5.1`
- `core-ktx` `1.12.0` → `1.18.0`
- `lifecycle-viewmodel-compose` `2.7.0` → `2.10.0`
- `play-services-auth` `21.0.0` → `21.6.0`
- `work-runtime-ktx` `2.9.0` → `2.11.2`
- `kotlinx-serialization-json` `1.6.2` → `1.11.0`
- `mockito-core` `5.11.0` → `5.23.0`
- `mockito-kotlin` `5.11.0` → `5.23.0`
- `ktlint` `12.1.0` → `14.2.0`
- `androidx.test.ext:junit` `1.1.5` → `1.3.0`
- CI actions: `setup-python` v5→v6, `git-auto-commit-action` v5→v7, `action-gh-release` v2→v3

### Removed
- `HealthConnectRepositoryTest.kt` (53 tests) — old API (`readPeriod`) replaced by day-by-day `readDay` loop

---

## [1.4] — 2026-06-07

### Fixed
- **Date range:** `endDate` теперь включает текущий день (LocalDate.now() вместо yesterday)
- **Presets:** 7 и 30 дней корректно включают сегодняшний день (7d = today-6..today, 30d = today-29..today)
- **DatePicker UI:** Подсветка дат в пикере обновлена под новые пресеты

---

## [1.3] — 2026-05-27

### Added
- **Webhook:** JSON payload format changed to `{"messages": [...]}` envelope via `WebhookPayload` data class
- **UI:** Export progress with per-day progress bar (read/save phases)
- **UI:** Cancel export button during active export
- **Docs:** README and AGENTS.md updated with webhook payload format specification

### Changed
- **Export:** Day-by-day reading with progress tracking instead of bulk read
- **Viewmodel:** Export cancellation support via `Job.cancel()`, progress state fields
- **Strings:** Added progress and cancel-related string resources (EN + RU)

## [1.2] — 2026-05-27

### Added
- **Tests:** `LocalExportRepositoryTest` — 24 file operation tests (save, list, cleanup, isExported)
- **Tests:** `HealthConnectRepositoryTest` — expanded from 13 to 53 tests (readDay with Sleep/Weight/Calories/Speed/Menstruation/Exercise/Hydration, pagination edge cases)
- **Tests:** `GoogleDriveRepositoryTest` — expanded with 4 edge cases (delete exception, list exception, scopes, special chars)
- **Tests:** `WebhookRepositoryTest` — rewritten from 13 to 39 tests: local HTTP server via `ServerSocket(0)` replaces `mockStatic(URL)`
- **Tests:** `ExportDataUseCaseTest` — 15 use case tests
- **Tests:** `ExportViewModelTest` — 2 new tests
- **Tests:** `DailyExportWorkerTest` — expanded from 14 to 25
- **Tests:** `LocaleManagerTest` — expanded to 12 tests
- **Tests:** Coverage improvements: `repository` ~13% → **~55%**, total 295 tests

### Changed
- **Coverage gate thresholds:** `repository` LINE minimum raised to **≥ 35%**
- **README.md:** Updated test suites table with new files and counts
- **AGENTS.md:** Synced test structure and file listings

## [1.1] — 2026-05-26

### Added
- **CI/CD:** JaCoCo coverage gate with 9 rules (4 global + 5 per-package)
- **CI/CD:** Coverage badge auto-generated on push to `main`
- **CI/CD:** ktlint check integrated into pipeline
- **Lint:** ktlint plugin added, `ktlintFormat` applied
- **Webhook:** Bearer auth support, URL validation
- **Tests:** `DataModelsSerializationTest` — 36 roundtrip serialization tests
- **Tests:** `DailyExportWorkerTest` — 14 WorkManager tests
- **Tests:** `HumanReadableMapperTest` — expanded to 33 tests
- **Docs:** README updated with coverage gate, badge, CI/CD pipeline
- **Docs:** `AGENTS.md` rewritten with full project documentation
- **Docs:** `CHANGELOG.md` — this file

### Changed
- **API upgrade:** Android API 37, Gradle 9.4.1, AGP 9.2.0, Kotlin 2.3.21
- **UI:** Jetpack Compose UI refactor, themes, animations
- **Build:** JaCoCo CSV report enabled for badge generator

### Fixed
- **Data:** Pagination fixes in `readAllPages`, `Double?` safety in SpeedData
- **Fixes:** 17 Health Connect API fixes, MIUI permission workarounds, `readWeight` fix

### Localization
- **Russian (ru):** UI strings translated

## [1.0] — Initial release

### Added
- Daily JSON export of 20 Health Connect data types
- Local storage in `health_YYYY-MM-DD.json` format
- Scheduled export via WorkManager (daily / weekly)
- Google Drive sync with OAuth 2.0
- Webhook delivery (POST JSON to URL)
- Date range selection (7/30 days or custom)
- Material3 UI with Jetpack Compose
- CI/CD: lint, unit tests, JaCoCo coverage, debug & release APKs
- GitHub Release with auto-changelog

---

[1.14]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.14
[1.13]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.13
[1.12]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.12
[1.11]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.11
[1.10]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.10
[1.9]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.9
[1.8]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.8
[1.7]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.7
[1.6]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.6
[1.5.1]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.5.1
[1.5]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.5
[1.4]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.4
[1.3]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.3
[1.2]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.2
[1.1]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.1
[1.0]: https://github.com/kas-cor/healthconnect-export/releases/tag/v1.0
