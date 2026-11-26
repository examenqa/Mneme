# Mneme MNE-6 checkpoint

Recorded 26 November 2026 for [MNE-6](https://linear.app/examen-qa/issue/MNE-6/build-the-personal-library-with-search-tags-archive-and-backup).
Repository `C:\MyApps\Mneme`, branch `codex/mne-6-library-and-backup`, based on
the MNE-5 handoff `7b7c8f62def7de2f8c8cf60821d88a3ce74a887f`. The repository
has no Git remote or configured cloud/CI runner.

## Delivered behavior

- Library searches titles, note text and simple tags. Notes show the original
  input, sources and revision history. Saved wording edits append revisions and
  retain question IDs, schedules and reviews. Archive and reference-only settings
  preserve history and exclude questions from review eligibility and new sessions.
  The library starts empty on a fresh installation.
- Settings uses the Android document picker to export readable JSON and preview
  an import. Format v1 covers captures, drafts, sources, revisions, questions,
  schedules, reviews, sessions, tags and the portable session-size setting. Local-only
  settings stay on the installation. The 25 MiB and 50,000-record limits apply
  before a file is accepted. IDs, references and field values are validated.
- Restore requires explicit confirmation. It checks the live data against the
  preview, syncs a private pre-restore copy, and replaces records in one Room
  transaction. Re-importing equivalent records does not duplicate them. Failed
  replacement rolls back. Recovery copies can be previewed and removed after
  checking the library. Copies expire after seven days, with scheduled cleanup
  subject to Android execution timing. See the [architecture decision](architecture.md#local-data-and-recovery).
- Room schema v2 adds library state and tags. The explicit v1-to-v2 migration
  preserves saved records and defaults existing notes to active study. Both
  [v1](../app/schemas/com.mneme.android.data.MnemeDatabase/1.json) and
  [v2](../app/schemas/com.mneme.android.data.MnemeDatabase/2.json) are checked in.

## Verification

| Check | Result |
| --- | --- |
| Foundation | `pwsh -NoProfile -File .\scripts\check-foundation.ps1`, local document links and Git whitespace checks passed. |
| Android | `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain` passed on JDK 17 and SDK 36. The Gradle JVM memory was raised after KSP ran out of metaspace with the default. Lint reported 0 errors and 10 dependency-update warnings. |
| Host tests | 28 passed, with 0 failures, errors or skips. This includes 6 restore/recovery, 7 format-validation, 3 library/migration, 9 persistence and 3 shell tests. Robolectric API 34 ran the Android-host tests, with native on-disk SQLite for the database suites. |
| Data protection | The v1 upgrade test creates and populates the database from the checked-in schema. Backup tests reopen restored and rolled-back databases and check matching records, malformed files, unsupported versions, duplicate IDs, broken references, stale previews, and expired recovery. |
| APK checks | `aapt2 dump badging`, `apksigner verify`, and `zipalign -c -P 16 4` passed. The debug certificate matches MNE-5. |
| Android targets | No emulator executable in the configured SDK and no ADB device connected. Install, upgrade, Library UI, system document picker and background expiration on Android remain untested. |

## Private Android build

| Field | Value |
| --- | --- |
| File on this host | `C:\MyApps\Mneme\artifacts\mne-6\mneme-0.3.0-debug.apk` |
| Application ID and version | `com.mneme.android`, `0.3.0` (code `3`) |
| Android | Minimum API 31, compile and target API 36 |
| APK source commit | `553647a3d77f94131bc53d279c023296a68900f3` |
| APK SHA-256 | `decaf0caee1ceb9076caebcf52639d71f20e6fdb08e5a98222da0f9024624523` |
| Debug signing certificate SHA-256 | `daf45c3441ad7d5bd78a3996306ef17f76d9fc3480aad6b277694177556b737d` |

Use the [private phone check](../README.md#private-phone-check) with this exact APK.
The checkpoint commit records this build and follows its source commit.

## Next ticket

[MNE-7](https://linear.app/examen-qa/issue/MNE-7/capture-typed-learning-and-approve-editable-drafts)
is the next implementation task. Follow the [canonical Linear workflow](../AGENTS.md#linear-delivery-and-completion).

```text
Work on MNE-7 only in Examen QA’s Mneme team. Open C:\MyApps\Mneme, verify Git status and the issue dependencies, then branch from the verified handoff on codex/mne-6-library-and-backup. Read AGENTS.md, README.md, this checkpoint, the pilot brief, the architecture and the Linear delivery guide.

Build manual typed capture with optional source details, a resumable editable draft and a note/question preview. Require explicit approval before saving the note or making questions eligible for review. Use the Room repository so the original input stays accessible and edited drafts survive cancellation, Back, double taps and interrupted saves. Keep the portable backup text and record bounds in mind when validating inputs. Keep spoken capture and AI in their own tickets.

Run the documented checks, record device coverage, commit and refresh the checkpoint. Append and read back the Linear completion comment before moving an eligible ticket to Done. Stop before implementing MNE-8.
```
