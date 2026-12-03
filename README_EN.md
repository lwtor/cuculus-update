# cuculus-update

[中文](README.md) · English

App self-update through release hosts such as GitHub Releases: check the latest release, download the APK with resume support, then hand it to the system installer via a FileProvider. The consumer app declares **no permissions, no service and no provider** — the library manifest merges all of it.

The update member of the **Cuculus** toolkit series (named after the cuckoo's brood parasitism). Android first, but the name and API are deliberately not tied to a platform so the series can grow into KMP / Flutter. Derived from [Venera Native](https://github.com/lwtor/venera-native).

> Complete knowledge base (for AI-assisted integration in one pass): [`llms.txt`](llms.txt) · [`AGENTS.md`](AGENTS.md) · [`docs/`](docs/README.md). Start with [`docs/09-llm-playbook.md`](docs/09-llm-playbook.md) for a decision tree, copy-ready code and an acceptance checklist.

## Requirements

| Item | Version |
|---|---|
| JDK | 17 |
| Gradle | 9.5.0 (wrapper included) |
| AGP | 9.3.1 (Kotlin support is built in — no Kotlin plugin to apply) |
| compileSdk / minSdk | 37 / 26 |

## Install

**Option 1: Maven Central (recommended, one dependency)**

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("io.github.lwtor:cuculus-update:1.1.1")
    // Dispatchers.Main lives in coroutines-android and is not pulled in by the POM
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
```

> okhttp 5.5.0 and coroutines-core 1.11.0 come from the POM; `core-ktx` and `work-runtime-ktx` are runtime dependencies.

**Option 2: local AAR (offline development)**

```bash
sh gradlew :updater:assembleRelease
# output: updater/build/outputs/aar/updater-release.aar → copy into app/libs/
```

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(files("libs/updater-release.aar"))

    // An AAR carries no transitive dependencies; declare them yourself
    // (versions: docs/11-testing-and-build.md)
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
}
```

**Option 3: mavenLocal (coordinate dependency for local debugging)**

```bash
sh gradlew :updater:publishToMavenLocal
# output: ~/.m2/repository/io/github/lwtor/cuculus-update/1.1.1/
```

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenLocal()   // must precede google()/mavenCentral()
        google()
        mavenCentral()
    }
}

// app/build.gradle.kts
dependencies {
    implementation("io.github.lwtor:cuculus-update:1.1.1")
    // Dispatchers.Main lives in coroutines-android and is not pulled in by the POM
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
```

Create the `Updater` **once per process** in `Application.onCreate()` (never in an Activity property initializer — the Activity has no attached Context yet):

```kotlin
class MyApplication : Application() {
    lateinit var updater: Updater
        private set

    override fun onCreate() {
        super.onCreate()
        updater = Updater.create(
            applicationContext,
            UpdaterConfig(
                owner = "your-org",
                repository = "your-app",
                fileProviderAuthority = "$packageName.updater",
            ),
        )
    }
}
```

Register it with `<application android:name=".MyApplication" ...>`.

## Usage

```kotlin
// Check
when (val check = updater.check(BuildConfig.VERSION_CODE.toLong())) {
    is UpdateCheck.Available -> showUpdate(check.versionCode, check.asset)
    is UpdateCheck.UpToDate -> showUpToDate()
    UpdateCheck.NoInstallableAsset -> showNoApk()
}

// Foreground download (WorkManager + progress notification, survives leaving the screen)
val apk = updater.downloadInForeground(asset)
updater.observeForegroundProgress().collect { fraction -> /* 0f..1f or null */ }
updater.cancelForegroundDownload()

// Or inline download (caller's coroutine, byte-level progress)
val apk = updater.download(asset) { progress -> render(progress.fraction) }

// Install (returns Launched | Failure; the user confirms in the system dialog)
val result = updater.install(apk)

// Startup check + silent prefetch (call on an IO dispatcher; never throws)
lifecycleScope.launch(Dispatchers.IO) { updater.checkAndPrefetch(BuildConfig.VERSION_CODE.toLong()) }
updater.status.collect { status -> /* Idle | UpdateAvailable | Downloaded */ }
```

`cachedApk(versionCode)` reuses a previously downloaded APK, but only when the recorded file still exists and is a valid APK.

## Configuration

| Field | Default | Meaning |
|---|---|---|
| `owner` / `repository` | — | GitHub owner / repository carrying **your own app's APK** |
| `fileProviderAuthority` | — | must equal `${applicationId}.updater` unless you override the manifest |
| `scope` | `self_update` | namespaces cache dir, SharedPreferences, notification channel and work name |
| `versionResolver` | `AssetNameSuffix()` | maps a release to the Android versionCode |
| `strings` | Chinese | notification channel name/description, title and `String.format` progress pattern |
| `sourceMode` | `CURRENT_REPO` | `ARTIFACT_REPO` reads a shared public artifact repository (tag prefix per app) |
| `artifactRepo` | `null` | artifact repo coordinates; defaults to `lwtor/cuculus-artifacts` |
| `artifactNamespace` | `null` | tag prefix inside a shared repo; defaults to `repository` |
| `apiBaseUrl` | `https://api.github.com` | override for GitHub Enterprise |

Version resolution: `AssetNameSuffix()` reads the trailing number of the asset name (`app-v1.9.3-1009003.apk` → `1009003`); `TagScheme()` folds `v1.9.3` into `1_009_003`; `Or(a, b)` tries each in order. Only a versionCode **strictly greater** than the installed one counts as an update. Asset naming contract: [`docs/05-release-contract.md`](docs/05-release-contract.md).

Downloads land in `cacheDir/updater/<scope>/` (`.apk.part` is the resume point); the record lives in SharedPreferences `<scope>.updater`. The library manifest merges `INTERNET`, `ACCESS_NETWORK_STATE`, `REQUEST_INSTALL_PACKAGES`, `FOREGROUND_SERVICE(_DATA_SYNC)`, `POST_NOTIFICATIONS`, the WorkManager foreground service and a FileProvider. On API 33+ `POST_NOTIFICATIONS` still needs a runtime grant — without it the download runs but its notification is hidden.

## Scope and limits

- No silent install: the system installer is launched and the user confirms each install; **no install result is reported back**.
- No signature check (the system installer handles it), no delta updates, no bundled UI.
- Only `/releases/latest` is read: **drafts and prereleases are excluded**; a prerelease-only repository returns 404.
- With multiple ABI assets, one is chosen by contentType and size — not by device ABI.
- Failed downloads are not retried automatically; a retry resumes from the `.part` file.

## Sample and build

`:sample` is a classic-Views demo app whose manifest deliberately declares no permissions or provider (if it builds and runs, the library merge works). It also switches between both update sources at runtime. See [`docs/`](docs/README.md) for details.

```bash
sh gradlew :updater:testDebugUnitTest --console=plain   # unit tests
sh gradlew :updater:assembleRelease --console=plain
sh gradlew :sample:assembleDebug --console=plain
sh gradlew :updater:publishToMavenLocal --console=plain # io.github.lwtor:cuculus-update:<updaterSdkVersion>
```

## License

Apache-2.0. See `LICENSE` and `NOTICE`.
