-- Guest accounts are free to make, so cap how fast one account can add meets.
create index if not exists meets_organiser_created_idx on public.meets (organiser_id, created_at);

create or replace function private.limit_new_meets()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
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

drop trigger if exists limit_new_meets on public.meets;
create trigger limit_new_meets
  before insert on public.meets
  for each row execute function private.limit_new_meets();
