# Music Player (Android)

An Android music player that plays the audio of YouTube songs.

**Before you use it:** it gets audio from YouTube without ads, which is against YouTube's Terms of Service. It can stop
working at any time. It is not on Google Play. The music belongs to its owners.

## Install

Download the APK from the Releases page, open it on your phone, and allow installing from your browser when Android asks.

## Build

You need JDK 17 and the Android SDK.

```bash
./gradlew :app:assembleRelease
```

## What it asks for

Internet access, playback while the screen is off, vibration and notifications. "Find a song by listening" opens
Google's song search, so the app never uses the microphone.

## Licence

GPL-3.0. It uses [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), which is GPL-3.0.
