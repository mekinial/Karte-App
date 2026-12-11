-- Phones listen for changes to meets and answers so lists update straight away.
-- Postgres Changes respects row-level security, so each phone only hears what it may read.
alter publication supabase_realtime add table public.meets, public.rsvps;
