-- Found in the security audit of 12 December 2026.
-- 1. Only the organiser ends a drive for everyone (the apps already only offer it to them).
-- 2. A convoy can only be started from 2 hours before the meet until 12 hours after it starts.
-- 3. Deleting your account no longer deletes a convoy you started on someone else's meet
--    (and with it everyone's attendance on that drive).
-- 4. Table permissions the apps never use are taken away; writes to convoys and answers go
--    through the functions only.

create or replace function public.end_convoy(p_convoy_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  update public.convoys c set ended_at = now()
    where c.id = p_convoy_id and c.ended_at is null
      and exists (select 1 from public.meets m where m.id = c.meet_id and m.organiser_id = auth.uid());
end;
$$;

create or replace function public.start_convoy(p_meet_id text)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_user uuid := auth.uid();
  v_starts timestamptz;
  v_id uuid;
begin
  if not exists (select 1 from public.rsvps where meet_id = p_meet_id and user_id = v_user and status = 'going') then
    raise exception 'only drivers going to this meet can start its convoy';
  end if;
  select starts_at into v_starts from public.meets where id = p_meet_id;
  if now() < v_starts - interval '2 hours' then
    raise exception 'The convoy opens 2 hours before the meet' using errcode = 'P0001';
  end if;
  if now() > v_starts + interval '12 hours' then
    raise exception 'This meet is over' using errcode = 'P0001';
  end if;
  update public.convoys set ended_at = now()
    where meet_id = p_meet_id and ended_at is null and started_at < now() - interval '12 hours';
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

alter table public.convoys alter column started_by drop not null;
alter table public.convoys drop constraint convoys_started_by_fkey;
alter table public.convoys add constraint convoys_started_by_fkey
  foreign key (started_by) references public.profiles (id) on delete set null;

revoke truncate, trigger, references on all tables in schema public from anon, authenticated;
revoke all on all tables in schema public from anon;
revoke insert, update, delete on public.convoys from authenticated;
revoke insert, update on public.rsvps from authenticated;
