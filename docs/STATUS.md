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

Before release, check real headset routing, network handoffs, interrupted playback and sample continuity on hardware.
