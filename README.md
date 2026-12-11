# Regroup: convoy app starter (iPhone + CarPlay, Android + Android Auto)

"Regroup" is a working name only. Pick the real name before launch, and change the
`com.example.regroup` app id on both platforms (the stores refuse `com.example.*`).

## How it's laid out

| Folder | What it is | Built with |
| --- | --- | --- |
| `shared/` | Convoy logic used by both apps: route maths, the regroup check, the fake convoy | Kotlin Multiplatform |
| `ios/` | iPhone app (SwiftUI) and CarPlay screen | Swift, Xcode (Mac only) |
| `app/` | Android app (Jetpack Compose) and Android Auto screen | Kotlin, Android Studio |
| `.github/workflows/build.yml` | Builds and tests both apps on GitHub on every push | GitHub Actions |

## What's in it

- **Phone screens:** a map of the convoy, a green or red banner saying whether the convoy
  is together, buttons for Regroup, Need fuel, Need a stop, **Open in Waze** and
  **Open in Google Maps**.
- **Car screens (CarPlay and Android Auto):** the convoy drawn on the dashboard (leader at
  the top, cut-off cars in red), the regroup status, and Regroup, Fuel and **Maps** buttons.
  Maps hands the drive to Waze or Google Maps. CarPlay also pops up an alert when the
  convoy splits.
- **Regroup check** (`shared/.../Convoy.kt`): the convoy counts as split when any car is
  more than 600 m behind the car in front. Tests are in `shared/src/commonTest`.
- **Fake convoy** (`shared/.../ConvoySimulator.kt`): five cars drive a demo route in
  Singapore at 4x speed; one gets stuck at lights every two minutes.

## Run the iPhone and CarPlay app (needs a Mac)

1. Install Xcode, Java 17 and XcodeGen (`brew install xcodegen`).
2. From this folder: `./gradlew :shared:assembleSharedDebugXCFramework`
3. `cd ios && xcodegen generate && open Regroup.xcodeproj`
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

## Not in it yet

- Real locations and a backend (one live channel per convoy)
- Accounts, meet pages, RSVPs, check-in
- App icons
