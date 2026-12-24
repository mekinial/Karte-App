# Karte privacy policy

_Draft, 13 December 2026. Not yet reviewed by a lawyer; see the notes at the end._

Karte helps a group of cars drive together: it plans a meet, shows who's coming, and during the
drive shows where each car in the convoy is so nobody gets left behind. This page says what the app
collects to do that, who can see it, and how to remove it.

## What we collect

| What | Why | Kept |
|---|---|---|
| A guest account (a random ID made by the app; no email, phone number or password) | So the app knows which meets and answers are yours | Until you delete your account |
| Your email, **only if you choose** "Keep my account" | Only to send you a code so you can get your account back on a new phone. Not shown to other drivers or organisers, and never used for news or adverts | Until you delete your account. An email you asked a code for but never confirmed waits on your account, unused, until you confirm another one or delete your account. Supabase's sign-in logs also record emails used to sign in, for a limited time |
| The name and car you type in (for example "Kai", "Civic Type R") | So other drivers in your meets know who you are | Until you change it or delete your account |
| Meets you create: title, time, meeting point, stops, finish, route, notes | To show the meet to the people you invite | Until you delete the meet or your account |
| Your answers to meets (going, maybe, can't) | To show the organiser and other drivers who's coming | Until you change it, the meet is deleted, or you delete your account |
| Each convoy of a meet: when it started and ended, and which driver started it | To show whether a convoy is running and who started it | Until the meet is deleted (or the organiser's account, which deletes their meets). If the driver who started it deletes their account, the convoy stays but no longer says who started it |
| That you drove in a meet's convoy, when you set off, and whether and when you reached the finish | So the organiser can see who came (Past drives) | Until the meet or your account is deleted |
| Invites to meets: which meet, who invited you and when | So a meet you were invited to shows "Invited by" and the organiser's name | Until the meet, your account or the organiser's account is deleted |
| Your live location, speed and the time, while you're sharing in a convoy | To show your car on the other drivers' maps and warn if someone falls behind | **Not stored.** Sent live to the drivers in that convoy only, then gone |

Your phone also keeps a copy of your name, car and next meets (up to ten, with who's coming and
their cars), so you can still see where to meet with no signal. The copy is replaced each time the
app is online, and it goes when you tap Delete my data, sign in to another account or remove the app.
On iPhone it's part of your phone's own backup, if you make one.

We don't collect contacts, photos, advertising IDs or your browsing, and the app has no adverts,
analytics or tracking.

## When your location is shared

Only while you're in a convoy you've joined, and only with the drivers in that convoy. Sharing
starts when you join and stops when the convoy ends or you leave it. While it's on, it carries on
with the screen off so the others can still see you; your phone shows a notification (Android) or
the location indicator (iPhone) the whole time. You can turn location off in your phone's settings
at any time; the convoy then shows your car as "signal lost".

If you turn on turn-by-turn directions, your position is also sent to the directions service when
directions start and each time they reroute (see "Services the app uses").

## Who can see what

Meets are private ("invite link only"). A meet, with its route, who's coming and its convoy, can be
seen only by:

- its organiser;
- drivers who have answered it (going, maybe or can't);
- drivers the organiser invited from their past drives;
- people the organiser sent the meet's invite link to.

The invite link (`karte://meet/...` with a secret code in it) is made for each meet, and only the
organiser can get it. Anyone it's forwarded to can open the meet and answer, so share it like you
would a group chat link. Opening the link alone doesn't keep the meet in your list; answering does.
The meet list shows only your meets: ones you organise, have answered or were invited to.

- **Other drivers in your meets:** your name, car and answer; during a convoy, your live position.
  Your name and car are visible only to people who share a meet with you.
- **The organiser of a meet you drove in:** that you came, and whether you reached the finish. They can also invite you to their later meets ("Invite past drivers"); the invite shows you who sent it, and only you and that organiser can see it.
- **People with a meet's invite link:** that meet's details and who's coming (names, cars and answers).
- **Your email** (if you linked one): nobody but you. Other drivers and organisers never see it; the
  app shows it to you only shortened, like k•••@example.com.
- **Nobody else.** We don't sell or share your information, and we don't use it for advertising.

## Services the app uses

The app runs on these services, which handle data on our behalf:

- **Supabase** (database and live updates), servers in Seoul, South Korea: your account, name, car,
  meets and answers, and your email if you linked one (it also sends the code emails); your live
  position passes through it during a convoy but isn't saved. Like most online services, Supabase
  keeps short-term logs of requests to it (for example the time, your internet address and which
  part of the service was used) to run and protect it; these are deleted automatically after a
  limited time.
- **Maps:** map pictures come from **OpenFreeMap**, on both Android and iPhone. It sees which map area is being loaded and your internet address, as any website would. The hill shading comes from Amazon Web Services' free public terrain tiles, which see the same (the map area, at a coarser level, and your internet address).
- **Road routes for meets:** while a meet is being planned or edited, and when it is saved, its meeting point, stops,
  pass-through points and finish are sent to OSRM's public route server (`router.project-osrm.org`)
  to work out the road between them. Nothing about you or where you are is sent, only those places.
- **Speed cameras, petrol stations and rest stops:** when a convoy starts, the areas its route
  crosses (not your position) are sent to the public **Overpass API** (`overpass-api.de`, run by volunteers
  in Germany) to find what's mapped there in OpenStreetMap. Like any website, it also sees your internet address.
- **Save map for offline:** if you tap it on a meet, the map along that route is loaded from the same places at
  once and kept on your phone, with the route's speed limits, cameras and stops (asked for as described below).
  "Remove" deletes the map; otherwise it goes about a month after the drive.
- **Speed limits:** when a convoy starts, the shape of its route (not your position) is also sent to the
  public **Valhalla** server below, to look up the speed limits along it. Your speed is compared with them
  on your phone.
- **Place search:** when you search for a place in New meet, the words you typed and the rough area to
  look in first (a place you've already chosen for that meet, or Singapore) are sent to komoot's public
  **Photon** search (`photon.komoot.io`). Your own location isn't sent. Like any
  website, it also sees your internet address.
- **Turn-by-turn directions:** only if you turn on directions in a convoy. **Your current position and
  direction of travel** and the places still ahead (the next stops and the finish) are sent to the public **Valhalla**
  route server run by FOSSGIS (`valhalla1.openstreetmap.de`, servers in Germany). This happens when
  directions start, and again each time you leave the route and directions are worked out again
  ("rerouting"). Like any website, it also sees your internet address. Nothing is sent when
  directions are off.
- **Waze and Google Maps:** only if you tap "Open in Waze" or "Google Maps"; the destination is handed
  to that app, under its own privacy policy.

## How long things are kept

Nothing is deleted just because time passes: meets, answers, convoys and who came stay until
someone deletes them, so the organiser can look back at Past drives. Specifically:

- a meet goes, with its answers, convoys, who came and invites, when its organiser deletes it or
  deletes their account;
- your name, car, answers, the record of drives you came on and invites to you go when you delete
  your account;
- your live location is never kept;
- the service's request logs are deleted automatically after a short time (see above).

## Deleting your information

In the app, tap **Change** next to your name at the top of the meet list, then **Delete my data**. This removes your account, the email linked to it (if any), name and
car, the meets you organised (with their answers, convoys, who came and invites), your answers to
other meets, the record of drives you came on, and invites to or from you, at once and for good.
A convoy you started on someone else's meet stays on their meet, without your name on it. Removing the app from your phone without doing this leaves the account in place:
if you linked an email ("Keep my account"), you can get it back on a new phone with **Already have
an account? Get it back**; if not, nobody can sign in to it again. (On iPhone the sign-in is kept,
encrypted, in the phone's Keychain, which outlives the app: putting Karte back on the same iPhone
signs you in to the same account.)

## Children

Karte is for drivers and isn't meant for anyone under 18.

## Changes and contact

If this policy changes, the new version will be posted here with a new date, and big changes will
be shown in the app. Questions or requests: _[contact email to add before launch]_.

---

_Notes before launch (not part of the policy):_
- _Add a contact email that isn't a personal address._
- _Have it checked against Singapore's PDPA (and Malaysia's PDPA for drives across the border), and
  the EU/UK GDPR if the app is offered there._
- _Update the "Services" list if the directions service changes (see LAUNCH.md)._
- _Check the exact number of days Supabase keeps request logs for this project and put it in._
- _If code emails go through a separate mail service (custom SMTP, see BACKEND.md), add it to "Services"._
- _Publish it at a public web address: both app stores ask for one._
