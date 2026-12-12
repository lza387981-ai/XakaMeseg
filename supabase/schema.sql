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


-- XakaCoin wallets and the XakaNFT collection.
create table if not exists public.xaka_wallets (
  user_id uuid primary key references auth.users(id) on delete cascade,
  balance bigint not null default 0 check (balance >= 0),
  updated_at timestamptz not null default now()
);
create table if not exists public.xaka_nft_items (
  id text primary key,
  name text not null,
  description text not null default '',
  price bigint not null check (price > 0),
  image_url text not null,
  active boolean not null default true,
  created_at timestamptz not null default now()
);
create table if not exists public.xaka_nft_ownership (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  item_id text not null references public.xaka_nft_items(id),
  purchased_at timestamptz not null default now(),
  request_id uuid not null,
  unique(user_id, request_id)
);
create table if not exists public.xaka_coin_transactions (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  amount bigint not null,
  reason text not null,
  reference_id uuid,
  created_at timestamptz not null default now()
);

insert into public.xaka_nft_items(id,name,description,price,image_url) values
('crystal-x','Crystal X','Кристалл энергии Xaka',250,'https://raw.githubusercontent.com/lza387981-ai/XakaMeseg/main/app/src/main/assets/nft/crystal-x.svg'),
('royal-crown','Royal Crown','Корона королевской коллекции',500,'https://raw.githubusercontent.com/lza387981-ai/XakaMeseg/main/app/src/main/assets/nft/royal-crown.svg'),
('neon-butterfly','Neon Butterfly','Неоновая бабочка',350,'https://raw.githubusercontent.com/lza387981-ai/XakaMeseg/main/app/src/main/assets/nft/neon-butterfly.svg'),
('dragon-egg','Dragon Egg','Редкое яйцо дракона',750,'https://raw.githubusercontent.com/lza387981-ai/XakaMeseg/main/app/src/main/assets/nft/dragon-egg.svg'),
('purple-aura','Purple Aura','Аура фиолетовой энергии',900,'https://raw.githubusercontent.com/lza387981-ai/XakaMeseg/main/app/src/main/assets/nft/purple-aura.svg'),
('xaka-star','Xaka Star','Звезда коллекционера',1200,'https://raw.githubusercontent.com/lza387981-ai/XakaMeseg/main/app/src/main/assets/nft/xaka-star.svg')
on conflict (id) do nothing;

alter table public.xaka_wallets enable row level security;
alter table public.xaka_nft_items enable row level security;
alter table public.xaka_nft_ownership enable row level security;
alter table public.xaka_coin_transactions enable row level security;

create policy "Users can read own XakaCoin wallet" on public.xaka_wallets for select to authenticated using ((select auth.uid())=user_id);
create policy "Authenticated users can browse active NFTs" on public.xaka_nft_items for select to authenticated using (active=true);
create policy "Authenticated users can view NFT collections" on public.xaka_nft_ownership for select to authenticated using (true);
create policy "Users can view own XakaCoin transactions" on public.xaka_coin_transactions for select to authenticated using ((select auth.uid())=user_id);

create or replace function private.create_xaka_wallet()
returns trigger language plpgsql security definer set search_path=''
as $$
begin
  insert into public.xaka_wallets(user_id,balance) values(new.id,1500) on conflict(user_id) do nothing;
  if found then
    insert into public.xaka_coin_transactions(user_id,amount,reason) values(new.id,1500,'welcome_bonus');
  end if;
  return new;
end;
$$;
create trigger on_profile_create_xaka_wallet after insert on public.profiles for each row execute function private.create_xaka_wallet();

create or replace function public.buy_xaka_nft(p_item_id text, p_request_id uuid)
returns jsonb language plpgsql security definer set search_path=''
as $$
declare
  v_user uuid := auth.uid();
  v_item public.xaka_nft_items%rowtype;
  v_balance bigint;
  v_ownership uuid;
begin
  if v_user is null then raise exception 'not_authenticated'; end if;
  if p_request_id is null then raise exception 'request_id_required'; end if;
  select id into v_ownership from public.xaka_nft_ownership where user_id=v_user and request_id=p_request_id;
  if v_ownership is not null then
    select balance into v_balance from public.xaka_wallets where user_id=v_user;
    return jsonb_build_object('ok',true,'already_processed',true,'balance',coalesce(v_balance,0),'ownership_id',v_ownership);
  end if;
  select * into v_item from public.xaka_nft_items where id=p_item_id and active=true;
  if not found then raise exception 'nft_not_available'; end if;
  insert into public.xaka_wallets(user_id,balance) values(v_user,1500) on conflict(user_id) do nothing;
  select balance into v_balance from public.xaka_wallets where user_id=v_user for update;
  if v_balance < v_item.price then raise exception 'insufficient_xakacoin'; end if;
  update public.xaka_wallets set balance=balance-v_item.price,updated_at=now() where user_id=v_user returning balance into v_balance;
  insert into public.xaka_nft_ownership(user_id,item_id,request_id) values(v_user,p_item_id,p_request_id) returning id into v_ownership;
  insert into public.xaka_coin_transactions(user_id,amount,reason,reference_id) values(v_user,-v_item.price,'nft_purchase',v_ownership);
  return jsonb_build_object('ok',true,'already_processed',false,'balance',v_balance,'ownership_id',v_ownership);
end;
$$;
revoke all on function public.buy_xaka_nft(text,uuid) from public,anon;
grant execute on function public.buy_xaka_nft(text,uuid) to authenticated;
