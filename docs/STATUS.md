# Aura status

## Android foundation

- Shared KMP track, album, artist, playlist, provider and audio contracts. SQLDelight persists imported files. Koin wires Android dependencies.
- Compose Multiplatform library, queue, mini-player and full player. Android SAF grants, tag reading and embedded covers. One Media3 player in a media session service handles background audio, focus, headphone disconnects, seeking and system controls.
- Queue lifetime follows the service. Local files remain in place. Re-import a file if its permission is lost.

## Online catalogue

- Discover uses the [Musopen public-domain collection](https://archive.org/details/MusopenCollectionAsFlac) on Internet Archive. The catalogue is classical music. It does not cover mainstream releases. The app needs no credentials or Aura server.
- Ktor fetches a bounded manifest. SQLDelight caches it for six hours. Search terms stay on the device. Providers advertise search, discovery and playback separately. Pagination is local to each source.
- Match MP3 or Ogg derivatives by original file ID only. Private, missing or stale streams are excluded from new queues. The app keeps imported matches available when the network fails. Abstract sleeves stand in for missing artwork.
- The player streams directly from the source. No offline audio downloads, persistent queue after service termination or cloud sync.

## Verification

- `AURA_LIVE=1 ./gradlew :shared:jvmTest :app:assembleDebug --continue` succeeded with JDK 17 and SDK 35. All 11 tests passed. Android build tools verified the APK signature, minimum API 26, target API 35 and launcher activity.
- Live search for `Bach Variation 4` resolved a Musopen MP3. FFmpeg decoded the complete recording on macOS to 53.71 seconds of non-silent stereo PCM at 44.1 kHz.
- Android playback remains unverified. The installed API 32 emulator failed to initialize graphics and ADB listed no device. Confirm the UI, Media3 playback, SAF grants and system controls on hardware.

## Physical Android check

Use Android 8 or newer. Enable developer options and USB debugging, connect by USB, unlock and accept the computer prompt. From the project directory with Android platform-tools on PATH, run

```sh
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n org.aura.player/.MainActivity
```

1. In Discover, search for `Bach`. Tap the Aria from Goldberg Variations. Verify sound, open the mini-player, seek and confirm the clock advances.
2. Add a different track with +. In Queue, select it, remove another entry, then press Home. Verify playback continues. Check pause, resume and skip from the notification or lock screen.
3. In Library, choose Add audio and select two audio files you own. Check tags and artwork, play and seek, then reopen Aura and check that the imports persist.
4. With networking off, play an imported file. Unavailable streams must show an error with retry. Reconnect and retry.

For diagnostics while playing, run `adb shell dumpsys media_session` and look for `org.aura.player`.
