# Karte: convoy app starter (iPhone + CarPlay, Android + Android Auto)

The app is called **Karte**. The app id the stores know is `com.mekinial.karte` on both phones.

## How it's laid out

| Folder | What it is | Built with |
| --- | --- | --- |
| `shared/` | Logic used by both apps: meets and RSVPs, route maths, the split check, the live and fake convoys | Kotlin Multiplatform |
| `ios/` | iPhone app (SwiftUI) and CarPlay screen | Swift, Xcode (Mac only) |
| `app/` | Android app (Jetpack Compose) and Android Auto screen | Kotlin, Android Studio |
| `.github/workflows/build.yml` | Builds and tests both apps on GitHub on every push | GitHub Actions |

## What's in it

- **Meets:** a list of upcoming meets, and a page for each with the route, who is going, a
  car cap, RSVP (Going / Maybe / Can't make it), Waze or Google Maps to the meeting point,
  and, for the organiser, an Invite button that shares the meet's private `karte://meet/<id>?t=<token>`
  link (meets are invite-link only: see docs/BACKEND.md).
  Organisers can create a meet (name, day and time, start, a stop, finish, car limit, notes).
- **Convoy screen:** a map of the convoy (your car in blue, cut-off cars in red, cars that
  lost signal in grey), a green or red banner saying whether the convoy is together, how far
  you are from the finish, buttons for Need fuel, Need a stop, Pulled over, **Open in Waze** and
  **Open in Google Maps**. Your own car follows the phone's GPS when you are on the route.
- **Arrival:** cars that reach the finish are counted as arrived, not cut off.
- **Live convoy, ready for a backend** (`shared/.../LiveConvoy.kt`): see `docs/BACKEND.md`.
- **Car screens (CarPlay and Android Auto):** the road ahead of your own car on a 3D map with the
  convoy on it, turn-by-turn directions on the car's own turn card, whether the convoy is together, and
  one **Report** button. **Maps** hands the drive to Waze or Google Maps instead. A pop-up says when the convoy splits.
- **Lock screen:** the next turn and how the convoy is doing during a drive, and a widget with your next meet.
- **Split check** (`shared/.../Convoy.kt`): the convoy counts as split when any car is
  more than 600 m behind the car in front. Tests are in `shared/src/commonTest`.
- **Fake convoy** (`shared/.../ConvoySimulator.kt`): the cars of whoever is going drive the meet route in
  Singapore at 4x speed; one gets stuck at lights every two minutes.

## Run the iPhone and CarPlay app (needs a Mac)

1. Install Xcode, Java 17 and XcodeGen (`brew install xcodegen`).
2. From this folder: `./gradlew :shared:assembleSharedDebugXCFramework`
3. `cd ios && xcodegen generate && open Karte.xcodeproj`
4. Run on an iPhone simulator. For the car screen: in the Simulator, I/O > External
   Displays > CarPlay.
5. On a real iPhone you need an Apple developer account ($99 a year). On a real car,
   CarPlay also needs Apple to approve the CarPlay navigation permission
   (`com.apple.developer.carplay-maps`).

## Run the Android and Android Auto app

1. Install [Android Studio](https://developer.android.com/studio) and open this folder.
2. Run the `app` configuration on an emulator or an Android phone.
3. For the car screen, install the Android Auto Desktop Head Unit from the SDK Manager
   (SDK Tools), turn on developer mode in the Android Auto app, start the head unit
   server, then run `desktop-head-unit` from the SDK's `extras/google/auto` folder.

## Convoy flow (v1)

- **Gathering:** a convoy started from a meet waits at the meeting point and counts cars in ("4 of 6 here"). Your phone checks you in when GPS puts you within 150 m. It sets off when everyone is there, or when someone taps Set off now.
- **Split rule:** the convoy splits when a gap is over 600 m or would take over 90 s to close. The leader gets a "slow down or pull over" prompt on the phone, and a heads-up on Android Auto and CarPlay.
- **Quick calls:** Need fuel, Need a stop, Pulled over (phone and car screens).
- **Hand-off:** Waze goes to the next stop (it takes one place). Google Maps goes through every stop still ahead, then the finish.
- **End convoy** stops the convoy and switches location off. The meet page says when location is shared.
- **QR code** on the meet page opens the meet when scanned.
- **Organisers** can edit a meet's time, car limit and notes, or cancel it.
- **Add to calendar** from the meet page (the phone's own calendar screen; no calendar permission).
- **Reminders** an hour before meets you're going to, set on the phone itself (no push service). Changing your answer or a cancelled meet removes them.

## Backend (live)

Meets, RSVPs and live convoys run on Supabase (`docs/BACKEND.md`). Each phone signs in as a guest and asks for a name and car the first time. Meets you create are shared with everyone using the app, and **Start convoy** on a shared meet joins a live convoy with the other drivers who are going. The three sample meets stay as **practice** meets with a simulated convoy, and are all you see offline.

## Not in it yet

- Apple and Google sign-in (guest accounts for now)
- Searching for any place when creating a meet (organisers pick from a short list for now)
- Road routes from a production routing service (new meets use OSRM's free demo server, see `RoadRoutes.kt`)
- A production server for turn-by-turn directions (they use FOSSGIS's free Valhalla server for now, see `docs/DESIGN.md`)
- Location sharing with the screen off
- A check of OpenFreeMap's terms for an app with many drivers, or self-hosted tiles (see `docs/DESIGN.md`)
- A designer's pass on the logo (the current one is drawn in code: `docs/brand/make-logo.ps1`)

## Licence

Titles are set in Instrument Sans (SIL Open Font License 1.1, `docs/licences/InstrumentSans-OFL.txt`). Android's icons `ic_k_*` are from Google's Material Symbols (Apache License 2.0), except the police light and the accident star.

Karte is free software under the **GNU Affero General Public License v3.0** (see `LICENSE`). You may use, change and share it, but if you run a changed version as a service for others, you must publish your changes under the same licence.

The Supabase address and key in `shared/.../core/Cloud.kt` are the project's *publishable* key, which ships inside the app by design. The data is protected by the database's access rules (`supabase/`), not by keeping that key secret.
