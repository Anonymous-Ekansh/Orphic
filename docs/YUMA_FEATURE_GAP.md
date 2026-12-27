# YumaPlayer vs. Orphic — Complete Options & Feature Gap Study

> **Reference inspected:** `MuwMx/YumaPlayer` (`HEAD` `420ff4bd`, v1.3.0, Dec 2026) — `PreferenceKeys.kt`, `docs/design/YDS.md`, `app/src/main/kotlin/re/muwmix/yuma/ui/screens/settings/**`, `playback/**`, `core/audio-dsp/**`, `lyrics/**`, `flaccore/**`, `canvas/**`, `shazamkit/**`, `addons/**`.
>
> **Purpose:** Honest inventory of every option and feature present in YumaPlayer that is **not** yet in Orphic, classified by **user value**, **sustainability / legal safety**, and **recommended priority** for Orphic's roadmap.

---

## 1. Quick Summary (Current State After Redesign)

### Already in Orphic (Now Shipping)
- **Appearance:** `Dark` / `Light` / `System` theme selector, `Card` / `Full bleed` player style toggle, `Ambient glow & blur` toggle, `Inline lyrics preview` toggle, segmented glass rows (`SegmentGap = 3.dp`, composite `20.dp` / `6.dp` radii, position-aware specular rim lighting), tactile spring press compression, floating frosted pill navigation dock & mini-player.
- **Playback:** Media3 background service, seeking (`OrphicSeekBar`), Shuffle, Repeat (`Off`/`All`/`One`), **Playback speed** (`0.75×`–`2.0×`, pitch-preserving), **Skip silence** (wired to `ExoPlayer.skipSilenceEnabled`), **Sleep timer** (`Off`, `15/30/45/60 min`, `End of track`), persistent queue control.
- **Lyrics & Discovery:** LRCLIB synced lyrics with tap-to-seek, YouTube InnerTube/NewPipe discovery & playback, Spotify anonymous discovery (`via YouTube` verified match), local audio import (SAF), Favourites, Personal Playlists (`+ New`, delete, add/remove tracks), Listening History (`Recent` tab, `Pause history`, confirmable `Clear recent tracks`), provenance badges & links.
- **Explicitly removed:** Pixel snowfall (per product direction).

---

## 2. Full Feature & Option Gap Matrix

Status key:
- **Recommended (High):** High daily value, clean/sustainable, low complexity.
- **Planned (Med):** Great power-user feature, moderate engineering effort.
- **Conditional:** Valuable, but needs careful legal/API/security handling (BYO-key or opt-in only).
- **Skip / Won't-Do:** Violates Orphic principles (unauthorized relays, proprietary assets, bloat, or high RAM/crash risk).

### A. Appearance & Customization Options
| YumaPlayer Feature / Option | Orphic Status | Assessment & Recommendation |
| :--- | :--- | :--- |
| Pure Black (AMOLED) mode (`PureBlackKey`) | Missing | **Recommended (High)** — trivial palette variant (`#000000` bg) alongside Dark/Light/System. |
| Dynamic album-art palette tinting (`DynamicThemeKey` / HCT) | Missing | **Recommended (High)** — extract restrained ambient tint from artwork while keeping Orphic's lime action language and WCAG AA contrast. |
| Custom theme accent color picker (`CustomThemeColorKey`) | Missing | **Planned (Med)** — offer 3–4 curated accent presets or user choice if desired. |
| Animation level (`FULL` / `REDUCED` / `OFF`) | System-only | **Recommended (High)** — Orphic already respects OS `animator_duration_scale` & Battery Saver; add an in-app override (`System / Reduced / Off`). |
| Mini-player background style (`MiniPlayerBackgroundStyleKey`) | Fixed glass | **Skip** — current floating frosted mini-player stays cohesive and uncluttered. |
| Home background presets (14 animated canvas styles) & parallax | Removed | **Skip** — pixel snow removed; Yuma's 14 modes add GPU/battery drain and clutter. |
| Custom launcher icon picker (`IconScreen`) | Missing | **Planned (Low)** — nice-to-have polish later. |
| App language selector (`AppLanguageKey`) + Weblate i18n | System-only | **Planned (Med)** — essential before broad international release. |
| Marquee scrolling long titles (`MarqueeEnabledKey`) | Missing | **Recommended (High)** — helpful in mini-player & track rows for long song titles. |
| Startup splash particle animation (`SplashOverlayEnabledKey`) | Missing | **Skip** — clean instant launch (`~668 ms` cold start) beats gimmicky intros. |
| Spoiler particle veil for hiding tokens | N/A | **Skip** — Orphic has no user API keys to mask yet. |
| Swipe gesture tutorial / coachmarks | Missing | **Planned (Low)** — subtle one-time hint only if swipe gestures are added. |

### B. Audio Engine, Transitions & DSP
| YumaPlayer Feature / Option | Orphic Status | Assessment & Recommendation |
| :--- | :--- | :--- |
| Gapless playback | Partial (Media3 default) | **Recommended (High)** — verify seamless local/queue gapless and expose buffer policy cleanly. |
| Dual-deck equal-power crossfade | Missing | **Planned (Med)** — high perceived polish; requires dual ExoPlayer / `MASTER`–`STANDBY` handoff (`ADR-013`). |
| Smart Automix (BPM matching, cue points, bass-swap) | Missing | **Planned (Later)** — build cleanly in shared Kotlin/Rust (**never** copy Yuma's AGPL-3.0 `audio_analysis.cpp`!). |
| Built-in Parametric EQ (20-band) + System EQ shortcut | Missing | **Recommended (High)** — start with **System EQ launcher** + **10-band Parametric EQ with AutoEq profiles** (MIT DB). |
| Loudness normalization (ReplayGain / EBU R128) | Missing | **Recommended (High)** — huge quality-of-life win when jumping between YouTube, local FLAC, and quiet tracks. |
| Pitch / tempo control (independent pitch slider) | Speed only | **Planned (Low)** — Media3 `PlaybackParameters(speed, pitch)` supports pitch in 1 line if users want slowed/nightcore. |
| Spatial / Reverb / 8D audio DSP | Missing | **Skip / Low** — niche gimmicks; keep signal path clean. |
| Persistent `audioSessionId` across transitions | Single player | **Recommended (High)** — already naturally stable on single ExoPlayer; preserve when adding crossfade. |
| Bit-perfect USB DAC (UAC1/UAC2) & AAudio Exclusive | Missing | **Planned (Later)** — awesome audiophile differentiator once local FLAC/lossless is prioritized. |
| Audio Signal Path viewer (codec, bitrate, sample rate, output) | Source pill only | **Recommended (High)** — very clean fit for Orphic's studio aesthetic. |
| Native Opus decoding fallback (`kopus`) | Missing | **Skip (unless needed)** — Media3 handles Opus on Android 8+ / WebM natively. |

### C. Lyrics, Transliteration & Translation
| YumaPlayer Feature / Option | Orphic Status | Assessment & Recommendation |
| :--- | :--- | :--- |
| Multi-provider lyrics waterfall (6+ sources: BetterLyrics, YouLyPlus, KuGou, SimpMusic, Unison, YT Subtitles) | LRCLIB only | **Recommended (High)** — adding **local `.lrc`/`.ttml` sidecar files + embedded tags** and 1–2 reliable word-sync sources dramatically boosts hit rate (especially Hindi/regional/anime!). |
| Word-by-word karaoke sweep | Line-sync only | **Planned (Med)** — beautiful upgrade on top of TTML / enhanced LRC. |
| Lyric romanization / transliteration (JA/KO/ZH/HI) | Missing | **Planned (Med)** — avoid bundling 18 MB Kuromoji in base APK; use compact algorithmic Hangul/Kana or optional downloadable packs. |
| Lyrics translation | Missing | **Conditional** — do **not** copy Yuma's unofficial Google Translate scraping; use on-device translation (ML Kit) or user-configured LibreTranslate endpoint. |
| Shareable lyrics quote cards | Missing | **Planned (Med)** — popular social feature for 18–30 listeners; renders cleanly with Orphic's Pixelify Sans + Outfit aesthetic! |
| Lyrics font size / alignment options | Missing | **Recommended (High)** — simple compact slider/selector in Lyrics view. |
| Offline lyrics caching in DB | Missing | **Recommended (High)** — cache fetched LRCLIB lyrics locally to save data and respect community rate limits. |

### D. Library, Search, Queue & Offline Downloads
| YumaPlayer Feature / Option | Orphic Status | Assessment & Recommendation |
| :--- | :--- | :--- |
| Offline song / playlist downloads + cache manager | Missing | **Recommended (High)** — support caching permitted local/stream items where provider permissions allow, plus storage limit slider & cache clear. |
| Drag-and-drop queue reordering | Missing | **Recommended (High)** — essential everyday queue interaction. |
| Save current queue as playlist / Clear queue button | Missing | **Recommended (High)** — 2 quick actions in `Queue` header. |
| Swipe gestures on mini-player (swipe left/right to skip, swipe up to expand) | Tap only | **Recommended (High)** — makes the player feel effortlessly fluid like YumaPlayer! |
| Swipe-to-queue / swipe-to-favourite on track rows | Missing | **Planned (Med)** — nice touch polish. |
| Local folder browsing & selective folder import | Flat list | **Recommended (High)** — frequently requested in YumaPlayer itself (`#275`). |
| Sort & filter in Library (Title, Artist, Recent, Duration) | Missing | **Recommended (High)** — huge usability boost once libraries grow past 20 tracks. |
| Backup & Restore (ZIP export/import of DB + `listening.json`) | Missing | **Recommended (High)** — protects user playlists/favourites/history with zero cloud dependency. |
| Listening Insights / Monthly & Yearly Recap stats | `Recent` (20) only | **Planned (Med)** — on-device listening duration, top artists/tracks, zero telemetry! |
| Content filtering (`HideExplicitKey`, `HideVideoKey`, block artists) | Missing | **Planned (Med)** — useful discovery hygiene toggles. |
| Search history (saved recent queries) | Missing | **Recommended (High)** — lightweight local persistence. |
| Playlist rename & cover customization | Create/Delete only | **Recommended (High)** — quick polish for personal playlists. |
| Spotify / CSV / M3U / XSPF playlist import | Missing | **Planned (Med)** — safe migration path for mainstream listeners. |

### E. Providers, Video & Lossless
| YumaPlayer Feature / Option | Orphic Status | Assessment & Recommendation |
| :--- | :--- | :--- |
| Lossless FLAC streaming (`Monochrome`, `QBDLX`/Qobuz) | Missing | **Skip / Won't-Do** — unofficial piracy relays / reverse-engineered MD5 signing; broke repeatedly (`#245`). |
| JS streaming addon runtime (`:addons` / QuickJS) | Missing | **Skip / Won't-Do** — high RAM risk (up to 768 MB heap), SSRF surface, legal exposure. |
| YouTube Official Music Video mode (dual ExoPlayer) | Shipped in `35a687f` | The muted video player follows the audio clock inline and in fullscreen. See [playback verification](STATUS.md#video-playback-and-home-recommendations). |
| Animated Canvas artwork loops (Apple/TIDAL/Spotify) | Missing | **Skip / Won't-Do** — Yuma scrapes Apple `AMPWebPlay` JWT tokens and relies on injected TIDAL tokens. |
| Audius / Internet Archive / Radio Browser / OpenSubsonic / Jellyfin | Missing | **Recommended (High)** — authorized, zero-key, sustainable open providers (matches Orphic's research docs). |
| YouTube / Spotify **user account login** & sync | Anonymous only | **Conditional** — keep anonymous-first; avoid storing raw cookies unencrypted. |
| SponsorBlock (9 categories) | Missing | **Conditional** — optional, off-by-default if desired for YouTube intros/outros. |
| ShazamKit acoustic recognition | Missing | **Conditional** — prefer open **AcoustID / Chromaprint** over unofficial Shazam endpoints. |

### F. Social, Integrations & Platform
| YumaPlayer Feature / Option | Orphic Status | Assessment & Recommendation |
| :--- | :--- | :--- |
| Last.fm / ListenBrainz scrobbling | Missing | **Recommended (High — ListenBrainz first)** — open CC0 API, zero baked secrets; Last.fm optional BYO-key. |
| Discord Rich Presence | Missing | **Conditional** — optional, **off by default** (Yuma turns it on by default, leaking listening habits!). |
| Music Together (synced listening rooms via Ktor server) | Missing | **Skip (for now)** — embedded `0.0.0.0` plaintext server adds security & maintenance overhead. |
| Android Auto (`MediaLibraryService` browse tree) | `MediaSessionService` | **Planned (Med)** — upgrade service to `MediaLibraryService` for car playback. |
| Home screen widgets (Glance — 8 layouts in Yuma) | Missing | **Planned (Med)** — ship **2 clean Orphic widgets** (compact bar + album card) instead of 8 redundant ones. |
| Google Cast / Chromecast (`gms` flavor) | Missing | **Planned (Later)** — keep Play Services isolated in an optional flavor so FOSS builds stay pure. |
| Quick Settings tile & AOD mode | Missing | **Planned (Low)** — nice Android polish later. |
| In-app GitHub release updater & changelog timeline | Missing | **Planned (Med)** — read-only check against GitHub Releases (no auto-install bloat). |
| Debug log export (redacted `.txt`) | Missing | **Recommended (High)** — makes bug reports actionable without telemetry. |
| Multi-platform (macOS / iOS / Windows) | Android-first | **Major Orphic Advantage** — YumaPlayer is Android-only (`#197`); Orphic's `shared` + `ui` KMP foundation prepares all 4 platforms! |

---

## 3. Recommended Next Implementation Batch (Highest ROI)

1. **Pure Black (AMOLED) theme + in-app Animation Level override** (`System / Reduced / Off`)
2. **Swipe gestures** on MiniPlayer (up = expand, left/right = prev/next) + **drag-to-reorder Queue** + **Clear queue / Save queue as playlist**
3. **Library sorting, playlist rename, and search history**
4. **Offline lyrics caching + local `.lrc` / embedded tag lyrics** + **lyrics font-size option**
5. **System EQ shortcut + Audio Signal Path modal + Loudness normalization (ReplayGain)**
6. **Backup/Restore JSON archive** + **ListenBrainz scrobbling**
7. **Authorized open catalogs** (Audius, OpenSubsonic/Navidrome, Jellyfin, Radio Browser)
