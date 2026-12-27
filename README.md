<div align="center">

  <a href="https://github.com/Anonymous-Ekansh/Orphic">
    <img src="docs/brand/hero.png" width="840" alt="orphic. — fall under the sound" />
  </a>

  <br /><br />

  <p>
    <strong>A free, ad-free, privacy-first Android music player</strong><br />
    built with Kotlin Multiplatform, Compose Multiplatform, and Media3.
  </p>

  <p>
    <a href="https://github.com/Anonymous-Ekansh/Orphic/releases/latest">
      <img alt="Download v0.7.0 APK" src="https://img.shields.io/badge/Download-v0.7.0%20APK-b6ff3b?labelColor=101014&style=for-the-badge" />
    </a>
    &nbsp;
    <a href="https://github.com/Anonymous-Ekansh/Orphic/stargazers">
      <img alt="GitHub Stars" src="https://img.shields.io/github/stars/Anonymous-Ekansh/Orphic?style=for-the-badge&color=b6ff3b&labelColor=101014" />
    </a>
  </p>

  <p>
    <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B%20(SDK%2035)-1c1c24?style=flat-square" />
    <img alt="Kotlin Multiplatform" src="https://img.shields.io/badge/Kotlin-Multiplatform-1c1c24?style=flat-square" />
    <img alt="Compose Multiplatform" src="https://img.shields.io/badge/UI-Compose%20Multiplatform-1c1c24?style=flat-square" />
    <img alt="No Ads" src="https://img.shields.io/badge/Ads-None-1c1c24?style=flat-square" />
    <img alt="License GPL-3.0" src="https://img.shields.io/badge/License-GPL--3.0-1c1c24?style=flat-square" />
    <img alt="Offline Tests" src="https://img.shields.io/badge/Tests-103%20passing-b6ff3b?labelColor=1c1c24&style=flat-square" />
  </p>

  <p>
    <a href="#showcase">Showcase</a> &middot;
    <a href="#features">Features</a> &middot;
    <a href="#sources--provenance">Sources</a> &middot;
    <a href="#architecture">Architecture</a> &middot;
    <a href="#build">Build</a> &middot;
    <a href="#support">Support</a>
  </p>

</div>

---

## About

Orphic pairs a minimalist, retro-pixel identity (**Pixelify Sans** and **Outfit** on obsidian `#050508`, pure black AMOLED, and crisp Light surfaces with restrained `#B6FF3B` lime accents) with modern music discovery, glassmorphic controls, synced lyrics, video mode, and local library management.

- **No mandatory account.** Open the app and start listening immediately.
- **No ads and no paid backend.** Runs on-device against public catalogues and your own files.
- **Privacy by default.** Library, play history, downloads, and preferences stay local. Optional service credentials are encrypted separately with **Android Keystore AES-256-GCM** and excluded from backups and diagnostic logs.

## Privacy

- Search queries go only to the selected catalogue providers (YouTube / Spotify), and lyric lookups go to LRCLIB.
- First-launch listener count sync via Firebase is **optional** (toggleable before continuing): when enabled, only your entered name, optional nickname, anonymous install ID, app version, and last-open timestamp are written. Your music library and play history are never uploaded.

---

## Showcase

<div align="center">
  <table>
    <tr>
      <td width="33%" align="center">
        <img src="docs/screenshots/home.png" alt="Home screen" width="100%" /><br />
        <sub><b>Home &amp; Speed Dial</b></sub>
      </td>
      <td width="33%" align="center">
        <img src="docs/screenshots/now_playing.png" alt="Now Playing" width="100%" /><br />
        <sub><b>Now Playing &amp; Video Mode</b></sub>
      </td>
      <td width="33%" align="center">
        <img src="docs/screenshots/mood.png" alt="Mood Station" width="100%" /><br />
        <sub><b>Dedicated Mood Stations</b></sub>
      </td>
    </tr>
    <tr>
      <td width="33%" align="center">
        <img src="docs/screenshots/search.png" alt="Search and Moods" width="100%" /><br />
        <sub><b>Search &amp; Pixel Moods</b></sub>
      </td>
      <td width="33%" align="center">
        <img src="docs/screenshots/library.png" alt="Library" width="100%" /><br />
        <sub><b>Library &amp; History</b></sub>
      </td>
      <td width="33%" align="center">
        <img src="docs/screenshots/settings.png" alt="Settings" width="100%" /><br />
        <sub><b>Settings &amp; Controls</b></sub>
      </td>
    </tr>
  </table>
</div>

### Shareable Lyric Cards

<div align="center">
  <img src="docs/screenshots/lyrics_card.png" width="380" alt="Orphic shareable lyrics card" /><br />
  <sub><b>Exported 1080x1350 PNG card rendered with Pixelify Sans, Outfit, and adaptive artwork tint</b></sub>
</div>

### Home Screen Widgets

<div align="center">
  <img src="docs/screenshots/widget.png" width="540" alt="Orphic frosted glass home screen widget" /><br />
  <sub><b>Orphic Glass Bar (4x1) with blurred artwork backdrop and live Twin-Harmonic Ribbon progress</b></sub>
</div>

---

## Features

### Discovery & Recommendations
- **Global cold start.** New listeners receive balanced multi-genre charts and discovery feeds without regional skew.
- **On-device taste engine.** Ranks candidates using favourites, **substantial listens** (`>= 60%` of duration or `>= 60s`), play history grouped by time of day (`Morning` / `Afternoon` / `Evening` / `Night`), and forgotten favourites.
- **Graph-based picks.** Queries related-track relationships to surface new similar artists, deduplicates cross-provider matches, filters spam tags (`slowed`, `reverb`, `nightcore`, `8d audio`), and enforces artist diversity.
- **Dedicated Mood Stations.** 10 pixel-art mood stations (`Feel good`, `Focus`, `Chill`, `Workout`, `Romance`, `Party`, `Rainy day`, `Late drive`, `Sleep`, `Morning`) with **Play**, **Shuffle**, **New mix** rotation, and in-place switcher pills.
- **Negative feedback.** Hide tracks (**Not interested**) or artists (**Hide \<artist\>**) directly from track options, with **Reset hidden items** in Settings.
- **Home & Search.** Cold-start Home cache (`HomeFeedCache`), Spotlight cards, 3x2 **Speed dial**, **Mashup & Remixes**, deduplicated artist pages, and Search tabs for **`Songs`** &middot; **`Artists`** &middot; **`Suggestions`**.

### Playback, Video & Widgets
- **Decoupled Video Mode.** Toggle between **Song** and **Video** inline or fullscreen while audio plays continuously via a synced secondary Media3 video follower, falling back cleanly to cover art when no official video exists.
- **Twin-Harmonic Ribbon.** Smooth quadratic Bezier dual-wave progress bar with a diamond thumb across Now Playing, Lyrics, MiniPlayer, and home-screen widgets.
- **Unified Artwork Loader.** Shared LRU and disk-cached `ArtworkLoader` powering Media3 notifications, lockscreen controls, Bluetooth, and both widgets (**Orphic Glass Bar 4x1** and **Orphic Poster 4x2**).
- **Audio controls.** Built-in **5-band Equalizer & Bass Boost** (7 presets plus system EQ launcher), bounded **256 MB** stream cache, independent **speed** (`0.75x`–`2.0x`) and **pitch** (`0.75x`–`1.5x`), skip silence, loudness normalization, sleep timer, and live **Signal path** readout.

### Lyrics, Library & Privacy
- **Synced lyrics & lyric cards.** Time-synced lyrics from [LRCLIB](https://lrclib.net/docs) cached offline, tap-to-seek, and **`1080x1350` PNG lyric cards** rendered with bundled **Pixelify Sans** and **Outfit**.
- **Library & playlist import.** Local SAF audio files (kept in place), favourites, descriptions, track reordering, swipe-right to queue, and **one-tap Sync** for playlists imported from public links, optional **YouTube Music** sign-in, or native **Spotify** email one-time-code sign-in.
- **Stats & backups.** SQLDelight `aura.db` (v3, non-destructive migrations) powers **Your recap** (30-day and all-time top tracks, artists, minutes, and shareable text recap), JSON backup/restore, redacted diagnostic log export, and optional encrypted **ListenBrainz** scrobbling.
- **Updates & themes.** Launch-time GitHub Releases check with release notes and direct APK download link. Four themes (`System`, `Dark`, `AMOLED`, `Light`) honoring OS motion and Battery Saver settings.

---

## Sources & Provenance

| Source | Role |
|---|---|
| **Device** | Local audio files imported through Android Storage Access Framework (files stay in place). |
| **YouTube** | Discovery, search, playlists, related tracks, and on-demand audio/video playback. |
| **Spotify** | Discovery, metadata, and playlist import — matched tracks are independently verified before playback. |
| **LRCLIB** | Time-synced lyrics cached locally (`lyrics_cache.json`). |

Only play audio you have permission to access.

---

## Architecture

```text
app/                Android entry point, Media3 service, VideoDeck, EQ, ArtworkLoader, widgets & Keystore
ui/                 Compose Multiplatform screens, design system, Mood Stations & Twin-Harmonic Ribbon
shared/             KMP domain models, recommendation engine, providers, SQLDelight & atomic stores
core/designsystem/  Brand assets & SIL OFL font licenses
docs/               STATUS.md, brand banner & README screenshots
```

| Local File | Contents |
|---|---|
| `aura.db` | SQLDelight v3 — imported local audio and play history (with `hour_of_day`) |
| `listening.json` | Playlists, favourites, recent tracks, hidden filters, and settings (backup-safe) |
| `home_cache.json` | Cold-start Home discovery snapshot (v2) |
| `lyrics_cache.json` | Bounded offline synced lyrics cache |
| `listener.bin` | Encrypted optional listener welcome profile (`noBackupFilesDir`) |
| `auth_session.bin` / `spotify_session.bin` / `scrobble_session.bin` | Encrypted optional tokens (never included in backups or logs) |

---

## Build

Requires **JDK 17** and **Android SDK 35**.

```sh
# Run deterministic unit tests and build the debug APK
./gradlew :shared:jvmTest :app:assembleDebug

# Install or upgrade in place (preserves aura.db, playlists, and sessions)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Optional verification commands:

```sh
./gradlew :shared:liveProviderTest       # Opt-in live metadata checks (no audio)
./gradlew :app:assembleDebugAndroidTest  # Loopback-HTTPS playback instrumentation test
```

See [docs/STATUS.md](docs/STATUS.md) for recent milestones, verification results, and deferred roadmap items.

---

## Support

If you find Orphic useful, consider starring the repository on GitHub so more listeners can discover it.

- **Email:** [helloworldiamekansh@gmail.com](mailto:helloworldiamekansh@gmail.com) (also in **Settings → Support → Contact us**)
- **Issues:** [github.com/Anonymous-Ekansh/Orphic/issues](https://github.com/Anonymous-Ekansh/Orphic/issues)

---

## Credits & License

- Released under the [GNU General Public License v3.0](LICENSE).
- Bundled typography under SIL OFL: [Pixelify Sans](core/designsystem/licenses/pixelifysans.txt) and [Outfit](core/designsystem/licenses/outfit.txt).
- Built with Kotlin Multiplatform, Compose Multiplatform, AndroidX Media3, SQLDelight, Ktor, Coil 3, Koin, and [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).
