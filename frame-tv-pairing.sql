-- ============================================================
-- فریم تلویزیون (Frame TV) — اتصال حساب با کد/QR
-- این فایل را یک بار در داشبورد Supabase اجرا کن:
--   SQL Editor > New query > کل متن را بچسبان > Run
-- (جدول profiles از قبل با frame-supabase.sql ساخته شده است)
--
-- روش کار: تلویزیون یک کد ۸حرفی + QR نشان می‌دهد. کاربر در اپ
-- گوشی (فریم من > اتصال تلویزیون) کد را وارد و تأیید می‌کند.
-- تلویزیون توکن دستگاه خودش را دارد؛ نشست گوشی دست نمی‌خورد.
-- جدول‌ها RLS دارند و هیچ دسترسی مستقیم ندارند؛ فقط تابع‌های
-- زیر (security definer) با چک کد/توکن کار می‌کنند.
-- ============================================================

create extension if not exists pgcrypto;

-- درخواست اتصال در حال انتظار (۱۰ دقیقه اعتبار)
create table if not exists public.tv_pairings (
    code             text primary key,
    secret_hash      text not null,   -- هش راز تلویزیون (برای پرسیدن نتیجه)
    device_token_hash text not null,  -- هش توکن دستگاه تلویزیون
    status           text not null default 'pending'
                     check (status in ('pending', 'approved')),
    user_id          uuid references auth.users (id) on delete cascade,
    username         text,
    display_name     text,
    expires_at       timestamptz not null default now() + interval '10 minutes',
    created_at       timestamptz not null default now()
);

-- تلویزیون‌های وصل‌شده به هر حساب
create table if not exists public.tv_devices (
    id         uuid primary key default gen_random_uuid(),
    user_id    uuid not null references auth.users (id) on delete cascade,
    token_hash text not null unique,
    created_at timestamptz not null default now(),
    last_seen  timestamptz not null default now()
);

alter table public.tv_pairings enable row level security;
alter table public.tv_devices  enable row level security;
-- هیچ policy مستقیمی نیست: anon/authenticated به جدول‌ها دسترسی ندارند،
-- فقط از راه تابع‌های زیر.

-- ساخت درخواست اتصال (تلویزیون، بدون ورود)
create or replace function public.tv_pair_create(
    p_code text, p_secret text, p_device_token_hash text)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
begin
    delete from public.tv_pairings where expires_at < now();
    insert into public.tv_pairings (code, secret_hash, device_token_hash)
    values (upper(p_code),
            encode(digest(p_secret, 'sha256'), 'hex'),
            p_device_token_hash)
    on conflict (code) do nothing;
    return found;
end;
$$;

-- تأیید کد از اپ گوشی (کاربر واردشده)
create or replace function public.tv_pair_approve(p_code text)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
    v_pair public.tv_pairings%rowtype;
    v_username text;
    v_name text;
begin
    if auth.uid() is null then
        return false;
    end if;
    select * into v_pair from public.tv_pairings
     where code = upper(p_code) and status = 'pending' and expires_at > now()
     for update;
    if not found then
        return false;
    end if;
    select username, display_name into v_username, v_name
      from public.profiles where id = auth.uid();
    insert into public.tv_devices (user_id, token_hash)
    values (auth.uid(), v_pair.device_token_hash)
    on conflict (token_hash) do update
        set user_id = excluded.user_id, last_seen = now();
    update public.tv_pairings
       set status = 'approved', user_id = auth.uid(),
           username = v_username, display_name = v_name
     where code = v_pair.code;
    return true;
end;
$$;

-- پرسیدن نتیجه از تلویزیون؛ بعد از تحویل نتیجه، ردیف پاک می‌شود
create or replace function public.tv_pair_poll(p_code text, p_secret text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    v_pair public.tv_pairings%rowtype;
begin
    select * into v_pair from public.tv_pairings
     where code = upper(p_code)
       and secret_hash = encode(digest(p_secret, 'sha256'), 'hex');
    if not found then
        return jsonb_build_object('status', 'not_found');
    end if;
    if v_pair.expires_at < now() then
        delete from public.tv_pairings where code = v_pair.code;
        return jsonb_build_object('status', 'expired');
    end if;
    if v_pair.status = 'approved' then
        delete from public.tv_pairings where code = v_pair.code;
        return jsonb_build_object('status', 'approved',
                                  'username', v_pair.username,
                                  'display_name', v_pair.display_name);
    end if;
    return jsonb_build_object('status', 'pending');
end;
$$;

-- گرفتن پروفایل و همگام‌سازی تلویزیون با توکن دستگاه
create or replace function public.tv_profile_get(p_device_token text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    v_user uuid;
    v_row jsonb;
begin
    select user_id into v_user from public.tv_devices
     where token_hash = encode(digest(p_device_token, 'sha256'), 'hex');
    if v_user is null then
        return null;
    end if;
    update public.tv_devices set last_seen = now()
     where token_hash = encode(digest(p_device_token, 'sha256'), 'hex');
    select jsonb_build_object(
               'username', username, 'display_name', display_name,
               'avatar', avatar, 'favorites', favorites,
               'continue_watching', continue_watching)
      into v_row
      from public.profiles where id = v_user;
    return v_row;
end;
$$;

create or replace function public.tv_profile_push(
    p_device_token text, p_favorites jsonb, p_continue jsonb)
returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
    v_user uuid;
begin
    select user_id into v_user from public.tv_devices
     where token_hash = encode(digest(p_device_token, 'sha256'), 'hex');
    if v_user is null then
        return false;
    end if;
    update public.profiles
       set favorites = coalesce(p_favorites, favorites),
           continue_watching = coalesce(p_continue, continue_watching)
     where id = v_user;
    return found;
end;
$$;

-- قطع اتصال تلویزیون (خروج از حساب روی تلویزیون)
create or replace function public.tv_device_revoke(p_device_token text)
returns boolean
language sql
security definer
set search_path = public
as $$
    delete from public.tv_devices
     where token_hash = encode(digest(p_device_token, 'sha256'), 'hex')
    returning true;
$$;

revoke all on function public.tv_pair_create(text, text, text) from public;
revoke all on function public.tv_pair_approve(text) from public;
revoke all on function public.tv_pair_poll(text, text) from public;
revoke all on function public.tv_profile_get(text) from public;
revoke all on function public.tv_profile_push(text, jsonb, jsonb) from public;
revoke all on function public.tv_device_revoke(text) from public;

grant execute on function public.tv_pair_create(text, text, text) to anon, authenticated;
grant execute on function public.tv_pair_approve(text) to authenticated;
grant execute on function public.tv_pair_poll(text, text) to anon, authenticated;
grant execute on function public.tv_profile_get(text) to anon, authenticated;
grant execute on function public.tv_profile_push(text, jsonb, jsonb) to anon, authenticated;
grant execute on function public.tv_device_revoke(text) to anon, authenticated;
