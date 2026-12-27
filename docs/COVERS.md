# Covers

Treat the artwork as the most distinctive element of each screen. Neutral graphite, warm white and a limited lime accent keep the hierarchy consistent across very different images. Outfit carries titles and controls. Pixelify Sans and the original note identify Orphic.

## Design decisions

- Keep the mini-player near the navigation, with a single moving selection and a low-contrast rim. [Apple’s tab bar guidance](https://developer.apple.com/design/human-interface-guidelines/tab-bars) and [materials guidance](https://developer.apple.com/design/human-interface-guidelines/materials) informed this separation. Compose uses translucent fills and a border without sampling the entire scene.
- Give queue, playback tools and lyric reading predictable homes. [Spotify’s queue and listening controls](https://newsroom.spotify.com/2025-05-07/experience-a-new-dimension-of-music-discovery-with-more-controls-and-enhanced-tools/) show the value of keeping frequent actions close to the current song.
- Follow [Android’s Compose animation guidance](https://developer.android.com/develop/ui/compose/animation/quick-guide) for draw-phase transforms. Respect motion preferences and avoid looping decorative animation. Performance remains to be measured.

## Pixel motion

I reviewed the local YumaPlayer checkout at 420ff4b, particularly AppSplashState, SplashOverlay, SnowBackground and FullPlayerCoverKinematics. Its launch motif carries into its screens. Orphic uses an original short pair of travelling pixel waves around its own note and a small, five-column playing indicator. The indicator conveys playback state, never measured loudness. The cold opening overlays the mounted interface, accepts a tap to skip and avoids replay on resume or rotation. Reduced motion and battery saver bypass it. No Yuma code or assets are used.
