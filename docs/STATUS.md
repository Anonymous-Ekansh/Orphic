# Orphic playback

The playback service owns network recovery, queue checkpoints and the sleep timer.
Queue restoration starts paused. Pause History disables checkpoints and removes the saved queue.
Only exact provider IDs can use completed downloads. Provider playback and disk cache permissions remain separate.

The release targets for startup time, playback success, crash rate and background requests still require device testing.

Sound settings follow the Android output. Profiles remain local to the installation and are separate from library backups.
Import headphone corrections from an AutoEq ParametricEQ text file with a preamp and up to ten peak or shelf filters.
The processor supports mono and stereo PCM16. Normalization depends on available source loudness metadata.
Crossfade is off by default. Compatible tracks use Media3 gapless playback. Overlap requires a ready second decoder and is disabled for video, repeat-one and end-of-track sleep.
Bluetooth resume is opt-in and requires Android to expose a stable headset address and confirm the audio route.

Android Auto shares the Media3 session with the phone. The browse tree and voice search use the saved library. The dashboard gets opaque row IDs. Playback rechecks each selected row before building the queue.
Local FLAC, ADTS AAC and AAC in M4A use the platform decoders. Format preferences apply to provider offerings only. Gapless playback depends on compatible output, available data and correct encoder delay and padding metadata. Raw AAC may lack that timing information.

An API 32 emulator exercised the platform media browser with a four-track calibration playlist at 48 kHz. Two consecutive FLAC tracks, AAC in M4A and raw ADTS AAC used a single AudioTrack with no reported underruns or rebuffering.

Before release, check a physical Android Auto host, real headset routing, network handoffs, interrupted playback and sample continuity on hardware.

# For you

For you runs on the device. It reads local play history, favourites, playlists, search history and explicit language and genre choices. Pause History removes personal sections and skips all personal fetch. The taste snapshot uses a 14-day half-life decay. It also builds local co-occurring artist edges from playlists and sessions, song transitions from played sequences, forgotten-favourite flags (heavy listening older than 30 days with under 20% of that time in the last 30 days), day-part listening shares and a weekend share.

The ranker has 16 normalized features, including session transition, co-artist similarity and forgotten favourite. It starts after eight labelled outcomes and only reorders rule-based scores. Its state and quality counters are stored in `recommendation_state.json`. States from the older 13-feature layout are ignored and the ranker retrains. Ranking uses diversity-aware selection (artist, genre, language and album repeats are penalized), continuity sections follow their seed instead of a forced novelty quota, and measured quality tunes exploration: a high skip rate lowers the novelty bonus and favours familiar picks.

One recommended play has one terminal outcome. The play tracker can insert a row at 10 seconds with an early-skip label while listening continues. The app ignores that label, and a track context moves once to Skipped or Completed, so one play never counts as both. Repeat counts at most once after a completion and never after a skip. "Not for me" hides the track through the existing hidden-track list. Old version 1 backups without adventure or language and genre fields still restore. Cached sections are stored in `for_you_cache.json` and stay for the current day or until refresh.

`SmartRecommendationEvalTest` is a deterministic offline evaluation on a fixed sample history. It ranks the same candidate pool with a generic cold snapshot and with the learned snapshot, passes the outcomes through the real outcome tracker and quality counters, and writes skip rate, completion rate and artist diversity to `shared/build/reports/recommendation-eval.txt`. Outcomes are simulated (liked tracks complete, off-taste tracks early-skip), so the numbers show ranking quality on that sample, not real-listener results.

