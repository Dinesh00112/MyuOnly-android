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
  to change the song, up or down to pause or play, and double tap to leave. If you allow it,
  a notification runs as a light around the edge and shows in a small card, in place of the phone's own pop-up and sound.
  The app looks at notifications only while this screen shows, and never keeps or sends them.
- **Updates:** the app looks for a newer version now and then, fetches it, and asks you to restart; you can say later.
  Library, then Version, checks at once.
- **Party mode:** up to ten phones join one phone by QR code or a six-digit code, and play the same music in time with it,
  on the same Wi-Fi or hotspot or over mobile data.
- **Backup:** save and restore your library as a file.

## Requirements

Android 8.0 or newer. Picking your own colour needs Android 11 or newer.

## Install

1. Download the APK from this repository's **Releases** page.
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
