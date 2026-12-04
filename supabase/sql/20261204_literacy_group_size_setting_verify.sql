-- 验证 20261204_literacy_group_size_setting.sql 的部署结果。
-- 在已部署迁移的数据库执行；使用现有家长/孩子数据，所有写入在末尾回滚。
-- 若库中还没有“同一家庭内有一名家长和一名孩子”的数据，脚本会明确报错。

begin;

-- 固定测试账号（2026-12-04 由用户提供）：
--   家长 uid：7b42e86a-7826-45e8-b6b7-34f39436e88c
--   孩子 uid：b6b1843a-be34-4570-9212-bbca21a1bb75
--   家庭 id ：88a063c5-f1dc-4c1e-b311-458f33eb1e4a
select set_config('verify.parent_uid', '7b42e86a-7826-45e8-b6b7-34f39436e88c', true);
select set_config('verify.child_uid', 'b6b1843a-be34-4570-9212-bbca21a1bb75', true);
select set_config('verify.family_id', '88a063c5-f1dc-4c1e-b311-458f33eb1e4a', true);

do $$
begin
    if not exists (
        select 1 from public.users p
         where p.uid = current_setting('verify.parent_uid')::uuid
           and p.role = 'parent'
           and p.family_id = current_setting('verify.family_id')::uuid
    ) then
        raise exception '家长账号不存在、不是家长或家庭不匹配: %',
            current_setting('verify.parent_uid');
    end if;
    if not exists (
        select 1 from public.users c
         where c.uid = current_setting('verify.child_uid')::uuid
           and c.role = 'child'
           and c.family_id = current_setting('verify.family_id')::uuid
    ) then
        raise exception '孩子账号不存在、不是孩子或家庭不匹配: %',
            current_setting('verify.child_uid');
    end if;
end;
$$;

-- 清理测试孩子的既有配置与当天快照，保证起点确定（事务结束回滚）。
delete from public.child_literacy_settings
 where child_id = current_setting('verify.child_uid')::uuid;
delete from public.child_literacy_daily_task_snapshots
 where child_id = current_setting('verify.child_uid')::uuid
   and snapshot_date = (timezone('Asia/Shanghai', now()))::date;

-- ============ 家长身份：次日生效与权限 ============
select set_config('request.jwt.claim.sub', current_setting('verify.parent_uid'), true);
set local role authenticated;

do $$
declare
    v_parent uuid := current_setting('verify.parent_uid')::uuid;
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_today date := (timezone('Asia/Shanghai', now()))::date;
    v_row record;
    v_denied boolean;
begin
    -- 1. 无记录：默认 6，无自定义标记、无待生效。
    select * into v_row from public.get_child_literacy_settings(v_child);
    if v_row.effective_group_size <> 6
       or v_row.has_custom_setting
       or v_row.pending_group_size is not null
       or v_row.pending_effective_date is not null
       or v_row.server_china_date <> v_today then
        raise exception '默认配置读取不符合预期: %', row_to_json(v_row);
    end if;

    -- 2. 首次改为 8：当天仍 6，次日待生效 8。
    select * into v_row from public.set_child_literacy_group_size(v_child, 8);
    if v_row.effective_group_size <> 6
       or v_row.pending_group_size <> 8
       or v_row.pending_effective_date <> v_today + 1
       or not v_row.has_custom_setting then
        raise exception '首次设置未按次日生效: %', row_to_json(v_row);
    end if;

    -- 3. 只读 RPC 与写入返回一致。
    select * into v_row from public.get_child_literacy_settings(v_child);
    if v_row.effective_group_size <> 6
       or v_row.pending_group_size <> 8
       or v_row.pending_effective_date <> v_today + 1 then
        raise exception '写入后只读结果不一致: %', row_to_json(v_row);
    end if;

    -- 4. 同日改 12：只覆盖次日待生效值。
    select * into v_row from public.set_child_literacy_group_size(v_child, 12);
    if v_row.effective_group_size <> 6 or v_row.pending_group_size <> 12 then
        raise exception '同日覆盖待生效值失败: %', row_to_json(v_row);
    end if;

    -- 5. 同日改回 6：取消次日变更。
    select * into v_row from public.set_child_literacy_group_size(v_child, 6);
    if v_row.effective_group_size <> 6
       or v_row.pending_group_size is not null
       or v_row.pending_effective_date is not null then
        raise exception '改回当前值未取消次日变更: %', row_to_json(v_row);
    end if;

    -- 6. 越界值拦截。
    v_denied := false;
    begin
        perform public.set_child_literacy_group_size(v_child, 0);
    exception when others then v_denied := true;
    end;
    if not v_denied then raise exception '0 未被拦截'; end if;

    v_denied := false;
    begin
        perform public.set_child_literacy_group_size(v_child, 100);
    exception when others then v_denied := true;
    end;
    if not v_denied then raise exception '100 未被拦截'; end if;

    -- 7. 孩子本人可读自己，但不能写入。
    perform set_config('request.jwt.claim.sub', v_child::text, true);
    select * into v_row from public.get_child_literacy_settings(v_child);
    if v_row.effective_group_size <> 6 then
        raise exception '孩子读取自身配置失败: %', row_to_json(v_row);
    end if;
    v_denied := false;
    begin
        perform public.set_child_literacy_group_size(v_child, 7);
    exception when others then v_denied := true;
    end;
    if not v_denied then raise exception '孩子写入了配置'; end if;

    -- 8. 家属之外或非本人不可读。若存在另一名孩子则校验跨孩子读取被拒。
    if exists (
        select 1 from public.users c
         where c.role = 'child'
           and c.family_id = current_setting('verify.family_id')::uuid
           and c.uid <> v_child
    ) then
        v_denied := false;
        begin
            perform public.get_child_literacy_settings((
                select c.uid from public.users c
                 where c.role = 'child'
                   and c.family_id = current_setting('verify.family_id')::uuid
                   and c.uid <> v_child
                 limit 1
            ));
        exception when others then v_denied := true;
        end;
        if not v_denied then raise exception '孩子读取了其他孩子的配置'; end if;
    else
        raise notice '同一家庭只有一个孩子，跳过跨孩子读取校验';
    end if;

    -- 9. 客户端不得直接改配置表。
    v_denied := false;
    begin
        update public.child_literacy_settings
           set effective_group_size = 7
         where child_id = v_child;
    exception when others then v_denied := true;
    end;
    if not v_denied then raise exception '客户端直接写入了配置表'; end if;
end;
$$;

reset role;

-- 10. 匿名不可调用只读 RPC（无执行权限或未登录都应被拒绝）。
set local role anon;
do $$
declare
    v_denied boolean := false;
begin
    begin
        perform public.get_child_literacy_settings(current_setting('verify.child_uid')::uuid);
    exception when others then
        v_denied := true;
    end;
    if not v_denied then
        raise exception '匿名会话读取了配置';
    end if;
end;
$$;
reset role;

-- ============ 模拟“次日到达”：预约值自动成为今日生效值 ============
update public.child_literacy_settings
   set effective_group_size = 6,
       pending_group_size = 8,
       pending_effective_date = (timezone('Asia/Shanghai', now()))::date
 where child_id = current_setting('verify.child_uid')::uuid;

select set_config('request.jwt.claim.sub', current_setting('verify.parent_uid'), true);
set local role authenticated;

do $$
declare
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_today date := (timezone('Asia/Shanghai', now()))::date;
    v_row record;
begin
    -- 11. 生效日到达：今日生效 8，pending 清空。
    select * into v_row from public.get_child_literacy_settings(v_child);
    if v_row.effective_group_size <> 8
       or v_row.pending_group_size is not null
       or v_row.pending_effective_date is not null then
        raise exception '次日生效未自动晋升: %', row_to_json(v_row);
    end if;

    -- 12. 生效日当天再改为 5：今天仍 8，预约明天 5。
    select * into v_row from public.set_child_literacy_group_size(v_child, 5);
    if v_row.effective_group_size <> 8
       or v_row.pending_group_size <> 5
       or v_row.pending_effective_date <> v_today + 1 then
        raise exception '生效日当天修改未保持今日值: %', row_to_json(v_row);
    end if;
end;
$$;

reset role;

-- ============ 快照上限：position 约束与动态字数 ============
do $$
declare
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_family uuid := current_setting('verify.family_id')::uuid;
    v_today date := (timezone('Asia/Shanghai', now()))::date;
    v_snapshot_id uuid;
    v_count integer;
    v_max_position integer;
    v_characters text[] := array['㐀','㐁','㐂','㐃','㐄','㐅','㐆','㐇'];
    v_character text;
    v_index integer := 0;
begin
    -- 清理当天快照与配置，插入 8 个未学字用于验证动态上限。
    delete from public.child_literacy_daily_task_snapshots
     where child_id = v_child and snapshot_date = v_today;
    delete from public.child_literacy_settings where child_id = v_child;

    foreach v_character in array v_characters loop
        insert into public.child_literacy_characters (
            family_id, child_id, character, words, sentences, sort_order
        ) values (
            v_family, v_child, v_character, '[]'::jsonb, '[]'::jsonb, -1000 + v_index
        );
        v_index := v_index + 1;
    end loop;

    update public.child_literacy_settings
       set effective_group_size = 8,
           pending_group_size = null,
           pending_effective_date = null,
           updated_at = now()
     where child_id = v_child;
    -- 若上面没有既有行，则显式插入一条今天生效的 8。
    if not found then
        insert into public.child_literacy_settings (
            child_id, family_id, effective_group_size, updated_at
        ) values (v_child, v_family, 8, now());
    end if;
end;
$$;

select set_config('request.jwt.claim.sub', current_setting('verify.child_uid'), true);
set local role authenticated;

do $$
declare
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_today date := (timezone('Asia/Shanghai', now()))::date;
    v_returned integer;
    v_count integer;
    v_max_position integer;
begin
    -- 13. 生效字数 8：RPC 返回 8 个任务。
    -- 必须先单独执行 RPC：同一条 SQL 里继续查快照表时，外层语句的 MVCC 快照
    -- 看不到该函数刚插入的行，会误判为 count=0。
    select count(*) into v_returned
      from public.get_or_create_today_literacy_tasks(v_child, array[]::uuid[]);
    if v_returned <> 8 then
        raise exception 'RPC 返回任务数不符: %', v_returned;
    end if;

    -- 下一条语句再查快照：此时新插入的 8 条已可见，position 最大为 7，
    -- 证明旧 0..5 约束已放宽。
    select count(*), max(item.position)
      into v_count, v_max_position
      from public.child_literacy_daily_task_snapshot_items item
      join public.child_literacy_daily_task_snapshots snapshot
        on snapshot.id = item.snapshot_id
     where snapshot.child_id = v_child
       and snapshot.snapshot_date = v_today;
    if v_count <> 8 or v_max_position <> 7 then
        raise exception '动态字数快照失败: count=%, max_position=%', v_count, v_max_position;
    end if;

    -- 14. 当天快照保持不变：再次调用仍是同一批 8 条。
    select count(*) into v_returned
      from public.get_or_create_today_literacy_tasks(v_child, array[]::uuid[]);
    select count(*) into v_count
      from public.child_literacy_daily_task_snapshot_items item
      join public.child_literacy_daily_task_snapshots snapshot
        on snapshot.id = item.snapshot_id
     where snapshot.child_id = v_child
       and snapshot.snapshot_date = v_today;
    if v_returned <> 8 or v_count <> 8 then
        raise exception '当天快照被重复生成或截断: returned=%, count=%', v_returned, v_count;
    end if;
end;
$$;

reset role;

-- 无配置记录时回退默认 6。
delete from public.child_literacy_daily_task_snapshots
 where child_id = current_setting('verify.child_uid')::uuid
   and snapshot_date = (timezone('Asia/Shanghai', now()))::date;
delete from public.child_literacy_settings
 where child_id = current_setting('verify.child_uid')::uuid;

set local role authenticated;

do $$
declare
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_today date := (timezone('Asia/Shanghai', now()))::date;
    v_returned integer;
    v_count integer;
    v_max_position integer;
begin
    -- 15. 无配置记录：按默认 6 生成快照。同样先单独调用 RPC。
    select count(*) into v_returned
      from public.get_or_create_today_literacy_tasks(v_child, array[]::uuid[]);
    if v_returned <> 6 then
        raise exception '默认 6 字 RPC 返回数不符: %', v_returned;
    end if;

    select count(*), max(item.position)
      into v_count, v_max_position
      from public.child_literacy_daily_task_snapshot_items item
      join public.child_literacy_daily_task_snapshots snapshot
        on snapshot.id = item.snapshot_id
     where snapshot.child_id = v_child
       and snapshot.snapshot_date = v_today;
    if v_count <> 6 or v_max_position <> 5 then
        raise exception '默认 6 字快照失败: count=%, max_position=%', v_count, v_max_position;
    end if;
end;
$$;

reset role;

-- 16. position 约束定义已放宽到 98。
do $$
declare
    v_definition text;
begin
    select pg_get_constraintdef(oid) into v_definition
      from pg_constraint
     where conrelid = 'public.child_literacy_daily_task_snapshot_items'::regclass
       and conname like '%position%';
    if v_definition is null or v_definition not like '%98%' then
        raise exception 'position 约束未放宽到 98: %', v_definition;
    end if;
end;
$$;

rollback;

-- 全部通过时本脚本无报错结束；任何断言失败会抛异常并自动回滚。
