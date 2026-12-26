# Aura status

## Android foundation

- Shared KMP track, album, artist, playlist, provider and audio contracts. SQLDelight persists imported files. Koin wires Android dependencies.
- Compose Multiplatform library, queue, mini-player and full player. Android SAF grants, tag reading and embedded covers. One Media3 player in a media session service handles background audio, focus, headphone disconnects, seeking and system controls.
- Queue lifetime follows the service. Local files remain in place. Re-import a file if its permission is lost.

## Online catalogue

- Discover opens on [Audius](https://docs.audius.co/api/). Top searches Audius, [MusicBrainz](https://musicbrainz.org/doc/Web_Service), device imports and [Musopen](https://archive.org/details/MusopenCollectionAsFlac) concurrently. MusicBrainz searches recording titles and artists. It provides broad metadata, not audio rights.
- Selecting a MusicBrainz recording fetches its URL relationships on demand. An active `free streaming` relationship to an exact YouTube watch URL enables the user to start YouTube's official in-app player. Aura honours YouTube's visible controls and playback terms. If there is no suitable link, Android offers its system music search intent so an installed authorized music app can resolve it.
- The public, configurable support contact in `gradle.properties` goes in the MusicBrainz User-Agent. Queries are tokenized, capped, paced and cached. No API key or service of Aura is needed.
- [Netlabels](https://archive.org/details/netlabels) runs only when selected. Internet Archive receives those queries. Search matches releases by title, creator or subject. Aura checks current collection membership, license, access and MP3 files before offering playback. Each request covers two releases, up to 60 tracks each.
- Audius requires available public streams with no gate or key restriction. Playback uses the official endpoint for that specific ID. No private URLs, cross-catalogue title matching, paid infrastructure, listener accounts or embedded credentials. ccMixter is excluded because its media host rejected requests.
- Mainstream coverage is currently metadata plus links explicitly published for a recording. Hindi and English song coverage depends on those links; Aura does not claim a result is playable until the user resolves one. YouTube embeds may show ads and are not Media3 queue items, background audio, or system media sessions. Mainstream streaming subscriptions remain outside Aura.

## Engineering decisions

- Traced [YumaPlayer 420ff4bd](https://github.com/MuwMx/YumaPlayer/tree/420ff4bd/app/src/main/kotlin/re/muwmix/yuma) from home and search state through metadata, queue and playback recovery. Aura keeps provider identity on results, resolves only when selected, and leaves authorized streams in Media3. Official YouTube embeds remain separate because embedding does not grant a stream URL or background playback permission.
- Audius and Netlabels each cache up to 16 pages for three minutes. Musopen uses a six-hour SQLDelight cache. No signed media URL cache or audio downloads. Media3 handles buffering, focus and audio output. Load errors get at most one automatic retry per failed load, with no automatic retry for permission denials or rate limits.
- No YumaPlayer code or assets imported. Lyrics and custom audio processing remain outside this milestone.
- YumaPlayer's unofficial extraction route is not part of Aura's authorized playback path. This implementation has no general, no-login licensed source for all mainstream releases. Exact free-streaming links can play in YouTube's in-app player; missing links remain a catalogue gap.

## Verification

- `./gradlew --offline :shared:jvmTest :app:assembleDebug --continue` passed all 23 deterministic tests and built 0.3.0.
- `./gradlew :shared:liveProviderTest` is separate from deterministic tests. Audius and Netlabels returned discovery results and two search pages; sampled stream endpoints returned HTTP 200 and audio/mpeg headers. MusicBrainz returned the exact English recording but throttled its detail lookup; the Musopen check also failed during its external request. These checks do not establish real in-app playback.
- FFmpeg decoded the full public-domain Musopen test recording on macOS, 53.71 seconds of non-silent stereo PCM at 44.1 kHz. An earlier archive download timed out, so service availability remains a runtime dependency.
- The current APK has not been tested on-device. The user requested a popular-song playback check, but automatic approval rejected installing and launching on the connected phone because an earlier explicit instruction said to skip device testing. Confirm before installing this APK and playing audio.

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
