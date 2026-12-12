-- "Invite link only" meets.
--
-- A meet (its row, answers, route and convoy) is visible only to:
--   * its organiser;
--   * anyone who has answered it (a row in rsvps);
--   * anyone invited to it (a row in invites);
--   * someone holding the meet's secret link token, through get_meet_by_link().
-- Saying an answer (rsvp) needs one of those too: a meet you can already see, or a valid token.
-- Answering is what remembers access: once you have answered (even "Can't"), the meet stays in your
-- list without the token. Until then the token is needed every time.
--
-- 1. The link token lives in its own table in the private schema, not as a column of meets.
--    The API (PostgREST, Realtime) never exposes the private schema, so the token can't leak
--    through `select *`, an embed, or a Postgres Changes payload, and apps that still ask for
--    `meets.*` keep working. Only the organiser reads it, through meet_link_token().
-- 2. private.can_see_meet() decides visibility; the select policies on meets, rsvps and convoys
--    use it. attendance and invites keep their own, stricter policies (the driver and the
--    organiser only).
-- 3. Profiles (name and car) are visible only to people who share a meet with you, instead of to
--    every signed-in account.
-- 4. rsvps get an opaque primary key, as invites did: Postgres Changes sends DELETE events to
--    every subscriber without checking row-level security, with only the primary key in the
--    payload. With (meet_id, user_id) as the key that told everyone who had answered which meet.
-- 5. Size limits on a meet's route and stops (from the security audit).

-- 1. The secret link token -----------------------------------------------------------------

-- 64 hex characters from two random UUIDs: 244 random bits. gen_random_uuid() is built into
-- Postgres, so this needs no extension (pgcrypto's schema isn't pinned down in these migrations).
create table private.meet_links (
  meet_id text primary key references public.meets (id) on delete cascade,
  token text not null default replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', '')
    check (token ~ '^[0-9a-f]{64}$'),
  created_at timestamptz not null default now()
);
alter table private.meet_links enable row level security;
-- No policies and no grants: only the security-definer functions below read it.
revoke all on private.meet_links from public, anon, authenticated;

-- Every existing meet gets a link (links shared before today, without a token, stop working).
insert into private.meet_links (meet_id) select id from public.meets on conflict do nothing;

-- Every new meet gets one as it is created.
create or replace function private.add_meet_link()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  insert into private.meet_links (meet_id) values (new.id) on conflict do nothing;
  return new;
end;
$$;
revoke execute on function private.add_meet_link() from public, anon, authenticated;
drop trigger if exists meets_add_link on public.meets;
create trigger meets_add_link after insert on public.meets
  for each row execute function private.add_meet_link();

-- The organiser's link token for one of their meets, to build the invite link. Anyone else gets
-- an error, whether or not the meet exists.
create or replace function public.meet_link_token(p_meet_id text)
returns text
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_token text;
begin
  select l.token into v_token
    from private.meet_links l
    join public.meets m on m.id = l.meet_id
    where l.meet_id = p_meet_id and m.organiser_id = auth.uid();
  if v_token is null then
    raise exception 'Only the organiser can share this meet''s invite link' using errcode = 'P0001';
  end if;
  return v_token;
end;
$$;
revoke execute on function public.meet_link_token(text) from public, anon;
grant execute on function public.meet_link_token(text) to authenticated;

-- 2. Who can see a meet ----------------------------------------------------------------------

-- Whether the signed-in caller may see the meet. It takes no user argument: it always answers for
-- auth.uid(), so even a caller who could reach it couldn't ask about another account. Security
-- definer, so it reads meets, rsvps and invites without their own policies (which call it: no
-- recursion). In the private schema, which the API doesn't expose.
create or replace function private.can_see_meet(p_meet_id text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select (select auth.uid()) is not null and (
    exists (select 1 from public.meets m where m.id = p_meet_id and m.organiser_id = (select auth.uid()))
    or exists (select 1 from public.rsvps r where r.meet_id = p_meet_id and r.user_id = (select auth.uid()))
    or exists (select 1 from public.invites i where i.meet_id = p_meet_id and i.user_id = (select auth.uid()))
  );
$$;
revoke execute on function private.can_see_meet(text) from public, anon;
grant execute on function private.can_see_meet(text) to authenticated;

-- The organiser test is also written out in the meets policy itself: a row being inserted isn't
-- yet visible to the function's snapshot, and inserts that return the new row need to pass.
drop policy "meets are visible to signed-in users" on public.meets;
create policy "meets visible to organiser, answerers and invitees" on public.meets
  for select to authenticated
  using (organiser_id = (select auth.uid()) or private.can_see_meet(id));

drop policy "rsvps are visible to signed-in users" on public.rsvps;
create policy "answers are visible to people who can see the meet" on public.rsvps
  for select to authenticated
  using (user_id = (select auth.uid()) or private.can_see_meet(meet_id));

drop policy "convoys are visible to signed-in users" on public.convoys;
create policy "convoys are visible to people who can see the meet" on public.convoys
  for select to authenticated
  using (private.can_see_meet(meet_id));

-- 3. Profiles: only people you share a meet with ---------------------------------------------

-- Like can_see_meet, it answers only for the caller (auth.uid()).
-- You see a profile when it's yours, or when its owner organises or has answered a meet you can
-- see (organiser, answered or invited), or drove on a convoy of a meet you organise (for Past
-- drives, even if they later took their answer back). Driven from your own few meets, so it
-- stays cheap however many meets the other driver has.
create or replace function private.can_see_profile(p_profile uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select (select auth.uid()) is not null and (
    p_profile = (select auth.uid())
    or exists (
      select 1
      from (
        select m.id as meet_id from public.meets m where m.organiser_id = (select auth.uid())
        union all
        select r.meet_id from public.rsvps r where r.user_id = (select auth.uid())
        union all
        select i.meet_id from public.invites i where i.user_id = (select auth.uid())
      ) mine
      where exists (select 1 from public.rsvps r where r.meet_id = mine.meet_id and r.user_id = p_profile)
         or exists (select 1 from public.meets m where m.id = mine.meet_id and m.organiser_id = p_profile)
    )
    or exists (
      select 1
      from public.attendance a
        join public.convoys c on c.id = a.convoy_id
        join public.meets m on m.id = c.meet_id
      where a.user_id = p_profile and m.organiser_id = (select auth.uid())
    )
  );
$$;
revoke execute on function private.can_see_profile(uuid) from public, anon;
grant execute on function private.can_see_profile(uuid) to authenticated;

drop policy "profiles are visible to signed-in users" on public.profiles;
create policy "profiles are visible to people who share a meet" on public.profiles
  for select to authenticated
  using (private.can_see_profile(id));

-- 4. Answers: an opaque key, and only with access ---------------------------------------------

alter table public.rsvps add column id uuid not null default gen_random_uuid();
alter table public.rsvps drop constraint rsvps_pkey;
alter table public.rsvps add constraint rsvps_pkey primary key (id);
alter table public.rsvps add constraint rsvps_meet_user_key unique (meet_id, user_id);

-- Answer a meet. Returns false (and changes nothing) when asking for a spot in a full meet.
-- Refused unless you can already see the meet or pass its link token ([p_token]). Apps that
-- don't know about tokens still call it with three arguments.
drop function public.rsvp(text, text, text);
create function public.rsvp(p_meet_id text, p_status text, p_car text default '', p_token text default null)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user uuid := auth.uid();
  v_max int;
  v_going int;
begin
  if v_user is null then
    raise exception 'Sign in first' using errcode = 'P0001';
  end if;
  if p_status not in ('going', 'maybe', 'not_going') then
    raise exception 'unknown answer %', p_status;
  end if;
  -- The same words whether the meet doesn't exist or you may not see it.
  if not (
    private.can_see_meet(p_meet_id)
    or (p_token is not null and exists (
      select 1 from private.meet_links l where l.meet_id = p_meet_id and l.token = p_token))
  ) then
    raise exception 'This invite link has expired or is wrong. Ask the organiser for a new one.' using errcode = 'P0001';
  end if;
  -- Lock the meet so two last-spot answers can't both get in.
  select max_cars into v_max from public.meets where id = p_meet_id for update;
  if v_max is null then
    raise exception 'This meet no longer exists' using errcode = 'P0001';
  end if;
  if p_status = 'going' then
    select count(*) into v_going from public.rsvps
      where meet_id = p_meet_id and status = 'going' and user_id <> v_user;
    if v_going >= v_max then
      return false;
    end if;
  end if;
  insert into public.rsvps (meet_id, user_id, status, car, updated_at)
    values (p_meet_id, v_user, p_status, coalesce(p_car, ''), now())
    on conflict (meet_id, user_id)
    do update set status = excluded.status, car = excluded.car, updated_at = now();
  return true;
end;
$$;
revoke execute on function public.rsvp(text, text, text, text) from public, anon;
grant execute on function public.rsvp(text, text, text, text) to authenticated;

-- Opening an invite link: the meet, shaped like the apps' usual meets query (organiser's name,
-- answers with names), or null when the token doesn't match or the meet is gone. Reading it
-- grants nothing lasting; answering does.
create or replace function public.get_meet_by_link(p_meet_id text, p_token text)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
  select jsonb_build_object(
    'id', m.id,
    'title', m.title,
    'organiser_id', m.organiser_id,
    'starts_at', m.starts_at,
    'meeting_point', m.meeting_point,
    'stops', m.stops,
    'destination', m.destination,
    'path', m.path,
    'max_cars', m.max_cars,
    'notes', m.notes,
    'organiser', (select jsonb_build_object('display_name', p.display_name) from public.profiles p where p.id = m.organiser_id),
    'rsvps', coalesce((
      select jsonb_agg(jsonb_build_object(
          'status', r.status,
          'car', r.car,
          'user_id', r.user_id,
          'profiles', (select jsonb_build_object('display_name', rp.display_name) from public.profiles rp where rp.id = r.user_id)
        ) order by r.updated_at)
      from public.rsvps r where r.meet_id = m.id
    ), '[]'::jsonb)
  )
  from public.meets m
    join private.meet_links l on l.meet_id = m.id
  where auth.uid() is not null
    and p_token is not null
    and m.id = p_meet_id
    and l.token = p_token;
$$;
revoke execute on function public.get_meet_by_link(text, text) from public, anon;
grant execute on function public.get_meet_by_link(text, text) to authenticated;

-- 5. Size limits ------------------------------------------------------------------------------

-- Titles (80), notes (500), the number of route points (2000) and stops (10) and the size of the
-- start and finish are already limited. These cap the bytes too, so a stop's name or a route
-- point can't be made huge. The apps send at most 1800 route points (about 100 kB) and short
-- place names. NOT VALID: checked for every new or changed meet, without failing on old rows.
alter table public.meets
  add constraint meets_path_bytes check (octet_length(path::text) <= 150000) not valid,
  add constraint meets_stops_bytes check (octet_length(stops::text) <= 8000) not valid;
