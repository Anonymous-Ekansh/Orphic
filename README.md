# Aura

An Android-first music player built with Kotlin Multiplatform, Compose and Media3. No Aura account, ads or backend.

## Run locally

Install JDK 17, the Android SDK platform and build tools 35, and set ANDROID_HOME. Run `./gradlew :shared:jvmTest :app:assembleDebug` and install with `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

**Discover** opens on trending Audius tracks. **Top** searches Audius, imported music and Musopen. Tap a playable row to start the list or use **+** to queue a track. A provider label links to the recording. Restricted results are marked **Metadata only**.

Top and Audius send search text to Audius. **Device** and **Musopen** search locally. Selecting **Netlabels** explicitly searches independent releases on Internet Archive. No Aura backend, listener account or developer key is needed. See [coverage and limits](docs/STATUS.md#online-catalogue).

Use **Library → Add audio** to import files through the Android picker. Select a track to play the loaded list, tap the mini-player to seek, or use **Queue** to jump and remove tracks.

Regular tests use fixtures and local SQLite. Run `./gradlew :shared:liveProviderTest` separately to check production search, paging and media headers. It also saves one public-domain Musopen test recording under the ignored build directory.

See [implementation status](docs/STATUS.md). The following index covers the original design research and proposals.

## Documentation Index

| Document | Contents |
| :--- | :--- |
| **[01 — YumaPlayer Technical Analysis](docs/01-yumaplayer-analysis.md)** | Full codebase & commit history audit, 22-module catalog with exact LOC, playback/audio/DSP/USB-DAC/video/lyrics/DB subsystems, security & memory red flags, license traps, and live GitHub issue analysis. |
| **[02 — UI/UX Analysis & Aura Design Direction](docs/02-ui-ux-and-aura-design.md)** | Screenshot-backed critique of YumaPlayer & YDS 2.3 (`yuma-web` tokens, layout overlap bugs, proprietary font risk) plus Aura's original visual identity, typography, adaptive color engine, motion physics, and responsive desktop/mobile UX principles. |
| **[03 — Music Providers, Licensing & Operating Costs](docs/03-providers-and-licensing.md)** | Brutally honest authorized vs. restricted vs. unauthorized provider matrix, Spotify 2025–2026 lockdown & Spotube DMCA precedent, metadata/lyrics/scrobbling ecosystem, zero-cost architecture, and open-source code license compatibility table. |
| **[04 — Competitive Research & Tech Stack Evaluation](docs/04-competitors-and-tech-stack.md)** | Benchmark of 9 open-source music players, objective comparison of **Flutter vs. KMP/CMP vs. React Native vs. Native**, desktop audio tradeoffs, and final justified stack recommendation. |
| **[05 — Aura Architecture, Roadmap, Risks & Go/No-Go](docs/05-aura-architecture-and-roadmap.md)** | Modular KMP + native audio/Rust DSP architecture diagrams, data/security design, MVP scope & Phase 1–4 roadmap (Android → macOS → iOS → Windows), technical/legal risk register, and formal Go/No-Go assessment. |

---
