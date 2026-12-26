# 05 — Orphic Proposed Architecture, Roadmap, Risks & Go/No-Go

---

## 1. Proposed Modular Architecture (Clean KMP + Native Audio)

Learning directly from YumaPlayer's lesson (**76.6% of code trapped in `:app`**), Orphic enforces **real module boundaries from Commit 1** using Gradle multi-module convention plugins in `build-logic/` — and keeps **every domain/data/feature module free of platform UI imports**.

```mermaid
flowchart TB
    subgraph APPS["Platform Shells (Thin Entry Points)"]
        A1["app-android<br/>(MediaLibraryService, Auto, Widgets, SAF)"]
        A2["app-desktop<br/>(macOS .dmg / Windows .msi, Tray, Global Keys)"]
        A3["app-ios<br/>(SwiftUI Host, CarPlay, Lockscreen)"]
    end

    subgraph FEAT["Feature Modules (Compose Multiplatform UI + State)"]
        F1["feature:home"]
        F2["feature:library"]
        F3["feature:player<br/>(Card, Full, Lyrics, Queue, Signal Path)"]
        F4["feature:search"]
        F5["feature:settings"]
    end

    subgraph CORE_UI["Shared UI"]
        DS["core:designsystem<br/>(Luminous Acoustic Tokens, OFL Fonts, Motion)"]
    end

    subgraph DOMAIN["Pure Kotlin Multiplatform Core"]
        DM["core:model<br/>(Immutable Domain Models — ZERO DB/DTO Leaks)"]
        DC["core:domain<br/>(Use Cases, Repository Interfaces, AudioEngine Contract)"]
    end

    subgraph DATA["Data & Provider Modules"]
        DB["core:database<br/>(SQLDelight Schema, Verified Migrations, FTS5)"]
        NET["core:network<br/>(Ktor Client, Rate Limiter, Offline Cache)"]
        SEC["core:security<br/>(Expect/Actual Keystore / Keychain / DPAPI Vault)"]
        SYNC["core:scrobble<br/>(ListenBrainz, Last.fm BYO-key)"]
        LYR["core:lyrics<br/>(Local LRC/TTML + LRCLIB + Offline Romanizer)"]
        META["core:metadata<br/>(Tags, MusicBrainz, Cover Art Archive)"]
        P_LOC["provider:local"]
        P_SUB["provider:opensubsonic<br/>(Navidrome / Gonic / Airsonic)"]
        P_JLY["provider:jellyfin"]
        P_OPEN["provider:opencatalog<br/>(Internet Archive, Audius, Jamendo, Radio)"]
    end

    subgraph AUDIO["Audio & DSP Layer (Zero UI Dependency)"]
        AE_A["audio:android<br/>(Media3 + Oboe/AAudio Exclusive)"]
        AE_P["audio:apple<br/>(AVAudioEngine + CoreAudio)"]
        AE_W["audio:desktop<br/>(Rust cpal/symphonia/WASAPI or libmpv)"]
        DSP["native/aura-audio-core (Rust)<br/>(10-band PEQ, Limiter, LUFS, Waveform, BPM, Lofty)"]
    end

    APPS --> FEAT
    APPS --> AUDIO
    FEAT --> DS
    FEAT --> DC
    FEAT --> DM
    DATA --> DC
    DATA --> DM
    AUDIO --> DC
    AUDIO --> DM
    AE_A --> DSP
    AE_P --> DSP
    AE_W --> DSP
```

### Hard Architectural Guardrails (CI-Enforced)
1. **No Room/SQLDelight rows or API DTOs in UI:** Only immutable `core:model` types cross into `feature:*` ViewModels and Composables (prevents YumaPlayer `LEGACY_WARNING.md` §B6).
2. **Single `AudioEngine` / `PlaybackController` interface:** UI never holds a direct Android `Service` reference (`PlayerConnection` anti-pattern).
3. **One centralized progress stream:** Single `StateFlow<PlaybackSnapshot>` throttled cleanly (paused during user seeking) — never duplicated 250ms polling loops (`LEGACY_WARNING.md` §C7).
4. **Zero `delay(N)` race hacks:** Explicit `StartupGate` / readiness `Flow` barriers for DB, settings, and audio session restore.
5. **No `largeHeap="true"`:** Enforce explicit memory budgets (artwork cache cap, analysis ring buffer cap, bounded HTTP response sizes).
6. **Zero destructive migrations:** SQLDelight `.sq` schema verification (`verifyCommonMainDatabaseMigration`) runs in CI on real historical `.db` snapshots.
7. **Strict network & credential security:** OS Keychain/Keystore vault for all server tokens/passwords; HTTPS enforced by default with opt-in scoped LAN cleartext *only* for user-configured local Navidrome/Jellyfin IPs; zero `0.0.0.0` embedded servers in core.

---

## 2. Audio Engine & Signal Path Design

```
[Audio Source: Local / OpenSubsonic / Jellyfin / Internet Archive / Audius]
         │
         ▼ (Progressive Disk Cache + Prefetch Next Track)
[Decoder: FLAC / ALAC / WAV / Opus / MP3 / AAC]
         │
         ├──► [Offline Sidecar Worker: Waveform Peaks + ReplayGain/LUFS + BPM/Cue Points]
         │
         ▼
[Dual-Deck Mixer] ── Gapless (0ms) | Equal-Power Crossfade | Smart Bar-Aware Transition
         │
         ▼
[DSP Chain (aura-audio-core / Rust)] ── Preamp → ReplayGain → 10-Band Parametric EQ (AutoEq) → Peak Limiter
         │                                     (Bypassed automatically in Bit-Perfect mode!)
         ▼
[Output Sink]
  • Android: Media3 AudioTrack / AAudio Exclusive / USB DAC UAC1-UAC2 (Phase 2)
  • macOS/iOS: AVAudioEngine / CoreAudio (Integer Mode on macOS DACs in Phase 3)
  • Windows: WASAPI Shared / Exclusive (Phase 4)
```

- **Signal Path Inspector:** Every stage reports live metadata (`sampleRate`, `bitDepth`, `codec`, `gainAppliedDb`, `resampling`, `outputMode`) to `feature:player` so Orphic can display an honest, transparent audiophile signal chain badge.
- **Persistent Audio Session:** Keep consistent output session ID across dual-deck transitions so external Android EQs remain attached cleanly.
- **Mutual Exclusion Policy Matrix:** Explicit `PlaybackPolicy` table handles incompatibilities deterministically (e.g., *Bit-Perfect Exclusive* disables EQ, ReplayGain, crossfade, and silence-skip; *Crossfade* disables hardware offload).

---

## 3. MVP Scope & Phased Development Roadmap

### Phase 1 — Android MVP (Target: High Craft, Rock-Solid Daily Driver)
*Goal: Ship a stunning, fast, bug-free, legally spotless Android music player that earns trust immediately.*

- **Core Architecture:** Full KMP modular skeleton (`commonMain` ready for macOS/iOS/Windows from Day 1), SQLDelight DB + FTS5 search, Koin DI, Ktor, Coil 3, OS Keystore vault.
- **Sources (MVP):**
  1. **Local Device Library** (SAF folder selection + MediaStore scan, `FLAC`/`ALAC`/`MP3`/`AAC`/`Opus`/`OGG`/`WAV`, embedded tags/art/lyrics, folder view!).
  2. **OpenSubsonic / Navidrome** (full library sync, playlists, favorites, offline download cache, transcode options).
- **Playback Engine:** Media3 background `MediaLibraryService`, true **gapless playback**, configurable **equal-power crossfade** (dual-player), ReplayGain / EBU R128 loudness normalization, sleep timer, playback speed, audio focus & noisy handling, persistent queue restore, skip-silence (policy-gated).
- **Equalizer & Audio:** Built-in 10-band Parametric EQ + **AutoEq** profile import (MIT DB) + basic **Signal Path** indicator.
- **UI/UX (*Luminous Acoustic*):** Home (recent, continue listening, pinned), Library (Songs, Albums, Artists, Folders, Playlists, Downloads), Instant FTS5 Search, Adaptive Full Player (Card & Full-Bleed modes with fixed action placement), **Waveform Scrubber**, Queue drawer, WCAG-safe OkLCH album tinting, full **RTL support**, zero overlap invariants.
- **Lyrics:** Local `.lrc`/`.ttml`/embedded lyrics + **LRCLIB** (with aggressive local SQLite cache & custom `User-Agent`).
- **Privacy & Data:** Zero ads/analytics/telemetry, **ListenBrainz** scrobbling, manual JSON/M3U/XSPF playlist import & full backup/restore archive, local debug log export.
- **System Integrations:** Lockscreen/notification media controls, Bluetooth metadata, basic Glance home widget.
- **Distribution:** Signed APK via GitHub Releases, Obtainium, and **F-Droid** submission (zero proprietary blobs!).

### Phase 2 — Android Audiophile Depth + Open Catalogs
- **Jellyfin** provider + **Internet Archive** + **Audius** + **Radio Browser** + **Jamendo** (with caching & BYO-key option).
- **Rust `aura-audio-core` DSP crate** wired via JNI: unified waveform peak extraction, offline BPM/intro/outro analyzer for **Smart Bar-Aware Automix**, peak limiter, crossfeed.
- **USB DAC Bit-Perfect / AAudio Exclusive** output mode on Android (clean-room or GPL-3.0-compatible implementation).
- **3-Tier Lyrics:** Optional downloadable offline romanization packs (Japanese/Korean/Chinese/Hindi) + on-device ML Kit or user-configured LibreTranslate/LLM endpoint for translation.
- **Android Auto** browse tree & search + Last.fm scrobbling (user BYO-key) + AcoustID/MusicBrainz metadata enrichment.
- **Listening Insights** (100% on-device stats, yearly/monthly recap).

### Phase 3 — macOS Desktop (Native-Feeling Studio App)
- Reuse `commonMain` (data, SQLDelight, lyrics, providers, DSP, Compose UI).
- **Responsive Desktop Shell:** Collapsible left sidebar, dense sortable track tables, multi-column grids, right-hand Lyrics/Queue/Signal Path inspector, drag-and-drop playlists/folders.
- **OS Integrations:** CoreAudio / `AVAudioEngine` backend, macOS Now Playing / media keys, Menu Bar mini-player, keyboard shortcuts (`Cmd+K` command palette), Apple Silicon & Intel `.dmg` builds.
- **Local Sync:** Folder watcher for live local library updates; WebDAV/SMB network shares.

### Phase 4 — iOS & Windows
- **iOS:** Compose Multiplatform UI + `AVAudioEngine` / `MPNowPlayingInfoCenter` / Lockscreen / CarPlay / Background Modes / Files app & iCloud folder access (TestFlight / AltStore / App Store via optional \$99/yr Apple Dev account).
- **Windows:** CMP Desktop `.msi`/`.exe` (Winget distribution), **WASAPI shared/exclusive** via Rust `cpal`+`symphonia` (or LGPL `libmpv` bridge), SMTC media controls, global hotkeys, system tray mini-player.
- **Optional Future:** Synchronized LAN/self-hosted listening rooms (TLS-secured, opt-in), Podcast RSS/OPML, optional user-authored **open-standard provider plugins** (strictly scoped HTTP sandbox with SSRF guards and explicit user permission prompts).

---

## 4. Major Technical & Product Risks Register

| ID | Risk | Severity | Likelihood | Mitigation Strategy |
| :--- | :--- | :---: | :---: | :--- |
| **R1** | **Mainstream catalog expectation gap** (users comparing Orphic to free YT/Spotify wrappers like YumaPlayer) | **HIGH** | High | Position clearly as a **beautiful, ad-free, audiophile player for YOUR music & open catalogs** (Local + Navidrome + Jellyfin + Archive + Audius + Radio). Offer seamless **CSV/M3U playlist import** from Spotify/Apple exports. Do *not* chase piracy cat-and-mouse. |
| **R2** | **Desktop audio complexity in KMP** (no turnkey `media_kit` equivalent on JVM) | **HIGH** | Medium | Isolate behind `AudioEngine` interface. Use **Rust `aura-audio-core` (`cpal` + `symphonia`)** for unified audio + DSP, with **`libmpv` (LGPL dynamic link)** as pragmatic fallback if Windows/macOS scheduling slips. |
| **R3** | **iOS distribution & background audio restrictions** | Medium | High | Strict Apple background audio entitlements; avoid arbitrary JS execution / unverified addon loaders (App Store rejection!). Budget \$99/yr Apple Developer Program only when entering Phase 3/4, or ship unsigned/AltStore builds initially. |
| **R4** | **DMCA / copyright / trademark exposure** | **HIGH** | Low *(with our plan)* | **Zero** unauthorized Spotify/Apple/YouTube/Qobuz/Monochrome scrapers; **zero** proprietary fonts or trademarks; display CC license attribution for Jamendo/Internet Archive; strict clean-license CI check (`aboutLibraries` / license scan). |
| **R5** | **Library data loss on DB upgrades** | Medium | Low *(with SQLDelight)* | **Never** call `fallbackToDestructiveMigration()`. Require automated CI migration tests across every schema version + easy scheduled local backup exports. |
| **R6** | **Compose performance / memory bloat on low-end Android** | Medium | Medium | Enforce ADR-010-style draw-phase animation reads, downsampled artwork/palette caching (128px), zero `largeHeap`, strict LeakCanary + Macrobenchmark baseline profiles in CI. |
| **R7** | **Public API rate limits (LRCLIB, MusicBrainz, Jamendo 35K/mo)** | Medium | Medium | Client-side persistent SQLite caching (never re-fetch cached lyrics/MBIDs), token-bucket rate limiter (`1 req/s` for MB/LB), descriptive `User-Agent`, optional BYO API keys. |
| **R8** | **Scope creep / solo-maintainer burnout** | **HIGH** | High | Lock Phase 1 MVP strictly to **Local + OpenSubsonic + Gapless/Crossfade/EQ + LRCLIB + *Luminous Acoustic* UI**. Freeze non-MVP features (video mode, JS addons, Together rooms, Shazam clone) until Phase 1 ships stable. |
| **R9** | **Code license contamination** | Medium | Medium | Choose **GPL-3.0-or-later** (or pure clean-room **Apache-2.0**) before commit 1. Require license headers & PR provenance checklist; never import AGPL files (`audio_analysis.cpp`) or proprietary fonts. |

---

## 5. Formal Go / No-Go Assessment

### Verdict: **CONDITIONAL GO**

| Gate | Status | Condition / Rationale |
| :--- | :---: | :--- |
| **Technical Feasibility** | **GO** | KMP + CMP + Media3 + AVAudioEngine + Rust DSP is mature, proven by Metrolist/SimpMusic/enterprise apps, and avoids Electron bloat. |
| **Legal & Licensing Safety** | **GO (with pivot)** | **NO-GO** if replicating YumaPlayer's Spotify/YouTube/Monochrome/QBDLX/Apple token scrapers or proprietary fonts. **GO** on Local + OpenSubsonic + Jellyfin + Open Catalogs + OFL fonts + clean GPL-3.0-or-later (or Apache-2.0) licensing. |
| **Cost Sustainability** | **GO** | **~\$0/month** ongoing infrastructure cost. Optional store fees only (\$25 one-time Play, \$99/yr Apple later). |
| **Market Differentiation** | **GO** | Clear underserved gap: audiophile-grade, visually extraordinary, privacy-first, cross-platform player without piracy risk or Electron RAM usage. |
| **Execution Readiness** | **GO (after 3 pre-flight choices)** | Lock down **3 decisions before coding**: (1) License (`GPL-3.0-or-later` vs `Apache-2.0`), (2) Confirm **Local + OpenSubsonic/Jellyfin + Open Catalogs** MVP positioning (explicitly accepting no built-in YouTube/Spotify playback), (3) Confirm **SQLDelight** vs **Room KMP**. |

---

## 6. Recommended Immediate Next Steps (Pre-Code)

1. **Ratify license** (`GPL-3.0-or-later` recommended unless commercial closed forks are desired → `Apache-2.0` clean-room).
2. **Validate Phase 1 design system** in Figma/prototypes: test *Luminous Acoustic* palette/contrast algorithm across 20 diverse album covers (bright white, neon, dark monochrome, anime, pastel) + RTL layout.
3. **Create a thin KMP Proof-of-Concept (1 week spike)** verifying:
   - `commonMain` SQLDelight + Ktor + Koin + Coil 3 compiling cleanly on Android + macOS.
   - Android `Media3` dual-deck equal-power crossfade + 10-band Parametric EQ + live `Waveform` peak extraction on a real test device.
   - Validate F-Droid build compatibility (zero proprietary GMS deps in core).
4. **Only after spike passes**, begin full Phase 1 Android MVP implementation.

---

## Appendix — Primary Reference Repositories & Sources Verified

- **YumaPlayer:** `https://github.com/MuwMx/YumaPlayer` (`HEAD` `420ff4bd`, v1.3.0, Dec 2026)
  - Inspected directly: `settings.gradle.kts`, `gradle/libs.versions.toml`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `README.md`, `PRIVACY.md`, `docs/architecture/{ARCHITECTURE,MODULES,DECISIONS,LEGACY_WARNING,EDGE_CASES}.md`, `docs/design/{YDS,COMPONENT_GUIDE}.md`, `app/src/main/cpp/{CMakeLists.txt,pass/store_guard.cpp,pass/exclusive_pass.cpp,pass/usb_pass.cpp,analyzer/audio_analysis.cpp}`, `core/audio-dsp/.../TransitionPlanner.kt`, `flaccore/.../{MonochromeServers,MonochromeSource,QbdlxSigner}.kt`, `spotifycore/.../SpotifyHashDiscovery.kt`, `canvas/.../AppleMusicWebToken.kt`, `addons/.../{QuickJsAddonRuntime,QuickJsHttpTransport}.kt`, `app/.../{SpotifySessionVault,TogetherServer,LyricsHelper,Romanizer,LyricsTranslator}.kt`, `designsystem/.../{YumaTheme,Type}.kt`, `assets/screenshots/*.png`.
- **Yuma Web Showcase:** `https://github.com/MuwMx/yuma-web` (`src/styles/tokens.css`, `src/locales/en.json`).
- **Open-Source Benchmarks:** `MetrolistGroup/Metrolist`, `maxrave-dev/SimpMusic`, `rukamori/ArchiveTune`, `KRTirtho/spotube`, `OxygenCobalt/Auxio`, `finamp-app/finamp`, `jeffvli/feishin`, `navidrome/navidrome`.
- **Standards & APIs:** OpenSubsonic Spec, MusicBrainz / ListenBrainz API docs, LRCLIB API docs, Jamendo Developer Portal, Audius Open Protocol, Internet Archive API, TIDAL OpenAPI v2, Spotify Web API developer changes (2024–2026).
