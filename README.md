<p align="center">
  <img src="app/src/main/res/drawable-nodpi/orphic_note.png" width="84" height="84" alt="Orphic icon" />
</p>

<h1 align="center">orphic.</h1>

<p align="center">
  <strong>Fall under the sound.</strong><br />
  Free, ad-free, privacy-first Android music player built with Kotlin Multiplatform, Compose Multiplatform, and Media3.
</p>

<p align="center">
  <a href="https://github.com/Anonymous-Ekansh/Orphic/releases/latest">
    <img alt="Download APK" src="https://img.shields.io/badge/Download-v0.5.0%20APK-b6ff3b?labelColor=111216&style=for-the-badge" />
  </a>
</p>

<p align="center">
  <img alt="Android 8+" src="https://img.shields.io/badge/Android-8.0%2B%20(SDK%2035)-23262e" />
  <img alt="KMP" src="https://img.shields.io/badge/Kotlin-Multiplatform-23262e" />
  <img alt="Compose" src="https://img.shields.io/badge/UI-Compose%20Multiplatform-23262e" />
  <img alt="No Ads" src="https://img.shields.io/badge/Ads%20%26%20Telemetry-None-23262e" />
</p>

---

No mandatory account. No ads. No tracking. No paid backend. Your library, play history, and preferences stay on your device, and optional service credentials are encrypted separately with **Android Keystore AES-256-GCM**.

## Features

- **Discovery & Search**
  - Instant cold-start Home cache (`HomeFeedCache`) with Spotlight, **Speed dial** (3×2 grid), **Forgotten favourites**, **Moods & vibes**, **Quick picks**, and **In rotation**.
  - **Mashup & Remixes** appears below the main recommendations and filters for official videos or popular uploads with explicit remix or mashup tags.
  - Clean Search tabs: **`Songs`** · **`Artists`** · **`Suggestions`** (live top trending), with autocomplete hints, 10 pixel-art mood scenes, 12 quick-open artists, and persisted history.
  - Direct artist pages with **Top songs** above **Related artists** and automatic cross-provider deduplication.
- **Library, Stats & Playlist Import**
  - Favourites, local SAF audio files, playlist descriptions, track reordering, swipe-right to queue, and **one-tap Sync** for imported playlists.
  - Import from public **Spotify / YouTube Music links**, optional **YouTube Music** sign-in, or native **Spotify** email one-time-code sign-in with non-destructive merge/replace/copy prompts.
  - SQLDelight play history (`aura.db` v2) powering **Your recap** (30-day & All-time top tracks, artists, minutes, and shareable text recap).
- **Now Playing, Lyrics & Widgets**
  - Switch between **Song** and **Video** for supported online tracks. Watch inline or in fullscreen while audio continues. If no official video is available, the player displays cover art.
  - **Twin-Harmonic Ribbon** progress bar with smooth Bézier dual counter-phasing waves and a glowing diamond thumb across Now Playing, Lyrics, MiniPlayer, and home-screen widgets.
  - Dynamic album-art ambient glow & accent extraction (paused automatically in AMOLED mode or reduced motion).
  - Synced lyrics from [LRCLIB](https://lrclib.net/docs) with offline cache, tap-to-seek, smooth distance fade, and **`1080×1350` PNG lyric cards** using bundled **Pixelify Sans** & **Outfit**.
  - Two frosted album-art home-screen widgets: **Orphic Glass Bar (4×1)** and **Orphic Poster (4×2)** with live lightweight partial progress updates.
  - Unified cached **`ArtworkLoader`** (memory LRU + disk cache, YouTube thumbnail fallback, local `file://` & `content://` support) shared across Media3 notifications, lockscreen, Bluetooth, and widgets.
- **Audio & Privacy**
  - Built-in **5-band Equalizer & Bass Boost** with 7 presets + system EQ launcher.
  - Bounded **256 MB** Media3 stream cache (toggleable & clearable), speed (`0.75×`–`2.0×`), pitch (`0.75×`–`1.5×`), skip silence, loudness normalization, sleep timer, and live **Signal path** readout.
  - Optional encrypted **ListenBrainz** scrobbling, **JSON backup/restore**, redacted **diagnostic log export**, and automatic **GitHub release checks** with release notes, direct APK links and manual checks in Settings.
  - Themes: `System`, `Dark`, `AMOLED`, and `Light` — respecting OS animation and Battery Saver settings.

## Sources & Provenance

| Source | Role |
|---|---|
| **Device** | Local audio files imported via Android Storage Access Framework (files stay in place). |
| **YouTube** | Discovery, search, playlists, and on-demand audio streaming. |
| **Spotify** | Discovery, metadata, and playlist import — never streams directly; matched tracks display **`Spotify · via YouTube`** provenance and pass independent YouTube verification before playback. |
| **LRCLIB** | Time-synced lyrics cached locally (`lyrics_cache.json`). |

Only play audio you have permission to access.

## Architecture & Storage

```text
app/                Android entry point, Media3 service, EQ, ArtworkLoader, widgets, Keystore & WebView
ui/                 Compose Multiplatform screens, design system & Twin-Harmonic Ribbon
shared/             KMP domain models, providers, matching, SQLDelight history & encrypted stores
core/designsystem/  Brand assets & SIL OFL font licenses
```

| File | Contents |
|---|---|
| `aura.db` | SQLDelight v2 — imported local audio + play event history |
| `listening.json` | Playlists, favourites, recent tracks & settings (backup-safe) |
| `home_cache.json` | Instant cold-start Home discovery snapshot |
| `lyrics_cache.json` | Bounded offline synced lyrics cache |
| `auth_session.bin` / `spotify_session.bin` / `scrobble_session.bin` | Encrypted optional tokens (excluded from backups & logs) |

## Build

Requires **JDK 17** and **Android SDK 35**.

```sh
# Run offline unit tests and build the APK
./gradlew :shared:jvmTest :app:assembleDebug

# Install or upgrade in place (keeps existing data & sessions)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Opt-in checks:

```sh
./gradlew :shared:liveProviderTest       # live metadata checks (no audio)
./gradlew :app:assembleDebugAndroidTest  # loopback-HTTPS playback test
```

See [docs/STATUS.md](docs/STATUS.md) for verification logs and deferred items (Android Auto `MediaLibraryService`, dual-deck crossfade, offline downloads for remote streams).

## Credits & License

- Bundled typography under SIL OFL: [Pixelify Sans](core/designsystem/licenses/pixelifysans.txt) and [Outfit](core/designsystem/licenses/outfit.txt).
- Built with Kotlin Multiplatform, Compose Multiplatform, AndroidX Media3, SQLDelight, Ktor, Coil 3, Koin, and [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).
