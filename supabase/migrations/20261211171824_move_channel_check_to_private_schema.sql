create schema if not exists private;
revoke all on schema private from public, anon;
grant usage on schema private to authenticated;

drop policy "going drivers hear their convoy" on realtime.messages;
drop policy "going drivers talk to their convoy" on realtime.messages;
alter function public.can_use_convoy_channel(text) set schema private;

create policy "going drivers hear their convoy" on realtime.messages
  for select to authenticated
  using (realtime.messages.extension = 'broadcast' and private.can_use_convoy_channel((select realtime.topic())));
create policy "going drivers talk to their convoy" on realtime.messages
  for insert to authenticated
  with check (realtime.messages.extension = 'broadcast' and private.can_use_convoy_channel((select realtime.topic())));
