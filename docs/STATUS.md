# Orphic status

## Orphic interface

Built on `a9b2493`. The Android identity `org.aura.player`, existing `aura.db`, media URIs, playback engine and providers remain compatible. Personal playlists, favourites, recent listens and the snowfall preference live in a private, atomically replaced metadata file. There is no database migration.

Home, Search, Library and Queue share a compact player. The Home gear opens Settings. The supplied pixel mark and wordmark, local Pixelify Sans and Outfit, six night colours and optional snowfall define the visual system. Snow pauses in the background, in battery saver and with animations disabled.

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

### Results on 2026-12-26 (Orphic redesign completion)

- JDK 17 and SDK 35. All **36 deterministic tests** passed (`./gradlew :shared:jvmTest --rerun-tasks`, including `ListeningTest`). Built `app/build/outputs/apk/debug/app-debug.apk` (17 MB, SHA-256 `4acff3ecc25f4e62782d0f97542be3198cc6423a1166074b54c7d0a5b40f013c`).
- Visually inspected Home, scrolled Home, Search (including focused input), Library (`Local`, `Favourites`, `Playlists`, `Recent`), Track options sheet, New playlist dialog, Queue, Now Playing (including Repeat-1 badge and Lyrics), and Settings on `emulator-5580` (API 32) at both compact **`320dp × 640dp`** (`640×1280 @ 320dpi`) and standard **`1080×2220 @ 440dpi`** displays.
- Verified upgrade preserved existing `aura.db` (28 KB) and `listening.json` (679 B), active Media3 playback via `dumpsys media_session` (`state=3`, `error=null`), live reduced-motion pause (`animator_duration_scale=0`), and zero clip/overlap issues on compact `320dp` Now Playing.
- Refinements completed in this pass: custom `OrphicSeekBar` (fixes Material 3 slider thumb offset/stop-dot glitch), compact-safe `NowPlaying` cover sizing & `fontScale` accounting, singular/plural labels (`1 track`, `1 song`), tap-to-seek synced lyrics with empty/loading states, top-right Repeat-1 badge pill, Library `Recent` tab + direct `+ New` playlist dialog + `Play` button on opened playlists, refined Search source underline & suggestion chips, hairline borders & active indicator on Bottom Nav and MiniPlayer, symmetrical `TrackRow` padding & `tnum` tabular numerals, clickable `Metadata only` rows opening provenance, fixed subpixel vertical striping in generated pixel-landscape sleeves, refined 8-tooth gear & rounded pause glyphs, and cohesive Settings cards with motion/power notice.
- Note: Soft keyboard overlay on the emulator was suppressed by the AVD hardware-keyboard configuration; `imePadding()` / bottom-chrome hiding remains active for soft keyboards on physical devices. Live external audio streaming and physical-device playback (`7b9a9637` intentionally untouched) remain manual checks below.

## Physical Android check

Use Android 8 or newer. Enable developer options and USB debugging, connect by USB, unlock and accept the computer prompt. From the project directory with Android platform-tools on PATH, run

```sh
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.aura.player/.MainActivity
```

1. Inspect Home, playlist covers, search filters and source-specific notices. Confirm credit links from a track’s menu.
2. Import permitted audio in Library. Play, seek, open lyrics, add to queue and skip. Check notification controls in the background.
3. Save a favourite and a playlist, then reopen the app and check persistence. Test the snow switch with battery saver and disabled animations.
4. Disconnect during a fresh search and confirm the provider notice. Reconnect and retry.

For playback diagnostics, use `adb shell dumpsys media_session` and look for `org.aura.player`.
