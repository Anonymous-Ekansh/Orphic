# 02 — UI/UX Analysis & Orphic's Original Visual Direction

> Historical design proposal. See the current [Orphic interface](STATUS.md) for the implemented design.

> **Sources Analyzed:**
> 1. Actual Android app screenshots in `YumaPlayer/assets/screenshots/` (`main_screen.png`, `fullplayer.png`, `fullplayer2.png`, `lyrics_screen.png`, `artist_screen.png`, `queue.png`, `spotify.png`, `spotify_dailymix.png`)
> 2. Yuma Design System specification (`docs/design/YDS.md` v2.3 & `docs/design/COMPONENT_GUIDE.md`)
> 3. Design system source (`YumaTheme.kt`, `Type.kt`, `YumaModifiers.kt`)
> 4. Showcase web app source (`MuwMx/yuma-web`: `src/styles/tokens.css`, `src/locales/en.json`)
>
> *Transparency note:* Automated Chrome remote debugging was unavailable during this audit, so `muwmx.github.io/yuma-web/` was examined directly via its public source repository (`MuwMx/yuma-web`) and YumaPlayer's actual Android screenshots rather than a live browser DOM capture.

---

## 1. YumaPlayer UI/UX Breakdown

### 1.1 Design System Architecture (YDS 2.3)
YumaPlayer defines a cohesive token layer (`:designsystem`) built on top of **Material 3 Expressive** (`ADR-001`) and **HCT perceptual color extraction** (`ADR-002`):

- **Segmented Glass Geometry (Settings/Lists):** Rather than wrapping rows in one container with divider lines, each row is an independent translucent card (`yumaGlassCard`) separated by `SegmentGap = 3.dp` (`1.5.dp` in `yuma-web` YDS 2.2 tokens). Outer group corners use `22.dp` (`SegmentedCornerLarge`); inner joint corners use `6.dp` (`SegmentedCornerSmall`).
- **Position-Aware Lighting:** Hairline `0.7.dp` borders adapt gradient alpha by position (`Single`: `0.20 → 0.04`, `First`: `0.20 → 0.08`, `Middle`: `0.08 → 0.08`, `Last`: `0.08 → 0.04`) to avoid harsh double-bright seams.
- **Strict Overlay Blur Policy (`ADR-006`):** Real backdrop blur (`RenderEffect.createBlurEffect`, API 31+) is restricted *exclusively* to floating overlays (bottom nav bar, mini-player, modals, player backdrop). Settings rows use static matte translucent fills — a smart GPU optimization.
- **Tactile Press Physics:** Whole-card scale compression to `0.96f` via spring (`dampingRatio = 0.6f, stiffness = Medium`), requiring `.yumaClickable()` **before** `.yumaGlassCard()`.
- **Palette Tokens (`yuma-web` / `YumaTheme.kt`):**
  - Obsidian canvas: `#09090b` (pureBlack base `#050505`), elevated surfaces `#111114` / `#17171b` / `#202026`.
  - Default fallback accent: Crimson/Rose `#e11d48`, dynamically overridden per album cover.
  - Ink hierarchy: `#f4f4f5` primary, `#a1a1aa` secondary, `#71717a` muted.
- **Typography:**
  - Android app (`Type.kt`): `Poppins` (body), `SF Pro Display Bold` (lyrics — **proprietary!**), `Ndot` dot-matrix (display/headers — **Nothing-styled, proprietary!**), plus `Google Sans` bundled in `:app` (**proprietary!**).
  - Showcase web (`tokens.css`): `Doto` (dot-matrix display), `Manrope` (sans), `JetBrains Mono` (tabular mono).
- **14 Home Ambient Backgrounds (`HomeBackgroundStyle`):** `OFF`, `TONAL`, `CIRCLES`, `RINGS`, `MESH`, `GRID`, `PARTICLES`, `SNOW`, `SPACE`, `LAVA`, `AURORA_FIELD`, `PIXEL_SNOW`, `AURORA_SNOW`, `DOT_GRID`.
- **Custom Signature Widgets:** `YumaGooSwitch` (metaball toggle), `YumaElasticSlider`, Stardust particle seekbar, `YumaMorphingHeader`, floating draggable navigation dock, `YumaPopupSheetHost` stacked sheets with backdrop recession (`0.92f` scale).

### 1.2 Compelling Strengths (Screenshot-Verified)
1. **3-Tier Synchronized Lyrics (`lyrics_screen.png`):** Probably YumaPlayer's single strongest visual screen. Crisp hierarchy — large bold original script with word-by-word illumination, subtle rounded pill wrapping the romanization line, bold translation immediately underneath, and smooth depth-of-field blur on inactive lines. The compact floating track header keeps exit/context one tap away.
2. **Atmospheric Full-Bleed Artwork (`main_screen.png`, `fullplayer2.png`):** Rich emotional framing with smooth gradient scrims into dark ground.
3. **Stardust Seekbar (`fullplayer.png`):** Memorable micro-delight that turns an ordinary scrubber into a tactile focal point (shows crossfade zones on `yuma-web`).
4. **Integrated Live Queue (`queue.png`):** Draggable queue sliding cleanly under the player controls with live equalizer indicator on the active track and unmistakable `=` grab handles.
5. **Hybrid Source Clarity (`spotify.png`, `spotify_dailymix.png`):** Subtle corner provider badges communicate track origin at a glance; 2×3 quick-access grid balances discovery and library recall.
6. **Hardware/Battery Respect:** `AnimationLevel` (`FULL` / `REDUCED` / `OFF`) and clean API <31 blur fallback (`BlurEffectCache` returns `null`, degrades to static translucent pill).

### 1.3 Concrete Visual & UX Defects Observed
| Defect | Where Observed | UX Impact |
| :--- | :--- | :--- |
| **Floating chrome overlaps content** | `main_screen.png`, `artist_screen.png`, `spotify.png`, `spotify_dailymix.png` | Bottom navigation dock clips album titles (`AIYOU`, `NOITE ETERNA`); mini-player cuts straight across the bottom track row on Artist page and stacks awkwardly above the bottom dock on Spotify Home (`spotify_dailymix.png` creates a cramped "double floating bar"). Missing consistent bottom `contentPadding`! |
| **Overuse of dot-matrix display font** | `artist_screen.png`, `spotify_dailymix.png`, `fullplayer.png` | Applying pixelated `ndot` to artist names (`Oketaminxe`), long section headers (`Soundtrack your Saturday afternoon`), and track titles (`QUEDATE`) reduces legibility, clashes with CJK/Latin glyphs, and borrows heavily from Nothing OS branding. |
| **Inconsistent action placement** | `fullplayer.png` vs `fullplayer2.png` | In Card Cover mode, the `⋮` overflow menu is top-right; in Full-Bleed mode, `⋮` moves down beside the heart button. Breaks muscle memory. |
| **Mixed-weight inline lyric preview** | `fullplayer.png` | `"Dime más en lugar tu silencio de mar >"` mixes bold and regular mid-word/phrase inconsistently when word-sync lags, distracting from the title directly beneath it. |
| **Truncated card metadata** | `spotify_dailymix.png` | `"Your Top Songs 2"` cuts off awkwardly; `"Chill Night Mix"` label overlaps the overlaid circular play button (`▶`). |
| **Visual noise on low-contrast covers** | `fullplayer2.png` | Heavy blur behind bright anime artwork creates a muddy pink-white wash reducing contrast on the `0:13` timestamp and scrubber track. |
| **Proprietary font bundling** | `designsystem/src/main/res/font/`, `app/src/main/res/font/` | Shipping `SF Pro Display`, `Google Sans`, and `Ndot` creates immediate copyright/trademark risk for an open-source release. |
| **Settings/customization sprawl** | `YDS.md` + `en.json` + issues | 14 background modes, stacked sheets, toggle-heavy appearance settings risk overwhelming casual listeners ("tweaker's cockpit" syndrome). |
| **No RTL layout support** | `AndroidManifest.xml:53` | `supportsRtl="false"` alienates Arabic/Hebrew/Persian/Urdu listeners. |

---

## 2. Design Principles to Carry Forward (Conceptually Only)

Orphic adopts the *underlying engineering & perceptual principles*, never YumaPlayer's visual skin:
1. **Perceptual color harmony (HCT / OkLCH):** Derive ambient tones mathematically with guaranteed WCAG AA contrast floors (≥4.5:1 for text, ≥3:1 for controls) — never raw RGB tinting.
2. **Restraint with blur:** Reserve live shader/backdrop blur for persistent floating chrome and the Now Playing canvas; keep dense scrolling lists crisp and opaque/semi-matte.
3. **Scroll-safe padding invariants:** Every scrollable screen automatically receives bottom insets derived from `navBarHeight + miniPlayerHeight + safeArea`, making overlap bugs structurally impossible.
4. **3-tier multilingual lyrics:** Original + optional transliteration + optional translation as a first-class readable typographic stack.
5. **Motion strictly in the draw phase:** Zero composition thrashing during player drags, seeks, and transitions; honor OS reduced-motion preferences universally.

---

## 3. Orphic's Original Visual Identity — *"Luminous Acoustic"*

To stand apart unmistakably from **YumaPlayer** (obsidian + dot-matrix + pixel snow + anime mascot), **Metrolist/OuterTune** (standard Material You pastel), **Spotify** (flat `#121212` green), and **Apple Music** (bright white/red frosted chrome), Orphic establishes its own aesthetic:

### Brand Personality
**Calm, tactile, precision-crafted audio instrument** — inspired by modern Scandinavian hi-fi hardware (Teenage Engineering's *restraint* without the retro gimmick, Braun/Dieter Rams clarity, Bang & Olufsen warm metallic surfaces) combined with luminous optical glass and album-responsive acoustics.

| Element | YumaPlayer (Do NOT Copy) | **Orphic Identity** |
| :--- | :--- | :--- |
| **Base Canvas** | Pure black / obsidian `#09090b` + pixel snow particles | **Adaptive Warm Charcoal / Mineral Slate** (`#0F1014` dark, `#F6F6F3` warm paper light, optional OLED `#000000` toggle) — zero distracting falling snow/lava by default. |
| **Primary Signature** | Dot-matrix display font + crimson rose + anime mascot | **Clean geometric-humanist sans + subtle warm-white optical edge rim + live audio-harmonic aurora wash** softly tinted from the track's OkLCH palette. |
| **Typography (100% SIL OFL)** | Poppins + proprietary SF Pro / Google Sans / Ndot | **Plus Jakarta Sans** (display/UI headers, tight `-0.02em` tracking) + **Inter** (ultra-legible body, lyrics, dense library lists, multi-script fallback with Noto Sans CJK/Devanagari/Arabic) + **IBM Plex Mono** (tabular numerals for timestamps, BPM, sample rate `24-bit / 96 kHz`, codec badges). |
| **Seekbar Signature** | Stardust sparkling particle scrubber | **Waveform / Harmonic Pulse Scrubber:** Displays actual pre-computed audio amplitude waveform bars (or minimal luminous hairline when unanalyzed), subtly thickening near the playhead and showing a clean translucent *crossfade overlap bracket* when Smart Transitions are active. |
| **Card & List Geometry** | Segmented `22dp`/`6dp` dark glass cards with thick glow seams | **Soft Architectural Planes:** Clean `14dp`–`18dp` rounded artwork, tonal hairline-free list spacing, subtle 1px inner specular highlight (`white @ 6%` dark / `black @ 5%` light) only on elevated floating chrome. |
| **Player Chrome** | Oversized capsule around Prev/Play/Next + bottom icon bar | **Balanced Studio Deck:** Centered optical album plate with soft diffuse ground shadow (color-matched downward bounce light, never neon halo), anchored action bar that **never shifts position** between Card and Full-Bleed modes, and seamless slide/tab switch between **Play / Lyrics / Queue / Audio Path** (showing live signal path like `FLAC 24/96 → EQ → USB DAC`). |
| **Navigation** | Floating pill dock (collides with mini-player) | **Unified Adaptive Shell:**<br>• **Phone:** Slim edge-to-edge bottom navigation bar + docked mini-player capsule integrated as a single coordinated scaffold (never double-floating collision).<br>• **Tablet / macOS / Windows:** Persistent collapsible left navigation rail (`Home`, `Library`, `Albums`, `Artists`, `Folders`, `Playlists`, `Settings`), multi-column content grid, bottom studio transport bar with waveform scrubber, and optional right-hand drawer for **Lyrics / Queue / Signal Path**. |
| **Micro-Interactions** | Springy `0.96f` press + gooey metaball switch | **Weighted Mechanical Precision:** Damped critically-balanced springs (minimal overshoot, ~`dampingRatio = 0.85f`), subtle haptic ticks on waveform scrub & EQ detents, gentle optical cross-dissolve between album palettes (`450ms`). |
| **RTL & Accessibility** | `supportsRtl = false` | **Full RTL support**, dynamic text scaling up to 200%, WCAG AA contrast auto-enforcement on every extracted album color, full keyboard navigation + screen-reader semantics on desktop & mobile. |

### Adaptive Desktop & Mobile Player Modes
1. **Standard Card Deck (Default):** Square/4:5 album artwork with color-matched ambient bounce shadow, clean metadata, waveform seekbar, transport cluster, discreet lossless/signal-path pill (`FLAC · 96kHz · -1.2 LUFS`).
2. **Focus Lyrics Stage:** Full-height 3-tier synced lyrics with gentle active-line elevation (scale `1.0` vs `0.94`, opacity `1.0` vs `0.42`, mild blur only on GPU-capable devices — never blinding/unreadable). Optional click-to-seek and inline syllable highlight.
3. **Desktop Mini / Floating Studio Bar (macOS/Windows):** Compact always-on-top mini window with artwork, waveform progress, playback controls, and system-tray / media-key control.
4. **Signal Path & Audio Lab Sheet (Differentiator):** Transparent chain diagram showing `Source (FLAC 24-bit/96kHz)` → `ReplayGain (-2.4 dB)` → `10-Band Parametric EQ` → `Output (USB DAC / Exclusive 96kHz)` so audiophiles see *exactly* whether audio is bit-perfect or resampled.
