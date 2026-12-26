-- 验证 20261224_task_sort_order.sql 的列、回填、索引、触发器、RPC 权限、边界校验与新建追加逻辑。
-- 单事务执行，全部临时数据在末尾 ROLLBACK，不污染业务数据。

begin;

do $$
declare
    v_parent_uid uuid;
    v_child_uid uuid;
    v_family_id uuid;
    v_other_parent_uid uuid;
    v_create_src text;
    v_today date := (now() at time zone 'Asia/Shanghai')::date;
    v_test_date date := v_today + 30;
    v_past_date date := v_today - 1;
    v_task_a uuid := gen_random_uuid();
    v_task_b uuid := gen_random_uuid();
    v_task_c uuid := gen_random_uuid();
    v_task_cancelled uuid := gen_random_uuid();
    v_task_past uuid := gen_random_uuid();
    v_tpl_id uuid := gen_random_uuid();
begin
    -- 1. 结构、约束、索引、触发器与函数签名核验
    if not exists (
        select 1
          from information_schema.columns
         where table_schema = 'public'
           and table_name = 'tasks'
           and column_name = 'sort_order'
           and data_type = 'integer'
           and is_nullable = 'NO'
    ) then
        raise exception 'tasks 缺少 integer not null 的 sort_order 列';
    end if;

    if not exists (
        select 1 from pg_constraint
         where conrelid = 'public.tasks'::regclass
           and conname = 'tasks_sort_order_non_negative'
    ) then
        raise exception 'tasks 缺少 tasks_sort_order_non_negative 约束';
    end if;

    if not exists (
        select 1 from pg_indexes
         where schemaname = 'public'
           and tablename = 'tasks'
           and indexname = 'idx_tasks_child_date_sort'
    ) then
        raise exception 'tasks 缺少 idx_tasks_child_date_sort 索引';
    end if;

    if not exists (
        select 1 from pg_trigger
         where tgrelid = 'public.tasks'::regclass
           and tgname = 'tasks_guard_sort_order'
           and not tgisinternal
    ) then
        raise exception 'tasks 缺少 tasks_guard_sort_order 触发器';
    end if;

    if (select count(*) from pg_proc where pronamespace = 'public'::regnamespace and proname = 'reorder_tasks') <> 1
       or to_regprocedure('public.reorder_tasks(uuid,date,uuid[])') is null then
        raise exception 'reorder_tasks 函数签名不符合预期';
    end if;

    if has_function_privilege('anon', 'public.reorder_tasks(uuid,date,uuid[])', 'EXECUTE') then
        raise exception 'anon 不应拥有 reorder_tasks 执行权限';
    end if;

    if not has_function_privilege('authenticated', 'public.reorder_tasks(uuid,date,uuid[])', 'EXECUTE') then
        raise exception 'authenticated 应拥有 reorder_tasks 执行权限';
    end if;

    if to_regprocedure('public.create_tasks_from_selection(uuid,uuid,uuid,date,date,text,integer[],uuid[])') is null
       or to_regprocedure('public.create_tasks_from_selection(uuid,uuid,uuid,date,date,text,integer[])') is null then
        raise exception 'create_tasks_from_selection 双签名缺失';
    end if;

    select pg_get_functiondef(
        'public.create_tasks_from_selection(uuid,uuid,uuid,date,date,text,integer[],uuid[])'::regprocedure
    ) into v_create_src;
    if v_create_src ilike '%timer_enabled%' then
        raise exception 'create_tasks_from_selection 不应重新引入 timer_enabled';
    end if;
    if v_create_src not ilike '%sort_order%' then
        raise exception 'create_tasks_from_selection 未包含 sort_order 追加逻辑';
    end if;

    -- 2. 既有有效任务均应满足 sort_order >= 0
    if exists (select 1 from public.tasks where deleted_at is null and sort_order < 0) then
        raise exception '存在 sort_order < 0 的有效任务';
    end if;

    -- 3. 查找同家庭家长与孩子账号
    select p.uid, c.uid, p.family_id
      into v_parent_uid, v_child_uid, v_family_id
      from public.users p
      join public.users c on c.family_id = p.family_id
     where p.role = 'parent' and c.role = 'child'
     limit 1;

    if v_parent_uid is null or v_child_uid is null or v_family_id is null then
        raise exception '未找到同家庭家长与孩子账号，无法执行验证';
    end if;

    select u.uid into v_other_parent_uid
      from public.users u
     where u.role = 'parent' and u.family_id is distinct from v_family_id
     limit 1;

    -- 4. 插入测试模板与测试任务（使用 v_test_date = today + 30 避免与真实今日任务混杂）
    insert into public.task_templates (id, family_id, title, reward_points, penalty_points, growth_domain)
    values (v_tpl_id, v_family_id, '排序验证模板', 5, 1, 'other');

    insert into public.tasks (
        id, family_id, title, description, child_id, created_by, status, category,
        due_date, reward_points, penalty_points, sort_order
    ) values
        (v_task_a, v_family_id, '排序验证A', '', v_child_uid, v_parent_uid, 'pending', '学习', v_test_date, 5, 1, 0),
        (v_task_b, v_family_id, '排序验证B', '', v_child_uid, v_parent_uid, 'pending', '阅读', v_test_date, 5, 1, 1),
        (v_task_c, v_family_id, '排序验证C', '', v_child_uid, v_parent_uid, 'verified', '运动', v_test_date, 5, 1, 2),
        (v_task_past, v_family_id, '排序验证过去', '', v_child_uid, v_parent_uid, 'pending', '学习', v_past_date, 5, 1, 0);

    insert into public.tasks (
        id, family_id, title, description, child_id, created_by, status, category,
        due_date, reward_points, penalty_points, sort_order, deleted_at
    ) values
        (v_task_cancelled, v_family_id, '排序验证已取消', '', v_child_uid, v_parent_uid, 'pending', '学习', v_test_date, 5, 1, 9, now());

    perform set_config('verify.parent_uid', v_parent_uid::text, true);
    perform set_config('verify.child_uid', v_child_uid::text, true);
    perform set_config('verify.other_parent_uid', coalesce(v_other_parent_uid::text, ''), true);
    perform set_config('verify.test_date', v_test_date::text, true);
    perform set_config('verify.past_date', v_past_date::text, true);
    perform set_config('verify.task_a', v_task_a::text, true);
    perform set_config('verify.task_b', v_task_b::text, true);
    perform set_config('verify.task_c', v_task_c::text, true);
    perform set_config('verify.task_cancelled', v_task_cancelled::text, true);
    perform set_config('verify.task_past', v_task_past::text, true);
    perform set_config('verify.tpl_id', v_tpl_id::text, true);
end $$;

-- 5. 孩子 / 匿名 / 跨家庭家长调用 reorder_tasks 必须被拒绝
select set_config('request.jwt.claim.sub', current_setting('verify.child_uid'), true);
select set_config('request.jwt.claim.role', 'authenticated', true);
set local role authenticated;
do $$
declare v_blocked boolean := false;
begin
    begin
        perform public.reorder_tasks(
            current_setting('verify.child_uid')::uuid,
            current_setting('verify.test_date')::date,
            array[
                current_setting('verify.task_c')::uuid,
                current_setting('verify.task_b')::uuid,
                current_setting('verify.task_a')::uuid
            ]
        );
    exception when others then
        v_blocked := sqlerrm like '%Only parents can reorder tasks%';
    end;
    if not v_blocked then
        raise exception '孩子角色调用 reorder_tasks 未被拦截';
    end if;
end $$;
reset role;

set local role anon;
do $$
declare v_blocked boolean := false;
begin
    begin
        perform public.reorder_tasks(
            current_setting('verify.child_uid')::uuid,
            current_setting('verify.test_date')::date,
            array[current_setting('verify.task_a')::uuid]
        );
    exception when insufficient_privilege then
        v_blocked := true;
    end;
    if not v_blocked then
        raise exception '匿名角色调用 reorder_tasks 未被拦截';
    end if;
end $$;
reset role;

do $$
declare
    v_other text := current_setting('verify.other_parent_uid', true);
    v_blocked boolean := false;
begin
    if v_other is not null and v_other <> '' then
        perform set_config('request.jwt.claim.sub', v_other, true);
        execute 'set local role authenticated';
        begin
            perform public.reorder_tasks(
                current_setting('verify.child_uid')::uuid,
                current_setting('verify.test_date')::date,
                array[
                    current_setting('verify.task_a')::uuid,
                    current_setting('verify.task_b')::uuid,
                    current_setting('verify.task_c')::uuid
                ]
            );
        exception when others then
            v_blocked := sqlerrm like '%Child is outside current family%';
        end;
        execute 'reset role';
        if not v_blocked then
            raise exception '跨家庭家长调用 reorder_tasks 未被拦截';
        end if;
    end if;
end $$;

-- 6. 本家庭家长校验：直改拦截、边界拦截、正常排序、普通字段编辑不改 sort_order、新建追加末尾与幂等冲突
select set_config('request.jwt.claim.sub', current_setting('verify.parent_uid'), true);
set local role authenticated;
do $$
declare
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_date date := current_setting('verify.test_date')::date;
    v_past date := current_setting('verify.past_date')::date;
    v_a uuid := current_setting('verify.task_a')::uuid;
    v_b uuid := current_setting('verify.task_b')::uuid;
    v_c uuid := current_setting('verify.task_c')::uuid;
    v_cancelled uuid := current_setting('verify.task_cancelled')::uuid;
    v_past_task uuid := current_setting('verify.task_past')::uuid;
    v_tpl uuid := current_setting('verify.tpl_id')::uuid;
    v_created public.tasks%rowtype;
    v_blocked boolean;
begin
    -- 6a. 直接 UPDATE sort_order 必须被触发器拦截
    v_blocked := false;
    begin
        update public.tasks set sort_order = 99 where id = v_a;
    exception when others then
        v_blocked := sqlerrm like '%reorder_tasks RPC%';
    end;
    if not v_blocked then
        raise exception '直接 UPDATE sort_order 未被触发器拦截';
    end if;

    -- 6b. 过去日期拒绝
    v_blocked := false;
    begin
        perform public.reorder_tasks(v_child, v_past, array[v_past_task]);
    exception when others then
        v_blocked := sqlerrm like '%Only today or future tasks%';
    end;
    if not v_blocked then
        raise exception '过去日期 reorder_tasks 未被拦截';
    end if;

    -- 6c. 空数组 / 重复 ID / 含 NULL 拒绝
    v_blocked := false;
    begin
        perform public.reorder_tasks(v_child, v_date, '{}'::uuid[]);
    exception when others then
        v_blocked := sqlerrm like '%non-empty and distinct%';
    end;
    if not v_blocked then
        raise exception '空数组 reorder_tasks 未被拦截';
    end if;

    v_blocked := false;
    begin
        perform public.reorder_tasks(v_child, v_date, array[v_a, v_a, v_b]);
    exception when others then
        v_blocked := sqlerrm like '%non-empty and distinct%';
    end;
    if not v_blocked then
        raise exception '重复 ID reorder_tasks 未被拦截';
    end if;

    v_blocked := false;
    begin
        perform public.reorder_tasks(v_child, v_date, array[v_a, null::uuid, v_b]);
    exception when others then
        v_blocked := sqlerrm like '%non-empty and distinct%';
    end;
    if not v_blocked then
        raise exception '含 NULL 的 reorder_tasks 未被拦截';
    end if;

    -- 6d. 缺少项（并发变化模拟）拒绝
    v_blocked := false;
    begin
        perform public.reorder_tasks(v_child, v_date, array[v_b, v_a]);
    exception when others then
        v_blocked := sqlerrm like '%Task list changed%';
    end;
    if not v_blocked then
        raise exception '集合不一致 reorder_tasks 未被拦截';
    end if;

    -- 6e. 混入已取消任务拒绝
    v_blocked := false;
    begin
        perform public.reorder_tasks(v_child, v_date, array[v_a, v_b, v_c, v_cancelled]);
    exception when others then
        v_blocked := sqlerrm like '%Task list changed%';
    end;
    if not v_blocked then
        raise exception '混入已取消任务未被拦截';
    end if;

    -- 6f. 合法排序：C -> A -> B
    perform public.reorder_tasks(v_child, v_date, array[v_c, v_a, v_b]);
    if (select sort_order from public.tasks where id = v_c) <> 0
       or (select sort_order from public.tasks where id = v_a) <> 1
       or (select sort_order from public.tasks where id = v_b) <> 2 then
        raise exception 'reorder_tasks 未按预期写入 0, 1, 2';
    end if;

    -- 6g. 授权标识应在 RPC 末尾收回，同事务后续直改仍应被拦截
    v_blocked := false;
    begin
        update public.tasks set sort_order = 88 where id = v_a;
    exception when others then
        v_blocked := sqlerrm like '%reorder_tasks RPC%';
    end;
    if not v_blocked then
        raise exception 'reorder_tasks 执行后授权标识未收回';
    end if;

    -- 6h. 编辑其他字段不触发拦截且不改变 sort_order
    update public.tasks set title = '排序验证A-改标题' where id = v_a;
    if (select sort_order from public.tasks where id = v_a) <> 1 then
        raise exception '编辑普通字段意外修改了 sort_order';
    end if;

    -- 6i. 新建任务自动追加到当日末尾（当前最大 sort_order = 2，新任务应为 3）
    select * into v_created
      from public.create_tasks_from_selection(
          v_child, null::uuid, v_tpl, v_date, v_date, 'none', '{}'::integer[], null::uuid[]
      )
     limit 1;
    if v_created.sort_order <> 3 then
        raise exception '新建任务未追加到末尾，实际 sort_order=%', v_created.sort_order;
    end if;

    -- 6j. 调整顺序后重复创建冲突更新不应覆盖既有 sort_order
    perform public.reorder_tasks(v_child, v_date, array[v_created.id, v_c, v_a, v_b]);
    select * into v_created
      from public.create_tasks_from_selection(
          v_child, null::uuid, v_tpl, v_date, v_date, 'none', '{}'::integer[], null::uuid[]
      )
     limit 1;
    if v_created.sort_order <> 0 then
        raise exception '重复创建冲突更新覆盖了既有 sort_order=%', v_created.sort_order;
    end if;
end $$;
reset role;

do $$
begin
    raise notice '20261224_task_sort_order 验证全部通过';
end $$;

rollback;
