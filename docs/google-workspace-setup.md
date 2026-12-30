# Google Workspace setup and acceptance

This connects Hand Free directly to the user's Google account. It is independent of the Gemini Live API key. An API key cannot replace OAuth consent. Current code uses Google's Android `AuthorizationClient`; there is no embedded client secret, refresh token or OAuth backend.

## Prerequisites controlled by the account owner

1. In [Google Cloud](https://console.cloud.google.com/), choose the project that owns the Android client. Enable **Google Drive API**, **Google Sheets API**, **Google Docs API**, and, if needed, **Gmail API**.
2. Configure Google Auth Platform branding/consent, audience and required app/privacy information. If testing, add the Google account as a test user. Gmail scopes may require additional verification for broader distribution.
3. Create an **Android OAuth client** with package **`com.handfree.app`** and the **SHA-1 of the signing certificate for the installed build**. Get the fingerprint from `BUILD.txt` in the exact run's `hand-free-release-ci` artifact. The workflow checks every APK with `apksigner verify --verbose --print-certs`. The SHA-256 in `SHA256SUMS.txt` identifies file bytes.
4. The optimized `release-ci` builds use the temporary CI debug certificate. All variants in a single run share one signer, which can change on a subsequent run. Register the exact build in use for a test. Production signing still requires an owner-controlled identity.

## Writing in Google Docs

**Current cursor:** while editing a document, place the cursor in the body without highlighting text. Say “কার্সর যেখানে আছে সেখানে দুই লাইনে লেখো: প্রথম লাইন … দ্বিতীয় লাইন …”. Inspect the text on the phone and approve. This uses Android Accessibility; no Workspace permission is needed for the on-screen editor. Android 13+ supports a focused multiline input connection, including Google Docs editors without an ordinary text node. Apps can refuse cursor access or return incomplete readback. An unavailable cursor or an unverified result should be inspected manually. On older Android versions a populated Docs body is never reconstructed using whole-field replacement.

**New document or append by name:** connect Google before starting the direct Google Live session. Approve `create_doc` with the title, then `append_doc` with the resulting ID and up to 3,000 characters per write. For an existing app-accessible document, use `recent` or `find` and confirm the intended file. The first document tab is the default. The app checks the title, ID and revision before writing, supplies `requiredRevisionId`, then reads the text back. A changed or inaccessible document can stop the write. An unresolved write blocks repeats. This API inserts at the end, independently of the visible mobile cursor.

For an acceptance check use a disposable file with a known sentence. Add two Bengali lines at the cursor, verify the text on both sides, decline another write, then check the remote file after sync. Test API append separately with a different sentence. Neither editor nor API evidence should be inferred from the other.

No secrets need to be pasted into this repository or this conversation. Android client registration is on Google's side. With the Android identity registered, this client-only flow does not request server-side offline access.

## Requested access

- **Drive, Sheets ও Docs সংযোগ:** `https://www.googleapis.com/auth/drive.file`. Only files created by, or explicitly made accessible to, this app; not all Drive documents. No Google Picker for arbitrary existing documents is implemented yet.
- **Gmail-সহ সংযোগ:** additionally `https://www.googleapis.com/auth/gmail.compose`. Google's compose scope includes draft creation **and sending**. Hand Free has its own separate local approvals for draft and send; the OAuth scope itself is not draft-only.
- Before using a token, the app reads Drive `about.user.permissionId/emailAddress` to bind local references to the authorized account. References from another account are not usable.
- Access token is process-local, with a conservative 50-minute local validity bound. Reauthorize from the Google tab after expiry or process death. No durable bearer/refresh token is stored in `SettingsStore`. Switching accounts or disconnecting invalidates the current app grant.
- `ফোনে সংযোগ বন্ধ করুন` clears the in-process grant, not the permissions on Google's servers. Revoke those in [Google Account Connections](https://myaccount.google.com/connections).

## Acceptance scenario — synthetic data only

Run this only after the exact build's emulator checks pass and the real provider's terms allow the data. Record the actual APK commit/signature and phone model/Android version. Do not publish private account information in screenshots/logs.

1. Stop any active session. Open **নিজের কাজ → Google** and authorize Drive with a disposable test account. Add Gmail only if the draft test is wanted. Declining either consent must leave the unavailable capability unavailable.
2. Configure the authorized **direct Google Live** route and start a session. Normal Live does not require separate STT, vision or TTS credentials. Private tools are not offered to third-party routes.
3. Ask for a uniquely named test expense sheet. Before approving the write, correct “ইন্টারনেট বিল ৫০০” to “৫৫০”. Approve only the final visible values. Inspect the actual Google Sheet: **one file, 550 once, correct cell/range**. The current bounded cell writer accepts A–Z columns, at most 100 nonempty cells per call, tab/newline-separated rectangular input and writes `RAW`, not formulas.
4. Ask for an email **draft**, with a disposable recipient and the sheet link. Approve the exact displayed recipient, subject and body. Inspect Gmail: **one draft, no sent message**. Do not ask for sending during this step.
5. Disconnect/restart the app, reauthorize and ask to find that sheet. The encrypted reference should identify it without creating another. Forget the reference explicitly and verify it is absent from local `recent` results.
6. Deny one write approval; verify no remote change. Interrupt during a write/network loss; an uncertain write must remain pending. Repeating the same request must **not** issue a second write. Inspect Google manually before clearing the local write records. Do not clear uncertain receipts to make a test pass.
7. If testing sending separately, request it in a new instruction. First decline; verify zero sends. Alter the draft externally and check that the saved content check blocks it. A real send, if explicitly approved, uses the exact reviewed raw envelope/body, not a draft that might have changed between inspection and send.
8. Check another account cannot use the first account's saved IDs. Disconnect or revoke permissions and verify further access fails closed.

User-approved write receipts store outcome/target references, not the complete mail body or a raw conversation. An uncertain result disables further writes until user review. Forgetting a file reference does not delete the remote file; moving a remote file to trash is a different approved operation.

## Troubleshooting

- Authorization failure: check the exact package/SHA-1, test user, Play Services, network and enabled APIs. This environment has not performed an actual owner-account OAuth trial.
- A missing document may not be shared with this app's `drive.file` grant. The current `find` intentionally does not request broad Drive access.
- A token may expire, an app may be restarted or consent may be revoked. Reconnect from the Google tab before starting a new Live session.
- “Pending verification” after a failed request is intentional. Determine whether Google accepted the write before doing anything that could duplicate it.

References: [Android authorization](https://developer.android.com/identity/authorization), [Drive scopes](https://developers.google.com/workspace/drive/api/guides/api-specific-auth), [Gmail draft send/update](https://developers.google.com/workspace/gmail/api/guides/drafts), [Gmail scope definitions](https://developers.google.com/workspace/gmail/api/auth/scopes).
