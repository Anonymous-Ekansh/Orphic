# Aura status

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

### Results on 2026-12-26

- JDK 17 and SDK 35. All 35 deterministic tests passed. Built both APKs. The installed debug APK matched the build by checksum.
- Fresh metadata checks passed for InnerTube search and YouTube search, pagination, albums and discovery. Spotify matching, delegation and refusal handling used fixtures. Live Spotify access and external music playback were not tested.
- API 32 emulator. The first run crashed in NewPipe's related lookup because the URL decoder overload requires API 33. Unsupported URL helper calls now fail the optional lookup, so recommendations may be absent on older devices. Both subsequent runs passed.
- The Android test exercised discovery and search through MusicModel, HTTPS playback through Media3, a six-second seek, background progress, automatic transition to the second item and pause. HTTP 403 produced one request. Persistent 502 produced two requests and stopped. In the extended run a manual retry encountered one 504 and recovered automatically on the same track. These checks simulated HTTP failures. Device radios stayed on.

## Previous InnerTube verification (2026-12-26)

- JDK 17 and SDK 35. `./gradlew :shared:jvmTest :app:assembleDebug` passed 29 deterministic tests and built the debug APK. New tests cover search parsing, continuation tokens, format ordering, URL helpers and failure classification.
- The connected phone's installed APK matched the debug APK by checksum. Android audio history showed playback starting and pausing. Aura's paused session had 51.6 seconds buffered and no reported error. This check used existing playback history. Fresh provider resolution and the opt-in live tests were not exercised during this review.

## Previous verification before InnerTube (2026-12-26)

- `./gradlew :shared:jvmTest :app:assembleDebug` passed 23 deterministic tests and built `app/build/outputs/apk/debug/app-debug.apk`.
- `./gradlew :shared:liveProviderTest` passed:
  - YouTube search "Kesariya Arijit Singh" and "Shape of You Ed Sheeran", page 2, album search/open (15 tracks), discovery, 11–12 related tracks, synced lyrics (39 lines).
  - Stream probe returned HTTP 206 `audio/webm`; the previously failing recording `xvT1jH8B9AM` (KALYANI) resolved and returned HTTP 206 with NewPipeExtractor 0.27.2.
  - Spotify discovery returned Hot Hits Hindi, Top 50 - India, Today's Top Hits, Top 50 - Global plus recommended tracks; Hot Hits Hindi open returned 25 tracks with paging; album, artist (top tracks + related artists) and playlist searches worked.
  - Spotify track "Kesariya (From \"Brahmastra\")" matched a YouTube recording and its stream probe returned HTTP 206 `audio/webm`.
- Device playback was verified on the connected phone earlier in this milestone (Bairan, queue/background playback, KALYANI queue/add, lyrics, related). The phone was not attached during the final NewPipeExtractor 0.27.2/Spotify build, so that APK's on-device playback and Spotify UI have not been re-checked on hardware.

## Physical Android check

Use Android 8 or newer. Enable developer options and USB debugging, connect by USB, unlock and accept the computer prompt. From the project directory with Android platform-tools on PATH, run

```sh
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.aura.player/.MainActivity
```

1. In Discover, confirm the top shelf mixes YouTube tracks and Spotify playlists (Hot Hits Hindi, Top 50 - India, Today's Top Hits, Top 50 - Global) with cover art. Open a Spotify playlist, confirm "Play all" matches tracks and starts YouTube playback with "Spotify · via YouTube" credit. Search filters Albums/Playlists/Artists and source chip Spotify.
2. Search a mainstream Hindi and English song, play, seek, add to queue and skip. Lock the screen and verify background playback and notification controls.
3. Turn networking off during a search and confirm YouTube and Spotify show separate notices rather than blocking each other. Try a restricted or unavailable track and verify no repeated automatic retry.
4. In Library, choose Add audio and import files you own; check local playback and persistence after reopening Aura.

For diagnostics while playing, run `adb shell dumpsys media_session` and look for `org.aura.player`.
