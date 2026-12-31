# Agent app (early)

Offline voice input: pick a language, tap **Speak**, and edit the text afterwards. Every recording is kept, with its
transcript, and can be searched by date, name or words. Nothing you say is sent anywhere.

- Speech to text: [TinyASR](https://github.com/dkaraush/tinyasr) (Apache 2.0, built from GitHub, not from crates.io,
  whose package says GPL-3.0). Voice detection: Silero VAD (MIT). The models were trained mainly on YODAS v3
  (CC BY 3.0).
- Build the native library first: `scripts/build-tinyasr.sh` (needs rustup and the Android NDK).
- Models download from Hugging Face the first time a language is used: 30 to 40 MB each, plus a 2 MB voice detector
  once. Several languages can share one file. Checksums are pinned to one revision.
- One language per recording. For Hinglish choose Hindi. TinyASR's extra spellings (Devanagari-only Hindi and Marathi, kana-only Japanese,
  Uzbek "Latin-Russian") aren't offered.

## Auto detect

**Auto detect** uses TinyASR's detector (tinylid, 4 MB). It listens for 3 seconds of speech, picks the language, then
writes all that was said. It chooses between Hindi, English and any other language you have recorded in by hand: all
downloaded languages would be too many, since several share one file. Agents pass `language: "auto"`, which is picked
from the first minute of the file. A recording shows "(auto)" after a detected language.

## Recordings

Sound (16 kHz mono WAV, about 2 MB a minute) and transcript are kept in the app's private storage, which is not backed
up and is removed with the app. Play, rename and delete them on the Recordings screen.

## Agent tools

Off until switched on in the app. Then an agent (Claude, through Agent Bridge) that the user allows can call
- `list_audio` and `transcribe_audio`: audio shared into the app, and, if allowed, audio files on the phone, turned
  into text on the phone. A long file comes in 90 second parts.
- `search_recordings` and `get_recording`: find and read the saved recordings.
- `delete_recordings`: asks on the phone every time, naming what will be deleted. The app has no switch that turns
  that question off. The SDK's activity log on the phone keeps what agents were sent, until it is cleared there.

No tool turns on the microphone or edits a recording.

## Releases

Push an `agent-vX.Y.Z` tag, or run the **Release agent app** workflow. It publishes `agent-app-X.Y.Z.apk` as a GitHub
**pre-release**, signed like Agent Bridge. It has to stay a pre-release: the private app store and the SDK's users
take this repository's latest release to be Agent Bridge.
