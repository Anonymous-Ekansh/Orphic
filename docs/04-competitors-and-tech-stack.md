# 04 — Competitive Research & Cross-Platform Tech Stack Evaluation

---

## 1. Open-Source Music Player Competitive Benchmark

| Project | Stars | License | Framework / Stack | Target Platforms | Primary Sources | Key Strengths | Weaknesses / Lessons for Orphic |
| :--- | ---: | :--- | :--- | :--- | :--- | :--- | :--- |
| **[YumaPlayer](https://github.com/MuwMx/YumaPlayer)** | ~1.7K | GPL-3.0 *(+AGPL file)* | Kotlin + Jetpack Compose + Media3 + C++ | Android (+ TV flavor) | YT Music, Spotify (unofficial), Monochrome/QBDLX, Local | Dual-deck automix, USB DAC UAC1/2, 3-tier lyrics, visual polish | 76.6% monolith in `:app`, high bus factor, proprietary fonts, breaking piracy backends, heavy RAM (`largeHeap`) |
| **[Metrolist](https://github.com/MetrolistGroup/Metrolist)** | ~17K | GPL-3.0 | **Kotlin Multiplatform (KMP)** + Compose | Android, iOS, Win, macOS, Linux | YouTube Music (+ Local) | Large community, Rust sync server (`metroserver`), Cast/DLNA/SONOS, ListenBrainz/Last.fm, Discord RPC | Primarily YT-centric; relies on unofficial `innertubex` / `quackjs` deciphering |
| **[SimpMusic](https://github.com/maxrave-dev/SimpMusic)** | ~15K | GPL-3.0 | **Compose Multiplatform (CMP)** | Android (+ Auto), iOS, Win, macOS, Linux | YouTube Music (+ Piped), Spotify metadata | 4 player UI styles, word-by-word lyrics, 10-band EQ + AutoEq, monthly recaps | Unofficial YT/Spotify dependencies; UI tries to mimic multiple apps (Apple/SoundCloud) instead of original brand |
| **[ArchiveTune](https://github.com/rukamori/ArchiveTune)** | ~8.5K | GPL-3.0 | Kotlin + Jetpack Compose | Android | YouTube Music + Local + `.arch` JS plugins | EBU R128 loudness normalization, crossfade, response-curve EQ, multi-account, SponsorBlock | Android-only (multiplatform port still experimental); JS extension ecosystem carries security/legal exposure |
| **[Spotube](https://github.com/KRTirtho/spotube)** | ~49K+ | AGPL-3.0 *(main repo)* | **Flutter** (Dart) | Android, iOS, Win, macOS, Linux | Plugin-based + MusicBrainz/ListenBrainz *(post-2025 DMCA)* | Huge reach, lightweight vs Electron, proved plugin pivot works after Spotify C&D | Forced to strip native Spotify API in 2025; complex cross-source matching UX; AGPL copyleft |
| **[Namida](https://github.com/namidaco/namida)** | — | Custom/Check* | **Flutter** + native bridges | Android, Desktop | Local + Subsonic/Navidrome, Jellyfin, WebDAV, SMB, YouTube | Audiophile depth (parametric EQ + AutoEq, USB DAC, beat-match crossfade, rich stats) | Heavy feature bloat; YouTube module adds ToS risk; Flutter audio DSP requires extensive native bridges |
| **[OuterTune](https://github.com/OuterTune/OuterTune)** | — | GPL-3.0 | Kotlin + Jetpack Compose + Media3 | Android | YouTube Music + Local | Clean InnerTune fork, solid local + streaming coexistence, pitch/speed | Android-only; tied to InnerTube maintenance treadmill |
| **[Auxio](https://github.com/OxygenCobalt/Auxio)** | ~4.6K | GPL-3.0 | Kotlin + Media3/ExoPlayer | Android | **Local files only** | Gold-standard Android local playback architecture, rock-solid metadata parser, zero bloat, ReplayGain | Deliberately austere UI, no lyrics sync, no cross-platform, no self-hosted servers |
| **[Finamp](https://github.com/finamp-app/finamp)** | ~1K+ | GPL-3.0 | **Flutter** (Dart) | Android, iOS, Desktop | **Jellyfin only** | Clean modern mobile UX, great offline download manager, active redesign | Locked strictly to Jellyfin servers |
| **[Feishin](https://github.com/jeffvli/feishin)** | ~10.7K | GPL-3.0 | TypeScript + React + Electron + MPV | Win, macOS, Linux (+ Web) | Navidrome, Subsonic, OpenSubsonic, Jellyfin | Best-in-class desktop power-user UX, MPV gapless/replaygain, sleek theming | Heavy Electron RAM/size footprint; no mobile app |

*\*Always verify Namida's exact license file before any reuse consideration.*

### Key Strategic Opportunities for Differentiation
Nobody currently nails the **intersection** of:
1. **Legally spotless, zero-cost, open-standard ecosystem** (Local + OpenSubsonic/Navidrome + Jellyfin + Internet Archive + Audius + Jamendo + Radio/Podcasts) — avoiding the YT/Spotify takedown treadmill.
2. **True cross-platform parity** (Android → macOS → iOS → Windows) without Electron bloat (Feishin) or Android-only lock-in (Auxio, ArchiveTune, YumaPlayer).
3. **Audiophile signal-path transparency & DSP** (bit-perfect USB DAC on Android/macOS/Windows, real-time 10-band Parametric EQ + AutoEq profiles, EBU R128 / ReplayGain 2.0, bar-aware Smart Transitions, live waveform scrubber).
4. **World-class editorial design** (original *Luminous Acoustic* identity, zero overlap bugs, full RTL, 3-tier synced lyrics with downloadable offline romanization packs).

### Proven Patterns & Open-Source Libraries Worth Adopting (License-Checked)
| Pattern / Library | License | Purpose in Orphic |
| :--- | :--- | :--- |
| **Auxio's strict local metadata & ReplayGain parsing discipline** | Conceptual / GPL-3.0 | Reliable handling of multi-artist tags, album-artist grouping, ReplayGain track/album tags |
| **Feishin / OpenSubsonic client protocol specs** | Open Spec | Full OpenSubsonic extensions (structured lyrics, transcode profiles, album art sizes, `scrobble`) |
| **`metabrainz` MusicBrainz + ListenBrainz + Cover Art Archive** | CC0 / ODbL | Open canonical metadata & privacy-respecting stats/scrobbling |
| **TagLib** (C++) or **jaudiotagger** / **lofty** (Rust) | LGPL/MPL-2.0 (`TagLib`), MIT/Apache-2.0 (`lofty`) | Accurate cross-platform audio tag & embedded art/lyrics reading (`lofty` in Rust is MIT/Apache-2.0!) |
| **Rust audio ecosystem (`symphonia`, `cpal`, `rubato`, `rustfft`, `biquad`)** | MPL-2.0 / MIT / Apache-2.0 | Shared cross-platform DSP, offline BPM/waveform/LUFS analysis, EQ filters, sample-rate conversion |
| **Google Oboe** (Android C++) | Apache-2.0 | Low-latency / exclusive AAudio + OpenSL ES output wrapper |
| **libmpv** (Desktop optional fallback) | GPL-2.0+/LGPL-2.1+ | Rock-solid format fallback for obscure codecs on Windows/macOS (check dynamic linking for LGPL) |
| **AutoEq database** (`jaakkopasanen/AutoEq`) | MIT | Curated parametric EQ profiles for thousands of headphone models |

---

## 2. Objective Framework Comparison: Android → macOS → iOS → Windows

The core engineering question: **Is Flutter the best framework for Orphic?**

Let's evaluate all four realistic candidates objectively against **Orphic's actual roadmap** (Android first → macOS → iOS → Windows) and **non-negotiable audio quality requirements** (gapless, equal-power crossfade, Smart Automix, real-time Parametric EQ, ReplayGain, USB DAC bit-perfect output, background OS media sessions, low RAM).

| Criterion | **Kotlin Multiplatform (KMP) + Compose Multiplatform (CMP)** | **Flutter (Dart)** | **React Native (RN + New Arch)** | **Fully Native (Kotlin + Swift + C#/C++)** |
| :--- | :--- | :--- | :--- | :--- |
| **Android-first UX & System Integration** | **Best (10/10).** Native Jetpack Compose, direct `Media3`/`MediaSessionService`, Android Auto, Glance widgets, `AAudio`/`Oboe` with zero bridge overhead. | Good (7.5/10). Great UI, but Android Auto, widgets, and deep `Media3` customization require heavy Kotlin platform channels. | Fair (6/10). Extra bridge/JSI friction; RNTP v5 shifted to a **commercial license** for business use (legacy v4 Apache-2.0 is stale). | **Best (10/10)** on Android, same as KMP. |
| **macOS & Windows Desktop Maturity** | **Strong (8/10).** CMP Desktop (JVM/Skia) is mature for `.dmg`/`.msi` packaging, windows, shortcuts, tray. **Tradeoff:** desktop audio has no built-in `media_kit` equivalent; requires binding native audio (`libmpv` or Rust `cpal`+`symphonia` via JNI/FFM). | **Very Strong (9/10).** `media_kit` (`libmpv`) gives fast, mature gapless playback & broad codec support on macOS/Windows out of the box. | **Weak (4/10).** `react-native-macos` / `react-native-windows` lag far behind mobile & New Architecture; RNTP desktop support is community-only/fragile. | **Best (10/10)** per OS, **worst cost (4× effort)**. |
| **iOS Support & Native Feel** | **Strong (8.5/10).** CMP iOS is production-ready; seamless interop with SwiftUI/`AVAudioEngine`/`MPNowPlayingInfoCenter`/CarPlay. | **Strong (8.5/10).** Impeller renders smoothly; `just_audio` + `audio_service` work well, though non-native scroll/selection nuances exist. | Good (7/10) on mobile, poor desktop parity. | **Best (10/10)**, huge duplication. |
| **Gapless Playback & Dual-Deck Crossfade** | **Excellent (9.5/10).** Direct native control of `Media3` (Android), `AVAudioEngine` (Apple), and Rust/libmpv (Windows) without Dart-to-native timing jitter. | Good (7/10). Gapless works via `just_audio`/`media_kit`; **dual-deck beat-matched crossfade** requires writing custom native code per OS anyway! | Poor–Fair (5/10). RNTP has gapless preloading, **no built-in overlapping crossfade**; requires custom native audio graph. | **Excellent (10/10)**, 3–4× DSP code duplication unless shared in C++/Rust. |
| **Real-Time Parametric EQ, DSP & USB DAC** | **Best (9.5/10).** Frictionless Kotlin/Native & JNI/C-interop with a **single shared Rust/C++ DSP core** (biquads, EBU R128, FFT, AutoEq, waveform gen) running inside real-time audio callbacks! | Fair (5.5/10). Built-in packages wrap basic OS EQ only; true cross-platform 10-band parametric EQ + USB DAC needs heavy custom C++/FFI per platform anyway. | Weak (4/10). RNTP has **no built-in EQ**; custom TurboModules required per OS. | **Best (10/10)** if sharing Rust/C++ DSP core. |
| **Memory, CPU & Binary Size** | Android APK lean (~15–30 MB); JVM desktop moderate (~80–120 MB bundled JRE + Skia, much lighter than Electron's 200–400 MB RAM). | Lean mobile (~15–25 MB); lightweight desktop (~30–50 MB). | Higher JS runtime overhead; heavier debugging. | Smallest binaries & lowest RAM per OS. |
| **Code Sharing (% Target)** | **75–85%** (domain, data, SQLite, networking, sync, DSP math, **plus** Compose UI across all 4 OSes!). | **80–85%** UI/logic; **drops sharply** once adding deep audio/Auto/DAC/widgets. | ~60% mobile; breaks down on desktop. | ~20–30% (Rust core only). |
| **Open-Source Music Ecosystem Signal** | **Strong & growing:** Metrolist (17K★), SimpMusic (15K★), Auxio, ArchiveTune all prove Kotlin/Compose excels for audio! | **Strong:** Spotube (49K★), Finamp, Namida prove Flutter excels for rapid multi-platform UI. | Weak in audiophile/FOSS music space. | High maintenance barrier for FOSS contributors. |
| **Contributor Pool (FOSS)** | Huge Android/Kotlin talent pool; Compose skills transfer cleanly to CMP. | Very large cross-platform/indie pool (easy UI PRs). | Largest web/JS pool, weaker native audio/DSP expertise. | Hardest to recruit Android + Swift + Win32 maintainers simultaneously. |
| **License Risk** | Apache-2.0 (Kotlin/CMP/Ktor/SQLDelight/Koin/Coil 3). Zero lock-in. | BSD-3 (Flutter). Note package licenses individually. | MIT core, **but RNTP v5 commercial license warning!** | Permissive OS SDKs. |

---

## 3. Final Tech Stack Recommendation (With Honest Tradeoff Analysis)

### Recommendation: **Kotlin Multiplatform (KMP) + Compose Multiplatform (CMP) + Shared Rust Audio DSP Core**

> **Is Flutter *wrong*?** No — **Flutter would actually be slightly faster** if Orphic's primary goal were shipping a *basic* streaming UI across Windows/macOS/iOS/Android simultaneously using `media_kit` (`libmpv`) with minimal custom DSP.
>
> **Why KMP + CMP beats Flutter specifically for Orphic:**
> 1. **Android is Phase 1** — you get first-class, zero-compromise Jetpack Compose, `Media3`, `MediaSessionService`, Android Auto, Glance widgets, and `Oboe`/`AAudio` from Day 1, while designing `commonMain` cleanly for macOS/iOS/Windows.
> 2. **Audio & DSP are Orphic's moat** — Flutter's advantage evaporates the moment you build dual-deck beat-matched crossfade, real-time 10-band parametric EQ, AutoEq, signal-path transparency, and USB DAC pass-through. Both frameworks require native audio code; KMP + Rust C-interop eliminates the Dart platform-channel bottleneck and unifies DSP math cleanly across every platform.
> 3. **Ecosystem gravity** — the strongest open-source mobile audio communities (`Metrolist`, `SimpMusic`, `Auxio`, `ArchiveTune`) are overwhelmingly Kotlin + Compose. Contributors who care about mobile audio already speak Kotlin.
> 4. **Clean desktop packaging** — CMP Desktop ships native `.dmg`/`.app` (macOS) and `.msi`/`.exe` (Windows) with Skia rendering and zero Electron overhead.

### Recommended Technology Matrix

| Layer | Choice | License | Rationale |
| :--- | :--- | :--- | :--- |
| **UI Framework** | **Compose Multiplatform (CMP)** + custom *Luminous Acoustic* Design System | Apache-2.0 | Shared UI across Android/macOS/iOS/Windows with adaptive phone/tablet/desktop layouts; full draw-phase animation control |
| **Language / Concurrency** | **Kotlin 2.x** (stable LTS, **avoid alpha/beta UI deps**) + Coroutines + `StateFlow` | Apache-2.0 | Strict UDF, predictable stability (unlike YumaPlayer's `compose 1.12-beta02` / `material3 1.5-alpha23`) |
| **Dependency Injection** | **Koin** (KMP) | Apache-2.0 | Zero reflection/code-gen friction on iOS/Desktop (replaces Android-only Hilt) |
| **Local Database** | **SQLDelight 2.x** *(preferred)* or Room KMP | Apache-2.0 | Schema-first compile-time-verified `.sq` migrations across Android/iOS/JVM — eliminates YumaPlayer's destructive migration risk |
| **Preferences / Secrets** | Multiplatform Settings / DataStore KMP + **OS Keychain/Keystore** (`AndroidKeyStore`, Apple Keychain, Windows DPAPI/Credential Manager) | Apache-2.0 | True encryption at rest for OpenSubsonic/Jellyfin/ListenBrainz tokens on every OS |
| **Networking** | **Ktor Client 3.x** (`OkHttp` Android, `Darwin` Apple, `CIO`/`Java` Desktop) + `kotlinx.serialization` | Apache-2.0 | 100% KMP; **no embedded `0.0.0.0` server** in MVP |
| **Image Loading** | **Coil 3.x** (KMP) | Apache-2.0 | Shared memory/disk cache + OkLCH/HCT palette extraction off main thread |
| **Audio Engine (Android)** | **AndroidX Media3** (ExoPlayer + `MediaLibraryService`) + custom `AudioProcessor` + **Oboe** (`AAudio`) optional exclusive/USB path | Apache-2.0 | Battle-tested background playback, Android Auto, Bluetooth, lockscreen, gapless |
| **Audio Engine (macOS / iOS)** | **AVAudioEngine** / **AVPlayer** + `MPNowPlayingInfoCenter` / `MPRemoteCommandCenter` | Apple OS | Native CoreAudio graph, AirPlay, hardware media keys, Control Center, CarPlay (iOS) |
| **Audio Engine (Windows)** | **Rust (`cpal` + `symphonia`) via WASAPI** *(or `libmpv` dynamic LGPL fallback)* | MIT/Apache-2.0 / LGPL-2.1 | Native exclusive/shared WASAPI output, zero Electron bloat, SMTC media controls |
| **Shared DSP & Analysis (Phase 2)** | **Rust crate (`aura-audio-core`)**: 10-band biquad Parametric EQ, Peak Limiter, EBU R128/ReplayGain, FFT waveform generator, BPM/outro analyzer, tag reading (`lofty`) | MIT / Apache-2.0 | Single source of truth for identical sound & analysis across all 4 platforms; zero GC pauses in audio thread! |
| **Typography & Icons** | **Plus Jakarta Sans**, **Inter**, **IBM Plex Mono**, **Noto Sans** fallback + **Lucide** icons | SIL OFL 1.1 / ISC | 100% legally redistributable open-source assets |
| **Testing** | `kotlin.test`, Turbine, MockK/Fakes, SQLDelight in-memory migration tests, Rust `cargo test`, Compose screenshot/Paparazzi tests | Apache-2.0 | Real regression safety net (unlike YumaPlayer's thin test suite) |
| **Build & CI/CD** | Gradle Version Catalog + GitHub Actions (Android, macOS, Windows matrix) + Weblate i18n | — | Free FOSS automation & reproducible builds |

### Known Tradeoff / Contingency Plan
If building the custom **Windows/macOS Rust (`cpal` + `symphonia`)** audio backend slows Phase 2 desktop delivery, **keep the `AudioEngine` interface clean** so Orphic Desktop can temporarily ship on **`libmpv` (LGPL dynamic link)** while swapping in the Rust DSP/WASAPI engine incrementally without touching a single line of UI, database, or repository code.
