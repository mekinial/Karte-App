-- A convoy nobody ended stops counting as live after 12 hours: the channel closes to everyone,
-- and Start convoy begins a fresh one.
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

create or replace function private.can_use_convoy_channel(p_topic text)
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
      and c.started_at > now() - interval '12 hours'
      and r.user_id = auth.uid() and r.status = 'going'
  );
end;
$$;
