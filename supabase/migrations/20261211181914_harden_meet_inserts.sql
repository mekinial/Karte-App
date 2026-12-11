-- The daily limit counts created_at, so the server sets it (a client could send an old date).
-- Routes and stops get size limits so one meet can't be made huge.
create or replace function private.limit_new_meets()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  new.created_at := now();
  if (select count(*) from public.meets
      where organiser_id = new.organiser_id
        and created_at > now() - interval '1 day') >= 10 then
    raise exception 'You can create up to 10 meets a day' using errcode = 'P0001';
  end if;
  if (select count(*) from public.meets
      where organiser_id = new.organiser_id
        and starts_at > now()) >= 20 then
    raise exception 'You can have up to 20 upcoming meets' using errcode = 'P0001';
  end if;
  return new;
end;
$$;

create or replace function private.keep_created_at()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  new.created_at := old.created_at;
  return new;
end;
$$;

drop trigger if exists keep_created_at on public.meets;
create trigger keep_created_at
  before update on public.meets
  for each row execute function private.keep_created_at();

alter table public.meets
  add constraint meets_path_size check (jsonb_typeof(path) = 'array' and jsonb_array_length(path) <= 2000),
  add constraint meets_stops_size check (jsonb_typeof(stops) = 'array' and jsonb_array_length(stops) <= 10),
  add constraint meets_places_size check (pg_column_size(meeting_point) < 2000 and pg_column_size(destination) < 2000);
