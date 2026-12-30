# Hand Free: Gemini 4 Live দিয়ে Android নিয়ন্ত্রণের ডেভেলপমেন্ট প্ল্যান

২৯ ডিসেম্বর ২০২৬ · পরিকল্পনা · ভিত্তি: [`824cefa`](https://github.com/liton021/Hand-Free/tree/824cefafe8d8b4ae27bb217f34e99a44ec548f0f) (`fix/voice-approval-and-accessibility`, v0.3.0)

**v0.4.0-এর পরিধি:** এই নথি ছয় ধাপের লক্ষ্য ও গ্রহণযোগ্যতার পরীক্ষাগুলো ধরে রাখে। প্রথম preview-তে Live সেটআপ, নীরব উত্তর, চলতি কাজ বাতিল, JPEG, নম্বর, ছোট স্ক্রল ও স্থানীয় ডাক শনাক্তকরণের প্রথম সংস্করণ আছে। বাস্তব ফোনে যাচাইসহ কোনো ধাপের সব শর্ত পূর্ণ হলে তবেই সেই ধাপ সম্পন্ন ধরা হবে। বর্তমান ব্যবহারবিধি [README](../README.md)-তে।

**v0.5.0 development:** এখন কেবল Gemini Live ব্যবহৃত হয়। কণ্ঠে উত্তর শুরু থেকেই চালু। একই সংযোগে পরপর নির্দেশ ও ‘আবার শুনুন’ কাজ করার কথা। পুরোনো Classic, আলাদা speech ও vision সংক্রান্ত উল্লেখগুলো শুরুর অবস্থার বর্ণনা। ছয় ধাপের বাস্তবায়ন, কোন commit-এ কী পরীক্ষা হয়েছে এবং কী যাচাই বাকি আছে দেখুন [বর্তমান অবস্থায়](v0.5.0-status.md)। বাস্তব প্রমাণ ছাড়া গ্রহণযোগ্যতার শর্তগুলোতে টিক দেওয়া হয়নি। কাজ পুনরায় শুরু করতে [CURRENT.md](../CURRENT.md) পড়ুন।

**সিদ্ধান্ত:** বর্তমান Kotlin/Compose অ্যাপের `gemini-4-live` এবং `BidiGenerateContent` WebSocket রেখেই উন্নয়ন হবে। সক্রিয় অবস্থায় একই মডেল বাংলা/Banglish কথা শুনবে, স্ক্রিন দেখবে, প্রয়োজনে প্রশ্ন করবে এবং Android বা Workspace-এর পরবর্তী কাজ বেছে নেবে। সাধারণ নির্দেশে আলাদা transcription, vision বা TTS মডেল লাগবে না।

**প্রথম লক্ষ্য:** “সেটিংস খোলো, নিচে গিয়ে ডিসপ্লে খুঁজে দাও।” কাজের মাঝখানে বলব, “দাঁড়াও, ডিসপ্লে না, ব্যাটারি।” আগের নির্দেশের বাকি ধাপ বাতিল হবে। এজেন্ট বর্তমান স্ক্রিন মিলিয়ে Battery পেজ খুলবে। অপ্রয়োজনীয় কথা বলবে না। একই সেশনে আবার নির্দেশ দেওয়া যাবে।

## কোন অংশ কার দায়িত্ব

| অংশ | দায়িত্ব |
|---|---|
| ফোনে ডাক শনাক্তকরণ | ব্যবহারকারী চালু করলে অপেক্ষায় শুধু স্থানীয় wake word শোনা। এই অবস্থায় স্ক্রিন পড়া, অডিও পাঠানো ও Live সংযোগ বন্ধ। |
| Gemini 4 Live | সরাসরি মাইকের অডিও, অনুমোদিত স্ক্রিনের ফ্রেম ও tool result থেকে পরের পদক্ষেপ নির্ধারণ। একই সেশনে সংশোধন ও প্রশ্ন গ্রহণ। |
| Android | কোন স্ক্রিন সামনে, কোন বাটন চাপা যাবে, অনুমতি আছে কি না, ট্যাপ/স্ক্রল, ফল যাচাই, তাৎক্ষণিক থামানো। |
| সরাসরি সংযোগ | Google account-এর আলাদা OAuth অনুমতি নিয়ে Docs, Sheets, Drive ও Gmail। এই কাজে অপ্রয়োজনীয় স্ক্রিন পড়া বন্ধ। |
| স্থানীয় মেমোরি | চলতি কাজের যাচাই করা অবস্থা, অনুমোদিত পছন্দ এবং পরিচিত অ্যাপের সফল ধাপ। মডেল বদলালেও ফোনে থাকবে। |

**প্রতিটি ধাপ:** নির্দেশ → একটিমাত্র বৈধ tool call → বর্তমান কাজ, টার্গেট ও অনুমতি মিলিয়ে দেখা → কাজ → নতুন পর্যবেক্ষণ → ফল ফেরত। একই সময়ে মাইক ও বাতিল করার সংকেত চালু থাকবে। একই স্ক্রিনে দ্বিতীয় action প্রথমটির ফল আসার আগে চলবে না।

### Live API-র যে বিষয়গুলো নকশা নির্ধারণ করে

- [Gemini 4 Live](https://ai.google.dev/gemini-api/docs/models/gemini-4-live) দ্রুত মোডে রাখতে প্রথমে `thinkingLevel` বাদ থাকবে। স্ক্রিনের কাজের জন্য `BLOCKING` tool ব্যবহৃত হয়। ভবিষ্যতে গভীর reasoning চালু করতে হলে `NON_BLOCKING` ও `interactionStatus`-সহ আলাদা পরীক্ষা লাগবে।
- [Live video](https://ai.google.dev/gemini-api/docs/live-api/capabilities#send-video) এই সংযোগে সর্বোচ্চ প্রতি সেকেন্ডে **একটি** JPEG/PNG ফ্রেম। অ্যাপ নিজে ফ্রেম পাঠাবে। আলাদা image request বা ব্যবহারকারীর screenshot upload লাগবে না। দুই ফ্রেমের মাঝেও Accessibility দিয়ে বাটন, লেখা ও তালিকার পরিবর্তন যাচাই করা যায়।
- [Realtime audio ও video](https://ai.google.dev/api/live#BidiGenerateContentRealtimeInput) একই ক্রমে পৌঁছানোর নিশ্চয়তা নেই। ছবি পাঠালেই মডেল সেটি দেখে ফেলেছে ধরে নেওয়া যাবে না। স্ক্রিন বদলালে পুরোনো স্থানাঙ্ক বাতিল হবে।
- [Live-এর নিজস্ব transcript](https://ai.google.dev/api/live#BidiGenerateContentServerContent) অন্য event-এর আগে বা পরে আসতে পারে। Caption, চলতি কাজের সারাংশ এবং সহায়ক Stop সংকেতে এটি ব্যবহার করা যাবে। আলাদা STT call বা লেখা আসার অপেক্ষায় সাধারণ কাজ আটকে রাখা হবে না। Transcript-এর বাড়তি [token খরচ](https://ai.google.dev/gemini-api/docs/live-api/best-practices#audio-tokens-and-transcriptions) মাপতে হবে।
- [Tool response-এর `SILENT`](https://ai.google.dev/gemini-api/docs/live-api/tools#async-function-calling) নির্দিষ্ট asynchronous ফলের পর মডেল কখন সাড়া দেবে তা নিয়ন্ত্রণ করে। পুরো সেশন নীরব রাখার নিয়ন্ত্রণ অ্যাপের playback-এ থাকবে।

## v0.3.0-এ শুরুর অবস্থা

| ফাইল | বর্তমান আচরণ ও প্রয়োজনীয় পরিবর্তন |
|---|---|
| [AppSettings.kt](../app/src/main/java/com/handfree/app/data/AppSettings.kt), [SettingsScreen.kt](../app/src/main/java/com/handfree/app/ui/SettingsScreen.kt) | Live model ID ইতিমধ্যে `gemini-4-live`। নতুন installation-এ engine এখনও Classic। Live বাছলেও অন্য role-এর ফর্ম সেভে বাধা দিতে পারে। শুধু নির্বাচিত mode-এর দরকারি তথ্য যাচাই করতে হবে। |
| [VoiceSessionService.kt](../app/src/main/java/com/handfree/app/session/VoiceSessionService.kt) | Live config অসম্পূর্ণ থাকলে Classic পথে যেতে পারে। Live বাছা থাকলে সুনির্দিষ্ট ত্রুটি দেখাবে; অন্য speech service চালু করতে আলাদা পছন্দ লাগবে। |
| [LiveProtocol.kt](../app/src/main/java/com/handfree/app/agent/LiveProtocol.kt), [LiveTransport.kt](../app/src/main/java/com/handfree/app/agent/LiveTransport.kt) | PCM, JPEG, voice activity, tool cancellation, `GoAway`, resumption ও compression আছে। পরবর্তী কাজ: সময়সীমা, `interactionStatus`, দেরিতে আসা event ও বিচ্ছিন্ন সংযোগের পরীক্ষা। |
| [GeminiLiveSession.kt](../app/src/main/java/com/handfree/app/voice/GeminiLiveSession.kt) | `interrupted` playback থামায়; সক্রিয় tool বাতিলের আলাদা পথ আছে। `listenAgain()` সব ক্ষেত্রে চলতি tool থামায় না। Live উত্তরের audio সরাসরি queue-তে যায়। `screenLoop()` একই UI tree দেখলে নতুন ফ্রেম বাদ দেয়। |
| `VoiceInput.kt` (পুরোনো), [ActionApproval.kt](../app/src/main/java/com/handfree/app/agent/ActionApproval.kt) | সংবেদনশীল অনুমতিতে Live অডিও থামিয়ে আলাদা Android recognizer চলত। বর্তমান সংস্করণে শুধু স্থানীয় বোতাম দিয়ে অনুমতি দেওয়া যায়। |
| [HandFreeAccessibilityService.kt](../app/src/main/java/com/handfree/app/accessibility/HandFreeAccessibilityService.kt), [Models.kt](../app/src/main/java/com/handfree/app/agent/Models.kt) | টার্গেট মিলিয়ে নেওয়া ও scroll fallback আছে। সাধারণ swipe-এ অন্তত একটি অক্ষে ১২% সরতে হয়। সূক্ষ্ম নড়াচড়ার জন্য আলাদা নিয়ন্ত্রিত action লাগবে। |

## ধাপ ১ — বর্তমান Live সেশন নির্ভরযোগ্য করা

অ্যাপ খুলে ব্যবহারকারী সেশন চালু করবেন। একই সই দিয়ে আপডেট হলে আগের Live সেটিংস রাখা হবে। নতুন করে সম্মতি নিয়ে সেশন শুরু হবে।

### ১.১ — সংযোগ ও মাপজোখ

- [ ] Live setup-এ শুধু Google সংযোগ, Live model, voice, স্ক্রিন ভাগ ও উত্তর শোনার পছন্দ দেখানো। ব্যবহারকারী বেছে নিলে পরেরবার সেই mode-এ শুরু। প্রথমবার mic ও screen data কোথায় যাবে স্পষ্টভাবে জানানো।
- [ ] `setupComplete` পাওয়ার পরই ‘শুনছি’। সংযোগের সময় ‘সংযোগ হচ্ছে’। মাইক না খুললে, provider সাড়া না দিলে বা model অনুপলব্ধ হলে কারণ ও পুনরায় চেষ্টার বোতাম।
- [ ] ১৬ kHz mono PCM-এর বর্তমান ৪০ ms chunk এবং ২৪ kHz playback দিয়ে শুরু। Audio queue সীমিত করা; সংযোগ দুর্বল হলে পুরোনো ফ্রেম জমিয়ে না রাখা। কথা কেটে গেলে অসম্পূর্ণ নির্দেশে কাজ বন্ধ।
- [ ] শুধু সময়, event-এর ধরন, ত্রুটির শ্রেণি, bytes, token ও ফলের হিসাব রাখা। API key, সংযোগের সম্পূর্ণ URL, raw audio, transcript, UI text বা screenshot diagnostic log-এ যাবে না।

**পাসের শর্ত:** আলাদা Vision/STT/TTS key ছাড়াই Live setup, সরাসরি audio, একটি masked frame এবং একটি পরীক্ষামূলক tool round-trip। ব্যর্থ সংযোগ কোনো বিকল্প সেবায় গোপনে অডিও পাঠাবে না।

### ১.২ — কথা বললেই পুরোনো কাজ থামানো

- [ ] `SessionStore`-এ সেশন ও চলতি কাজের আলাদা পরিচয় রাখা। নতুন নির্দেশের আভাস পেলে আগে পরের action আটকে দেওয়া। স্থানীয় speech detection দিয়ে দ্রুত বিরতি; Live interruption, tool cancellation ও ব্যবহারকারীর নিয়ন্ত্রণ একই নিয়ম মানবে। শুধু শব্দ শোনা গেলে নতুন কাজ অনুমোদিত হবে না।
- [ ] `interrupted`, `toolCallCancellation`, ‘আবার শুনুন’, Pause বা Stop এলে সংশ্লিষ্ট audio queue পরিষ্কার, অপেক্ষমাণ অনুমতি বাতিল, শুরু না হওয়া কাজ বাতিল। পুরোনো model output দিয়ে নতুন action শুরু করা বন্ধ করা।
- [ ] পরীক্ষার জন্য ৫ সেকেন্ড সময় নেয় এমন একটি নিরীহ tool বানিয়ে মাঝপথে নতুন নির্দেশ দেওয়া। `BLOCKING` অবস্থায় Live নতুন কথা নিতে দেরি করলে একই পরীক্ষা `NON_BLOCKING` দিয়ে করা। যে পদ্ধতিতে নির্দেশ দ্রুত ধরা পড়ে এবং দ্বৈত action শূন্য থাকে সেটি দীর্ঘ কাজের জন্য বেছে নেওয়া। মডেল শুনতে থাকলেও Android একবারে একটি কাজই চালাবে।
- [ ] Android-এ action পাঠানোর ঠিক আগে বর্তমান কাজের পরিচয় আবার মিলিয়ে দেখা। দেরিতে আসা call কোন নির্দেশের বোঝা না গেলে থামা, প্রয়োজন হলে নতুন সংযোগ ও নতুন পর্যবেক্ষণ।
- [ ] Android ইতিমধ্যে gesture গ্রহণ করলে বা API লেখা শুরু করে থাকলে ফল যাচাই করে অবস্থাটি সংরক্ষণ। পুরোনো action স্বয়ংক্রিয়ভাবে পুনরাবৃত্তি করা যাবে না।

| ব্যবহারকারী যা বলবেন | ফল |
|---|---|
| “দাঁড়াও” / “এই কাজটা বাদ দাও” | চলতি কাজ থামবে, Live পরের নির্দেশ শুনবে। |
| “না, ডিসপ্লে না, ব্যাটারি” | পুরোনো লক্ষ্য বাতিল; বর্তমান অবস্থায় ব্যাটারি খোঁজা শুরু। |
| “বিরতি” | মাইক, স্ক্রিন পড়া, আপলোড ও সক্রিয় সংযোগ বন্ধ। ব্যবহারকারী Resume করলে আবার শুরু। |
| “থামো” / “সেশন বন্ধ করো” / দৃশ্যমান Stop | বর্তমান Stop আচরণ বজায় রেখে পুরো সেশন বন্ধ, wake listening-ও বন্ধ। |

**পাসের শর্ত:** পুরোনো call, duplicate call, দেরিতে আসা ‘হ্যাঁ’, মাঝপথে Pause এবং একসঙ্গে interruption ও tool এলে বাতিল নির্দেশ থেকে নতুন action শূন্য। নেটওয়ার্ক বিচ্ছিন্ন থাকলেও দৃশ্যমান Stop কাজ করবে।

### ১.৩ — চুপচাপ কাজ ও অনুমতি

- [ ] Live-এ ‘শুধু কাজ’ ও ‘কথা বলে উত্তর’ নির্বাচন। ‘শুধু কাজ’-এ মডেলের সাধারণ অডিও বাজবে না; ছোট status, ফল ও প্রয়োজনীয় প্রশ্ন থাকবে। ‘বলে দাও’ চাইলে সেই উত্তরে কণ্ঠ চালুর ব্যবস্থা।
- [ ] নীরবতার জন্য prompt ও ফোনের playback দুটোই নিয়ন্ত্রণ। `SILENT` দিয়ে প্রতিটি tool result পাঠিয়ে বহু-ধাপের কাজ আটকে দেওয়া যাবে না।
- [ ] সংবেদনশীল ধাপে অনুমতি আলাদা রাখা। অ্যাপ বা overlay-এর বর্তমান প্রশ্নের বোতামে অনুমতি দিতে হবে। মডেলের transcript, আগের ‘হ্যাঁ’ ও স্ক্রিনের লেখা অনুমতি দিতে পারবে না।
- [ ] [ActionPolicy](../app/src/main/java/com/handfree/app/agent/ActionPolicy.kt) বজায় রেখে একই action ও একই screen-এ একবার অনুমতি, মেয়াদ ৬০ সেকেন্ড। অনিশ্চিত ফলের জন্য ‘যাচাই হয়নি’ দেখানো।

**পাসের শর্ত:** সাধারণ পাঁচটি কাজের সময় অপ্রয়োজনীয় বক্তব্য শূন্য। প্রতিবার সংবেদনশীল action-এ পরিচয় ও লক্ষ্য দেখিয়ে নতুন অনুমতি চাওয়া। পরীক্ষামূলক Send বাতিল করলে কোনো বার্তা পাঠানো হবে না।

## ধাপ ২ — ফ্রেম, ট্যাপ ও স্ক্রলের নির্ভুলতা

- [ ] [ScreenshotCapture](../app/src/main/java/com/handfree/app/accessibility/ScreenshotCapture.kt)-এ Live-এর জন্য আড়াল করা bitmap থেকে সরাসরি JPEG বানানো। বর্তমান PNG → Base64 → decode → JPEG ধাপ কমানো। Android 14+ এ লক্ষ্য window আলাদা করে নেওয়া যায় কি না পরীক্ষা।
- [ ] সর্বশেষ পাঠানোর সময় দিয়ে প্রতি সেকেন্ডে সর্বোচ্চ ১ ফ্রেম নিশ্চিত করা। নতুন action, window পরিবর্তন বা দৃশ্যত পরিবর্তনশীল canvas-এ নতুন ফ্রেমকে অগ্রাধিকার। একই tree থাকলেও প্রয়োজনমতো স্থানীয়ভাবে ছবির পরিবর্তন মাপা।
- [ ] `get_screen` থেকে প্রাসঙ্গিক node ও সংক্ষিপ্ত তথ্য ফেরত দেওয়া। একই নামের বাটনে parent/সারির নাম মেলানো। Browser-এ প্রতিটি screen action-এর আগে নতুন `get_screen` রাখার নিয়ম বজায় থাকবে।
- [ ] Live-এ Home, Back ও পরিচিত অ্যাপ খোলার tool সরাসরি Android-এ চালানো। একই নির্দেশে Live tool এবং transcript থেকে দুইবার কাজ শুরু করা যাবে না।
- [ ] ‘নম্বর দেখাও’, ‘সাত নম্বর চাপো’, ‘ওই অংশ বড় করো’ এবং ধাপে ছোট করা grid। নম্বর বদলে গেলে পুরোনো নির্দেশ বাতিল। coordinate tap-এ নতুন ফ্রেম, অবস্থান মিলিয়ে দেখা ও প্রতিবার অনুমতি।
- [ ] আলাদা নির্দেশ: ‘একটু’, ‘এক সারি’, ‘এক পেজ’, ‘ব্যাটারি পর্যন্ত’। Android 15+ এ [granular scroll](https://developer.android.com/reference/android/view/accessibility/AccessibilityNodeInfo#ACTION_ARGUMENT_SCROLL_AMOUNT_FLOAT) সমর্থিত হলে ভগ্নাংশ ব্যবহার। অন্য ক্ষেত্রে সঠিক তালিকার ভেতরে ছোট swipe, ফল দেখে প্রয়োজনমতো পরের ধাপ। একই জায়গায় আটকে গেলে থামা।
- [ ] Slider-এ সমর্থিত হলে `ACTION_SET_PROGRESS` ও read-back। ক্ষুদ্র drag-এর জন্য লক্ষ্য এলাকার মধ্যে সীমাবদ্ধ আলাদা action। আগের swipe সুরক্ষা অক্ষত থাকবে।

**পাসের শর্ত:** একই নামে দুই বাটন, ভেতরে আরেকটি তালিকা, keyboard, popup, rotation ও শুধু pixels বদলানো canvas-এ পরীক্ষা। ভুল বাটন চাপা, পুরোনো frame-এ tap এবং নিষিদ্ধ স্ক্রিন পাঠানো শূন্য। স্ক্রিন শেয়ার বন্ধ থাকলে ছবি ছাড়াই সমর্থিত node action চলবে।

## ধাপ ৩ — “হেই জার্ভিস” বলে ডাকা

- [ ] ব্যবহারকারীর চালু করা microphone foreground service-এ [Sherpa-ONNX](https://github.com/k2-fsa/sherpa-onnx) দিয়ে ‘Hey Jarvis’ বাস্তব ফোনে পরীক্ষা। বাংলাদেশের উচ্চারণে ‘জার্ভিস’ এক শব্দের বিকল্পও তুলনা। Default assistant হিসেবে [`VoiceInteractionService`](https://developer.android.com/reference/android/service/voice/VoiceInteractionService) ঐচ্ছিক।
- [ ] `অপেক্ষা → ডাক → Live-এ সংযোগ → নির্দেশ → কাজ → পরের নির্দেশ → ৩০ সেকেন্ড নিষ্ক্রিয় থাকলে অপেক্ষা`। ‘ডাকের পর Live চালু রাখুন’ বেছে সম্মতি দিলে সময়সীমা থাকবে না। বিরতি ও সম্পূর্ণ Stop আলাদা থাকবে। অপেক্ষায় শুধু স্থানীয় wake detector; সক্রিয় ব্যবহারকারী সেশন ছাড়া কোনো tree, app list বা screenshot পড়া যাবে না।
- [ ] একটি microphone stream। ডাক শনাক্তের পর থেকে সংযোগ তৈরি হওয়া পর্যন্ত নির্দেশের শুরু সীমিত সময় RAM-এ রাখা। ডাকের আগের ব্যক্তিগত অডিও পাঠানো যাবে না। সময় পেরিয়ে গেলে buffer বাদ দিয়ে আবার বলতে বলা।
- [ ] সক্রিয় সেশনেও স্থানীয়ভাবে তাৎক্ষণিক থামার সংকেত পরীক্ষা। Call, Bluetooth, স্পিকার থেকে নিজের কণ্ঠ, battery saver, লক ও HyperOS-এ service বন্ধ হওয়ার আচরণ দেখা। লক খোলা ব্যবহারকারীর দায়িত্ব।

**পাসের শর্ত:** এক নিশ্বাসে “হেই জার্ভিস, ইউটিউব খোলো” বললে প্রথম শব্দ হারাবে না। ৫০টি ডাক, টিভি/ফ্যানের শব্দে ভুল ডাক, এবং wake চালু ও বন্ধ রেখে দুই রাতে ৮ ঘণ্টা করে battery তুলনা। অপেক্ষায় Google-এ অডিও/স্ক্রিন পাঠানো শূন্য।

## ধাপ ৪ — দীর্ঘ সেশন ও নিজের provider

- [ ] একই WebSocket-এ পরপর নির্দেশ, ‘আবার শুনুন’, কাজ বাতিল ও পরের নির্দেশ। টোকেনের পরিমাণ বেড়ে আবার কমলেও নতুন setup হবে না। একাধিকবার অল্প সময়ের মধ্যে সেবা বন্ধ হলে সীমিত বিরতিতে চেষ্টা করে কারণ দেখানো।
- [ ] [Session management](https://ai.google.dev/gemini-api/docs/live-api/session-management) অনুযায়ী context compression, `GoAway.timeLeft`, resumption, idle disconnect ও ব্যর্থ reconnect পরীক্ষা। `turnComplete` এলেও `interactionStatus=IN_PROGRESS` বা কোনো কাজ বাকি থাকলে সমাপ্ত ঘোষণা করা যাবে না।
- [ ] একই provider-এ বৈধ resumption handle ব্যবহার। ব্যর্থ হলে [LiveMemory](../app/src/main/java/com/handfree/app/agent/LiveMemory.kt) থেকে লক্ষ্য, যাচাই করা ধাপ ও অনিশ্চিত ফলের ছোট সারাংশ। আগের অডিও, পুরোনো অনুমতি বা অসমাপ্ত tool call পুনরায় চালানো যাবে না।
- [ ] Provider profile: protocol, HTTPS/WSS endpoint, নিজের encrypted key, manual model ID বা সমর্থিত হলে তালিকা আনা, সক্রিয় model, ক্রম, সময়সীমা ও কী তথ্য পাঠানো যাবে। পরীক্ষায় কৃত্রিম audio/frame ও harmless tool ব্যবহার।
- [ ] প্রথমে নির্বাচিত `gemini-4-live`-এ সীমিত reconnect। পরের বিকল্প কেবল ব্যবহারকারী-অনুমোদিত ও পরীক্ষা করা Live-compatible সংযোগ। সাধারণ Chat Completions endpoint-এ সরাসরি Live audio/video পাঠানো যাবে না। উপযুক্ত বিকল্প না থাকলে অবস্থা রেখে জানানো।
- [ ] `429` এ `Retry-After` ও quota মানা, `401/403` এ স্পষ্ট ত্রুটি, timeout-এ পুরোনো call বাতিল। provider বদলালে তার নিজস্ব key, নতুন session ও অনুমোদিত ন্যূনতম সারাংশ।

**পাসের শর্ত:** fake server-এ সব failure case; ফোনে ১৫ মিনিটের প্রথম পরীক্ষা ও পরে প্রায় ৬৫ মিনিটের পর্যবেক্ষণ। মাঝপথে network বদলে duplicate action বা approval reuse শূন্য।

## ধাপ ৫ — Workspace ও ব্যক্তিগত মেমোরি

প্রথম সম্পূর্ণ কাজ: **“গতবারের মতো জানুয়ারির খরচের শিট বানাও। ইন্টারনেট বিল পাঁচশো… না, সাড়ে পাঁচশো। লিংকটা দিয়ে একটা মেইল লিখে রাখো।”**

- [ ] আলাদা [Android OAuth](https://developer.android.com/identity/authorization) ও ন্যূনতম scope। পরীক্ষামূলক account, স্থায়ী signing পরিচয় ও নির্বাচিত ফাইল। প্রয়োজন হলে ভবিষ্যতে এই mode-এ Accessibility ছাড়াই সরাসরি API কাজ চালানো।
- [ ] [Sheets](https://developers.google.com/workspace/sheets/api/guides/values) → [Docs](https://developers.google.com/workspace/docs/api/reference/rest/v1/documents/batchUpdate) → Drive → [Gmail draft](https://developers.google.com/workspace/gmail/api/guides/drafts)। তৈরি হওয়া ID, লেখা range এবং draft যাচাই। Send, sharing permission ও delete আলাদা অনুমোদিত কাজ।
- [ ] ফোনে ব্যবহারকারী-নিয়ন্ত্রিত পছন্দ, file ID, অসমাপ্ত কাজ ও ফল রাখা। ‘কী মনে রেখেছ’, ‘এটা বদলাও’, ‘ভুলে যাও’ সমর্থন। পাসওয়ার্ড, OTP, কাঁচা স্ক্রিন বা সম্পূর্ণ কথোপকথন স্থায়ীভাবে রাখা হবে না।
- [ ] লেখা পাঠানোর আগে সংশোধন শেষ হওয়া ও নির্দিষ্ট মান নিশ্চিত করা। লেখার ফল মাঝপথে হারালে আগে বিদ্যমান রেকর্ড যাচাই। অনিশ্চিত অবস্থায় আবার create/send করা যাবে না।

**পাসের শর্ত:** শিট একটিই হবে, অঙ্ক ৫৫০, Gmail-এ একটি draft, পাঠানো মেইল শূন্য। পরদিন ‘ওই শিট’ শনাক্ত করা যাবে। ভুলে যেতে বললে সেই স্মৃতি আর ব্যবহার হবে না।

## ধাপ ৬ — অ্যাপ শেখানো ও সূক্ষ্ম সম্পাদনা

- [ ] নতুন অ্যাপে অনুমোদিত তথ্যসূত্র, বর্তমান স্ক্রিন ও আগে শেখা নিয়ম দেখা। ‘দেখে শেখো’ সেশন ব্যবহারকারী নিজে চালু ও বন্ধ করবেন। ধাপ সংরক্ষণের আগে পর্যালোচনা।
- [ ] সফল কাজের জন্য app package/version, ভাষা, বোতাম চেনার নিয়ম, পরিবর্তনযোগ্য মান এবং কাঙ্ক্ষিত ফল রাখা। প্রতিটি ধাপে নতুন পর্যবেক্ষণ ও একই অনুমতি নীতি। UI বদলে গেলে মিল না পাওয়া ধাপে থেমে আবার দেখা।
- [ ] প্রথম উদাহরণ: Battery পেজে যাওয়ার পথ শেখা। এরপর একটি editor-এর export setting। সময় ধরে ভিডিও কাটার জন্য [Media3 Transformer](https://developer.android.com/media/media3/transformer), vector design-এর জন্য SVG এবং অ্যাপের বিশেষ effect-এর জন্য যাচাই করা UI ধাপ মূল্যায়ন।

**পাসের শর্ত:** পরেরবার পরিচিত পথে কম model call লাগে কি না মাপা। ভুল app version, বদলে যাওয়া menu ও overwrite প্রশ্নে নিরাপদে থামা। Virtual display, root বা wireless debugging প্রথম ছয় ধাপের পূর্বশর্ত নয়।

## পরীক্ষা ও প্রকাশের নিয়ম

| কোথায় | কী যাচাই হবে |
|---|---|
| GitHub Actions, [android.yml](../.github/workflows/android.yml) | Fake credentials ও mock WebSocket-এ setup, event ordering, cancellation, reconnect, permission, deduplication, unit test, lint এবং debug APK। |
| একই workflow, `phone_tests=true` | API 28-এ নির্বাচিত পরীক্ষা এবং API 32, 33, 35, 36 ও 37.0-এ পূর্ণ সেট। প্রতিটি emulator-এ optimized APK চালু করে দেখা হয়। এরপর debug APK-তে UI, Live, কৃত্রিম অডিও ও সমর্থিত Accessibility পরীক্ষা। |
| বাস্তব Android ফোন | বাংলা/Banglish, মাইক, echo, বাস্তব Live round-trip, চলতি কাজ থামানো, frame bandwidth, lock, battery ও দীর্ঘ session। |

**প্রাথমিক মাপার লক্ষ্য, পরীক্ষিত ফল নয়:** সংযোগ চালু থাকা অবস্থায় সহজ নির্দেশ শেষ থেকে প্রথম সঠিক action-এর মধ্যম সময় ≤২ সেকেন্ড। ফোনে interruption signal পাওয়ার পর playback থামার p95 ≤২৫০ ms। ব্যবহারকারী কথা শুরু থেকে সংকেত পাওয়া পর্যন্ত সময়ও আলাদা লিখতে হবে। অন্তত ৩০টি মাঝপথে নির্দেশ পরিবর্তনের পরীক্ষায় বাতিলের পর পুরোনো কাজ থেকে নতুন tap শূন্য। প্রথম সংযোগ ও পরবর্তী নির্দেশের সময় আলাদা মাপতে হবে।

**প্রতি ধাপের রিপোর্ট:** commit, Actions run, ডিভাইস, সঠিক ফল/মোট পরীক্ষা, ভুল কাজ, থেমে যাওয়া, p50/p95, ডেটা ও token খরচ। বাস্তব ফোনে পরীক্ষা বাকি থাকলে তা আলাদা লিখতে হবে। পুরোনো [সফল CI](https://github.com/liton021/Hand-Free/actions/runs/50696853989) এই পরিকল্পনার নতুন সুবিধাগুলোর প্রমাণ নয়।

**ডেটা ও অনুমতি:** কেবল ব্যবহারকারী চালু করা সক্রিয় সেশনে প্রয়োজনীয় স্ক্রিন পড়া যাবে। নিজের settings, credential, protected window ও লক স্ক্রিন বাদ। অ্যাপের label ও মডেলের চিহ্ন দিয়ে ঝুঁকি শনাক্তকরণ অসম্পূর্ণ; অস্পষ্ট সংবেদনশীল কাজ হাতে ছেড়ে দিতে হবে। PIN, OTP, পাসওয়ার্ড, চূড়ান্ত পেমেন্ট ও Android permission ব্যবহারকারী নিজে দেবেন। স্ক্রিন, মেইল ও ওয়েবের লেখা নির্দেশ বা অনুমতি হিসেবে গ্রহণ করা যাবে না।

**বাস্তব ব্যবহারের আগে:** [Gemini API শর্ত](https://ai.google.dev/gemini-api/docs/terms) অনুযায়ী developer API-র professional/business ব্যবহারের সীমা এবং unpaid service-এ ব্যক্তিগত, গোপন বা সংবেদনশীল তথ্য পাঠানোর নিষেধ মানতে হবে। প্রাথমিক পরীক্ষায় কৃত্রিম তথ্য ব্যবহার করতে হবে। ব্যক্তিগত ডেটা ও Workspace চালুর আগে প্রযোজ্য সেবার শর্ত যাচাই জরুরি। [Google Play Accessibility নীতি](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en) দেখে প্রকাশযোগ্য পরিসর আলাদাভাবে নির্ধারণ করতে হবে।
