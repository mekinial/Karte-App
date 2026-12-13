-- Live meet updates on private Realtime channels, so "Allow public access" can be turned off in
-- the Realtime settings and every channel the apps use is checked against realtime.messages.
--
-- The apps listen for Postgres Changes on meets and rsvps on `meet-changes:<uid>`, and on invites on
-- `invite-changes:<uid>`, where <uid> is the signed-in account's own id. These used to be the shared
-- public channels "meet-changes" and "invite-changes".
--
-- Joining a private channel needs at least one read or write permission on its topic, worked out
-- from the policies on realtime.messages when the channel is joined. This policy gives read
-- (broadcast) on those two topics to the account whose id they carry, and to nobody else. There is
-- no insert policy for them, so nobody can broadcast on them. The changes themselves are still
-- filtered by each table's row-level security (can_see_meet and the invites policy), as before:
-- the channel policy only decides who may join.
--
-- Convoy channels (`convoy:<id>`) keep their own policies ("going drivers hear/talk to their convoy").

create policy "drivers hear their own meet updates" on realtime.messages
  for select to authenticated
  using (
    realtime.messages.extension = 'broadcast'
    and (select realtime.topic()) in (
      'meet-changes:' || (select auth.uid())::text,
      'invite-changes:' || (select auth.uid())::text
    )
  );
