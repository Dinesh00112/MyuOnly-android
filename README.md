# μOnly (myuonly) for Android

**μOnly** means music only, with no ads. A light Android music player for songs and film albums. It plays sound only, with no video.

> **Please read first.** The app gets audio from YouTube without ads. That is against YouTube's Terms of Service, so it
> can stop working at any time. It is meant for personal use. All music belongs to its owners.

## Features

- **Search** songs and films. A film opens as an album and plays through in order before similar songs follow.
- **Library:** playlists, liked songs, recently and most played, a queue you can reorder, offline downloads.
- **Player:** lyrics, swipe gestures, a mini player, sleep timer, shuffle and repeat.
- **Sound:** automatic, low, medium or high quality.
- **Looks:** light and dark themes, six colours or your own, a matching app icon, beat lights with adjustable
  sensitivity, home screen widgets.
- **Feel:** optional haptics, including vibration with the beat while the full player is open.
- **On its side:** turn the phone and the player opens by itself, without the phone's bars, and the screen stays on.
- **Full screen:** only the song and the time on a dim, black screen that stays on, without the phone's bars. Swipe sideways
  to change the song, up or down to pause or play, and double tap to leave.
- **Updates:** when it starts, the app looks for a newer version, fetches it quietly, and asks you to restart to apply it; you can say later.
  Library, under About, shows the version with an "Update μOnly" line that checks at once.
- **Party mode:** up to ten phones join one phone by QR code or a six-digit code, and play the same music in time with it,
  on the same Wi-Fi or hotspot or over mobile data.
- **Backup:** save and restore your library as a file.

## Requirements

Android 8.0 or newer. Picking your own colour needs Android 11 or newer.

## Install

1. Download the APK from this repository's [releases branch](https://github.com/Dinesh00112/MyuOnly-android/tree/releases).
2. Open the file on your phone.
3. When Android asks, allow your browser or file manager to install apps.

## Using it

| To | Do this |
| --- | --- |
| Show lyrics | Swipe up on the full player |
| Close the player | Swipe down |
| Change song | Swipe left or right on the cover or mini player |
| Add to a playlist or queue | Tap the three dots beside a song |
| Start or join a party | Library, then Party mode |
| Change settings | Library, then the gear |

## Permissions

Internet, playback with the screen off, vibration and notifications. "Find a song by listening" opens Google's song
search, so the app never uses the microphone. The camera is used only to scan a party's QR code. Phones of a party that are
not on the same Wi-Fi reach each other through public MQTT servers; what they say is encrypted with a key made from the code.

## Build from source

You need JDK 17 and the Android SDK (API 36).

```bash
./gradlew :app:assembleRelease
```

The file appears in `app/build/outputs/apk/release/`.

## When songs stop playing

YouTube changes often. Update the NewPipeExtractor version in `app/build.gradle.kts` and build again.

## Contributing and licence

See [CONTRIBUTING.md](CONTRIBUTING.md). Licensed under [GPL-3.0](LICENSE). Uses
[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPL-3.0).

## Publishing an update

On `main`, raise `versionCode` and `versionName` in `app/build.gradle.kts`, commit, and run `./publish.sh "What is new"`.
Add `--required` when older versions must update before they can be used. The app is signed on your computer;
the signing key is never in this repository.

## Setting up another computer

1. Install JDK 17 and the Android SDK (platform 36), and clone this repository.
2. Copy `~/.android/debug.keystore` from the old computer to the same place on the new one, before the first build.
   It signs the app. Installed apps refuse an update signed with any other key, and it must never be committed.
3. Give git on the new computer push access to this repository.
4. Build with `ANDROID_HOME=~/Android/Sdk ./gradlew assembleRelease`. Publish as described above.
