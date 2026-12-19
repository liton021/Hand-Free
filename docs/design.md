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

## Three roles and the assistant bubble

Settings use a persistent three-part role selector: কাজ ও উত্তর, ভিশন, কণ্ঠ. Each role opens one focused form, retaining edits when switching. Google is the initial provider in all roles; an OpenAI-compatible option changes the endpoint/model defaults. Shared-key reuse is explicit and restricted to the same provider and URL. Vision routing is explained where it is chosen; TTS explains that it voices the main model's words and is optional. Replies are visual by default: the caption, activity and notification show the answer without waiting for speech; confirmations still speak a short approval prompt using device TTS unless cloud voice is enabled.

Outside the activity, one 56dp acoustic icon is the assistant's physical anchor. It can be dragged to avoid a target. Its state color matches listening/thinking (blue), speaking (iris), paused (slate), and confirmation (muted amber). Opening it reveals a short current caption and controls for listening again, pausing, confirming, and ending. No decorative animation runs on top of other apps. The original always-expanded stop panel was replaced by this compact icon so the phone's own UI remains readable. Confirmation expands it automatically. Hide it briefly during screenshot capture and gesture dispatch.

## Gemini Live voice mode

Settings keeps the classic three-role form and adds an explicit voice-engine choice: আলাদা STT/TTS (the default Classic path) or Gemini Live (experimental). Live is opt-in. One Google Live WebSocket handles direct microphone audio input, spoken 24 kHz output, low-rate change-gated masked screen frames, and manual tool calls (`perform_action`, `get_screen`) executed locally one step at a time through the same `ActionPolicy`. Classic vision and speech roles remain available for classic mode and are skipped by validation while Live is active. The disclosure and Live settings copy state that continuous microphone audio and change-gated masked screen frames go to Google while a Live session is active and stop when the session is paused or stopped; password regions and Hand Free's own screen stay excluded.

The Live UI reuses the same phases, bubble, confirmation controls and notification. Manual tool responses preserve the one-action-per-fresh-observation rule, and screen text, frames and tool results remain untrusted data. Sensitive actions still pause for explicit approval, which can be given through the overlay/home buttons or a final "হ্যাঁ/না" transcript. Session continuity lives in a compact `LiveMemory` handoff brief (goal, foreground app, recent actions and turns, pending confirmation) included when a fresh connection starts after context-budget, GoAway, inactivity or network rotation. The client rotates proactively at 80% of the configured budget while server compression and resumption handles are best-effort; audio is never replayed during rotation. Real microphone/AEC/barge-in behavior, frame bandwidth and real Gemini Live provider responses require physical-device testing and are not covered by CI.

## Speed architecture adapted from desktop agents

The Android path has a fast lane before the planner: exact global navigation, common scrolls and an installed app launch resolved to a unique package are handled locally through the same action policy. Global navigation and app launch check lock and system-consent state without walking the full UI tree first. At end-of-speech, an exact global command that remained stable across partial results may start before the final transcript; multi-step, app-launch and ambiguous phrases wait for the final result. Provider adapters stream text so captions update immediately, while Android actions are dispatched only after the provider reports a complete turn with a valid finish reason. Malformed or truncated turns are rejected. Accessibility events wake the next observation after a short debounce, with a timeout fallback for apps that emit no useful event; every screen-targeted action still requires a fresh matching token and every task returns to the planner for verification.
