-- 家长端星星管理与负数星星策略迁移。
-- 依赖：users、point_records（支持 type = 'manual'）、tasks 及 20260930_kid_real_rewards.sql（或等价本地业务基线）。
-- 线上 Supabase 与本地 lemon-kids-local 均可重复执行；不删除或改写既有历史流水。

BEGIN;

DO $$
BEGIN
    IF to_regclass('public.users') IS NULL
       OR to_regclass('public.point_records') IS NULL
       OR to_regclass('public.tasks') IS NULL
       OR NOT EXISTS (
           SELECT 1
             FROM information_schema.columns
            WHERE table_schema = 'public'
              AND table_name = 'users'
              AND column_name = 'total_points'
       )
       OR to_regprocedure('public.redeem_reward(uuid,uuid,uuid)') IS NULL THEN
        RAISE EXCEPTION '缺少业务基线表或函数，请先确认已部署奖励与任务基线迁移';
    END IF;
END $$;

-- 1. 升级本月累计星星口径：纳入当月（Asia/Shanghai）task_complete 与 manual 净累计；
--    允许孩子本人与同家庭家长调用。
CREATE OR REPLACE FUNCTION public.get_monthly_task_points(p_child_id uuid)
RETURNS integer
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_caller_id uuid := auth.uid();
    v_caller_role text;
    v_caller_family_id uuid;
    v_child_family_id uuid;
    v_total integer;
BEGIN
    IF v_caller_id IS NULL OR p_child_id IS NULL THEN
        RAISE EXCEPTION 'Not authorized to read monthly points' USING ERRCODE = '42501';
    END IF;

    SELECT role, family_id
      INTO v_caller_role, v_caller_family_id
      FROM public.users
     WHERE uid = v_caller_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Not authorized to read monthly points' USING ERRCODE = '42501';
    END IF;

    SELECT family_id
      INTO v_child_family_id
      FROM public.users
     WHERE uid = p_child_id
       AND role = 'child';

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Child account not found' USING ERRCODE = '42501';
    END IF;

    IF NOT (
        (v_caller_id = p_child_id AND v_caller_role = 'child')
        OR (v_caller_role = 'parent' AND v_caller_family_id IS NOT NULL AND v_caller_family_id = v_child_family_id)
    ) THEN
        RAISE EXCEPTION 'Not authorized to read monthly points' USING ERRCODE = '42501';
    END IF;

    SELECT COALESCE(SUM(amount), 0)::integer
      INTO v_total
      FROM public.point_records
     WHERE child_id = p_child_id
       AND type IN ('task_complete', 'manual')
       AND timestamp >= date_trunc('month', now() AT TIME ZONE 'Asia/Shanghai') AT TIME ZONE 'Asia/Shanghai'
       AND timestamp < (date_trunc('month', now() AT TIME ZONE 'Asia/Shanghai') + interval '1 month') AT TIME ZONE 'Asia/Shanghai';

    RETURN v_total;
END;
$$;

-- 2. 新增家长手动加星/扣星受控 RPC：校验同家庭家长身份、原子锁行更新余额并写 manual 流水。
--    单次变动范围：-99..99 且非 0；原因选填，最长 100 字；允许将余额扣至负数。
CREATE OR REPLACE FUNCTION public.adjust_child_points(
    p_child_id uuid,
    p_amount integer,
    p_reason text DEFAULT NULL
)
RETURNS TABLE (
    balance integer,
    monthly_points integer,
    record_id uuid
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
#variable_conflict use_column
DECLARE
    v_caller_id uuid := auth.uid();
    v_family_id uuid;
    v_child public.users%ROWTYPE;
    v_trimmed_reason text;
    v_reason text;
    v_new_balance integer;
    v_monthly_points integer;
    v_record_id uuid;
BEGIN
    IF v_caller_id IS NULL THEN
        RAISE EXCEPTION 'Authentication required' USING ERRCODE = '42501';
    END IF;

    SELECT family_id
      INTO v_family_id
      FROM public.users
     WHERE uid = v_caller_id
       AND role = 'parent';

    IF NOT FOUND OR v_family_id IS NULL THEN
        RAISE EXCEPTION 'Only parents can adjust child points' USING ERRCODE = '42501';
    END IF;

    IF p_child_id IS NULL THEN
        RAISE EXCEPTION 'Child ID is required' USING ERRCODE = '22023';
    END IF;

    SELECT *
      INTO v_child
      FROM public.users
     WHERE uid = p_child_id
       AND family_id = v_family_id
       AND role = 'child'
       FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Child not found in current family' USING ERRCODE = '42501';
    END IF;

    IF p_amount IS NULL OR p_amount = 0 OR abs(p_amount) > 99 THEN
        RAISE EXCEPTION 'Adjustment amount must be non-zero and between -99 and 99' USING ERRCODE = '22023';
    END IF;

    v_trimmed_reason := NULLIF(btrim(COALESCE(p_reason, '')), '');
    IF v_trimmed_reason IS NOT NULL AND char_length(v_trimmed_reason) > 100 THEN
        RAISE EXCEPTION 'Adjustment reason must be 100 characters or fewer' USING ERRCODE = '22023';
    END IF;

    v_reason := COALESCE(
        v_trimmed_reason,
        CASE WHEN p_amount > 0 THEN '家长加星' ELSE '家长扣星' END
    );

    v_new_balance := v_child.total_points + p_amount;

    UPDATE public.users
       SET total_points = v_new_balance
     WHERE uid = p_child_id;

    INSERT INTO public.point_records (
        family_id,
        child_id,
        amount,
        balance,
        reason,
        type
    )
    VALUES (
        v_family_id,
        p_child_id,
        p_amount,
        v_new_balance,
        v_reason,
        'manual'
    )
    RETURNING id INTO v_record_id;

    v_monthly_points := public.get_monthly_task_points(p_child_id);

    RETURN QUERY SELECT v_new_balance, v_monthly_points, v_record_id;
END;
$$;

-- 3. 升级任务完成撤销 RPC：移除余额不足拦截，允许撤销已消费星星的任务后余额变为负数。
CREATE OR REPLACE FUNCTION public.undo_task_completion(p_task_id uuid, p_child_id uuid)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_task public.tasks%ROWTYPE;
    v_record public.point_records%ROWTYPE;
    v_balance integer;
BEGIN
    IF auth.uid() IS DISTINCT FROM p_child_id
       OR NOT EXISTS (
           SELECT 1
             FROM public.users
            WHERE uid = auth.uid()
              AND role = 'child'
       ) THEN
        RAISE EXCEPTION 'Only the task owner can undo completion' USING ERRCODE = '42501';
    END IF;

    SELECT *
      INTO v_task
      FROM public.tasks
     WHERE id = p_task_id
       AND deleted_at IS NULL
       FOR UPDATE;

    IF NOT FOUND
       OR v_task.child_id <> p_child_id
       OR v_task.status NOT IN ('done', 'verified') THEN
        RAISE EXCEPTION 'Task completion cannot be undone';
    END IF;

    SELECT *
      INTO v_record
      FROM public.point_records
     WHERE related_task_id = p_task_id
       AND child_id = p_child_id
       AND type = 'task_complete'
     ORDER BY timestamp DESC
     LIMIT 1
       FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Task completion record not found';
    END IF;

    SELECT total_points
      INTO v_balance
      FROM public.users
     WHERE uid = p_child_id
       FOR UPDATE;

    UPDATE public.tasks
       SET status = 'pending',
           completed_at = NULL,
           verified_at = NULL
     WHERE id = p_task_id;

    UPDATE public.users
       SET total_points = v_balance - v_record.amount
     WHERE uid = p_child_id;

    DELETE FROM public.point_records
     WHERE id = v_record.id;
END;
$$;

REVOKE ALL ON FUNCTION public.get_monthly_task_points(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.get_monthly_task_points(uuid) TO authenticated;

REVOKE ALL ON FUNCTION public.adjust_child_points(uuid, integer, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.adjust_child_points(uuid, integer, text) TO authenticated;

REVOKE ALL ON FUNCTION public.undo_task_completion(uuid, uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.undo_task_completion(uuid, uuid) TO authenticated;

NOTIFY pgrst, 'reload schema';

COMMIT;
