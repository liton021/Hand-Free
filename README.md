# Hand Free

Android-এর জন্য ভয়েস দিয়ে চালানো AI এজেন্ট। আপনি কাজ বলবেন; এজেন্ট স্ক্রিন পড়ে অ্যাপ খুলবে, ট্যাপ করবে, লিখবে, স্ক্রল করবে এবং ফল দেখে পরের ধাপ ঠিক করবে। এটি Kotlin ও Jetpack Compose দিয়ে তৈরি native Android app। Java-র Android API-গুলোও সরাসরি ব্যবহার করে; Flutter বা WebView-এর ওপর নির্ভর করে না।

## প্রথম সংস্করণে যা আছে

- বাংলা বা ইংরেজি ভয়েস নির্দেশ; সমর্থিত voice pack থাকলে কথায় উত্তর।
- নিজের OpenAI-compatible API base URL, API key ও tool-calling model ব্যবহার।
- Accessibility দিয়ে দৃশ্যমান UI পড়া, অ্যাপ খোলা, ট্যাপ/লং প্রেস, লেখা বসানো, স্ক্রল/সোয়াইপ, ব্যাক, হোম, রিসেন্টস ও নোটিফিকেশন।
- প্রতিটি কাজের পর নতুন observation; স্ক্রিন বদলে গেলে পুরোনো node-এ কাজ প্রত্যাখ্যান।
- পাঠানো, কল, কেনা বা মোছার মতো কাজের আগে model flag এবং বাটনের label অনুযায়ী ভয়েস/বাটনে confirmation।
- অন্য অ্যাপের ওপর “থামান” কন্ট্রোল এবং foreground notification।
- API key Android Keystore-এর AES-GCM key দিয়ে এনক্রিপ্ট করা; Android backup বন্ধ। নির্দেশ ও ধাপ কেবল সেশনের মেমরিতে থাকে।

উদাহরণ: “YouTube খুলে রবীন্দ্রসংগীত খুঁজে দাও”, “Settings খুলে Wi-Fi পেজে যাও”, “নিচে স্ক্রল করো”, “হোমে ফিরে যাও”। কার্যকারিতা model, অ্যাপের UI এবং ফোনের Accessibility সমর্থনের ওপর নির্ভর করে।

## APK ও বিল্ড

এই workspace-এ কোড, টেস্ট বা Android build চালানো হয় না। সব executable validation **GitHub Actions**-এ চলে।

[Android workflow](https://github.com/liton021/Hand-Free/actions/workflows/android.yml) প্রতিটি `main` push ও pull request-এ unit tests, Android lint এবং debug APK ও instrumentation-test compilation চালায়। সফল run-এর **Artifacts** থেকে `hand-free-v0.1.0-debug.apk` নামান। এটি ইনস্টলযোগ্য debug build; production release signing এখনও সেটআপ করা হয়নি।

Workflow-এর **Run workflow → phone_tests** চালু করলে Android 15 emulator-এ home ও settings UI test চলে এবং screenshots পাওয়া যায়। একটি disposable emulator-এ Accessibility চালু করে Android Settings-এর UI পড়া, বদলে যাওয়া স্ক্রিনে ট্যাপ আটকে দেওয়া এবং হোমে ফেরা পরীক্ষা করা হয়। ফোনের আসল মাইক্রোফোন, speech service এবং তৃতীয় পক্ষের অ্যাপে সম্পূর্ণ agent loop বাস্তব ডিভাইসে যাচাই করতে হবে। CI কখনো আসল AI key ব্যবহার করে না।

## ফোনে ব্যবহার

1. Android 8.0+ ফোনে APK ইনস্টল করুন।
2. Settings-এ HTTPS API base URL, tool-calling model ID ও নিজের API key দিন। Default base URL `https://api.openai.com/v1`; শেষে `/chat/completions` দেবেন না।
3. সম্মতির বিবরণ পড়ে ফোনের **Settings → Accessibility → Hand Free** চালু করুন। Sideload করা অ্যাপে Android যদি restricted settings দেখায়, App info থেকে ব্যবহারকারীকেই সেই অনুমতি দিতে হবে।
4. মাইক্রোফোনের অনুমতি দিন। Notification-এর অনুমতি দিলে সেশন থামানোর নোটিফিকেশন দেখা যাবে।
5. অ্যাপ সামনে রেখে **কথা শুরু করুন** চাপুন। **শুনছি** দেখালে নির্দেশ বলুন। কাজ শেষে এজেন্ট আবার শুনবে।
6. Confirmation চাইলে **হ্যাঁ** বা **না** বলুন। শোনার সময় **থামো**, **বন্ধ করো** বা **stop** বলে সেশন শেষ করা যায়। কাজ চলাকালে ভাসমান **থামান** কন্ট্রোল বা notification ব্যবহার করুন।

Android 12+ এ সমর্থিত on-device speech engine ও নির্বাচিত ভাষার প্যাক থাকলে স্থানীয় recognition ব্যবহার করা হয়। না থাকলে Android-এর default speech service ব্যবহৃত হয়, যা অডিও তার সার্ভারে পাঠাতে পারে। On-device engine-এ বাংলা প্যাক না থাকলে অ্যাপের Settings থেকে local recognition preference বন্ধ করুন অথবা প্যাক নামান। বাংলা Text-to-speech voice না থাকলে উত্তর স্ক্রিনে পড়া যাবে।

## কীভাবে কাজ করে

```mermaid
flowchart LR
    Voice[ভয়েস নির্দেশ] --> Speech[Android speech recognition]
    Speech --> Agent[Agent loop]
    Screen[Accessibility UI tree] --> Agent
    Agent --> AI[আপনার AI provider]
    AI --> Tool[একটি structured action]
    Tool --> Decision{Confirmation প্রয়োজন?}
    Decision -->|হ্যাঁ| User[ভয়েসে হ্যাঁ / না]
    Decision -->|না| Android[Android action]
    User -->|হ্যাঁ| Android
    Android --> Screen
    AI --> Answer[কথায় উত্তর]
```

`agent/`-এ Android থেকে আলাদা tool protocol, validation, confirmation policy ও সীমাবদ্ধ observe/act loop আছে। `accessibility/` স্ক্রিন পড়ে এবং Android action চালায়। `voice/` speech recognition ও TTS সামলায়। `session/` foreground service, cancellation ও দৃশ্যমান state রাখে। `ui/`-এ native Compose interface।

ব্যবহারকারী সেশন শুরু করার পর নির্দেশ, দৃশ্যমান স্ক্রিনের লেখা ও খোলা যায় এমন অ্যাপের নাম নির্বাচিত AI provider-এ যায়। Password হিসেবে Android-এ চিহ্নিত ফিল্ডের লেখা বাদ যায়; অন্য দৃশ্যমান লেখা ব্যক্তিগত হতে পারে। Hand Free-র নিজের settings screen-এর বিষয়বস্তু observation-এ বাদ দেওয়া হয়। নিজস্ব backend, analytics বা audio recording storage নেই।

## বর্তমান সীমা

এটি প্রথম কার্যকর prototype-এর implementation। Wake word, বন্ধ অ্যাপ থেকে সর্বক্ষণ শোনা, lock screen unlock এবং screenshot/vision control নেই। Canvas, game বা inaccessible UI-তে কাজ নাও হতে পারে। প্রতিটি নির্দেশে সর্বোচ্চ ২৪টি ধাপ/তিন মিনিট এবং প্রতিটি সেশনে সর্বোচ্চ ১৫ মিনিট; দীর্ঘ নীরবতায় সেশন শেষ হয়। কথা বলা ও শোনা পালাক্রমে হয়; AI কাজ করার সময় voice interruption এখনও নেই।

Confirmation policy model-এর sensitive flag এবং UI label-এর heuristic ব্যবহার করে; এটি প্রতিটি অ্যাপ বা ভাষায় সব গুরুত্বপূর্ণ কাজ শনাক্ত করার নিশ্চয়তা দেয় না। কোনো root, shell execution, password entry বা Android permission auto-grant tool নেই।

ডিজাইনের সিদ্ধান্ত [docs/design.md](docs/design.md)-এ আছে।
