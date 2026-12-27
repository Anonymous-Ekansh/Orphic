# Orphic · After Hours

A rooftop record shop after dark. The skyline marks the entrance. Sleeves, grooves and type take over as you move into the collection. During playback the listener’s art fills the stage.

## Research and design choices

[Google’s expressive design study](https://design.google/library/expressive-material-design-google-research) found a particularly strong preference for expressive treatments among 18–24 year olds. Its caution about finding important actions matters here. Give the dominant action high contrast, and keep secondary controls where people can find them. [Spotify’s listening study](https://newsroom.spotify.com/2025-08-25/how-gen-z-powers-up-for-back-to-school-season-on-spotify/) describes younger listeners using music throughout their day. [Its discovery tools](https://newsroom.spotify.com/2026-01-28/music-discovery-features/) illustrate the role of mood and active choice. These are product studies. They inform the direction without establishing a universal preference.

- Use a deep ink field, soft white type, lavender secondary ink and the existing electric lime for selection, progress and primary actions. Keep Light and AMOLED. Reserve colour variation for covers and illustration.
- Set names, durations and controls in Outfit. Pixelify Sans carries navigation titles, section names and counts. Small square marks communicate position or activity.
- Use 18 dp page margins, 8 dp spacing increments and consistent 48 dp control targets. Anchor navigation to the bottom edge. Give cover images relatively square corners and use circles for transport.
- Home leads with a record and its sleeve. Search offers illustrated destinations and a direct query. Library is an index of real saved music. Credit and availability travel with tracks.
- One full-bleed player. Keep the title readable over variable artwork. The segmented rail shows elapsed time, never a fabricated waveform. Reserve movement for navigation, touch feedback and playback state. Respect reduced motion and battery saver.

## Artwork

The built-in image generator produced `core/designsystem/src/commonMain/composeResources/drawable/after_hours.png` for Orphic. Prompt follows.

> Create a single original landscape 2:1 wide panoramic pixel art illustration, edge to edge, no border, no typography, no lettering. A sublime midnight rooftop above a dense Japanese city seen from high up, a rare meteor streaking diagonally across the sky. On the RIGHT third a small perfectly readable silhouetted black cat seen from behind with distinctive acid lime headphones around its ears and gracefully curving tail, perched on a dark building ledge, looking over the blue-purple city at a luminous pale yellow thin crescent moon just right of centre. Black telephone wires and antenna at far right edge. Sky deep ink navy above, rich saturated cobalt blue and soft violet layered clouds with faint peach horizon band halfway down, pinprick stars. Moody cinematic immersive illustration like beautiful premium indie vinyl sleeve. Against detailed middle-distance skyscrapers punctuated with tiny warm apricot and cool lavender window lights and red rooftop beacons, clean clear silhouettes. Left top half quiet open sky for later UI. Foreground bottom deep near-black. Carefully art-directed handcrafted pixel clusters, visible intentional pixel steps as if original resolution 380x190px, deliberate selective highlights. No humans, no text, no interface, no logos, no instruments, no game HUD, no watermark, no collage.
