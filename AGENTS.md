# Working in this repository

Hand Free is a native Android voice agent written in Kotlin, using Jetpack Compose and Android Accessibility APIs.

## Environment constraint from the owner

This editing environment cannot execute project code or build Android apps. **Do not run project files, Gradle, tests, emulators, or application scripts locally. Do not try to install a local build toolchain.**

Use local file tools to inspect and edit source. Git, GitHub CLI, and file download/inspection commands are available for synchronizing source and retrieving remote results. Run all executable validation in **GitHub Actions** through `.github/workflows/android.yml`.

After source changes, push to GitHub and inspect the workflow result. Dispatch the workflow with `phone_tests=true` when Android UI or Accessibility behavior needs verification. If a check fails, inspect its logs, fix the source here, and validate the correction on GitHub. Report the actual tested commit and distinguish emulator coverage from real microphone/provider/device testing. Never claim a local build or test ran.

## Product structure

- `agent/`: Android-independent observe/act loop, provider protocol, validation, and confirmation policy.
- `accessibility/`: current-screen snapshots, Android actions, and session overlay.
- `voice/`: Android speech recognition and Text-to-speech.
- `session/`: user-started microphone foreground service and cancellable session state.
- `ui/`: Bengali-first Compose screens; design direction is in `docs/design.md`.

Only an active, user-started session may read screens. Keep passwords and the app's own settings out of observations, keep provider keys encrypted, and retain a visible stop control. AI must act one step at a time and receive a fresh observation before the next step. Keep the limitations of the label/model-based confirmation policy explicit.

Never commit real API keys, signing keys, local settings, or generated build output. Test-provider credentials must be fake. Use the existing debug APK workflow for previews; production release signing has not been configured.
