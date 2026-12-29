# Hand Free v0.5.0 work checkpoint

Updated 2026-12-29. Branch: `feature/hand-free-0.5.0`.

- Read `AGENTS.md` before editing. **No local project execution, Gradle, tests or emulator.** All executable validation uses `.github/workflows/android.yml`.
- Liton asked for all six phases to be completed before another preview invitation. Do not publish or call v0.5.0 complete merely because CI passes.
- Last expanded suite known to pass: commit `c673f0f`, [run 52507144821](https://github.com/liton021/Hand-Free/actions/runs/52507144821). 112 JVM tests; 20/20 instrumentation tests on each Android 15, 16 and 17 emulator.
- Newer implementation `4994821`: [run 52523176345](https://github.com/liton021/Hand-Free/actions/runs/52523176345) passed 118/118 JVM tests and lint (0 errors, 29 warnings, 1 hint) but failed one of 23 instrumentation tests on each emulator. All three failures were `thirtyCorrectionsCannotReuseCallsOrLateApprovals`, which still expected screen access immediately after cancelling a private tool. The privacy gate intentionally remains closed until a new instruction.
- Correction `f762205` is under [run 52524925803](https://github.com/liton021/Hand-Free/actions/runs/52524925803), dispatched with `phone_tests=true`. Regression assertions now check the closed gate, unchanged windows after all 30 corrections, and the final window after an explicit new instruction. Result pending; background run watcher is active. No production privacy rule was relaxed.
- Source scope, limits and external acceptance gates: `docs/v0.5.0-status.md`. OAuth instructions: `docs/google-workspace-setup.md`. Original acceptance criteria: `docs/development-plan.md`.
- Real phone/microphone/Bengali accents, battery, real Gemini Live accounts, OAuth and physical long sessions remain unverified. No attached physical Actions runner or Google Cloud/signing credentials were available. Do not substitute simulated results for these.
- No v0.5.0 tag, release or completed-preview download has been published. Production signing is not configured. CI debug certificates may change; register the certificate from the exact tested APK for OAuth.

Resume by checking the worktree and the pending run once (or its completion notification); preserve uncommitted files. Fix failing tests, push and dispatch `phone_tests=true`. Reconcile the final exact commit and reports before updating this checkpoint.
