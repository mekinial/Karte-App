-- "Make a new invite link": for when a meet's link has been shared too widely.
--
-- The organiser swaps the meet's link token for a fresh one. The old link then stops working for
-- anyone new: get_meet_by_link() and rsvp() compare against the token in private.meet_links, which
-- now holds only the new one. Drivers who already answered (a row in rsvps) or were invited (a row
-- in invites) keep the meet: private.can_see_meet() and the select policies on meets, rsvps and
-- convoys never look at the token.
--
-- The new token is made the same way as the column default in invite_only_meets: 64 hex characters
-- from two random UUIDs (244 random bits), with gen_random_uuid(), built into Postgres.

create or replace function public.new_meet_link(p_meet_id text)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_token text;
begin
  if auth.uid() is null then
    raise exception 'Sign in first' using errcode = 'P0001';
  end if;
  update private.meet_links l
    set token = replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', ''),
        created_at = now()
    from public.meets m
    where l.meet_id = p_meet_id and m.id = l.meet_id and m.organiser_id = auth.uid()
    returning l.token into v_token;
  -- Every meet gets a link row as it is created; make one if it is missing all the same.
  if v_token is null then
    insert into private.meet_links (meet_id)
      select m.id from public.meets m where m.id = p_meet_id and m.organiser_id = auth.uid()
      on conflict (meet_id) do nothing
      returning token into v_token;
  end if;
  -- The same words whether the meet doesn't exist or isn't yours.
  if v_token is null then
    raise exception 'Only the organiser can make a new invite link' using errcode = 'P0001';
  end if;
  return v_token;
end;
$$;
revoke execute on function public.new_meet_link(text) from public, anon;
grant execute on function public.new_meet_link(text) to authenticated;
