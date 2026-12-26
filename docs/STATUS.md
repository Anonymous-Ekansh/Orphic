# Aura status

## Android foundation

- Shared KMP track, album, artist, playlist, provider and audio contracts. SQLDelight persists imported files. Koin wires Android dependencies.
- Compose Multiplatform library, queue, mini-player and full player. Android SAF grants, tag reading and embedded covers. One Media3 player in a media session service handles background audio, focus, headphone disconnects, seeking and system controls.
- Queue lifetime follows the service. Local files remain in place. Re-import a file if its permission is lost.

## Online catalogue

- Discover opens on [Audius](https://docs.audius.co/api/). Top searches Audius, device imports and [Musopen](https://archive.org/details/MusopenCollectionAsFlac) concurrently. Only Audius receives search text. Device and Musopen filters keep queries local.
- [Netlabels](https://archive.org/details/netlabels) runs only when selected. Internet Archive receives those queries. Search matches releases by title, creator or subject. Aura checks current collection membership, license, access and MP3 files before offering playback. Each request covers two releases, up to 60 tracks each.
- Audius requires available public streams with no gate or key restriction. Playback uses the official endpoint for that specific ID. No private URLs, cross-catalogue title matching, paid infrastructure, listener accounts or embedded credentials. ccMixter is excluded because its media host rejected requests.
- Independent artists, mixes and remixes are well represented. Mainstream releases and regional availability vary. Missing rights mean metadata only. The provider can also decline a stream after a search.

## Engineering decisions

- Traced [YumaPlayer 420ff4bd](https://github.com/MuwMx/YumaPlayer/tree/420ff4bd/app/src/main/kotlin/re/muwmix/yuma) from home and search state through metadata, queue and playback recovery. Its lyrics scheduler bounds competing requests. Aura applies independent time limits and publishes early results. Provider and recording IDs stay together across Media3 transitions.
- Audius and Netlabels each cache up to 16 pages for three minutes. Musopen uses a six-hour SQLDelight cache. No signed media URL cache or audio downloads. Media3 handles buffering, focus and audio output. Load errors get at most one automatic retry per failed load, with no automatic retry for permission denials or rate limits.
- No YumaPlayer code or assets imported. Lyrics and custom audio processing remain outside this milestone.

## Verification

- `./gradlew --offline :shared:jvmTest :app:assembleDebug --continue` passed all 19 deterministic tests and built 0.2.0. Android build tools confirmed the APK signature, launcher, minimum API 26 and target API 35.
- `./gradlew :shared:liveProviderTest` passed separately, with three live checks. Audius and Netlabels returned discovery results and two distinct search pages. Both sampled stream endpoints returned HTTP 200 and audio/mpeg headers. These checks do not decode artist streams.
- FFmpeg decoded the full public-domain Musopen test recording on macOS, 53.71 seconds of non-silent stereo PCM at 44.1 kHz. An earlier archive download timed out, so service availability remains a runtime dependency.
- Physical-device testing of this APK was skipped by request. Verify playback, seeking and background controls on hardware before release.

## Physical Android check

Use Android 8 or newer. Enable developer options and USB debugging, connect by USB, unlock and accept the computer prompt. From the project directory with Android platform-tools on PATH, run

```sh
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.aura.player/.MainActivity
```

1. In Discover, search for `ambient`. Filter by Audius and Netlabels, check credits and load another page. Switch to Musopen and search for `Bach`. Tap the Aria from Goldberg Variations. Verify sound, open the mini-player, seek and confirm the clock advances.
2. Add a different track with +. In Queue, select it, remove another entry, then press Home. Verify playback continues. Check pause, resume and skip from the notification or lock screen.
3. In Library, choose Add audio and select two audio files you own. Check tags and artwork, play and seek, then reopen Aura and check that the imports persist.
4. With networking off, play an imported file. Unavailable streams must show an error with retry. Reconnect and retry.

For diagnostics while playing, run `adb shell dumpsys media_session` and look for `org.aura.player`.
