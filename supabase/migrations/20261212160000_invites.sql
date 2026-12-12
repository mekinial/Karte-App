-- "Invite past drivers": an organiser invites everyone who came on their earlier drives to an
-- upcoming meet. An invite only marks the meet "Invited by <organiser>" in that driver's list;
-- there are no push notifications. Only the invited driver and the meet's organiser can read an
-- invite. Invites are made only through invite_past_drivers(), never inserted directly, and go
-- when the meet or either account is deleted.
--
-- The primary key is an opaque id, not (meet_id, user_id): Postgres Changes sends DELETE events
-- to every subscriber without checking row-level security, with only the primary key in the
-- payload (REPLICA IDENTITY stays default). With the id as the key, a cancelled meet broadcasts
-- nothing but random ids, never who was invited (and so who came on that organiser's drives).
create table public.invites (
  id uuid primary key default gen_random_uuid(),
  meet_id text not null references public.meets (id) on delete cascade,
  user_id uuid not null references public.profiles (id) on delete cascade,
  invited_by uuid not null references public.profiles (id) on delete cascade,
  created_at timestamptz not null default now(),
  unique (meet_id, user_id)
);
create index invites_user on public.invites (user_id);
create index invites_invited_by_created on public.invites (invited_by, created_at);

alter table public.invites enable row level security;

create policy "invited drivers and organisers see invites" on public.invites
  for select to authenticated
  using (
    (select auth.uid()) = user_id
    or exists (
      select 1 from public.meets m
      where m.id = invites.meet_id and m.organiser_id = (select auth.uid())
    )
  );

revoke all on public.invites from anon;
revoke insert, update, delete, truncate, trigger, references on public.invites from authenticated;

-- Invites every driver who came on any convoy of another meet you organised to this upcoming
-- meet, except you and anyone who has already answered it. Returns how many new invites were
-- made: 0 when everyone is already invited or has answered, -1 when nobody has ever come on
-- your other drives.
-- Limits: 200 new invites a call (the most recent drivers first), 500 a day per organiser.
-- The daily count is of invites still stored, so deleting a meet frees its invites from it;
-- the meet limits (10 new meets a day) keep that small.
create or replace function public.invite_past_drivers(p_meet_id text)
returns int
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user uuid := auth.uid();
  v_organiser uuid;
  v_starts timestamptz;
  v_today int;
  v_room int;
  v_count int;
begin
  if v_user is null then
    raise exception 'Sign in first' using errcode = 'P0001';
  end if;
  select organiser_id, starts_at into v_organiser, v_starts from public.meets where id = p_meet_id;
  if v_organiser is null then
    raise exception 'This meet no longer exists' using errcode = 'P0001';
  end if;
  if v_organiser <> v_user then
    raise exception 'Only the organiser can invite drivers to this meet' using errcode = 'P0001';
  end if;
  if v_starts <= now() then
    raise exception 'You can only invite drivers to a meet that hasn''t started' using errcode = 'P0001';
  end if;
  if not exists (
    select 1 from public.attendance a
      join public.convoys c on c.id = a.convoy_id
      join public.meets m on m.id = c.meet_id
    where m.organiser_id = v_user and m.id <> p_meet_id and a.user_id <> v_user
  ) then
    return -1;
  end if;
  select count(*) into v_today from public.invites
    where invited_by = v_user and created_at > now() - interval '1 day';
  if v_today >= 500 then
    raise exception 'You can invite up to 500 drivers a day' using errcode = 'P0001';
  end if;
  v_room := least(200, 500 - v_today);

  insert into public.invites (meet_id, user_id, invited_by)
    select p_meet_id, a.user_id, v_user
    from public.attendance a
      join public.convoys c on c.id = a.convoy_id
      join public.meets m on m.id = c.meet_id
    where m.organiser_id = v_user
      and m.id <> p_meet_id
      and a.user_id <> v_user
      and not exists (select 1 from public.rsvps r where r.meet_id = p_meet_id and r.user_id = a.user_id)
      and not exists (select 1 from public.invites i where i.meet_id = p_meet_id and i.user_id = a.user_id)
    group by a.user_id
    order by max(a.came_at) desc
    limit v_room
    on conflict (meet_id, user_id) do nothing;
  get diagnostics v_count = row_count;
  return v_count;
end;
$$;

revoke execute on function public.invite_past_drivers(text) from public, anon;
grant execute on function public.invite_past_drivers(text) to authenticated;

-- Invited phones hear a new invite straight away. Inserts respect row-level security (only the
-- invited driver and the organiser hear them); deletes carry only the opaque id (see above).
alter publication supabase_realtime add table public.invites;
