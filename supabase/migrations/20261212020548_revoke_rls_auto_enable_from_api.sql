-- Supabase's helper that switches on row-level security for new tables. It runs as an event
-- trigger, so nobody needs to call it through the API.
revoke execute on function public.rls_auto_enable() from public, anon, authenticated;
