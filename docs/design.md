# Interface direction

Hand Free is a Bengali-first voice control surface for a phone. The interface should make it immediately clear whether the phone is listening, thinking, acting, or waiting for a decision.

Palette: cloud `#F4F7FB`, white `#FFFFFF`, ink `#172746`, ocean `#3265DB`, iris `#7360C8`, and signal `#137C6B`. Errors use a muted red. Use the Android sans family and its Bengali font fallback for legibility and reliable local rendering; 32sp for the invitation, 24sp for the product, 16sp for instructions, and 13sp for supporting status.

The main screen is left aligned, with one centered acoustic dial indicating the listening state. It is the single expressive element. Motion happens only while listening, follows the system animator setting, and represents readiness rather than fabricated microphone measurements. Setup is one compact list. Real commands and actions form a chronological transcript. A persistent bottom button starts or stops the session.

```
Hand Free                        Settings
আপনার কণ্ঠে, আপনার ফোন

ফোনে কী করতে চান?
              (voice dial)
                  প্রস্তুত

শুরু করার প্রস্তুতি
  AI সংযোগ                       তথ্য দিন
  ফোনে কাজ করার অনুমতি          চালু করুন
  মাইক্রোফোন                     অনুমতি দিন

      [  কথা শুরু করুন  ]
```

The light control surface keeps Bengali readable outdoors. The assistant operates through speech; the transcript explains actual work. The persistent start/stop control also identifies whether replies are audible. Settings lead with the spoken-reply choice, Live key/model and a sample voice test. Additional Gemini Live routes, voice, language and sharing permissions expand when needed.

## Gemini Live settings and the assistant bubble

Gemini Live is the only model interface. **কণ্ঠে উত্তর** is initially selected. The app uses Android media volume for the model's native audio. **শুধু কাজ** keeps ordinary replies on screen. The sample button names its destination and sends a fixed text request without microphone or screen access. The notification carries only the session phase and controls.

Outside the activity, one 56dp acoustic icon is the assistant's physical anchor. It can be dragged to avoid a target. Its state color matches listening/thinking (blue), speaking (iris), paused (slate), and confirmation (muted amber). Opening it reveals a short current caption and controls for listening again, pausing, confirming, and ending. No decorative animation runs on top of other apps. The original always-expanded stop panel was replaced by this compact icon so the phone's own UI remains readable. Confirmation expands it automatically. Hide it briefly during screenshot capture and gesture dispatch.

## Gemini Live voice mode

`gemini-4-live` is the default. For an in-place upgrade, the old encrypted profile is read into a Live-only configuration. Migration enables spoken output once and asks for renewed disclosure. Subsequent explicit quiet preferences persist. A missing Live key takes the user to Settings. Changes to the data destinations and sharing policy require new consent.

With wake enabled the user starts the microphone service once. **Hey Jarvis বলুন** indicates local detection with the Live socket closed and screen access disabled. The app holds up to four seconds of post-wake audio in RAM during connection. **সংযোগ হচ্ছে** precedes **শুনছি**. By default, the wake session returns to standby after 30 idle seconds. Active speech, processing, tools, approvals and playback hold the timer. **ডাকের পর Live চালু রাখুন** disables the idle return and requires renewed consent. With wake disabled, there is no local idle timer. Pause stops microphone capture, screen sharing and Live. Stop ends the service. No wake listener starts on reboot.

**আবার শুনুন** during an active conversation cancels the current task and clears playback. Keep the same WebSocket. Revoke any pending approval, reject stale calls and wait for fresh speech. In standby or after Pause the same button requests a new connection. During setup or retry it leaves the current attempt alone. A local cancellation reports an unknown outcome to a pending blocking tool. Calls already cancelled by the server do not need this response.

`contextWindowCompression` manages conversation length. Token usage is diagnostic. On `GoAway`, wait for a quiet boundary up to the provider deadline. Reuse a valid handle only on the same route. A new connection starts without pending permissions; a history brief provides context only. Short-lived failures, failed sends and early server drains share a retry limit across providers. The home screen reports the reason and retry delay without displaying the raw provider message. A connection stable for three minutes restores the retry allowance.

During interaction, a single Gemini Live WebSocket carries 16 kHz microphone audio, 24 kHz replies and optional masked JPEG frames (at most one per second). Screen tools use `get_screen`, `read_browser`, `numbered_controls` and `perform_action`. Number badges ignore touches and expire in 15 seconds. A selection requires new speech and a matching screen; every tap still passes `ActionPolicy`. Coordinate taps also require confirmation and a new comparison with the last masked frame. Interrupted actions lose their pending approval. Android may already have accepted a gesture when the interruption arrives.

Live pauses microphone streaming and frame uploads for sensitive approvals. Only a button on the current local prompt can approve an action. The confirmation policy depends on labels and the model's risk assessment, so it can miss sensitive controls. Screen content and tool results are untrusted data. `LiveMemory` retains a short in-memory brief during connection rotation. It grants no permission to repeat a write. Real microphone, wake accuracy, interruptions, data use and provider access require a physical-device trial.

## Document editing

Use `insert_text` for a focused document cursor after `get_screen`. Show the proposed paragraphs in the local approval UI, then compare the target again. On Android 13+ the editor connection can commit text directly. A plain Android editor can expose a single editable node for the compatibility path. Keep Enter, submission, a whole-field replacement, and a Workspace append separate. On uncertainty ask the user to inspect the result before any new request.

## Control, permission tiers and browser reliability

`ActionPolicy.assess` returns a `PolicyDecision` with a risk tier instead of a bare allow/confirm/block:

| Tier | Examples | Behaviour |
|---|---|---|
| Auto | scroll, ordinary taps, back/home/recents, typing in non-sensitive fields | runs immediately |
| Notify | app launch, opening a URL, pressing Enter in a browser address bar | runs, and the summary appears in the transcript |
| Confirm | sending, calling, posting, deleting, financial form entry, coordinate taps | one-time yes/no bound to this exact action and screen, with a 60-second timeout that defaults to no |
| UserOnly | final payment or transfer, password fields, Android consent/install dialogs, unlocking | reserved for the user |

Confirmation text names the app, the action, the target label and, for typing, the exact text or URL. Approval is not remembered across actions; changing the screen or timing out cancels it.

Target verification no longer compares the whole tree token. The action's target is remapped into the fresh observation by identity (label, role, viewId, bounds, password state) after an exact ID match. A dynamic browser page can repaint around the target without invalidating it, while a moved, replaced or ambiguous target is still rejected.

Browser work is more reliable through three additions: browser-aware capture (220 nodes, interactive/link/input nodes first, address-bar text retained, a browser note), a scroll chain (target, nearest scrollable ancestor, `ACTION_SCROLL_*`, then a content-area swipe gesture), and `press_enter` plus `open_url` so address bars and forms can be submitted without hunting for a tiny button. Live sessions additionally expose `read_browser`, which returns the address bar, title and visible page text in reading order, and require a fresh `get_screen` before acting on browser text. Settle time is action-specific (scroll 320 ms, tap 450 ms, Enter 800 ms, launch/URL 1000 ms) and still replaced by an accessibility event when one arrives.
