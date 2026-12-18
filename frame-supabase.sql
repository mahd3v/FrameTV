-- ============================================================
-- فریم (Frame) — راه‌اندازی Supabase برای پنل کاربری
-- این فایل را یک بار در داشبورد Supabase اجرا کن:
--   SQL Editor > New query > کل متن را بچسبان > Run
--
-- مهم: تأیید ایمیل باید خاموش باشد، چون اپ با ایمیل مصنوعی
-- username@frame.app ثبت‌نام می‌کند و ایمیلی برای تأیید نمی‌رسد:
--   Authentication > Providers > Email > Confirm email = OFF
--
-- کلید anon/publishable را از Project Settings > API Keys بردار
-- و در اپ، تب «فریم من» > «اتصال Supabase» بچسبان.
-- ============================================================

-- جدول پروفایل: هر کاربر فقط ردیف خودش را می‌بیند و عوض می‌کند (RLS)
create table if not exists public.profiles (
    id                uuid primary key references auth.users (id) on delete cascade,
    username          text not null unique
                      check (username ~ '^[a-z0-9_]{3,20}$'),
    display_name      text not null default '',
    avatar            text,                       -- عکس پروفایل به‌صورت data URL کوچک
    favorites         jsonb not null default '[]'::jsonb,
    continue_watching jsonb not null default '[]'::jsonb,
    created_at        timestamptz not null default now(),
    updated_at        timestamptz not null default now()
);

alter table public.profiles enable row level security;

drop policy if exists "profiles_select_own" on public.profiles;
drop policy if exists "profiles_insert_own" on public.profiles;
drop policy if exists "profiles_update_own" on public.profiles;

create policy "profiles_select_own"
    on public.profiles for select
    to authenticated
    using (auth.uid() = id);

create policy "profiles_insert_own"
    on public.profiles for insert
    to authenticated
    with check (auth.uid() = id);

create policy "profiles_update_own"
    on public.profiles for update
    to authenticated
    using (auth.uid() = id)
    with check (auth.uid() = id);

-- دسترسی API فقط برای کاربر واردشده؛ RLS بالا ردیف‌ها را محدود می‌کند
grant select, insert, update on public.profiles to authenticated;

-- چک یکتا بودن نام کاربری قبل از ثبت‌نام (بدون لو دادن اطلاعات کاربرها)
create or replace function public.username_available(p_username text)
returns boolean
language sql
security definer
set search_path = public
as $$
    select not exists (
        select 1 from public.profiles where username = lower(p_username)
    );
$$;

revoke all on function public.username_available(text) from public;
grant execute on function public.username_available(text) to anon, authenticated;

-- ساخت خودکار پروفایل هنگام ثبت‌نام؛ اگر نام کاربری تکراری باشد
-- کل ثبت‌نام رد می‌شود و حساب نصفه ساخته نمی‌شود
create or replace function public.handle_new_frame_user()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
    insert into public.profiles (id, username, display_name)
    values (
        new.id,
        lower(coalesce(new.raw_user_meta_data ->> 'username',
                       split_part(new.email, '@', 1))),
        coalesce(new.raw_user_meta_data ->> 'display_name', '')
    )
    on conflict (id) do nothing;
    return new;
end;
$$;

drop trigger if exists on_auth_user_created_frame on auth.users;
create trigger on_auth_user_created_frame
    after insert on auth.users
    for each row execute function public.handle_new_frame_user();

-- تازه شدن updated_at با هر تغییر پروفایل/همگام‌سازی
create or replace function public.touch_profiles_updated_at()
returns trigger
language plpgsql
as $$
begin
    new.updated_at = now();
    return new;
end;
$$;

drop trigger if exists profiles_touch_updated_at on public.profiles;
create trigger profiles_touch_updated_at
    before update on public.profiles
    for each row execute function public.touch_profiles_updated_at();
