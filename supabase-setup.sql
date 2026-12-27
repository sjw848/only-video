-- Only Video: Supabase 초기 설정
-- Supabase Dashboard > SQL Editor에서 전체 실행하세요.

create table if not exists public.only_video_library (
  user_id uuid primary key references auth.users(id) on delete cascade,
  playlists jsonb not null default '[]'::jsonb,
  updated_at timestamptz not null default now()
);

alter table public.only_video_library enable row level security;

drop policy if exists "Users can read their own Only Video library" on public.only_video_library;
create policy "Users can read their own Only Video library"
on public.only_video_library for select
to authenticated
using (auth.uid() = user_id);

drop policy if exists "Users can insert their own Only Video library" on public.only_video_library;
create policy "Users can insert their own Only Video library"
on public.only_video_library for insert
to authenticated
with check (auth.uid() = user_id);

drop policy if exists "Users can update their own Only Video library" on public.only_video_library;
create policy "Users can update their own Only Video library"
on public.only_video_library for update
to authenticated
using (auth.uid() = user_id)
with check (auth.uid() = user_id);

insert into storage.buckets (id, name, public, file_size_limit)
values ('only-video-files', 'only-video-files', false, 524288000)
on conflict (id) do update set public = false, file_size_limit = 524288000;

drop policy if exists "Users can read their own Only Video files" on storage.objects;
create policy "Users can read their own Only Video files"
on storage.objects for select
to authenticated
using (bucket_id = 'only-video-files' and (storage.foldername(name))[1] = auth.uid()::text);

drop policy if exists "Users can upload their own Only Video files" on storage.objects;
create policy "Users can upload their own Only Video files"
on storage.objects for insert
to authenticated
with check (bucket_id = 'only-video-files' and (storage.foldername(name))[1] = auth.uid()::text);

drop policy if exists "Users can update their own Only Video files" on storage.objects;
create policy "Users can update their own Only Video files"
on storage.objects for update
to authenticated
using (bucket_id = 'only-video-files' and (storage.foldername(name))[1] = auth.uid()::text)
with check (bucket_id = 'only-video-files' and (storage.foldername(name))[1] = auth.uid()::text);

drop policy if exists "Users can delete their own Only Video files" on storage.objects;
create policy "Users can delete their own Only Video files"
on storage.objects for delete
to authenticated
using (bucket_id = 'only-video-files' and (storage.foldername(name))[1] = auth.uid()::text);
