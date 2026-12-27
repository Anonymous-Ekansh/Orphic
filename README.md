<div align="center">

  <img src="app/src/main/res/drawable-nodpi/orphic_note.png" width="96" height="96" alt="Orphic Icon" />

  <h1>orphic.</h1>

  <p>
    <strong>Fall under the sound.</strong><br />
    A free, ad-free, privacy-first Android music player built with Kotlin Multiplatform, Compose Multiplatform, and Media3.
  </p>

  <p>
    <a href="#-showcase">Showcase</a> •
    <a href="#-features">Features</a> •
    <a href="#-sources--provenance">Sources</a> •
    <a href="#-architecture">Architecture</a> •
    <a href="#-build">Build</a> •
    <a href="#-support">Support</a>
  </p>

  <p>
    <a href="https://github.com/Anonymous-Ekansh/Orphic/releases/latest">
      <img alt="Latest Release" src="https://img.shields.io/badge/Download-v0.6.0%20APK-b6ff3b?labelColor=111216&style=for-the-badge" />
    </a>
  </p>

  <p>
    <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B%20(SDK%2035)-1f222b?style=flat-square" />
    <img alt="Kotlin Multiplatform" src="https://img.shields.io/badge/Kotlin-Multiplatform-1f222b?style=flat-square" />
    <img alt="Compose Multiplatform" src="https://img.shields.io/badge/UI-Compose%20Multiplatform-1f222b?style=flat-square" />
    <img alt="No Ads" src="https://img.shields.io/badge/Ads-None-1f222b?style=flat-square" />
    <img alt="Offline Tests" src="https://img.shields.io/badge/Tests-101%20passing-b6ff3b?labelColor=1f222b&style=flat-square" />
  </p>

</div>

---

## About

Orphic pairs a minimalist, subtly retro-pixel identity (**Pixelify Sans** + **Outfit** over obsidian, AMOLED, and crisp light surfaces) with modern music discovery, smooth glassmorphic controls, synced lyrics, video mode, and local library management.

- **No mandatory account.** Start listening immediately.
- **No ads and no paid backend.** Everything runs on-device against public catalogues and your own files.
- **Privacy by default.** Library, history, and preferences stay local; optional service credentials are encrypted separately with **Android Keystore AES-256-GCM** and excluded from backups and logs.

---

## 📸 Showcase

<div align="center">
  <table>
    <tr>
      <td width="33%" align="center">
        <img src="docs/screenshots/home.png" alt="Home screen" width="100%" /><br />
        <sub><b>Home &amp; Speed Dial</b></sub>
      </td>
      <td width="33%" align="center">
        <img src="docs/screenshots/now_playing.png" alt="Now Playing" width="100%" /><br />
        <sub><b>Now Playing &amp; Video Toggle</b></sub>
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

---

## ✨ Features

### Discovery & recommendations
- **Global, region-neutral cold start:** New listeners get balanced multi-genre charts and discovery feeds—no forced regional skew.
- **Taste-aware on-device engine:** Builds a weighted profile from favourites, **substantial listens** (`≥ 60%` of track duration or `≥ 60s`), play history by time of day (`Morning` / `Afternoon` / `Evening` / `Night`), and forgotten favourites.
- **Graph-based picks:** Uses related-track relationships to surface genuinely new similar artists, deduplicates cross-provider matches, filters spam tags (`slowed`, `reverb`, `nightcore`, `8d audio`), and enforces artist diversity.
- **Dedicated Mood Stations:** 10 pixel-art mood stations (`Feel good`, `Focus`, `Chill`, `Workout`, `Romance`, `Party`, `Rainy day`, `Late drive`, `Sleep`, `Morning`) with **Play**, **Shuffle**, **New mix** rotation, and in-place mood switcher pills—without redirecting to Search.
- **Negative feedback:** One tap for **Not interested** or **Hide \<artist\>** in track options, plus **Reset hidden items** in Settings.
- **Home & Search:** Cold-start Home cache (`HomeFeedCache`), Spotlight hero cards, 3×2 **Speed dial**, **Mashup & Remixes**, direct deduplicated artist pages, and Search tabs for **`Songs`** · **`Artists`** · **`Suggestions`**.

### Playback, video & widgets
- **Decoupled Video Mode:** Switch between **Song** and **Video** inline or fullscreen while audio plays continuously via a synced secondary Media3 video follower, with graceful fallback to cover art if no official video is available.
- **Twin-Harmonic Ribbon:** Smooth quadratic Bézier dual-wave progress bar with a glowing diamond thumb across Now Playing, Lyrics, MiniPlayer, and home-screen widgets.
- **Unified Artwork Loader:** Shared LRU + disk-cached `ArtworkLoader` powering Media3 notifications, lockscreen controls, Bluetooth, and both home-screen widgets (**Orphic Glass Bar 4×1** and **Orphic Poster 4×2**).
- **Audio controls:** Built-in **5-band Equalizer & Bass Boost** (7 presets + system EQ launcher), bounded **256 MB** stream cache, independent **speed** (`0.75×`–`2.0×`) and **pitch** (`0.75×`–`1.5×`), skip silence, loudness normalization, sleep timer, and live **Signal path** readout (`OPUS`, bitrate, sample rate, channels).

### Lyrics, library & privacy
- **Synced lyrics & shareable cards:** Time-synced lyrics from [LRCLIB](https://lrclib.net/docs) cached locally for offline replay, tap-to-seek, and **`1080×1350` PNG lyric cards** rendered with bundled **Pixelify Sans** and **Outfit**.
- **Library & playlist import:** Local SAF audio files (stay in place), favourites, custom descriptions, track reordering, swipe-right to queue, and **one-tap Sync** for playlists imported from public links, optional **YouTube Music** sign-in, or native **Spotify** email one-time-code sign-in.
- **Stats & backups:** SQLDelight `aura.db` (v3, non-destructive migrations) powers **Your recap** (30-day & all-time top tracks, artists, minutes, and shareable text recap), JSON backup/restore, redacted diagnostic log export, and optional encrypted **ListenBrainz** scrobbling.
- **Updates & themes:** Launch-time GitHub Releases check with release notes and direct APK download link. Four themes (`System`, `Dark`, `AMOLED`, `Light`) honoring OS motion and Battery Saver settings.

---

## 🔗 Sources & Provenance

| Source | Role |
|---|---|
| **Device** | Local audio files imported through Android Storage Access Framework (files stay in place). |
| **YouTube** | Discovery, search, playlists, related tracks, and on-demand audio/video playback. |
| **Spotify** | Discovery, metadata, and playlist import — matched tracks are independently verified before playback. |
| **LRCLIB** | Time-synced lyrics cached locally (`lyrics_cache.json`). |

Only play audio you have permission to access.

---

## 🧱 Architecture

```text
app/                Android entry point, Media3 service, VideoDeck, EQ, ArtworkLoader, widgets & Keystore
ui/                 Compose Multiplatform screens, design system, Mood Stations & Twin-Harmonic Ribbon
shared/             KMP domain models, recommendation engine, providers, SQLDelight & atomic stores
core/designsystem/  Brand assets & SIL OFL font licenses
docs/               STATUS.md & README screenshots
```

| Local File | Contents |
|---|---|
| `aura.db` | SQLDelight v3 — imported local audio + play history (with `hour_of_day`) |
| `listening.json` | Playlists, favourites, recent tracks, hidden filters & settings (backup-safe) |
| `home_cache.json` | Instant cold-start Home discovery snapshot (v2) |
| `lyrics_cache.json` | Bounded offline synced lyrics cache |
| `listener.bin` | Encrypted optional listener welcome profile (`noBackupFilesDir`) |
| `auth_session.bin` / `spotify_session.bin` / `scrobble_session.bin` | Encrypted optional tokens (never included in backups or logs) |

---

## 🛠️ Build

Requires **JDK 17** and **Android SDK 35**.

```sh
# Run deterministic unit tests and build the debug APK
./gradlew :shared:jvmTest :app:assembleDebug

# Install or upgrade in place (preserves aura.db, playlists & sessions)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Optional verification commands:

```sh
./gradlew :shared:liveProviderTest       # Opt-in live metadata checks (no audio)
./gradlew :app:assembleDebugAndroidTest  # Loopback-HTTPS playback instrumentation test
```

See [docs/STATUS.md](docs/STATUS.md) for recent milestones, verification results, and deferred roadmap items.

---

## 📬 Support

Questions, bug reports, or feedback?
- **Email:** [helloworldiamekansh@gmail.com](mailto:helloworldiamekansh@gmail.com) (also available in **Settings → Support → Contact us**)
- **Issues:** [github.com/Anonymous-Ekansh/Orphic/issues](https://github.com/Anonymous-Ekansh/Orphic/issues)

---

## Credits & License

- Bundled typography under SIL OFL: [Pixelify Sans](core/designsystem/licenses/pixelifysans.txt) and [Outfit](core/designsystem/licenses/outfit.txt).
- Built with Kotlin Multiplatform, Compose Multiplatform, AndroidX Media3, SQLDelight, Ktor, Coil 3, Koin, and [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).
