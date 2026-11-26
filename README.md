# Mneme

Mneme is a private Android pilot for saving what you learn and practising recall. Capture supports typed drafts and on-device speech where Android provides a local recognizer and language model. Edit the transcript, note and questions before approving them offline. The optional proposal service is disabled in the private development APK. The Library tab opens saved notes and their history. Settings shows the installed version and provides backup and restore. Recall opens its shell tab.

- [Pilot brief](docs/pilot-brief.md)
- [Architecture and operating limits](docs/architecture.md)
- [Current checkpoint and continuation prompt](docs/checkpoint.md)
- [Linear project](https://linear.app/examen-qa/project/mneme-android-pilot-and-roadmap-1fa72130151f) · [Delivery guide](https://linear.app/examen-qa/document/mneme-delivery-guide-and-phase-index-5c764749ea4e)

## Foundation check

Run from the repository root in PowerShell 7 with Git on PATH.

```powershell
pwsh -NoProfile -File .\scripts\check-foundation.ps1
git status --short --branch
```

The script checks the README, decision documents and checkpoint, resolves their relative Markdown file links and checks staged and unstaged Git diffs for whitespace errors.

## Android development build

The app ID is `com.mneme.android`. The current development build is version `0.6.0` (version code `6`), with Android 12 / API 31 as the minimum. It compiles and targets API 36. The checked-in wrapper uses Gradle 9.1.0 and verifies the distribution SHA-256. AGP 9.0.1 uses built-in Kotlin 2.2.10 and the matching Compose and serialization plugins. Compose BOM 2026.01.01 resolves Compose UI 1.10.2 and Material 3 1.4.0. Activity Compose is pinned to 1.12.4. Use [OpenJDK 17](https://learn.microsoft.com/en-us/java/openjdk/download), Android SDK Platform 36, Build Tools 36.0.0 and [Platform Tools](https://developer.android.com/tools/releases/platform-tools). [AGP compatibility](https://developer.android.com/build/releases/agp-9-0-0-release-notes) · [Gradle checksums](https://gradle.org/release-checksums/#v9.1.0)

Room 2.8.5 with KSP 2.3.6 exports database schemas [v1](app/schemas/com.mneme.android.data.MnemeDatabase/1.json) and [v2](app/schemas/com.mneme.android.data.MnemeDatabase/2.json). The persistence and replacement tests use on-disk native SQLite with Robolectric 4.16.1 and Android API 34 on the host. The first test run downloads the Robolectric Android runtime from Maven Central.

Configure the current PowerShell session from the checkout you want to build. The absolute paths to the main workspace's toolchain and signing directory also work from a clean checkout.

```powershell
$mnemeWorkspace = 'C:\MyApps\Mneme'
$env:JAVA_HOME = Join-Path $mnemeWorkspace '.toolchain\jdk-17.0.21.1+2'
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$env:ANDROID_USER_HOME = Join-Path $mnemeWorkspace '.android'
$env:GRADLE_USER_HOME = Join-Path $mnemeWorkspace '.gradle-user-home'
New-Item -ItemType Directory -Force -Path $env:ANDROID_USER_HOME, $env:GRADLE_USER_HOME | Out-Null
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
& (Join-Path $env:JAVA_HOME 'bin\java.exe') -version
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

On another machine, set `JAVA_HOME` and `ANDROID_HOME` to its installed tools and use writable local Gradle and Android user directories. To verify a cold build from a clean checkout, use a fresh empty directory for `GRADLE_USER_HOME`. It needs access to Gradle distributions, Google Maven, Maven Central and the Gradle Plugin Portal. Keep `ANDROID_USER_HOME` pointing to the same private directory when building updates. Gradle's debug keystore there signs the APK. Retain it privately along with the original app ID for upgrades.

The output is `app\build\outputs\apk\debug\app-debug.apk`. Verify the version, package, signing certificate and checksum before transfer.

```powershell
$apk = (Resolve-Path '.\app\build\outputs\apk\debug\app-debug.apk').Path
$buildTools = Join-Path $env:ANDROID_HOME 'build-tools\36.0.0'
& (Join-Path $buildTools 'aapt2.exe') dump badging $apk
& (Join-Path $buildTools 'apksigner.bat') verify --verbose --print-certs $apk
Get-FileHash -Algorithm SHA256 -LiteralPath $apk
```

## Private phone check

Connect one authorized Android 12+ device with USB debugging or use a configured emulator. The commands below use the private MNE-9 APK from the [checkpoint](docs/checkpoint.md). With multiple targets, use `-s <serial>` on the install and launch commands. ADB must list the target as `device`.

```powershell
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
$apk = 'C:\MyApps\Mneme\artifacts\mne-9\mneme-0.6.0-debug.apk'
Get-FileHash -Algorithm SHA256 -LiteralPath $apk
& $adb devices -l
& $adb install -r $apk
& $adb shell am start -W -n 'com.mneme.android/.MainActivity'
```

Check that Capture opens first, then select Library, Recall, Settings and Capture. Confirm each heading and selected tab, and check the version in Settings. Android Back returns to Capture from a secondary tab. In Capture, Back returns from the preview to the draft and from the draft to the list. The draft list follows Android's normal Back behavior. Record the device model, Android version, APK SHA-256 and outcomes.

For the local proposal flow and device coverage, see the [current checkpoint](docs/checkpoint.md).

## Proposal service checks

Run the service checks from the repository root with Node 22.12+ and npm. The tests use local fixtures and a Workers simulator.

```powershell
npm --prefix service ci
npm --prefix service run check
npm --prefix service test
```

The checked-in service and default Android build have live proposals disabled. See [live enablement](docs/checkpoint.md#live-enablement) for the account, consent, spending and credential requirements.

A fresh installation shows an empty Library tab. To check backup and restore on a disposable test installation, open **Settings → Backup and restore**. Use the Android picker to export or select a private Mneme JSON file. The file contains readable personal learning data. Check the preview before replacing the test library, and remove the private recovery copy after checking the restored data.

## Resume a ticket

Start with the [Mneme agent instructions](AGENTS.md#mneme-specific-instructions) and the [current checkpoint](docs/checkpoint.md). Follow the [Linear delivery and completion rules](AGENTS.md#linear-delivery-and-completion) for selecting the next ticket and recording evidence. Read back the saved completion comment before moving an eligible ticket to Done.

The checkpoint records repository and runner availability. Follow the [external services rules](AGENTS.md#external-services) for hosting and remote execution approval.
