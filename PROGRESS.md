# FireLens — Progress Tracker

_Live tracker. Updated as work proceeds._

## Environment (inspected 2026-12-12)
| Tool | Status |
|---|---|
| Java | OpenJDK 17.0.20.1 (Homebrew) |
| Gradle | 9.6.0 via wrapper |
| Android SDK | platforms 31–37, build-tools 35/36 |
| Android Studio | installed |
| Xcode | 27.2 (27B52) |
| iOS Simulator runtimes | **none installed** (`xcrun simctl list runtimes` is empty) |

## Log
- Foundation: Gradle/KMP project created; Android debug APK and iOS simulator Kotlin compilation succeed.
- Data layers implemented: auth/session, Firebase Management, Remote Config (ETag, backups, validate, publish, rollback, history), Analytics Data/Admin, Crashlytics via BigQuery, Releases, Usage (Monitoring + Service Usage), Alerts.
- Full shared Compose UI: auth, projects, Overview, Crashes (+issue detail), Releases, Remote Config (list, editor, JSON editor, review/publish, history/compare/rollback, backups, import/export), Analytics, Usage, Alerts, Settings, Account.
- Android: debug APK built and launched on emulator (Medium_Phone_API_37.0): sign-in screen renders. **Build verified.**
- iOS: Xcode project created (iosApp/), signed with a free Personal Team, built for a physical iPhone 16 (iOS 26.6) and installed. **Build verified.** First launch blocked until the developer profile is trusted on the device.
- Google OAuth clients not yet configured, so sign-in has **not been live tested**.
- Onboarding reworked: the mandatory Google login is replaced by Firebase connection management.
  - Supports multiple connections (manual OAuth access token or Google sign-in), stored in Keystore/Keychain.
  - Pre-save capability test against official APIs; switch, reconnect and remove.
  - Expired and missing-scope states route to Reconnect.
  - The dashboard opens automatically when a saved connection exists.
- Android (emulator): the Connections screen renders, and the editor rejects a pasted `AIza…` API key with an explanation. **Build verified.**
- iOS (iPhone 16): rebuilt, installed and launched. **Build verified.**
- Connection test against a real project with a real token: **not yet live tested.**

- Google sign-in only: the pasted access-token method is removed.
  - Token connections saved by earlier builds are dropped when the app loads.
  - Sign-in asks for every dashboard scope in one consent screen.
  - Project discovery after sign-in no longer fails when no connection is active.
- UI refresh: branded welcome screen; a 4-step add-project flow (account, project picker with search, access check, name and save); restyled project cards.
- Android compile verified. iOS rebuilt, installed and launched on iPhone 16.
- Google sign-in itself is **not live tested**: the OAuth clients are not created yet, and the iOS client ID is not set.

## Next
- OAuth client setup (Android package + SHA-1; iOS client ID into iosApp/Configuration/Secrets.xcconfig)
- Automated tests, docs (README, FIREBASE_SETUP, API_LIMITATIONS, SECURITY), feature status table
