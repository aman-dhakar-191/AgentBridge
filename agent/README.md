# Agent app (early)

One test screen for offline voice input: pick a language, tap **Speak**, and edit the text afterwards.
Nothing you say is sent anywhere.

- Speech to text: [TinyASR](https://github.com/dkaraush/tinyasr) (Apache 2.0, built from GitHub, not from crates.io,
  whose package says GPL-3.0). Voice detection: Silero VAD (MIT). The models were trained mainly on YODAS v3
  (CC BY 3.0).
- Build the native library first: `scripts/build-tinyasr.sh` (needs rustup and the Android NDK).
- Models download from Hugging Face the first time a language is used: Hindi 32 MB and English 33 MB, plus a 2 MB
  voice detector once.
- One language per recording. For Hinglish choose Hindi.

## Agent tools

Off until switched on in the app. Then an agent (Claude, through Agent Bridge) that the user allows can call
`list_audio` and `transcribe_audio`: audio shared into the app, and, if allowed, audio files on the phone, turned
into text on the phone. Both only read, and neither turns on the microphone. A long file comes in 90 second parts.

## Releases

Push an `agent-vX.Y.Z` tag, or run the **Release agent app** workflow. It publishes `agent-app-X.Y.Z.apk` as a GitHub
**pre-release**, signed like Agent Bridge. It has to stay a pre-release: the private app store and the SDK's users
take this repository's latest release to be Agent Bridge.
