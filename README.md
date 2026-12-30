# Oryth for Android

**Oryth** (say "Oh-rith") stands for uninterrupted rhythm. It was called μOnly before version 2.0. A light Android music player for songs and film albums. It plays sound only, with no video.

> **Please read first.** The app gets audio from YouTube without ads. That is against YouTube's Terms of Service, so it
> can stop working at any time. It is meant for personal use. All music belongs to its owners.

## Features

- **Search** songs and films. A film opens as an album and plays through in order before similar songs follow.
- **Profile:** your account, playlists, liked songs, recently and most played, a queue you can reorder, offline downloads (five at a time, the rest wait, with speed and time left; pause, cancel or delete one or several), and a Storage page that shows what uses space and clears it.
- **Player:** lyrics, swipe gestures, a mini player, sleep timer, shuffle and repeat.
- **Sound:** automatic, low, medium or high quality.
- **Looks:** light and dark themes, seven colours or your own, a matching app icon, beat lights with adjustable
  sensitivity, home screen widgets.
- **Feel:** optional haptics, including vibration with the beat while the full player is open.
- **On its side:** turn the phone and the player opens by itself, without the phone's bars, and the screen stays on.
- **Full screen:** only the song and the time on a dim, black screen that stays on, without the phone's bars. Swipe sideways
  to change the song, up or down to pause or play, and double tap to leave.
- **Updates:** when it starts, the app looks for a newer version, asks once, then downloads, closes once to install and removes the downloaded file; you can say later.
  Profile, then About, then "Check for updates" checks at once, and asks before it downloads.
- **What’s new and a tour:** a box after each update says what changed, and a tour walks you through the app once, lighting up each thing. Skip it or finish it and it does not come back, also after updates or a restore. What’s new is under About, and the tour under Help.
- **Help:** Profile, then Help, has the tour and answers to common questions, with a search box.
- **Found a bug?** Profile, then About, lets anyone report a problem or an idea without a GitHub account.
- **Party mode:** up to ten phones join one phone by QR code or a six-digit code, and play the same music in time with it,
  on the same Wi-Fi or hotspot or over mobile data.
- **Suggestions:** quick picks, mixes and new songs, worked out on the phone from what you play, like and skip.
- **Backup:** save and restore your library as a file, or sign in with Google to keep it in a hidden folder of your own Drive.
  Signing in is optional.

## Requirements

Android 8.0 or newer. Picking your own colour needs Android 11 or newer.

## Install

1. Download the APK from the [releases page](https://github.com/Dinesh00112/Oryth-android/releases). The newest version is on top, and older ones stay there.
   To go back to an older version, remove the newer app first. That also removes its songs and playlists, so save them first.
2. Open the file on your phone.
3. When Android asks, allow your browser or file manager to install apps.

## Using it

| To | Do this |
| --- | --- |
| Show lyrics | Swipe up on the full player |
| Close the player | Swipe down |
| Change song | Swipe left or right on the cover or mini player |
| Add to a playlist or queue | Tap the three dots beside a song |
| Start or join a party | Profile, then Party mode |
| Change settings | Profile, then the gear |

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

## Branches

Work and try things on `dev`. `main` holds only what is meant for everyone: merge `dev` into it when a version is ready
to go out, and publish only from `main`. On a new computer, start with `git switch dev`.

## Publishing an update

On `dev`, raise `versionCode` and `versionName` in `app/build.gradle.kts` and commit. Then merge `dev` into `main` and, on `main`, run `./publish.sh "What is new"`.
Add `--required` when older versions must update before they can be used. The app is signed on your computer;
the signing key is never in this repository.
Installed apps read the `releases` branch, which holds only the newest version. From there the [Release workflow](.github/workflows/release.yml) adds it to the
[releases page](https://github.com/Dinesh00112/Oryth-android/releases), which keeps every version. Do not delete old ones there.

### Publishing from anywhere

With the signing key stored as a secret, GitHub can do the above without your computer, also from a phone's browser:
[Actions, Publish an update](https://github.com/Dinesh00112/Oryth-android/actions/workflows/publish.yml), Run workflow.
"Try without publishing" builds and checks the app and leaves it under Artifacts to install and try. "Publish to everyone" works only on `main`.

To store the key, once: run `base64 -w0 ~/.android/debug.keystore` on the computer that has it, and paste the result as the value of a
[new repository secret](https://github.com/Dinesh00112/Oryth-android/settings/secrets/actions/new) named `SIGNING_KEY`. Never put it anywhere else.

## Reports from the app

The app leaves what people write at a public [ntfy.sh](https://ntfy.sh) topic. The [Reports workflow](.github/workflows/reports.yml)
runs from `main`, collects it twice an hour and opens an issue labelled `from-app`, so neither the app nor this repository holds a GitHub key.
ntfy.sh keeps a message for 12 hours, so one is lost if the workflow does not run for that long. Close bad reports instead of deleting
them, as a deleted one can come back within those 12 hours.

## Setting up another computer

1. Install JDK 17 and the Android SDK (platform 36), and clone this repository.
2. Copy `~/.android/debug.keystore` from the old computer to the same place on the new one, before the first build.
   It signs the app. Installed apps refuse an update signed with any other key, and it must never be committed.
3. Give git on the new computer push access to this repository.
4. Build with `ANDROID_HOME=~/Android/Sdk ./gradlew assembleRelease`. Publish as described above.
