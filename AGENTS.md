# Orphic

- Build Android first. Keep domain, providers and storage in shared KMP, Compose in ui and Android audio and file access in app. Use JDK 17 and SDK 35.
- Keep discovery, metadata and playback permissions separate. Use authorized sources, show provenance, and never infer a playable stream from a title match.
- No secrets, telemetry, paid backend, destructive database resets or copied player code. The five original research notes are in docs/.
- Test each milestone with ./gradlew :shared:jvmTest :app:assembleDebug and exercise playback on Android when it changes. Update docs/STATUS.md, commit locally at each milestone and never push.
- Keep jvmTest deterministic. Run ./gradlew :shared:liveProviderTest separately for opt-in network checks.
- Keep the Orphic brand assets, palette and bundled type in the design system. Respect motion and power settings. Preserve org.aura.player, aura.db and existing media URIs across upgrades.
