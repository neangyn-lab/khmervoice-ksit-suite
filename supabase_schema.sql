-- KhmerVoice AI Suite — Idempotent Supabase Schema
-- Safe to run multiple times in Supabase SQL Editor.

create table if not exists public.meetings (
    id text primary key,
    title text not null default 'Meeting Session',
    created_at timestamptz not null default now(),
    duration_sec integer not null default 0,
    speakers_json jsonb not null default '{}'::jsonb,
    timeline_json jsonb not null default '[]'::jsonb,
    transcript_text text not null default '',
    minutes_text text not null default ''
);

create index if not exists idx_meetings_created_at
    on public.meetings (created_at desc);

create table if not exists public.app_releases (
    id bigserial primary key,
    version_code integer not null unique,
    version_name text not null,
    apk_url text not null,
    release_notes text not null default '',
    created_at timestamptz not null default now()
);

create index if not exists idx_app_releases_version_code
    on public.app_releases (version_code desc);

-- Enable Row Level Security (RLS)
alter table public.meetings enable row level security;
alter table public.app_releases enable row level security;

-- Meetings policies (anon/authenticated sync for personal/team workspace; tighten with auth.uid() for multi-tenant prod)
drop policy if exists "meetings_select_all" on public.meetings;
create policy "meetings_select_all"
    on public.meetings for select
    using (true);

drop policy if exists "meetings_insert_all" on public.meetings;
create policy "meetings_insert_all"
    on public.meetings for insert
    with check (true);

drop policy if exists "meetings_update_all" on public.meetings;
create policy "meetings_update_all"
    on public.meetings for update
    using (true)
    with check (true);

-- App releases policies (public read for OTA updater)
drop policy if exists "app_releases_read_all" on public.app_releases;
create policy "app_releases_read_all"
    on public.app_releases for select
    using (true);

-- Seed initial release record safely
insert into public.app_releases (version_code, version_name, apk_url, release_notes)
values (
    1,
    '1.0.0',
    'https://github.com/yenneangchea/khmervoice-ksit-suite/releases/latest/download/KhmerVoiceAISuite.apk',
    'Initial release'
)
on conflict (version_code) do nothing;

