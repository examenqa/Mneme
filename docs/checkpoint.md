# Mneme MNE-8 checkpoint

Recorded 26 November 2026 for [MNE-8](https://linear.app/examen-qa/issue/MNE-8/add-spoken-capture-with-editable-transcription-and-fallback).
Repository `C:\MyApps\Mneme`, branch `codex/mne-8-on-device-speech`, based on the
MNE-7 handoff `b982154012880d9460d4f651943c65ae18977179`. The repository has no
Git remote or configured cloud/CI runner.

## Delivered behavior

- **New spoken draft** starts a separate draft. The learner initiates the
  microphone permission request and can still type after denying it or when
  recognition or the language model is unavailable. Mneme uses the device locale
  and Android's dedicated on-device recognizer. It creates no audio files and
  uploads no audio. [Speech architecture](architecture.md#speech-and-retention)
- Listening is limited to 60 seconds. Stop and Android's speech endpoint move
  to transcription with a final-result wait of up to five seconds within the
  attempt deadline. Cancel, backgrounding, errors and timeouts release the
  recognizer. Mneme never restarts an attempt automatically.
- Received partials are saved as editable incomplete drafts. A first final
  transcript is stored separately from corrections and approval. Late callbacks
  and stale writes cannot replace newer text or revive a draft. On storage failure
  the pending transcript can be copied, retried or explicitly discarded while
  earlier saved text is kept.
- Typed capture retains the first-preview rule for its original. Manual note
  and question approval still uses the existing transaction. Room schema v2 and
  portable JSON format v1 are unchanged. No external service was provisioned.

## Verification

| Check | Result |
| --- | --- |
| Foundation | `pwsh -NoProfile -File .\scripts\check-foundation.ps1`, local document links and Git whitespace checks passed. |
| Android build | `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain` passed. Lint reported 0 errors and 10 dependency-update warnings. |
| Host tests | 60 passed with zero failures, errors or skips. MNE-8 added 11 session tests with fake callbacks, 5 on-disk native SQLite persistence tests and 3 capture ViewModel tests. |
| Recovery and provenance | Host cases exercised permission/availability outcomes, Stop/Cancel, timeouts, background interruption, empty results and late callbacks. Reopen, rollback and backup/restore tests verified editable partials, first-final provenance, and stale or post-approval write rejection. |
| Android targets | No connected ADB device and no emulator executable in the configured SDK. Actual permission prompts, microphone, supported language models, app lifecycle and device checklist remain untested. Host recognition callbacks were simulated. |

## Private Android build

| Field | Value |
| --- | --- |
| File on this host | `C:\MyApps\Mneme\artifacts\mne-8\mneme-0.5.0-debug.apk` |
| Application ID and version | `com.mneme.android`, `0.5.0` (code `5`) |
| Android | Minimum API 31, compile and target API 36 |
| APK source commit | `51a2a9402e457886c272e0c29cf6eb941b3df394` |
| APK SHA-256 | `22185c08639a64878115b272ea96e2ce4798e75c3169d684d3bfe0add394e2ac` |
| Debug signing certificate SHA-256 | `daf45c3441ad7d5bd78a3996306ef17f76d9fc3480aad6b277694177556b737d` |

`aapt2 dump badging`, `apksigner verify` and `zipalign -c -P 16 4` passed.
The signer matches the MNE-7 APK. Use the [private install steps](../README.md#private-phone-check).

## MNE-8 phone checklist

Record the device, Android version and recognized language for each check.

| Check | Expected result | Result |
| --- | --- | --- |
| Permission and typed fallback | Open Capture. Start a spoken draft and deny microphone permission. Confirm the prompt appears only after Start, then save a typed draft. | Untested |
| Supported recognition | With permission and a downloaded on-device language, work in airplane mode. Speak and tap Stop. Edit the final transcript before preview and approve. Library shows the first final separately from your edit. | Untested |
| Cancel and background | Cancel an attempt after speaking. Repeat and background the app while listening. Relaunch and check that any received partial is marked incomplete and editable. Confirm the microphone is no longer in use. | Untested |
| Early finish and limit | Let Android finish on silence. Verify capture does not restart. If listening continues, verify that the attempt ends by 60 seconds. | Untested |
| Missing language | Try a locale whose on-device model is unavailable. Confirm typed fallback and verify an existing draft is still present. | Untested |

## Next ticket

[MNE-9](https://linear.app/examen-qa/issue/MNE-9/generate-concise-concept-notes-and-recall-questions-through-a-secure)
is the next implementation task. Follow the [canonical Linear workflow](../AGENTS.md#linear-delivery-and-completion).

```text
Work on MNE-9 only in Examen QA’s Mneme team. Verify Git and Linear state before branching from the verified handoff on codex/mne-8-on-device-speech. Read AGENTS.md, README.md, this checkpoint, the pilot brief, the architecture and the Linear delivery guide.

Build the bounded structured note-and-question proposal flow. Keep proposals editable, grounded in the supplied text and separate from explicit approval. Use local fixtures for failure, cancellation, malformed output and duplicate-request checks. Keep provider credentials outside the app. Live requests and end-to-end provider verification require the recorded account, consent and spending approvals. Preserve the manual path and recoverable drafts.

Run the documented checks, commit and refresh the checkpoint. Append and read back the Linear completion comment before changing status. Keep the issue open if required live-provider evidence is still pending. Stop before implementing the next ticket.
```
