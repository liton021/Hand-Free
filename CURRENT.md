# Hand Free v0.5.0 work checkpoint

Updated 2026-12-29. Branch: `feature/hand-free-0.5.0`.

- Read `AGENTS.md` before editing. **No local project execution, Gradle, tests or emulator.** All executable validation uses `.github/workflows/android.yml`.
- Liton asked for all six phases to be completed before another preview invitation. Do not publish or call v0.5.0 complete merely because CI passes.
- Latest fully successful expanded suite: **`f76220570f6d0b038bdef56db52b99051fb0bca2`**, [run 52524925803](https://github.com/liton021/Hand-Free/actions/runs/52524925803), `phone_tests=true`. **118/118 JVM tests; 23/23 instrumentation tests on each Android 15, 16 and 17 emulator; zero failures/skips.** Lint: 0 errors, 29 warnings, 1 hint. Reports downloaded and inspected at `/tmp/opencode/hand-free-52524925803-reports` (temporary local cache; Actions artifacts are the remote evidence).
- The earlier `4994821` run failed only because the 30-corrections test expected screen access after private-tool cancellation. `f762205` now checks blocking until a fresh instruction and an unchanged window after each cancellation. All new acoustic interruption, private-task and GoAway/expired-resumption regressions pass on all three APIs. Production privacy behavior was not relaxed.
- Synthetic wake result per emulator: 6/6 positive phrases, 0/12 false wakes; not real microphone or accent evidence. CI's APK checksum is recorded in `docs/v0.5.0-status.md`. No run is pending at this checkpoint; documentation after `f762205` is not a separately tested APK.
- Source scope, limits and external acceptance gates: `docs/v0.5.0-status.md`. OAuth instructions: `docs/google-workspace-setup.md`. Original acceptance criteria: `docs/development-plan.md`.
- Real phone/microphone/Bengali accents, battery, real Gemini Live accounts, OAuth and physical long sessions remain unverified. No attached physical Actions runner or Google Cloud/signing credentials were available. Do not substitute simulated results for these.
- No v0.5.0 tag, release or completed-preview download has been published. Production signing is not configured. CI debug certificates may change; register the certificate from the exact tested APK for OAuth.

Resume by checking the worktree and preserving uncommitted files. Reconcile any new source work with the six-phase plan; do not expand bounded features silently. Remaining acceptance needs a real phone/provider and owner-controlled OAuth/signing setup. For new source changes, push and dispatch `phone_tests=true`, inspect the exact commit and reports, and update this checkpoint. Do not publish the existing v0.4.0 APK as completed v0.5.0.
