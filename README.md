<p align="center">
  <img src="app/src/main/res/drawable-nodpi/orphic_note.png" width="88" height="88" alt="Orphic icon" />
</p>

<h1 align="center">orphic.</h1>

<p align="center">
  <strong>Fall under the sound.</strong><br />
  A free, ad-free, privacy-first music player for Android — built with Kotlin Multiplatform, Compose Multiplatform, and Media3.
</p>

<p align="center">
  <img alt="Platform" src="https://img.shields.io/badge/Android-8.0%2B%20(SDK%2035)-b6ff3b?labelColor=151619" />
  <img alt="Kotlin Multiplatform" src="https://img.shields.io/badge/Kotlin-Multiplatform-b6ff3b?labelColor=151619" />
  <img alt="Compose Multiplatform" src="https://img.shields.io/badge/UI-Compose%20Multiplatform-b6ff3b?labelColor=151619" />
  <img alt="Audio" src="https://img.shields.io/badge/Audio-Media3%20%2B%20OkHttp-b6ff3b?labelColor=151619" />
  <img alt="Privacy" src="https://img.shields.io/badge/Ads%20%26%20Telemetry-None-b6ff3b?labelColor=151619" />
</p>

---

Orphic brings together online music discovery, local audio files, playlist imports, synced lyrics, and refined playback controls with **no mandatory account, no ads, no tracking, and no paid backend**.

Your library, preferences, and listening history stay on your device. Optional service connections are encrypted separately with **Android Keystore AES-256-GCM** and are never written to backups or diagnostic logs.

## Highlights

### Discovery & Navigation
- **Home** — Swipeable **Spotlight** carousel, **Speed dial** (3×2 square artwork grid), **Keep listening**, horizontal **Moods & vibes** strip, **Rediscover favourites**, personalized style shelf, **Quick picks**, **Artists to explore**, **Featured playlists**, and a curated 5-row **In rotation** list.
- **Search** — Filter by **Songs**, **Albums**, or **Artists** across all sources or a single provider (local device searches stay on-device). Includes live top-trending **Suggestions**, **10 original pixel-art mood scenes**, **12 quick-open artists**, and persisted search history.
- **Direct Artist Pages** — Tapping an artist from **Try an artist** or **Artists to explore** opens their dedicated artist page immediately with **Top songs** first and **Related artists** underneath. Duplicate artist entries across providers are merged automatically.
- **Library** — Favourites, playlists (create, rename, delete, sort), recent listens, and **On device** audio files imported via Android's Storage Access Framework (per-file grants — no full-storage scanning).

### Playlist Import & Optional Accounts
- **Public playlist links (no login needed)** — Paste any `https://open.spotify.com/playlist/...`, `album/...`, `spotify:` URI, or YouTube Music playlist URL to import tracks right away with real display titles.
- **YouTube Music (optional)** — Isolated in-app WebView sign-in (no `@JavascriptInterface` bridge) to browse and import saved playlists and **Liked Music**.
- **Spotify (optional)** — Native email one-time-code sign-in (no password stored) with `spclient` playlist browsing and batched metadata import.
- **Non-destructive conflicts** — When an imported playlist name already exists locally, choose **Merge missing tracks**, **Replace playlist**, or **Save as copy**.

### Playback, Audio & Lyrics
- **Reliable background playback** — Single Media3 `MediaSessionService` with `OkHttpDataSource`, audio focus, noisy-headphone handling, seekable lock-screen controls, per-client health cooldowns, bounded `visitorData` refresh, and automatic network-switch cache invalidation.
- **Queue & gestures** — Drag-to-reorder queue with accessibility move actions, **Save as playlist**, confirmable **Clear queue**, and mini-player swipe gestures (up to expand, left/right to skip).
- **Audio controls** — Streaming quality preference (`High` / `Balanced` / `Data saver`), independent **speed** (`0.75×`–`2.0×`) and **pitch** (`0.75×`–`1.5×`), **Skip silence**, attenuation-only **Loudness normalization** (from source `loudnessDb`), **Sleep timer**, System Equalizer launcher, and a live **Signal path** sheet (codec, MIME, bitrate, sample rate, channels, client, session ID).
- **Synced lyrics** — Time-synced lyrics from [LRCLIB](https://lrclib.net/docs) with bounded offline disk caching, adjustable text size (`Compact` / `Standard` / `Large`), inline player preview, and long-press lyric line sharing.

### Visual Identity & Privacy
- **Themes & surfaces** — `System`, `Dark` (`#0b0c0e`), pure black `AMOLED` (`#000000`), and high-contrast `Light` (`#f6f6f4`) paired with Orphic's lime accent (`#B6FF3B`), specular segmented glass panels, and bundled **Pixelify Sans** + **Outfit** typography.
- **Motion & power respect** — Honors OS animator scale and Battery Saver, with an explicit `System` / `Reduced` / `Off` override, toggleable cover glow, and motion-aware marquee titles.
- **4-step onboarding** — Welcome (with instant backup restore), honest minimal permissions (runtime `POST_NOTIFICATIONS` on Android 13+ only), appearance & Home sound preferences, and optional account connection.
- **Backups & diagnostics** — Export/restore `listening.json` backups (validated before overwriting) and export redacted playback diagnostics (no URLs, tokens, headers, or response bodies).

## Sources & Provenance

Orphic keeps discovery, metadata, and playback permissions strictly separate:

| Source | Role | Details |
|---|---|---|
| **Device** | Local playback | Imported via Android SAF persistable URI grants; files remain in place. |
| **YouTube** | Discovery, search, playlists & streaming | Stream links are resolved on demand for the exact selected video ID and kept in memory only. |
| **Spotify** | Discovery, metadata & playlist import | Never streams audio directly. Matched tracks show **`Spotify · via YouTube`** provenance and are independently verified against YouTube before playback. |
| **LRCLIB** | Synced lyrics | Cached locally in `lyrics_cache.json` (max 80 entries). |

Please only play music you have permission to access.

## Architecture

```text
app/                Android entry point, Media3 service, SAF access, Keystore cipher, WebView sign-in
ui/                 Compose Multiplatform screens, Orphic design system, pixel art & navigation
shared/             KMP domain models, Catalogue, providers, lyrics cache, encrypted auth & storage
core/designsystem/  Orphic brand assets and bundled SIL OFL font licenses
```

### Local Storage Separation

```text
aura.db              SQLDelight database for imported local audio files
listening.json       Private UI state, playlists, favourites, recent plays & preferences (backup-safe)
lyrics_cache.json    Bounded offline cache for synced lyrics (clearable in Settings)
auth_session.bin     Encrypted optional YouTube Music session (Android Keystore AES-256-GCM)
spotify_session.bin  Encrypted optional Spotify credential (Android Keystore AES-256-GCM)
```

Credential files are strictly excluded from JSON backups and diagnostic exports.

## Build & Install

Requires **JDK 17** and **Android SDK 35** with `ANDROID_HOME` configured.

```sh
# Run deterministic offline unit tests and build the debug APK
./gradlew :shared:jvmTest :app:assembleDebug

# Install or upgrade in place (preserves user data and media URIs)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

To target a specific connected device:

```sh
adb -s <device-id> install -r app/build/outputs/apk/debug/app-debug.apk
```

### Additional Verification

```sh
# Opt-in live metadata checks against upstream providers (never fetches audio)
./gradlew :shared:liveProviderTest

# Build and run the loopback-HTTPS Android playback instrumentation test
./gradlew :app:assembleDebugAndroidTest
adb shell am instrument -w org.aura.player.test/androidx.test.runner.AndroidJUnitRunner
```

See [docs/STATUS.md](docs/STATUS.md) for the full milestone log, verification history, and known limitations.

## Roadmap

- Migrate playlists and timestamped play history from JSON to SQLDelight for larger libraries, local listening recaps, and smarter offline recommendations.
- Built-in parametric equalizer and dual-deck crossfade.
- Offline stream caching/downloads (where provider permissions allow).
- Home-screen Glance widgets, local folder browsing, Android Auto (`MediaLibraryService`), and optional ListenBrainz / Last.fm scrobbling.

## License & Credits

- **Pixelify Sans** and **Outfit** are bundled under the SIL Open Font License: [pixelifysans.txt](core/designsystem/licenses/pixelifysans.txt) and [outfit.txt](core/designsystem/licenses/outfit.txt).
- Built with [Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform.html), [Compose Multiplatform](https://www.jetbrains.com/lp/compose-multiplatform/), [AndroidX Media3](https://developer.android.com/media/media3), [SQLDelight](https://cashapp.github.io/sqldelight/), [Ktor](https://ktor.io/), [Coil 3](https://coil-kt.github.io/coil/), [Koin](https://insert-koin.io/), and [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor).
