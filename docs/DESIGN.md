# Design

## Look

The look is called **Deep Pine**: pine and ivory, quiet surfaces, and colour kept for the convoy.

- **Everything that isn't the convoy is quiet.** Paper and white by day, near-black pine at night. The main
  button is pine by day and ivory at night; the others have a thin line round them. The map is drawn in
  greyed greens, so the convoy's line, the cars and the directions are the only strong colours on it.
- **Only trouble fills a panel.** Together, gathering and ended are a dot in their colour on a plain panel;
  red covers the whole panel only when someone is cut off (or a car stops suddenly ahead). Reports, cameras
  and slow cars are amber.
- **Hairlines, not shadows.** Cards and panels have a thin line and 20 dp corners, what you tap 12 dp. Only
  what floats over the map has a small shadow.
- **Two fonts.** Titles are in Instrument Sans SemiBold; everything read while driving is in the phone's own
  font, with figures that keep their width as they change (`Glance` in Theme.kt).
- **Drawn icons, no emoji.** Emoji look different on every phone. `KarteIcon` (shared) names each one once:
  Android draws it from `res/drawable/ic_k_*`, the iPhone and CarPlay with the system's symbols. The same icon
  is on the map pin, the button, the warning and the car screen. Pins are pine for places, amber for what to
  watch out for. (CarPlay's top bar can't colour its words, so there the status keeps a 🔵 🟢 🔴 dot.)
- **Colours have fixed meanings** on every screen, phone and car:
  green = together / go, amber = watch the gap / maybe, red = someone's cut off, blue = you
  (and gathering), grey = ended or no signal. Amber is never used for plain selection.
- **Never colour alone**: about 1 in 12 men can't tell red from green, so a car's ring is also thick
  when it's cut off and dashed when it has no signal or hasn't arrived. White text on a colour has at
  least 4.5:1 contrast.
- **Dark mode follows the phone**. Many meets happen at night, so the dark theme
  is a first-class look, not an afterthought, and the map switches to a dark style too.
- Colours live in one place per platform: `app/.../Theme.kt` (Android) and `ios/Karte/Brand.swift`
  (iPhone). Shared bits (date tile, tags, driver initials, route timeline) are in
  `app/.../DesignBits.kt` and `Brand.swift`.
- **Thumb reach**: the main action of each screen (Start convoy, Set off, Create meet) sits at the bottom. On the meet page, Start convoy and Invite are pinned there on both phones.
- **One main action per screen**: Waze and Google Maps are a quiet link line ("To the start:" on the meet page, "Or open in" in the convoy), never buttons beside the main action.
- **Meet page order**: your answer (Going / Maybe / Can't, Add to calendar), then the route, then who's going. The QR code is one tap away (Show QR code), not taking up the page. Under it the organiser has a quiet "Make a new invite link", behind a confirm dialog, for a link shared too widely.
- **Convoy screen = sat-nav**: full-screen 3D map, status floating on top, controls in a bottom panel. Sideways (landscape, as in many car mounts) the controls move to a panel down the left and the quick calls go two by two, so the map keeps the full height.
- **Sideways and dark**: both phones work sideways; lists and forms keep a readable width (640 dp at most on Android). Dark mode follows the phone, including a switch while the app is open.

## While driving: one thing at a time

A driver has a second or two to look, so the driving screen says as little as it can.

- **One note.** Everything worth saying goes into one list, most urgent first (`DriveNotes` in shared):
  a sudden stop, a car stopped ahead, what another driver just said, a report or camera within 1 km,
  "catch up" or "slow down", then reports and cameras further off. The phone shows the first, with
  "+2 more" to open the rest. What a driver says ("Need fuel") shows for 20 seconds.
- **Spoken warnings.** Each new note is also said aloud ("Aisha stopped suddenly, 800 metres ahead"),
  over your music, which gets quieter meanwhile. On unless you turn off "Spoken warnings"; the choice is kept.
  One that goes and soon comes back isn't said again: a minute for a split, three for the rest
  (`NoteAnnouncer`).
- **Your place.** With everyone together the banner reads "3rd of 6 · Aisha 300 m ahead · Dev 1.2 km
  behind". Cars out of signal aren't counted.
- **Steady numbers.** Gaps are rounded to 50 m and 10 seconds. The time uses the faster of the two
  cars, so slowing for a light doesn't turn a small gap into a big one, and there's no time when both
  are crawling.
- **Large text**: above about 1.25× the report choices go two by two and the quick calls make way for
  them, so the map stays in view.

## One call at the meeting point

Whoever leads can say "Leaving in 5 min", which also gives the time on the clock, as it is still in the
list minutes later. Everyone else can say "Running late" until they're checked in (`GatherCall`). It is
on the phones and both car screens.

## Car screens (Android Auto and CarPlay)

Laid out as in Waze, so there's nothing to learn, and the same on both:

- **The map follows your own car**, low on the screen with the road ahead above it, closer in town and
  further out at speed (`MapMotion.followMe`). A button switches to the whole convoy and back. If
  you're only watching, it always shows everyone.
- **Navigate** starts Karte's own directions on the car's own turn card and arrival bar
  (`CarTurns`, `CarPlayDirections`), and behind the wheel in cars that show turns there. **Maps** still
  hands over to Waze or Google Maps; when one of those starts navigating, Karte's directions stop.
  Directions stay on until the last screen showing them closes, the phone's or the car's.
- **One Report button** opens big pictures, one tap each (`CarCall`: police, hazard, accident,
  roadworks, pulled over, need fuel, need a break). It closes by itself after 15 seconds, and at once
  when a car ahead stops suddenly.
- **How the convoy is doing is always in view**: the card's colour (blue gathering, green together, red
  cut off), and in words on the card or arrival bar (Android Auto) or a button in the top bar that says
  more when tapped (CarPlay).
- **Start convoy** is on the car screen from three hours before your next meet.

Android Auto allows four buttons at the top and CarPlay four on the map, so a new one has to replace one.
On cars before car API level 5, Android Auto can't show the convoy beside the turn card, so there the
turn is words on the convoy's card. When only a distance has changed, that card redraws at most every
5 seconds (2 with directions).

Pop-ups use the same queue (`CarAlerts`): the phone's notes, each once, one at a time. Those that are
over before their turn are dropped; only a sudden stop doesn't wait. Android Auto shows a proper alert
on cars that support it (car API level 5) and a short message on older ones. With another app on the
car's screen, CarPlay shows them as a banner.

With no convoy started, the car shows "No convoy running" and the route of your next meet, with
directions to its meeting point (`CarIdle`). Without a next meet it offers a practice drive. A
finished convoy makes way after a minute. The practice convoy never shows, speaks or shares by itself:
made-up warnings have no place in a real car. Both screens follow one source, `CarIdle.state`, which
also listens to your meets, so an answer on the phone shows in the car at once.

`ConvoyNavScreenTest` runs the Android Auto screen without a car. In a debug build
`CarMapPreviewActivity` draws the car's map to a picture. Neither replaces a look in a real car.

On an iPhone, GitHub's Mac tries to photograph the simulator's CarPlay screen
(`.github/scripts/carplay-pictures.sh`).

## Lock screen

Anyone can read a locked phone, so it never names another driver or says where one is (`Glance`,
`ConvoyState.lockLine`).

- **During a convoy**: the next turn, and "Together · 3rd of 6" or "1 car cut off". On Android it's the
  notification the location needs anyway: no sound, but not a "silent" one, as many phones leave those
  off the lock screen; Android 16 and later also show it beside the clock. On iPhone it's a Live
  Activity, also in the Dynamic Island (`ConvoyLive`). iOS only lets it appear while Karte is open, so
  after Start convoy in the car it comes when you next open the app.
- **Before one**: a widget with your next meet. On iPhone for the lock and home screen
  (`ios/KarteWidgets`); on Android for the home screen, and the lock screen on phones that take widgets
  there. Android's shows the running convoy too; iOS updates widgets too rarely for that.

## With no signal

The phone keeps your name, car and next ten meets from when it was last online (`SavedMeets`), so a
basement car park doesn't hide where to meet. They're marked as saved, and answering or starting the
convoy waits for a connection. A real meet is never turned into a simulated convoy. A route is drawn
as a plain line until its map picture can load.

## Logo

A K whose leg is a road coming towards you, in ivory on deep pine. The road's three dashes are the
convoy: three cars in line. `docs/brand/make-logo.ps1` draws it and writes every copy (SVG master, Android
icon and notification icon, iPhone 1024 px icon), so they never drift apart. Change the shapes there and run it again.

## 3D maps

Both phones draw the same map: MapLibre Native (open source, BSD) with OpenFreeMap's tiles in
Karte's own "Karte Day" and "Karte Night" styles, 3D buildings from the style (`building-3d`).
Free, no key, no account. The style files live once, in `app/src/main/assets/map`; the iPhone app
copies them in when it is built (`ios/project.yml`). Android: `RoadMap3D.kt`, `RoutePreview.kt`,
`RouteShaper.kt`. iPhone: `ConvoyMap.swift`, `MapPieces.swift`, `RouteShaperView.swift`.

The camera follows the middle of the convoy, tilted 60° and turned to face the way it drives.
After you pan or pinch, it leaves the camera alone for 15 seconds.

Cars are drawn from above in their own shape and paint colour (`CarIcons.kt`; iPhone
`CarLookView.swift` for the picker), turned the way they drive, on a ring in their status colour:
blue for you, green together, red cut off, grey out of signal. A driver picks the shape (sedan,
hatchback, SUV, coupe, convertible, wagon, pickup, van, motorbike) and colour in "Your name and car";
anything not picked is guessed from the car's name ("red Mazda MX-5": a red convertible, see
`CarLook.kt`). Nothing new is stored on the server: each phone keeps its own look and sends it to
the convoy as a "look" message when it joins and every two minutes. A car whose look hasn't arrived
is drawn in the shape its car name suggests, in grey; older apps ignore "look" messages. Watching
with directions but not driving in the convoy, you're a blue navigation arrow. The route line gets
bolder as you zoom in. Cars are drawn at 55% of their picture zoomed out, 72% at street level and
85% close up (`carScale`), so they don't cover the road or each other.

Made for people who drive for fun:
- **Kerbs on the corners.** Every bend still ahead (the road turning 45° or more within about 60 m;
  `Route.bends` in the shared code) gets red-and-white kerbs along the route's edges, as on a race
  track, so a twisty stretch shows from far off. The route previews on the meet list and meet page
  show them too, so you can see how twisty a drive is before you join.
- **Hills and valleys.** The styles shade the terrain (hillshade), so mountain and hill roads read as
  such. Elevation comes from the free public terrain tiles on AWS Open Data (Mapzen's Terrarium
  format, no key), loaded only up to zoom 12.
- **A car stopped up the road.** Every car already shares its speed, so when a convoy car ahead is
  stopped or crawling, the cars behind get a yellow note ("🐢 Aisha has stopped, 1.2 km ahead"), a
  buzz, and a pop-up on the car screen, before they come round a blind corner onto it. No traffic
  service is used (`SlowTraffic` in the shared code). Rules: under 20 km/h counts as slow; a car
  that braked from 80 km/h or more within 30 s counts after 8 s (longer than a hairpin), any other
  after 45 s (longer than most lights). You're told about anything 150 m to 2 minutes ahead at
  your speed (at least 3 km; about 6.7 km at 200 km/h), only while you're doing 30 km/h or more.
  The note says what is known, not "traffic": it may be a queue, a crash or a photo stop.
- **A sudden stop.** When a car brakes very hard to a near standstill, its own phone sends that at
  once (not with its next position), and the cars behind get a red note ("⚠️ Aisha stopped
  suddenly, 800 m ahead"), three buzzes, and a pop-up on the car screen that replaces any other.
  It takes about 2–3 s: one GPS fix and the network. Rules (`SuddenStopDetector`): the car was
  doing 50 km/h or more, is now under 10 km/h, and lost the speed at 3.5 m/s² (0.36 g) or more as the GPS reads it,
  compared with any GPS speed in the last 8 s. Braking hard for a corner or a hairpin doesn't end
  under 10 km/h, so spirited driving doesn't set it off; an ordinary stop at lights is about half
  that braking. It shows whatever your own speed, up to 2 minutes ahead at your speed (at least
  3 km), and goes once that car is doing 30 km/h again, or after 5 minutes. The phone's motion
  sensor isn't used: potholes, kerbs and a loose mount would set it off. Older apps ignore it.
- **Speed cameras.** Fixed cameras on the route, from OpenStreetMap (`SpeedCameras`), show as 📷
  pins, and a yellow note warns of the next one ("📷 Speed camera 400 m ahead · 90 km/h") from
  800 m away, or 25 s at your speed if that's further (about 1.4 km at 200 km/h). Only cameras within
  25 m of the route count, and cameras within 150 m of each other (a pair, one per carriageway) show
  as one. Mobile cameras aren't in OpenStreetMap, and a camera facing the other way may still show.
- **The speed limit** where you are, as the road sign it is, in the bottom left of the map with your own
  speed beside it; the speed turns red from 3 km/h over (`SpeedSign`). No sound: a convoy at the limit
  would never hear the end of it. From OpenStreetMap, matched to the route road by road by Valhalla
  (`RoadSections`), so an expressway and the street beside it aren't mixed up. It is hidden when the
  limit isn't mapped, more than 40 m off the route, and without GPS (a tunnel): a wrong limit is worse
  than none. Checked in December 2026: 95 to 100% of three routes across Singapore had a limit, 84% of
  KL to Genting, but only 8% of Ipoh to Cameron Highlands.
- **Petrol and rest stops ahead.** The next of each with its distance, under the distance to go ("Shell
  3.2 km", "R&R Pagoh 14.5 km", each with its icon); on Android Auto over the speed limit, on CarPlay when you tap the
  convoy's status. The next three are small pins on the map. A driver's "Need fuel" call names the first
  station both of you can still reach. Only places you can turn into (`RoadStops`): your side of a dual
  carriageway, and beside an expressway rather than on the street next to it. When unsure, it's left out.
- **Save map for offline** (a meet's page, under its route). Only when the driver taps it: the map 1.2 km
  either side of the route in full detail, day and night, plus the speed limits, cameras and stops
  (`OfflineRoute`, `RoadCache`, `OfflineMaps` on each phone). Johor Bahru to Desaru is 13 MB, of which
  half is lettering that's shared by every saved map. OpenFreeMap puts the week's version in each tile's
  address, so while a map is saved every map keeps to that version, or next week the phone would look for
  tiles it hasn't got. Deleted with "Remove", or a month after the drive. It works on Android Auto and
  CarPlay too. Not without a signal: the other cars' positions, and new turn-by-turn directions.

Map styles (Android): `app/src/main/assets/map/karte-day.json` and `karte-night.json`, made by
`node tools/map-style/build-styles.mjs` from OpenFreeMap's "Liberty" style with our Deep Pine palettes:
by day warm paper, white streets, grey-green main roads and quiet water; at night near-black pine with
grey roads, both with soft terrain shading. Railways and borders are hidden while driving. To change a colour, edit the palette in the script, run it, and commit
both files. Credits: Liberty (MIT, OpenFreeMap) from OSM Liberty / OSM Bright (code BSD 3-Clause,
design CC BY 4.0); map data © OpenStreetMap contributors (shown on the map); terrain: Mapzen, AWS
Open Data (shown on the map; sources include SRTM, GMTED, ETOPO1 and others).

Notes:
- Android uses MapLibre's **Vulkan** build. The OpenGL build crashed in the Android emulator's
  graphics driver; Vulkan works there and on nearly all phones from Android 8 up. Keep it at 13.3 or
  later: with 11.8 the app crashed a few seconds after a map left the screen, whenever Android cleaned
  up memory. After changing the version, open and leave the maps, then force a clean-up
  (`adb shell run-as com.mekinial.karte kill -10 <pid>`): the app must stay alive.
- OpenFreeMap needs no key, but before launch check its terms for the number of drivers expected,
  or host the same tiles yourself (it is open source). Keep the map credits visible: the app moves
  them above the bottom panel.
- Other options looked at: Mapbox (needs an account and a key, paid above a free tier), Google Maps
  3D (needs a Google Cloud account with billing), deck.gl (web only).

### What the map shows

- **Route progress:** road every car has passed is grey; the road ahead is bright green with white
  arrows; the stretch the convoy covers (last car to front car) is wider, green when together and
  amber when spread out.
- **Markers:** a pin for the meeting point, a pump for a fuel stop (its name says fuel, petrol, Shell, Esso…),
  a cup for other stops, a chequered flag for the finish. The shared code decides which (`routeMarkersFor` in `Convoy.kt`).
- **Cars:** a badge with the driver's initial in their colour, an arrowhead the way they drive
  (none while parked at the meeting point), and "lead" / "last" under the front and back cars.
  Cars glide between updates (about 1 s) instead of jumping.
- **Route previews** on each meet in the list and on the meet page. Android draws a still picture
  with MapLibre's snapshotter; where that comes back empty (the emulator) it uses a small map that
  can't be moved. iPhone always uses a small map that can't be moved (MKMapSnapshotter came
  back empty on the test iPhone).

## Turn-by-turn directions

"Navigate to …" on the convoy screen gives spoken turn-by-turn directions inside Karte, through
every stop still ahead to the finish. Waze and Google Maps stay one tap below it.

| | |
|---|---|
| Library | [Ferrostar](https://github.com/stadiamaps/ferrostar) 0.61.0 (BSD), core only, on both phones |
| Routes | Valhalla, at FOSSGIS's free public server (`valhalla1.openstreetmap.de`, no key) |
| Voice | the phone's own text-to-speech; road names are cut to their first language |
| Map | our own 3D maps: the directions are a blue line and the camera follows your car |

Notes:
- Ferrostar 0.61 needs Kotlin 2.3, compileSdk 37 and AGP 9 on Android, and Xcode 26 on iPhone.
  Keep the version the same in `gradle/libs.versions.toml` and `ios/project.yml`.
- Android directions use our own GPS provider in `TurnByTurn.kt` (a fix at most every 100 ms or 5 m),
  set up as Ferrostar's old built-in one was.
- A new route is asked for only when you've left the route altogether (more than 50 m from it).
  On a later part of the same route (a shortcut, or GPS jumping ahead), the route is kept, as before
  Ferrostar 0.61. While off the route the card says "Off route" and "Finding a new route…".
- The FOSSGIS server is a shared community service for light use. Before launch, run your own
  Valhalla (free software, needs a server) or use a hosted Valhalla API. Change `VALHALLA_URL` in
  `TurnByTurn.kt` and `valhallaURL` in `TurnByTurn.swift`.
- Valhalla also routes motorbikes (`motorcycle`) and bicycles (`bicycle`), if bike meets come later.
- Directions run only while the convoy screen is open; they stop when you leave it or the convoy ends.
- The directions card says what to do ("Turn left onto Raffles Avenue", from `TurnByTurnText.instruction`) and holds its own Mute and Exit buttons (Exit, not End, so it never reads like ending the convoy), so the bottom panel stays for the convoy: Waze / Google Maps, then the quick calls.
- Directions started away from a road (a big car park) say "Go to the start of the route" with the
  distance until you first reach it (`RouteStart`, shared). Only after that does leaving it mean "Off route".
- While directions are on, the convoy banner below the card shows only its headline ("1 car cut off").

## Battery, data and weak signal

- **Sending less:** `SendPacer` (shared) decides when your position goes to the convoy: every 2 s
  when the convoy is spread or a car has gone quiet, every 4 s when it's together, every 10 s
  while gathering, and a 20 s heartbeat when parked (a parked phone gets no new GPS fixes, so
  without it the others would see "signal lost"). Only a car that was under 10 km/h when its fixes
  stopped gets the heartbeat: one that was moving is in a tunnel, so it shows as "no signal", not as
  a car stopped at the tunnel entrance warning everyone behind. Moving 150 m always sends at once,
  and so does stopping, within 4 s. In a convoy of more than 10 cars everyone sends a little less often
  (20 cars: every 6.7 s), because the backend cuts off a convoy that sends too much.
  Your own car still moves on your screen with every fix. A minute of driving sends about 15 updates, not 60.
- **Every car where it should be by now:** the others' positions are up to several seconds old and yours
  is fresh, about 100 m apart at 80 km/h. So each car carries on at its last speed for up to 8 s
  (`LiveConvoy.byNow`); without it your place in the convoy was wrong a fifth of the time. A car driving
  back along the route is carried on that way. The map takes such a car's pace from its speed (`Car.pace`).
- **A split has a margin:** it starts at 600 m (or 90 s) and is over at three quarters of that
  (`GapDetector.REJOIN`), so a car hovering around the limit doesn't flick the banner red and green.
  A split is remembered by the cars in front of it and behind it, not by one car.
- **Every fix counts while sharing:** neither phone filters fixes by distance on the road. With a 5 m
  filter the last metres of braking were never seen, so a sudden stop could be missed and a car at a long
  red light looked lost. A car standing still doesn't wander with the GPS (within 10 m).
- **No signal** shows after 8 s and two failures without anything getting through, not for one lost position; a call
  of yours that's waiting to go out shows at once.
- **Real-road checks** (`ReliabilityTest`):
  - Fixes rougher than 75 m or older than 15 s are dropped (`GpsFix`), and the speed is the GPS's
    own, so a jump between tall buildings doesn't read as a burst of speed and then a sudden stop.
    On Android, mast fixes are dropped while the GPS works.
  - A car on a detour keeps sharing (up to 20 km off the route) and is drawn where it is, "off route".
  - A driver who leaves tells the others (a "left" message), so they aren't shown as lost all drive.
  - "Last heard from" is this phone's clock when a position arrives, so a phone with a wrong clock
    isn't shown as lost; a position arriving after a newer one is dropped.
  - Sharing stops by itself 15 min after you reach the finish; for the organiser (whose End ends it
    for everyone), 10 min after every car has arrived. A failed organiser End keeps being retried.
  - While in a convoy the sign-in is refreshed before it runs out, since Android stops the library's
    own refresh in the background and the server cuts the channel off when the token expires.
- **GPS rate:** the phone asks for a fix every second on the road (with one every 2 s, emergency stops were missed) and every
  5 s, coarser, while gathering or stopped.
- **No signal:** cars stay where they were last seen, and a grey note under the status banner says
  so. Quick calls made offline wait and go out in order when the signal is back. The note also
  shows when every other car (two or more) goes quiet at once, which is almost always your signal.

## Map badges at the meeting point

Cars within 15 m of the car ahead are drawn under it, so a car park full of cars shows one badge
labelled "Aisha (leader) +4", not a pile of rings. Your own car, and any car cut off or out of
signal, is always drawn.

## First open

A new driver sees a welcome screen (what Karte does, in three lines) with their name and car on
the same page, instead of a bare name prompt over the meet list.
Under "Let's go", "Already have an account? Get it back" brings back an account from another phone.

## Keep my account

No sign-up to start; an email is optional. In the profile sheet (Change, next to your name),
"Keep my account" links an email with a 6-digit code (no password), and the sheet then reads
"Linked to k•••@example.com". "Get it back" warns first what the account now on the phone leaves
behind. Both phones use the same words, checks and error messages (`AccountLink.kt` in shared).
The app never nags about it.

## Release build

Release builds shrink the code (R8, rules in `app/proguard-rules.pro`) and drop unused resources,
other languages and chips no Android 8+ phone uses. One phone's download is about 20 MB (the debug
build was 31 MB). Turn-by-turn directions, the map and sign-in were checked on the shrunk build.

## The convoy map keeps everyone in view

The map looks at the point halfway between the front and the back car, and zooms out (and flattens a
little) as they spread apart, so a car that falls behind stays on screen instead of dropping off the
bottom. `ConvoyState.viewCenterMeters` and `viewSpanMeters` drive both phones' cameras.

## Quick calls you can feel and see

Fuel, Stop and Pulled over each carry an icon so they can be found without
reading. They are taller (64 dp / 52 pt), and after a tap the button turns green and reads "✓ Sent"
for two seconds, on top of the buzz, so a driver knows it went without looking twice.

## The end of the drive

Ending a convoy that set off shows a trip card: a headline ("Everyone made it to …"), distance,
time on the road, cars, and how often the convoy split. When everyone arrived, the banner has a green dot
and reads "Everyone made it". `TripRecorder` (shared) builds it from the convoy's states as they
happen; nothing extra is sent or stored.

## Police and hazard reports, for this convoy only

Under the quick calls, "Report police or a hazard" opens four choices: Police, Hazard,
Accident, Roadworks. A report goes to this convoy only (like a quick call), is pinned on the
route where the reporting car was, and the cars behind see an amber "Hazard 800 m ahead, reported
by Aisha" card with a buzz from 3 km out. The same thing reported twice nearby is one pin. Pins fade
after 45 minutes or once every car is 300 m past. We don't use Waze's reports: there is no public API
for them, and Waze's terms don't allow showing them in another app. In a practice drive, the leader reports a hazard 1.5 km ahead of you.

## Choosing places

"Meet at", "Stop on the way" and "Finish" in New meet open a sheet: search by name anywhere in the
world, with a few popular meeting places under it. `PlaceSearch` (shared) asks komoot's public Photon
server (OpenStreetMap data, no key), once per tap on Search and never while typing, as it's meant for
occasional use. Before launch, run your own Photon (open source) or use a hosted search; change
`PlaceSearch.baseUrl`. Petrol stations, cafés and the like carry their street in their name ("Shell,
Upper Thomson Road"), since the drivers coming see only the name.

## Scenic routes, for tour operators

By default a meet's route is the fastest road through the meeting point, the stops and the finish.
Under "Route" in New meet, a map shows that road. The organiser taps the map to add a pass-through
point ("go along the coast road"): the route is fetched again through it, and the line under the map
says "Scenic route through 2 points, 168.6 km". Tap a point again to remove it; "Undo point" and
"Fastest way" are there too. Up to 10 stops and pass-through points in all (the backend's limit).

"Load GPX file" takes a route planned elsewhere (route planners export GPX). The meet follows that
exact line, thinned to at most 1800 points without changing its shape, and gets a pass-through point
every 8 km or so, so turn-by-turn directions keep to it. If it starts more than 1 km from the meeting
point, the organiser is told.

Pass-through points are not stops: they aren't listed or announced, nobody checks in there. They're
kept in the meet's stops list with `"via": true`, so the table needed no new column (older app
versions read them as unnamed stops). In the convoy, Karte's own directions drive through the ones
still ahead (Ferrostar `VIA` waypoints, no "you have arrived"), and the Google Maps link carries the
stops plus an even spread of them (Google takes 9 waypoints). Waze takes only a destination, so on a
scenic route the convoy screen says "Karte and Google Maps follow it, Waze takes the fastest way."

## Trip recap picture

At the end of a drive, under the trip card: a small preview and "Share recap". It makes a
1080 × 1350 picture (the portrait shape social apps show uncropped): the meet's name and date, the
route drawn on a deep pine panel with the part the convoy drove in bright green, the headline, four
figures (distance, time, cars, splits) and "Driven together with Karte" with the app's three dots.
The share sheet gets the picture and one line of text. Every shared drive is a small advert for
Karte, which is the point. It is drawn by hand (Android Canvas, SwiftUI on iPhone) from TripRecap.kt,
so both phones match, it needs no network, and it has no map tiles (which would need their credit)
and no one's positions, only the meet's own route.

## Ending or leaving a convoy

One tap never ends a convoy from the phone screen. The organiser's button reads "End convoy" and asks
"End the convoy for everyone?" (End for everyone, in red / Keep driving). Everyone else's reads
"Leave convoy" and asks "Leave the convoy?" (Leave / Stay). A practice convoy reads "End practice"
(it stops the whole simulated drive, whoever taps it). The words live in `EndConvoyText`
(shared). The Android notification's button follows the same role but doesn't ask: a notification
can't ask without opening the app, and it is the way to stop sharing your location from anywhere.
The car screens have no End button, except in a practice drive.
