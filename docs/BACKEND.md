# Backend plan

The apps work today with no server: meets are sample data in `MeetStore`, and the other cars in a
convoy are simulated by `ConvoySimulator`. This note is what has to exist before real people can drive together.

## What's already built for it

- `ConvoyBackend` (shared/.../LiveConvoy.kt): the four calls a convoy needs. Publish my position,
  receive everyone's positions, send a message, receive messages.
- `LiveConvoy`: turns the stream of positions into the same `ConvoyState` the screens already
  draw. It snaps GPS onto the route and marks a phone that has been quiet for 45 seconds as
  "lost signal", so a tunnel doesn't set off a false regroup alert.
- `InMemoryConvoyBackend`: a stand-in that the tests use to run several phones against each other.

The step that's left is to write one class that implements `ConvoyBackend` against a real service. Then
the apps should create a `LiveConvoy` instead of calling `ConvoySimulator.startConvoy`.

## Suggested service: Supabase

Supabase fits this well (Postgres + auth + realtime in one place, with a free tier for testing).
Firebase would also work. The shape of the data is the same either way.

**Tables (Postgres)**

| Table | Columns | Notes |
|---|---|---|
| `profiles` | id (auth user), display_name, car | One per account |
| `meets` | id, title, organiser_id, starts_at, meeting_point, stops (json), destination, path (json), max_cars, notes, visibility | `visibility`: invite-only or club |
| `rsvps` | meet_id, user_id, status, car, updated_at | Unique per (meet, user). The car cap is enforced in a database function, not only in the app |
| `convoys` | id, meet_id, started_at, ended_at | One live drive per meet |

**Live positions: Realtime "broadcast", not tables.** Positions change every 2 seconds and
only matter while the drive is on, so send them over a broadcast channel named `convoy:<id>`.
Writing them to a table would add cost and keep a location history nobody needs.
Keep only the end-of-drive summary, if anything.

**Rules (row-level security)**
- Only people with an RSVP of "going" can join a convoy's channel.
- Only the organiser can edit or cancel a meet.
- Positions are never stored. Say so in the privacy policy and in the App Store and Google Play privacy labels.

**Accounts:** Sign in with Apple is required on iPhone if any other social login is offered.
Use Apple and Google sign-in, plus email codes as a fallback.

## Before turning it on

1. Create the project. This needs your account, so I haven't done it.
2. Replace `regroup://meet/<id>` with real links (`https://<your-domain>/m/<id>`) and set up
   Universal Links (iPhone) and App Links (Android), so invites work even before the app is installed.
3. Keep sharing location with the screen off: a foreground service on Android, and the background
   location mode on iPhone. Both stores review this closely, so the reason has to be clear in the app.
4. Map tiles: the Android phone map uses OpenStreetMap's free public tiles. That's fine for
   development but not allowed for a released app. Before release, switch to a tile provider
   (MapTiler, Stadia or similar, which have free tiers) or to Google Maps' SDK. The iPhone uses Apple Maps, which is free.
