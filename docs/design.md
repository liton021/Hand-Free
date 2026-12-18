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

The initial concept of a dark futuristic HUD was revised: a light control surface keeps Bengali readable outdoors and prevents decorative instrumentation from competing with actual device state. Avoid a chat composer, synthetic activity, repeated dashboard cards, and always-moving ornaments. The assistant operates through speech; the transcript explains actual work. Settings show only decisions the user needs: provider URL, key, model, language, and local speech preference.
