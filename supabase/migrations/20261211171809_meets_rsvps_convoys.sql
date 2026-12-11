-- Regroup: meets, RSVPs and live convoys. Positions are never stored: they go over
-- Realtime broadcast on a private channel "convoy:<id>" (see policies at the end).

create table public.profiles (
  id uuid primary key references auth.users (id) on delete cascade,
  display_name text not null check (char_length(display_name) between 1 and 40),
  car text not null default '' check (char_length(car) <= 60),
  created_at timestamptz not null default now()
);

create table public.meets (
  id text primary key check (id ~ '^[a-z0-9-]{1,80}$'),
  title text not null check (char_length(title) between 1 and 80),
  organiser_id uuid not null default auth.uid() references public.profiles (id) on delete cascade,
  starts_at timestamptz not null,
  meeting_point jsonb not null,
  stops jsonb not null default '[]'::jsonb,
  destination jsonb not null,
  path jsonb not null default '[]'::jsonb,
  max_cars int not null check (max_cars between 2 and 50),
  notes text not null default '' check (char_length(notes) <= 500),
  created_at timestamptz not null default now()
);
create index meets_starts_at on public.meets (starts_at);
create index meets_organiser on public.meets (organiser_id);

create table public.rsvps (
  meet_id text not null references public.meets (id) on delete cascade,
  user_id uuid not null default auth.uid() references public.profiles (id) on delete cascade,
  status text not null check (status in ('going', 'maybe', 'not_going')),
  car text not null default '' check (char_length(car) <= 60),
  updated_at timestamptz not null default now(),
  primary key (meet_id, user_id)
);
create index rsvps_user on public.rsvps (user_id);

create table public.convoys (
  id uuid primary key default gen_random_uuid(),
  meet_id text not null references public.meets (id) on delete cascade,
  started_by uuid not null default auth.uid() references public.profiles (id) on delete cascade,
  started_at timestamptz not null default now(),
  ended_at timestamptz
);
-- One live drive per meet.
create unique index convoys_one_live on public.convoys (meet_id) where ended_at is null;
create index convoys_started_by on public.convoys (started_by);

alter table public.profiles enable row level security;
alter table public.meets enable row level security;
alter table public.rsvps enable row level security;
alter table public.convoys enable row level security;

-- Profiles: everyone signed in can see names and cars; you edit only your own.
create policy "profiles are visible to signed-in users" on public.profiles
  for select to authenticated using (true);
create policy "you create your own profile" on public.profiles
  for insert to authenticated with check ((select auth.uid()) = id);
create policy "you edit your own profile" on public.profiles
  for update to authenticated using ((select auth.uid()) = id) with check ((select auth.uid()) = id);

-- Meets: readable by signed-in users (invite links open them); only the organiser changes them.
create policy "meets are visible to signed-in users" on public.meets
  for select to authenticated using (true);
create policy "organisers create meets" on public.meets
  for insert to authenticated with check ((select auth.uid()) = organiser_id);
create policy "organisers edit their meets" on public.meets
  for update to authenticated using ((select auth.uid()) = organiser_id) with check ((select auth.uid()) = organiser_id);
create policy "organisers delete their meets" on public.meets
  for delete to authenticated using ((select auth.uid()) = organiser_id);

-- RSVPs: readable by signed-in users; written only through public.rsvp(), which enforces the car cap.
create policy "rsvps are visible to signed-in users" on public.rsvps
  for select to authenticated using (true);
create policy "you remove your own rsvp" on public.rsvps
  for delete to authenticated using ((select auth.uid()) = user_id);

-- Convoys: readable by signed-in users; started and ended through functions below.
create policy "convoys are visible to signed-in users" on public.convoys
  for select to authenticated using (true);

-- Answer a meet. Returns false (and changes nothing) when asking for a spot in a full meet.
create or replace function public.rsvp(p_meet_id text, p_status text, p_car text default '')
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
    raise exception 'sign in first';
  end if;
  if p_status not in ('going', 'maybe', 'not_going') then
    raise exception 'unknown answer %', p_status;
  end if;
  -- Lock the meet so two last-spot answers can't both get in.
  select max_cars into v_max from public.meets where id = p_meet_id for update;
  if v_max is null then
    raise exception 'no such meet';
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

-- Organisers are going to their own meet.
create or replace function public.add_organiser_rsvp()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  insert into public.rsvps (meet_id, user_id, status, car)
    select new.id, new.organiser_id, 'going', p.car from public.profiles p where p.id = new.organiser_id
    on conflict do nothing;
  return new;
end;
$$;
create trigger meets_add_organiser after insert on public.meets
  for each row execute function public.add_organiser_rsvp();

-- Start (or join) the meet's live convoy. Only drivers who are going may.
create or replace function public.start_convoy(p_meet_id text)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user uuid := auth.uid();
  v_id uuid;
begin
  if not exists (select 1 from public.rsvps where meet_id = p_meet_id and user_id = v_user and status = 'going') then
    raise exception 'only drivers going to this meet can start its convoy';
  end if;
  select id into v_id from public.convoys where meet_id = p_meet_id and ended_at is null;
  if v_id is null then
    insert into public.convoys (meet_id, started_by) values (p_meet_id, v_user)
      on conflict do nothing
      returning id into v_id;
    if v_id is null then
      select id into v_id from public.convoys where meet_id = p_meet_id and ended_at is null;
    end if;
  end if;
  return v_id;
end;
$$;

-- End the drive for everyone: the organiser or whoever started it.
create or replace function public.end_convoy(p_convoy_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  update public.convoys c set ended_at = now()
    where c.id = p_convoy_id and c.ended_at is null
      and (c.started_by = auth.uid()
           or exists (select 1 from public.meets m where m.id = c.meet_id and m.organiser_id = auth.uid()));
end;
$$;

-- Who may use a convoy's realtime channel: drivers going to its meet, while it is live.
create or replace function public.can_use_convoy_channel(p_topic text)
returns boolean
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_id uuid;
begin
  if p_topic is null or p_topic !~ '^convoy:[0-9a-f-]{36}$' then
    return false;
  end if;
  v_id := substring(p_topic from 8)::uuid;
  return exists (
    select 1 from public.convoys c
      join public.rsvps r on r.meet_id = c.meet_id
    where c.id = v_id and c.ended_at is null
      and r.user_id = auth.uid() and r.status = 'going'
  );
end;
$$;

revoke execute on function public.rsvp(text, text, text) from public, anon;
revoke execute on function public.start_convoy(text) from public, anon;
revoke execute on function public.end_convoy(uuid) from public, anon;
revoke execute on function public.can_use_convoy_channel(text) from public, anon;
revoke execute on function public.add_organiser_rsvp() from public, anon, authenticated;
grant execute on function public.rsvp(text, text, text) to authenticated;
grant execute on function public.start_convoy(text) to authenticated;
grant execute on function public.end_convoy(uuid) to authenticated;
grant execute on function public.can_use_convoy_channel(text) to authenticated;

-- Private realtime channels: only going drivers can send or hear positions and quick calls.
create policy "going drivers hear their convoy" on realtime.messages
  for select to authenticated
  using (realtime.messages.extension = 'broadcast' and public.can_use_convoy_channel((select realtime.topic())));
create policy "going drivers talk to their convoy" on realtime.messages
  for insert to authenticated
  with check (realtime.messages.extension = 'broadcast' and public.can_use_convoy_channel((select realtime.topic())));
