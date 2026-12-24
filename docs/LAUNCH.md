# Launch checklist

Things to sort out before Karte is in the app stores. Checked 12 December 2026.

## Must do

- [ ] **Directions service.** Turn-by-turn calls the public demo servers `router.project-osrm.org`
      (OSRM) and `valhalla1.openstreetmap.de` (Valhalla). These are run by volunteers for light use
      and are not meant for an app in the stores. Before launch: read their current usage policies,
      then either run our own Valhalla (open source; needs a small server) or use a routing provider
      with a free tier and a commercial licence. Update docs/PRIVACY.md to match.
- [ ] **Privacy policy online.** Both stores need a public web address. Free options: GitHub Pages
      from this repo, or a page on the app's own site later. Add a contact email that isn't a
      personal address (docs/PRIVACY.md has a placeholder).
- [ ] **Store accounts.** Google Play Console (one-off fee) and the Apple Developer Program (yearly
      fee), both in the owner's name. Needed before anything can be published.
- [ ] **App signing.** A release signing key for Android (kept out of this repo), and an Apple
      distribution certificate. The iPhone build on GitHub would need these as repository secrets.
- [ ] **Real accounts.** Today everyone is a guest on their phone; reinstalling loses your meets.
      Consider "Sign in with Apple" / Google so drivers keep their meets across phones (Apple
      requires Sign in with Apple if any other third-party sign-in is offered).
- [ ] **Car screens.** Google and Apple both review them. Google's rules for navigation apps also ask for
      taking directions from other apps and voice ("Navigate to…"), and a test drive mode the reviewer
      can start by command: neither is built yet. Apple has to grant the CarPlay navigation entitlement
      first (developer.apple.com/carplay).
- [ ] **iPhone App Group.** The next-meet widget needs `group.com.mekinial.karte` registered in the Apple
      developer account, for both the app and the widget.
- [ ] **Store forms:** Data safety / App Privacy, background location declaration, age rating
      (drafts in docs/STORE_LISTING.md).

## Maps (Android)

- OpenFreeMap allows commercial use, has no key and no request limit, and asks that the map
  credits stay visible (they do: the ⓘ on every map).
- It has **no uptime promise** and can change or stop at any time. Keep a fallback ready: the same
  styles can be self-hosted from its weekly downloads, or another tile provider swapped in
  (`mapStyle` in `RoadMap3D.kt`, `MapInk.styleURL` in `MapPieces.swift`).
- "Save map for offline" stays inside its offline-download terms (read December 2026): started by the
  driver each time, at most 3,000 tiles and 50 MB (`OfflineRoute`). Don't start one automatically, and
  read the terms again before launch; they forbid other automated fetching.
- Before the paid plans, email the OpenFreeMap maintainer about expected traffic, and consider
  sponsoring it.
- The iPhone app uses the same OpenFreeMap tiles and styles, so all of the above applies to both phones.
- The hill shading uses the public terrain tiles on AWS Open Data (no key, no charge to us). They
  have no uptime promise either; if they stop, the map just loses its shading. To be safe, the
  `hillshade` layer and `terrain` source can be dropped from both styles, or the tiles self-hosted.
- Place search in New meet uses komoot's public Photon server (`photon.komoot.io`), asked once per
  search. It allows occasional use only; with many users, run our own Photon (open source).
- Speed limits come from the same public Valhalla server as the directions, asked once per convoy for its
  route. Running our own Valhalla (above) covers both; change `baseUrl` in `RoadSections.kt` too.
- Speed cameras, petrol stations and rest stops come from the public Overpass API (`overpass-api.de`),
  asked once per convoy for its route. It's run by volunteers and asks for modest use; with many users,
  run our own Overpass or ship the lists with the app. It does go down (it did on 24 December 2026):
  Karte then keeps asking, less and less often, for the first hour, and shows none until it answers.
- **Speed camera alerts are illegal to use in some countries** (France, Germany, Switzerland and
  others; fine in Singapore and Malaysia). Before launching outside Singapore: add a switch to turn
  them off, and turn them off by default (or leave them out) where they're banned. Check the
  stores' rules too.

## Should do

- [ ] Test drives on real phones, Android and iPhone, with 3+ cars: location with the screen off,
      battery use over 2 hours, poor signal, crossing into Malaysia.
- [ ] Crash reporting that respects the privacy policy (or none, and rely on store crash reports).
- [ ] Supabase: check the free plan's limits (realtime connections and messages) against the
      expected number of convoys at once; the database is in Seoul, so consider Singapore
      (ap-southeast-1) for lower delay in the region.
- [ ] Have the privacy policy checked against Singapore's and Malaysia's PDPA.
