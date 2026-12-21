-- 家长端为孩子设定/上传番茄钟提醒音乐，并放行已绑定任务端设备读取曲库与家庭音乐。
-- 前置：已执行 20260914_alarm_background_music_storage.sql 与 20260914_alarm_family_background_music.sql。
-- 部署顺序：先在目标 Supabase SQL Editor 执行本文件，再安装新版家长端与任务端。

begin;

-- 一、扩展背景音乐只读权限函数：向后兼容 monitor，同时放行已绑定的 task 设备。
create or replace function public.can_read_alarm_background_music()
returns boolean
language sql
stable
security definer
set search_path = public
as $$
    select exists (
        select 1 from public.users u
         where u.uid = auth.uid() and u.role = 'parent'
    )
    or exists (
        select 1 from public.users u
         where u.uid = auth.uid()
           and u.role = 'child'
           and exists (
               select 1 from public.binding_codes bc
                where bc.child_uid = u.uid
                  and bc.type in ('monitor', 'task')
                  and bc.status in ('active', 'used')
                  and bc.device_id is not null
           )
    );
$$;

create or replace function public.can_read_family_alarm_background_music(p_family_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
    select exists (
        select 1 from public.users u
         where u.uid = auth.uid()
           and u.family_id = p_family_id
           and u.role = 'parent'
    )
    or exists (
        select 1 from public.users u
         where u.uid = auth.uid()
           and u.family_id = p_family_id
           and u.role = 'child'
           and exists (
               select 1 from public.binding_codes bc
                where bc.child_uid = u.uid
                  and bc.type in ('monitor', 'task')
                  and bc.status in ('active', 'used')
                  and bc.device_id is not null
           )
    );
$$;

revoke all on function public.can_read_alarm_background_music() from public, anon;
grant execute on function public.can_read_alarm_background_music() to authenticated;

revoke all on function public.can_read_family_alarm_background_music(uuid) from public, anon;
grant execute on function public.can_read_family_alarm_background_music(uuid) to authenticated;

-- 二、孩子级番茄钟提醒音配置表。
create table if not exists public.child_pomodoro_settings (
    child_id uuid primary key references public.users(uid) on delete cascade,
    family_id uuid not null references public.families(id) on delete cascade,
    alert_music_id text null,
    updated_at timestamptz not null default now(),
    updated_by uuid references public.users(uid) on delete set null
);

create index if not exists child_pomodoro_settings_family_idx
    on public.child_pomodoro_settings(family_id);

-- 最小权限 RLS：仅本家庭家长或孩子本人可读，写操作一律走 SECURITY DEFINER RPC。
alter table public.child_pomodoro_settings enable row level security;

drop policy if exists child_pomodoro_settings_family_read on public.child_pomodoro_settings;
create policy child_pomodoro_settings_family_read
on public.child_pomodoro_settings for select to authenticated
using (
    exists (
        select 1
          from public.users member
         where member.uid = auth.uid()
           and member.family_id = child_pomodoro_settings.family_id
           and (
               member.role = 'parent'
               or (member.role = 'child' and member.uid = child_pomodoro_settings.child_id)
           )
    )
);

revoke all on public.child_pomodoro_settings from anon, authenticated;
grant select on public.child_pomodoro_settings to authenticated;

-- 三、只读 RPC：返回孩子番茄钟提醒音配置及完整曲目元信息（未配置或默认铃声时元信息为 NULL）。
create or replace function public.get_child_pomodoro_settings(p_child_id uuid)
returns table (
    child_id uuid,
    family_id uuid,
    alert_music_id text,
    music_name text,
    music_version text,
    object_path text,
    mime_type text,
    size_bytes bigint,
    sha256 text,
    duration_ms integer,
    storage_bucket text,
    updated_at timestamptz
)
language plpgsql
security definer
set search_path = public
as $$
#variable_conflict use_column
declare
    v_uid uuid := auth.uid();
    v_child_family uuid;
    v_is_parent boolean;
    v_settings public.child_pomodoro_settings%rowtype;
begin
    if v_uid is null then
        raise exception '请先登录';
    end if;

    select member.family_id into v_child_family
      from public.users member
     where member.uid = p_child_id and member.role = 'child';
    if v_child_family is null then
        raise exception '目标孩子不存在';
    end if;

    select exists (
        select 1
          from public.users member
         where member.uid = v_uid
           and member.family_id = v_child_family
           and member.role = 'parent'
    ) into v_is_parent;
    if not v_is_parent and v_uid <> p_child_id then
        raise exception '无权读取该孩子的番茄钟设置';
    end if;

    select s.* into v_settings
      from public.child_pomodoro_settings s
     where s.child_id = p_child_id;

    if not found or v_settings.alert_music_id is null then
        return query
        select p_child_id, v_child_family, null::text,
               null::text, null::text, null::text, null::text,
               null::bigint, null::text, null::integer, null::text,
               case when found then v_settings.updated_at else null::timestamptz end;
        return;
    end if;

    -- 优先匹配运营曲库（含已下架历史曲目以便展示名称），其次匹配本家庭自定义曲库。
    return query
    select p_child_id,
           v_settings.family_id,
           v_settings.alert_music_id,
           coalesce(om.name, fm.name),
           coalesce(om.version, fm.version),
           coalesce(om.object_path, fm.object_path),
           coalesce(om.mime_type, fm.mime_type),
           coalesce(om.size_bytes, fm.size_bytes),
           coalesce(om.sha256, fm.sha256),
           coalesce(om.duration_ms, fm.duration_ms),
           case
               when om.id is not null then 'alarm-background-music'
               when fm.id is not null then 'alarm-family-background-music'
               else null::text
           end,
           v_settings.updated_at
      from (select 1) as dummy
      left join public.alarm_background_music om
        on om.id = v_settings.alert_music_id
      left join public.alarm_family_background_music fm
        on fm.id = v_settings.alert_music_id
       and fm.family_id = v_settings.family_id;
end;
$$;

revoke all on function public.get_child_pomodoro_settings(uuid) from public, anon;
grant execute on function public.get_child_pomodoro_settings(uuid) to authenticated;

-- 四、受控写 RPC：仅本家庭家长可设置或清空番茄钟提醒音乐。
create or replace function public.set_child_pomodoro_alert_music(
    p_child_id uuid,
    p_music_id text
)
returns table (
    child_id uuid,
    family_id uuid,
    alert_music_id text,
    music_name text,
    music_version text,
    object_path text,
    mime_type text,
    size_bytes bigint,
    sha256 text,
    duration_ms integer,
    storage_bucket text,
    updated_at timestamptz
)
language plpgsql
security definer
set search_path = public
as $$
#variable_conflict use_column
declare
    v_uid uuid := auth.uid();
    v_family_id uuid;
    v_music_id text := nullif(trim(p_music_id), '');
    v_now timestamptz := now();
begin
    if v_uid is null then
        raise exception '请先登录';
    end if;

    select member.family_id into v_family_id
      from public.users member
     where member.uid = v_uid and member.role = 'parent';
    if v_family_id is null or not exists (
        select 1
          from public.users child
         where child.uid = p_child_id
           and child.family_id = v_family_id
           and child.role = 'child'
    ) then
        raise exception '无权设置该孩子的番茄钟提醒音乐';
    end if;

    if v_music_id is not null then
        if not exists (
            select 1 from public.alarm_background_music om
             where om.id = v_music_id and om.status = 'published'
        ) and not exists (
            select 1 from public.alarm_family_background_music fm
             where fm.id = v_music_id
               and fm.family_id = v_family_id
               and fm.status = 'published'
        ) then
            raise exception '所选音乐不存在或已下架';
        end if;
    end if;

    insert into public.child_pomodoro_settings (
        child_id, family_id, alert_music_id, updated_at, updated_by
    ) values (
        p_child_id, v_family_id, v_music_id, v_now, v_uid
    )
    on conflict (child_id) do update set
        family_id = excluded.family_id,
        alert_music_id = excluded.alert_music_id,
        updated_at = excluded.updated_at,
        updated_by = excluded.updated_by;

    return query
    select * from public.get_child_pomodoro_settings(p_child_id);
end;
$$;

revoke all on function public.set_child_pomodoro_alert_music(uuid, text) from public, anon;
grant execute on function public.set_child_pomodoro_alert_music(uuid, text) to authenticated;

commit;
