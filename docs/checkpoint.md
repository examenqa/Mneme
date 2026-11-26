# Mneme MNE-7 checkpoint

Recorded 26 November 2026 for [MNE-7](https://linear.app/examen-qa/issue/MNE-7/capture-typed-learning-and-approve-editable-drafts).
Repository `C:\MyApps\Mneme`, branch `codex/mne-7-manual-capture`, based on the
MNE-6 handoff `a6078af1252bf931ca8b575cec06f5bf6381da4e`. The repository has
no Git remote or configured cloud/CI runner.

## Delivered behavior

- Capture creates and resumes typed drafts offline. It stores optional source
  titles, links and locators as supplied. Draft saving starts with the first
  nonblank explanation. The first successful preview freezes the complete
  explanation present at that point, separately from the editable note and
  questions. Older drafts retain their previously recorded originals.
- Back, preview cancellation and leaving Capture save pending changes before
  navigation. Save and conflict feedback preserves recoverable input and offers
  retry or a deliberate reload. Discard requires confirmation. Room retains the
  latest successful save across restart.
- Approve and save creates the note, revision, source links and questions in one
  transaction. Questions start on the local approval day. Stable IDs recognize an
  interrupted approval that already committed. Stale saves cannot recreate an
  approved draft. The approval receipt appears after commit and refreshes the
  Library from persisted state.
- Backups use portable format v1 and [Room schema v2](../app/schemas/com.mneme.android.data.MnemeDatabase/2.json).
  The capture flow does not require a format change or a database migration.
  Speech and AI follow their own tickets.

## Verification

| Check | Result |
| --- | --- |
| Foundation | `pwsh -NoProfile -File .\scripts\check-foundation.ps1`, local links and Git whitespace checks passed. |
| Android build | `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain` passed using JDK 17 and SDK 36. Lint reported 0 errors and 10 dependency-update warnings. |
| Host tests | 41 passed, with 0 failures, errors or skips. This includes 6 native SQLite persistence tests and 7 Capture ViewModel tests on the Robolectric API 34 host. |
| Capture evidence | The on-disk tests reopen drafts, verify original input, sources and edited questions, exercise rollback and idempotent approval, reject late writes, and reopen a restored portable backup. The ViewModel tests cover state recreation, Back, tab navigation during saves, invalid input, retry, stale writes and repeated taps with controlled store responses. |
| Android targets | ADB found no connected device and the configured SDK has no emulator executable. Android install, upgrade, lifecycle, keyboard interaction and the manual checklist are untested. |

## Private Android build

| Field | Value |
| --- | --- |
| File on this host | `C:\MyApps\Mneme\artifacts\mne-7\mneme-0.4.0-debug.apk` |
| Application ID and version | `com.mneme.android`, `0.4.0` (code `4`) |
| Android | Minimum API 31, compile and target API 36 |
| APK source commit | `4ece6bb869025a5865b0f129dad3f76238719b2f` |
| APK SHA-256 | `373650ed0d4ed615e7b759d28a9fd7b30ed8a999eaa844ed2e02319ad7c76933` |
| Debug signing certificate SHA-256 | `daf45c3441ad7d5bd78a3996306ef17f76d9fc3480aad6b277694177556b737d` |

`aapt2 dump badging`, `apksigner verify` and `zipalign -c -P 16 4` passed.
The signer matches the MNE-6 APK. Use the [private install steps](../README.md#private-phone-check).

## MNE-7 phone checklist

Record the device model, Android version, APK hash and result for each check.

| Check | Expected result | Result |
| --- | --- | --- |
| Capture offline | In airplane mode, start a draft, type an explanation and add optional source details. Wait for **Draft saved**. | Untested |
| Resume | Press Back to the draft list, close and reopen Mneme, then resume. Confirm the text and source fields match. | Untested |
| Preview and edit | Finish the explanation, preview, then edit the title, note and a question with its answer. Check the separate original explanation. | Untested |
| Cancel and resume | Press Back from the preview, reopen it and confirm the edits are still present. Verify the note does not yet appear in Library. | Untested |
| Approve and find | Tap **Approve and save to Library** twice quickly. Find one note in Library with the original, source, edited text and question. | Untested |
| Restart | Close and reopen Mneme. Confirm the approved note remains readable and the draft is absent. | Untested |

## Next ticket

[MNE-8](https://linear.app/examen-qa/issue/MNE-8/add-spoken-capture-with-editable-transcription-and-fallback)
is the next implementation task after confirming MNE-7 is Done. Follow the
[canonical Linear workflow](../AGENTS.md#linear-delivery-and-completion).

```text
Work on MNE-8 only in Examen QA’s Mneme team. Open C:\MyApps\Mneme, verify Git state and MNE-8 dependencies, and branch from the verified handoff on codex/mne-7-manual-capture. Read AGENTS.md, README.md, this checkpoint, the pilot brief, the architecture and the Linear delivery guide.

Add bounded on-device speech capture to the existing draft flow. Request microphone permission on start. Support start, stop, cancel and inspection or editing of the transcript. Enforce the 60-second limit, preserve recoverable partial text and the first final transcript, and offer typed input on denial, interruption, unsupported speech or failure. Verify speech availability and retention behavior. Keep live AI and external transcription beyond the approved architecture out of scope.

Run the documented checks, record host and device evidence, commit and refresh the checkpoint. Append and read back the Linear completion comment before marking the ticket Done. Stop before implementing MNE-9.
```
