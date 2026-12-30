# TinyASR Voice

[![ko-fi](https://ko-fi.com/img/githubbutton_sm.svg)](https://ko-fi.com/gggentii)

Offline voice typing for Android, and nothing else. It is an input method with the
`voice` subtype, so keyboards with a microphone key (for example
[Unexpected Keyboard](https://github.com/Julow/Unexpected-Keyboard)) can switch to it.
Recognition runs on the phone using [TinyASR](https://github.com/dkaraush/tinyasr).

<p>
  <img src="screenshots/languages.png" width="300" alt="Language list with downloaded languages and search">
  <img src="screenshots/dictation.png" width="300" alt="Voice input panel listening, with language selection">
</p>

## Features

- Dictate into any text field, then return to your keyboard automatically
- Live Transcribe (optional, TinyASR only): see the text while you speak; a more accurate pass
  replaces it when you stop
- Download only the languages you need, add or remove them at any time
- Choice of model: TinyASR, or the larger Kirinki Global for 12 languages (experimental)
- Automatic language detection between your languages, or pick one
- Material 3 Expressive, with a bubble that moves with your voice
- No accounts, no analytics; the network is used only to download models

## Install

Download the APK from the
[latest release](https://github.com/pashol/tinyasr-voice/releases/latest).

## Requirements

Android 8.0 or newer on a 64-bit ARM phone.

## Usage

1. Open the app, allow the microphone and enable the input method.
2. Add at least one language. Models are about 30–40 MB each and some cover
   several languages.
3. Switch to "TinyASR Voice" from your keyboard, speak, and tap the bubble.

Without Live Transcribe the text appears after you stop. There is no length limit: long dictations are
recognized in pieces, split at pauses, while you keep speaking.

## Building

Needs JDK 17, the Android SDK (platform 37.2, NDK 28.2.13676358) and Rust with the
Android target:

    rustup target add aarch64-linux-android
    ./gradlew assembleRelease

The first build fetches the pinned engine sources into `third_party/`. The release
build is signed with your local debug key unless `TINYASR_KEYSTORE` and
`TINYASR_PASSWORD` are set in `~/.gradle/gradle.properties` (key alias `tinyasr`).

## Models

Models are downloaded from
[TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR) at a
pinned revision and verified by SHA-256. The model card lists accuracy per language.
Quality differs a lot between languages, and Swiss German is not included.

Optionally, [Kirinki Global](https://huggingface.co/FeanorLabs/Kirinki-Global) (133 MB)
recognizes English, Spanish, French, German, Italian, Portuguese, Polish, Chinese
(simplified), Japanese, Korean, Arabic and Vietnamese, and leaves out filler words.
It replaces TinyASR while it is chosen: no language downloads, and no Live Transcribe.

## License

Apache License 2.0, see [LICENSE](LICENSE). The engine and the models are also
Apache 2.0, as are Kirinki by Feanor Labs and the Cohere Transcribe model it is
derived from; voice activity detection uses [Silero VAD](https://github.com/snakers4/silero-vad) (MIT).
This is an independent project, not affiliated with Telegram.
