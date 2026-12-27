# Orphic status

## Codebase audit & reliability hardening (2026-12-27)

- **Unified atomic file writes (`AtomicFile.kt`):** Replaced 7 duplicated temp-file/rename paths (`ListeningStore`, `ListenerProfileStore`, `AuthStore`, `SpotifyAuthStore`, `ScrobbleAuthStore`, `LyricsDiskCache`, `HomeFeedCache`) plus direct writes in `ArtworkLoader` and `LocalAudio` with shared `writeAtomic`/`writeAtomicText` (`mkdirs()`, `ATOMIC_MOVE` + `REPLACE_EXISTING` fallback, temp cleanup on error). Fixes `ListeningStore.write` failing on existing targets without `REPLACE_EXISTING` and prevents corrupt/half-written cache images or session tokens.
- **Fail-closed token loading (`ListenBrainzClient.kt`):** `ScrobbleAuthStore.load()` now clears corrupt/invalidated ciphertext (matching `AuthStore` and `SpotifyAuthStore`) and deletes sibling `.tmp` files on `clear()`.
- **Bounded playback metadata & bitmap cache (`PlaybackService.kt`, `ArtworkLoader.kt`):** Converted `PlaybackService.streamMeta` from an unbounded `ConcurrentHashMap` to a synchronized 24-entry LRU map cleared in `onDestroy()`. `ArtworkLoader.getCached()` now evicts recycled bitmaps.
- **Verification:** `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) passed with 101/101 deterministic tests (including new `AtomicFileTest`).

## Graph-based recommendations, taste seeds & negative feedback (2026-12-27)

- **Non-destructive schema v2 → v3 (`2.sqm`, `History.sq`, `History.kt`):** Added `hour_of_day INTEGER NOT NULL DEFAULT -1` to `play_event`, `updatePlayTime` (extends play duration via `MAX` without double-counting plays), and `recentEvents(limit)`. Existing `local_file` and `play_event` rows are preserved across migration.
- **4-slot seed selection & completion weighting (`Recommendations.kt`):** Added `DayPeriod` (`Morning`/`Afternoon`/`Evening`/`Night`), `isSubstantialListen` (`≥ 60%` of duration or `≥ 60s` fallback), `selectTasteSeeds` (`fresh`, `weeklyTop`, `periodTop`, and 4h-rotating `forgotten`), and `needsTasteRefresh` (4-hour TTL or 3 newly completed listens).
- **Graph-based personalized picks (`MainActivity.kt`, `Discover.kt`):** `refreshPicks()` now queries `youtube.related(seed)` concurrently for up to 3 distinct seed tracks before blending query seeds when sparse or when a style is selected, using transparent headings (`Because you played …`, `Late night picks`, `<Style> for you`). **Keep listening** skips the top 2 just-played tracks when enough history exists. Background auto-refresh avoids flashing loaders when picks are already visible.
- **Negative feedback (`Listening.kt`, `Recommendations.kt`, `Library.kt`, `Discover.kt`, `MoodScreen.kt`):** Added backward-compatible `hiddenTrackKeys` and `hiddenArtists` (with `hideTrack`, `hideArtist`, `isHidden`, `resetHidden`), **Not interested** / **Hide <artist>** actions in `TrackOptions`, live filtering across Home, Spotlight, Moods, Picks, and Remixes, and **Reset hidden items** in Settings → Library & privacy.
- **Verification:** `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) passed with 99/99 deterministic tests (including v2→v3 migration, `TasteSeeds`, `DayPeriod`, `isSubstantialListen`, `needsTasteRefresh`, and negative-feedback tests).

## Dedicated Mood stations (2026-12-27)

- **`Moods.kt`:** Added 10 curated global `Mood` stations (`Feel good`, `Focus`, `Chill`, `Workout`, `Romance`, `Party`, `Rainy day`, `Late drive`, `Sleep`, `Morning`), each with 4 distinct region-neutral multi-genre queries rotated per refresh round (`queriesFor(round, count)`).
- **`MoodScreen.kt`, `BrowseArt.kt`, `Home.kt`, `Discover.kt`, `Orphic.kt`, `MainActivity.kt`:** Tapping any mood card on Home or Search now opens a dedicated Mood station directly instead of switching to Search or filling the search box. Features a pixel-art hero header with `Pixelify Sans` title, tagline, **Play**, **Shuffle**, **New mix** rotation button, in-place mood switcher pills, **Top picks** cover shelf, segmented song rows, and 10-minute in-memory caching ranked through `RecommendationEngine.rank(...)`. Back returns cleanly to the exact origin screen.
- **Verification:** `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) passed with 95/95 deterministic tests (including 4 new tests in `MoodsTest`).

## Global recommendations & Contact us (2026-12-27)

- **Settings Support (`Design.kt`, `Library.kt`, `Orphic.kt`, `MainActivity.kt`):** Added a **Support → Contact us** row on the root Settings screen showing `helloworldiamekansh@gmail.com` with a new vector `Glyph.Mail` icon. Tapping opens `mailto:helloworldiamekansh@gmail.com` with subject `Orphic feedback (vX.Y.Z)` and falls back to copying the email to the clipboard if no mail client is installed.
- **Region-neutral cold start (`YouTubeProvider.kt`, `SpotifyProvider.kt`, `InnerTube.kt`, `InnerTubeAuth.kt`, `YouTubeLibraryClient.kt`, `Discover.kt`, `Listening.kt`):** Replaced hardcoded `IN` / Hindi / Bollywood cold-start defaults with global multi-genre playlists (`Today's Top Hits`, `Top 50 - Global`, `Viral 50 - Global`, `RapCaviar`), global discovery/remix queries, neutral `gl=US` / `Localization("en", "US")`, and a balanced global **SuggestedArtists** roster. Optional `Bollywood` and `Punjabi` choices remain available in `DiscoveryStyles` (ordered after global styles).
- **On-device recommendation engine (`Recommendations.kt`):** Added a deterministic KMP taste profiler and ranker combining explicit favourites, SQLDelight play counts/duration, recency decay, forgotten-favourite rediscovery, and lightweight search-history hints while strictly respecting `pauseHistory` and `Availability.Stream`. Includes cross-provider normalized `(title, primaryArtist)` deduplication, spam-tag down-ranking (`slowed`, `reverb`, `nightcore`, `8d audio`, `ringtone`, etc.), artist diversity reranking, distinct-artist Spotlight selection, and taste-aware `refreshPicks()` / `refreshMixes()` seeding. Bumped `HomeFeedCache` snapshot schema to `v2` so legacy v1 cold-start caches automatically refresh.
- **Verification:** `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) passed with 91/91 deterministic tests (including 7 new tests in `RecommendationsTest`).

## Launch updates

- Each new main activity model checks the latest stable GitHub release against the version compiled into the installed build. A dismissible banner offers notes and **Update Now**. The browser opens the matching APK, or the release page if there is no unambiguous APK. Android handles installation.
- **Later** suppresses that version on subsequent launches. Settings can check manually and resurface the same release. Automatic failures stay quiet. JDK 17 JVM tests and the SDK 35 debug build passed, including mock release, tag and URL selection cases.

## Video playback and Home recommendations

- Reviewed [YumaPlayer’s video UI](https://github.com/MuwMx/YumaPlayer/blob/420ff4b/app/src/main/kotlin/re/muwmix/yuma/ui/player/video/VideoModeScreen.kt) and [playback sessions](https://github.com/MuwMx/YumaPlayer/tree/420ff4b/app/src/main/kotlin/re/muwmix/yuma/playback/video). Orphic implements its own Media3 follower. The service owns audio, including for legacy video URIs. A muted ExoPlayer with its audio renderer disabled follows the live controller clock and the provider’s segment offsets. A SurfaceView hosts the picture in the 4:3 card and immersive fullscreen. Backgrounding pauses the follower and a 30 second idle period frees its media.
- YouTube Music’s queue panel supplies the official counterpart when available. The video search fallback requires an official video type, credited artist, recording version, duration and title agreement. Spotify follows its existing YouTube audio match. Playback requires a separate affirmative player response with the exact video ID, a supported AVC representation up to 720p and a successful media probe. Indexed MP4 uses Media3 DASH with the provider’s byte ranges. Unavailable video, resolution exceeding 15 seconds or 10 seconds without frames returns to artwork with a notice.
- Home waits for the main feed and personal picks, then places **Mashup & Remixes** after **In rotation**. Eligible videos have an explicit mashup or remix tag, last 90 seconds to eight minutes and have either official video classification or at least a million reported views. Known unavailable items, clips and common speed edits are filtered out. Cards retain source links in track credits and omit provider badges.
- Android playback verification uses a loopback HTTPS server, generated PCM and a silent synthetic moving gradient in the test APK. The separate opt-in metadata check is `./gradlew :shared:liveProviderTest --tests org.aura.core.LiveInnerTubeTest.officialVideoAndMixMetadata`. It requests catalogue metadata only.
- JDK 17 and SDK 35 verification passed with 83 JVM tests, debug assembly and Android instrumentation on the API 32 emulator. The test compared visible frames after the cover fade, switched tracks in fullscreen and inline, toggled modes, paused and sought, checked the missing-video fallback and exercised audio recovery. The live metadata check exercised the official search fallback and found an eligible mashup. The user confirmed Video Mode worked on a CPH2723 with build `35a687f` during their real-song playback check. The installed APK checksum matched the debug build. No device frame drop measurements were taken.

## Orphic interface

Home, Search and Library share a three-tab dock. Queue opens over playback or from Library. Settings has separate Appearance, Playback & audio and Library & privacy pages. Home combines a swipeable spotlight, history and provider playlists. Search offers mood queries, history, category filters and source selection. The library overview links to local files, playlists, recent listens and favourites. Artist and album groups use loaded imports and saved tracks. Online collections carry their own provider artwork and kind through loading and pagination.

Design study used [YumaPlayer](https://github.com/MuwMx/YumaPlayer/tree/420ff4b) source, published screenshots and the official 1.3.0 FOSS arm64 release on the API 32 emulator. No Yuma assets or implementation were imported. JDK 17 JVM tests and SDK 35 debug build passed. Checked the in-place upgrade, local WAV playback, queue, library, discovery, search and settings on Android. Package, database and existing media URIs are unchanged.

## Android foundation

- Shared KMP track, album, artist, playlist, provider and audio contracts. SQLDelight persists imported files. Koin wires Android dependencies.
- Compose Multiplatform library, queue, mini-player and full player. Android SAF grants, tag reading and embedded covers. One Media3 player in a media session service handles background audio, focus, headphone disconnects, seeking and system controls.
- Queue lifetime follows the service. Local files remain in place. Re-import a file if its permission is lost.
- Shuffle, repeat, synced lyrics from [LRCLIB](https://lrclib.net/docs) and a "More like this" list are in the player.

## Online catalogue

- **YouTube** uses InnerTube for song search, pagination and discovery. [NewPipeExtractor v0.27.2](https://github.com/TeamNewPipe/NewPipeExtractor) handles search fallback, collections, artist results, related tracks and player URL processing. The shared resolver requests the selected video ID, checks candidate audio URLs with a byte-range request and caches one expiring stream per video. Media3 opens the stream with the issuing client's headers. Invalidation discards that stream.
- **Spotify** discovery uses the anonymous web-player token (TOTP) and public Pathfinder queries for search, curated playlists, albums, artist top tracks/related artists and a discovery shelf (Hot Hits Hindi, Top 50 - India, Today's Top Hits, Top 50 - Global). It needs no account. Spotify never streams audio: a selected Spotify track is matched to the same recording on YouTube using title, artist and duration, rejects remixes/live/cover variants and different durations, shows "Spotify · via YouTube" provenance, and delegates playback to YouTube. If Spotify is unavailable, YouTube and device search keep working; if YouTube is unavailable, Spotify discovery still lists tracks and playback reports the YouTube failure.
- **Device** library reads imported audio files through SQLDelight and Android SAF.
- Discovery and search run providers concurrently with independent per-provider notices and a 25-second limit. Discovery is cached for ten minutes, search sessions for three minutes, and Spotify search responses for three minutes.
- Failure types are distinguished: sign-in, timeout, network, busy/rate limit, missing recording, no audio stream, no matching recording, denied/restricted and unsupported. Messages name the actual failure instead of a generic "unavailable". Bot challenges and unclassified extraction errors generally map to Busy. Only an affirmative player response allows format selection. Refusals, challenges and missing audio end the attempt.

## Engineering decisions

- Traced [YumaPlayer](https://github.com/MuwMx/YumaPlayer) (including issue #22) and NewPipeExtractor release changes. Upgrading from NewPipeExtractor 0.26.3 to 0.27.2 updated YouTube clients, signature handling and Java 17 support; the extractor ships Kotlin 2.5 metadata, so this project compiles with `-Xskip-metadata-version-check` and excludes its Kotlin 2.5 stdlib from the Android runtime.
- No YumaPlayer code or assets imported. Spotify metadata requests no longer use a bundled fallback secret. A match requires a shared credited artist, and the selected YouTube ID must independently pass playback checks.
- Media3 handles a transient load failure with at most one retry per failed load. HTTP refusals, sign-in requirements and rate limits do not trigger refreshes. An explicit user retry starts a new request for the same recording. Resolution happens on demand without a second speculative request from AndroidEngine.
- The resolver checks HTTPS, returned video ID when present, expiry and probe response type. Diagnostic output excludes visitor data, response excerpts, URLs and headers. Live tests only request metadata.

## Reliability checks after `641e225`

- Run `./gradlew :shared:jvmTest :app:assembleDebug` for deterministic checks and the debug build. The request-count tests cover the session, player, probe, Spotify handoff and cached stream invalidation.
- For Android playback, build `:app:assembleDebugAndroidTest`. Install the debug and test APKs on an isolated emulator and run `adb shell am instrument -w org.aura.player.test/androidx.test.runner.AndroidJUnitRunner`. The test uses a mock catalogue and a loopback HTTPS server with synthetic PCM. Only the test process trusts the temporary server certificate.

### Results on 2026-12-27 (10/10 upgrade: Batches 1–5)

- **Batch 1 (`44e29fb`) — Cold-start speed, playlist editing & live search hints:**
  - `HomeFeedCache`: atomic `home_cache.json` cache (max 40 tracks / 16 collections, filters out local files, recovers cleanly from corrupt files) for instant cold-start Home rendering.
  - Re-syncable imported playlists (`source` / `sourceId` + **Sync** button supporting YouTube Music, Spotify account, Spotify links and YouTube links), **Edit playlist** dialog (name + description), **Move up / Move down** track reordering inside playlists, swipe-right to queue on `TrackRow`, and live search autocomplete chips while typing.
- **Batch 2 (`391183c`) — SQLDelight play history, Forgotten favourites & listening recap:**
  - `History.sq` + non-destructive `1.sqm` schema migration (`v1 → v2`, preserving `local_file` and URIs).
  - `HistoryStore` (min 10s play, 30-day drop-off query), **Forgotten favourites** shelf on Home, and **Your recap** stats sheet (`Last 30 days` / `All time`, top tracks, top artists, minutes listened, share recap, clear stats).
- **Batch 3 (`9aed7dc`) — Dynamic artwork colors, refined lyrics reader & PNG lyric cards:**
  - `ArtworkTheme`: lightweight OkHttp + 16×16 bitmap hue sampler (LRU max 32, zero extra dependencies) softly tinting the Now Playing ambient glow, seekbar and active lyric line (disabled on AMOLED).
  - Polished `LyricsPanel`: progressive distance fade, subtle scale, active-line emphasis, quick **Share card** pill and long-press on any line.
  - `LyricCardExporter`: renders a `1080×1350` Orphic-branded PNG poster using bundled `Pixelify Sans` and `Outfit` fonts from assets, shared via `FileProvider` (`cacheDir/shared_cards/`).
- **Batch 4 (`84f2994`) — 5-band Equalizer, 256 MB Audio Cache, ListenBrainz & Update check:**
  - `EqPreset` + `EqSheet`: 5-band equalizer (`60 Hz`, `230 Hz`, `910 Hz`, `3.6 kHz`, `14 kHz`), bass boost slider, and 7 presets attached safely to ExoPlayer's `audioSessionId` via `CMD_EQ_UPDATE`.
  - Bounded 256 MB Media3 `SimpleCache` (`LeastRecentlyUsedCacheEvictor`, `cacheDir/media_cache`) with toggle and **Clear audio cache** in Settings (placed inside `ResolvingDataSource` so live playback permissions are always checked first).
  - `ListenBrainzClient` + `ScrobbleAuthStore` (encrypted token in `scrobble_session.bin` via Android Keystore — separate from `listening.json` and backups, respects `pauseHistory`).
  - `UpdateChecker`: user-triggered GitHub Releases check (`Anonymous-Ekansh/Orphic`) in the Settings About card (no background polling or telemetry).
- **Batch 5 — Home-screen playback widget:**
  - `OrphicWidgetProvider`: 4×1 frosted `RemoteViews` widget (`widget_orphic.xml`, `orphic_widget_info.xml`, vector transport icons) updated live from `PlaybackService` with safe `PendingIntent` broadcast dispatch (`ACTION_PREV`, `ACTION_TOGGLE`, `ACTION_NEXT`).
- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) → **BUILD SUCCESSFUL** (**78/78 deterministic tests passed**, 0 failed, 0 skipped).
  - Cleanliness check across `app/src`, `ui/src`, `shared/src`, `README.md` → **clean**.
  - APK SHA-256: `a3ad171bd787f1b80a575e6a8113794798607e07937c3bfcf9ca0aa8d053c1c6` (`app/build/outputs/apk/debug/app-debug.apk`).
  - **Device install:** no Android device was attached via `adb` at completion time; APK is built and ready for `adb install -r` once reconnected.
  - **Explicitly deferred (not stubbed):** Android Auto `MediaLibraryService`, dual-deck crossfade, and offline file downloads for remote streams.

### Results on 2026-12-27 (Direct artist navigation & cross-provider artist deduplication)

- **`Catalogue.kt`:**
  - Added `dedupeCollections(...)`: deduplicates `CollectionKind.Artist` entries across providers by normalized name (`trim`, lowercase, collapsed whitespace), keeping entries with artwork and preferring Spotify metadata when tied, while keeping albums/playlists keyed by `(provider, url)`.
  - Added `findArtist(name)` resolving the best exact/prefix artist collection across providers.
- **`MainActivity.kt`, `Orphic.kt`, `Discover.kt`:**
  - Added `Browser.openArtistByName(name)` (wired through `BrowsePage.openArtist`) so tapping an artist in **Try an artist** (Search) or **Artists to explore** (Home) opens their dedicated artist page immediately with their full song list instead of triggering a text search. Pressing Back returns cleanly to the exact origin screen (Home or Search Artists).
  - Avoided empty `" · ARTIST"` separator while the placeholder artist header resolves.
- **`CatalogueTest.kt`:** Added `artistCollectionsDeduplicateAcrossProvidersPreferringArtworkAndSpotify` verifying deduplication, non-artist preservation, and `findArtist`.
- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) → **BUILD SUCCESSFUL** (**69/69 deterministic tests passed**, 0 failed, 0 skipped).
  - Installed in-place onto **`7b9a9637` (`CPH2723`)** (`install -r` → `Success`, COLD launch `529 ms`, user data preserved).
  - APK SHA-256: `e119c3fca0fd2f0c12f1370344622341a51c81098c427c179d4dabdb687ff1e7`.

### Results on 2026-12-27 (Home & Search redesign, Pixelify Sans headers, expanded moods & artists)

- **Typography (`Design.kt`, `Library.kt`, `Discover.kt`):**
  - Added optional `pixel: Boolean = false` to `Heading(...)` and enabled `Pixelify Sans` on the **Library** and **Search** screen headers.
- **Search (`Discover.kt`, `BrowseArt.kt`):**
  - Removed the **Playlists** filter tab from Search UI (`SearchBrowseFilters = Songs, Albums, Artists`; internal enum preserved for catalogue/import APIs).
  - Added a **Suggestions** section on empty Search showing the top 5 live trending tracks (`#1 Trending`–`#3 Trending`) with one-tap playback.
  - Expanded pixel-art **Moods** (`Scene`) from 6 → **10** original nearest-neighbour landscapes (`Rainy day`, `Late drive`, `Sleep`, `Morning`), adding trailing spacer padding for balanced 3-column tablet rows.
  - Expanded **Try an artist** from 4 → **12** curated artists.
- **Home (`Home.kt`, `Discover.kt`, `Orphic.kt`):**
  - Trimmed **In rotation** to a tight curated **5 rows** (removing the dangling Load more button on Home).
  - Added original discovery shelves: **Speed dial** (3×2 square artwork tile grid with bottom legibility scrim), **Moods & vibes** horizontal pixel-scene strip, **Rediscover favourites** shelf, and **Artists to explore** circular avatar strip — with zero-duplicate filtering across `Spotlight`, `Speed dial`, `Keep listening`, `Quick picks` (6 tracks), and `In rotation`.
  - Wired `onQuickSearch` in `Orphic.kt` so tapping any mood or artist on Home jumps directly to Search with that query.
- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) → **BUILD SUCCESSFUL** (**68/68 deterministic tests passed**, 0 failed, 0 skipped).
  - Cleanliness check: zero forbidden reference-app names across `shared/src`, `ui/src`, `app/src`.
  - Visually inspected **Home** and **Search** live on **`7b9a9637` (`CPH2723`)** (upgraded `Speed dial` from cramped 2-column horizontal cards to a clean 3×2 square artwork grid after the first visual check).
  - Installed in-place (`install -r` → `Success`, `360 ms`, zero `AndroidRuntime` errors; user data preserved).
  - APK SHA-256: `53d7c878ed0b9b422b1de72c93de0c015f03af4342248c94dc547b95a6f50118`.

### Results on 2026-12-27 (Fix Spotify playlist import HTTP 403 via spclient extended-metadata)

- **Diagnosis from `adb logcat`:** Authentication and `rootlist` succeeded, but tapping **Import** failed with `stage=spotify_playlist_gql http=403` because Pathfinder rejected the Android `client-token`.
- **Fix:**
  - `SpotifyConnectClient.kt`: added `SpotifyTrackMetadataParser` and switched `fetchPlaylistTracks` to `GET spclient.wg.spotify.com/playlist/v2/playlist/<id>` (ordered canonical `spotify:track:<id>` URIs, skipping `spotify:local:`) followed by batched `POST spclient.wg.spotify.com/extended-metadata/v0/extended-metadata` (kind `10`, 40 tracks/batch, decoding Base62 GID, title, artists, album, duration, and largest `i.scdn.co` artwork while preserving `Spotify · via YouTube` provenance).
  - `Import.kt` & `MainActivity.kt`: added an inline lime `status` banner inside `ImportPlaylistSheet` so `"Imported “Title” (N tracks)."` appears immediately above the list.
  - `PlaylistImportTest.kt`: updated mock-engine test to verify `playlist/v2/playlist`, `extended-metadata`, Base62 GID, ZigZag duration, artists, artwork, and provenance.
- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) → **BUILD SUCCESSFUL** (**68/68 deterministic tests passed**, 0 failed, 0 skipped).
  - Cleanliness check: zero forbidden reference-app names across `shared/src`, `ui/src`, `app/src`.
  - Installed cleanly in-place onto **`7b9a9637` (`CPH2723`)** (`install -r`, `Success`, COLD launch `611 ms`, zero `AndroidRuntime` errors; signed-in Spotify session preserved).
  - APK SHA-256: `dacf112c590c6331b17559bfc68dd08a603378025fc9c4631671b4083be6cc09`.

### Results on 2026-12-27 (Native Spotify login5 email OTP + spclient rootlist, eliminating HTTP 429)

- **Root cause found via `adb logcat`:** `stage=spotify_api http=429` — Spotify aggressively rate-limits Web API `v1` endpoints for web-player tokens, causing `"provider is busy"` even after sign-in succeeded.
- **Original replacement architecture:**
  - `SpotifyWire.kt`: minimal bounds-checked protobuf wire encoder/decoder (`WireEncoder`/`WireDecoder`), cancellable multi-core SHA-1 Hashcash solver (`ProofOfWork`), and `SpotifyDeviceProfile` Android identity payload (no external protobuf dependency).
  - `SpotifyConnectClient.kt`: negotiates `clienttoken.spotify.com/v1/clienttoken` (solving Hashcash), authenticates via `login5.spotify.com/v4/login` **email one-time code** (zero password stored, zero WebView cookies), restores tokens silently via `login5.spotify.com/v3/login` encrypted credential exchange, fetches display name from `spclient.wg.spotify.com/user-profile-view/v3/profile/...`, lists saved playlists from `spclient.wg.spotify.com/playlist/v2/user/.../rootlist`, and loads full track metadata (including private playlists) through Pathfinder `fetchPlaylist` with the user's bearer token + matching Android `App-Platform` / `Spotify-App-Version` headers. Zero requests go to rate-limited Web API `v1`.
  - `PlaylistImport.kt`: updated `SpotifySession` to store encrypted `username`, `storedCredentialBase64`, `accessToken`, `expiresAtMs`, `deviceId`, and `profile`; replaced `SpotifyAuthState` with `Disconnected`, `SendingCode`, `AwaitingCode(email, codeLength, error)`, `VerifyingCode`, `Connected`, and `Failed`.
  - `Import.kt`, `Library.kt`, `Orphic.kt`, `AuraApp.kt`, `AndroidManifest.xml`, `MainActivity.kt`: removed `SpotifySignInActivity` WebView and built a sleek inline email + 6-digit OTP login flow directly inside `ImportPlaylistSheet` backed by a `CompletableDeferred<String>` coroutine handoff and real Android `Build`/display metrics.
  - `PlaylistImportTest.kt`: 9 deterministic tests covering `WireDecoder` bounds checks, `ProofOfWork` SHA-1 trailing zeros, `SpotifyRootlistParser` (including skipping `404` entries), encrypted `SpotifyAuthStore` round-trip/corruption recovery, and full mock-engine `clienttoken` → `login5` email OTP → profile → `rootlist` → Pathfinder flow with redacted diagnostics.
- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) → **BUILD SUCCESSFUL** (**68/68 deterministic tests passed**, 0 failed, 0 skipped).
  - Zero leftover `SpotifySignInActivity`, `sp_dc`, `SpotifyPkce`, `api.spotify.com`, or forbidden reference-app names across `shared/src`, `ui/src`, `app/src`.
  - Installed cleanly in-place onto **`7b9a9637` (`CPH2723`)** (`install -r`, `Success`, COLD launch `626 ms`, zero `AndroidRuntime` errors; user data preserved).
  - APK SHA-256: `877f3ab540befad1feddf38d5c0977c1db9f65e7004f9a7c0304bc4f91fad62c`.

### Results on 2026-12-27 (Direct WebView Spotify sign-in matching YouTube Music)

- Replaced Spotify's Client ID / OAuth PKCE setup and `orphic://spotify/callback` intent filter with an isolated in-app WebView sign-in flow mirroring YouTube Music's exact authentication model:
  - `PlaylistImport.kt`: replaced `clientId`/`refreshToken` on `SpotifySession` with `spDcCookie`; added pure-Kotlin `SpotifyCookieTools` (`extractSpDc`, `hasSpDc`, `formatSpDcHeader`, HTTPS host allowlist covering Spotify, Google, and Apple SSO).
  - `SpotifyConnectClient.kt`: removed `SpotifyPkce` and OAuth form exchange; added `verifySession(spDc)` (mints a user-scoped token via `open.spotify.com/api/token` reusing Orphic's `SpotifyTotp`, rejects `isAnonymous == true`, verifies profile via `/v1/me`, refreshes expired tokens via encrypted `sp_dc`, redacts all secrets from diagnostics).
  - `SpotifySignInActivity.kt`: non-exported Android-view WebView login activity (no `@JavascriptInterface` bridge, file/content access and mixed content disabled, HTTPS host allowlist, encrypts verified session immediately into `spotify_session.bin`).
  - `AuthSignInActivity.kt` & `SpotifySignInActivity.kt`: scoped cookie expiry per service domain on sign-out so disconnecting one account does not log out the other.
  - `Import.kt`, `Library.kt`, `Orphic.kt`, `AndroidManifest.xml`, `MainActivity.kt`: removed Client ID input, PKCE state handling, and `singleTop` deep link; wired `SpotifySignInActivity` result launcher symmetrically with `AuthSignInActivity`.
  - `PlaylistImportTest.kt`: updated and expanded to 8 deterministic tests verifying `SpotifyCookieTools`, `isAnonymous == true` rejection, `sp_dc` encryption/corruption recovery, redaction, and playlist provenance.
- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) → **BUILD SUCCESSFUL** (**67/67 deterministic tests passed**, 0 failed, 0 skipped).
  - Zero leftover `SpotifyPkce`, `orphic://spotify`, Client ID UI strings, or forbidden reference-app names across `shared/src`, `ui/src`, `app/src`.
  - Installed cleanly in-place onto **`7b9a9637` (`CPH2723`)** (`install -r`, `Success`, `272 ms`, zero `AndroidRuntime` errors; user data preserved).
  - APK SHA-256: `12170057bc0178d03fb3893b7d72c0061959466662dee805af679c6fa40b01b6`.
  - Note: Existing `SpotifyAuthStore` files from the previous PKCE shape fail closed cleanly back to `Disconnected` if present.

### Results on 2026-12-27 (Playlist import: public links, YouTube Music library & official Spotify OAuth PKCE)

- **Shared KMP contracts & clients (`shared`):**
  - `PlaylistImport.kt`: `RemotePlaylistSource`, `RemotePlaylistSummary`, `ParsedPlaylistLink`, strict `PlaylistLinkParser` (allowlisted HTTPS Spotify/YouTube Music URLs and `spotify:` URIs; rejects HTTP, unknown hosts and invalid IDs), non-destructive `PlaylistMergeMode` / `PlaylistImportMerger` (deduplicates, caps imports at 500 tracks, supports Merge / Replace / Save as copy), and UI-safe Spotify OAuth state models (`SpotifyAccountProfile`, `SpotifySession`, `SpotifyAuthState`).
  - `YouTubeLibraryClient.kt`: authenticated JSON InnerTube client fetching `FEmusic_liked_playlists` (plus `LM` Liked Music) and paginated `VL<id>` playlist tracks using existing encrypted `AuthStore` + `SAPISIDHASH` signing, bounded continuation loops, and redacted diagnostics.
  - `SpotifyConnectClient.kt`: RFC 7636 PKCE (`SpotifyPkce`, S256 challenge, `orphic://spotify/callback`, zero bundled client secret), encrypted `SpotifyAuthStore` (`spotify_session.bin`, completely separate from `listening.json` backups, fail-closed corruption recovery), and official Spotify Web API `/v1` client (`exchangeCode`, `ensureFresh`, `listPlaylists`, `fetchPlaylistTracks`) preserving `Spotify · via YouTube` provenance without inferring playable URLs.
  - `SpotifyProvider.kt`: added cancellation-safe `playlistTitle(uri)` helper so pasted public Spotify playlists receive their real display name.
  - `PlaylistImportTest.kt`: 7 deterministic tests covering link parsing/SSRF rejection, Merge/Replace/Copy deduplication, PKCE URL generation, `YouTubeLibraryClient` mock-engine pagination stop & redaction, `SpotifyAuthStore` encryption/corruption recovery, `SpotifyConnectClient` provenance, and YouTube track parsing.
- **Compose Multiplatform UI (`ui`):**
  - `Import.kt`: original segmented-glass `ImportPlaylistSheet` combining (1) zero-login public link import, (2) signed-in YouTube Music library & Liked Music import, (3) official Spotify OAuth 2.0 + PKCE connection (with user-supplied 32-hex Client ID), and (4) non-destructive duplicate-playlist conflict dialog.
  - `Library.kt` & `Orphic.kt`: added **Import** trigger in Playlists header & empty state, and **Import playlists** row in Settings showing live Spotify connection state.
- **Android wiring (`app`):**
  - `AndroidManifest.xml`: `singleTop` launch mode + `orphic://spotify/callback` intent filter on `MainActivity`.
  - `AuraApp.kt`: shared `KeystoreCipher`, `YouTubeLibraryClient`, `SpotifyAuthStore`, and `SpotifyConnectClient` in Koin.
  - `MainActivity.kt`: single-use CSRF `state` verification on OAuth callbacks, live import state management, link pagination, remote playlist import, and sign-out cleanup.
- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) → **BUILD SUCCESSFUL** (**66/66 deterministic tests passed**, 0 failed, 0 skipped).
  - Installed cleanly in-place onto **`7b9a9637` (`CPH2723`)** (`install -r`, `Success`, COLD launch `623 ms`, user data preserved).
  - APK SHA-256: `f64aa953b38e3c018548d122f645742d7e0f0381b2986975ac5b04892ff63057`.
  - Note: Live OAuth callback requires a user-supplied Spotify Developer App Client ID with redirect URI `orphic://spotify/callback`; public Spotify & YouTube Music playlist links work immediately with no account.

### Results on 2026-12-27 (4-step onboarding flow & optional encrypted authentication)

- **Shared KMP contracts & persistence (`shared`):**
  - `Onboarding.kt`: platform-independent `OnboardingStep` (`Welcome`, `Permissions`, `Personalise`, `Account`), `PermissionKey`, `PermissionState`, and `PermissionEntry`.
  - `Auth.kt`: non-secret `AccountProfile` (safe for UI, with `maskedEmail()`), secret `AuthSession` (never passed to UI or written to `listening.json`), `AuthState`, `SecretCipher`, and pure-Kotlin `CookieTools` (cookie merging/formatting, SAPISID-family detection, `dataSyncId` normalization, strict HTTPS Google/YouTube sign-in host allowlist).
  - `AuthStore.kt`: dedicated atomic encrypted credential store (`auth_session.bin`) completely decoupled from `listening.json` backups, with fail-closed corruption recovery.
  - `InnerTubeAuth.kt`: original SHA-1 `SAPISIDHASH` header builder (`AuthSigning`), `AccountMenuParser`, and `InnerTubeAuthClient` verifying captured sessions against `/youtubei/v1/account/account_menu` with redacted diagnostics (no cookies, tokens, Authorization headers, or raw JSON logged).
  - `AuthTest.kt`: 8 deterministic unit tests covering cookie merging, host allowlist, email masking, SHA-1 signing, `account_menu` parsing, encrypted store round-trip/corruption recovery, and mock-engine verification/redaction.
- **Compose Multiplatform UI (`ui`):**
  - Upgraded `Welcome.kt` to an original 4-step segmented-glass onboarding flow preserving Orphic's identity (`Pixelify Sans`, `Outfit`, palette, lime accents):
    1. **Welcome:** cover fan, gesture guide, and **Restore from backup** shortcut.
    2. **Permissions:** live-checked `Notifications` (Android 13+ prompt) plus honest `System` explanations for SAF per-file local audio access, background playback, and network (no microphone, contacts, or full-storage scan requests).
    3. **Personalise:** live Theme mode selector (`System` / `Dark` / `AMOLED` / `Light`), Home sound style grid, and local-only `Remember plays` toggle.
    4. **Account (optional):** YouTube Music sign-in/out status card with privacy summary and masked email display; works fully signed out.
  - Added `Account` row in `Settings` (`Library.kt`) and deep-entry `editingStep` routing (`Orphic.kt`) to revisit `Personalise` or `Account` directly.
- **Android integration (`app`):**
  - `KeystoreCipher.kt`: hardware-backed (where supported) Android Keystore AES-256-GCM implementation of `SecretCipher` (`orphic_auth_v1`, randomized 12-byte IV).
  - `AuthSignInActivity.kt`: isolated lightweight Android-view WebView sign-in activity (Compose stays strictly in `:ui`). No `@JavascriptInterface` native bridge; read-only `evaluateJavascript` extracts `VISITOR_DATA`/`DATASYNC_ID` on `youtube.com`, file/content access and mixed content disabled, HTTPS host allowlist enforced, cookies cleared on sign-out.
  - Added `POST_NOTIFICATIONS` permission and non-exported `AuthSignInActivity` to `AndroidManifest.xml`; registered `AuthStore` and `InnerTubeAuthClient` in `AuraApp.kt`; wired live permission refresh and auth lifecycle into `MainActivity.kt`.
  - Anonymous playback resolver (`VISIONOS@0.1` + fallback ladder) remains untouched; credentials are stored for opt-in future personalized features without altering playback reliability.
- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug` (JDK 17 toolchain) → **BUILD SUCCESSFUL** (**59/59 deterministic tests passed**, 0 failed, 0 skipped).
  - Installed cleanly in-place onto **`7b9a9637` (`CPH2723`)** (`install -r`, `Success`, `429 ms`, zero `AndroidRuntime` crashes; user data preserved).
  - APK SHA-256: `9af34da9a1167e9746fade0a9c53bc537ecc041c9e94d0547bf40e471f0c2efc`.
  - Note: Fresh-install onboarding and live Google WebView sign-in were not executed destructively on the user's primary phone to preserve data; test interactively on a secondary profile/emulator or via **Settings → Account**.

### Results on 2026-12-27 (YDS-inspired UI polish preserving Orphic identity)

- Studied YumaPlayer's `YDS.md` (v2.3), `COMPONENT_GUIDE.md`, and core components while keeping Orphic's exact brand identity (`Pixelify Sans` + `Outfit`, pixel note/wordmark, `PixelMark`s, pixel `Landscape` scenes, `#0b0c0e` / `#000000` AMOLED / `#f6f6f4` Light + `#B6FF3B` Lime, no pixel snow, no copied code/assets/fonts).
- **Commit `c57a7f4`:**
  - `Design.kt`: position-aware `0.7.dp` vertical specular rim lighting on `surfacePanel()` (no runtime blur on list rows, soft `Middle` joint seams), richer `dockSurface()` lighting, monochrome matte squircle `IconBadge`s (lime reserved for active/checked toggles), `70.dp` minimum settings rows with `pressScale` before `surfacePanel`, and `28.dp` top-glowing `OptionSheet` modals.
  - `Home.kt`: glass-framed header icon buttons (`Tune` / `Gear`), specular `Spotlight` card with horizontal legibility scrim behind blurred covers, and segmented glass `Quick picks` cards (avoiding double border on active rows).
  - `Discover.kt`: segmented `Recent searches`, 2-column glass genre/artist pills with chevrons, `Landscape` mood cards with bottom scrim & hairline rim, and segmented `CollectionRow` items.
  - `Player.kt`, `Orphic.kt`, `Library.kt`: subtle swipe grabber pills on `MiniPlayer` & `NowPlaying`, `28.dp` top-glowing `Playback` tools, `Signal path`, and `Queue` sheets, lime-tinted active pill on `NavigationStrip`, subtle active glass `TrackRow`, and a framed `About` brand card in Settings.
- **Verification:** `./gradlew :shared:jvmTest :app:assembleDebug` → **51/51 deterministic tests passed** (0 failed, 0 skipped). Installed cleanly on **`7b9a9637` (`CPH2723`)** (`install -r`, `Success`, `320 ms`). Visually checked `Library` in Light theme on `CPH2723`. APK SHA-256: `1af37adee3dc3a31dd88b740894ec929e2814a72e03cc057a3790c884de7bf13`.

### Results on 2026-12-26 (Phase 2 Batch 2B — Appearance, Audio, Lyrics & Library Maturity)

Shipped as 5 focused, independently verified local commits on `main` (never pushed):

1. **`1c84001` — AMOLED theme, accent presets, animation level override and marquee titles**
   - Added `ThemeMode.Amoled` (pure `#000000` black), `AccentPreset` (`Orphic Lime`, `Ice Cyan`, `Warm Coral`, `Studio Violet` with WCAG AA light-theme ink), `MotionMode` (`System` / `Reduced` / `Off`), and `basicMarquee` scrolling for long track titles (motion-aware).
2. **`b04b477` — Streaming quality, independent pitch, System EQ launcher and Signal Path sheet**
   - Added `AudioQuality` (`High` / `Balanced` / `Data saver`) wired to `InnerTubeJson.audioFormats()`, independent `playbackPitch` (`0.75×`–`1.5×`), System EQ intent launcher (`ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL` with active `audioSessionId`), and reactive `SignalSheet` displaying real decoder codec, MIME, bitrate, sample rate, channels, lossless/lossy class, stream client, loudness offset dB, and session ID (plus clickable badge chip in `NowPlaying`).
3. **`17daeb4` — Attenuation-only loudness normalization**
   - Extracted `playerConfig.audioConfig.loudnessDb` and wired `CMD_LOUDNESS_NORM` to safely attenuate loud tracks (`0.2f..1.0f`, never amplifying/clipping).
4. **`72d93f0` — Offline lyrics disk cache and lyrics text size selector**
   - Added bounded atomic `LyricsDiskCache` (`lyrics_cache.json`, max 80 entries) with offline fallback in `LyricsClient`, plus `LyricsSize` (`Compact` / `Standard` / `Large`) preference.
5. **`a05db91` — Backup/restore JSON, redacted diagnostics export, clear lyrics cache and lyric sharing**
   - Added `ListeningStore.encode()` / `decode()`, Android SAF JSON backup export/restore (non-destructive on invalid files), in-memory redacted diagnostic log ring buffer (max 120 entries) with `.txt` export, Clear lyrics cache action, and long-press lyric line sharing (`ACTION_SEND`).

- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug` → **48/48 deterministic tests passed** (0 failed, 0 skipped).
  - Android `PlaybackTest` on `emulator-5580` → **OK (1 test, 17.757s)**.
  - APK: `app/build/outputs/apk/debug/app-debug.apk` (SHA-256 `e71827180d601d2011874bf34e02c7f12d33f2c2c2aa67ecf98a0b3c08cacfa7`).
  - Note: `7b9a9637` is currently disconnected from ADB; reconnect to install this latest APK (`e7182718...`).
  - Remaining roadmap items (not started yet): dual-deck crossfade, built-in parametric EQ, offline stream downloads, local folder browsing, multi-provider lyrics / word-by-word sync, Home screen Glance widgets, Android Auto `MediaLibraryService`, ListenBrainz/Last.fm, authorized open catalogs (Audius/OpenSubsonic/Jellyfin/Radio Browser), and in-app update check.

### Results on 2026-12-26 (HTTP 400 `failedPrecondition` root-cause fix + Phase 2 Batch 2A)

- **Root cause of intermittent `"This recording can’t be played on this device."` (`StreamFailure.Unsupported`):**
  - Reproduced live on `emulator-5580` (`cw-Jnb6IIEA` failed in ~1s on cold start) and caught directly from YouTube's InnerTube response: `/sw.js_data` intermittently (~10–30% of sessions) issues `visitorData` tokens that cause `VISIONOS@0.1`'s `/youtubei/v1/player` call to return **HTTP `400` (`"Precondition check failed."` / `failedPrecondition`)**.
  - Because `httpFailure(400)` fell into `else -> StreamFailure.Unsupported` and was not caught for `visitorData` refresh or client fallback, every song failed with `"This recording can’t be played on this device."` until the app restarted or the 30-minute visitor cache expired.
  - Verified live that **both** `IOS@21.03.1` (with the same token) and re-fetching `visitorData` (with `VISIONOS@0.1`) immediately return HTTP `200`.
- **Fixes implemented:**
  - Mapped HTTP `400` to `StreamFailure.Busy` (still `retryOnce = false`) instead of `StreamFailure.Unsupported` in `StreamFailure.kt`.
  - Sent a single clean `contentType(ContentType.Application.Json)` header (filtering duplicate `Content-Type` from `headers {}`) and attached `httpStatus` to `ProviderFailureException` in `InnerTube.kt`.
  - Updated `YouTubePlaybackResolver` to catch `httpStatus == 400` on `/youtubei/v1/player`, refresh `visitorData` (up to 2 times) and **retry `VISIONOS@0.1` first** (since `IOS@21.03.1`/`IOS@20.10.4` accept `bytes=0-1` and `bytes=0-65535` yet return HTTP `403` on ExoPlayer's open-ended reads!), and probe non-`VISIONOS` fallback clients with `bytes=0-1048575` so chunk-restricted URLs never falsely pass `probe()`.
  - Fixed `Notice` left lime accent bar clipping inside its rounded glass container (`Design.kt`).
  - Added stage/HTTP-status diagnostics to `InnerTubeSession.checkStatus()` and `YouTubeProvider.resolveStream()` (redacted: no URLs, tokens, headers or bodies).
- **Phase 2 Batch 2A (Priority 1 core experience):**
  - **Queue:** drag-to-reorder handle (with Move up/down accessibility actions), **Save** queue as playlist dialog, and confirmable **Clear** queue (`AudioEngine.move` / `AudioEngine.clear` wired to Media3).
  - **Mini-player gestures:** swipe up to expand, swipe left/right for next/previous with subtle motion-aware drag feedback.
  - **Search history:** persisted recent search queries (`rememberedSearch` / `removeSearch` / Clear) shown on empty Search screen.
  - **Library polish:** persisted **Sort** chips (`Order`, `Title`, `Artist`, `Duration`) and **Rename playlist** dialog.
- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug :app:assembleDebugAndroidTest` → **45/45 deterministic tests passed** (including `playerHttp400RefreshesVisitorAndRetriesVisionOsFirst`, `playerHttp400AcrossAllClientsStopsCleanlyAsBusy`, and `searchHistoryRenameSaveQueueAndSortWorkCleanly`).
  - `PlaybackTest` on `emulator-5580` → **OK (1 test, 16.938s)**.
  - 5/5 consecutive cold-start live plays on `emulator-5580` (`cw-Jnb6IIEA`) → **all `stage=probe_ok client=VISIONOS@0.1 status=206 itag=251`** with zero errors.
  - APK SHA-256: `0c884a993bdb67b3387d564660dc6f763b3cdd25916e085b5c9c2f7d67043e44`.

### Results on 2026-12-26 (Phase 1 — Playback reliability fix)

- Root-caused the intermittent `"This recording isn’t allowed to play here."` (`StreamFailure.Denied`) error across multiple songs by inspecting Orphic's resolver alongside YumaPlayer's fallback ladder, `StreamUrlCache`, and `StreamErrorRouter`, and probing live InnerTube client responses:
  1. Orphic's primary fallback client (`IOS@19.29.1`) was returning HTTP `400` live, while `IOS@21.03.1` and `IOS@20.10.4` returned HTTP `206` with direct audio URLs and no `n`-parameter throttling.
  2. `YouTubePlaybackResolver.formatUrl()` swallowed `n`-parameter deobfuscation failures via `.getOrDefault(patched)`, passing raw URLs that `googlevideo.com` rejects with HTTP `403`, and `getSignatureTimestamp()` was uncaught.
  3. Any single-client CDN `probe()` HTTP `403`/`404`/`410`/`416` immediately aborted the entire client ladder as `StreamFailure.Denied`, with no per-`(videoId, client)` or global client cooldown.
  4. `InnerTubeSession` pinned `visitorData` for 30 minutes with no invalidation or stale-token bot-check refresh; `isBotCheck()` only checked curly apostrophes (`’`).
  5. `PlaybackService` used `DefaultHttpDataSource` (`HttpURLConnection`) while the resolver probed with Ktor `OkHttp`, only invalidated cached streams inside `AndroidEngine` (missed when backgrounded/UI closed), and didn't react to Wi-Fi ↔ cellular network switches (IP-bound `403`s).
- **Fixes implemented:**
  - Updated `IOS` to `21.03.1` and added `IOS_20` (`20.10.4`) ahead of legacy clients; normalized apostrophes in `isBotCheck()`.
  - Added `InnerTubeSession.invalidateVisitor()`, `isVisitorOlderThan()`, and bounded **1-time** refresh on bot-check when the cached `visitorData` is already stale (`> 5 min`). Fresh-session bot challenges and all player-API refusals (`playabilityStatus` denials, HTTP `401/403/404/410/429/451` on `sw.js_data` and `/youtubei/v1/player`, `401`/`429`/`451` on probe, HTML challenges) remain strictly terminal.
  - Added `PlaybackClientHealth` (10-min per-`(videoId, client)` backoff + 2-min global cooldown after 2 distinct videos fail within 60s, max 128 entries) and bounded CDN fallback (`MAX_CLIENT_ATTEMPTS = 3`) across healthy clients on `403/404/410/416` without probing extra formats on the same rejected client.
  - Stopped swallowing `n`-parameter deobfuscation failures (`getOrNull()`); wrapped `getSignatureTimestamp()` in `runCatching`.
  - Switched Media3 playback transport to `OkHttpDataSource.Factory(app.streamHttpClient)` (`androidx.media3:media3-datasource-okhttp:1.7.1`) matching the resolver's OkHttp TLS/HTTP2 stack.
  - Added a service-side `Player.Listener` (handles HTTP failure invalidation & client cooldown even when the UI is closed) and a `ConnectivityManager.NetworkCallback` (clears IP-bound stream caches & invalidates `visitorData` when the active network changes).
  - Added redacted `OrphicPlayback` diagnostic logging (`stage`, `provider`, `ref=*xxxx`, `client`, `itag`, `status`, `expired`, `failure` — never URLs, `visitorData`, headers, or response bodies).
- **Verification:**
  - `./gradlew :shared:jvmTest :app:assembleDebug :app:assembleDebugAndroidTest` → **42/42 deterministic tests passed** (5 new tests covering CDN 403 fallback, 3-attempt bound, stale `visitorData` single refresh, `onStreamHttpError` cooldown & `onNetworkChanged`, and global client cooldown).
  - `./gradlew :shared:liveProviderTest` → **PASSED** (`25s`).
  - `adb -s emulator-5580 shell am instrument -w org.aura.player.test/androidx.test.runner.AndroidJUnitRunner` → **OK (1 test, 20.046s)** with `OkHttpDataSource`; verified redacted `OrphicPlayback` log lines.
  - Note: Phase 2 (Priority 1–6 feature parity gaps in `YUMA_FEATURE_GAP.md`) is queued next after Phase 1 verification.

### Results on 2026-12-26 (Glassmorphic redesign, Light theme, snow removal & feature gap study)

- JDK 17 and SDK 35. All **37 deterministic tests** passed (`./gradlew :shared:jvmTest`, including `ListeningTest.legacyJsonWithSnowFieldLoadsCleanly` confirming backward compatibility with older `listening.json` files). Built `app/build/outputs/apk/debug/app-debug.apk`.
- Removed pixel snowfall completely. Added **Dark / Light / System** theme support (with automatic status/navigation bar appearance switching), **Card / Full bleed** player style toggle, **Ambient glow & blur**, **Inline lyrics preview**, real **Playback speed** (`0.75×`–`2.0×` via Media3), real **Skip silence** (wired via custom Media3 session command to `ExoPlayer.skipSilenceEnabled`), **Sleep timer** (`Off`, `15/30/45/60 min`, `End of track`), and **Pause history**.
- Upgraded all screens to Yuma-inspired **segmented glass cards** (`SegmentGap = 3.dp`, composite `20.dp`/`6.dp` radii, position-aware vertical specular hairline rims, spring whole-card press compression), floating frosted mini-player & pill navigation bar with opaque elevated tint + fade scrim (eliminating scroll bleed-through), pill-enclosed transport cluster in Now Playing, and segmented `OptionSheet` modals — keeping Orphic's exact dark palette and bundled `Pixelify Sans` + `Outfit` fonts.
- Visually inspected **both Dark and Light themes** on `emulator-5580` (`1080×2220 @ 440dpi`): Home, scrolled Home, Search, Library, Settings, Theme selector sheet, MiniPlayer, and Now Playing (both **Card** and **Full bleed** modes).
- Installed and launched on connected physical phone **`7b9a9637` (`CPH2723`)** via `adb -s 7b9a9637 install -r` → `Success`, COLD start `700 ms`.
- Documented complete YumaPlayer options & feature gap analysis in [YUMA_FEATURE_GAP.md](YUMA_FEATURE_GAP.md).

## Physical Android check

Use Android 8 or newer. Enable developer options and USB debugging, connect by USB, unlock and accept the computer prompt. From the project directory with Android platform-tools on PATH, run

```sh
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.aura.player/.MainActivity
```

1. Inspect Home, playlist covers, search filters and source-specific notices. Confirm credit links from a track’s menu.
2. Import permitted audio in Library. Play, seek, open lyrics, add to queue and skip. Check notification controls in the background.
3. Save a favourite and a playlist, then reopen the app and check persistence. Check reduced motion with battery saver and disabled animations.
4. Disconnect during a fresh search and confirm the provider notice. Reconnect and retry.

For playback diagnostics, use `adb shell dumpsys media_session` and look for `org.aura.player`.

## Interface refinements

Each milestone below passed `:shared:jvmTest :app:assembleDebug`.

- The queue sheet wraps short lists and opens long queues at the current item.

- Lyrics expand into a full-height reader with compact transport, line seeking, sharing and motion-aware scrolling.

- Swipe the cover left or right to change tracks, up for queue and down to collapse. Secondary controls scroll on narrow screens.

- Home uses a compact brand lockup over artwork and groups the first nine catalogue rows into swipeable pages on larger feeds.

- Collection paging uses the selected provider collection independently of search scope. Added deterministic coverage for same-title albums and All-source pagination. JVM tests and debug build passed.

- Tracks without covers have deterministic pixel landscapes using the bundled accent palette.

- Search retains previous query shortcuts and adds mood browsing. Collection results use a two- to four-column artwork grid with source labels.

- The navigation indicator follows taps or a horizontal drag across the dock, respects reading direction and snaps with motion disabled.

- Back from a collection restores the parent results and keeps the search list position. Nested pages return to the enclosing collection.

- Tap Now playing to change speed, set a sleep timer, inspect signal path or view source credits. Active values stay visible in the player.

- Light mode keeps an even dark edge under the Home artwork. Full-bleed playback has a stronger theme-aware backdrop behind the title and controls.

### Android review

- 49 deterministic JVM tests passed. The API 32 emulator passed PlaybackTest with synthetic loopback audio, including seek, background playback, automatic transition, refusal and recovery.
- Compared Home, Search and Library with the official YumaPlayer FOSS release. Rechecked dark and light modes, mini-player, both artwork styles, dock drag, swipe to expand queue and collapse player, playback tools, local WAV seek and pause, short and long queues, playlists, artist groups, provider album grids, album details and back navigation. Back restored the same album grid position.
- The local WAV exercised the missing-lyrics view. The later isolated review below covers timed highlighting. No live provider test suite was run.
- Emulator captures are local build artifacts in `build/orphic-review/`. Test tones may appear in emulator history. No third-party media is bundled with the app.

- Removed the accent picker. Older listening files and backups can still round-trip their retired accent field, which no longer affects rendering.

- The dock stays in place through tab transitions. Spotlight art and page markers respond to swipes. Reduced motion skips the entrance and artwork effects.

- Settings use standalone icons, distinct lyrics controls and full-row switches with a single accessibility target and motion-aware thumb.

- Player and mini-player interpolate playback ticks without changing the engine. Scrubbing uses direct positions, and reduced motion skips interpolation.

- Spotlight favours concise titles with artwork among the first twenty playable streams. Full catalogue ordering and playback rights stay unchanged.

- The overview includes direct playlist shortcuts and recent track actions. Counts reference saved items and loaded local files.

- Verified the fixed lime theme in dark and light Appearance, reduced motion, rapid tab changes, playlist shortcuts, local audio scrubbing and pause on API 32. Restored Dark and System motion. All 49 JVM tests, the debug build and the Android PlaybackTest passed.

### Playback and first launch

- Mini and full players accept deliberate pulls and short flicks. Cover changes crossfade, framed covers ease back on pause and motion preferences disable these effects.

- Synced lyrics ease emphasis without changing line layout. Manual scrolling releases auto-follow, and the reader offers Follow lyrics, line seeking, sharing and a scrubber.

- The queue retains transport and time on phones, shows the current title when scrolled away and uses measured row heights for drag reordering.

- New stores request setup. Legacy profiles and backups skip it. Only approved music styles form queries. Local ranking respects paused history, provider identity and stream eligibility.

- New listeners can skip setup, choose a starting style and control listening history. Settings > Music preferences reopens the choices. The Home shelf uses actual catalogue results with provider attribution, local ranking and empty-state retry.

- Swipe up on the left half for lyrics or the right half for queue. Pull the reader header down to exit. Full-bleed covers now pan and fade into the ambient layer. Skipping setup retains any history opt-out.

- The same cover animates between dock and player when motion is enabled. Lyrics fade out before the follow control to keep its label clear.

- Welcome explains both upward swipe zones without blocking the first playback session.

#### Emulator verification

Compared the official YumaPlayer 1.3.0 FOSS release directly with Orphic on API 32. Opened a temporary silent WAV in YumaPlayer and checked its mini-player, upward gestures, queue transport, full player and empty lyrics state. The published lyrics reference informed the synced view.

An isolated Orphic build used synthetic timestamps and silent loopback playback to exercise line highlighting, manual scroll, Follow lyrics, line seek, header dismissal, queue reorder, track change, collapse and expansion. Captured both cover modes mid-transition. The temporary build and fixture are outside the shipped app. Live provider lyrics and physical device frame pacing remain unverified.

A fresh profile chose Jazz with history off. The provider shelf and preferences persisted on restart. A separate fresh install skipped setup and opened the standard feed. The in-place upgrade went directly to Home and retained the imported file, playlist and favourites. The emulator history includes calibration tones from PlaybackTest.

JDK 17 and SDK 35 passed 51 deterministic JVM tests, debug assembly and the Android PlaybackTest. Local screenshots are in `build/orphic-review/playback.html`.

## After Hours

See [design notes and research](AFTER_HOURS.md) for the visual system, artwork and references. Earlier player-style screenshots and settings notes above are historical.

- After Hours player and navigation foundation. Old style keys are ignored on restore. JVM tests and debug assembly passed.

- Home, welcome and collection pages now share original rooftop art or a grooved record sleeve. JVM suite and Android assembly passed.

- Added original pixel marks for six mood searches, a compact colour-coded library index and settings art. Gradle checks passed.

- Reduced the ambient blur texture to a quarter of each dimension and removed the duplicate artwork mask. Debug APK assembled. Visual review, device testing and frame profiling remain pending at user request.

## Cover-first redesign

This direction supersedes the rooftop and full-bleed layouts. The user requested build only, with testing reserved for their device. Design references and rationale are in [Covers](COVERS.md).

- New type scale, light and dark surfaces, sliding navigation highlight and floating dock.

- Replaced full bleed with a square cover, adaptive two-pane player, floating mini-player, and continuous scrubbing that respects cancellation. Android debug assembly succeeded.

- Home galleries avoid duplicate picks. Artwork, collection detail, mood searches and setup have a new visual system. Archived the old skyline outside app resources.

- Search source picker keeps provider disclosure visible. Library now includes a compact index, two-column albums and playlist mosaics based on four distinct covers. Android debug assembly succeeded.

- Queue reorder gains elevation and haptics. Lyrics use cached edge fades and a lazy plain-text reader. Only current titles scroll and browsing screens no longer consume every playback tick. Android debug assembly succeeded.

- Reselect Home to scroll up, Search to focus a new query, or Library to reopen the index. Recent tracks now sit directly below featured covers. Final debug APK assembled with no tests or device installation.

- The native launch note leads into an original lime pixel pulse on cold start. The app composes underneath. Motion, power and restore preferences are respected. Debug assembly only, no tests.

- Full-screen cover paging composes adjacent artwork and separates vertical pulls from track changes. Added state-aware pixel playback marks and spring settling. Debug assembly only.

- Mini-player keeps controls in stable positions and supports long-press for the queue. Shared cover uses a damped spring. Title and transport transitions respect motion settings. Debug assembly only.

- Synced lyric cues use supplied timestamps and playback speed within each 500 ms sample interval. Scrolling follows nearby rows and snaps across long seeks. Manual scrolling retains an explicit return to sync.

- Queue slots now shift under a lifted cover row. Dragging near the edges scrolls the list, cancelling discards the preview and accessibility moves remain available. Debug assembly only.

- Favourite taps emit brief pixel glints, queue rows mark playing and next positions, and progress advances between engine samples at the selected speed. Final debug assembly succeeded. No tests, device installation or emulator runs.

- Fresh launches wait for window focus and profile readiness before a staggered wordmark, expanding pixel field and note animation. Tap the Home logo to replay. Rotation, battery saver and reduced motion skip it. Debug assembly only, no tests.

- Home and Search have independent requests, pagination, filters and collection history. Empty Search opens its browse surface without issuing a duplicate Home request. Debug APK assembled without tests.

- Shared pixel artwork uses small cached image buffers for mood scenes and a common grid for destination marks. Debug assembly succeeded.

- Search keeps the field, provider selection and privacy note visible. Category tabs, actionable history and original mood illustrations use real queries. Debug assembly only.

- Home now has an artwork-tinted spotlight, pixel paging indicators, personalisation shortcuts and edge-to-edge shelves. Quick picks precede playlist discovery. Debug assembly only.

- Favourites and local audio show counts at the top. Library tabs keep their own scroll positions, album grids adapt to width and playlist rows offer direct playback. No tests run.

- Library tabs now support horizontal swipes with a damped return and haptic feedback. Search delays its loading indicator until provider debounce settles, and Home falls back to saved favourites when discovery is empty. Android debug APK assembled. No tests run.
