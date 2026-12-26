# 03 — Music Provider Feasibility, Legal Reality & Zero-Cost Analysis

> **Core Principle:** *An accessible HTTP endpoint, a reverse-engineered web client, or a public proxy does **not** grant legal permission to stream copyrighted music.*
>
> **Orphic Goal:** Completely free, ad-free, privacy-focused, and **as close to \$0/month operating cost as possible**, without exposing the project or its maintainers to DMCA takedowns, cease-and-desist letters, or app-store bans.

---

## 1. Critical Legal Precedents (Why YumaPlayer's Model Is Unsustainable)

### The Spotube 2025 Cease-and-Desist Precedent
In 2025, Spotify USA Inc. and Spotify AB issued a formal cease-and-desist letter to **Spotube** (`KRTirtho/spotube`, ~49K+ stars), alleging that combining Spotify's API metadata with YouTube audio streams to deliver ad-free music violated Spotify's Developer Agreements and facilitated copyright infringement. Spotube was forced to strip native Spotify integration and re-architect around **MusicBrainz / ListenBrainz + user-installed plugins** (v5/v6).

### The Spotify Web API Lockdown (Late 2024 – 2026)
- Deprecated/removed for standard apps: *Audio Features, Audio Analysis, Recommendations, Related Artists, Featured Playlists, Category Playlists, 30-second preview URLs*, and throttled search caps.
- **Development / Personal Tier:** Requires developer to hold a paid Spotify Premium account and **caps authorized users at 5**.
- **Extended Quota / Business Tier:** Strict manual vetting requiring business verification — effectively closed to free, anonymous open-source indie apps.

### Why YumaPlayer's Workarounds Fail Legal & Reliability Tests
- **Spotify (`SpotifyHashDiscovery.kt`):** Scrapes `open.spotify.com` JS bundles for internal persisted GraphQL operation hashes. Violates Spotify ToS; breaks whenever Spotify deploys a new web build.
- **Apple Music (`AppleMusicWebToken.kt`):** Scrapes `AMPWebPlay` JWT bearer tokens from `music.apple.com` JS bundles. Unauthorized credential extraction.
- **Monochrome (`MonochromeSource.kt`) & QBDLX (`QbdlxSigner.kt`):** Streams copyrighted lossless FLAC from unofficial relay servers or reverse-engineered MD5-signed Qobuz API calls. **Direct copyright/ToS liability**, plus chronic outages (issue `#245`: Monochrome added `SESSION_REQUIRED`, Qobuz rejected `request_sig`).
- **YouTube InnerTube + BotGuard WebView:** Unofficial internal API bypassing official quotas (`10,000 units/day`) and ad-supported playback policies; constant cat-and-mouse breakage (issue `#291`, NewPipeExtractor churn, signature deciphering).

> **Bottom Line:** If Orphic bundles Spotify scraping, YouTube InnerTube playback, or Monochrome/QBDLX lossless piracy relays as core built-in features, **it will be ineligible for Google Play / Apple App Store / Microsoft Store / Mac App Store**, risks GitHub DMCA removal, and inherits an endless maintenance treadmill for zero revenue.

---

## 2. Music Provider Feasibility Matrix

### Tier A — Authorized, Free, Sustainable (BUILD NATIVE FIRST-CLASS SUPPORT)

| Provider / Protocol | Type | Catalog | Audio Quality | Auth / API Limits | Cost | Legal / Store Status |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Local Device Storage** | Local files (`FLAC`, `ALAC`, `WAV`, `MP3`, `AAC`, `Opus`, `OGG`, `DSF`/`DFF`*) | User's owned library | Up to Hi-Res / Bit-Perfect | OS storage permissions (SAF / MediaStore / bookmarks) | **\$0** | **100% clean** (Play, App Store, F-Droid, Desktop) |
| **OpenSubsonic / Subsonic** (`Navidrome`, `Gonic`, `LMS`, `Airsonic`) | Self-hosted server protocol | User's private library | Lossless FLAC / transcoded Opus/MP3 | User's server URL + token/salt auth; zero central limits | **\$0** (user hosts) | **100% clean** — huge loyal audiophile community! |
| **Jellyfin** | Self-hosted media server | User's private library | Lossless / direct play / transcode | User's server URL + API/user token | **\$0** (user hosts) | **100% clean** — official open REST API |
| **WebDAV / SMB / Cloud Folders** (Phase 2) | Network file access | User's owned files | Original files | User credentials | **\$0** | **100% clean** |
| **Internet Archive Audio** (`archive.org`) | Public open archive | Millions of live concerts (Live Music Archive), public domain, CC audio, old-time radio, podcasts | MP3 / FLAC / OGG (varies by item) | Keyless open REST API; respect polite rate limits | **\$0** | **Clean for streaming/index** (display item's license/CC badge; do not re-license audio) |
| **Audius** | Decentralized open protocol | Large independent/electronic catalog | Up to 320 kbps MP3 | Open-source REST API, no strict paywalls/quotas | **\$0** | **Clean** for non-commercial/open streaming (note: lacks standardized ISRC/sync rights) |
| **Jamendo** | Independent CC music | 600K+ indie tracks (Creative Commons) | MP3 / FLAC (limited) | Free API: **35,000 req/month** (Non-Commercial tier) | **\$0** (non-commercial) | **Conditional:** CC-NC tracks require attribution & **cannot** be monetized/ad-supported; rate cap requires aggressive caching + BYO-key option |
| **Podcast RSS / OPML** | Open standard | Millions of podcasts | AAC / MP3 | Direct feed fetch | **\$0** | **100% clean** |
| **Internet Radio** (`Radio Browser` open DB) | Open community directory | 30K+ global radio stations | AAC / MP3 / Opus / FLAC streams | Open API, no key | **\$0** | **100% clean** (stations stream publicly) |

*\*DSD/DSF optional via FFmpeg/software PCM conversion in later audiophile phase.*

### Tier B — Official APIs with User-Paid Subscriptions or Strict Restrictions (OPTIONAL PHASE 3+ INTEGRATIONS)

| Provider | Official API Status | Full Playback? | Key Constraints | Store Risk |
| :--- | :--- | :--- | :--- | :--- |
| **TIDAL** (`openapi.tidal.com/v2`) | OAuth 2.1 + PKCE, public dev signup | **Restricted** (official SDK/DRM required for full encrypted playback; dev apps are strictly **non-commercial**) | Rate quotas; cannot rip/cache raw FLAC outside official SDK | Low if strictly compliant & official SDK used |
| **Apple Music** (`MusicKit`) | Official native SDK (iOS/macOS/Android) | **Yes, for Apple Music subscribers only** | Requires Apple Developer Program (**\$99/yr**) + MusicKit token signing; no raw PCM access for custom EQ/USB DAC | Low (official), **breaks \$0 cost goal** slightly (\$99/yr) |
| **Deezer** | Public REST API + OAuth 2.0 | **30s previews** free; full playback requires paid sub + official SDK | Cannot custom-cache or bypass DRM | Low if using official SDK |
| **SoundCloud** | OAuth 2.1 + OpenAPI | Partial (stream endpoints restricted/rate-limited) | App registration requires **SoundCloud Artist Pro** subscription; client IDs revoked if leaked/hardcoded | Medium (token revocation risk) |
| **Qobuz** | Partner-only REST API (`v0.2`) | Hardware/approved partners only | No public self-serve portal; requires direct agreement (`api@qobuz.com`) | **High** without formal partnership |
| **Spotify** | Locked down (2024–2026) | **No** (Widevine DRM; Web API Personal tier capped at **5 users** + requires Premium dev account) | Playlist *import via user-exported CSV/JSON* is clean; live API integration is impractical for public FOSS apps | **Very High** (Spotube DMCA precedent) |

### Tier C — Unauthorized / Scraping / High Legal Risk (DO NOT BUNDLE IN CORE)

| Source | Method | Why Excluded from Orphic Core |
| :--- | :--- | :--- |
| **YouTube InnerTube / NewPipe** | Reverse-engineered internal API + BotGuard PoToken | Violates YouTube ToS; high breakage (issue `#291`); blocks Play/App Store distribution |
| **Spotify GraphQL / `sp_dc`** | Bundle hash scraping (`SpotifyHashDiscovery.kt`) | Violates ToS; DMCA/cease-and-desist exposure |
| **Apple Music `AMPWebPlay` scraping** | Scraping JWT from web player JS | Unauthorized token extraction |
| **Monochrome / public FLAC relays** | Unofficial third-party mirrors | Copyright infringement risk; sudden shutdowns/paywalls (issue `#245`) |
| **QBDLX / reverse-engineered Qobuz** | MD5 secret extraction & signing | Violates Qobuz API Terms §device/secret rules |

### Practical Strategy for Mainstream Streaming Demand
Users *will* ask for mainstream catalogs. Orphic can address this **cleanly and legally** without violating its principles:
1. **Playlist Import (CSV / M3U / XSPF / JSON / ListenBrainz):** Let users migrate playlists from Spotify/Apple/YouTube exports and match tracks against their **local library, Navidrome/Jellyfin server, Audius, or Internet Archive**.
2. **Optional Decoupled Extension Interface (Think carefully before shipping!):** Define a clean Kotlin/schema `AudioSourceProvider` contract (for **legitimate** community servers like Plex, Emby, Funkwhale, OwnCloud, Bandcamp user-purchased local sync, etc.). **Do NOT** ship pirated repositories or auto-download untrusted JS from the internet like YumaPlayer's unverified `QuickJsAddonRuntime`. Keep Orphic's own repo and official builds 100% legally spotless.

---

## 3. Supporting Metadata, Lyrics, Discovery & Scrobbling Services

| Service | Purpose | Auth / Rate Limit | Cost | License / Terms Notes |
| :--- | :--- | :--- | :--- | :--- |
| **Embedded File Tags** (`ID3v2`, `Vorbis/FLAC`, `MP4/iTunes`, `APEv2`) | Primary local metadata, embedded art, ReplayGain, `LYRICS`/`SYNCEDLYRICS` | Local | **\$0** | Zero network dependency; instant offline |
| **MusicBrainz** | Canonical artists, albums, release groups, ISRCs, MBIDs | Mandatory descriptive `User-Agent`; **max 1 req/sec** | **\$0** | Core data **CC0 / ODbL**; aggressive caching mandatory |
| **Cover Art Archive** | High-res album covers via MBID | Open REST, polite rate limit | **\$0** | Partnered with MusicBrainz/Internet Archive |
| **ListenBrainz** | Scrobbling, open stats, collaborative recommendations | User token; **max 1 call/sec** (`X-RateLimit-*` headers) | **\$0** | MetaBrainz; listen data **CC0** |
| **Last.fm** | Legacy scrobbling, artist bios, similar artists | User-supplied or app API key (avoid baking secret into public client; allow BYO-key!) | **\$0** | Respect rate limits & ToS |
| **LRCLIB** | Open community synced & plain lyrics | Free; custom `User-Agent` / `Lrclib-App-Id` (~180 req/min/IP for registered apps) | **\$0** | Cache aggressively in local SQLite to protect community servers |
| **Local `.lrc` / `.ttml` sidecar files** | Offline synced/word-synced lyrics | Local | **\$0** | Best reliability & privacy |
| **AcoustID / Chromaprint** | Local audio fingerprinting → MusicBrainz ID tagging | API key + rate limit (3 req/sec) | **\$0** | Open-source alternative to unofficial ShazamKit scraping! |
| **LibreTranslate / On-device ML Kit / Optional BYO-API LLM** | Lyrics translation | On-device (free, private, offline!) or user-configured endpoint/key | **\$0** | Replaces YumaPlayer's unauthorized Google Translate scraping |
| **Local On-Device Romanization** | Japanese / Korean / Hindi / Chinese / Cyrillic transliteration | Local (compact dictionaries / algorithmic) | **\$0** | **Avoid bundling huge Kuromoji dictionary in base APK** — offer downloadable language packs or lightweight Kana/Hangul/Pinyin/ICU tables! |

---

## 4. Operating Cost Model

Orphic achieves **~\$0/month recurring infrastructure cost**:

| Component | Monthly Cost | Notes |
| :--- | ---: | :--- |
| Backend / Proxy Servers | **\$0** | None! Direct client-to-source architecture |
| Database / Analytics / Crash Telemetry | **\$0** | Local SQLite only; opt-in local log export |
| Source Hosting, CI/CD, Releases | **\$0** | GitHub (public FOSS repo + GitHub Actions + GitHub Releases) |
| Website / Docs | **\$0** | GitHub Pages / Cloudflare Pages free tier |
| Translations | **\$0** | Hosted Weblate (free for libre/FOSS projects) |
| **Optional Distribution Fees** *(only if publishing to official stores)* | | F-Droid / Obtainium / GitHub / Homebrew Cask / Winget = **\$0**.<br>Google Play = **\$25 one-time**.<br>Apple Developer Program (iOS/macOS signing/notarization) = **\$99/year** (optional; unsigned/ad-hoc/AltStore builds free). |

---

## 5. Open-Source Code License Compatibility Matrix

If Orphic wants **maximum adoption and cleanest legal posture**, choose its license **before writing line 1**:

| Target Orphic License | Can Reuse Code From… | Cannot Reuse Code From… | Recommendation |
| :--- | :--- | :--- | :--- |
| **GPL-3.0-or-later** | GPL-3.0 (Auxio, Metrolist, SimpMusic, ArchiveTune, Finamp, Feishin, Navidrome), MIT, BSD, Apache-2.0, LGPL | AGPL-3.0 *(requires AGPLv3 §13 notice & keeps those files AGPL — avoid mixing!)*, Proprietary fonts/assets | **Best practical choice** for FOSS consumer music player; protects against closed-source ad-riddled clones. |
| **Apache-2.0 / MIT** | MIT, BSD-2/3, Apache-2.0, ISC, SIL OFL (fonts) | **ALL GPL-2.0/3.0 & AGPL-3.0 projects** (zero code copying allowed — clean-room design only!) | Good only if you explicitly want permissive commercial reuse and commit to 100% clean-room implementation. |

> **Critical Rule:** Regardless of license, **never** copy proprietary fonts (`SF Pro`, `Google Sans`, `Ndot`), copyrighted logos, or unauthorized API secrets into Orphic. Use only **SIL OFL 1.1** fonts (*Plus Jakarta Sans*, *Inter*, *IBM Plex Mono*, *Noto Sans*) and original vector iconography (e.g., *Lucide* — ISC license, or custom SVG).
