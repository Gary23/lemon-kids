-- 家长端：按孩子配置柠檬认字每日每组字数（默认 6，范围 1～99，严格次日生效）。
--
-- 前置：已执行 supabase/sql/20260907_literacy_daily_task_snapshot.sql。
-- 部署顺序：先在目标 Supabase SQL Editor 执行本文件，再安装新版家长端；
-- 认字端消费本文件产出的配置读取能力，在各自流程中单独部署。
--
-- 生效规则（统一以北京时间 Asia/Shanghai 判定）：
--   * 当天修改绝不改变当天生效值，仅预约“次日 00:00 后”生效；
--   * 次日到达后由读取方自动把 pending_group_size 视为当前生效值，无需定时任务；
--   * 同一天多次修改只覆盖次日值；改回等于当前生效值时取消次日变更。

begin;

-- 一、配置表：当前生效值 + 预约次日生效值三字段模型。
create table if not exists public.child_literacy_settings (
    child_id uuid primary key references public.users(uid) on delete cascade,
    family_id uuid not null references public.families(id) on delete cascade,
    effective_group_size integer not null default 6
        check (effective_group_size between 1 and 99),
    pending_group_size integer
        check (pending_group_size is null or pending_group_size between 1 and 99),
    pending_effective_date date,
    updated_at timestamptz not null default now(),
    updated_by uuid references public.users(uid) on delete set null,
    constraint child_literacy_settings_pending_pair_check check (
        (pending_group_size is null and pending_effective_date is null) or
        (pending_group_size is not null and pending_effective_date is not null)
    )
);

create index if not exists child_literacy_settings_family_idx
    on public.child_literacy_settings(family_id);

-- 二、最小权限 RLS：客户端只能读，且仅限本家庭家长或孩子本人；写入只经 RPC。
alter table public.child_literacy_settings enable row level security;

drop policy if exists child_literacy_settings_family_read on public.child_literacy_settings;
create policy child_literacy_settings_family_read
on public.child_literacy_settings for select to authenticated
using (
    exists (
        select 1
          from public.users member
         where member.uid = auth.uid()
           and member.family_id = child_literacy_settings.family_id
           and (
               member.role = 'parent'
               or (member.role = 'child' and member.uid = child_literacy_settings.child_id)
           )
    )
);

revoke all on public.child_literacy_settings from anon, authenticated;
grant select on public.child_literacy_settings to authenticated;

-- 三、只读 RPC：按服务端北京时间解析当日生效值与次日待生效值。
create or replace function public.get_child_literacy_settings(p_child_id uuid)
returns table (
    child_id uuid,
    family_id uuid,
    effective_group_size integer,
    pending_group_size integer,
    pending_effective_date date,
    server_china_date date,
    has_custom_setting boolean,
    updated_at timestamptz
)
language plpgsql
security definer
set search_path = public
as $$
declare
    v_today date := (timezone('Asia/Shanghai', now()))::date;
    v_uid uuid := auth.uid();
    v_child_family uuid;
    v_settings public.child_literacy_settings%rowtype;
    v_is_parent boolean;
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
        raise exception '无权读取该孩子的参数设置';
    end if;

    select settings.* into v_settings
      from public.child_literacy_settings settings
     where settings.child_id = p_child_id;

    if not found then
        return query
        select p_child_id, v_child_family, 6, null::integer, null::date, v_today, false, null::timestamptz;
        return;
    end if;

    if v_settings.pending_effective_date is not null
       and v_settings.pending_effective_date <= v_today then
        -- 次日已到达：预约值即今日生效值，对外清空 pending。
        return query
        select p_child_id, v_settings.family_id, v_settings.pending_group_size,
               null::integer, null::date, v_today, true, v_settings.updated_at;
    else
        return query
        select p_child_id, v_settings.family_id, v_settings.effective_group_size,
               v_settings.pending_group_size, v_settings.pending_effective_date,
               v_today, true, v_settings.updated_at;
    end if;
end;
$$;

revoke all on function public.get_child_literacy_settings(uuid) from public, anon;
grant execute on function public.get_child_literacy_settings(uuid) to authenticated;

-- 四、受控写 RPC：仅本家庭家长可设置，返回与只读 RPC 一致的最新视图。
create or replace function public.set_child_literacy_group_size(
    p_child_id uuid,
    p_daily_group_size integer
)
returns table (
    child_id uuid,
    family_id uuid,
    effective_group_size integer,
    pending_group_size integer,
    pending_effective_date date,
    server_china_date date,
    has_custom_setting boolean,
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
    v_today date := (timezone('Asia/Shanghai', now()))::date;
    v_tomorrow date;
    v_settings public.child_literacy_settings%rowtype;
    v_current_effective integer;
    v_now timestamptz := now();
begin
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
        raise exception '无权设置该孩子的参数';
    end if;

    if p_daily_group_size is null
       or p_daily_group_size < 1
       or p_daily_group_size > 99 then
        raise exception '每组字数需为 1～99 的整数';
    end if;

    -- 同一孩子的并发写入串行化，避免两次保存互相覆盖预约日期。
    perform pg_advisory_xact_lock(hashtextextended('literacy-settings:' || p_child_id::text, 0));

    select settings.* into v_settings
      from public.child_literacy_settings settings
     where settings.child_id = p_child_id
       for update;

    -- 先结算此刻真正生效的字数（含“次日预约今天到期”的晋升）。
    if not found then
        v_current_effective := 6;
    elsif v_settings.pending_effective_date is not null
          and v_settings.pending_effective_date <= v_today then
        v_current_effective := v_settings.pending_group_size;
    else
        v_current_effective := v_settings.effective_group_size;
    end if;

    v_tomorrow := v_today + 1;

    if p_daily_group_size = v_current_effective then
        -- 改回等于今日生效值：取消次日变更。
        insert into public.child_literacy_settings (
            child_id, family_id, effective_group_size,
            pending_group_size, pending_effective_date, updated_at, updated_by
        ) values (
            p_child_id, v_family_id, v_current_effective,
            null, null, v_now, v_uid
        )
        on conflict (child_id) do update set
            effective_group_size = excluded.effective_group_size,
            pending_group_size = null,
            pending_effective_date = null,
            updated_at = excluded.updated_at,
            updated_by = excluded.updated_by;

        return query
        select p_child_id, v_family_id, v_current_effective,
               null::integer, null::date, v_today, true, v_now;
    else
        -- 其余情况（含首次从默认 6 改为其他值）：今天不变，预约明天。
        insert into public.child_literacy_settings (
            child_id, family_id, effective_group_size,
            pending_group_size, pending_effective_date, updated_at, updated_by
        ) values (
            p_child_id, v_family_id, v_current_effective,
            p_daily_group_size, v_tomorrow, v_now, v_uid
        )
        on conflict (child_id) do update set
            effective_group_size = excluded.effective_group_size,
            pending_group_size = excluded.pending_group_size,
            pending_effective_date = excluded.pending_effective_date,
            updated_at = excluded.updated_at,
            updated_by = excluded.updated_by;

        return query
        select p_child_id, v_family_id, v_current_effective,
               p_daily_group_size, v_tomorrow, v_today, true, v_now;
    end if;
end;
$$;

revoke all on function public.set_child_literacy_group_size(uuid, integer) from public, anon;
grant execute on function public.set_child_literacy_group_size(uuid, integer) to authenticated;

-- 五、放宽当天待认识快照的 position 上限至 0..98（最多 99 个字）。
do $$
declare
    v_constraint text;
begin
    for v_constraint in
        select con.conname
          from pg_constraint con
          join pg_class rel on rel.oid = con.conrelid
          join pg_namespace nsp on nsp.oid = rel.relnamespace
         where nsp.nspname = 'public'
           and rel.relname = 'child_literacy_daily_task_snapshot_items'
           and con.contype = 'c'
           and pg_get_constraintdef(con.oid) ilike '%position%'
    loop
        execute format(
            'alter table public.child_literacy_daily_task_snapshot_items drop constraint %I',
            v_constraint
        );
    end loop;
end;
$$;

alter table public.child_literacy_daily_task_snapshot_items
    drop constraint if exists child_literacy_daily_task_snapshot_items_position_check;
alter table public.child_literacy_daily_task_snapshot_items
    add constraint child_literacy_daily_task_snapshot_items_position_check
    check (position between 0 and 98);

-- 六、保持原签名，升级为按“当天生效字数”动态生成当天待认识快照。
create or replace function public.get_or_create_today_literacy_tasks(
    p_child_id uuid,
    p_preferred_literacy_character_ids uuid[] default array[]::uuid[]
)
returns setof public.child_literacy_characters
language plpgsql
security definer
set search_path = public
as $$
declare
    today_in_china date := (timezone('Asia/Shanghai', now()))::date;
    today_start_in_china timestamptz := timezone(
        'Asia/Shanghai',
        ((timezone('Asia/Shanghai', now()))::date)::timestamp
    );
    v_snapshot_id uuid;
    selected_task_ids uuid[];
    v_extra_task_ids uuid[];
    completed_today_task_ids uuid[];
    should_rebuild_snapshot boolean := false;
    v_settings public.child_literacy_settings%rowtype;
    v_group_size integer := 6;
begin
    -- 此 RPC 供孩子端直接调用；不能借 child_id 读取或创建其他孩子的快照。
    if auth.uid() is null or auth.uid() <> p_child_id then
        raise exception '只能读取自己的当天认字任务';
    end if;

    -- 同一孩子同一天的首次请求串行化，避免两台 Pad 并发选出两批不同任务。
    perform pg_advisory_xact_lock(hashtext('literacy-daily-snapshot:' || p_child_id::text || ':' || today_in_china::text));

    -- 读取按北京时间解析后的当天生效字数；无记录或异常值回退默认 6。
    select settings.* into v_settings
      from public.child_literacy_settings settings
     where settings.child_id = p_child_id;
    if found then
        if v_settings.pending_effective_date is not null
           and v_settings.pending_effective_date <= today_in_china then
            v_group_size := v_settings.pending_group_size;
        else
            v_group_size := v_settings.effective_group_size;
        end if;
    end if;
    v_group_size := greatest(1, least(99, coalesce(v_group_size, 6)));

    -- 兼容上线前已在当天完成学习的旧客户端：那时只有本机快照，若本机没有
    -- 可迁入的记录，不能把这些任务当成“下一批”。按北京时间取得当天完成的
    -- 历史任务，后面会与未完成任务按原排序合并为同一批最多 v_group_size 个字。
    select array_agg(completed.id order by completed.sort_order, completed.character, completed.id)
      into completed_today_task_ids
      from (
          select id, sort_order, character
            from public.child_literacy_characters
           where child_id = p_child_id
             and learned_at >= today_start_in_china
             and learned_at < today_start_in_china + interval '1 day'
           order by sort_order asc, character asc, id asc
           limit v_group_size
      ) completed;

    select id into v_snapshot_id
      from public.child_literacy_daily_task_snapshots
     where child_id = p_child_id and snapshot_date = today_in_china;

    -- 若刚上线时已经错误地把“下一批”写成当天快照，而当天完成任务完全不在
    -- 该快照中，则以今天已完成的历史任务恢复原批次。正常运行时，任务完成后
    -- 会仍留在已有快照内，因此不会触发这段修复。
    if v_snapshot_id is not null
       and coalesce(cardinality(completed_today_task_ids), 0) > 0
       and not exists (
           select 1
             from public.child_literacy_daily_task_snapshot_items item
             join public.child_literacy_characters task on task.id = item.literacy_character_id
            where item.snapshot_id = v_snapshot_id
              and task.id = any(completed_today_task_ids)
       ) then
        delete from public.child_literacy_daily_task_snapshot_items
         where snapshot_id = v_snapshot_id;
        should_rebuild_snapshot := true;
    end if;

    if v_snapshot_id is null or should_rebuild_snapshot then
        -- 升级当日，本机已有快照可优先迁入；只能使用当前孩子的任务，最多
        -- v_group_size 条，且保持本机原有顺序。之后任何设备都只能读取这一服务端结果。
        if not should_rebuild_snapshot
           and coalesce(cardinality(completed_today_task_ids), 0) = 0
           and coalesce(cardinality(p_preferred_literacy_character_ids), 0) > 0 then
            select array_agg(preferred.id order by preferred.position)
              into selected_task_ids
              from (
                  select distinct on (requested.literacy_character_id)
                      requested.literacy_character_id as id,
                      requested.position
                    from unnest(p_preferred_literacy_character_ids)
                         with ordinality as requested(literacy_character_id, position)
                    join public.child_literacy_characters task
                      on task.id = requested.literacy_character_id
                     and task.child_id = p_child_id
                   order by requested.literacy_character_id, requested.position
                   limit v_group_size
              ) preferred;
        end if;

        if coalesce(cardinality(selected_task_ids), 0) = 0 then
            select array_agg(candidate.id order by candidate.sort_order, candidate.character, candidate.id)
              into selected_task_ids
              from (
                  select id, sort_order, character
                    from public.child_literacy_characters
                   where child_id = p_child_id
                     and (
                         learned_at is null
                         or id = any(coalesce(completed_today_task_ids, array[]::uuid[]))
                     )
                   order by sort_order asc, character asc, id asc
                   limit v_group_size
                   for update
              ) candidate;
        elsif cardinality(selected_task_ids) < v_group_size then
            -- 旧版迁入的 preferred 不足时，用未学任务补齐到当天生效字数。
            select array_agg(candidate.id order by candidate.sort_order, candidate.character, candidate.id)
              into v_extra_task_ids
              from (
                  select id, sort_order, character
                    from public.child_literacy_characters
                   where child_id = p_child_id
                     and id <> all(selected_task_ids)
                     and (
                         learned_at is null
                         or id = any(coalesce(completed_today_task_ids, array[]::uuid[]))
                     )
                   order by sort_order asc, character asc, id asc
                   limit v_group_size - cardinality(selected_task_ids)
                   for update
              ) candidate;
            selected_task_ids := selected_task_ids || coalesce(v_extra_task_ids, array[]::uuid[]);
        end if;

        -- 没有待认识字时不建立空快照，家长当天新增任务后仍可正常生成。
        if coalesce(cardinality(selected_task_ids), 0) = 0 then
            return;
        end if;

        if v_snapshot_id is null then
            insert into public.child_literacy_daily_task_snapshots (child_id, snapshot_date)
            values (p_child_id, today_in_china)
            returning id into v_snapshot_id;
        end if;

        insert into public.child_literacy_daily_task_snapshot_items (
            snapshot_id, literacy_character_id, position
        )
        select v_snapshot_id, selected.id, selected.position - 1
          from unnest(selected_task_ids) with ordinality as selected(id, position);
    end if;

    return query
    select task.*
      from public.child_literacy_daily_task_snapshot_items item
      join public.child_literacy_characters task on task.id = item.literacy_character_id
     where item.snapshot_id = v_snapshot_id
     order by item.position asc;
end;
$$;

revoke all on function public.get_or_create_today_literacy_tasks(uuid, uuid[])
    from public, anon, authenticated;
grant execute on function public.get_or_create_today_literacy_tasks(uuid, uuid[])
    to authenticated;

commit;

-- 部署后核验：配置表存在且 position 约束已放宽。
-- select conname, pg_get_constraintdef(oid)
--   from pg_constraint
--  where conrelid = 'public.child_literacy_daily_task_snapshot_items'::regclass
--    and conname like '%position%';
