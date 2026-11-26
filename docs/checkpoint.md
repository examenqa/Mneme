# Mneme MNE-4 checkpoint

Recorded 26 November 2026 for [MNE-4](https://linear.app/examen-qa/issue/MNE-4/bootstrap-the-android-app-and-produce-an-early-installable-build). Repository `C:\MyApps\Mneme`, branch `mne-4-android-shell`, local only. The branch started at foundation commit `b09aa595888885859063160cc10065fa18ab495b`.

## Android shell

The app opens on Capture. Library, Recall and Settings are reachable through four labeled tabs. Each tab has a heading and explains what is available in this build. Settings shows the installed version. Android Back returns from a secondary tab to Capture. At Capture, Android handles Back. Material tab selection and heading semantics support basic accessibility. Persistence, capture, speech, scheduling and live AI are deferred to their respective tickets.

## Private APK

| Field | Value |
| --- | --- |
| File on this host | `C:\MyApps\Mneme\artifacts\mne-4\mneme-0.1.0-debug.apk` |
| Application ID and version | `com.mneme.android`, `0.1.0` (code `1`) |
| Android | Minimum API 31, compile and target API 36 |
| APK source commit | `bf5a9b8edf0527478965d72f5781bf4f8cfe78df` |
| APK SHA-256 | `605168975ebf5f8801a15fe21242d9f8db8b5c88c5d7db3385ed18be8a3d7c6c` |
| Debug signing certificate SHA-256 | `daf45c3441ad7d5bd78a3996306ef17f76d9fc3480aad6b277694177556b737d` |

The private copy came from the clean checkout. Preserve the ignored `.android\debug.keystore` and use the same `ANDROID_USER_HOME` for upgrades. The original APK handoff is commit `1abf813af0332cce58bbb142f22519a98790a7f1`.

## Verification

| Check | Result |
| --- | --- |
| Compatibility and dependency resolution | Microsoft OpenJDK 17.0.21.1, Gradle 9.1.0, AGP 9.0.1, built-in Kotlin and Compose compiler 2.2.10, Compose BOM 2026.01.01, Activity Compose 1.12.4. The pinned baseline worked. The wrapper verified the official distribution checksum. [AGP compatibility](https://developer.android.com/build/releases/agp-9-0-0-release-notes) · [Gradle checksums](https://gradle.org/release-checksums/#v9.1.0) |
| Working-tree build | `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain` passed. |
| Clean source build | Cloned the committed source into a fresh local checkout, verified the SHA and clean tree, then started with an empty `GRADLE_USER_HOME`. `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --no-daemon --console=plain` downloaded the wrapper and build dependencies and passed with 53 tasks executed. [Setup commands](../README.md) |
| Unit tests | 3 passed, 0 failures, 0 errors and 0 skipped. They cover the initial Capture route, system Back delegation from Capture, and return to Capture from each secondary tab. Compose interactions, screen restoration and accessibility behavior remain device checks. |
| Lint | Clean build had 0 errors and 4 dependency-update notices. The SDK parser logged a nonblocking XML schema version warning. |
| Artifact inspection | `aapt2 dump badging` confirmed package, version, SDK values and launchable activity. `apksigner verify` passed with one v2 signer. `zipalign -c -P 16 4` passed. Both builds used the same certificate and all 131 uncompressed APK entries matched. The APK containers had different hashes. The SHA-256 above is for the delivered clean build. |
| Device coverage | `adb devices -l` exited 0 with only the header. No emulator binary or AVD was present. Installation, launch, tab navigation, Android Back and TalkBack on a device are untested. |

MNE-4's clean build and artifact criteria are met. The ticket permits documenting coverage when a target is unavailable. For the later phone smoke test, connect and authorize an Android 12+ device and use the [private phone instructions](../README.md).

## Workflow documentation handoff

The [repository agent instructions](../AGENTS.md#mneme-specific-instructions) and README workflow were added on `codex/mne-5-agent-instructions`, based on the Android shell handoff above. Resolve the documentation commit with `git log -1 --format=%H codex/mne-5-agent-instructions -- AGENTS.md`. The previous APK and device coverage above remain the applicable Android evidence. The repository has no Git remote or configured cloud/CI runner.

## Next ticket

[MNE-5](https://linear.app/examen-qa/issue/MNE-5/persist-concepts-questions-sources-and-review-history-safely) is the next dependency-ready implementation ticket. Follow the [canonical Linear workflow](../AGENTS.md#linear-delivery-and-completion).

```text
Work on MNE-5 only in Examen QA's Mneme team. Open C:\MyApps\Mneme and inspect the live branch, working tree and MNE-5 dependencies. Read AGENTS.md, this checkpoint, README.md, the pilot brief, the architecture and the Linear delivery guide. Start the implementation branch from the verified documentation handoff and preserve existing work.

Implement Room persistence for concepts, original captures and unfinished drafts, optional sources, concept revisions, individually scheduled questions, review history and settings. Use transactions and explicit schema versions. Preserve history for wording edits and make the scheduling choice explicit when a question changes what it tests. Verify restart recovery, interrupted or failed writes, duplicate prevention and migration with focused tests. Record media retention and actual device coverage.

Run the documented app checks, commit and refresh the checkpoint. Follow AGENTS.md for posting and verifying the Linear completion comment before marking MNE-5 Done. Stop before MNE-6.
```
