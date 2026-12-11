# Design

## Look

- **Colours have fixed meanings** on every screen, phone and car:
  green = together / go, amber = watch the gap / maybe, red = someone's cut off, blue = you
  (and gathering), grey = ended or no signal. Amber is never used for plain selection.
- **Dark mode follows the phone**. Many meets happen at night, so the dark theme ("asphalt" greys)
  is a first-class look, not an afterthought, and the map switches to a dark style too.
- Colours live in one place per platform: `app/.../Theme.kt` (Android) and `ios/Regroup/Brand.swift`
  (iPhone). Shared bits (date tile, tags, driver initials, route timeline) are in
  `app/.../DesignBits.kt` and `Brand.swift`.
- **Thumb reach**: the main action of each screen (Start convoy, Set off, Waze) sits at the bottom.
- **Convoy screen = sat-nav**: full-screen 3D map, status floating on top, controls in a bottom panel.

## Logo

A road in perspective winding away, two cars together ahead and a third (amber) closer and catching
up: regrouping. `docs/brand/make-logo.ps1` draws it and writes every copy (SVG master, Android
icon, iPhone 1024 px icon), so they never drift apart. Change the shapes there and run it again.

## 3D maps

| | Android | iPhone |
|---|---|---|
| Library | MapLibre Native (open source, BSD) | Apple MapKit |
| Tiles | OpenFreeMap "liberty" (light) and "dark" | Apple's |
| 3D | buildings from the style; the dark style gets ours (`RoadMap3D.kt`) | `.realistic` elevation, Apple's 3D buildings |
| Cost / account | free, no key, no account | free with the app |

The camera follows the middle of the convoy, tilted 60° and turned to face the way it drives.
After you pan or pinch, Android leaves the camera alone for 15 seconds.

Notes:
- Android uses MapLibre's **Vulkan** build. The OpenGL build crashed in the Android emulator's
  graphics driver; Vulkan works there and on nearly all phones from Android 8 up.
- OpenFreeMap needs no key, but before launch check its terms for the number of drivers expected,
  or host the same tiles yourself (it is open source). Keep the map credits visible: the app moves
  them above the bottom panel.
- Other options looked at: Mapbox (needs an account and a key, paid above a free tier), Google Maps
  3D (needs a Google Cloud account with billing), deck.gl (web only).
