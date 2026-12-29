# Orphic playback

The playback service owns network recovery, queue checkpoints and the sleep timer.
Queue restoration starts paused. Pause History disables checkpoints and removes the saved queue.
Only exact provider IDs can use completed downloads. Provider playback and disk cache permissions remain separate.

The release targets for startup time, playback success, crash rate and background requests still require device testing.
