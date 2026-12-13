-- Found in the security audit: the organiser could start and end a meet's convoy in a loop,
-- adding a convoys row every time. A real drive is restarted a few times at most, so cap how
-- many convoys one meet can start in an hour. Joining a convoy that is already running adds
-- no row and is never limited. Convoys are only added by start_convoy (inserts are revoked).
create index if not exists convoys_meet_started on public.convoys (meet_id, started_at);

create or replace function private.limit_new_convoys()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  if (select count(*) from public.convoys
      where meet_id = new.meet_id
        and started_at > now() - interval '1 hour') >= 10 then
    raise exception 'This convoy has been restarted too often. Try again in an hour' using errcode = 'P0001';
  end if;
  return new;
end;
$$;

drop trigger if exists limit_new_convoys on public.convoys;
create trigger limit_new_convoys
  before insert on public.convoys
  for each row execute function private.limit_new_convoys();
