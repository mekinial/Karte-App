-- Who came on each drive, for the organiser's past drives. Each phone records only its own
-- driver: once when it sets off with the convoy, and again when it reaches the finish.
-- Only that driver and the meet's organiser can read a row. Rows go when the meet, the convoy
-- or the driver's account is deleted.
create table public.attendance (
  convoy_id uuid not null references public.convoys (id) on delete cascade,
  user_id uuid not null default auth.uid() references public.profiles (id) on delete cascade,
  came_at timestamptz not null default now(),
  arrived_at timestamptz,
  primary key (convoy_id, user_id)
);
create index attendance_user on public.attendance (user_id);

alter table public.attendance enable row level security;

create policy "drivers and organisers see attendance" on public.attendance
  for select to authenticated
  using (
    (select auth.uid()) = user_id
    or exists (
      select 1 from public.convoys c join public.meets m on m.id = c.meet_id
      where c.id = attendance.convoy_id and m.organiser_id = (select auth.uid())
    )
  );

-- Records that you drove in a convoy (and, with p_arrived, that you reached the finish).
-- Only drivers going to the meet, while the convoy is live or just ended.
create or replace function public.record_attendance(p_convoy_id uuid, p_arrived boolean default false)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user uuid := auth.uid();
begin
  if v_user is null then
    raise exception 'sign in first';
  end if;
  if not exists (
    select 1 from public.convoys c
      join public.rsvps r on r.meet_id = c.meet_id
    where c.id = p_convoy_id
      and c.started_at > now() - interval '12 hours'
      and (c.ended_at is null or c.ended_at > now() - interval '15 minutes')
      and r.user_id = v_user and r.status = 'going'
  ) then
    raise exception 'only drivers in this convoy can record attendance';
  end if;
  insert into public.attendance (convoy_id, user_id, arrived_at)
    values (p_convoy_id, v_user, case when p_arrived then now() end)
    on conflict (convoy_id, user_id)
    do update set arrived_at = coalesce(public.attendance.arrived_at, excluded.arrived_at);
end;
$$;

revoke execute on function public.record_attendance(uuid, boolean) from public, anon;
grant execute on function public.record_attendance(uuid, boolean) to authenticated;
revoke insert, update, delete on public.attendance from anon, authenticated;
