# Agent app (early)

One test screen for offline voice input: pick a language, tap **Speak**, and edit the text afterwards.
Nothing is sent anywhere and it isn't released.

- Speech to text: [TinyASR](https://github.com/dkaraush/tinyasr) (Apache 2.0, built from GitHub, not from crates.io,
  whose package says GPL-3.0). Voice detection: Silero VAD (MIT). The models were trained mainly on YODAS v3
  (CC BY 3.0).
- Build the native library first: `scripts/build-tinyasr.sh` (needs rustup and the Android NDK).
- Models download from Hugging Face the first time a language is used: Hindi 32 MB and English 33 MB, plus a 2 MB
  voice detector once.
- One language per recording. For Hinglish choose Hindi.
