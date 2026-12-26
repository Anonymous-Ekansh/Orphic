# orphic.

**Fall under the sound.**

Orphic is a free Android music player built with Kotlin Multiplatform, Compose and Media3. No player account, ads or paid backend.

- **Home** features artwork, recent listens and playlist picks. **Search** filters songs, albums, playlists and artists by provider. Device searches stay local.
- **Library** keeps favourites, personal playlists and audio imported through Android’s file picker. Use a track’s menu to save it or add it to the queue.
- **Now playing** opens from the mini-player. Seek, shuffle, repeat, read synced lyrics and explore related tracks. **Queue** lets you jump to or remove songs.
- **Settings** opens from the Home gear. Switch between Dark, Light and System themes, choose Card or Full-bleed player style, toggle ambient glow & inline lyrics, set playback speed, skip silence, sleep timer, pause listening history or clear recent listens.

Spotify provides discovery metadata. Matched tracks require an independent YouTube playback check. See the track menu for provenance. Use music you have permission to play.

## Build

Use JDK 17 and Android SDK 35. Set ANDROID_HOME and run:

```sh
./gradlew :shared:jvmTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

For optional metadata checks run `./gradlew :shared:liveProviderTest` separately. See [status and Android testing](docs/STATUS.md). The five numbered documents in [docs](docs/) are historical research and proposals.

[Pixelify Sans](core/designsystem/licenses/pixelifysans.txt) and [Outfit](core/designsystem/licenses/outfit.txt) are bundled under the SIL Open Font License.
