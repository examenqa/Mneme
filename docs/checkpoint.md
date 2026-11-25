# Mneme P0 checkpoint

Recorded 26 November 2026 for [MNE-3](https://linear.app/examen-qa/issue/MNE-3/set-up-the-repository-and-resumable-unattended-build-workflow).

- Repository is `C:\MyApps\Mneme` on branch `mne-1-3-pilot-foundation`. The scope and architecture baseline is commit `b59b84033b66bdb598b6fc5a0f955c64037a165c`. Resolve the commit that recorded this handoff with `git log -1 --format=%H -- docs/checkpoint.md`.
- [MNE-1](https://linear.app/examen-qa/issue/MNE-1/define-the-pilot-scope-and-capture-to-recall-experience) is Done. The [pilot brief](pilot-brief.md) covers the product, screens, failure recovery, scheduling and phone acceptance.
- [MNE-2](https://linear.app/examen-qa/issue/MNE-2/choose-the-mobile-storage-and-ai-architecture) is Done. The [architecture](architecture.md) covers Kotlin/Compose, Room, data recovery, voice and the disabled-by-default live AI path.
- MNE-3 establishes the dedicated local Git repository, [setup and verification](../README.md), and this handoff. Repo discovery found no existing Mneme repository under the local project root or through the connected GitHub account. The local repository has no remote.

## Verification and blockers

| Check | Result |
| --- | --- |
| PowerShell and Git | PowerShell 7.6.9, Git 2.54.0.windows.1. Verified repo root, task branch and local commit. |
| Scope and architecture | Checked required brief sections and scheduling example, reviewed against ticket criteria, verified platform and provider claims with current official docs and checked the model-cost arithmetic. |
| JDK, SDK and Gradle | Verified the Microsoft JDK 17.0.21.1 x64 ZIP against its published SHA-256 and extracted it under the ignored `.toolchain` directory. `java -version`, `sdkmanager.bat --version` (22.0) and cached Gradle `--version` (9.1.0 on JDK 17) passed. The SDK has platforms 35 and 36, Build Tools 36.0.0 and Platform Tools 37.0.1. |
| ADB and target | `adb version` and `adb devices -l` passed with access to the Windows Android profile after the sandbox denied profile initialization. ADB returned an empty device list. No emulator, system image or AVD was found in the installed SDK and checked profile locations. |
| Foundation sanity check | `pwsh -NoProfile -File .\scripts\check-foundation.ps1` passed. It checks the four decision/setup files, relative Markdown links and staged/unstaged diffs. `git check-ignore` confirmed the portable JDK, Gradle cache, local properties, APK, signing key and secret-file patterns. |
| APK and launch | Pending MNE-4. The shell and Gradle wrapper have yet to be created. The local network sandbox refused the JDK endpoint until approved access was used. Validate Android dependency resolution separately. |

## Execution and runner

The local Windows Codex session and PowerShell are available. `codex --version`, `codex login status` and `codex exec --help` show a signed-in CLI with noninteractive support. The shell reported permission warnings on Codex profile temp directories. A one-shot local run needs the host and a functioning session.

Codex Cloud inventory showed a runnable **Default environment** with an empty repository list. Mneme has no attached cloud environment, Git remote, GitHub Actions workflow or verified scheduled worker. Status updates in Linear track work. To delegate explicitly from Linear, the Codex for Linear integration needs the account link and a cloud environment mapped to the intended repository. Confirm the actual task URL and repo before treating a delegation as running. CI can run build checks once a remote repo, workflow and runner are configured. [Codex Cloud environments](https://learn.chatgpt.com/docs/environments/cloud-environments) · [Codex in Linear](https://learn.chatgpt.com/docs/third-party/linear) · [Noninteractive CLI](https://learn.chatgpt.com/docs/non-interactive-mode)

For remote execution later, ask Vali for the exact private GitHub owner/repository and permission to connect it to a project-specific environment. Verify one explicit, bounded job and record its URL before relying on unattended execution. For local MNE-4, connect an Android 12+ phone with USB debugging or provision an emulator and AVD. Live AI later needs the account and budget decisions in the architecture.

## Next ticket

[MNE-4](https://linear.app/examen-qa/issue/MNE-4/bootstrap-the-android-app-and-produce-an-early-installable-build) covers the app shell and first private debug APK. MNE-5 takes over persistence after that.

```text
Work on MNE-4 only in the Examen QA workspace, Mneme team. Use C:\MyApps\Mneme and start a task branch from mne-1-3-pilot-foundation. Read README.md, docs/checkpoint.md, docs/pilot-brief.md, docs/architecture.md, the Linear delivery guide and MNE-4. Preserve any existing changes.

Bootstrap the Kotlin/Compose Android shell with Capture, Library, Recall and Settings navigation. Pin the Gradle wrapper and dependencies, use the documented JDK 17 and API 36 baseline, and verify dependency resolution, unit tests, lint and a debug APK from a clean checkout. Install and launch on an authorized Android 12+ phone or emulator if available. Record the APK version, SHA-256, source commit and device coverage. If blocked, record the exact command, result and missing access or tool. Keep the APK private and defer persistence, live AI and later roadmap features.

Update MNE-4 at start and finish. Mark it Done only when its acceptance criteria are satisfied. Commit the work and update the checkpoint with verification and the next ticket. Use local tools and fixtures while external access is unresolved. Ask Vali only for a consequential decision such as device access, a private remote or new spending.
```
