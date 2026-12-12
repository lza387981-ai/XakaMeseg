-- XakaMeseg schema, synchronized with the active Supabase project.
-- Run in Supabase Dashboard -> SQL Editor for a fresh project.

create extension if not exists pgcrypto;

create table if not exists public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  email text,
  username text unique,
  display_name text not null default '',
  avatar_url text,
  bio text not null default '',
  is_online boolean not null default false,
  last_seen_at timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table if not exists public.conversations (
  id uuid primary key default gen_random_uuid(),
  participant_one uuid not null references auth.users(id) on delete cascade,
  participant_two uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  constraint conversations_distinct_users check (participant_one <> participant_two),
  constraint conversations_canonical_order check (participant_one < participant_two),
  constraint conversations_unique_pair unique (participant_one, participant_two)
);

create table if not exists public.messages (
  id uuid primary key default gen_random_uuid(),
  conversation_id uuid not null references public.conversations(id) on delete cascade,
  sender_id uuid not null references auth.users(id) on delete cascade,
  body text not null check (char_length(body) between 1 and 10000),
  created_at timestamptz not null default now(),
  edited_at timestamptz
);

create index if not exists conversations_participant_one_idx
  on public.conversations(participant_one);
create index if not exists conversations_participant_two_idx
  on public.conversations(participant_two);
create index if not exists messages_conversation_created_idx
  on public.messages(conversation_id, created_at desc);
create index if not exists messages_sender_id_idx
  on public.messages(sender_id);
create index if not exists profiles_username_search_idx
  on public.profiles(lower(username));

-- A private trigger function creates a profile whenever Supabase Auth creates a user.
create schema if not exists private;
revoke all on schema private from public, anon, authenticated;

create or replace function private.handle_new_xakameseg_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  insert into public.profiles (id, email, display_name)
  values (new.id, new.email, coalesce(new.raw_user_meta_data ->> 'display_name', ''))
  on conflict (id) do update set email = excluded.email;
  return new;
end;
$$;

revoke all on function private.handle_new_xakameseg_user() from public, anon, authenticated;

drop trigger if exists on_auth_user_created_xakameseg on auth.users;
create trigger on_auth_user_created_xakameseg
after insert on auth.users
for each row execute function private.handle_new_xakameseg_user();

alter table public.profiles enable row level security;
alter table public.conversations enable row level security;
alter table public.messages enable row level security;

drop policy if exists "Authenticated users can view profiles" on public.profiles;
create policy "Authenticated users can view profiles"
on public.profiles for select to authenticated
using (true);

drop policy if exists "Users can update their own profile" on public.profiles;
create policy "Users can update their own profile"
on public.profiles for update to authenticated
using ((select auth.uid()) = id)
with check ((select auth.uid()) = id);

drop policy if exists "Participants can view conversations" on public.conversations;
create policy "Participants can view conversations"
on public.conversations for select to authenticated
using ((select auth.uid()) = participant_one or (select auth.uid()) = participant_two);

drop policy if exists "Users can create conversations they participate in" on public.conversations;
create policy "Users can create conversations they participate in"
on public.conversations for insert to authenticated
with check (
  ((select auth.uid()) = participant_one or (select auth.uid()) = participant_two)
  and participant_one < participant_two
);

drop policy if exists "Participants can view messages" on public.messages;
create policy "Participants can view messages"
on public.messages for select to authenticated
using (exists (
  select 1 from public.conversations c
  where c.id = conversation_id
    and ((select auth.uid()) = c.participant_one or (select auth.uid()) = c.participant_two)
));

drop policy if exists "Participants can send messages as themselves" on public.messages;
create policy "Participants can send messages as themselves"
on public.messages for insert to authenticated
with check (
  sender_id = (select auth.uid())
  and exists (
    select 1 from public.conversations c
    where c.id = conversation_id
      and ((select auth.uid()) = c.participant_one or (select auth.uid()) = c.participant_two)
  )
);

-- Enable Realtime for live message updates, if it is not already enabled.
do $$
begin
  if not exists (
    select 1 from pg_publication_tables
    where pubname = 'supabase_realtime'
      and schemaname = 'public'
      and tablename = 'messages'
  ) then
    alter publication supabase_realtime add table public.messages;
  end if;
end;
$$;
