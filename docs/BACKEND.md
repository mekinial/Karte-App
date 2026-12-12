# Backend

The apps use **Supabase** (project "Karte", region ap-northeast-2, Seoul). Meets and RSVPs live in
Postgres; a live convoy runs over a private Realtime channel. Positions are never stored.

Without a connection the apps still work: the three sample meets are marked "practice", and their
convoys are simulated (`ConvoySimulator`). The apps retry the connection by themselves.

## How a phone connects

1. At launch `MeetStore.connect()` signs in as a **guest** (Supabase anonymous sign-in). The session
   is kept on the phone, so the same account comes back next launch.
2. The first time, the app asks for a name and car (`profiles`). Until then nothing is shared.
3. Meets from a day ago onwards load from `meets`, with organiser and RSVPs in one query.
4. Answers go through `rsvp()`; new meets are inserted directly (the organiser is added as going by a trigger).
5. **Start convoy** reloads the meet's answers, calls `start_convoy()` (it starts the meet's convoy, or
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
| `meets` | id (slug + 4 random letters), title, organiser_id, starts_at, meeting_point, stops, destination, path, max_cars, notes | The organiser |
| `rsvps` | meet_id, user_id, status, car | Only through `rsvp()` (you can delete your own) |
| `convoys` | id, meet_id, started_by, started_at, ended_at | Only through `start_convoy()` / `end_convoy()` |
| `attendance` | convoy_id, user_id, came_at, arrived_at | Only through `record_attendance()`. Readable by that driver and the meet's organiser only |
| `invites` | meet_id, user_id, invited_by, created_at | Only through `invite_past_drivers()`. Readable by the invited driver and the meet's organiser only |

Everyone signed in can read meets, RSVPs and names, so an invite link opens for anyone with the app.

**Functions**
- `rsvp(meet, status, car)`: locks the meet row, so two people can't both take the last spot. Returns false when full.
- `record_attendance(convoy, arrived)`: a driver going to the meet records that they drove in its convoy (and reached the finish). Only while the convoy is live or ended in the last 15 minutes. Feeds the organiser's Past drives.
- `invite_past_drivers(meet)`: "Invite past drivers" on the meet page. Only the meet's organiser, only before it starts. Invites every driver with an attendance row on any convoy of another meet they organised, except the organiser and anyone who already answered this meet; returns how many new invites (-1 when nobody has ever come on their other drives). The invited driver sees "Invited by <name>" on the meet until they answer (no push notifications). Future paid organiser feature; not gated yet.
- `start_convoy(meet)`: only for drivers who are going, from 2 hours before the meet until 12 hours after it starts. One live convoy per meet.
- `end_convoy(convoy)`: the organiser only. Ends it for everyone. (Deleting the account of whoever started a convoy keeps the convoy; `started_by` becomes empty.)
- `delete_my_account()`: "Delete my data" in the apps. Deletes the account; its profile, the meets it organises and its answers go with it.
- `private.can_use_convoy_channel(topic)`: used by the Realtime policies below; not callable through the API.

**Realtime.** `realtime.messages` policies let a signed-in user send and receive on `convoy:<id>` only
while that convoy is live and they are going to its meet. A stranger's messages are dropped
(tested: a fake "end" from an account that isn't going never arrives).

**Messages on the channel**
- `position`: carId, driver, lat, lng, speedKmh, at. Sent every GPS fix (about every 2 s).
- `message`: from, text, at, kind. `chat` for quick calls; `set_off` leaves the meeting point; `end` (from the organiser) ends it for everyone.

## Tests

- `LiveBackendTest` runs two guest "phones" through a real convoy: both counted at the meeting point,
  the split, a quick call, the organiser ending it, then it deletes its meet. It needs the internet,
  so it runs only with `REGROUP_LIVE_TEST=1`:
  `REGROUP_LIVE_TEST=1 ./gradlew :shared:testDebugUnitTest`
- To check the rules by hand, sign up a guest with `POST /auth/v1/signup` and call the REST API with
  its token. A second "driver" can join a convoy from the command line through the Realtime REST
  endpoint `POST /realtime/v1/api/broadcast` with `"private": true`.

## Database changes

Every change is in `supabase/migrations/`, in order, as applied to the project. To rebuild the
backend in a new Supabase project, run them in order (SQL editor, or `supabase db push` with the
Supabase CLI), then turn on anonymous sign-ins (below).

**Limits:** one account can create 10 meets a day and have 20 upcoming meets (`limit_new_meets`), and invite up to 200 drivers a call and 500 a day (`invite_past_drivers`, most recent drivers first).

## Settings changed in the dashboard

- Authentication, Sign In / Providers: **Allow anonymous sign-ins** is on.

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
5. Done: meets, answers and invites update live (Realtime Postgres Changes on `meets` and `rsvps`, which respect row-level security; `invites` on a channel of its own, so it can't stop the others. `invites` has an opaque `id` primary key because DELETE events reach every listener with only the key in them).
6. Done: the Android map is MapLibre drawing OpenFreeMap tiles (free, no key). Before launch, check
   OpenFreeMap's terms for the expected number of drivers, or host the tiles yourself. See docs/DESIGN.md.
7. Done: answers on shared meets match by account, so two drivers with the same name don't clash.
