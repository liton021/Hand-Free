# Hand Free

Android-এর জন্য ভয়েস দিয়ে চালানো AI এজেন্ট। আপনি কাজ বলবেন; এজেন্ট অ্যাপ খুলবে, স্ক্রিন পড়বে, প্রয়োজনে ছবি দেখবে, ট্যাপ/স্ক্রল করবে এবং ফল দেখে পরের ধাপ ঠিক করবে। Kotlin, Jetpack Compose ও native Android Accessibility API দিয়ে তৈরি।

## v0.5.0 development branch

**এখনও প্রকাশিত বা পুরো acceptance পাস করা v0.5.0 নয়।** [ঠিক কী হয়েছে ও কী বাকি](docs/v0.5.0-status.md) · [Google Workspace সেটআপ](docs/google-workspace-setup.md) · [কাজের checkpoint](CURRENT.md)

এই branch-এ নিজস্ব Live provider-তালিকা/priority/independent key, voice-only screen gate, refinable grid, slider/drag/pinch, encrypted preference ও reviewed teaching, আলাদা Google authorization, guarded Workspace কাজ এবং নির্বাচিত স্থানীয় ফাইল থেকে MP4/PNG/SVG export যোগ হয়েছে। **নিজের কাজ ও শেখানো ধাপ** থেকে স্মৃতি, শেখা, ফাইল ও Google পেজ খুলুন। Live-এ স্মৃতি/ফাইলের ব্যবহার Settings থেকে opt-in; সরাসরি Google ছাড়া private tools যায় না। সম্পাদনার ফল মূল ফাইলের ওপর নয়, নতুন কপিতে সেভ হয়।

এগুলো বাস্তব ফোনের বাংলা wake/mic, দীর্ঘ session/battery ও আসল Google OAuth/provider পরীক্ষার বিকল্প নয়। Editor-টি bounded trim/mute/rotation/center crop ও text/shape layers-এর জন্য; multi-track editor নয়। নিচের v0.4.0 নির্দেশনা **আগে প্রকাশিত সংস্করণের**, v0.5.0 completion-এর দাবি নয়।

## v0.4.0 · Gemini 4 Live preview

[APK ও checksum](https://github.com/liton021/Hand-Free/releases/tag/v0.4.0) · [Android যাচাই](https://github.com/liton021/Hand-Free/actions/workflows/android.yml) · [পরবর্তী পরিকল্পনা](docs/development-plan.md)

Android 17 (API 37) লক্ষ্য করে তৈরি debug APK। ইনস্টলের ন্যূনতম সংস্করণ Android 8.0; স্ক্রিনের ছবি ও Enter-এর জন্য Android 11+ লাগবে। Preview-র signing certificate বদলাতে পারে। পুরোনো সংস্করণের সঙ্গে signature না মিললে Android সরাসরি আপডেট করতে দেবে না। আনইনস্টল করলে ফোনে সেভ করা সেটিংস ও key মুছে যাবে।

### প্রথমবার চালানো

1. **মডেল ও কণ্ঠ → Gemini Live** খুলুন। [Google AI Studio](https://aistudio.google.com/apikey) থেকে Live ব্যবহারের অনুমতি আছে এমন Google API key দিন। নতুন ইনস্টলে মডেল `gemini-4-live`, কণ্ঠ `Kore`। আগের ইনস্টলে সেভ করা ইঞ্জিনের পছন্দ বহাল থাকে।
2. **শুধু কাজ** বাছলে সাধারণ উত্তর স্ক্রিনে থাকবে। শুনতে চাইলে **কথা বলুন** বাছুন। প্রয়োজন অনুযায়ী **স্ক্রিনের ফ্রেম ভাগ করুন** এবং **Hey Jarvis বলে ডাকুন** ঠিক করে **Live সেটিংস সেভ করুন** চাপুন।
3. ডেটা ব্যবহারের বিবরণ পড়ুন। সম্মত হলে **Settings → Accessibility → Hand Free** চালু করুন। মাইক্রোফোনের অনুমতি দিন। নোটিফিকেশনের অনুমতি দিলে অন্য অ্যাপ থেকেও থামানোর নিয়ন্ত্রণ থাকবে।
4. Hand Free সামনে রেখে **কথা শুরু করুন** চাপুন। **শুনছি** দেখলে বলুন, “সেটিংস খোলো, ব্যাটারি খুঁজে দাও।” প্রথমে এমন স্ক্রিনে পরীক্ষা করুন যেখানে ব্যক্তিগত তথ্য নেই।

### কণ্ঠে নিয়ন্ত্রণ

| বলুন বা চাপুন | কী হবে |
|---|---|
| “একটু নিচে নামাও” | নির্বাচিত তালিকায় অল্প স্ক্রল। Android 15+ এ অ্যাপ যতটুকু স্ক্রল হবে তা নির্দিষ্ট করার সুবিধা দিলে সেটি ব্যবহার করে, অন্যথায় অনুমোদিত জায়গায় ছোট swipe। |
| “নম্বর দেখাও” → “সাত নম্বর চাপো” | দৃশ্যমান বাটনে সর্বোচ্চ ৪০টি নম্বর, মেয়াদ ১৫ সেকেন্ড। বদলে যাওয়া স্ক্রিন বা অদৃশ্য নম্বরে ট্যাপ বাতিল। |
| “দাঁড়াও” বা “এই কাজটা বাদ দাও” | Live নির্দেশটি শনাক্ত করলে চলতি কাজের বাকি ধাপ ও অপেক্ষমাণ অনুমতি বাতিল হয়। নতুন নির্দেশ দিতে পারেন। ইতিমধ্যে Android গ্রহণ করা কাজ ফিরিয়ে নেওয়া যায় না। |
| **আবার শুনুন** | চলতি উত্তর ও কাজ বাতিল করে নতুন নির্দেশ নেওয়ার জন্য সংযোগ খোলে। |
| **বিরতি** / **সেশন থামান** | বিরতিতে মাইক, স্ক্রিন পড়া ও Live সংযোগ বন্ধ। থামালে সেশন ও স্থানীয় ডাক শোনা শেষ। |

**Hey Jarvis** ঐচ্ছিক, শুরুতে বন্ধ। চালু করলে সেশন শুরু করার পর ফোনের মাইক স্থানীয়ভাবে ইংরেজি ডাকটি শোনে। অপেক্ষার সময় স্ক্রিন পড়া ও Google Live সংযোগ বন্ধ থাকে। ডাক শনাক্ত হলে সংযোগ তৈরির সময় ডাকের পরের সর্বোচ্চ চার সেকেন্ড অডিও RAM-এ রাখা হয়। সংযোগে দেরি হলে **শুনছি** দেখে আবার বলুন। ৩০ সেকেন্ড কাজ না থাকলে আবার ডাকের অপেক্ষায় ফেরে। উচ্চারণ বা পরিবেশের শব্দে ডাক বাদ পড়তে পারে বা ভুল করে Live খুলতে পারে। ফোন চালু হওয়ার সঙ্গে নিজে থেকে মাইক চালু হয় না।

### Live সংযোগ ও গোপনীয়তা

- একটি Google `BidiGenerateContent` WebSocket-এ ১৬ kHz PCM ইনপুট, ২৪ kHz অডিও উত্তর ও নির্বাচিত স্ক্রিনের তথ্য যায়। সাধারণ নির্দেশে আলাদা STT, vision বা TTS key লাগে না। **শুধু কাজ** ফোনে উত্তর বাজানো বন্ধ করে; সেবার অডিও ও টোকেন খরচ হতে পারে। Live-এর জন্য key না দিলে সেটিংস খুলবে।
- ফ্রেম শেয়ার শুরুতে চালু। Android 11+ এ পরিবর্তন হলে বা আগের ছবি পুরোনো হলে সেকেন্ডে সর্বোচ্চ একটি JPEG পাঠানো হয়। ফ্রেম বন্ধ রাখলেও `get_screen`, `read_browser` ও কাজের ফল থেকে দৃশ্যমান লেখা, বাটন, ব্রাউজারের ঠিকানা এবং অ্যাপের তালিকা Google পেতে পারে। Android-এর lock screen, Hand Free-র নিজস্ব পর্দা ও শনাক্ত করা সুরক্ষিত উইন্ডো বাদ দেওয়া হয়। শনাক্ত password/PIN/OTP ফিল্ড ঢাকা থাকে। অন্য ব্যক্তিগত তথ্য থেকে যেতে পারে। **গোপন স্ক্রিনে যাওয়ার আগেই বিরতি দিন।**
- `perform_action` একবারে এক ধাপ চালায়। `numbered_controls` দিয়ে বাছা বাটনেও একই অনুমতি নীতি প্রযোজ্য। সংবেদনশীল ধাপে Live মাইক ও ছবি পাঠানো থামে। ফোনের TTS প্রশ্নটি বলতে পারে। ফোনে সমর্থিত offline speech recognizer থাকলে উত্তর বলুন অথবা নির্দিষ্ট প্রশ্নের **হ্যাঁ, করো** / **বাতিল** চাপুন। Live-এর transcript অনুমতি দিতে পারে না।
- সেশন ঘোরানোর সময় সাম্প্রতিক লক্ষ্য ও কাজের ছোট সারাংশ RAM-এ থাকে। এই সংস্করণে স্থায়ী ব্যক্তিগত মেমোরি, নিজে অ্যাপ শেখা, সরাসরি Workspace API এবং একাধিক Live provider-এ স্বয়ংক্রিয়ভাবে বদলানোর সুবিধা নেই।

## Classic: তিন ধরনের মডেল

| সংযোগ | দায়িত্ব | API |
|---|---|---|
| কাজ ও উত্তর | কথোপকথন, পরিকল্পনা ও ফোনে কাজের সিদ্ধান্ত | Google Gemini native অথবা OpenAI-compatible chat completions + function calling |
| ভিশন | মূল মডেলের প্রশ্ন অনুযায়ী screenshot বর্ণনা, লেখা পড়া ও বাটন খোঁজা | Google Gemini native অথবা image input সমর্থিত OpenAI-compatible chat completions |
| কণ্ঠ (ঐচ্ছিক) | চালু করলে মূল মডেলের লেখা উত্তর অডিওতে রূপ দেওয়া | Google Gemini speech generation অথবা OpenAI-compatible `/audio/speech` |

নতুন ইনস্টলে তিনটি সংযোগই Google। কাজ ও ভিশনের default `gemini-3.8-flash`; কণ্ঠের default `gemini-3.8-flash-tts`, voice `Kore`। Model ID সম্পাদনা করা যাবে। প্রতিটি ভূমিকায় আলাদা provider, base URL, model ও key রাখা যায়। একই provider ও একই base URL হলে মূল মডেলের key reuse করা যায়; ভিন্ন URL-এ key reuse প্রত্যাখ্যান করা হয়। মডেল ও endpoint-এর বাস্তব সমর্থন আপনার সেবার ওপর নির্ভর করে। API key না দিয়েও session শুরু করে local fast commands চালানো যায়; model-নির্ভর নির্দেশের জন্য কাজ ও উত্তর সংযোগ configure করতে হবে।

**ডিফল্টে উত্তর কণ্ঠে শোনানো হয় না।** উত্তর স্ক্রিন ও ভাসমান আইকনে দেখা যায়। কণ্ঠে শুনতে চাইলে **মডেল ও কণ্ঠ → Classic → কণ্ঠ → উত্তর কণ্ঠে বলুন** চালু করুন। গুরুত্বপূর্ণ কাজের আগে অনুমতি চাওয়ার কথা ফোনের TTS (বা চালু থাকলে নির্বাচিত কণ্ঠ) বলবে।

**উত্তরের বক্তব্য মূল মডেল তৈরি করে। চালু থাকলে TTS মডেল সেই বক্তব্য শোনায়।** ভয়েস ইনপুট চিনতে Android-এর speech recognition ব্যবহার করা হয়; সেটি এই তিনটি output/model সংযোগ থেকে আলাদা।

ভিশনের **স্বয়ংক্রিয়** পদ্ধতিতে মূল মডেলের “ছবি বুঝতে পারে” সেটিং চালু থাকলে সেটিই screenshot পায়। সেটিং বন্ধ থাকলে সহায়ক vision মডেল ছবিটি দেখে মূল মডেলের নির্দিষ্ট প্রশ্নের উত্তর দেয়; মূল মডেল শুধু বর্ণনা পায়। **আলাদা মডেল** বেছে নিলে সব visual প্রশ্ন সহায়ক মডেলে যায়। **বন্ধ** রাখলে Accessibility tree দিয়েই কাজ করে। Google ডিফল্টে নিজের vision ব্যবহার করে, তাই আলাদা vision key প্রয়োজন হয় না।

Classic-এ Android 12+ ও উপযুক্ত ভাষা প্যাক থাকলে on-device recognition অগ্রাধিকার পায়। অন্য ক্ষেত্রে ফোনের default speech service অডিও তার সার্ভারে পাঠাতে পারে।

## অন্য অ্যাপে কাজ ও কথা বলা

- বাংলা বা ইংরেজিতে বলুন; মূল মডেল উত্তর ও কাজের ধাপ ঠিক করবে।
- অ্যাপ খোলা, ট্যাপ/লং প্রেস, লেখা বসানো, Enter (`press_enter`), স্ক্রল/সোয়াইপ, ব্যাক, হোম, রিসেন্টস, নোটিফিকেশন ও সরাসরি URL খোলা (`open_url`) সমর্থিত।
- একবারে একটি action; পরের সিদ্ধান্তের আগে নতুন observation। সাধারণ node action-এ app/window, tree path, label, role, view ID, bounds ও target state মিলতে হয়; অন্য অংশ বদলালে target-এর ID পাল্টালেও কাজ চলে। Confirmation ও coordinate action-এ পুরো পর্যবেক্ষণ মেলে।
- Classic-এ `inspect_screen` দিয়ে মডেল প্রয়োজনে ছবি চায়। Live-এ ফ্রেম শেয়ার চালু থাকলে নির্বাচিত ছবি স্বয়ংক্রিয়ভাবে যায়।
- ছবিতে দেখা কিন্তু UI tree-তে না থাকা target-এর জন্য normalized coordinate tap আছে; এর আগে fresh visual inspection ও ব্যবহারকারীর confirmation লাগে।
- চার স্তরের নীতি: **Auto** (সাধারণ ট্যাপ ও স্ক্রল), **Notify** (অ্যাপ বা URL খোলা, browser address bar-এ Enter), **Confirm** (প্রতিবার মেসেজ পাঠানো বা ফোন করা, মোছা, ব্যাংক/ওয়ালেটে তথ্য পূরণ) এবং **UserOnly** (চূড়ান্ত পেমেন্ট বা টাকা পাঠানো, password/PIN/OTP, Android permission ও APK installation, Hand Free Accessibility access, device admin ও factory reset)। হ্যাঁ/না নির্দিষ্ট action ও screen-এর জন্য একবার কাজে লাগে; ৬০ সেকেন্ডে উত্তর না পেলে কাজ বাতিল হয়।

## ব্রাউজার ও স্ক্রল

- Chrome, Firefox, Brave, Edge, Samsung Internet চেনা হয়: স্ক্রিন পড়ায় ২২০টি node পর্যন্ত যায় এবং clickable/link/input/scrollable element আগে রাখা হয়, তাই দরকারি লিংক truncation-এ হারায় না।
- Scroll করার চেষ্টা ক্রমে: target → নিকটতম scrollable parent → Android forward/backward scroll → নিরাপদ content area-তে swipe gesture।
- Focus করা address bar বা search box-এ `press_enter` (Android 11+ এবং app Enter action দিলেই)। নির্দিষ্ট HTTP(S) পেজে `open_url` দিয়ে যাওয়া যায়; Settings-এ বন্ধ করা যায়।
- Live মোডে `read_browser` পেজের address bar, title ও দৃশ্যমান লেখা দেয়। প্রতিটি on-screen browser action-এর আগে fresh `get_screen` লাগে।
- Action অনুযায়ী settle সময় বদলায় (scroll ছোট, page launch বড়), তাই দ্রুত কাজ দ্রুত এবং ধীর কাজ অসম্পূর্ণ observation ছাড়া হয়।

সেশন শুরু করার পর অন্য অ্যাপে গেলেও microphone foreground service চলে। **ভাসমান আইকন টেনে সরানো যায়**; চাপলে বর্তমান অবস্থা, বলা উত্তর, আবার শুনুন, বিরতি, confirmation ও থামানোর কন্ট্রোল খোলে। **আবার শুনুন** চলমান AI request/কাজ/উত্তর থামিয়ে নতুন নির্দেশ শোনে। Notification-এও আবার শোনা, বিরতি ও থামানোর ব্যবস্থা আছে।

## Classic-এ দ্রুত কাজ করার পথ

- **Instant commands:** `হোমে যাও`, `পেছনে যাও`, `সাম্প্রতিক অ্যাপ দেখাও`, `নোটিফিকেশন দেখাও`, `নিচে স্ক্রল করো`, `উপরে স্ক্রল করো` এবং ইনস্টল করা অ্যাপের পরিষ্কার নাম দিয়ে `open YouTube`/`YouTube খোলো`-এর মতো নির্দেশ model/API-তে না গিয়ে সরাসরি Accessibility দিয়ে চলে। Global navigation ও app launch-এ পুরো UI tree পড়ার আগে lock ও system-consent সুরক্ষা যাচাই হয়; scrollable UI প্রকাশ না করলেও native swipe fallback আছে; app শুধু launchable তালিকায় থাকা হুবহু নাম মিললেই খোলে, না মিললে অনিশ্চিত অনুরোধ planner-এ যায়। একাধিক কাজ জোড়া থাকলে (`নিচে স্ক্রল করো এবং YouTube খুলো`) planner path-এ যায়।
- **Early voice path:** speech recognizer একই partial transcript অন্তত দুইবার দিলে এবং end-of-speech সংকেত এলে কেবল হুবহু global navigation (`go home`, `পেছনে যাও` ইত্যাদি) final transcript-এর আগেই কাজ শুরু করে। দীর্ঘ, app launch বা দ্ব্যর্থক বাক্য partial থেকে চালানো হয় না।
- **Streaming provider path:** Google Gemini `streamGenerateContent` এবং OpenAI-compatible `chat/completions` stream ব্যবহার করে। উত্তর লেখা আসার সঙ্গে সঙ্গে ভাসমান bubble ও activity-তে দেখা যায়। `finishReason` এলে একটি পূর্ণাঙ্গ `perform_action` যাচাই করা হয়। অসম্পূর্ণ উত্তর বা একাধিক action প্রত্যাখ্যাত হয়। Stream সমর্থন না থাকলে সাধারণ request ব্যবহার করা হয়।
- **Event-driven settling:** Android action-এর পর Accessibility event এলে অল্প debounce-এর সঙ্গে পরের observation হয়; event না এলে action অনুযায়ী timeout-এর পর আবার দেখা হয়। `wait` action শেষে সরাসরি নতুন observation নেওয়া হয়।
- **Quiet completion:** উত্তর ডিফল্টে স্ক্রিনে থাকে। TTS চালু করলে কণ্ঠে উত্তর শেষ হওয়া পর্যন্ত অপেক্ষা করে এবং ব্যর্থ হলে সেটিংস অনুযায়ী ফোনের TTS ব্যবহারের চেষ্টা করে।
- **Fresh completion:** action চালানো মানেই কাজ শেষ বলা হয় না। পরের screen observation model-এ ফিরে যায়; model নতুন screen দেখে পরের ধাপ বা সংক্ষিপ্ত উত্তর দেয়।

কিছুক্ষণ নীরব থাকলে recognition বিরতিতে যায়; সেশন ও আইকন থাকে। আইকন থেকে আবার চালানো যায়। নির্দিষ্ট ১৫ মিনিটের session cutoff নেই। প্রতিটি নির্দেশে ২৪টি ধাপ/তিন মিনিটের সীমা আছে। অ্যাপের activity বন্ধ করলেও সেশন চালু থাকতে পারে; force-stop, Android-এর active-app stop বা OEM battery management সেশন বন্ধ করতে পারে। অ্যাপ বন্ধ অবস্থা বা reboot থেকে নিজে microphone চালু করে না।

## APK ও যাচাই

এই editing workspace-এ project code, test, Gradle বা emulator চালানো হয় না। সব executable validation **GitHub Actions**-এ হয়; এই নিয়ম [AGENTS.md](AGENTS.md)-এও আছে।

[Android workflow](.github/workflows/android.yml) নির্দিষ্ট checksum মিলিয়ে Sherpa-ONNX ও GigaSpeech Zipformer মডেল নেয়। এরপর unit test, lint, debug APK এবং instrumentation APK তৈরি করে। APK-র signature, SDK, SHA-256 যাচাই হয়। Production signing এখনও কনফিগার করা হয়নি।

**Run workflow → phone_tests** চালু করলে একই APK Android 15, 16 ও 17 emulator-এ ইনস্টল হয়। পরীক্ষায় settings, overlay, নম্বর, পুরোনো target ও অনুমতি বাতিল, screen masking, ছোট স্ক্রল, Enter এবং স্থানীয় ডাক শনাক্তকরণ দেখা হয়। ভিন্ন কণ্ঠের কৃত্রিম অডিও শুধু test APK-তে থাকে। Provider পরীক্ষায় fake key ও mock server ব্যবহৃত হয়।

## তথ্য ও সীমা

Classic-এ নির্দেশ, UI-এর লেখা ও অ্যাপের তালিকা মূল মডেলে যেতে পারে। ছবি মূল বা আলাদা vision provider পায়। Cloud TTS চালু থাকলে নির্বাচিত কণ্ঠের সেবা বক্তব্য ও অনুমতির বাক্য পেতে পারে। Live-এর তথ্যপ্রবাহ উপরে দেওয়া আছে। আপনার অ্যাকাউন্টে মডেলটির অনুমতি, [Google-এর ব্যবহারের শর্ত](https://ai.google.dev/gemini-api/docs/terms), quota ও খরচ যাচাই করুন। পরীক্ষায় কৃত্রিম তথ্য ব্যবহার করুন।

সংযোগের তথ্য Android Keystore-এর AES-GCM key দিয়ে এনক্রিপ্ট করা থাকে; backup ও device transfer থেকে বাদ। Transcript ও screenshot মেমরিতে থাকে। Classic-এ synthesized audio playback-এর জন্য app cache-এ অস্থায়ী ফাইল হয় ও playback শেষে মুছে যায়। নিজস্ব backend বা analytics নেই।

এটি পরীক্ষামূলক সংস্করণ। Live-এ স্থানাঙ্কে ট্যাপের আগে অনুমতি নিয়ে দৃশ্যমান UI ও সর্বশেষ পাঠানো ছবির সঙ্গে নতুন ছবি মেলানো হয়। ভিডিও বা অ্যানিমেশন চললে তাই ট্যাপ বাতিল হতে পারে। Android পর্দা যাচাই ও কাজের মাঝেও UI বদলাতে পারে। ঝুঁকি চেনার জন্য বাটনের লেখা ও মডেলের সিদ্ধান্ত ব্যবহার করা হয়। কোনো গুরুত্বপূর্ণ কাজ শনাক্ত করতে ভুল হতে পারে।

ফোনের আসল microphone, নির্বাচিত Google/OpenAI key দিয়ে live model/vision/TTS এবং দীর্ঘ background session বাস্তব ডিভাইসে যাচাই করতে হবে। Live মোডে microphone audio ও screen frame সরাসরি Google Live সেশনে যায়; network latency, echo cancellation, screen-frame data খরচ ও দীর্ঘ সেশন ফোন/OEM-নির্ভর। Android 8–10-এ screenshot vision নেই। Root, shell execution, password entry বা Android permission auto-grant tool নেই।

ইন্টারফেসের সিদ্ধান্ত [docs/design.md](docs/design.md)-এ আছে।
