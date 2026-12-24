-- 家长端任务手动排序：为 public.tasks 增加 sort_order、稳定回填、部分索引、防绕过触发器、
-- 受控 RPC reorder_tasks，并更新 create_tasks_from_selection（保留双签名、无 timer_enabled）
-- 使新建任务自动追加到当日列表末尾且冲突更新不覆盖既有排序。
-- 部署顺序：先在目标 Supabase SQL Editor 执行本脚本并运行 _verify.sql，再安装新版客户端。

begin;
set local lock_timeout = '5s';
set local statement_timeout = '120s';

-- 1. 加法迁移：新增 sort_order 列；仅在首次加列时按 (child_id, due_date) 内 (created_at, id) 稳定回填，
--    确保重复执行不会覆盖家长已手动调整的排序。
do $$
declare
    v_had_sort_order boolean;
begin
    select exists (
        select 1
          from information_schema.columns
         where table_schema = 'public'
           and table_name = 'tasks'
           and column_name = 'sort_order'
    ) into v_had_sort_order;

    if not v_had_sort_order then
        alter table public.tasks
            add column sort_order integer not null default 0
                constraint tasks_sort_order_non_negative check (sort_order >= 0);

        with ranked as (
            select id,
                   (row_number() over (
                       partition by child_id, due_date
                       order by created_at asc, id asc
                   ) - 1)::integer as rn
              from public.tasks
             where deleted_at is null
        )
        update public.tasks t
           set sort_order = ranked.rn
          from ranked
         where t.id = ranked.id;
    elsif not exists (
        select 1
          from pg_constraint
         where conrelid = 'public.tasks'::regclass
           and conname = 'tasks_sort_order_non_negative'
    ) then
        alter table public.tasks
            add constraint tasks_sort_order_non_negative check (sort_order >= 0);
    end if;
end $$;

create index if not exists idx_tasks_child_date_sort
    on public.tasks (child_id, due_date, sort_order, created_at, id)
    where deleted_at is null;

-- 2. 防绕过触发器：拦截绕过 reorder_tasks RPC 直接 UPDATE sort_order。
--    仅触发于 UPDATE OF sort_order，不影响 INSERT 及其他任务字段更新。
create or replace function public.guard_task_sort_order()
returns trigger
language plpgsql
set search_path = public, pg_temp
as $$
begin
    if new.sort_order is not distinct from old.sort_order then
        return new;
    end if;
    if current_setting('app.task_sort_change_authorized', true) is distinct from 'true' then
        raise exception 'Task sorting must use the reorder_tasks RPC';
    end if;
    return new;
end;
$$;

drop trigger if exists tasks_guard_sort_order on public.tasks;
create trigger tasks_guard_sort_order
    before update of sort_order on public.tasks
    for each row execute function public.guard_task_sort_order();

-- 3. 受控排序 RPC：严格校验家长身份、同家庭孩子、今日及未来日期、完整且无重复的任务集合，
--    行级锁防并发创建/取消导致部分排序错乱。
create or replace function public.reorder_tasks(
    p_child_id uuid,
    p_due_date date,
    p_task_ids uuid[]
)
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_family_id uuid;
    v_expected_count integer;
    v_matched_count integer;
begin
    select family_id into v_family_id
      from public.users
     where uid = auth.uid() and role = 'parent';
    if v_family_id is null then
        raise exception 'Only parents can reorder tasks';
    end if;

    if p_due_date is null or p_due_date < (now() at time zone 'Asia/Shanghai')::date then
        raise exception 'Only today or future tasks can be reordered';
    end if;

    if not exists (
        select 1 from public.users
         where uid = p_child_id and family_id = v_family_id and role = 'child'
    ) then
        raise exception 'Child is outside current family';
    end if;

    if p_task_ids is null
       or cardinality(p_task_ids) = 0
       or array_position(p_task_ids, null) is not null
       or cardinality(p_task_ids) <> (
           select count(distinct id) from unnest(p_task_ids) as u(id)
       ) then
        raise exception 'Task IDs must be non-empty and distinct';
    end if;

    -- 按 id 顺序加锁，避免两个家长同时排序产生死锁。
    perform 1
      from public.tasks
     where family_id = v_family_id
       and child_id = p_child_id
       and due_date = p_due_date
       and deleted_at is null
     order by id
     for update;

    select count(*) into v_expected_count
      from public.tasks
     where family_id = v_family_id
       and child_id = p_child_id
       and due_date = p_due_date
       and deleted_at is null;

    select count(*) into v_matched_count
      from public.tasks
     where family_id = v_family_id
       and child_id = p_child_id
       and due_date = p_due_date
       and deleted_at is null
       and id = any(p_task_ids);

    if v_matched_count <> cardinality(p_task_ids)
       or v_expected_count <> cardinality(p_task_ids) then
        raise exception 'Task list changed, please refresh and reorder again';
    end if;

    perform set_config('app.task_sort_change_authorized', 'true', true);

    update public.tasks t
       set sort_order = ordered.new_order
      from (
          select id, (ordinality - 1)::integer as new_order
            from unnest(p_task_ids) with ordinality as u(id, ordinality)
      ) as ordered
     where t.id = ordered.id
       and t.family_id = v_family_id
       and t.child_id = p_child_id
       and t.due_date = p_due_date
       and t.deleted_at is null;

    -- 更新完成后立即收回事务级授权标识，避免同事务内后续直改绕过触发器。
    perform set_config('app.task_sort_change_authorized', 'false', true);
end;
$$;

revoke all on function public.reorder_tasks(uuid, date, uuid[]) from public, anon;
grant execute on function public.reorder_tasks(uuid, date, uuid[]) to authenticated;

-- 4. 基于 20261109_local_drop_task_timer.sql 的最新定义更新 create_tasks_from_selection：
--    保留八参数与七参数签名及 set search_path = public, pg_temp（不含 timer_enabled）；
--    新建任务追加到该孩子当日末尾；on conflict 更新继续不修改 sort_order。
create or replace function public.create_tasks_from_selection(
    p_child_id uuid, p_category_id uuid, p_template_id uuid,
    p_start_date date, p_end_date date, p_recurrence_type text,
    p_recurrence_weekdays integer[], p_selected_template_ids uuid[]
)
returns setof public.tasks language plpgsql security definer set search_path = public, pg_temp as $$
declare
    v_family_id uuid; v_category_name text := '其他'; v_template record;
    v_task public.tasks%rowtype; v_date date; v_series_id uuid;
    v_template_count integer; v_date_count integer;
begin
    if (p_category_id is null) = (p_template_id is null) then raise exception 'Choose exactly one category or task template'; end if;
    if p_start_date is null or p_end_date is null or p_end_date < p_start_date then raise exception 'Invalid task date range'; end if;
    if p_recurrence_type not in ('none','daily','weekdays','weekly') then raise exception 'Invalid recurrence type'; end if;
    if p_recurrence_type = 'weekly' and cardinality(coalesce(p_recurrence_weekdays, '{}'::integer[])) = 0 then
        raise exception 'Weekly recurrence requires weekdays';
    end if;
    select family_id into v_family_id from public.users where uid = auth.uid() and role = 'parent';
    if v_family_id is null then raise exception 'Only parents can create tasks'; end if;
    if not exists(select 1 from public.users where uid = p_child_id and family_id = v_family_id and role = 'child') then
        raise exception 'Child is outside current family';
    end if;
    if p_category_id is not null then
        select name into v_category_name from public.categories where id = p_category_id and family_id = v_family_id;
        if v_category_name is null then raise exception 'Category is outside current family'; end if;
        if p_selected_template_ids is not null then
            if cardinality(p_selected_template_ids) = 0
               or array_position(p_selected_template_ids, null) is not null
               or cardinality(p_selected_template_ids) !=
                  (select count(distinct selected.id) from unnest(p_selected_template_ids) as selected(id)) then
                raise exception 'Select at least one distinct task template';
            end if;
            select count(*) into v_template_count
            from public.category_task_templates ctt
            join public.task_templates t on t.id = ctt.template_id and t.family_id = v_family_id
            where ctt.category_id = p_category_id and ctt.family_id = v_family_id
              and ctt.template_id = any(p_selected_template_ids);
            if v_template_count != cardinality(p_selected_template_ids) then
                raise exception 'Selected task template is outside category or family';
            end if;
        else
            select count(*) into v_template_count from public.category_task_templates
                where category_id = p_category_id and family_id = v_family_id;
        end if;
    else
        if p_selected_template_ids is not null then
            raise exception 'Selected templates require a category';
        end if;
        if not exists(select 1 from public.task_templates where id = p_template_id and family_id = v_family_id) then
            raise exception 'Task template is outside current family';
        end if;
        v_template_count := 1;
    end if;
    if v_template_count = 0 then raise exception 'Category has no tasks'; end if;
    select count(*) into v_date_count
    from generate_series(p_start_date, p_end_date, interval '1 day') as day_value
    where p_recurrence_type in ('none','daily')
        or (p_recurrence_type = 'weekdays' and extract(isodow from day_value) between 1 and 5)
        or (p_recurrence_type = 'weekly' and extract(isodow from day_value)::integer = any(p_recurrence_weekdays));
    if v_date_count * v_template_count > 500 then raise exception 'At most 500 tasks can be created at once'; end if;
    v_series_id := case when p_recurrence_type = 'none' then null else gen_random_uuid() end;
    for v_date in
        select day_value::date from generate_series(p_start_date, p_end_date, interval '1 day') as day_value
        where p_recurrence_type in ('none','daily')
            or (p_recurrence_type = 'weekdays' and extract(isodow from day_value) between 1 and 5)
            or (p_recurrence_type = 'weekly' and extract(isodow from day_value)::integer = any(p_recurrence_weekdays))
    loop
        for v_template in
            select t.* from public.task_templates t where t.family_id = v_family_id and (
                (p_category_id is not null and exists(select 1 from public.category_task_templates ctt
                    where ctt.category_id = p_category_id and ctt.template_id = t.id and ctt.family_id = v_family_id)
                    and (p_selected_template_ids is null or t.id = any(p_selected_template_ids)))
                or (p_template_id is not null and t.id = p_template_id))
            order by t.created_at, t.id
        loop
            insert into public.tasks(
                family_id, title, description, child_id, created_by, status, category,
                source_category_id, source_template_id, growth_domain, due_date, due_time,
                reward_points, penalty_points, recurrence_series_id, recurrence_type,
                recurrence_weekdays, recurrence_end_date, sort_order
            ) values (
                v_family_id, v_template.title, '', p_child_id, auth.uid(), 'pending', v_category_name,
                p_category_id, v_template.id, coalesce(v_template.growth_domain, 'other'), v_date, null,
                v_template.reward_points, v_template.penalty_points, v_series_id, p_recurrence_type,
                coalesce(p_recurrence_weekdays, '{}'::integer[]),
                case when p_recurrence_type = 'none' then null else p_end_date end,
                coalesce(
                    (select max(t_existing.sort_order) + 1
                       from public.tasks t_existing
                      where t_existing.child_id = p_child_id
                        and t_existing.due_date = v_date
                        and t_existing.deleted_at is null),
                    0
                )
            )
            on conflict (child_id, due_date, source_template_id) where deleted_at is null and source_template_id is not null
            do update set category = excluded.category, source_category_id = excluded.source_category_id
            returning * into v_task;
            return next v_task;
        end loop;
    end loop;
end;
$$;

-- 旧版七参数调用仍按任务包全选处理。新客户端必须传第八参数。
create or replace function public.create_tasks_from_selection(
    p_child_id uuid, p_category_id uuid, p_template_id uuid,
    p_start_date date, p_end_date date, p_recurrence_type text,
    p_recurrence_weekdays integer[] default '{}'
)
returns setof public.tasks language sql security definer set search_path = public, pg_temp as $$
    select * from public.create_tasks_from_selection(
        p_child_id, p_category_id, p_template_id, p_start_date, p_end_date,
        p_recurrence_type, p_recurrence_weekdays, null::uuid[]
    );
$$;

revoke all on function public.create_tasks_from_selection(uuid, uuid, uuid, date, date, text, integer[], uuid[]) from public, anon;
grant execute on function public.create_tasks_from_selection(uuid, uuid, uuid, date, date, text, integer[], uuid[]) to authenticated;
revoke all on function public.create_tasks_from_selection(uuid, uuid, uuid, date, date, text, integer[]) from public, anon;
grant execute on function public.create_tasks_from_selection(uuid, uuid, uuid, date, date, text, integer[]) to authenticated;

notify pgrst, 'reload schema';
commit;
