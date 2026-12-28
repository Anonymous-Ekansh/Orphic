# Orphic Status

Current build: **v0.7.0** (`versionCode = 7`, `org.aura.player`), Android-first KMP (`shared`), Compose Multiplatform (`ui`), Media3 (`app`). JDK 17 toolchain, Android SDK 35. Licensed under GPL-3.0 (`LICENSE`).

## Recent milestones

### Recommendation engine Phase 3: Taste clusters, calibrated MMR, bandits & explanations (`feat/recsys-phase-3`)
- **Wikidata `P136` genres (`WikidataMbidClient.kt`, `GraphCache.kt`):** Resolves English `P136` genre labels alongside `P434` MBIDs (zero auth, zero 503s) and caches them in `graph_cache.json` (bumped to `version = 2`, 30d TTL, `allFreshGenres()`).
- **Dual-timescale taste representation (`TasteProfileV3.kt`):** Deterministic Union-Find `TasteCluster`s (`0.60 * genreJaccard + 0.40 * cooccurrence`, threshold `0.18`), active `SessionContext` momentum + skip-velocity genre cooldowns, and Spotify-style `DailyMix` builder (~70% cluster anchors + ~30% graph bridge tracks).
- **Beta-Thompson Sampling bandit (`ContextualBandit.kt`, `BanditStore.kt`):** Seeded Marsaglia-Tsang Gamma sampler over `(clusterBucket, source, noveltyTier)` with gentle forgetting (`γ = 0.985`), persisted atomically in `filesDir/bandit_state.json` (separate from backups, cleared on **Clear stats**, honors `pauseHistory`).
- **Decomposed scoring + Steck KL calibration + MMR (`CalibratedReranker.kt`):** Combines affinity, graph, consensus, genre, session momentum, day-period context, repeat, bandit explore, fatigue, skip velocity, and quality; reranks via Laplace-smoothed Steck KL-divergence calibration + MMR (`0.65 * sameArtist + 0.35 * genreJaccard`) and artist diversity cap.
- **UI explanations, Daily Mixes & Mood verification (`Moods.kt`, `Orphic.kt`, `Discover.kt`, `MainActivity.kt`, `AuraApp.kt`):** Adds muted `"Why this track?"` reason captions beneath `Picked for you` cards, a **Your daily mixes** shelf when clusters exist, and tag-verified Mood station ordering via `Mood.genreAlignment(...)`.
- **Verification:** `./gradlew.bat :shared:jvmTest :app:assembleDebug --no-daemon` (Temurin JDK 17, Android SDK 35) passed with **139/139** deterministic tests. `PHASE3_EVAL`: `top=i2,j2,i1,i4,i3`, `kl=0.048`, `jazzReason='Matches Jazz 1 · 2 graphs'`.

### Recommendation engine Phase 2: Borrowed global graphs, consensus scoring & Autoplay (`feat/recsys-phase-2`)
- **Multi-source graph models & offline co-occurrence (`GraphRecommendations.kt`, `LocalCooccurrenceGraph.kt`):** Pure KMP `RecommendationSource`, `ArtistEdge`, `ConsensusEdge`, `ArtistNeighborhood`, `GraphCandidate`, and `RankedRecommendation` provenance models, plus an offline ItemKNN-style graph over playlists (damped by `1 / ln(2 + size)`) and completed `play_event` sessions (skips excluded, `pauseHistory` honored).
- **Wikidata `P434` + ListenBrainz Labs CC0 CF (`WikidataMbidClient.kt`, `ListenBrainzLabsClient.kt`, `ListenBrainzClient.kt`, `GraphCache.kt`):** Resolves artist MBIDs via batched Wikidata `wbsearchentities` + `wbgetentities` (`P434`, bypassing MusicBrainz 503 throttling), fetches unauthenticated session-based CF neighbors via `GET /similar-artists/json` (top-level JSON array, log-normalized), adds opt-in `fetchPersonalRecommendations` (handling `204`), and caches everything atomically in bounded `cacheDir/graph_cache.json` (14d edges, 30d MBID hit, 7d negative miss, 24h Spotify neighborhoods — **zero `aura.db` migration**).
- **Spotify neighborhoods & consensus scoring (`SpotifyProvider.kt`, `Recommendations.kt`):** Reuses `queryArtistOverview` to return both `topTracks` and `relatedArtists` in one call (`artistNeighborhood`) plus read-only `matchedYouTubeId`. Adds `buildConsensusEdges` (2+ source consensus boost) and `rankGraphCandidates` (soft-saturated affinity `4.5 * (1 - exp(-raw / 4.0))`, graph edge score, consensus bonus, and discovery balance) while keeping Phase 1's `rank()` backward-compatible.
- **Autoplay radio queue continuation (`AutoplayCoordinator.kt`, `Listening.kt`, `Library.kt`, `MainActivity.kt`, `AuraApp.kt`):** Adds backward-compatible `autoplayEnabled` (default `true`) + **Autoplay similar songs** toggle under **Settings → Playback & audio**. Guards against `500ms` duplicate triggers, failed-seed retries, shuffle/repeat misfires, and stale queue-tail appends; supports YouTube (`RDAMVM`), Spotify (matched YT ID or `artistNeighborhood`), and Local (co-occurrence seed). `refreshPicks()` enforces a bounded fast path (`<= 6` cold / `<= 2` warm) with 1-seed background Wikidata → LB Labs warm-up.
- **Verification:** `./gradlew.bat :shared:jvmTest :app:assembleDebug --no-daemon` (Temurin JDK 17, Android SDK 35) passed with **131/131** deterministic tests. `PHASE2_EVAL`: `top=ti_extra1,ti_extra2,new_mgmt,new_yt,new_lp,new_neutral`, `unseenInTop5=3`, `mgmtReason='Matches Tame Impala · 2 graphs'`.

### Recommendation engine Phase 1: PlayTracker, aura.db v4, radio decoupling & eval harness (`feat/recsys-phase-1`)
- **Pure KMP `PlayTracker` (`PlayTracker.kt`, `MainActivity.kt`):** Tracks real accumulated listening time (immune to seek-scrubbing), classifies short tracks (`<30s`) by completion/substantial ratios before skip thresholds, emits `MarkHeard` only once `outcome.isPositive`, avoids finalizing early-song rewinds as `EarlySkip`, detects replays (Repeat-One / restarts), rolls sessions after 30 min idle, caches `Calendar` fields until track start/wrap, drops unused `flush()`, and honors `pauseHistory`.
- **Non-destructive SQLDelight v3 → v4 migration (`3.sqm`, `History.sq`, `History.kt`):** Adds `day_of_week`, `session_id`, `outcome` (default `'legacy'`), `is_replay`, and `idx_play_event_outcome_time`. Stats/recap/forgotten queries exclude `'instant_skip'` and `'early_skip'`; `updatePlayOutcome` persists late-resolved `duration_ms` via `MAX`; `recentPositiveEvents`, `recentSkipsSince`, and `recentHistoryForRanking` keep skips from evicting real listening history.
- **Decoupled YouTube graph fetch (`InnerTube.kt`, `YouTubeProvider.kt`):** Moves `related()` off `streamLock` onto `relatedLock`, fetches YouTube Music `RDAMVM<id>` automix radio via InnerTube `/next` first (with `parseRadioPage` + continuation + seed self-exclusion, fixing trailing-space `- Topic` stripping), falls back to NewPipe outside `streamLock`, and exposes `radio(track, continuation)`.
- **Ranking & Home shelf (`Recommendations.kt`, `Discover.kt`, `MainActivity.kt`):** Adds multi-artist split aggregation (`aggregateArtists`), soft playlist affinity, 7-day skip cooldowns (dampened by positive plays), log-scaled replay boosts (`0.9 * ln(1 + count)`), forgotten-track boosts, Spotify/Local seed retention with fallback queries, and removes redundant `picksFrom(...)` re-ranking in `Discover.kt`.
- **Verification:** `./gradlew.bat :shared:jvmTest :app:assembleDebug --no-daemon` (Temurin JDK 17, Android SDK 35) passed with **121/121** deterministic tests (`app-debug.apk` `22.29 MB`). Offline baseline (`RecommendationEvalTest`, `Locale.US`): `hr@5=1.0`, `ndcg@5=0.765`, `ild=0.964`, `novelty=1.000`, `skipSuppression=1.0`, `capViolations=0`.

### Release signing setup
- Wired optional `signingConfigs.release` and `buildTypes.release` (`isMinifyEnabled = false`) in `app/build.gradle.kts`, loading untracked `keystore.properties` when present so public checkouts continue to build cleanly.
- Added `keystore.properties` to `.gitignore`; keystore lives outside the repository (`0600`).
- Verification: `./gradlew :shared:jvmTest :app:assembleDebug :app:assembleRelease --no-daemon` passed (`apksigner verify --print-certs` confirmed permanent `CN=Orphic, O=Orphic, C=IN` signing certificate).

### Chunked offline downloads & v0.7.0 release prep
- **Update prompt (`MainActivity.kt`):** Dismissing the update banner now clears it for the current session only, and `enterForeground()` checks GitHub Releases automatically so listeners are prompted on every app open whenever a newer version is available.
- **`OfflineDownloads.kt`, `Music.kt`, `Library.kt`, `Orphic.kt`, `MainActivity.kt`, `AuraApp.kt`:** Switched downloads from un-ranged single `GET` (vulnerable to CDN throttling/drops) to chunked `512 KB` HTTP `Range` requests with per-chunk retry, `Content-Range` total progress tracking, and `200 OK` fallback. Added live progress bars and dismissible failure notices directly inside **Library → On device**.
- **License, Privacy & Version:** Added canonical root `LICENSE` (GPL-3.0), concise **Privacy** section in `README.md`, and bumped app version to `0.7.0` (`versionCode = 7`).
- **Verification:** `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) passed with **103/103** deterministic tests.

### Offline downloads & clean system notification
- **Notification:** Kept the single native Android `MediaStyle` transport card (Android 13–15 / ColorOS renders custom `RemoteViews` separately from SystemUI's media card). Frosted widget styling remains on the home-screen widgets (**Orphic Glass Bar 4×1** & **Orphic Poster 4×2**).
- **Offline downloads (`OfflineDownloads.kt`, `DeviceLibrary.kt`, `LocalAudio.kt`, `PlaybackService.kt`, `Library.kt`, `MainActivity.kt`):** Streams verified audio via OkHttp to app-private `filesDir/downloads/<sha256>.<ext>` (atomic `.tmp` rename + artwork `.art` cache), registers straight into `aura.db` `local_file` (`On device`) with **`Downloaded`** badges, adds **Download for offline** / **Remove offline download** in track options, **Offline downloads** storage management in **Settings → Library & privacy**, and enforces strict `filesDir/downloads/` canonical-path checks in `PlaybackService`.
- **Verification:** `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain).

### Codebase audit & reliability hardening (`d696ef8`)
- Unified 7 duplicated temp-file/rename persistence paths (`ListeningStore`, `ListenerProfileStore`, `AuthStore`, `SpotifyAuthStore`, `ScrobbleAuthStore`, `LyricsDiskCache`, `HomeFeedCache`) plus direct writes in `ArtworkLoader` and `LocalAudio` behind `writeAtomic` / `writeAtomicText` (`AtomicFile.kt`).
- `ScrobbleAuthStore.load()` now fails closed and deletes unreadable/corrupt ciphertext; `clear()` removes leftover `.tmp` files.
- Bounded `PlaybackService.streamMeta` to a synchronized 24-entry LRU map cleared in `onDestroy()`. `ArtworkLoader.getCached()` evicts recycled bitmaps.

### Graph-based recommendations, taste seeds & negative feedback (`3100099`)
- Non-destructive SQLDelight v2 → v3 migration (`2.sqm`) adding `hour_of_day INTEGER NOT NULL DEFAULT -1` to `play_event`, `updatePlayTime` (via `MAX` without double-counting plays), and `recentEvents(limit)`.
- Added `DayPeriod` (`Morning` / `Afternoon` / `Evening` / `Night`), `isSubstantialListen` (`>= 60%` duration or `>= 60s` fallback), 4-slot `TasteSeeds` (`fresh`, `weeklyTop`, `periodTop`, 4h-rotating `forgotten`), and `needsTasteRefresh` (4h TTL or 3 completed listens).
- `refreshPicks()` queries `youtube.related(seed)` concurrently for up to 3 distinct seed tracks before blending query seeds when sparse or style-selected.
- Added backward-compatible `hiddenTrackKeys` / `hiddenArtists`, **Not interested** & **Hide \<artist\>** in `TrackOptions`, live filtering across Home/Spotlight/Moods/Picks/Remixes, and **Reset hidden items** in Settings.

### Dedicated Mood stations (`a4db620`)
- Added 10 curated global `Mood` stations (`Feel good`, `Focus`, `Chill`, `Workout`, `Romance`, `Party`, `Rainy day`, `Late drive`, `Sleep`, `Morning`), each with 4 distinct region-neutral queries rotated per refresh.
- Tapping any mood card on Home or Search opens `MoodScreen` directly with a pixel-art hero header, **Play**, **Shuffle**, **New mix**, mood switcher pills, **Top picks** cover shelf, and segmented song rows.

### Global recommendations & Contact us (`16336e5`)
- Added **Support → Contact us** (`helloworldiamekansh@gmail.com`) in Settings with a `mailto:` intent and clipboard fallback.
- Replaced hardcoded regional cold-start defaults with global multi-genre playlists (`Today's Top Hits`, `Top 50 - Global`, `Viral 50 - Global`, `RapCaviar`), global discovery/remix queries, neutral `gl=US` / `Localization("en", "US")`, and a balanced global artist roster.
- Bumped `HomeFeedCache` snapshot schema to `version = 2` so legacy v1 cold-start caches refresh cleanly.

### Straightened UI & release `v0.6.0` (`a182725`)
- Straightened tilted UI elements to `0°` (`Welcome` cards, fallback cover wave motif, launch intro note).
- Migrated repository links and launch-time release checks to `https://github.com/Anonymous-Ekansh/Orphic`.

### Video mode, updates & listener welcome
- Decoupled dual-player Video Mode (`VideoDeck.kt`): dedicated muted Media3 video follower synced to the master audio engine, supporting inline `4:3` card playback and fullscreen `VideoModeScreen` with graceful fallback when no official music video stream is available.
- Automatic launch-time GitHub Releases update check (`UpdateChecker.kt`) with dismissible notes banner and direct APK download link.
- Optional listener welcome screen (`ListenerWelcome.kt`) with encrypted local profile (`noBackupFilesDir/listener.bin`) and opt-in Firebase anonymous listener sync (`firestore.rules`).

### Core platform & features
- Unified cached `ArtworkLoader` (LRU + disk cache) shared across Media3 notifications, lockscreen, Bluetooth, and both home-screen widgets (**Orphic Glass Bar 4×1** & **Orphic Poster 4×2**).
- **Twin-Harmonic Ribbon** smooth Bézier progress indicator across Now Playing, Lyrics, MiniPlayer, and widgets.
- Built-in 5-band Equalizer & Bass Boost, bounded 256 MB Media3 `SimpleCache`, skip silence, loudness normalization, speed/pitch controls, sleep timer, and live Signal path readout.
- Synced lyrics from LRCLIB with offline cache and `1080×1350` PNG lyric cards using bundled `Pixelify Sans` & `Outfit`.
- Local SAF imports, favourites, playlists with descriptions/reordering/resync, public link & account playlist import (`YouTube Music` & `Spotify`), SQLDelight stats & recap, JSON backup/restore, redacted diagnostic log export, and optional encrypted ListenBrainz scrobbling.

## Verification

- Deterministic unit tests: `./gradlew :shared:jvmTest :app:assembleDebug` (**139/139** passing, `0` failed, `0` skipped).
- Opt-in live metadata checks: `./gradlew :shared:liveProviderTest`.
- Playback instrumentation: `./gradlew :app:assembleDebugAndroidTest` + `adb shell am instrument -w org.aura.player.test/androidx.test.runner.AndroidJUnitRunner` (loopback HTTPS synthetic PCM & silent gradient test).
- Deferred items: Android Auto `MediaLibraryService`, dual-deck crossfade.

## Local storage files

| File | Contents |
|---|---|
| `aura.db` | SQLDelight v4 — imported local audio + play/skip event history (`hour_of_day`, `day_of_week`, `session_id`, `outcome`, `is_replay`) |
| `listening.json` | Playlists, favourites, recent tracks, hidden filters & settings |
| `home_cache.json` | Cold-start Home discovery snapshot (v2) |
| `graph_cache.json` | Bounded rebuildable graph cache v2 (`cacheDir`: Wikidata MBIDs + `P136` genres, LB Labs edges, Spotify neighborhoods) |
| `bandit_state.json` | Atomic local Thompson Sampling bandit state (`filesDir`, cleared with listening stats) |
| `lyrics_cache.json` | Bounded offline synced lyrics cache |
| `listener.bin` | Encrypted listener welcome profile (`noBackupFilesDir`) |
| `auth_session.bin` / `spotify_session.bin` / `scrobble_session.bin` | Encrypted optional tokens (excluded from backups & logs) |
