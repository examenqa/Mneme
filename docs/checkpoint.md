# Mneme MNE-9 checkpoint

Recorded 26 November 2026 for [MNE-9](https://linear.app/examen-qa/issue/MNE-9/generate-concise-concept-notes-and-recall-questions-through-a-secure).
Repository `C:\MyApps\Mneme`, branch `codex/mne-9-editable-ai-proposals`, based on
the MNE-8 handoff `46dd6188194d0c90379ea218eaad3fd0cf5f80c4`.
Local implementation is complete. **MNE-9 remains open for authorized live verification.**
The Worker live gate and the private APK's proposal endpoint are disabled.

## Delivered behavior

- In Capture preview, the learner reviews and authorizes the exact selected text.
  Android checks the versioned reply, matches evidence quotes against that selection
  and presents the core, added explanation, possible contradictions and questions.
  Applying a proposal writes the editable draft. Library approval is a separate action.
- Manual capture and approval still work offline. Save, cancellation and stale-response
  guards retain the draft. The Worker can authorize one explicit retry after a confirmed
  temporary failure. A timeout or unknown outcome does not authorize a retry.
  Typed and speech originals, Room schema v2 and portable backup v1 are unchanged.
- The Worker authenticates the installation before reading the request, reserves the full
  count-and-generation allowance in one SQLite Durable Object, and validates
  bounded provider input, response, usage and evidence. It uses the direct Responses
  API, avoids provider tools and link fetching, and retains quota metadata only. The
  Android enrollment code is encrypted with Android Keystore and kept outside backup.
  See the [AI architecture](architecture.md#optional-live-ai).

## Verification

| Check | Result |
| --- | --- |
| Repository | `pwsh -NoProfile -File .\scripts\check-foundation.ps1`, local document links and Git whitespace checks passed. |
| Android | `.\gradlew.bat testDebugUnitTest lintDebug assembleDebug --console=plain '-PmnemeProposalEndpoint='` passed. All 73 host tests passed with zero failures, errors or skips. Lint had zero errors and ten dependency-update warnings. |
| Worker | `npm --prefix service run check` and `npm --prefix service test` passed. All 25 local tests passed, including 13 protocol/provider fixture tests and 12 route/SQLite-ledger tests in workerd. A separate local Wrangler smoke returned HTTP 503 `disabled` under the default configuration. |
| Failure paths | Tests covered consent, explicit apply/approval, stale and cancelled results, malformed, refused and oversized responses, authorization/revocation, missing, exhausted and concurrent quota, reservations, duplicate IDs, bounded retry, deadline, ambiguous usage and metadata expiry. The capture and backup regression suites also passed. |
| Coverage gaps | No connected Android device or configured emulator. Android install, enrollment and UI acceptance are untested on device. The Worker and Android tests use fixtures. No provider call, deployment or purchase was performed. No authorized live, authenticated end-to-end generation or actual provider usage has been recorded. |

## Private Android build

| Field | Value |
| --- | --- |
| File on this host | `C:\MyApps\Mneme\artifacts\mne-9\mneme-0.6.0-debug.apk` |
| Application ID and version | `com.mneme.android`, `0.6.0` (code `6`) |
| Android | Minimum API 31, compile and target API 36 |
| APK source commit | `378fcf9f5c0a4c45b7808ed3b0f4709b36cee82e` |
| APK SHA-256 | `ecb974999d6d6e3b1c1796ad759cd6463452ce08fb4a338753efcae20e03f4e0` |
| Debug signing certificate SHA-256 | `daf45c3441ad7d5bd78a3996306ef17f76d9fc3480aad6b277694177556b737d` |

`aapt2 dump badging`, `apksigner verify` and `zipalign -c -P 16 4` passed.
The signer matches MNE-8. Use the [private install steps](../README.md#private-phone-check).

## Live enablement

The delivery guide, MNE-2 record and MNE-9 history contain no live account, deployment,
data-consent or spending approval for this service.

1. Confirm the Mneme-owned Cloudflare account using Workers Free, the approved HTTPS route and SQLite Durable Object, and the dedicated OpenAI API project. Grant scoped operator access through account roles. Approve deployment and an exact non-sensitive sample for live verification.
2. Confirm the proposed monthly ceiling of **$2** or supply an approved lower ceiling. Approve any new prepaid credit separately and keep auto-reload disabled. Published GPT-6 Luna Standard rates are $0.10 per million input tokens and $0.50 per million output tokens. The candidate reservation of 7,750 micro-USD per attempt includes count and generation, totaling $1.9375 at 250 attempts. The count endpoint exists, and public documentation does not settle its billing in the target project. Verify project model access and count charging and check Worker Free limits before attesting accounting. Use separately authorized, bounded calibration if provider confirmation is insufficient. [Model pricing](https://developers.openai.com/api/docs/models/gpt-6-luna) · [Token counting](https://developers.openai.com/api/docs/guides/token-counting) · [Workers limits](https://developers.cloudflare.com/workers/platform/limits/)
3. Confirm retention and consent for both token counting and generation in the approved project. The app sends selected text for processing. Foreground generation uses `store: false` and no tools. Standard OpenAI abuse monitoring may retain content for up to 30 days, subject to documented exceptions. Verify the account's settings and count-call treatment before sending real learning text. [OpenAI data controls](https://developers.openai.com/api/docs/guides/your-data)
4. Provision the restricted project credential into the Worker secret `OPENAI_API_KEY` through the approved secret channel. Use access limited to the required Responses and input-token-count operations. Generate a separate random 32-byte base64url code without padding for each approved installation. Set Worker secret `MNEME_INSTALLATIONS` to an array of `{id, sha256}` records with stable installation IDs and lowercase SHA-256 digests of the ASCII codes. Give raw codes to approved devices privately. Rotate by replacing the digest under the same ID and revoke by removing the entry.
5. After the approvals and accounting verification, configure `MNEME_APPROVED_BUDGET_MICRO_USD` with the approved integer ceiling up to `2000000`. Enable `MNEME_ACCOUNTING_VERIFIED` and `MNEME_AI_ENABLED` only for the approved service. Build Android with `-PmnemeProposalEndpoint=https://<approved-host>/v1/proposals` and enroll through Settings. The provider key stays with the Worker. Keep observability free of transcript, proposal and authorization data.
6. Send the approved sample through Capture's consent flow on an enrolled device. Verify one real proposal reaches editable preview through the authenticated Worker, then record sanitized outcome, model, actual input/output and count usage or charges, and the corresponding reservation. Keep MNE-9 open until that evidence is recorded. Leave MNE-10 in Backlog.
