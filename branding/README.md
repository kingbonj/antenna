# Antenna

The [1254 × 1254 master mark](antenna-mark.png) is the transparent ImageGen original. The [512 × 512 app icon](../app/src/main/ic_launcher-playstore.png) uses the mark over ink blue.

| Brand color | Hex |
| --- | --- |
| Ink blue | `#121A26` |
| Signal amber | `#FFAD55` |
| Ivory | `#FFF2D9` |

Android applies its adaptive launcher masks to the color and monochrome foregrounds. Legacy launchers use the flattened icon in each density. The Android TV banner pairs the mark with the Antenna name.

## YouTube Music category artwork

The two YouTube Music category illustrations use Android vector drawables. **My playlists** uses a cassette on teal and **Liked music** uses a vinyl record with a heart on plum. They ship in the APK and render offline. Individual channels and playlists can use their supplied thumbnails. [Cassette artwork](../app/src/main/res/drawable/cover_my_playlists.xml) · [Vinyl artwork](../app/src/main/res/drawable/cover_liked_music.xml) · [Library screenshot](../docs/screenshots/music-category-art.webp)

## Original launcher prompt

> Use case: logo-brand. Design a high-resolution transparent Android launcher foreground for Antenna, an internet radio app. Make a single clean modern symbol with a bold ivory capital A shaped like a broadcast antenna and one compact warm-amber radio arc on each side of its tip. Give the A a clear crossbar, a large open counter and subtly rounded stroke ends. The complete mark must work at 24 pixels and feel like a professionally exported flat two-color logo. Use opaque solid ivory #FFF2D9 and warm amber #FFAD55 for the shapes. Place the compact mark in the center of a square canvas with balanced empty space on all sides. Supply an actual transparent alpha channel with fully clear space between and outside the shapes, including the A's counter. Clean, smooth, antialiased edges with no halos, speckles, stray pixels, surface effects, texture, lighting, shadows, presentation backdrop, lettering beyond the abstract A, or additional design elements. The app supplies its own dark ink-blue background.
