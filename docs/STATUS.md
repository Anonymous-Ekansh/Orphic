# Orphic playback

The playback service owns network recovery, queue checkpoints and the sleep timer.
Queue restoration starts paused. The cursor commits one of two queue files, so a failed replacement leaves the old revision readable. Invalid rows and missing owned files are omitted on restore. If the selected row disappeared, restoration selects the next surviving row in play order at zero. A revoked content URI may still fail at open.
Connection failures allow at most two service retries per minute for the current item. A verified expired URL or changed rendition can trigger one time-based recovery. Refusals stay terminal. Local copies have the local startup threshold and network preloading backs off after rebuffering. Pause History disables checkpoints and removes the saved queue.
Service retries pin the queue index and Media3 window UID to distinguish duplicate occurrences. The service handles HTTP failure reporting, while a manual retry can still invalidate the current source. Autoplay checks the queue generation and ordered recording IDs before accepting radio results. Position ticks reuse the immutable queue without rebuilding keys.
Debug builds log local service timing from media-item transition to ready and the audio position advancing callback. These are proxies, exclude earlier controller work, and cannot measure acoustic output. Automatic boundaries record ready/playing state only. Rebuffer durations exclude intentional seeks. Buckets distinguish local files, completed downloads and streams (including any Media3 cache hits).
Playlist shuffle starts at the front of a random permutation of playable occurrences. It preserves the original playlist. Download planning runs off the UI thread and counts duplicate provider IDs once. YouTube downloads require explicit confirmation of permission. Persistent caching is separately opt-in. Spotify listings remain metadata only.
Only exact provider IDs can use completed downloads. Provider playback and disk cache permissions remain separate.

The release targets for startup time, playback success, crash rate and background requests still require device testing.

On Android 14 or later a matching USB mixer preference is requested only with flat processing and a compatible output format. This does not certify end-to-end fidelity. Sound settings follow the Android output. Profiles remain local to the installation and are separate from library backups.
Import headphone corrections from an AutoEq ParametricEQ text file with a preamp and up to ten peak or shelf filters.
The processor supports mono and stereo PCM16. Normalization prefers source loudness, then ReplayGain track tags. Untagged audio uses a gated, attenuation-only stereo RMS estimate. This is neither an integrated LUFS reading nor a guarantee of uniform song loudness. EQ boosts use linked sample limiting. Imported headphone curves can be recalled on other outputs without changing balance, Bluetooth resume, mono or crossfade.
Crossfade is off by default. Compatible tracks use Media3 gapless playback. Overlap requires a ready second decoder and is disabled for video, repeat-one and end-of-track sleep.
Bluetooth resume is opt-in and requires Android to expose a stable headset address and confirm the audio route.

Android Auto shares the Media3 session with the phone. The browse tree and voice search use the saved library. The dashboard gets opaque row IDs. Playback rechecks each selected row before building the queue.
Local FLAC, ADTS AAC and AAC in M4A use the platform decoders. Format preferences apply to provider offerings only. Gapless playback depends on compatible output, available data and correct encoder delay and padding metadata. Raw AAC may lack that timing information.

An API 32 emulator exercised the platform media browser with a four-track calibration playlist at 48 kHz. Two consecutive FLAC tracks, AAC in M4A and raw ADTS AAC used a single AudioTrack with no reported underruns or rebuffering.

Before release, check a physical Android Auto host, real headset routing, network handoffs, interrupted playback and sample continuity on hardware.

# For you

For you runs on the device. It reads local play history, favourites, playlists, search history and explicit language and genre choices. Pause History removes personal sections and skips all personal fetch. The taste snapshot uses a 14-day half-life decay. It also builds local co-occurring artist edges from playlists and sessions, song transitions from played sequences, forgotten-favourite flags (heavy listening older than 30 days with under 20% of that time in the last 30 days), day-part listening shares and a weekend share.

The ranker has 16 normalized features, including session transition, co-artist similarity and forgotten favourite. New rankers start with zero weights so the first skip can lower a score even for an otherwise strong match. Existing 16-feature learned weights stay intact. The correction reaches full strength after eight samples. Its state and quality counters are stored in `recommendation_state.json`. States from the older 13-feature layout are ignored and the ranker retrains. Ranking uses diversity-aware selection (artist, genre, language and album repeats are penalized), continuity sections follow their seed instead of a forced novelty quota, and measured quality tunes exploration: a high skip rate lowers the novelty bonus and favours familiar picks.

Home combines locally inferred genres with cached Wikidata genre labels, clusters artists into Daily Mixes (including playable local tracks) and balances taste coverage with artist diversity. A bounded on-device bandit learns which discovery sources work in each cluster from attributed Home plays. Clearing stats resets its state.

Home, Mood stations and For you now share cached Wikidata artist genres and honour the listener's Adventure level, preferred languages and the high-skip-rate brake (at least 6 measured plays and skip rate >= 0.45 lowers exploration and calibration pressure in favour of familiar picks). Mood stations rank through `CalibratedReranker` with rotation memory and `lambdaCal = 0` so picks stay aligned to the chosen mood rather than global genre share; `Mood.Sleep` excludes heavier rock subgenres instead of bare `rock`. Changing Adventure level, preferred languages or preferred genres clears the mood cache and refreshes Home picks alongside For you. `UnifiedRecsysTest` covers these paths deterministically offline.

One recommended play has one terminal outcome. The play tracker can insert a row at 10 seconds with an early-skip label while listening continues. The app ignores that label, and a track context moves once to Skipped or Completed, so one play never counts as both. Repeat counts at most once after a completion and never after a skip. "Not for me" hides the track through the existing hidden-track list. Old version 1 backups without adventure or language and genre fields still restore. Home and For you can show a provisional row after ten seconds of actual listening or a favourite. The row uses existing candidates without a dedicated network request. Skips remove the item and a later positive listen can release its 24-hour cooldown. For you loads on demand, shares provider calls across sections and refreshes stale rows progressively. Cache reuse lasts up to one hour within the day. Clearing stats resets the ranker and cached sections.

Home and For you rotate distinct artist seeds. Up to 240 tracks completed substantially on multiple days in the past year provide a slower taste signal alongside the recent window. The ranker uses per-artist and per-genre time preferences, and unfamiliar-artist feedback adjusts exploration by section. Visible recommendations and queued radio tracks have separate local fingerprint histories of up to 1,200 each. Their influence expires after 28 and 14 days respectively. Pause history bypasses rotation memory and clearing stats removes it.

Radio checks up to four pages within eight seconds when a full fresh batch is unavailable. It retains usable results if later pages fail and stops on token cycles. Recommendation play counters start on playback, including subsequent queued tracks. Fresh Releases now matches both favourited artists and top-played artists queried by its request (when history is not paused). Discovery shelves exclude low-quality spam tags, separate relevance from soft exposure/recency penalties, relax novelty quota then staleness then artist caps on scarce pools, and stop rather than padding with non-positive relevance candidates; history shelves (`OnRepeat`, `Rediscover`, `HiddenGems`, local `LateNight`) keep the listener's own tracks. No device or listener study has established a retention or quality advantage.

`SmartRecommendationEvalTest` is a deterministic offline evaluation on a fixed sample history. It ranks the same candidate pool with a generic cold snapshot and with the learned snapshot, passes the outcomes through the real outcome tracker and quality counters, and writes skip rate, completion rate and artist diversity to `shared/build/reports/recommendation-eval.txt`. Outcomes are simulated (liked tracks complete, off-taste tracks early-skip), so the numbers show ranking quality on that sample, not real-listener results.

For you keeps its shelves, Adventure level and feedback controls. The section shortcut chips, repetitive captions and in-feed quality panel are hidden. Recommendation quality remains available in listening stats.

# Side B

Any playable track's options menu includes "Start Side B" without adding a main navigation tab. Listeners pick a closing track from Library, Recent or Search without interrupting playback, edit the ordered middle tracks (move up/down or remove) with pinned exact endpoints, and view track count, known duration and connection notes. The planner runs deterministically in `shared` with bounded beam search using shared artists, cached genre/similar-artist edges, related-track edges and (when history is active) local co-occurrence, transitions and rotation; it never claims acoustic similarity, BPM or musical key. Online enrichment runs at most two bounded, cancellable related-track requests (`4.5s` timeout) when held candidates fall short, and manual edits cancel pending enrichment. Saving uses `uniquePlaylistName` plus the existing `saveQueueAsPlaylist` path so saving twice never overwrites another playlist. Explicit Play pins the exact queue against autoplay in `AutoplayCoordinator` without changing global autoplay, shuffle or repeat settings; the sheet explains what active shuffle or repeat will do.

# Appearance and sharing

Accent colour offers twelve swatches and custom six-digit hex input. The lyrics card editor previews one to eight nonblank source lines from a selected position. PNG export fits wrapped text to the available area.

Listener counts remain optional. Profile sharing starts checked for new profiles and can be switched off independently before enabling counts. Existing profiles already reporting anonymously keep that setting.

# Lyrics translation

LyricsPlus and lyrics.ovh back up LRCLIB when no usable match is available. Translation requires a local opt-in and a visible lyrics view in the foreground. Requests are bounded and cancelled when the view closes. Translation uses a Google web endpoint with no availability guarantee. Provider failures preserve the original lines and timing. Clearing the cache also invalidates pending writes.
