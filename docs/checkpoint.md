# Mneme MNE-5 checkpoint

Recorded 26 November 2026 for [MNE-5](https://linear.app/examen-qa/issue/MNE-5/persist-concepts-questions-sources-and-review-history-safely).
Repository `C:\MyApps\Mneme`, branch `codex/mne-5-room-persistence`, based on the
agent instructions handoff `5a9dfedeeb9ed45bd0eb5b1e8507cca815fe9afe`. The repository
has no Git remote or configured cloud/CI runner. The [previous MNE-4 handoff](https://linear.app/examen-qa/issue/MNE-4/bootstrap-the-android-app-and-produce-an-early-installable-build)
is in commit `1abf813af0332cce58bbb142f22519a98790a7f1`.

## Delivered persistence

- `MnemeApplication` supplies a process-scoped repository backed by the private
  `mneme.db` Room database. [Schema v1](../app/schemas/com.mneme.android.data.MnemeDatabase/1.json)
  is checked in. The first schema opens directly and unknown versions fail without
  destructive fallback. MNE-4 had no learning database to migrate.
- Recover drafts, original typed input or the first final transcript, editable
  proposal content and questions, and optional sources. Approved revisions retain
  their original captures and source links. Discard removes unreferenced records.
  Room stores text and source metadata only. See [speech and retention](architecture.md#speech-and-retention).
- Approval consumes the draft in the same transaction that writes the concept,
  revision, sources, questions and initial schedules. Draft and concept versions
  reject stale approvals. Wording edits append question revisions and keep the
  question ID, due state and history. A replacement learning target gets a new
  question, a caller-supplied initial due state and an explicit retirement choice.
- Review writes record the rating, hint use, revision, policy version and resulting
  due state together with the optional session cursor advance. An exact retry
  reuses the saved event. A conflicting event ID or stale revision, schedule or
  session state cannot change history. Session queues, cursor and settings survive
  reopen. Due dates are local epoch days and retry deadlines are epoch milliseconds.

The Android shell still provides its original navigation. Library and capture
features, scheduling policy, recall screens, portable backup and live AI follow
their own tickets.

## Verification

| Check | Result |
| --- | --- |
| Foundation | `pwsh -NoProfile -File .\scripts\check-foundation.ps1` and Git whitespace checks passed. |
| Android | `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain` passed using the documented JDK 17 and SDK 36 setup. Lint reported 0 errors and 6 dependency-update warnings. The SDK parser reported a nonblocking XML-version warning. |
| Tests | 12 passed, with 0 failures, errors or skips. The 9 persistence tests ran on the Windows host using Robolectric API 34 and native SQLite with temporary on-disk Room databases. The other 3 were shell unit tests. |
| Persistence evidence | Close/reopen of records, drafts, settings and session progress. SQLite-triggered rollback of failed approval and review writes. Exact review retries, stale writes, revision and review history, and retention of approved sources. |
| Schema coverage | Room validated the actual v1 table layout on reopen. A simulated unsupported database version was rejected with the saved draft intact. There is no supported migration path to exercise in this first schema. |
| APK inspection | `aapt2 dump badging` confirmed the package, version, SDK levels and launch activity. `apksigner verify` and `zipalign -c -P 16 4` passed. The signing certificate matches the MNE-4 APK. |
| Device coverage | `adb devices -l` had no connected target and the configured SDK has no emulator executable. Installation, launch, in-place upgrade and Android backup behavior on a device remain untested. |

## Private Android build

| Field | Value |
| --- | --- |
| File on this host | `C:\MyApps\Mneme\artifacts\mne-5\mneme-0.2.0-debug.apk` |
| Application ID and version | `com.mneme.android`, `0.2.0` (code `2`) |
| Android | Minimum API 31, compile and target API 36 |
| APK source commit | `5317134a3654374735dfb71bf45ea9de6e7feb6e` |
| APK SHA-256 | `ced1400ed3d6dbd4f140ab3a63665bf5109bb2773ab89faf420d8bb87d983639` |
| Debug signing certificate SHA-256 | `daf45c3441ad7d5bd78a3996306ef17f76d9fc3480aad6b277694177556b737d` |

Use the [private phone check](../README.md#private-phone-check) with this exact APK.
Keep the existing private development signing identity for upgrades. The checkpoint
commit documents the build and follows its source commit.

## Next ticket

[MNE-6](https://linear.app/examen-qa/issue/MNE-6/build-the-personal-library-with-search-tags-archive-and-backup)
is the next task after verifying MNE-5 is Done. Follow the
[canonical Linear workflow](../AGENTS.md#linear-delivery-and-completion).

```text
Work on MNE-6 only in Examen QA’s Mneme team. Open C:\MyApps\Mneme and inspect the live Git state and MNE-6 dependencies. Read AGENTS.md, README.md, this checkpoint, the pilot brief, the architecture and the Linear delivery guide. Start from the verified MNE-5 handoff on codex/mne-5-room-persistence and preserve existing work.

Build the local library, search, tags, note editing, archive/restore and reference-only control using the Room repository. Preserve sources, revisions and review history. Keep archived or reference-only questions out of recall eligibility. Implement the scoped versioned portable backup and recovery flow with the Android document picker. Validate the file before replacement, preserve the prior library on failure, and test a representative round trip and rejection of malformed or duplicate records. If the schema changes, commit the next Room export and verify an explicit upgrade from v1.

Run the documented checks, record actual device coverage, commit and refresh the checkpoint. Append and read back the Linear completion comment before marking MNE-6 Done. Stop before starting another ticket.
```
