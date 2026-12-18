-- 家长端奖励软删除迁移：新增 deleted_at 列、状态约束、RLS 隔离及受控 delete_reward RPC。
-- 保留 public.rewards 主键行，确保星星银行已有兑换展示、使用、取消退星及幂等重放不受影响。
-- 可重复执行；上线前先审查并在目标环境运行 20261218_reward_soft_delete_verify.sql。

BEGIN;

DO $$
BEGIN
    IF to_regclass('public.rewards') IS NULL
       OR to_regclass('public.users') IS NULL
       OR to_regclass('public.reward_redemptions') IS NULL THEN
        RAISE EXCEPTION '缺少 rewards / users / reward_redemptions 基线表，请先确认已部署奖励基线迁移';
    END IF;
END $$;

ALTER TABLE public.rewards
    ADD COLUMN IF NOT EXISTS deleted_at timestamptz DEFAULT NULL;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM public.rewards
         WHERE deleted_at IS NOT NULL
           AND (is_active OR is_featured OR image_path IS NOT NULL)
    ) THEN
        RAISE EXCEPTION 'rewards 存在已删除但未清空启用/大心愿/图片路径的记录，请先核对';
    END IF;

    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint
         WHERE conrelid = 'public.rewards'::regclass
           AND conname = 'rewards_deleted_state_valid'
    ) THEN
        ALTER TABLE public.rewards
            ADD CONSTRAINT rewards_deleted_state_valid
            CHECK (
                deleted_at IS NULL
                OR (NOT is_active AND NOT is_featured AND image_path IS NULL)
            );
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_rewards_family_not_deleted
    ON public.rewards (family_id, created_at DESC)
    WHERE deleted_at IS NULL;

-- 收紧 RLS：已删除奖励对客户端完全不可见、不可通过普通 UPDATE 修改或复活，且禁止物理 DELETE。
REVOKE DELETE ON public.rewards FROM PUBLIC, anon, authenticated;
DROP POLICY IF EXISTS rewards_delete_parent ON public.rewards;

DROP POLICY IF EXISTS rewards_select_family ON public.rewards;
CREATE POLICY rewards_select_family ON public.rewards FOR SELECT TO authenticated
    USING (
        rewards.deleted_at IS NULL
        AND EXISTS (
            SELECT 1
              FROM public.users u
             WHERE u.uid = auth.uid()
               AND u.family_id = rewards.family_id
               AND (u.role = 'parent' OR rewards.is_active)
        )
    );

DROP POLICY IF EXISTS rewards_insert_parent ON public.rewards;
CREATE POLICY rewards_insert_parent ON public.rewards FOR INSERT TO authenticated
    WITH CHECK (
        rewards.deleted_at IS NULL
        AND EXISTS (
            SELECT 1
              FROM public.users u
             WHERE u.uid = auth.uid()
               AND u.family_id = rewards.family_id
               AND u.role = 'parent'
        )
    );

DROP POLICY IF EXISTS rewards_update_parent ON public.rewards;
CREATE POLICY rewards_update_parent ON public.rewards FOR UPDATE TO authenticated
    USING (
        rewards.deleted_at IS NULL
        AND EXISTS (
            SELECT 1
              FROM public.users u
             WHERE u.uid = auth.uid()
               AND u.family_id = rewards.family_id
               AND u.role = 'parent'
        )
    )
    WITH CHECK (
        rewards.deleted_at IS NULL
        AND EXISTS (
            SELECT 1
              FROM public.users u
             WHERE u.uid = auth.uid()
               AND u.family_id = rewards.family_id
               AND u.role = 'parent'
        )
    );

-- 受控软删除 RPC：校验同家庭家长身份，原子置 deleted_at、停用、取消大心愿并返回原图片路径供客户端清理。
DROP FUNCTION IF EXISTS public.delete_reward(uuid);
CREATE FUNCTION public.delete_reward(p_reward_id uuid)
RETURNS TABLE(deleted_image_path text)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
#variable_conflict use_column
DECLARE
    v_caller_id uuid := auth.uid();
    v_family_id uuid;
    v_reward public.rewards%ROWTYPE;
    v_image_path text;
BEGIN
    IF v_caller_id IS NULL OR p_reward_id IS NULL THEN
        RAISE EXCEPTION 'Not authorized to delete reward' USING ERRCODE = '42501';
    END IF;

    SELECT family_id
      INTO v_family_id
      FROM public.users
     WHERE uid = v_caller_id
       AND role = 'parent';

    IF NOT FOUND OR v_family_id IS NULL THEN
        RAISE EXCEPTION 'Only parents can delete rewards' USING ERRCODE = '42501';
    END IF;

    SELECT *
      INTO v_reward
      FROM public.rewards
     WHERE id = p_reward_id
       AND family_id = v_family_id
     FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Reward not found' USING ERRCODE = 'P0002';
    END IF;

    IF v_reward.deleted_at IS NOT NULL THEN
        RETURN QUERY SELECT NULL::text;
        RETURN;
    END IF;

    v_image_path := v_reward.image_path;

    UPDATE public.rewards
       SET deleted_at = now(),
           is_active = false,
           is_featured = false,
           image_path = NULL
     WHERE id = p_reward_id;

    RETURN QUERY SELECT v_image_path;
END;
$$;

REVOKE ALL ON FUNCTION public.delete_reward(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.delete_reward(uuid) TO authenticated;

NOTIFY pgrst, 'reload schema';

COMMIT;
