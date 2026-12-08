-- 验证 20261208_parent_star_management.sql 的部署结果。
-- 单事务执行，全部临时数据与余额改动在末尾 ROLLBACK，不污染业务数据。
-- 若库中存在约定的测试家庭/账号则优先使用；否则自动挑选首个含家长与孩子的家庭。

BEGIN;

DO $$
DECLARE
    v_parent_uid uuid;
    v_child_uid uuid;
    v_family_id uuid;
    v_other_parent_uid uuid;
BEGIN
    -- 1. 检查函数签名唯一且存在
    IF (SELECT count(*) FROM pg_proc WHERE pronamespace = 'public'::regnamespace AND proname = 'adjust_child_points') <> 1
       OR to_regprocedure('public.adjust_child_points(uuid,integer,text)') IS NULL THEN
        RAISE EXCEPTION 'adjust_child_points 签名数量或参数类型不符合预期';
    END IF;
    IF (SELECT count(*) FROM pg_proc WHERE pronamespace = 'public'::regnamespace AND proname = 'get_monthly_task_points') <> 1
       OR to_regprocedure('public.get_monthly_task_points(uuid)') IS NULL THEN
        RAISE EXCEPTION 'get_monthly_task_points 签名数量或参数类型不符合预期';
    END IF;
    IF (SELECT count(*) FROM pg_proc WHERE pronamespace = 'public'::regnamespace AND proname = 'undo_task_completion') <> 1
       OR to_regprocedure('public.undo_task_completion(uuid,uuid)') IS NULL THEN
        RAISE EXCEPTION 'undo_task_completion 签名数量或参数类型不符合预期';
    END IF;

    -- 2. 确定验证账号
    IF EXISTS (
        SELECT 1 FROM public.users
         WHERE uid = '7b42e86a-7826-45e8-b6b7-34f39436e88c'
           AND role = 'parent'
           AND family_id = '88a063c5-f1dc-4c1e-b311-458f33eb1e4a'
    ) AND EXISTS (
        SELECT 1 FROM public.users
         WHERE uid = 'b6b1843a-be34-4570-9212-bbca21a1bb75'
           AND role = 'child'
           AND family_id = '88a063c5-f1dc-4c1e-b311-458f33eb1e4a'
    ) THEN
        v_parent_uid := '7b42e86a-7826-45e8-b6b7-34f39436e88c';
        v_child_uid := 'b6b1843a-be34-4570-9212-bbca21a1bb75';
        v_family_id := '88a063c5-f1dc-4c1e-b311-458f33eb1e4a';
    ELSE
        SELECT p.uid, c.uid, p.family_id
          INTO v_parent_uid, v_child_uid, v_family_id
          FROM public.users p
          JOIN public.users c
            ON c.family_id = p.family_id
         WHERE p.role = 'parent'
           AND c.role = 'child'
         LIMIT 1;
    END IF;

    IF v_parent_uid IS NULL OR v_child_uid IS NULL OR v_family_id IS NULL THEN
        RAISE EXCEPTION '未找到同家庭家长与孩子账号，无法执行验证';
    END IF;

    SELECT u.uid
      INTO v_other_parent_uid
      FROM public.users u
     WHERE u.role = 'parent'
       AND u.family_id IS DISTINCT FROM v_family_id
     LIMIT 1;

    PERFORM set_config('verify.parent_uid', v_parent_uid::text, true);
    PERFORM set_config('verify.child_uid', v_child_uid::text, true);
    PERFORM set_config('verify.family_id', v_family_id::text, true);
    PERFORM set_config('verify.other_parent_uid', COALESCE(v_other_parent_uid::text, ''), true);
END $$;

-- 3. 确定起始余额与测试夹具（事务末尾统一 ROLLBACK）
UPDATE public.users
   SET total_points = 3
 WHERE uid = current_setting('verify.child_uid')::uuid;

DO $$
DECLARE
    v_family uuid := current_setting('verify.family_id')::uuid;
    v_parent uuid := current_setting('verify.parent_uid')::uuid;
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_task_id uuid := gen_random_uuid();
    v_reward_id uuid := gen_random_uuid();
    v_redeem_id uuid := gen_random_uuid();
    v_today date := (timezone('Asia/Shanghai', now()))::date;
BEGIN
    -- 插入一条已完成任务及正向 task_complete 流水，用于验证撤销可扣成负数
    INSERT INTO public.tasks (
        id, family_id, title, description, child_id, created_by,
        status, category, due_date, reward_points, completed_at, verified_at
    )
    VALUES (
        v_task_id, v_family, '验证撤销负余额任务', '', v_child, v_parent,
        'done', '其他', v_today, 10, now(), now()
    );

    INSERT INTO public.point_records (
        family_id, child_id, amount, balance, reason, type, related_task_id
    )
    VALUES (
        v_family, v_child, 10, 3, '完成任务：验证撤销负余额任务', 'task_complete', v_task_id
    );

    -- 插入一条测试奖励与一条奖励兑换/退款流水，验证 get_monthly_task_points 不受奖励流水影响
    INSERT INTO public.rewards (id, family_id, title, cost, repeatable, is_active, cover_key)
    VALUES (v_reward_id, v_family, '验证负余额不可兑换奖励', 1, true, true, 'gift');

    INSERT INTO public.point_records (
        family_id, child_id, amount, balance, reason, type, related_reward_id
    )
    VALUES
        (v_family, v_child, -50, 3, '测试兑换扣星', 'reward_redeem', v_reward_id),
        (v_family, v_child, 50, 3, '测试兑换退星', 'reward_refund', v_reward_id);

    PERFORM set_config('verify.task_id', v_task_id::text, true);
    PERFORM set_config('verify.reward_id', v_reward_id::text, true);
    PERFORM set_config('verify.redeem_id', v_redeem_id::text, true);
END $$;

-- 4. 孩子身份记录基线 EXP（调用 growth_snapshot 前提：环境已部署 growth_snapshot）
SELECT set_config('request.jwt.claim.sub', current_setting('verify.child_uid'), true);
SET LOCAL ROLE authenticated;

DO $$
DECLARE
    v_has_growth boolean := to_regprocedure('public.growth_snapshot()') IS NOT NULL;
    v_exp_before bigint;
BEGIN
    IF v_has_growth THEN
        v_exp_before := COALESCE((public.growth_snapshot()->>'total_exp')::bigint, 0);
        PERFORM set_config('verify.exp_before', v_exp_before::text, true);
    ELSE
        PERFORM set_config('verify.exp_before', '', true);
    END IF;
END $$;

RESET ROLE;

-- 5. 家长身份验证 adjust_child_points、本月累计与越权拦截
SELECT set_config('request.jwt.claim.sub', current_setting('verify.parent_uid'), true);
SET LOCAL ROLE authenticated;

DO $$
DECLARE
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_monthly_before integer;
    v_adj record;
    v_rec record;
    v_denied boolean;
BEGIN
    v_monthly_before := public.get_monthly_task_points(v_child);

    -- 5.1 家长加星 +5（带首尾空格，验证 trim）
    SELECT * INTO v_adj FROM public.adjust_child_points(v_child, 5, '  表现很棒  ');
    IF v_adj.balance <> 8 OR v_adj.monthly_points <> v_monthly_before + 5 OR v_adj.record_id IS NULL THEN
        RAISE EXCEPTION '家长加星返回不符合预期: %', row_to_json(v_adj);
    END IF;

    SELECT * INTO v_rec FROM public.point_records WHERE id = v_adj.record_id;
    IF v_rec.type <> 'manual' OR v_rec.amount <> 5 OR v_rec.balance <> 8 OR v_rec.reason <> '表现很棒' THEN
        RAISE EXCEPTION '家长加星流水不符合预期: %', row_to_json(v_rec);
    END IF;

    -- 5.2 家长扣星 -10（留空原因，余额从 8 变为 -2）
    SELECT * INTO v_adj FROM public.adjust_child_points(v_child, -10, '   ');
    IF v_adj.balance <> -2 OR v_adj.monthly_points <> v_monthly_before - 5 THEN
        RAISE EXCEPTION '家长扣星至负数返回不符合预期: %', row_to_json(v_adj);
    END IF;

    SELECT * INTO v_rec FROM public.point_records WHERE id = v_adj.record_id;
    IF v_rec.type <> 'manual' OR v_rec.amount <> -10 OR v_rec.balance <> -2 OR v_rec.reason <> '家长扣星' THEN
        RAISE EXCEPTION '家长扣星默认原因或流水不符合预期: %', row_to_json(v_rec);
    END IF;

    -- 5.3 边界拦截：0、100、-100、NULL、超 100 字原因
    v_denied := false;
    BEGIN PERFORM public.adjust_child_points(v_child, 0, 'test'); EXCEPTION WHEN OTHERS THEN v_denied := true; END;
    IF NOT v_denied THEN RAISE EXCEPTION '0 未被拦截'; END IF;

    v_denied := false;
    BEGIN PERFORM public.adjust_child_points(v_child, 100, 'test'); EXCEPTION WHEN OTHERS THEN v_denied := true; END;
    IF NOT v_denied THEN RAISE EXCEPTION '100 未被拦截'; END IF;

    v_denied := false;
    BEGIN PERFORM public.adjust_child_points(v_child, -100, 'test'); EXCEPTION WHEN OTHERS THEN v_denied := true; END;
    IF NOT v_denied THEN RAISE EXCEPTION '-100 未被拦截'; END IF;

    v_denied := false;
    BEGIN PERFORM public.adjust_child_points(v_child, NULL, 'test'); EXCEPTION WHEN OTHERS THEN v_denied := true; END;
    IF NOT v_denied THEN RAISE EXCEPTION 'NULL 数量未被拦截'; END IF;

    v_denied := false;
    BEGIN PERFORM public.adjust_child_points(v_child, 1, repeat('a', 101)); EXCEPTION WHEN OTHERS THEN v_denied := true; END;
    IF NOT v_denied THEN RAISE EXCEPTION '超 100 字原因未被拦截'; END IF;

    -- 5.4 直接修改 users.total_points 必须被 RLS（跨账号 0 行）或触发器（本人行抛异常）拦截
    v_denied := false;
    BEGIN
        UPDATE public.users SET total_points = 999 WHERE uid = v_child;
        IF NOT FOUND THEN
            v_denied := true;
        END IF;
    EXCEPTION WHEN OTHERS THEN
        v_denied := true;
    END;
    IF NOT v_denied OR (SELECT total_points FROM public.users WHERE uid = v_child) <> -2 THEN
        RAISE EXCEPTION '家长直接修改孩子 users.total_points 未被拦截';
    END IF;

    v_denied := false;
    BEGIN
        UPDATE public.users SET total_points = 999 WHERE uid = auth.uid();
        IF NOT FOUND THEN
            v_denied := true;
        END IF;
    EXCEPTION WHEN OTHERS THEN
        v_denied := true;
    END;
    IF NOT v_denied THEN
        RAISE EXCEPTION '家长本人直接修改 users.total_points 未被触发器/RLS 拦截';
    END IF;
END $$;

RESET ROLE;

-- 6. 跨家庭家长权限拒绝（若库中存在其他家庭家长）
SELECT set_config('request.jwt.claim.sub', NULLIF(current_setting('verify.other_parent_uid'), ''), true);
SET LOCAL ROLE authenticated;

DO $$
DECLARE
    v_other text := current_setting('verify.other_parent_uid');
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_denied boolean;
BEGIN
    IF v_other <> '' THEN
        v_denied := false;
        BEGIN PERFORM public.adjust_child_points(v_child, 1, '跨家庭'); EXCEPTION WHEN OTHERS THEN v_denied := true; END;
        IF NOT v_denied THEN RAISE EXCEPTION '跨家庭家长调用 adjust_child_points 未被拦截'; END IF;

        v_denied := false;
        BEGIN PERFORM public.get_monthly_task_points(v_child); EXCEPTION WHEN OTHERS THEN v_denied := true; END;
        IF NOT v_denied THEN RAISE EXCEPTION '跨家庭家长调用 get_monthly_task_points 未被拦截'; END IF;
    ELSE
        RAISE NOTICE '库中暂无第二家庭家长账号，跳过跨家庭拒绝校验';
    END IF;
END $$;

RESET ROLE;

-- 7. 孩子身份验证：禁止调星、可读本月累计、EXP 不变、负余额禁兑换、撤销可扣至更负
SELECT set_config('request.jwt.claim.sub', current_setting('verify.child_uid'), true);
SET LOCAL ROLE authenticated;

DO $$
DECLARE
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_task_id uuid := current_setting('verify.task_id')::uuid;
    v_reward_id uuid := current_setting('verify.reward_id')::uuid;
    v_redeem_id uuid := current_setting('verify.redeem_id')::uuid;
    v_exp_before_str text := current_setting('verify.exp_before');
    v_exp_after bigint;
    v_monthly_before_undo integer;
    v_monthly_after_undo integer;
    v_balance_after_undo integer;
    v_task_status text;
    v_denied boolean;
BEGIN
    -- 7.0 孩子本人直接修改自己 users.total_points 必须被触发器或 RLS 拦截
    v_denied := false;
    BEGIN
        UPDATE public.users SET total_points = 999 WHERE uid = v_child;
        IF NOT FOUND THEN
            v_denied := true;
        END IF;
    EXCEPTION WHEN OTHERS THEN
        v_denied := true;
    END;
    IF NOT v_denied OR (SELECT total_points FROM public.users WHERE uid = v_child) <> -2 THEN
        RAISE EXCEPTION '孩子本人直接修改 users.total_points 未被触发器/RLS 拦截';
    END IF;

    -- 7.1 孩子本人不能调用 adjust_child_points
    v_denied := false;
    BEGIN
        PERFORM public.adjust_child_points(v_child, 1, '孩子自加');
    EXCEPTION WHEN OTHERS THEN
        v_denied := true;
    END;
    IF NOT v_denied THEN
        RAISE EXCEPTION '孩子本人调用 adjust_child_points 未被拒绝';
    END IF;

    -- 7.2 家长 manual 加/扣星后，growth_snapshot().total_exp 不变
    IF v_exp_before_str <> '' THEN
        v_exp_after := COALESCE((public.growth_snapshot()->>'total_exp')::bigint, 0);
        IF v_exp_after <> v_exp_before_str::bigint THEN
            RAISE EXCEPTION '家长 manual 调星影响了 growth_snapshot.total_exp: % -> %', v_exp_before_str, v_exp_after;
        END IF;
    END IF;

    -- 7.3 当前余额为 -2，兑换 1 星奖励必须失败
    v_denied := false;
    BEGIN
        PERFORM public.redeem_reward(v_reward_id, v_child, v_redeem_id);
    EXCEPTION WHEN OTHERS THEN
        v_denied := true;
    END;
    IF NOT v_denied THEN
        RAISE EXCEPTION '负余额下 redeem_reward 未被拦截';
    END IF;

    -- 7.4 撤销 10 星已完成任务（当前余额 -2 < 10）：应成功并扣至 -12，且本月累计同步减少 10
    v_monthly_before_undo := public.get_monthly_task_points(v_child);
    PERFORM public.undo_task_completion(v_task_id, v_child);

    SELECT total_points INTO v_balance_after_undo FROM public.users WHERE uid = v_child;
    SELECT status INTO v_task_status FROM public.tasks WHERE id = v_task_id;
    v_monthly_after_undo := public.get_monthly_task_points(v_child);

    IF v_balance_after_undo <> -12 OR v_task_status <> 'pending' THEN
        RAISE EXCEPTION '负余额撤销任务结果不符合预期: balance=%, status=%', v_balance_after_undo, v_task_status;
    END IF;
    IF v_monthly_after_undo <> v_monthly_before_undo - 10 THEN
        RAISE EXCEPTION '撤销任务后本月累计未减少 10: % -> %', v_monthly_before_undo, v_monthly_after_undo;
    END IF;
END $$;

RESET ROLE;

-- 8. 匿名角色拒绝校验
SET LOCAL ROLE anon;
DO $$
DECLARE
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_task_id uuid := current_setting('verify.task_id')::uuid;
    v_denied boolean;
BEGIN
    v_denied := false;
    BEGIN PERFORM public.adjust_child_points(v_child, 1, 'anon'); EXCEPTION WHEN OTHERS THEN v_denied := true; END;
    IF NOT v_denied THEN RAISE EXCEPTION 'anon 调用 adjust_child_points 未被拒绝'; END IF;

    v_denied := false;
    BEGIN PERFORM public.get_monthly_task_points(v_child); EXCEPTION WHEN OTHERS THEN v_denied := true; END;
    IF NOT v_denied THEN RAISE EXCEPTION 'anon 调用 get_monthly_task_points 未被拒绝'; END IF;

    v_denied := false;
    BEGIN PERFORM public.undo_task_completion(v_task_id, v_child); EXCEPTION WHEN OTHERS THEN v_denied := true; END;
    IF NOT v_denied THEN RAISE EXCEPTION 'anon 调用 undo_task_completion 未被拒绝'; END IF;
END $$;

RESET ROLE;

-- 全部测试写入回滚，不污染线上/本地业务数据
ROLLBACK;
