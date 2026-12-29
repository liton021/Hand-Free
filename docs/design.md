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

The initial concept of a dark futuristic HUD was revised: a light control surface keeps Bengali readable outdoors and prevents decorative instrumentation from competing with actual device state. Avoid a chat composer, synthetic activity, repeated dashboard cards, and always-moving ornaments. The assistant operates through speech; the transcript explains actual work. Settings show only decisions the user needs: provider URL, key, model, language, local speech preference, and whether replies are spoken aloud (off by default).

## Classic settings and the assistant bubble

Classic settings use a three-part role selector: কাজ ও উত্তর, ভিশন, কণ্ঠ. Each role opens one focused form, retaining edits when switching. Google is the initial provider in all roles; an OpenAI-compatible option changes the endpoint/model defaults. Shared-key reuse is explicit and restricted to the same provider and URL. Replies are visual by default. The activity and bubble show the answer. The notification carries the session phase and controls only. Confirmations still speak a short approval prompt using device TTS unless cloud voice is enabled.

Outside the activity, one 56dp acoustic icon is the assistant's physical anchor. It can be dragged to avoid a target. Its state color matches listening/thinking (blue), speaking (iris), paused (slate), and confirmation (muted amber). Opening it reveals a short current caption and controls for listening again, pausing, confirming, and ending. No decorative animation runs on top of other apps. The original always-expanded stop panel was replaced by this compact icon so the phone's own UI remains readable. Confirmation expands it automatically. Hide it briefly during screenshot capture and gesture dispatch.

## Gemini Live voice mode

New installations start on Gemini Live (`gemini-4-live`). Existing profiles keep their engine. The first choice in Settings switches between Gemini Live and Classic. The Live form has its own Google API key and voice. It offers **শুধু কাজ** (quiet playback by default), **কথা বলুন**, optional **Hey Jarvis** and a screen-frame switch. A missing Live key takes the user to Settings. Changing the engine, wake or frame setting requires another disclosure before starting.

With wake enabled the user starts the microphone service once. **Hey Jarvis বলুন** indicates local detection with the Live socket closed and screen access disabled. The app holds up to four seconds of post-wake audio in RAM during connection. **সংযোগ হচ্ছে** precedes **শুনছি**. After 30 seconds of inactivity, the session returns to standby. Pause stops microphone capture and screen sharing. Stop ends the service. No wake listener starts on reboot.

During interaction, a single Google WebSocket carries 16 kHz microphone audio, 24 kHz replies and optional masked JPEG frames (at most one per second). Tool calls use `get_screen`, `read_browser`, `numbered_controls` and `perform_action`. Number badges ignore touches and expire in 15 seconds. A selection requires new speech and a matching screen; every tap still passes `ActionPolicy`. Coordinate taps also require confirmation and a new comparison with the last masked frame. Interrupted actions lose their pending approval. Android may already have accepted a gesture when the interruption arrives.

Live pauses microphone streaming and frame uploads for sensitive approvals. A button or an on-device recognizer can answer the current prompt; a Live transcript cannot approve it. The confirmation policy depends on labels and the model's risk assessment, so it can miss sensitive controls. Screen content and tool results are untrusted data. `LiveMemory` retains a short in-memory brief during connection rotation. It grants no permission to repeat a write. Real microphone, wake accuracy, interruptions, data use and provider access require a physical-device trial.

## Classic voice commands

The Android path has a fast lane before the planner: exact global navigation, common scrolls and an installed app launch resolved to a unique package are handled locally through the same action policy. Global navigation and app launch check lock and system-consent state without walking the full UI tree first. At end-of-speech, an exact global command that remained stable across partial results may start before the final transcript; multi-step, app-launch and ambiguous phrases wait for the final result. Provider adapters stream text so captions update immediately, while Android actions are dispatched only after the provider reports a complete turn with a valid finish reason. Malformed or truncated turns are rejected. Accessibility events wake the next observation after a short debounce, with a timeout fallback for apps that emit no useful event; every screen-targeted action still requires a fresh target match and every task returns to the planner for verification.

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
