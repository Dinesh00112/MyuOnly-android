# Privacy

Last changed on 29 December 2026.

μOnly has no accounts of its own, no ads, no tracking and no server of its own. What you play, like, skip, search for and add to playlists
is kept on your phone, and the suggestions are worked out there.

## Signing in with Google

Signing in is optional. When you do, μOnly asks for one permission: to keep its own data in your Google Drive
(`drive.appdata`). With it, the app

- saves your likes, playlists, listening history, hidden songs, and chosen languages, artists and actors in a hidden folder of your Drive,
- reads that file again to bring them back on another phone,
- reads the email address of the account, only to show you which one is used. It stays on your phone.

The app cannot see any other file in your Drive. The data goes straight from your phone to your Drive. The makers of μOnly do not
receive it, and it is not sold, shared, or used for ads or for training AI.

**To stop and delete:** in μOnly, open Profile, touch your account at the top, then "Sign out and delete the backup". You can also delete
the app's hidden data in Google Drive under Settings, Manage apps, and take back the permission at
[myaccount.google.com/connections](https://myaccount.google.com/connections).

## Other services the app talks to

As with any website, these can see your internet address.

- **YouTube and YouTube Music**, for searching, covers, similar songs and playing.
- **LRCLIB**, which gets a song's title and artist to find its lyrics.
- **GitHub**, to look for new versions.
- **Party mode** uses public MQTT servers when phones are not on the same Wi-Fi. What the phones say is encrypted.
- **Reports** you send from the About screen pass through ntfy.sh and are posted publicly on GitHub, with your app version, Android
  version and phone model.

If you turn on Android's own phone backup in Settings, Android also keeps a copy of your library in your Google account.

## Questions

Open an issue at [github.com/Dinesh00112/MyuOnly-android](https://github.com/Dinesh00112/MyuOnly-android/issues).
