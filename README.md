<div align="center">
  <a href="https://github.com/Anonymous-Ekansh/Orphic">
    <img src="docs/brand/hero.png" width="760" alt="Orphic" />
  </a>

  <p>A free, open-source, ad-free Android music player built with Kotlin Multiplatform, Compose Multiplatform, and Media3.</p>

  <p>
    <a href="https://github.com/Anonymous-Ekansh/Orphic/releases/latest">
      <img alt="Download v0.7.0 APK" src="docs/brand/badges/download.svg" />
    </a>
  </p>

  <p>
    Android 8.0+ &middot; GPL-3.0 &middot; No ads or mandatory account
  </p>
</div>

Orphic streams music from public catalogues, plays local audio files from your device, and keeps your library, history, and preferences on the phone.

## Download and install

1. Open the [latest release](https://github.com/Anonymous-Ekansh/Orphic/releases/latest).
2. Under **Assets**, tap `orphic-v0.7.0-android.apk` to download it.
3. Open the downloaded file on your Android phone. If prompted, allow your browser or file manager to install apps from that source.
4. Orphic checks GitHub Releases when you open the app and lets you know when a newer version is available.

If you installed an earlier debug-signed build before `v0.7.0` release signing was added, export a backup from **Settings**, uninstall the old app once, and install the latest release APK. Future signed releases upgrade in place. Changes merged to `main` after `v0.7.0` (including Autoplay radio) will be included in the next release.

## Screenshots

<div align="center">
  <table>
    <tr>
      <td width="33%" align="center">
        <img src="docs/screenshots/home.png" alt="Home screen" width="100%" /><br />
        <sub>Home</sub>
      </td>
      <td width="33%" align="center">
        <img src="docs/screenshots/now_playing.png" alt="Now Playing" width="100%" /><br />
        <sub>Now Playing</sub>
      </td>
      <td width="33%" align="center">
        <img src="docs/screenshots/mood.png" alt="Mood station" width="100%" /><br />
        <sub>Mood stations</sub>
      </td>
    </tr>
    <tr>
      <td width="33%" align="center">
        <img src="docs/screenshots/search.png" alt="Search" width="100%" /><br />
        <sub>Search</sub>
      </td>
      <td width="33%" align="center">
        <img src="docs/screenshots/library.png" alt="Library" width="100%" /><br />
        <sub>Library</sub>
      </td>
      <td width="33%" align="center">
        <img src="docs/screenshots/settings.png" alt="Settings" width="100%" /><br />
        <sub>Settings</sub>
      </td>
    </tr>
  </table>
  <p>
    <img src="docs/screenshots/lyrics_card.png" width="320" alt="Shareable lyrics card" />
    &nbsp;&nbsp;&nbsp;&nbsp;
    <img src="docs/screenshots/widget.png" width="440" alt="Home screen widget" />
  </p>
  <sub>Shareable lyrics card and home screen widget</sub>
</div>

## Features

- **Discovery and recommendations:** Home feed, mood stations, mashups and remixes, artist pages, and Autoplay radio when a queue nears the end. Recommendations adapt on-device from favourites, playlists, listen completion, replays, skips, and related-artist graphs.
- **Side B** builds a mix between two songs you pick. Swap, move or keep middle tracks and save the result as a playlist. Recommendations use metadata and listening signals, without claiming measured tempo or key.
- **Playlist downloads** are available in Library, supported browsed playlists and albums, For you, Daily Mixes, moods, Side B and Queue. Stop a batch from Library → Local and restart it to skip completed copies. Browsed collections get an ordered library snapshot. Batch jobs require the app process to stay alive.
- **Available offline** checks a playlist for readable files and completed downloads. Play available keeps the original order and duplicates and stops unavailable files from falling back to streaming.
- **For you:** After about ten seconds of listening or a favourite, Home and For you can suggest similar music from tracks already available to the app. This row needs no additional provider call. Opening For you can request related tracks and searches from providers. The screen includes Made for You, Discover Weekly, On Repeat, Rediscover, Late Night, Hidden Gems, Daily Mixes by language and genre, Continue the Vibe, Because You Played and Fresh Releases. It tags Hindi, Punjabi, Tamil, Telugu and other Indian music, and other languages, on the device. Comfort, Balanced and Explore levels set how much new music appears. The engine also uses local playlist and session co-occurrence for similar artists, song-to-song session transitions, forgotten favourites (long past listening, little recent listening), day-part and weekend context, diversity-aware ranking that avoids repeating the same artist, sound or language, and quality-driven exploration: a high skip rate shows fewer new artists. Play, skip, save, repeat and "Not for me" actions update the taste model and an on-device ranker. One play counts as one outcome: a completion and a skip never both count. Listening stats include a summary of recommendation quality. Settings include a language and genre picker.
- **Audio playback** supports background listening, queue and position restoration, independent speed and pitch, skip silence, normalization using source metadata, ReplayGain or on-device leveling, a sleep timer and source format details.
- **Devices** in playback settings opens Android output and Cast settings. Transfer the current queue as a JSON document containing public recording IDs, song metadata and position. Local files are omitted. Review the imported queue before resuming.
- **Browser remote** is off until started. Only use on a trusted private Wi-Fi network. Requests and the pairing code travel over unencrypted local HTTP. Anyone with the code can control playback or suggest a song. The phone owner chooses whether to search and add it. The session ends after 15 minutes, on leaving the app, or when disabled.
- **Android Auto** lets you browse favourites, playlists, on-device files and recent tracks. Select a song to play from its position in the collection, or use voice search for a saved playlist, song, artist or album. Pause history hides recent tracks from the car.
- **FLAC and AAC** files can be added from **Library → Local → Add audio**. Under **Streaming quality**, choose **Prefer lossless** or **Prefer AAC**. Orphic falls back to high quality when the provider has no playable stream in that format. **Signal path** shows the source actually decoded. AAC is lossy. FLAC playback does not guarantee bit-perfect output through Android, Bluetooth or a car stereo.
- **Sound controls** include a 10-band parametric EQ, reusable imported AutoEq headphone profiles, bass boost, balance, mono and up to 12 seconds of crossfade. Open **Equalizer** to adjust the current output. Crossfade defaults to off for gapless playback on compatible recordings.
- **Video mode:** Switch between audio and an official music video inline or fullscreen while audio keeps playing. Falls back to cover art if no video stream is available.
- **Lyrics and sharing:** Time-synced lyrics from [LRCLIB](https://lrclib.net/docs), with LyricsPlus and lyrics.ovh fallbacks with offline caching, tap-to-seek, and exportable PNG lyric cards. Word highlighting uses verified source timing when supplied. Tap Card or long-press a lyric to preview and share one to eight consecutive lines.
- **Library and offline files:** Import local audio files via Android's Storage Access Framework without moving them, play previously saved files, manage favourites and playlists, import playlists from public links or optional YouTube Music and Spotify sign-in, and export/restore JSON backups.
- **Customization and stats:** System, Dark, AMOLED, and Light themes that respect OS motion and Battery Saver settings, two home screen widgets, listening stats and recaps, and optional ListenBrainz scrobbling.

## Limitations

- Android only for now (no iOS or desktop builds yet).
- Orphic is distributed via GitHub Releases, not Google Play.
- Streaming availability and video mode depend on external public catalogues and may vary by recording or region.
- Spotify listings and imported playlists resolve playable YouTube streams when a matching recording is found. If no confident match exists, playback reports no match instead of substituting an unrelated track.
- Only play audio you have permission to access. Track and playlist downloads require you to confirm provider and rights-holder permission. Orphic cannot independently verify that permission. Only enable the optional 256 MB audio cache for streams you may store. Existing local files remain accessible.
- Remote playlist imports and download planning accept up to 10,000 tracks or 1,000 pages. Incomplete or looping page sequences are rejected before transfers begin. This limit does not apply to local playlists. Backups are limited to 10 MiB. Legacy files must contain recognizable library data.
- Crossfade requires a ready second decoder and turns off during video playback, repeat-one and end-of-track sleep. The sound processor accepts mono and stereo PCM16, PCM24, PCM32 and float. Device output may be converted. Bluetooth resume is optional and requires an identifiable headset.
- Android Auto uses the phone’s media library. A compatible host and an installation accepted by that host are required. The car interface is audio-only.

## Privacy

- **Skip non-music sections** is off by default. Enabling it sends the currently playing YouTube video ID and requested segment categories to SponsorBlock. Pause History and offline queues disable those lookups.
- **M3U8 export** preserves ordered public track links, including duplicates. Local files appear as comments without private paths or document grants.

- **Lyrics translation** is off by default. Choose Google (no key) or DeepL API Free (your own key) and confirm the target language. Viewing full or inline lyrics sends lyric text and language choices to the selected provider. DeepL receives lines with surrounding context. Its key is encrypted with Android Keystore and excluded from library backups. Choosing Original only or switching to Google removes the key. No automatic switching between providers occurs. In Google mode, romanized lyrics may also be sent to Google Input Tools with the detected language for a native-script retry. The selected service also receives your IP address. Translations are cached locally. Select **Original only** to stop future requests, or clear the lyrics cache to remove saved translations. A restored language preference alone does not grant permission.

- No ads, no required account, and no paid backend.
- Play events, ranking and recommendation rotation stay on your device unless you enable a separate listening integration. Names and nicknames stay local by default. **Include me in listener counts** is optional and off by default, including on upgrades. Configured builds offer it during setup and under **Settings → Library & privacy**.
- When enabled, Orphic signs in anonymously with Firebase and updates one Firestore record per anonymous ID on foreground visits. It sends the app version and a server timestamp. **Share profile with listener count** starts on for new profiles. With both switches on, the record includes your name and optional nickname. Switch profile sharing off before enabling counts to appear as “Listener”. Existing anonymous counts stay anonymous on upgrade. Firebase receives no music or search history. Turning it off stops new reports. It does not erase previous records or cancel a write already submitted. Pause history controls listening activity separately.
- Search, discovery and Autoplay send queries, artist names or recording IDs to YouTube and Spotify. Online suggestions can use names from your local library. Similar-artist lookups send artist names to Wikidata and MusicBrainz IDs to ListenBrainz Labs. Lyric lookup sends track titles and artist names to LRCLIB and, if needed, LyricsPlus and lyrics.ovh. Artwork and GitHub update checks also use the network.
- **Pause history** stops new play and search records, ListenBrainz submissions, personal Home queries and artist graph warm-up. Existing history stays saved. Pause history also removes the saved queue and disables position checkpoints. Explicit searches, streaming, online radio, general mixes, artwork and lyric lookups can still make requests.
- Optional Last.fm scrobbling verifies your session and submits the track, artist, album, duration and listen start time. Credentials are stored encrypted on this device. Pause History and offline mode stop new submissions.
- Optional ListenBrainz scrobbling sends track details while enabled. Restoring a backup cannot enable it. Manual JSON exports include local file references, playback preferences, recent tracks and saved queries in plain text. Per-output sound profiles and queue checkpoints stay on the device and are excluded from library exports.
- Optional YouTube Music, Spotify, and ListenBrainz credentials are encrypted with Android Keystore and excluded from backups and diagnostic logs.

## Build from source

Requirements: **JDK 17** and **Android SDK 35**.

```sh
git clone https://github.com/Anonymous-Ekansh/Orphic.git
cd Orphic

# Run unit tests and build the debug APK
./gradlew :shared:jvmTest :app:assembleDebug

# Install or upgrade on a connected Android device
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Optional checks:

```sh
./gradlew :shared:liveProviderTest       # Opt-in live metadata checks (no audio)
./gradlew :app:assembleDebugAndroidTest  # Playback instrumentation test
./gradlew :shared:jvmTest --tests "org.aura.core.SmartRecommendationEvalTest"  # Offline For You evaluation; report in shared/build/reports/recommendation-eval.txt
```

Public builds work without Firebase configuration. For the optional listener counter, provide the untracked `app/google-services.json` for `org.aura.player`, enable anonymous Authentication and use a Firestore database with the permissions in `firestore.rules`. The app does not need permission to read the collection. From a trusted administrator environment, [count documents](https://firebase.google.com/docs/firestore/query-data/aggregation-queries) in `listeners`, filtering on `lastActive` for an activity window. This estimates participating installations. Reinstalls can create new IDs and earlier records remain in the collection.

The optional `keystore.properties` file is excluded from git. To sign release builds locally, create `keystore.properties` at the repo root with `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`, then run `./gradlew :app:assembleRelease`.

## Project layout

```text
app/                Android app, Media3 playback service, downloads, widgets, and Keystore
ui/                 Compose Multiplatform screens and design system
shared/             KMP domain models, recommendation engine, providers, SQLDelight, and stores
core/designsystem/  Brand assets, bundled fonts, and font licenses
```

## Contributing

Bug reports, reproduction steps, and focused pull requests are welcome via [GitHub Issues](https://github.com/Anonymous-Ekansh/Orphic/issues).

- Keep domain, provider, and storage logic in `shared/`, Compose UI in `ui/`, and Android-specific audio/file code in `app/`.
- Keep `:shared:jvmTest` deterministic (put live network checks in `:shared:liveProviderTest`).
- Avoid adding new dependencies, secrets, telemetry, or destructive database migrations.
- Run `./gradlew :shared:jvmTest :app:assembleDebug` before opening a pull request.

For direct contact: [helloworldiamekansh@gmail.com](mailto:helloworldiamekansh@gmail.com) (also available in **Settings > Support > Contact us**).

## License

Orphic is licensed under the [GNU General Public License v3.0](LICENSE).

Bundled fonts are licensed under the SIL Open Font License: [Pixelify Sans](core/designsystem/licenses/pixelifysans.txt) and [Outfit](core/designsystem/licenses/outfit.txt).

Built with Kotlin Multiplatform, Compose Multiplatform, AndroidX Media3, SQLDelight, Ktor, Coil 3, Koin, and [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).
