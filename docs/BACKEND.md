# Backend

The apps use **Supabase** (project "Karte", region ap-northeast-2, Seoul). Meets and RSVPs live in
Postgres; a live convoy runs over a private Realtime channel. Positions are never stored.

Without a connection the apps still work: the three sample meets are marked "practice", and their
convoys are simulated (`ConvoySimulator`). The apps retry the connection by themselves.

## How a phone connects

1. At launch `MeetStore.connect()` signs in as a **guest** (Supabase anonymous sign-in). The session
   is kept on the phone, so the same account comes back next launch.
2. The first time, the app asks for a name and car (`profiles`). Until then nothing is shared.
3. Your meets from a day ago onwards load from `meets` (at most 200), with organiser and RSVPs in one
   query. Row-level security picks them: only meets you organise, have answered or are invited to.
4. Answers go through `rsvp()`; new meets are inserted directly (the organiser is added as going by a
   trigger, and the meet's secret link token is made by another).
5. An invite link `karte://meet/<id>?t=<token>` is checked with `get_meet_by_link()`; answering passes
   the token to `rsvp()`. See "Who can see a meet" below.
6. **Start convoy** reloads the meet's answers, calls `start_convoy()` (it starts the meet's convoy, or
   returns the one already running), then joins the private channel `convoy:<id>`. `LiveConvoy` builds
   the same `ConvoyState` the practice convoy uses, so every screen (phone, Android Auto, CarPlay)
   works the same way.

**Keep my account (email link, no password).** A guest account lives only on its phone. In the
profile sheet, "Keep my account" links an email to the same account (same user id):
`auth.updateUser { email }` mails a 6-digit code, and `verifyEmailOtp(EMAIL_CHANGE)` confirms it.
"Get it back" (welcome screen and profile sheet) signs a new phone in to that account:
`signInWith(OTP) { email; createUser = false }` mails a code, `verifyEmailOtp(EMAIL)` signs in, then
`MeetStore` forgets the old guest's meets and loads the account's name, car and meets. The guest
account that was on the phone is left behind (the app warns first). "Get it back" is refused while a
convoy is running on the phone. Afterwards, and any time from the profile of a linked account, "Sign
out other phones" (`signOut(SignOutScope.OTHERS)`) cuts off a lost phone. Code: `AccountLink.kt`.

Code: `shared/.../core/Cloud.kt` (client), `LiveConvoy.kt`, `ConvoySession.kt` (live or practice), `MeetStore.kt`.

## Database

| Table | What's in it | Who can change it |
|---|---|---|
| `profiles` | id (account), display_name, car | You, your own row |
| `meets` | id (`m-` + 16 random letters and digits; older meets: slug + 4 random letters), title, organiser_id, starts_at, meeting_point, stops, destination, path, max_cars, notes | The organiser |
| `rsvps` | id (opaque key), meet_id, user_id (unique together), status, car | Only through `rsvp()` (you can delete your own) |
| `convoys` | id, meet_id, started_by, started_at, ended_at | Only through `start_convoy()` / `end_convoy()` |
| `attendance` | convoy_id, user_id, came_at, arrived_at | Only through `record_attendance()`. Readable by that driver and the meet's organiser only |
| `invites` | meet_id, user_id, invited_by, created_at | Only through `invite_past_drivers()`. Readable by the invited driver and the meet's organiser only |
| `private.meet_links` | meet_id, token (64 hex characters, 244 random bits), created_at | Made by a trigger when a meet is created. Not reachable through the API at all; read only by the functions below |

### Who can see a meet ("invite link only")

A meet, its answers and its convoys are visible only to:
- its **organiser**;
- anyone who has **answered** it (a row in `rsvps`, even "Can't");
- anyone **invited** to it (a row in `invites`);
- someone holding its **invite link** (`karte://meet/<id>?t=<token>`), through `get_meet_by_link()` only.

The select policies on `meets`, `rsvps` and `convoys` call `private.can_see_meet(meet_id)`
(the `meets` policy also checks `organiser_id` itself, so a meet being inserted passes before the
function's snapshot can see it). `attendance` and `invites` keep their stricter policies (that driver
and the organiser only). **Profiles** (name and car) are visible to people who share a meet with you
(`private.can_see_profile`): your own, the organiser and the drivers who answered any meet you can
see, and for an organiser the drivers who came on their convoys.

Answering is how access is remembered: after opening a link, the meet shows on that phone for the
session; once you answer (any answer), it is in your list for good without the token. Opening a link
and not answering grants nothing lasting. Old links without a token, and wrong tokens, show "This
invite link has expired or is wrong. Ask the organiser for a new one." A link without a token still
opens a meet you can already see (reminders use that).

The token is kept in its own table in the `private` schema rather than as a column of `meets`, so
no API path (`select *`, embeds, Realtime payloads) can return it, and older apps that ask for
`meets.*` keep working. Only the organiser can read it, with `meet_link_token()`.

**Functions**
- `rsvp(meet, status, car, token?)`: refused unless you can see the meet (above) or pass its link token; the same words whether the meet doesn't exist or you may not see it. Locks the meet row, so two people can't both take the last spot. Returns false when full. Apps without tokens still call it with three arguments.
- `get_meet_by_link(meet, token)`: the meet, shaped like the apps' usual query (organiser's name, answers with names), or null when the token is wrong or the meet is gone.
- `meet_link_token(meet)`: the organiser's link token, to build the invite link and QR code. An error for anyone else.
- `new_meet_link(meet)`: "Make a new invite link" on the meet page, for a link shared too widely. The organiser only (an error for anyone else). Replaces the token with a fresh one (made the same way) and returns it; the apps then share the new link and QR code. The old link stops working for anyone new; drivers who answered or were invited keep the meet, since `can_see_meet` never looks at the token.
- `record_attendance(convoy, arrived)`: a driver going to the meet records that they drove in its convoy (and reached the finish). Only while the convoy is live or ended in the last 15 minutes. Feeds the organiser's Past drives.
- `invite_past_drivers(meet)`: "Invite past drivers" on the meet page. Only the meet's organiser, only before it starts. Invites every driver with an attendance row on any convoy of another meet they organised, except the organiser and anyone who already answered this meet; returns how many new invites (-1 when nobody has ever come on their other drives). The invited driver sees "Invited by <name>" on the meet until they answer (no push notifications). Future paid organiser feature; not gated yet.
- `start_convoy(meet)`: only for drivers who are going, from 2 hours before the meet until 12 hours after it starts. One live convoy per meet.
- `end_convoy(convoy)`: the organiser only. Ends it for everyone. (Deleting the account of whoever started a convoy keeps the convoy; `started_by` becomes empty.)
- `delete_my_account()`: "Delete my data" in the apps. Deletes the account; its profile, the meets it organises and its answers go with it.
- `private.can_use_convoy_channel(topic)`: used by the Realtime policies below; not callable through the API.
- `private.can_see_meet(meet)`, `private.can_see_profile(profile)`: used by the select policies; they answer only for the caller (`auth.uid()`), and aren't callable through the API.

**Realtime.** `realtime.messages` policies let a signed-in user send and receive on `convoy:<id>` only
while that convoy is live and they are going to its meet. A stranger's messages are dropped
(tested: a fake "end" from an account that isn't going never arrives).

Every channel the apps use is **private** (`isPrivate = true` in `Cloud.kt`), so each join is checked
against the `realtime.messages` policies:
- `convoy:<id>`: the convoy's positions and messages (policies above).
- `meet-changes:<uid>`: Postgres Changes on `meets` and `rsvps`; `invite-changes:<uid>`: Postgres Changes
  on `invites`. `<uid>` is the signed-in account's own id, and the policy "drivers hear their own meet
  updates" (read, broadcast) lets only that account join. Nothing can be broadcast on them (no insert
  policy). The rows that arrive are still filtered by each table's row-level security, as before.
  App versions before this listened on the public channels `meet-changes` and `invite-changes`.
- A refused join, or a channel the server drops, throws nothing in supabase-kt 3.6: the channel just
  goes UNSUBSCRIBED. Its own retry of a refused join (`maxAttempts`, default 5) runs inside the
  socket's single message loop and holds up every channel on it, convoys too, so the apps set
  `maxAttempts = 1` (no library retry) and rejoin channels themselves (`keepJoined` in `Cloud.kt`):
  after 30 s out of SUBSCRIBED in a row the same channel sends its join again, then again after 1, 2,
  4 ... minutes (at most 10 minutes apart) while it stays refused; a join starts the waits again. A
  normal reconnect is back within about 8 s and is left to the library. This covers the meet and
  invite channels and a convoy's channel mid-drive (only the channel is joined again; the trip carries
  on). Joining a convoy gives up after 30 s with "Couldn't join the live convoy: the convoy didn't
  answer. Try again in a moment."

**Messages on the channel**
- `position`: carId, driver, lat, lng, speedKmh, at. Sent every GPS fix (about every 2 s).
- `message`: from, text, at, kind. `chat` for quick calls; `set_off` leaves the meeting point; `end` (from the organiser) ends it for everyone.

## Tests

- `LiveBackendTest` runs two guest "phones" through a real convoy: both counted at the meeting point,
  the split, a quick call, the organiser ending it, then it deletes its meet. It needs the internet,
  so it runs only with `REGROUP_LIVE_TEST=1`:
  `REGROUP_LIVE_TEST=1 ./gradlew :shared:testDebugUnitTest --tests '*LiveBackendTest*'` (about a minute;
  it gives up after 5 minutes and still deletes its test accounts)
- To check the rules by hand, sign up a guest with `POST /auth/v1/signup` and call the REST API with
  its token. A second "driver" can join a convoy from the command line through the Realtime REST
  endpoint `POST /realtime/v1/api/broadcast` with `"private": true`.

## Database changes

Every change is in `supabase/migrations/`, in order, as applied to the project. To rebuild the
backend in a new Supabase project, run them in order (SQL editor, or `supabase db push` with the
Supabase CLI), then turn on anonymous sign-ins (below).

**Limits:** one account can create 10 meets a day and have 20 upcoming meets (`limit_new_meets`), and invite up to 200 drivers a call and 500 a day (`invite_past_drivers`, most recent drivers first). A meet's title is at most 80 characters, notes 500, route 2000 points and 150 kB, stops 10 and 8 kB, start and finish under 2 kB each.

## Settings changed in the dashboard

- Authentication, Sign In / Providers: **Allow anonymous sign-ins** is on.

### Turning off public Realtime access (to do, in this order)

With public access on, anyone with the publishable key can join a public channel by name. Nothing
private travels on one (Postgres Changes are filtered by row-level security, and convoys are already
private), but turning it off makes every join go through the `realtime.messages` policies.

1. **Apply the migration** `private_meet_channels` (the policy for `meet-changes:<uid>` and
   `invite-changes:<uid>`). Old app versions keep working: they use the public channels.
2. **Ship the app** that listens on the private channels (Android and iPhone), and wait until
   drivers have updated. Older versions still listen on the public `meet-changes` and
   `invite-changes`; once public access is off they can't join, so their lists stop updating the
   moment something changes (they still reload when the app connects and when a meet page opens;
   convoys are unaffected). The new app needs step 1 first: without the policy its private channels
   are refused and its lists don't update live either.
3. **Then, in the dashboard:** Realtime, **Settings** (`/dashboard/project/xwlijvsbjfjbcaphwgtd/realtime/settings`),
   turn **off "Allow public access"** and save. From then on only private channels can be joined.

To undo, turn "Allow public access" back on; nothing in the database needs to change.

## Still to do

0. **Email codes for Keep my account** (needed before the feature works; nothing in the database changes):
   - Authentication, Emails, Templates: **Change email address** and **Magic link** must show the code,
     `{{ .Token }}`, not only a link: the apps ask the driver to type the code. For example
     "Your Karte code is {{ .Token }}. It works for one hour."
   - Authentication, Sign In / Providers, Email: the **Email** provider on (it also allows the code
     sign-in); keep the code length at 6 digits (the apps say "6-digit code"; they accept up to 10).
   - Authentication, Sign In / Providers, Email: **Confirm email ON**. If it is off, linking adds the
     email at once without a code, so anyone could claim someone else's email. The apps show "Linking an
     email isn't ready yet" if Supabase neither links the email nor waits for a code.
   - **Custom SMTP** before launch: Supabase's built-in mailer sends only a few emails an hour, and
     only to the project team's own addresses. Until then drivers see "Karte can't send email to that
     address yet" or "Too many emails sent".
   - Optional: Authentication, Rate Limits for emails, once custom SMTP is on.
1. **Real sign-in.** Sign in with Apple (required on iPhone once any other social login exists) and
   Google, linked to the guest account so nobody loses their meets. Needs an Apple Developer account
   and a Google Cloud OAuth client.
2. **Abuse limits** before release: turn on CAPTCHA for guest sign-ups (the dashboard recommends it),
   and consider rate limits on creating meets.
3. **Invite links over https** (`https://<your-domain>/m/<id>`) with Universal Links and App Links, so
   invites work before the app is installed.
4. **Location with the screen off**: a foreground service on Android, background location mode on iPhone.
5. Done: meets, answers and invites update live (Realtime Postgres Changes on `meets` and `rsvps`, which respect row-level security, on the private channel `meet-changes:<uid>`; `invites` on a channel of its own, `invite-changes:<uid>`, so it can't stop the others. `invites` and `rsvps` have an opaque `id` primary key because DELETE events reach every listener with only the key in them; new meet ids are random for the same reason, since a meet's own DELETE event carries its id).
6. Done: the Android map is MapLibre drawing OpenFreeMap tiles (free, no key). Before launch, check
   OpenFreeMap's terms for the expected number of drivers, or host the tiles yourself. See docs/DESIGN.md.
7. Done: answers on shared meets match by account, so two drivers with the same name don't clash.
8. **Tie convoy broadcasts to the sender.** Realtime broadcast doesn't tell a phone who sent a
   message: any driver let into `convoy:<id>` (anyone going) can put another going driver's car id
   on a position or message. For now each phone checks what arrives (`ConvoyInput` and `LiveConvoy`):
   positions and messages are kept only from cars in the meet's Going list (asked for again, at most
   every 30 s, when an unknown car turns up; up to 20 of its messages wait for the answer), shown under the name the meet has for that car, texts
   are cut to 200 characters, positions off the map are dropped, speeds kept within 0-400 km/h and
   times no more than a minute ahead; an End carrying a car id other than the organiser's is dropped,
   and an End is still only believed once `convoys.ended_at` says so. Messages without a car id
   (phones on a version before this check) are dropped in meets from the backend. The real fix:
   key each driver by their auth uid with **Realtime Presence**, and ignore a broadcast whose car
   doesn't match the presence it came with, or have a server (an Edge Function or a database
   trigger on `realtime.messages`) stamp each broadcast with the sender's `auth.uid()` so the
   sender can't be faked.
9. **Encrypt the stored sign-in on Android.** supabase-kt keeps the session (access and refresh
   tokens) in the app's default SharedPreferences, in plain text in the app's private storage. It is
   no longer copied into backups or to a new phone (`allowBackup="false"` and
   `data_extraction_rules.xml`), but a rooted phone can read it. Moving it to the Android Keystore
   (a custom `SessionManager`) needs a careful one-time move of existing sessions: a guest account
   without a linked email that loses its session can never be signed in to again, and Keystore keys
   are known to break on some phones, so it wasn't done in a hurry. (`androidx.security:security-crypto`
   is deprecated, so it would be a small Keystore wrapper of our own.) The iPhone has the same gap: supabase-kt's default there is `NSUserDefaults`, which is not the Keychain and is included in iPhone backups (encrypted iCloud/computer backups); moving it to the Keychain is the matching to-do.
