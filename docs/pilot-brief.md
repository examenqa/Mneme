# Mneme Android pilot

Mneme helps individuals and students remember what they learn from reading, videos, books, work and study. The first pilot is a private Android build for one learner. The learner captures something worth remembering, approves a short concept note and questions, then returns to practise.

Active recall means trying to retrieve an answer before seeing it. Spaced repetition means revisiting a question after a gap, then adjusting the next gap based on how the review went or on a schedule the learner chooses. The goal is to help the learner remember over time. No schedule guarantees permanent memory.

## What the pilot includes

- Type or speak a capture and correct the transcript. Keep the original input or first transcript and any user-supplied source title, link or locator visible alongside the note.
- Save a manual note or request a concise AI draft and up to five recall questions. Review, edit and explicitly approve before anything enters the library or due queue.
- Search, tag, archive and restore concepts. A concept can be reference-only. Each approved study question has its own ID, schedule and review history, even when several questions belong to one concept.
- Preview related-note updates, simpler or deeper explanations and optional mnemonics. Practise hidden-answer recall and set optional local-time reminders. Export and restore a backup.

Page capture, automatic link fetching, sharing, ready-made decks, communities, institutions and rewarded ads are deferred. The pilot uses one personal library on one Android device at a time.

## Screens and recovery

| Screen | Normal flow | Empty, busy and recovery states |
| --- | --- | --- |
| Home | Show the due count, resume a session and start a capture. | Offer a first capture or show the next due date. Keep the last saved state while loading. If the local library cannot be read, offer retry and access to recovery without resetting data. |
| Capture | Type or record with an explicit start, stop and cancel. Add optional source details and edit the transcript. Persist capture progress before requesting generation. | Empty input shows a prompt. Show the recording limit and transcription progress. On permission denial, unsupported speech, interruption or timeout, retain the available draft and offer typing, retry where possible or manual save. |
| Draft and note | Show the original input and source, editable concept and selected questions. Preview changes and approve explicitly. Cancel returns to the saved draft. | Show generation progress with a cancel action. On refusal, invalid output or an offline/service error, keep edits and offer bounded retry or manual approval. On a failed save, keep the draft and leave the library and due queue consistent. |
| Library | Search notes and tags. Open note and source history, edit and switch between study and reference-only. Archive and restore. | Distinguish an empty library from no search matches. Show progress during a read or import. Keep the current library if a migration or restore fails and offer retry or recovery. |
| Recall | Hide answers, allow an attempt and optional hint, reveal, then record the self-rating and next due date. | Show a useful empty state and the next due date. Resume an interrupted session, with the current answer hidden again. On a write failure, keep the current question available and retry without duplicating a rating. |
| Settings | Edit default schedule, session size and optional reminders. Export, preview a restore and manage local data. | Explain defaults when no custom settings exist. Show backup/restore progress. Keep existing settings after validation or permission failure. If notifications are denied, show the in-app due queue and allow the learner to reopen Android settings. |

## Edits and hints

- For a related note, show the existing and proposed text, changed questions, source references and conflicting claims. Let the learner edit, accept or dismiss the proposal. Keep distinct concepts separate. Acceptance appends a revision in one save. Undo restores the prior content as another revision and retains the review history. A proposal based on an older revision needs a fresh comparison.
- “Make it simpler” keeps the same idea in plainer language. “Go deeper” previews more detail. Label information beyond the supplied source and let the learner remove it before saving. Wording-only changes retain question identity, schedule and history. When the question tests a different idea, create a new question and let the learner retire the original with its history intact.
- The learner can approve, edit or remove a mnemonic. Only show an approved hint when requested after an initial attempt. Record hint use separately from the self-rating. A hinted success cannot advance the schedule as an unassisted success.

## Review rules

- A new question enters the first review on approval day. The adaptive default starts with gaps of 1, 3, 7, 14 and 30 local calendar days. An unassisted Good advances one step, Easy skips one step and Hard repeats the most recent successful gap, using one day if none exists. At the end, repeat the final gap. Ratings and repeat timing remain visible to the learner.
- Custom mode accepts 1–10 whole-number gaps of 1–365 days. Show a preview before applying. Gaps run from the date a review is completed. If the first successful review is on day 0, gaps of 3, 7 and 30 days put on-time reviews on days 3, 10 and 40. An overdue review uses the actual completion date. Good and Easy take the next configured gap. Hard holds the step and uses one day. Repeat the last gap when the list runs out. A hinted success is scheduled as Hard in either mode for regular reviews.
- Again schedules one retry after at least 10 minutes, near the end of the current session if the learner stays. Keep the retry available across restarts. Every rating on that retry, including Again or a hinted success, schedules tomorrow without advancing the interval step. Keep both attempts in history.
- Changing the schedule applies to future ratings by default. Keep dates already due or scheduled, and start the new policy at its first gap at the next successful regular review. Pause removes a question from the queue until resumed, preserving its due date and progress. Snooze temporarily hides a question until the chosen date or time without changing its underlying schedule.
- Start with ten questions per session, configurable from 1–30. Show the total due count, serve overdue questions oldest first and offer another batch only when the learner chooses it. Exclude paused, snoozed, archived and reference-only questions. Optional capture and due-review reminders use separate local wall-clock preferences and may arrive late under Android background restrictions.

## First-phone acceptance

Use a privately delivered APK with its version, source commit and checksum recorded. Vali records device model, Android version and pass, fail or untested for each check.

- Install and launch on the target phone. Upgrade from an earlier build and confirm saved data survives.
- Capture typed and spoken learning, including a permission denial and a failed or interrupted transcription. Restart and recover the draft. Verify the editable transcript and original source remain available.
- Edit and approve an AI draft, then simulate a service failure and save a manual note. Confirm unapproved suggestions stay out of the library. Find the approved note and its questions by search and tag, then archive and restore it.
- Compare and approve a related-note change, undo it and check source and review history. Preview both explanation adjustments and request an approved hint after attempting recall.
- Review with hidden answers, reveal and self-rate. Check independent due dates, a late review, custom gaps, a forgotten/hinted answer, pause, snooze, session limits and a local reminder.
- In airplane mode, open saved content, capture typed text, review and restart a session. Export and restore a backup, verify drafts, notes, sources, due dates and history, then reject a malformed backup without losing data.

Security or data loss, broken recovery and failed core flows block pilot acceptance. The exact phone, OS version and microphone/notification behavior remain to be confirmed. The APK delivery path is direct private transfer. Emulator checks can prepare the build for Vali's phone acceptance.

[MNE-1](https://linear.app/examen-qa/issue/MNE-1/define-the-pilot-scope-and-capture-to-recall-experience) · [Delivery guide](https://linear.app/examen-qa/document/mneme-delivery-guide-and-phase-index-5c764749ea4e)
