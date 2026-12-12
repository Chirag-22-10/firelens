<div align="center">

<img src="docs/assets/header.svg" alt="FireLens: your Firebase projects, in your pocket" width="100%"/>

<br/>

<img src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin 2.4"/>
<img src="https://img.shields.io/badge/Compose_Multiplatform-1.12-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Compose Multiplatform 1.12"/>
<img src="https://img.shields.io/badge/iOS-16%2B-111111?style=for-the-badge&logo=apple&logoColor=white" alt="iOS"/>
<img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0+"/>
<img src="https://img.shields.io/badge/Backend-none-FF6A1A?style=for-the-badge" alt="No backend"/>

<h3>Crashes, releases, Remote Config and analytics for your Firebase projects,<br/>in one fast native app for iPhone and Android.</h3>

<a href="#-features">Features</a> ·
<a href="#-screenshots">Screenshots</a> ·
<a href="#-how-it-works">How it works</a> ·
<a href="#-getting-started">Getting started</a> ·
<a href="#-status">Status</a> ·
<a href="#-security">Security</a>

</div>

<img src="docs/assets/divider.svg" width="100%" alt=""/>

## ✨ Features

<img src="docs/assets/features.svg" alt="Six features: crash monitoring, release health, Remote Config with safe publishing, Google Analytics, realtime activity, private by design" width="100%"/>

<table>
<tr>
<td width="50%" valign="top">

**📉 Overview**<br/>
Active users with period-over-period change, audience tiles, stability, latest release, Remote Config status and quota usage, all on one screen.

**🐞 Crashes**<br/>
Fatal, non-fatal and ANR trends, top issues, affected installs and stack details, read from your Crashlytics → BigQuery export.

**🚀 Releases**<br/>
Version adoption, an adoption trend, crash-free users per version, a live per-version view and a compare of any two releases.

</td>
<td width="50%" valign="top">

**🎛️ Remote Config**<br/>
Search and filter parameters by group, edit in a local draft, review the diff, validate on the server, then publish. Version history, compare, rollback, backups and JSON import/export are included.

**📊 Analytics**<br/>
GA4 users, sessions, engagement and events, with breakdowns by platform, device, version and country, plus a **realtime** card for the last 30 minutes.

**🔔 Usage & alerts**<br/>
API request and quota utilization, plus alert rules for crash spikes, stability drops, quota limits and config changes.

</td>
</tr>
</table>

> [!NOTE]
> FireLens never shows a missing metric as **0**. If an API doesn't expose a number (for example crash-free *sessions*), the tile says **Unavailable** and explains why.

<img src="docs/assets/divider.svg" width="100%" alt=""/>

## 📱 Screenshots

<div align="center">
<table>
<tr>
<td align="center"><img src="docs/screenshots/overview-dark.png" width="250" alt="Overview, dark theme"/><br/><sub><b>Overview</b> · dark</sub></td>
<td align="center"><img src="docs/screenshots/stability-dark.png" width="250" alt="Stability section with guided setup"/><br/><sub><b>Stability</b> · guided setup</sub></td>
<td align="center"><img src="docs/screenshots/more-light.png" width="250" alt="More screen, light theme"/><br/><sub><b>More</b> · light</sub></td>
</tr>
</table>
<sub>Captured on an iPhone 16 running FireLens against a real Firebase project.</sub>
</div>

### Design

FireLens uses its own **"ember on ink"** design system, built on Material 3:

- **Palette:** an ember accent on cool ink neutrals, with light and dark themes that follow the system. Status and chart colours meet WCAG AA contrast.
- **Components:** large titles that fade into a compact bar, flat cards with hairline borders, an equal-height metric grid, segmented range controls and a gradient summary card.
- **Charts:** drawn on Canvas, with smooth curves, gradient fills and touch inspection. No chart library.
- **Motion:** skeleton shimmer while loading, animated charts and bars, a pulsing *live* badge.

<img src="docs/assets/divider.svg" width="100%" alt=""/>

## 🔌 How it works

<img src="docs/assets/how-it-works.svg" alt="The FireLens app signs in with Google and calls official Google APIs directly; there is no FireLens server" width="100%"/>

The app signs in with Google and calls Google's **public, documented APIs** directly from the device:

| Data | API |
|---|---|
| Projects & apps | Firebase Management API |
| Remote Config | Firebase Remote Config REST API |
| Analytics & realtime | Google Analytics Data API · Admin API |
| Crashes | BigQuery API (Crashlytics export dataset) |
| Usage & quotas | Cloud Monitoring API · Service Usage API |

It doesn't scrape the Firebase console, call undocumented endpoints or ask for service-account keys.

```mermaid
flowchart LR
    UI["Compose UI<br/>(shared, Material 3)"] --> VM["ViewModels<br/>(MVVM, Koin)"]
    VM --> R["Repositories"]
    R --> C["Cache<br/>(Room KMP)"]
    R --> N["GoogleApiClient<br/>(Ktor)"]
    N --> A["Session &amp; tokens<br/>(Keychain / Keystore)"]
    N --> G[("Google APIs")]
```

<details>
<summary><b>Tech stack</b></summary>

<br/>

| Layer | Choice |
|---|---|
| Language | Kotlin 2.4 (Multiplatform) |
| UI | Compose Multiplatform 1.12, Material 3, Canvas charts |
| Architecture | MVVM, Koin 4 for dependency injection |
| Networking | Ktor 3 (OkHttp on Android, Darwin on iOS), kotlinx.serialization |
| Storage | Room KMP cache; credentials in Keychain / Android Keystore only |
| Auth | iOS: `ASWebAuthenticationSession` + PKCE · Android: Google Identity `AuthorizationClient` |

</details>

<details>
<summary><b>Project structure</b></summary>

<br/>

```
composeApp/src/
├── commonMain/kotlin/app/firelens/
│   ├── core/        auth · connection · network · data · database · designsystem · ui · util
│   └── feature/     dashboard · crashlytics · releases · remoteconfig · analytics
│                    usage · alerts · connections · projects · settings · more
├── androidMain/     Keystore, AuthorizationClient, OkHttp engine
├── iosMain/         Keychain, ASWebAuthenticationSession, Darwin engine
└── commonTest/      unit tests
androidApp/          Android application module
iosApp/              Xcode project (SwiftUI host)
```

</details>

<img src="docs/assets/divider.svg" width="100%" alt=""/>

## 🛠️ Getting started

### 1. Google Cloud / Firebase setup (once)

FireLens calls Google APIs as **your OAuth client**, so you need one Google Cloud project to own it. This can be any Firebase project.

1. **Enable APIs.** In Google Cloud Console → *APIs & Services → Library*, enable:
   - Firebase Management API
   - Firebase Remote Config API
   - Google Analytics Data API
   - Google Analytics Admin API
   - BigQuery API
   - Cloud Monitoring API
   - Service Usage API
2. **Consent screen.** Set up the *OAuth consent screen*, and add yourself as a test user (or publish the app).
3. **Create OAuth clients** in *Credentials → Create credentials → OAuth client ID*:
   - **iOS:** bundle ID `app.firelens.mobile`
   - **Android:** package `app.firelens.mobile` plus the SHA-1 of your signing key (`keytool -list -v -keystore <your.jks>`)

### 2. iOS

```bash
cp iosApp/Configuration/Secrets.xcconfig.template iosApp/Configuration/Secrets.xcconfig
# Fill in GOOGLE_IOS_CLIENT_ID, GOOGLE_IOS_REVERSED_CLIENT_ID and DEVELOPMENT_TEAM
open iosApp/iosApp.xcodeproj   # then Run on your iPhone
```

`Secrets.xcconfig` is git-ignored. A free Apple Personal Team is enough to run on your own device.

### 3. Android

```bash
./gradlew :androidApp:assembleDebug      # debug build
./gradlew :androidApp:assembleRelease    # signed release, see below
```

Release signing reads `~/.firelens/keystore.properties`, which stays outside the repository:

```properties
storeFile=/absolute/path/to/firelens-release.jks
storePassword=…
keyAlias=firelens
keyPassword=…
```

### 4. Connect a project

Open the app → **Continue with Google** → pick a Firebase project → **Check access** → **Save**.

FireLens checks which features your account can use, and asks for Remote Config's extra permission only the first time you open it.

<details>
<summary><b>Optional: crash data and self-reporting</b></summary>

<br/>

- **Crashes** need the Crashlytics → BigQuery export. In the Firebase console go to *Project settings → Integrations → BigQuery*, link it, and turn on Crashlytics. The daily batch export works on the free Spark plan.
- The iOS host app can report **its own** analytics and crashes to a Firebase project, which is handy for trying FireLens on real data. Drop a `GoogleService-Info.plist` into `iosApp/iosApp/`. It's git-ignored, and the app skips Firebase entirely when the file is absent.

</details>

### Tests

```bash
./gradlew :composeApp:testAndroidHostTest
```

64 unit tests cover:
- Remote Config template parsing, diff and validation
- JSON tools, version ordering, analytics and release maths
- Crash SQL generation and alert rules
- Connection storage and scopes
- The HTTP client: GET retries, a single 401 refresh, 412 conflicts, and **production writes never retried**

<img src="docs/assets/divider.svg" width="100%" alt=""/>

## 📋 Status

Statuses describe what has actually been verified, not just what is planned.

| Area | Status |
|---|---|
| iOS build, Google sign-in, project connection | ✅ Verified on iPhone 16 |
| Overview, Analytics, Remote Config (read) | ✅ Verified against a live project |
| Realtime (Analytics and Releases) | ✅ Implemented · 🟡 being verified on device |
| Releases (per-version adoption and crash-free) | ✅ Implemented · 🟡 waiting for GA4 data processing |
| Crashes (BigQuery export) | ✅ Implemented · 🟡 needs a linked Crashlytics export to verify |
| Remote Config publish / rollback | ✅ Implemented and unit-tested · not run against production by design |
| Android | ✅ Release APK builds and launches · 🟡 Google sign-in not yet verified on a device |

<img src="docs/assets/divider.svg" width="100%" alt=""/>

## 🔒 Security

- **Read-only by default.** Write mode is an explicit opt-in in Settings.
- **Safe publishing.** Every publish or rollback:
  - shows a diff for review and is validated on the server first;
  - is checked against the template's ETag so another person's change is never overwritten;
  - saves a local backup;
  - needs explicit confirmation.
- **No automatic retries for writes.** Only safe reads are retried.
- **Credentials stay in the Keychain / Android Keystore**, apart from the regular database. Signing out clears tokens and cached data.
- **Nothing sensitive in logs.** Debug logs record method, host, path, status and Google's error reason only, never tokens, headers or query strings. Release builds log nothing.
- **No embedded WebViews** for Google sign-in.
- **No secrets in the repository.** OAuth client IDs, team IDs, Firebase plists and signing keys are all git-ignored.

<img src="docs/assets/divider.svg" width="100%" alt=""/>

<div align="center">

<sub>FireLens is an independent developer tool. It is <b>not</b> an official Google or Firebase product.<br/>Firebase, Crashlytics, Google Analytics and BigQuery are trademarks of Google LLC.</sub>

</div>
