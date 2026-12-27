-- Only Video: 공유 주소(동기화 코드) 설정
-- Supabase Dashboard > SQL Editor에서 전체 실행하세요.
-- Authentication > Providers > Anonymous Sign-Ins도 활성화해야 합니다.

create extension if not exists pgcrypto with schema extensions;

create table if not exists public.only_video_rooms (
  room_id uuid primary key default gen_random_uuid(),
  code_hash text not null unique,
  playlists jsonb not null default '[]'::jsonb,
  created_by uuid not null references auth.users(id) on delete cascade,
  updated_at timestamptz not null default now()
);

create table if not exists public.only_video_room_members (
  room_id uuid not null references public.only_video_rooms(room_id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  joined_at timestamptz not null default now(),
  primary key (room_id, user_id)
);

alter table public.only_video_rooms enable row level security;
alter table public.only_video_room_members enable row level security;

drop policy if exists "Room members can read shared library" on public.only_video_rooms;
create policy "Room members can read shared library"
on public.only_video_rooms for select to authenticated
using (exists (
  select 1 from public.only_video_room_members m
  where m.room_id = only_video_rooms.room_id and m.user_id = auth.uid()
));

drop policy if exists "Room members can update shared library" on public.only_video_rooms;
create policy "Room members can update shared library"
on public.only_video_rooms for update to authenticated
using (exists (
  select 1 from public.only_video_room_members m
  where m.room_id = only_video_rooms.room_id and m.user_id = auth.uid()
))
with check (exists (
  select 1 from public.only_video_room_members m
  where m.room_id = only_video_rooms.room_id and m.user_id = auth.uid()
));

drop policy if exists "Users can read their room memberships" on public.only_video_room_members;
create policy "Users can read their room memberships"
on public.only_video_room_members for select to authenticated
using (user_id = auth.uid());

create or replace function public.create_only_video_room(p_code text)
returns uuid
language plpgsql
security definer
set search_path = public, extensions
as $$
declare
  v_room_id uuid;
  v_hash text;
begin
  if auth.uid() is null then raise exception 'Anonymous sign-in is required'; end if;
  if p_code is null or length(trim(p_code)) < 12 then raise exception 'Invalid sharing code'; end if;
  v_hash := encode(extensions.digest(upper(trim(p_code)), 'sha256'), 'hex');
  insert into public.only_video_rooms(code_hash, created_by)
  values (v_hash, auth.uid())
  returning room_id into v_room_id;
  insert into public.only_video_room_members(room_id, user_id)
  values (v_room_id, auth.uid());
  return v_room_id;
end;
$$;

create or replace function public.join_only_video_room(p_code text)
returns uuid
language plpgsql
security definer
set search_path = public, extensions
as $$
declare
  v_room_id uuid;
  v_hash text;
begin
  if auth.uid() is null then raise exception 'Anonymous sign-in is required'; end if;
  if p_code is null or length(trim(p_code)) < 12 then raise exception 'Invalid sharing code'; end if;
  v_hash := encode(extensions.digest(upper(trim(p_code)), 'sha256'), 'hex');
  select room_id into v_room_id
  from public.only_video_rooms where code_hash = v_hash;
  if v_room_id is null then raise exception 'Sharing code not found'; end if;
  insert into public.only_video_room_members(room_id, user_id)
  values (v_room_id, auth.uid())
  on conflict do nothing;
  return v_room_id;
end;
$$;

revoke all on function public.create_only_video_room(text) from public;
revoke all on function public.join_only_video_room(text) from public;
grant execute on function public.create_only_video_room(text) to authenticated;
grant execute on function public.join_only_video_room(text) to authenticated;

insert into storage.buckets (id, name, public, file_size_limit)
values ('only-video-files', 'only-video-files', false, 524288000)
on conflict (id) do update set public = false, file_size_limit = 524288000;

drop policy if exists "Users can read their own Only Video files" on storage.objects;
drop policy if exists "Users can upload their own Only Video files" on storage.objects;
drop policy if exists "Users can update their own Only Video files" on storage.objects;
drop policy if exists "Users can delete their own Only Video files" on storage.objects;
drop policy if exists "Room members can read Only Video files" on storage.objects;
drop policy if exists "Room members can upload Only Video files" on storage.objects;
drop policy if exists "Room members can update Only Video files" on storage.objects;
drop policy if exists "Room members can delete Only Video files" on storage.objects;

create policy "Room members can read Only Video files"
on storage.objects for select to authenticated
using (
  bucket_id = 'only-video-files'
  and exists (
    select 1 from public.only_video_room_members m
    where m.room_id::text = (storage.foldername(name))[1]
      and m.user_id = auth.uid()
  )
);

create policy "Room members can upload Only Video files"
on storage.objects for insert to authenticated
with check (
  bucket_id = 'only-video-files'
  and exists (
    select 1 from public.only_video_room_members m
    where m.room_id::text = (storage.foldername(name))[1]
      and m.user_id = auth.uid()
  )
);

create policy "Room members can update Only Video files"
on storage.objects for update to authenticated
using (
  bucket_id = 'only-video-files'
  and exists (
    select 1 from public.only_video_room_members m
    where m.room_id::text = (storage.foldername(name))[1]
      and m.user_id = auth.uid()
  )
)
with check (
  bucket_id = 'only-video-files'
  and exists (
    select 1 from public.only_video_room_members m
    where m.room_id::text = (storage.foldername(name))[1]
      and m.user_id = auth.uid()
  )
);

create policy "Room members can delete Only Video files"
on storage.objects for delete to authenticated
using (
  bucket_id = 'only-video-files'
  and exists (
    select 1 from public.only_video_room_members m
    where m.room_id::text = (storage.foldername(name))[1]
      and m.user_id = auth.uid()
  )
);
