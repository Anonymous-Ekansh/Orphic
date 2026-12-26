# 01 — YumaPlayer Exhaustive Technical Analysis

> **Repository:** `https://github.com/MuwMx/YumaPlayer`
> **Inspected Snapshot:** `HEAD` commit `420ff4bd` (v1.3.0+, December 24–26, 2026)
> **License (Declared):** GPL-3.0 *(with mixed AGPL-3.0-or-later & proprietary assets — see §9)*
> **Metrics:** 1,687 stars · 84 forks · 39 open issues · 2,445 commits (July–Dec 2026) · ~123,188 total release downloads across 9 releases (`v1.0.0-Beta` → `v1.3.0`)

---

## 1. Repository Health, Lineage & Velocity

### Commit Velocity & Bus Factor
YumaPlayer was created on **July 24, 2026** and reached **2,445 commits** in ~5 months (~16 commits/day):

| Month | Commits |
| :--- | ---: |
| 2026-07 | 30 |
| 2026-08 | 452 |
| 2026-09 | 648 |
| 2026-10 | 510 |
| 2026-11 | 308 |
| 2026-12 | 497 |

Top contributors via GitHub API:
- `MuwMx`: **2,085 commits** (~85% of codebase history — **extreme bus factor**)
- `MomenAhmed05`: 42 commits
- `weblate`: 40 commits (localization)
- `snowind24`: 18 commits
- `Diavyx`: 14 commits

### Ancestral Lineage (Verified in Headers & Code)
YumaPlayer is **not** a greenfield architecture; it is a rapid synthesis of multiple GPL/AGPL Android music projects:
- **ArchiveTune** (`rukamori/ArchiveTune`) — base app shell, playback foundation, InnerTube core, lyrics modules, settings. Residual artifacts remain in production code: `Theme.ArchiveTune` in `AndroidManifest.xml`, `archivetune://together` (`TogetherLink.kt:33`), `archivetune://login` (`MusicServicePlayback.kt:383`), and `User-Agent: ArchiveTune` (`YouLyPlus.kt:54`).
- **Mochy Music** (`realidkroo/Mochy-Music`) — Monochrome lossless client (`flaccore/.../monochrome/`), native USB DAC & AAudio exclusive pass-through (`usb_pass.cpp`, `exclusive_pass.cpp`), and an unused package-guard (`store_guard.cpp` still checking `com.mochyy.mochymusic`!).
- **Stash** (`rawnaldclark/Stash`) — QBDLX/Qobuz MD5 request signing (`QbdlxSigner.kt`) and lossless pipeline.
- **Orchard → BitChord** (`SFG5453/Orchard`) — C++ offline audio analyzer (`app/src/main/cpp/analyzer/audio_analysis.cpp`, **AGPL-3.0-or-later**).
- **Meld**, **Metrolist**, **SimpMusic**, **PixelPlayer** — Spotify hybrid ideas, early lyrics parsing, gesture/queue mechanics.

> **Engineering Lesson for Orphic:** Rapid feature assembly via AI/agent-assisted refactoring (evidenced by `YUMA_RULES.md`, `LEGACY_WARNING.md` "Agent Freeze Policy", and wave-based ADR docs) delivers dazzling velocity, but creates severe boundary leaks, stale leftovers, and fragile coupling.

---

## 2. Overall Architecture & Module Breakdown

YumaPlayer declares **22 Gradle modules** in `settings.gradle.kts`, targeting **Android 8.0+ (`minSdk 26`, `compileSdk/targetSdk 37`)** with JDK 21 and two distribution flavors (`gms` with Google Cast, `foss` without Play Services), two device flavors (`mobile`, `tv`), and 5 ABI splits (`universal`, `arm64`, `armeabi`, `x86`, `x86_64`).

### Exact Module Size Audit (Source Code Count)

| Module | Files | Kotlin/Java LOC | Responsibility |
| :--- | ---: | ---: | :--- |
| `:app` | 1,409 | **288,184** | Composition root, ALL Compose screens, ViewModels, `playback/`, Spotify sync, Together server, widgets, DI |
| `:designsystem` | 103 | 19,345 | YDS 2.3 tokens, `yumaGlassCard`, `YumaPopupSheet`, ambient canvas, lyrics sweep views |
| `:core` (+ `:innertube`, `:audio-dsp`) | 182 | 18,486 | Shared math, InnerTube YouTube client (146 files), playback DSP/math/crossfade (30 files) |
| `:spotifycore` | 64 | 10,142 | Spotify internal GraphQL client, hash discovery, parsers, library/playlist APIs |
| `:database` | 54 | 5,650 | Room v39 database, 10+ DAOs, 34+ entity files, `UniversalMigration` |
| `:flaccore` | 44 | 4,944 | Monochrome client, QBDLX/Qobuz signer & credential store, track matching |
| `:lyrics:*` (×6) | 24 | 3,239 | `:lrclib`, `:kugou`, `:simpmusic`, `:betterlyrics` (TTML/QRC), `:unison`, `:youlyplus` |
| `:canvas` | 12 | 2,376 | Animated artwork loops (BetterLyrics, Apple Music web token, TIDAL, Spotify Canvas) |
| `:addons` | 17 | 2,210 | Sandboxed QuickJS JS streaming addon runtime (`QuickJsAddonRuntime`, HTTP transport) |
| `:morideobfuscator-quickjs` | 16 | 1,713 | QuickJS runtime for YouTube player cipher deobfuscation & `youtubei` resolver |
| `:morideobfuscator` | 10 | 1,696 | Rhino-based player script deciphering & transform plan compiler |
| `:shazamkit` | 3 | 1,319 | Acoustic fingerprinting / song recognition |
| `buildSrc` | 1 | 660 | Gradle build logic |
| `:lastfm` | 2 | 326 | Last.fm scrobbling client |
| `:moriextractor` | 4 | 267 | Backend stream extraction manager |
| `:cipher-api` | 5 | 217 | Shared cipher interface contracts |
| **Native C++** (`app/src/main/cpp/`) | 11 | ~1,500+ | `libyuma_analysis.so` (BPM/envelope/FFT/DJ filter) + `libyumapass.so` (USB UAC1/UAC2 & AAudio exclusive) |
| **Total (Kotlin/Java)** | **1,950+** | **~376,000** | **76.6% concentrated in `:app`** |

### Architectural Reality vs. Documentation
- `docs/architecture/ARCHITECTURE.md` prescribes Clean Architecture with strict inward dependencies and stateless UI.
- `docs/architecture/LEGACY_WARNING.md` candidly admits the real debt:
  - **`:feature:*` and `:service:*` modules do not exist** (listed as "reserved target names" in `MODULES.md` §6).
  - **Room entities (`Song`, `SongEntity`, `Album`, `Artist`) leak straight into Composables** and `SpotifySync` (`LEGACY_WARNING.md` §B6).
  - **`PlayerConnection` exposes `MusicService` directly to the UI**, mixing Room queries, player state, and Together room roles (`§B3`).
  - **`HomeViewModel` is a boot god-object** calling `YouTube.*` directly with empirical delays (`delay(150)`, `delay(3000)`, `delay(100)`) to mask DataStore/init races (`§B5`, `§C2`).
  - **Dual progress tickers** poll `currentPosition` every 250ms independently in `ProgressTicker.kt` and `PlayerSeekBar.kt` (`§C7`).

### Key Tech Stack & Dependency Versions (`gradle/libs.versions.toml`)
Bleeding-edge (high churn / alpha-beta risk):
- **Language / Build:** Kotlin `2.4.0`, AGP `9.2.1`, KSP `2.3.9`, Coroutines `1.11.0`, Serialization `1.11.0`
- **UI:** Jetpack Compose `1.12.0-beta02`, Material 3 `1.5.0-alpha23`, Navigation `2.9.8`, Coil `3.5.0`, Glance `1.1.1`, `graphics-shapes 1.0.1`, Lottie `6.6.2`, `squigglyslider 1.0.0`, `compose-reorderable 3.1.0`
- **Media:** AndroidX Media3 `1.10.1` (`exoplayer`, `dash`, `hls`, `session`, `okhttp`, `ui-compose`, `cast` on `gms`), `kopus 1.6.1.3` (native Opus fallback)
- **Persistence / DI:** Room `2.8.4`, DataStore `1.2.1`, WorkManager `2.11.2`, Hilt `2.60`
- **Network / JS / NLP:** Ktor `3.5.1` (client **and embedded CIO server!**), OkHttp `5.4.0`, `NewPipeExtractor 0.26.3`, `quickjs-kt 1.0.15`, `rhino 1.9.1`, `jsoup 1.22.2`, `kuromoji-ipadic 0.9.0`
- **Observability / Testing:** Timber `5.0.1`, LeakCanary `2.14` (debug), JUnit `4.13.2`, MockK `1.13.8`, Turbine `1.2.1` (test coverage is minimal compared to 376K LOC — ~20 test files visible across libraries).

---

## 3. Subsystem Deep Dive

### 3.1 Discovery, Search, Metadata & Recommendations
- **Dual-source hybrid catalog:**
  - **YouTube Music (`:core:innertube`):** Internal InnerTube API via Ktor (`InnerTube.kt`, `YouTube.kt` facade) covering home feed, charts, moods/genres, search, radio, playlists, and artist pages.
  - **Spotify (`:spotifycore`):** Unofficial internal GraphQL & `spclient` APIs. `SpotifyHashDiscovery.kt` fetches `https://open.spotify.com/`, parses `__CDN_FILE_URLS__`, downloads JS web-player bundles in parallel (6 permits), and **regex-extracts 64-char SHA-256 persisted GraphQL operation hashes**.
- **Cross-provider matching:** Spotify tracks are queued either as placeholders (`SpotifyPlaceholderQueue`) or lazily matched in forward/backward batches (`SpotifyLazyTrackMatcher`: initial 5 before + current + 10 after; batches of 20) to YouTube Music video IDs — causing frequent mismatches or unplayable tracks (open issues `#74`, `#96`, `#288`).
- **Official Music Video (OMV) matching:** `MusicVideoResolver` + `MusicVideoMatcher` prioritize `MUSIC_VIDEO_TYPE_OMV` over UGC/remixes/art-tracks, with 500ms track-switch debounce (`ADR-015`).

### 3.2 Authentication & Provider Integrations
- **YouTube Music:** Google login via WebViewSheet (stores `cookie`, `visitorData`, `dataSyncId`, `poToken`), plus manual Token Editor. BotGuard Proof-of-Origin tokens generated via a **headless WebView (~50 MB RAM)** (`BotGuardTokenGenerator.kt`), released on background.
- **Spotify:** Email+OTP or Google login (password login removed in `420ff4bd`). Credentials encrypted via `AndroidKeyStore` AES-GCM in `SpotifySessionVault.kt` (legacy `sp_dc`/`sp_key` auto-cleared). Like-mirroring runs via fire-and-forget `SpotifySync` with mutex double-checked token refresh and 50-URI batching (`ADR-011`).
- **Lossless FLAC (`:flaccore`):**
  - **Monochrome (default):** Hits `https://tracks.monochrome.st` (unofficial public streamer) and user-added relays (`X-Relay-Client: relay/2`). Probes `Range: bytes=0-41` to verify FLAC header before returning stream URL.
  - **QBDLX/Qobuz:** Reverse-engineered MD5 request signing (`md5("trackgetFileUrlformat_id" + ... + ts + app_secret)`) in `QbdlxSigner.kt`. Requires user-supplied tokens via lazy `() -> String` providers (`ADR-009`).
  - **JS Addons (`:addons`):** Loads third-party JS resolvers (`searchTracks`, `getTrackStreamUrl`) into pooled QuickJS engines (`QuickJsAddonRuntime.kt`), registered into `FlacStreamRegistry`.
- **Canvas loops (`:canvas`):** Fetches looping artwork videos from BetterLyrics, TIDAL (with build-injected `CANVAS_TIDAL_TOKEN`), and **Apple Music** (`AppleMusicWebToken.kt` scrapes `https://music.apple.com/us/new` JS bundles to extract `AMPWebPlay` JWT bearer tokens!).

### 3.3 Audio Engine, Playback, Caching & Error Recovery
- **ADR-014 Coordinator-Holder Split:** `MusicService.kt` was shrunk from 2,415 LOC to **772 LOC** (still targeting <200), delegating to:
  - `ServiceAudioPolicyHolder` (focus, noisy handling, routing, mute recovery, normalization, EQ)
  - `PlayerEngineHolder` (ExoPlayer decks, Cast wrapper, caches, load control, renderers, OkHttp pools)
  - `ServiceSessionHolder` (`MediaLibrarySession`, Android Auto browse tree, notifications, FGS)
  - `ServiceConfigCollector` (DataStore flows, metadata, Together state)
- **Dual-Deck Engine (`ADR-013`):** `DualPlayerRoleHolder` swaps `MASTER` and `STANDBY` ExoPlayer instances atomically with equal-power volume ramping, buffer-readiness checks (`canHandoffWithoutRebuffer`), and shared `audioSessionId` (so external EQs like Poweramp stay hooked across transitions).
- **Stream Resolution & Caching:** Isolated resolvers (`FlacPlaybackResolver`, `YtPlaybackResolver`, `ArchiveTuneExtractorSpec`, `DiskCacheDataSpecProbe`, `MemoryPlaybackUrlPolicy`). Unified `StreamUrlCache` (256 entries, 60s expiry safety margin). FLAC resolve timeout is **10,000 ms** before falling back to YouTube Opus/AAC (unless new FLAC-only mode from commit `e72b737e` is enabled).
- **Dual-Player Video Subsystem (`ADR-015`):** Muted secondary `ExoPlayer` on a dedicated `YouTubeVideo` `HandlerThread` synced via `DriveYouTubeVideo` to the audio timeline. `VideoFrameSampler` polls 72×72 frames every 1500ms via `PixelCopy` (with `TextureView.getBitmap` fallback) to drive live ambient colors and letterbox cropping.
- **Bit-Perfect Hardware Pass-Through (`libyumapass.so`):**
  - `usb_pass.cpp` (499 LOC): Custom **USB Audio Class (UAC1/UAC2) isochronous driver** using Linux `usbdevfs` ioctls (`USBDEVFS_DISCONNECT_CLAIM`, 8 URBs in flight, ~64 ms queue, async feedback endpoint clock tracking, `-19` thread priority).
  - `exclusive_pass.cpp` (290 LOC): Dynamic `dlopen("libaaudio.so")` exclusive-mode stream verified against hardware sample rate & format (`AAudioStream_getHardwareSampleRate/Format` on Android 14+), with 1-second ring buffer and silence-on-pause click prevention.

### 3.4 Lossless, Gapless, Crossfade, Smart Automix & EQ
- **Crossfade / Crossmix / Smart Automix (`:core:audio-dsp` + `libyuma_analysis.so`):**
  - `TransitionPlanner.kt` (358 LOC) supports bar-snapped durations, octave-normalized BPM ratio matching (within ±4% max stretch for `SMART_BEATMATCH`), intro/outro cue points, interior-cliff detection (avoiding false-positive quiet passages via `OUTRO_MIN_TRACK_FRACTION = 0.65`), and aggressiveness presets.
  - `audio_analysis.cpp` (793 LOC) performs offline 250 ms RMS envelope analysis, radix-2 Cooley-Tukey FFT, percentile noise-floor gating, 50 ms internal silence cliff detection, and tempo/BPM analysis (`tempo_analysis.cpp`).
  - `DjFilterAudioProcessor.kt` handles bass-swap filtering during transitions.
- **DSP & Equalization:** Built-in system EQ **plus** custom 20-band `ParametricEQ.kt` (`BiquadFilter.kt`, `PeakLimiter.kt`), `LoudnessAudioProcessor.kt`, `ReverbAudioProcessor.kt`, `SpatialAudioProcessor.kt`, `EightDAudioProcessor.kt`. Hardware offload is mutually exclusive with `SkipSilence` and crossfade (`LEGACY_WARNING.md` §C8).
- **Opus Fallback:** Bundles `eu.buney.kopus:kopus` native Opus decoder alongside Media3.

### 3.5 Synchronized Lyrics, Transliteration & Translation
- **6+ Provider Waterfall (`LyricsHelper.kt`):** BetterLyrics (TTML/QRC word-level sync), YouLyPlus, LRCLIB, KuGou, SimpMusic, Unison, plus YouTube subtitles/plain lyrics. User-reorderable priority with byte-bounded `LruCache` and offline Room caching.
- **3-Tier Display:** Original script → Romanization → Translation rendered simultaneously with word-sweep karaoke highlighting (`YumaKaraokeView`, `YumaWordSweepText`).
- **Transliteration (`Romanizer.kt`, 827 LOC):**
  - **Japanese:** `kuromoji-ipadic` morphological tokenizer + Kana→Romaji map with *sokuon* (`ッ`) gemination (adds heavy APK/RAM dictionary weight).
  - **Korean:** Algorithmic Hangul Jamo decomposition with assimilation rules.
  - **Hindi / Chinese / Other:** Android `android.icu.text.Transliterator("Any-Latin; Latin-ASCII")` (note: Chinese romanization via ICU is mediocre vs. proper pinyin libraries).
- **Translation (`LyricsTranslator.kt`) — Reality Check:** Marketed as "AI translation", the actual implementation calls `https://unison.betterlyrics.org/translate` and **unofficial Google Translate endpoints** (`translate.googleapis.com/translate_a/single` and `clients5.google.com/translate_a/single`), batching lines with a separator.

### 3.6 Local Database, Library, Playlists & History
- **Room v39 (`:database`):** `MusicDatabase.kt` wraps `InternalDatabase` with 4+4 thread pools, 34+ entity files (`SongEntity`, `AlbumEntity`, `ArtistEntity`, `PlaylistEntity`, `SpotifyMatchEntity`, `LyricsEntity`, `FormatEntity`, `TrackAnalysisEntity`, `Event`, `PlayCountEntity`, `TagEntity`, `SearchHistory`, `LibraryTopMixEntity`, etc.).
- **Critical Migration Risk (`LEGACY_WARNING.md` §B2):**
  - Uses `UniversalMigration(context, from, 39)` with `SchemaTools.reconcileDatabase` (in-memory expected DB comparison) **AND** calls `.fallbackToDestructiveMigration()` + `.fallbackToDestructiveMigrationOnDowngrade()` (`MusicDatabase.kt:458–459`)! Any unexpected migration mismatch can silently wipe user libraries/playlists/history.
  - `cleanupDuplicatePlaylistsOnOpen` runs raw SQL on startup (delayed 3s in `HomeViewModel`).
- **Backup/Restore:** User-triggered ZIP export/import of Room DB + DataStore preferences (also registered to open `.octet-stream` files via `RestoreBackupFileActivity`).

---

## 4. Performance, Resource Usage & Security Audit

### What YumaPlayer Does Well (Performance)
- **ADR-010 120fps Compose Kinematics:** Animation fractions (`queueFraction`, `lyricsFraction`, `expansionFraction`) are read strictly in the **draw phase** (`graphicsLayer` / `drawWithContent`), never in Composition body.
- **Adaptive `CompositingStrategy`:** Switches to `Offscreen` only when resting (`fraction >= 0.99f`) for edge-fade masks, staying `Auto` during drags to avoid FBO thrashing.
- **Discrete `BackHandler` flags** centrally anchored in `UnifiedPlayerSheetV2`.
- **16 KB page-size alignment** (`-Wl,-z,max-page-size=16384`) on native C++ libraries for Android 15+.
- **No ad/analytics/crash SDKs** in Gradle dependencies.
- **Palette extraction** downsampled to 128px with cancel-on-skip.

### Critical Resource & Stability Risks
| Risk | Source Evidence | Impact |
| :--- | :--- | :--- |
| **`android:largeHeap="true"`** | `AndroidManifest.xml:42` | Masks excessive RAM use instead of fixing leaks/budgets. |
| **Unbounded JS Runtime Memory** | `QuickJsAddonRuntime.kt:212–215` | `MAX_MODULES=12 × ENGINES_PER_MODULE=2 × 32 MB = 768 MB` worst-case heap! |
| **Headless WebView + Video + Dual ExoPlayer** | `BotGuardTokenGenerator`, `ADR-015`, `ADR-013` | ~50 MB WebView + 2–3 `MediaCodec`/ExoPlayer instances + Kuromoji dictionary. Open issue **#227** reports `OutOfMemoryError: pthread_create` (thread exhaustion). |
| **Empirical `delay()` Race Patches** | `HomeViewModel`, `MainActivity`, `App.kt` | `delay(100/150/500/3000)` and `Thread.sleep(100)` before `killProcess`. |
| **QuickJS Async Evaluation Bug Risk** | `QuickJsAddonRuntime.kt:121–137` | Calls `qjs.evaluate<Unit>(script)` containing an `(async function(){...})()`, then immediately reads `__yuma_resolved_json`; relies heavily on dokar's `asyncFunction` suspension semantics. |
| **RTL Disabled** | `AndroidManifest.xml:53` | `android:supportsRtl="false"` breaks layout mirroring for Arabic, Hebrew, Persian, Urdu users. |

### Security & Privacy Audit
| Finding | Severity | Evidence |
| :--- | :--- | :--- |
| **Unencrypted local credentials** | **HIGH** | Room DB & DataStore (YouTube cookies, Qobuz tokens, Last.fm session, ListenBrainz token, Discord OAuth tokens) have **no encryption at rest**. Only `SpotifySessionVault.kt` uses `AndroidKeyStore` AES-GCM. *(Contradicts Reddit claims of Google Tink!)* |
| **Android Backup includes sensitive DataStore** | **MEDIUM** | `android:allowBackup="true"` — `PRIVACY.md` notes caches are excluded, but DB/preferences (including session cookies/tokens) may be copied by OS backup unless explicitly excluded. |
| **Cleartext traffic allowed globally** | **MEDIUM** | `android:usesCleartextTraffic="true"` in `AndroidManifest.xml:52` (should use scoped `network_security_config` for LAN/localhost only). |
| **Embedded Ktor CIO servers on `0.0.0.0`** | **MEDIUM** | `TogetherServer.kt:101` & `DefaultCastPlaybackRepository.kt:524` bind plaintext WebSocket/HTTP servers to all network interfaces (`0.0.0.0`), exposing unencrypted session keys/control frames on public Wi-Fi. |
| **Addon HTTP transport lacks SSRF guard** | **MEDIUM** | `QuickJsHttpTransport.kt` executes arbitrary HTTP/HTTPS URLs from untrusted JS addons with no private-IP/localhost/metadata blocking (`127.0.0.1`, `169.254.169.254`, `10.x.x.x`, `192.168.x.x`) and no response-size limit (OOM risk on `resp.body?.string()`). |
| **Hardcoded / BuildConfig third-party tokens** | **LOW–MED** | Fallback `DISCORD_CLIENT_ID` (`1165706613961789445`) hardcoded in `app/build.gradle.kts`; `LASTFM_API_KEY`, `CANVAS_TIDAL_TOKEN`, `EXTRACTOR_BEARER`, `TOGETHER_BEARER_TOKEN` baked into `BuildConfig`. |
| **Orphaned package-guard C++ code** | **LOW** | `store_guard.cpp` compiled into `libyumapass.so` still checks `com.mochyy.mochymusic` with Mochy's JNI symbol names. |
| **Audio playback capture enabled** | **INFO** | `android:allowAudioPlaybackCapture="true"` (good for visualizers/EQs, noted in privacy model). |

---

## 5. Open Issues & Real-World Failure Patterns

Active issues (Dec 2026) directly validate the architectural risks above:
- **`#245` (Lossless broken):** Monochrome started requiring `SESSION_REQUIRED`; Qobuz rejects `request_sig` — lossless silently falls back to Opus.
- **`#291` (YT playback broken):** Music fails to play without YT Music login (while NewPipe works).
- **`#288`, `#74`, `#96` (Cross-provider matching broken):** Spotify tracks lacking YouTube equivalents or matching wrong language/cover versions.
- **`#227` (Crash loop):** `OutOfMemoryError: pthread_create` thread exhaustion during playback.
- **`#276`, `#266` (Local/offline bugs):** Black screen playing local files; downloaded songs failing to play.
- **`#283` (Android 11 crash):** Bad notification bitmap (`CoilBitmapLoader` fixed in `9a6da753`).
- **`#229` (EMUI lock-screen loop):** System UI crash loop on Huawei EMUI 14.2.0.
- **`#290` (State persistence):** App language resetting on device restart.
- **`#197` (Roadmap pressure):** Users explicitly asking for **PC/TV software** — confirming Orphic's cross-platform thesis!

---

## 6. Licensing Audit Summary

YumaPlayer's repository is a **mixed-license aggregate** — extreme caution is required before reusing any code:

| Component | Declared / Actual License | Notes |
| :--- | :--- | :--- |
| Main repository (`LICENSE`) | **GPL-3.0** | Strong copyleft; derivatives must be GPL-3.0 |
| `app/src/main/cpp/analyzer/audio_analysis.cpp` | **AGPL-3.0-or-later** | Ported from Orchard via BitChord; triggers AGPLv3 §13 combination clause! |
| `flaccore/.../qbdlx/QbdlxSigner.kt` | **GPL-3.0** (from Stash) | Reverse-engineered Qobuz signing |
| `app/src/main/cpp/pass/usb_pass.cpp`, `exclusive_pass.cpp` | **GPL-3.0** (from Mochy Music) | Clean, genuinely impressive C++ USB/AAudio audio code |
| `designsystem/src/main/res/font/sfprodisplaybold.ttf` | **Proprietary (Apple)** | **Do NOT redistribute** |
| `app/src/main/res/font/google_sans_*.ttf` | **Proprietary (Google)** | **Do NOT redistribute** |
| `designsystem/src/main/res/font/ndot.otf` | **Proprietary / Inspired (Nothing)** | **Do NOT redistribute** |
| `designsystem/src/main/res/font/poppins.ttf` | **SIL OFL 1.1** | Safe to use |

---

## 7. Key Takeaways for Orphic

**What to learn & admire:**
- Coordinator-holder separation around `MediaSessionService` (`ADR-014`).
- Draw-phase-only animation reads & adaptive `CompositingStrategy` (`ADR-010`).
- Dual-deck equal-power crossfade with shared `audioSessionId` (`ADR-013`).
- Bar-snapped transition planning with false-positive outro guards (`TransitionPlanner.kt`).
- Real USB DAC UAC1/UAC2 & AAudio exclusive-mode engineering mindset.
- 3-tier synced lyrics (original + romanization + translation) with word sweep.

**What to explicitly avoid:**
- Letting `:app` swallow 76% of codebase LOC without real feature/domain modules.
- Depending on unofficial Spotify GraphQL hash scraping, Apple Music web token scraping, or third-party piracy relays.
- Bundling proprietary fonts or ignoring per-file AGPL headers.
- Unencrypted credential stores, `fallbackToDestructiveMigration`, `largeHeap="true"`, `0.0.0.0` plaintext servers, and unguarded JS HTTP transports.
