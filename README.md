<div align="center">
  <img src="iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/app-icon-1024.png" width="96" alt="MovieMate App Icon" />

  <h1>MovieMate</h1>

  <p>
    <strong>Cross-platform personal movie library &amp; watchlist built with Kotlin Multiplatform, Jetpack Compose, and SwiftUI.</strong>
  </p>

  <p>
    <img src="https://img.shields.io/badge/Kotlin-2.3.21-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin 2.3.21" />
    <img src="https://img.shields.io/badge/Kotlin%20Multiplatform-Android%20%7C%20iOS%20%7C%20JVM-6B4CFF" alt="Kotlin Multiplatform" />
    <img src="https://img.shields.io/badge/Android-Jetpack%20Compose-3DDC84?logo=android&logoColor=white" alt="Jetpack Compose" />
    <img src="https://img.shields.io/badge/iOS-SwiftUI%2017%2B-007AFF?logo=apple&logoColor=white" alt="SwiftUI iOS 17+" />
    <img src="https://img.shields.io/badge/Database-SQLDelight%202.3.2-003B57?logo=sqlite&logoColor=white" alt="SQLDelight" />
    <img src="https://img.shields.io/badge/Networking-Ktor%203.4.3-087CFA" alt="Ktor" />
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-blue.svg" alt="GPLv3 license" /></a>
  </p>
</div>

---

## Overview

**MovieMate** is an offline-first movie library and watchlist manager for **Android** and **iOS**. Both native clients share a single **Kotlin Multiplatform (`shared`)** core that owns domain models, validation rules, use cases, SQLDelight local persistence, OMDb metadata lookup, portable JSON backups, and multi-device Google Drive synchronization.

Rather than sharing UI widgets across platforms, MovieMate delivers native platform experiences—**Jetpack Compose** on Android and **SwiftUI** on iOS—backed by a unified, unit-tested business and data layer.

---

## Screenshots

<div align="center">
  <table>
    <tr>
      <td align="center"><strong>Library &amp; Watchlist</strong></td>
      <td align="center"><strong>Movie Details</strong></td>
      <td align="center"><strong>Custom Categories</strong></td>
    </tr>
    <tr>
      <td><img src="docs/screenshots/home.png" width="240" alt="MovieMate Android library and watchlist" /></td>
      <td><img src="docs/screenshots/movie-detail.png" width="240" alt="MovieMate Android movie details with the full poster visible" /></td>
      <td><img src="docs/screenshots/categories.png" width="240" alt="MovieMate Android custom categories" /></td>
    </tr>
  </table>
  <sub>Example posters courtesy of <a href="https://www.jpl.nasa.gov/galleries/visions-of-the-future/">NASA/JPL-Caltech</a>.</sub>
</div>

---

## Key Features

- **Library & Watchlist Management**: Browse movies across `All`, `Watched`, and `Watchlist` tabs; search by title or description; filter by category; sort by `Recently updated`, `Title`, `Newest year`, `Best rating`, or `Runtime`; and remove entries via long-press wiggle delete mode with confirmation dialogs.
- **OMDb Metadata Lookup & Match Picker**: Search the OMDb catalog by title (and optional release year) to review matching candidates in a disambiguation dialog, then fetch full plot summaries, runtime, IMDb rating, genre mapping, and poster artwork by IMDb ID.
- **Custom Categories & Vector Icon Catalog**: Create and organize custom categories with bundled genre icons (Material Symbols vector drawables on Android and SF Symbols on iOS). Deleting a category keeps its movies intact and safely clears the category reference.
- **Rich Movie Details & Portable Posters**: Store personal ratings (1–10) alongside IMDb scores, personal notes/comments, manual streaming/watch provider chips, and custom poster images encoded as compressed JPEG Base64 data URIs (including automatic migration of legacy Android `content://` poster URIs).
- **Where to Watch:** Open a movie or series to check regional subscription, rental, purchase, and free availability from JustWatch via TMDB. Change the country on the detail page (default: Germany). Results stay on this device for 24 hours before the next detail visit refreshes them; use **Refresh** to check sooner. Previously checked results remain visible offline, and manually saved providers stay separate.
- **Offline-First SQLite Persistence**: Powered by SQLDelight with versioned schema migrations (`1.sqm`), monotonic mutation timestamps, and deletion tombstones so every action works offline.
- **Multi-Device Google Drive Sync**: Privately synchronizes libraries across Android and iOS devices through Google Drive's hidden `appDataFolder` using per-device snapshots (`moviemate-sync-v1-<deviceId>.json`), canonical Drive `permissionId` account binding, deterministic conflict resolution (`SyncSnapshotMerger`), debounced sync on local changes, and periodic foreground refreshes.
- **Portable JSON Backup & Restore**: Export your full library and categories to JSON and restore via ID-based upsert on any client without requiring a cloud account.

---

## Offline posters

MovieMate saves compact copies of fetched poster artwork on each device. An
existing title's cover is downloaded when it is viewed online. In **Backup &
sync → Offline posters**, choose **Download posters** to save them in bulk before
going offline. Files stay in the app's local storage between restarts, subject
to available storage, and are not included in exports or Google Drive sync.
Library records still keep their original poster source. Your own covers
continue to be included in backup and sync as before.

If you upload your own cover, **Fetch** can update the other metadata without
replacing it. To switch back, tap **Use fetched poster** after fetching and save
the title. Offline poster downloads do not edit the title or its other fields.

## Architecture

MovieMate separates native UI layers from a shared KMP business, storage, and synchronization core:

```mermaid
flowchart TB
    subgraph Clients["Native Platform UIs"]
        AND["Android App (:composeApp)<br/>Jetpack Compose · Material 3 · Route → ViewModel"]
        IOS["iOS App (iosApp)<br/>SwiftUI · MovieMateStore → IosMovieMateApi"]
    end

    subgraph Shared["Shared Kotlin Multiplatform Core (:shared)"]
        UC["Domain Models, Validation & Use Cases"]
        LOC["Local Repositories<br/>(Movies · Categories · JSON Backup)"]
        OMDB_REPO["OMDb Metadata Repository"]
        SYNC_REPO["Google Drive Sync Repository<br/>& SyncSnapshotMerger"]
    end

    subgraph Storage["Persistence & External Services"]
        SQLITE[("SQLDelight SQLite DB<br/>Movies · Categories · Tombstones")]
        OMDB_API["OMDb REST API<br/>(Ktor Client)"]
        GDRIVE["Google Drive appDataFolder<br/>(Ktor Client)"]
    end

    AND --> UC
    IOS --> UC
    UC --> LOC
    UC --> OMDB_REPO
    UC --> SYNC_REPO
    LOC --> SQLITE
    SYNC_REPO --> SQLITE
    OMDB_REPO --> OMDB_API
    SYNC_REPO --> GDRIVE
```

### Module Overview

| Module | Platform / Tech | Responsibility |
| --- | --- | --- |
| `composeApp` | Android (Jetpack Compose) | Native Android UI, Navigation, ViewModels, image compression, and Google Sign-In/Authorization handler |
| `iosApp` | iOS (SwiftUI, iOS 17+) | Native SwiftUI UI, `MovieMateStore`, `GoogleSignIn` integration, embedding `Shared.framework` |
| `shared` | KMP (Android, iOS, JVM) | Domain models, validation, use cases, SQLDelight database, Ktor OMDb & Google Drive clients, `SyncSnapshotMerger` |
| `server` | JVM (Ktor Netty) | Minimal Ktor server scaffold (`Application.kt` + test setup) |

### Android UDF Pattern & Sync Merge Rules

- **Android Presentation (UDF)**: Every major feature follows `Route -> ViewModel -> UseCase`, with stateless Compose screens consuming immutable `StateFlow` UI state and emitting actions while one-shot navigation and picker events flow via `SharedFlow` effects. See [`docs/global-ui-guide.md`](docs/global-ui-guide.md), [`docs/homescreen-ui-guide.md`](docs/homescreen-ui-guide.md), and [`docs/categories-ui-guide.md`](docs/categories-ui-guide.md).
- **Multi-Device Conflict Resolution**: `SyncSnapshotMerger` merges all device snapshots in `appDataFolder` deterministically per entity ID—selecting the highest `updatedAtEpochMillis`, breaking ties by `version`, and falling back to canonical JSON comparison. Deletion tombstones win on equal timestamps, and orphaned movie `categoryId` references are cleared atomically when a category is deleted.

---

## Tech Stack

| Layer | Technology | Version |
| --- | --- | --- |
| Language & Multiplatform | Kotlin / Kotlin Multiplatform | `2.3.21` |
| Android Build | Android Gradle Plugin (Compile/Target SDK 36, Min SDK 24) | `9.0.1` |
| Android UI | Jetpack Compose BOM, Material 3, Navigation Compose | `2026.04.01` / `2.9.8` |
| iOS UI | SwiftUI (iOS 17+), Xcode | `16.2+` |
| Local Database | SQLDelight (Android, Native, SQLite JVM drivers) | `2.3.2` |
| Networking & Serialization | Ktor Client (`OkHttp`, `Darwin`, `Mock`) & Kotlinx Serialization | `3.4.3` / `1.11.0` |
| Concurrency | Kotlinx Coroutines | `1.11.0` |
| Auth & Cloud Sync | Google Play Services Auth (`21.6.0`), `GoogleSignIn-iOS` (`9.0.0`) | Drive `appDataFolder` |
| Server Scaffold | Ktor Server Netty & Logback | `3.4.3` / `1.5.32` |

---

## Project Structure

```text
MovieMate/
├── composeApp/                     # Android Jetpack Compose application
│   └── src/main/kotlin/.../
│       ├── MainActivity.kt         # Startup sequence & opening screen host
│       └── presentation/           # Routes, ViewModels, stateless Screens, theme, previews
├── iosApp/                         # Native SwiftUI iOS client
│   ├── Configuration/              # Config.xcconfig & config.local.xcconfig.example
│   ├── iosApp/                     # SwiftUI views, MovieMateStore, GoogleDriveAuthService
│   └── iosApp.xcodeproj/           # Xcode project invoking Gradle for Shared.framework
├── shared/                         # Kotlin Multiplatform shared module
│   └── src/
│       ├── commonMain/             # Domain, UseCases, SQLDelight schemas, Ktor datasources, Sync
│       ├── androidMain/            # Android SQLite driver & OkHttp AppContainer factory
│       ├── iosMain/                # Native SQLite driver, Darwin factory & Swift bridge API
│       ├── commonTest/             # UseCase, OMDb, Google Drive & SyncSnapshotMerger tests
│       └── jvmTest/                # SQLDelight SQLite sync persistence tests
├── server/                         # Ktor JVM server scaffold
├── docs/                           # Android UI architecture guides
├── gradle/libs.versions.toml       # Centralized Gradle version catalog
├── local.properties.example        # Template for local OMDb key & Android SDK path
└── LICENSE                         # GNU General Public License v3.0
```

---

## Getting Started

### Prerequisites

- **JDK 17+** (Gradle Daemon uses Java 21 toolchain resolution via Foojay)
- **Android Studio** with **Android SDK 36** (`minSdk 24`)
- **Xcode 16.2+** on macOS (only required to build/run `iosApp`)
- A free **OMDb API key** from [omdbapi.com](https://www.omdbapi.com/apikey.aspx)

### 1. Local Configuration

Copy `local.properties.example` to `local.properties` (gitignored) in the repository root and set your OMDb API key and Android SDK path:

```properties
OMDB_API_KEY=your_api_key
sdk.dir=C:/Users/your-user/AppData/Local/Android/Sdk
```

Alternatively, supply `OMDB_API_KEY` via an environment variable during Gradle builds. `shared/build.gradle.kts` generates `Secrets.kt` at build time and fails fast if the key is missing.

### Streaming availability setup (optional)

1. In your [TMDB account API settings](https://www.themoviedb.org/settings/api), obtain an **API Read Access Token** (the v4 bearer token, not the short v3 API key).
2. Add `TMDB_READ_ACCESS_TOKEN=your_token_here` to the ignored root `local.properties`, or supply it as a build environment variable. Rebuild Android or iOS. Never commit or paste the token into an issue.
3. For an Android release, add the same value as a repository Actions secret named `TMDB_READ_ACCESS_TOKEN` before pushing the version tag. The workflow requires it to prevent publishing an Android build with the feature disabled.

Both mobile builds call TMDB directly, so anyone with the distributed app can recover its build-time token. Never share a token used for other apps or publish one whose exposure is unacceptable. Check the [TMDB usage and attribution terms](https://developer.themoviedb.org/docs/faq) for your intended distribution; a future server-side integration can prevent shipping the token.

Where to Watch only makes requests on a title detail page when needed or on manual refresh. For titles from older builds without an IMDb ID, MovieMate tries a unique exact title and year match in OMDb; if it cannot match, open **Edit title** and use the metadata lookup to link it. Internet access is needed for new checks. Provider offers vary by country and are not directly linked to streaming apps.

This product uses the TMDB API but is not endorsed or certified by TMDB. Streaming-availability data is provided by JustWatch via TMDB. The TMDB logo used in Credits is a third-party mark and does not fall under this repository's GPL license.

### 2. Google Drive Sync Setup (Optional)

The app works completely offline without Google Cloud credentials. To enable cross-device sync via Google Drive's private `appDataFolder`:

1. Create or select a project in the [Google Cloud Console](https://console.cloud.google.com/), enable the **Google Drive API**, and configure the OAuth consent screen with the `https://www.googleapis.com/auth/drive.appdata` scope.
2. Create an **Android** OAuth client for package `de.fh.erfurt.moviemate` using the SHA-1 fingerprint of your signing keystore.
3. For iOS, create an **iOS** OAuth client for bundle ID `de.fh.erfurt.moviemate` in the same Google Cloud project, copy [`iosApp/Configuration/config.local.xcconfig.example`](iosApp/Configuration/config.local.xcconfig.example) to `iosApp/Configuration/config.local.xcconfig` (gitignored), and add your `TEAM_ID` and client values. See [`iosApp/README.md`](iosApp/README.md) for full macOS/Xcode instructions.

### 3. Build & Run

**Windows (PowerShell):**

```powershell
.\gradlew.bat :composeApp:assembleDebug
```

**macOS / Linux:**

```shell
./gradlew :composeApp:assembleDebug
```

#### Android APK Releases

MovieMate checks the latest public GitHub Release at startup. When it finds a newer Android version, it opens the APK download on request. Android handles installation and may ask you to allow installs from the browser.

Set these repository secrets in GitHub under **Settings → Secrets and variables → Actions** before publishing:

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Base64-encoded release keystore file |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
| `ANDROID_KEY_ALIAS` | Signing key alias |
| `ANDROID_KEY_PASSWORD` | Signing key password |
| `OMDB_API_KEY` | OMDb API key for distributed builds. The build embeds this key in the APK. |
| `TMDB_READ_ACCESS_TOKEN` | TMDB bearer token for streaming availability. The build embeds it in the APK. |

For v1.3.1 only, the first push to `main` that adds `docs/releases/v1.3.1.md` also triggers the Android release workflow. The workflow builds, tests, and signs the APK before creating and verifying the tag and publishing the release. Set the required Actions secrets before merging this release.

For each release, increase `versionCode` and set `versionName` in [composeApp/build.gradle.kts](composeApp/build.gradle.kts). Push a matching tag from the release commit. The workflow runs the Android unit tests, signs and verifies the APK, and publishes it as `MovieMate-android-<versionCode>.apk`.

```shell
git tag v1.1.1
git push origin v1.1.1
```

Use the same signing certificate as the installed app to update in place. If your current copy is an Android Studio debug build signed with a different certificate, export your MovieMate backup before switching to the first release APK, then restore it after installation. Register the release certificate SHA-1 for Google Drive sign-in as described above.

**iOS (macOS):**

Open `iosApp/iosApp.xcodeproj` in Xcode 16.2+, wait for Swift Package Manager to resolve `GoogleSignIn`, select your team (or configure `config.local.xcconfig`), and run the `iosApp` scheme on iOS 17+.

**Ktor Server Scaffold:**

```shell
./gradlew :server:run
```

---

## Testing

The project includes unit and integration tests covering domain use cases & validation, ViewModel state/effect transitions, Ktor OMDb and Google Drive data sources (via `MockEngine`), SQLDelight sync persistence, and deterministic `SyncSnapshotMerger` conflict/tombstone resolution:

```shell
# Shared KMP tests (commonTest, Android unit tests, JVM SQLDelight tests)
./gradlew :shared:allTests

# Android Presentation ViewModel tests
./gradlew :composeApp:testDebugUnitTest

# Ktor Server scaffold tests
./gradlew :server:test
```

*(On Windows, use `.\gradlew.bat`.)*

---

## License

Copyright (c) 2026 Paul Brinkmann, Mohammad Assaf, and Seyedamirreza Hosseini.

MovieMate is licensed under the GNU General Public License, version 3 (`GPL-3.0-only`). See [LICENSE](LICENSE) for the full terms.
