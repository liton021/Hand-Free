# Hand Free

Android-এর জন্য ভয়েস দিয়ে চালানো AI এজেন্ট। আপনি কাজ বলবেন; এজেন্ট অ্যাপ খুলবে, স্ক্রিন পড়বে, প্রয়োজনে ছবি দেখবে, ট্যাপ/স্ক্রল করবে এবং ফল দেখে পরের ধাপ ঠিক করবে। Kotlin, Jetpack Compose ও native Android Accessibility API দিয়ে তৈরি।

## তিন ধরনের মডেল

| সংযোগ | দায়িত্ব | API |
|---|---|---|
| কাজ ও উত্তর | কথোপকথন, পরিকল্পনা ও ফোনে কাজের সিদ্ধান্ত | Google Gemini native অথবা OpenAI-compatible chat completions + function calling |
| ভিশন | মূল মডেলের প্রশ্ন অনুযায়ী screenshot বর্ণনা, লেখা পড়া ও বাটন খোঁজা | Google Gemini native অথবা image input সমর্থিত OpenAI-compatible chat completions |
| কণ্ঠ (ঐচ্ছিক) | চালু করলে মূল মডেলের লেখা উত্তর অডিওতে রূপ দেওয়া | Google Gemini speech generation অথবা OpenAI-compatible `/audio/speech` |

নতুন ইনস্টলে তিনটি সংযোগই Google। কাজ ও ভিশনের default `gemini-3.8-flash`; কণ্ঠের default `gemini-3.8-flash-tts`, voice `Kore`। Model ID সম্পাদনা করা যাবে। প্রতিটি ভূমিকায় আলাদা provider, base URL, model ও key রাখা যায়। একই provider ও একই base URL হলে মূল মডেলের key reuse করা যায়; ভিন্ন URL-এ key reuse প্রত্যাখ্যান করা হয়। মডেল ও endpoint-এর বাস্তব সমর্থন আপনার সেবার ওপর নির্ভর করে। API key না দিয়েও session শুরু করে local fast commands চালানো যায়; model-নির্ভর নির্দেশের জন্য কাজ ও উত্তর সংযোগ configure করতে হবে।

**ডিফল্টে উত্তর কণ্ঠে শোনানো হয় না।** উত্তর স্ক্রিন, ভাসমান আইকন ও notification-এ দেখা যায়, তাই কাজ শেষে অতিরিক্ত TTS অপেক্ষা করতে হয় না। কণ্ঠে শুনতে চাইলে **মডেল ও কণ্ঠ → কণ্ঠ → উত্তর কণ্ঠে বলুন** চালু করুন; তখন বন্ধ থাকা অবস্থায় কণ্ঠের API key লাগে না। গুরুত্বপূর্ণ কাজের আগে অনুমতি চাওয়ার কথা ফোনের TTS (বা চালু থাকলে নির্বাচিত কণ্ঠ) বলবে।

**উত্তরের বক্তব্য মূল মডেল তৈরি করে। চালু থাকলে TTS মডেল সেই বক্তব্য শোনায়।** ভয়েস ইনপুট চিনতে Android-এর speech recognition ব্যবহার করা হয়; সেটি এই তিনটি output/model সংযোগ থেকে আলাদা।

ভিশনের **স্বয়ংক্রিয়** পদ্ধতিতে মূল মডেলের “ছবি বুঝতে পারে” সেটিং চালু থাকলে সেটিই screenshot পায়। সেটিং বন্ধ থাকলে সহায়ক vision মডেল ছবিটি দেখে মূল মডেলের নির্দিষ্ট প্রশ্নের উত্তর দেয়; মূল মডেল শুধু বর্ণনা পায়। **আলাদা মডেল** বেছে নিলে সব visual প্রশ্ন সহায়ক মডেলে যায়। **বন্ধ** রাখলে Accessibility tree দিয়েই কাজ করে। Google ডিফল্টে নিজের vision ব্যবহার করে, তাই আলাদা vision key প্রয়োজন হয় না।

## Gemini Live ভয়েস মোড (পরীক্ষামূলক)

Settings-এ **ভয়েস ইঞ্জিন → Gemini Live** বেছে নিলে আলাদা speech recognition, TTS ও vision helper না করে একটিই Gemini Live WebSocket সেশন ব্যবহার করা যায়। এই মোডে:

- **কাজ ও উত্তর** সংযোগের Google Gemini provider, default base URL (`https://generativelanguage.googleapis.com/v1beta`) ও API key Live সেশনে ব্যবহৃত হয়। আলাদা ভিশন/কণ্ঠ key লাগে না; Live model ID (default `gemini-4-live`), কণ্ঠ (default `Kore`) ও context budget (default 65000 tokens) বদলানো যায়।
- মাইক্রোফোনের 16 kHz PCM অডিও ধারাবাহিকভাবে Google Live সেশনে যায় এবং মডেলের 24 kHz কণ্ঠ অডিও ফোনে বাজে। কথা শোনা, উত্তর দেওয়া ও স্ক্রিন বোঝা একই সংযোগে হয়; "থামো" ও "বিরতি" ছাড়া নির্দেশ Live মডেলই বোঝে।
- স্ক্রিনের ফ্রেম (Android 11+) কেবল সক্রিয় সেশনে, স্ক্রিন বদলালে এবং নিজের অ্যাপ বা locked screen বাদ দিয়ে ধীর হারে (প্রায় ১ সেকেন্ড অন্তর) JPEG হিসেবে পাঠানো হয়; screenshot-এ password অংশ ঢাকা থাকে। ফ্রেম বন্ধ থাকলে বা Android 8–10-এ `get_screen` tool দিয়ে শুধু Accessibility tree পড়া হয়।
- Live মডেল `perform_action` (একবারে একটি কাজ), `get_screen` ও `read_browser` tool ডাকতে পারে। সংবেদনশীল কাজের হ্যাঁ/না ভাসমান প্যানেলে আসে। সেই সময় Live অডিও থামে; ফোনের TTS প্রশ্নটি বলে এবং সমর্থিত on-device speech recognition উত্তর শোনে। ভাষা প্যাক বা on-device recognition না থাকলে ভাসমান প্যানেলের হ্যাঁ/না বোতাম ব্যবহার করুন।
- Context budget-এর ৮০%-এ পৌঁছালে, server `goAway` পাঠালে বা inactivity/network-এ সংযোগ বন্ধ হলে সেশন নিজে থেকেই আবার শুরু হয়। আগের লক্ষ্য, চলমান অ্যাপ, সাম্প্রতিক কাজ ও কথোপকথন এবং অপেক্ষমাণ অনুমতি একটি সংক্ষিপ্ত handoff brief হিসেবে নতুন সেশনে যায়; অডিও রিপ্লে করা হয় না। Server-side context compression ও session resumption handle-ও চেষ্টা করা হয়।
- বিরতি দিলে বা সেশন থামালে মাইক্রোফোন স্ট্রিম বন্ধ হয়, Live socket বন্ধ হয় এবং স্ক্রিন ফ্রেম পাঠানো বন্ধ থাকে। Live মোডে classic mode-এর local instant commands ও আলাদা cloud TTS ব্যবহার হয় না; configuration অসম্পূর্ণ থাকলে বা মডেল চালু না হলে আগের মতো local fast commands-এ ফিরে যায়।

Live API-র মডেল নাম, কণ্ঠ ও feature support Google account/region অনুযায়ী বদলাতে পারে। CI-তে fake server/key দিয়ে protocol, handoff memory ও rotation policy শুধু unit test হয়; আসল Gemini Live key দিয়ে অডিও, echo cancellation/barge-in, frame bandwidth ও দীর্ঘ সেশন ফোনে যাচাই করতে হবে।

## অন্য অ্যাপে কাজ ও কথা বলা

- বাংলা বা ইংরেজিতে বলুন; মূল মডেল উত্তর ও কাজের ধাপ ঠিক করবে।
- অ্যাপ খোলা, ট্যাপ/লং প্রেস, লেখা বসানো, Enter (`press_enter`), স্ক্রল/সোয়াইপ, ব্যাক, হোম, রিসেন্টস, নোটিফিকেশন ও সরাসরি URL খোলা (`open_url`) সমর্থিত।
- একবারে একটি action; পরের সিদ্ধান্তের আগে নতুন observation। সাধারণ node action-এ app/window, tree path, label, role, view ID, bounds ও target state মিলতে হয়; অন্য অংশ বদলালে target-এর ID পাল্টালেও কাজ চলে। Confirmation ও coordinate action-এ পুরো পর্যবেক্ষণ মেলে।
- `inspect_screen` tool দিয়ে মূল মডেল চাইতে পারে: “এই ছবিতে কী আছে?”, “সার্চ বাটন কোথায়?”। ছবি আগেভাগে বা প্রতিটি ধাপে স্বয়ংক্রিয়ভাবে upload হয় না।
- ছবিতে দেখা কিন্তু UI tree-তে না থাকা target-এর জন্য normalized coordinate tap আছে; এর আগে fresh visual inspection ও ব্যবহারকারীর confirmation লাগে।
- চার স্তরের নীতি: **Auto** (সাধারণ ট্যাপ ও স্ক্রল), **Notify** (অ্যাপ বা URL খোলা, browser address bar-এ Enter), **Confirm** (প্রতিবার মেসেজ পাঠানো বা ফোন করা, মোছা, ব্যাংক/ওয়ালেটে তথ্য পূরণ) এবং **UserOnly** (চূড়ান্ত পেমেন্ট বা টাকা পাঠানো, password/PIN/OTP, Android permission ও APK installation, Hand Free Accessibility access, device admin ও factory reset)। হ্যাঁ/না নির্দিষ্ট action ও screen-এর জন্য একবার কাজে লাগে; ৬০ সেকেন্ডে উত্তর না পেলে কাজ বাতিল হয়।

## ব্রাউজার ও স্ক্রল

- Chrome, Firefox, Brave, Edge, Samsung Internet চেনা হয়: স্ক্রিন পড়ায় ২২০টি node পর্যন্ত যায় এবং clickable/link/input/scrollable element আগে রাখা হয়, তাই দরকারি লিংক truncation-এ হারায় না।
- Scroll করার চেষ্টা ক্রমে: target → নিকটতম scrollable parent → Android forward/backward scroll → নিরাপদ content area-তে swipe gesture।
- Focus করা address bar বা search box-এ `press_enter` (Android 11+ এবং app Enter action দিলেই)। নির্দিষ্ট HTTP(S) পেজে `open_url` দিয়ে যাওয়া যায়; Settings-এ বন্ধ করা যায়।
- Live মোডে `read_browser` পেজের address bar, title ও দৃশ্যমান লেখা দেয়। প্রতিটি on-screen browser action-এর আগে fresh `get_screen` লাগে।
- Action অনুযায়ী settle সময় বদলায় (scroll ছোট, page launch বড়), তাই দ্রুত কাজ দ্রুত এবং ধীর কাজ অসম্পূর্ণ observation ছাড়া হয়।

সেশন শুরু করার পর অন্য অ্যাপে গেলেও microphone foreground service চলে। **ভাসমান আইকন টেনে সরানো যায়**; চাপলে বর্তমান অবস্থা, বলা উত্তর, আবার শুনুন, বিরতি, confirmation ও থামানোর কন্ট্রোল খোলে। **আবার শুনুন** চলমান AI request/কাজ/উত্তর থামিয়ে নতুন নির্দেশ শোনে। Notification-এও আবার শোনা, বিরতি ও থামানোর ব্যবস্থা আছে।

## দ্রুত কাজ করার পথ

Freefall-এর মতো দ্রুত feedback পাওয়ার জন্য Android loop-এ কয়েকটি আলাদা পথ আছে:

- **Instant commands:** `হোমে যাও`, `পেছনে যাও`, `সাম্প্রতিক অ্যাপ দেখাও`, `নোটিফিকেশন দেখাও`, `নিচে স্ক্রল করো`, `উপরে স্ক্রল করো` এবং ইনস্টল করা অ্যাপের পরিষ্কার নাম দিয়ে `open YouTube`/`YouTube খোলো`-এর মতো নির্দেশ model/API-তে না গিয়ে সরাসরি Accessibility দিয়ে চলে। Global navigation ও app launch-এ পুরো UI tree পড়ার আগে lock ও system-consent সুরক্ষা যাচাই হয়; scrollable UI প্রকাশ না করলেও native swipe fallback আছে; app শুধু launchable তালিকায় থাকা হুবহু নাম মিললেই খোলে, না মিললে অনিশ্চিত অনুরোধ planner-এ যায়। একাধিক কাজ জোড়া থাকলে (`নিচে স্ক্রল করো এবং YouTube খুলো`) planner path-এ যায়।
- **Early voice path:** speech recognizer একই partial transcript অন্তত দুইবার দিলে এবং end-of-speech সংকেত এলে কেবল হুবহু global navigation (`go home`, `পেছনে যাও` ইত্যাদি) final transcript-এর আগেই কাজ শুরু করে। দীর্ঘ, app launch বা দ্ব্যর্থক বাক্য partial থেকে চালানো হয় না।
- **Streaming provider path:** Google Gemini `streamGenerateContent` এবং OpenAI-compatible `chat/completions` stream ব্যবহার করে। উত্তর লেখা আসার সঙ্গে সঙ্গে ভাসমান bubble, activity ও notification-এ দেখা যায়। Provider `finishReason` দিয়ে turn সম্পূর্ণ ঘোষণা করার পরেই ঠিক একটি complete `perform_action` tool safety gate-এর মধ্য দিয়ে চালানো হয়; অসম্পূর্ণ বা malformed stream, finishReason ছাড়া tool call এবং একাধিক action সব প্রত্যাখ্যাত হয়। Stream সমর্থন না থাকলে compatibility fallback non-streaming request করে।
- **Event-driven settling:** Android action-এর পর Accessibility event এলে অল্প debounce-এর সঙ্গে পরের observation হয়; event না এলে action অনুযায়ী timeout-এর পর আবার দেখা হয়। `wait` action শেষে সরাসরি নতুন observation নেওয়া হয়।
- **Quiet completion:** উত্তর ডিফল্টে লেখা ও নোটিফিকেশনে থাকে; TTS চালু না থাকলে উত্তর শোনানোর জন্য অপেক্ষা করে microphone আটকে থাকে না। চালু করলে TTS শেষ হওয়া পর্যন্ত অপেক্ষা করে এবং ব্যর্থ হলে সেটিংস অনুযায়ী ফোনের TTS ব্যবহারের চেষ্টা করে।
- **Fresh completion:** action চালানো মানেই কাজ শেষ বলা হয় না। পরের screen observation model-এ ফিরে যায়; model নতুন screen দেখে পরের ধাপ বা সংক্ষিপ্ত উত্তর দেয়।

Desktop Freefall-এর continuous screen stream Android-এ সরাসরি রাখা হয়নি: পুরো display ক্রমাগত capture করলে privacy ও battery cost বেশি হয়। Android সংস্করণ Accessibility event এবং action-bound screenshot ব্যবহার করে; screenshot কেবল model visual প্রশ্ন করলে নেওয়া হয় এবং password/নিজস্ব screen বাদ দেওয়ার নিয়ম থাকে।

কিছুক্ষণ নীরব থাকলে recognition বিরতিতে যায়; সেশন ও আইকন থাকে। আইকন থেকে আবার চালানো যায়। নির্দিষ্ট ১৫ মিনিটের session cutoff নেই। প্রতিটি নির্দেশে ২৪টি ধাপ/তিন মিনিটের সীমা আছে। অ্যাপের activity বন্ধ করলেও সেশন চালু থাকতে পারে; force-stop, Android-এর active-app stop বা OEM battery management সেশন বন্ধ করতে পারে। অ্যাপ বন্ধ অবস্থা বা reboot থেকে নিজে microphone চালু করে না।

## APK ও যাচাই

এই editing workspace-এ project code, test, Gradle বা emulator চালানো হয় না। সব executable validation **GitHub Actions**-এ হয়; এই নিয়ম [AGENTS.md](AGENTS.md)-এও আছে।

[Android workflow](https://github.com/liton021/Hand-Free/actions/workflows/android.yml) `main` push ও pull request-এ unit test, Android lint, debug APK এবং instrumentation APK compile করে। সফল run-এর Artifacts থেকে **`hand-free-debug.apk`** নামান। বর্তমান source v0.3.0 debug preview; production release signing এখনও কনফিগার করা হয়নি।

**Run workflow → phone_tests** চালু করলে Android 15 emulator-এ settings ও overlay, screen reading, stale target/approval rejection, home navigation, password ও OTP masking, swipe fallback এবং Enter চালানো পরীক্ষা হয়। Enter ও swipe-এর test আলাদা fixture app-এ চলে। Provider protocol test fake server/key ব্যবহার করে; CI আসল Gemini Live সেশন চালায় না।

## ফোনে শুরু করুন

1. Android 8.0+ ফোনে APK ইনস্টল করুন। **Screenshot vision-এর জন্য Android 11+** লাগবে; পুরোনো ফোনে UI tree দিয়ে কাজ করা যাবে।
2. AI দিয়ে app খোলা, screen বোঝা ও বহু-ধাপের কাজের জন্য **মডেল ও কণ্ঠ → কাজ ও উত্তর** অংশে Google AI Studio key দিন। Google base URL `https://generativelanguage.googleapis.com/v1beta`। API key ছাড়াও accessibility চালু করে সেশন শুরু করলে হোম, ব্যাক, স্ক্রল, notification এবং একক app খোলার local command কাজ করবে।
3. Google-এর default vision ও কণ্ঠ একই key ব্যবহার করবে। চাইলে সংশ্লিষ্ট ট্যাবে আলাদা API দিন। OpenAI-compatible বেছে নিলে base URL, model ও key দিন; শেষে `/chat/completions` বা `/audio/speech` দেবেন না।
4. সম্মতির বিবরণ পড়ে ফোনের **Settings → Accessibility → Hand Free** চালু করুন। Android restricted settings দেখালে App info থেকে ব্যবহারকারীকেই অনুমতি দিতে হবে।
5. মাইক্রোফোন ও notification-এর অনুমতি দিন। অ্যাপ সামনে রেখে **কথা শুরু করুন** চাপুন। **শুনছি** দেখালে নির্দেশ বলুন।
6. অন্য অ্যাপে যাওয়ার পর ভাসমান আইকন খুলে নিয়ন্ত্রণ করুন। শোনার সময় **হ্যাঁ/না**, **বিরতি**, **থামো** বা **stop** বলা যাবে। AI কাজ করা বা কথা বলার সময় **আবার শুনুন** চাপলে নতুন নির্দেশ শোনা শুরু হবে।

উদাহরণ: “YouTube খুলে রবীন্দ্রসংগীত খুঁজে দাও”, “Settings খুলে Wi-Fi পেজে যাও”, “এই ছবিতে কী লেখা আছে?”, “নিচে স্ক্রল করো”, “হোমে ফিরে যাও”।

Android 12+ এ সমর্থিত engine ও ভাষা প্যাক থাকলে on-device recognition অগ্রাধিকার পায়; অন্য ক্ষেত্রে ফোনের default speech service অডিও তার সার্ভারে পাঠাতে পারে। ভাষা প্যাক না থাকলে অ্যাপের local-recognition preference বন্ধ করা যাবে। **উত্তর কণ্ঠে বলুন** চালু থাকলে Cloud TTS ব্যর্থ হলে Settings-এর পছন্দ অনুযায়ী ফোনের TTS ব্যবহারের চেষ্টা করে এবং জানায়। ফোনের voice pack-এ বাংলা না থাকলে local fallback শোনা নাও যেতে পারে।

## তথ্য ও সীমা

নির্দেশ, UI-এর লেখা ও app list main model configure থাকলে সেটি পায়। model ছাড়া local fast command কেবল ফোনে চলে। Visual প্রশ্নে screenshot মূল বা আলাদা vision provider পায়; TTS চালু থাকলে নির্বাচিত কণ্ঠের provider শুধু বলা উত্তর ও অনুমতির বাক্য পায়। Android password হিসেবে চিহ্নিত ফিল্ডের লেখা বাদ দেওয়া হয়, screenshot-এ তার অংশ ঢেকে দেওয়া হয়। UI tree-এর বাইরে দৃশ্যমান ব্যক্তিগত তথ্য ছবিতে থাকতে পারে। Hand Free-র নিজের settings screen-এর ছবি ও UI text পাঠানো হয় না।

তিনটি সংযোগের তথ্য Android Keystore-এর AES-GCM key দিয়ে এনক্রিপ্ট করা থাকে; backup ও device transfer থেকে বাদ। Transcript ও screenshot মেমরিতে রাখা হয়; synthesized audio playback-এর জন্য app cache-এ অস্থায়ী ফাইল হয় ও playback শেষে মুছে যায়। নিজস্ব backend বা analytics নেই।

এটি প্রাথমিক agent implementation। Wake word, একই সঙ্গে বলা ও শোনা, lock-screen unlock বা সব অ্যাপে সফলতার নিশ্চয়তা নেই। ছবি বুঝতে পারলেও সব Canvas/game UI নির্ভুলভাবে নিয়ন্ত্রণ করা নাও যেতে পারে। Screen-change validation UI tree ও display dimensions-এর ভিত্তিতে হয়; একই tree-এর ভেতরে কেবল pixels বদলালে তা আলাদাভাবে ধরা নাও পড়তে পারে। Confirmation model flag ও label heuristic ব্যবহার করে, তাই সব গুরুত্বপূর্ণ কাজ বা ভাষা শনাক্ত করার নিশ্চয়তা দেয় না।

ফোনের আসল microphone, নির্বাচিত Google/OpenAI key দিয়ে live model/vision/TTS এবং দীর্ঘ background session বাস্তব ডিভাইসে যাচাই করতে হবে। Live মোডে microphone audio ও screen frame সরাসরি Google Live সেশনে যায়; network latency, echo cancellation, screen-frame data খরচ ও দীর্ঘ সেশন ফোন/OEM-নির্ভর। Android 8–10-এ screenshot vision নেই। Root, shell execution, password entry বা Android permission auto-grant tool নেই।

ইন্টারফেসের সিদ্ধান্ত [docs/design.md](docs/design.md)-এ আছে।
