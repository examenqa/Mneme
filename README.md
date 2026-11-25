# Mneme

Mneme is a private Android pilot for saving what you learn and practising recall. This repository contains the P0 decisions and setup. The Android app shell starts in MNE-4.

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

The script checks for the decision documents and checkpoint, resolves their relative Markdown file links and checks staged and unstaged Git diffs for whitespace errors.

## Android build setup for MNE-4

Use a local Windows Codex session at `C:\MyApps\Mneme`. The architecture pins the Gradle baseline and SDK. Use [OpenJDK 17](https://learn.microsoft.com/en-us/java/openjdk/download) and the [Android command-line tools](https://developer.android.com/tools/sdkmanager). Configure the current PowerShell session to point to the local JDK and the installed Android SDK.

```powershell
$env:JAVA_HOME = (Resolve-Path '.\.toolchain\jdk-17.0.21.1+2').Path
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
& (Join-Path $env:JAVA_HOME 'bin\java.exe') -version
& (Join-Path $env:ANDROID_HOME 'cmdline-tools\latest\bin\sdkmanager.bat') --version
& $adb devices -l
```

The JDK path above is the portable copy prepared on this host. On another machine, point `JAVA_HOME` at its installed JDK 17. Use platform 36, Build Tools 36.0.0 and Platform Tools. The Gradle wrapper and the Android app module are MNE-4 deliverables. A clean build needs read access to Gradle distributions, Google Maven, Maven Central and the Gradle Plugin Portal, plus a writable Gradle cache. If the profile cache is read-only, set `$env:GRADLE_USER_HOME` to a writable local cache, such as `$PWD\.gradle-user-home`. Keep local paths and signing material out of Git.

After MNE-4 adds the wrapper and the `app` module, run the unit tests, lint and debug build from the repository root. Use USB debugging on an authorized Android 12+ phone or an Android emulator that has an installed system image and AVD. For a single connected target, the install and evidence commands are below. With multiple targets, select one explicitly with `adb -s <serial>`.

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
& $adb devices -l
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
Get-FileHash -Algorithm SHA256 .\app\build\outputs\apk\debug\app-debug.apk
```

Open the installed app and exercise Capture, Library, Recall and Settings. Record outcomes, tested device or emulator, OS, APK version, SHA-256 and source commit. Use the same app ID and signing key for a data-preserving upgrade. Delivery uses a private APK. Later tickets cover app data, AI and the full phone acceptance checks.

## Resume a ticket

Work in the Examen QA workspace, Mneme team and MNE issue queue. Read the delivery guide and the next ticket's dependencies. Start a task branch from the checkpoint, preserve existing changes, and use the repo's normal checks. Prefer Codebase Memory MCP for code discovery once the repository has code. For each completed ticket, record the commit, checks and results, unresolved blockers and next dependency-ready ticket. Link this evidence from Linear when marking the ticket Done.

This repo is local to this computer. The checkpoint records runner availability and the approval needed for an external destination.
