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
- **Thumb reach**: the main action of each screen (Start convoy, Set off, Create meet) sits at the bottom. On the meet page, Start convoy and Invite are pinned there on both phones.
- **One main action per screen**: Waze and Google Maps are a quiet link line ("To the start:" on the meet page, "Or open in" in the convoy), never buttons beside the main action.
- **Meet page order**: your answer (Going / Maybe / Can't, Add to calendar), then the route, then who's going. The QR code is one tap away (Show QR code), not taking up the page.
- **Convoy screen = sat-nav**: full-screen 3D map, status floating on top, controls in a bottom panel. Sideways (landscape, as in many car mounts) the controls move to a panel down the left and the quick calls go two by two, so the map keeps the full height.
- **Sideways and dark**: both phones work sideways; lists and forms keep a readable width (640 dp at most on Android). Dark mode follows the phone, including a switch while the app is open.

## Logo

A road in perspective winding away, two cars together ahead and a third (amber) closer and catching
up: regrouping. `docs/brand/make-logo.ps1` draws it and writes every copy (SVG master, Android
icon, iPhone 1024 px icon), so they never drift apart. Change the shapes there and run it again.

## 3D maps

| | Android | iPhone |
|---|---|---|
| Library | MapLibre Native (open source, BSD) | Apple MapKit |
| Tiles | OpenFreeMap "positron" (quiet light) and "dark" | Apple's, `emphasis: .muted` |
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

### What the map shows

- **Route progress:** road every car has passed is grey; the road ahead is bright green with white
  arrows; the stretch the convoy covers (last car to front car) is wider, green when together and
  amber when spread out.
- **Markers:** 📍 meeting point, ⛽ fuel stop (a stop whose name says fuel, petrol, Shell, Esso…),
  ☕ other stops, 🏁 finish. The shared code decides which (`routeMarkersFor` in `Convoy.kt`).
- **Cars:** a badge with the driver's initial in their colour, an arrowhead the way they drive
  (none while parked at the meeting point), and "lead" / "last" under the front and back cars.
  Cars glide between updates (about 1 s) instead of jumping.
- **Route previews** on each meet in the list and on the meet page. Android draws a still picture
  with MapLibre's snapshotter; where that comes back empty (the emulator) it uses a small map that
  can't be moved. iPhone always uses a small map that can't be moved (MKMapSnapshotter came
  back empty on the test iPhone).

## Turn-by-turn directions

"Navigate to …" on the convoy screen gives spoken turn-by-turn directions inside Regroup, through
every stop still ahead to the finish. Waze and Google Maps stay one tap below it.

| | |
|---|---|
| Library | [Ferrostar](https://github.com/stadiamaps/ferrostar) 0.47.2 (BSD), core only, on both phones |
| Routes | Valhalla, at FOSSGIS's free public server (`valhalla1.openstreetmap.de`, no key) |
| Voice | the phone's own text-to-speech; road names are cut to their first language |
| Map | our own 3D maps: the directions are a blue line and the camera follows your car |

Notes:
- 0.47.2 is the newest Ferrostar that suits Kotlin 2.1 and compileSdk 35. Moving to a newer one
  means Kotlin 2.3, compileSdk 37 and AGP 9 for the Android app.
- Android pins kotlinx-datetime to `0.7.1-0.6.x-compat`: Ferrostar wants 0.7, Supabase still needs 0.6.
- The FOSSGIS server is a shared community service for light use. Before launch, run your own
  Valhalla (free software, needs a server) or use a hosted Valhalla API. Change `VALHALLA_URL` in
  `TurnByTurn.kt` and `valhallaURL` in `TurnByTurn.swift`.
- Valhalla also routes motorbikes (`motorcycle`) and bicycles (`bicycle`), if bike meets come later.
- Directions run only while the convoy screen is open; they stop when you leave it or the convoy ends.
- The directions card says what to do ("Turn left onto Raffles Avenue", from `TurnByTurnText.instruction`) and holds its own Mute and End buttons, so the bottom panel stays for the convoy: Waze / Google Maps, then the quick calls.
- While directions are on, the convoy banner below the card shows only its headline ("1 car cut off").
