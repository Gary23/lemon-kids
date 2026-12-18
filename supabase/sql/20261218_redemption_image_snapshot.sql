-- 家长端兑换记录图片快照保留与存储防误删迁移：
-- 1. public.reward_redemptions 增加 image_path_snapshot 并回填既有未删图的兑换记录；
-- 2. redeem_reward 写入图片快照；
-- 3. can_delete_reward_image 与 delete_reward 校验兑换记录引用，避免删除/换图误删仍在兑换袋展示的图片。
-- 依赖：20261004_reward_images.sql、20260930_kid_real_rewards.sql、20261218_reward_soft_delete.sql。

BEGIN;

DO $$
BEGIN
    IF to_regclass('public.rewards') IS NULL
       OR to_regclass('public.reward_redemptions') IS NULL
       OR to_regprocedure('public.redeem_reward(uuid,uuid,uuid)') IS NULL
       OR to_regprocedure('public.delete_reward(uuid)') IS NULL
       OR to_regprocedure('public.can_delete_reward_image(text)') IS NULL THEN
        RAISE EXCEPTION '缺少奖励图片、兑换或软删除基线对象，请先确认前置迁移已部署';
    END IF;
END $$;

ALTER TABLE public.reward_redemptions
    ADD COLUMN IF NOT EXISTS image_path_snapshot TEXT;

UPDATE public.reward_redemptions d
   SET image_path_snapshot = r.image_path
  FROM public.rewards r
 WHERE d.reward_id = r.id
   AND d.image_path_snapshot IS NULL
   AND r.image_path IS NOT NULL
   AND r.family_id = d.family_id;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM public.reward_redemptions
         WHERE image_path_snapshot IS NOT NULL
           AND image_path_snapshot !~ ('^' || family_id::text || '/[0-9a-fA-F-]{36}\.jpg$')
    ) THEN
        RAISE EXCEPTION 'reward_redemptions.image_path_snapshot 存在不符合家庭路径的记录，请先核对';
    END IF;

    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint
         WHERE conrelid = 'public.reward_redemptions'::regclass
           AND conname = 'reward_redemptions_image_path_family'
    ) THEN
        ALTER TABLE public.reward_redemptions
            ADD CONSTRAINT reward_redemptions_image_path_family
            CHECK (
                image_path_snapshot IS NULL
                OR image_path_snapshot ~ ('^' || family_id::text || '/[0-9a-fA-F-]{36}\.jpg$')
            );
    END IF;
END $$;

-- 只要仍有奖励或兑换快照引用该图片路径，就不允许从 reward-images 存储桶删除。
CREATE OR REPLACE FUNCTION public.can_delete_reward_image(p_path TEXT)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
    SELECT public.can_access_reward_image(p_path, true)
       AND NOT EXISTS (SELECT 1 FROM public.rewards r WHERE r.image_path = p_path)
       AND NOT EXISTS (SELECT 1 FROM public.reward_redemptions d WHERE d.image_path_snapshot = p_path);
$$;

REVOKE ALL ON FUNCTION public.can_delete_reward_image(TEXT) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.can_delete_reward_image(TEXT) TO authenticated;

-- 升级兑换 RPC：在单事务中记录奖励当前主图路径快照。
CREATE OR REPLACE FUNCTION public.redeem_reward(p_reward_id uuid, p_child_id uuid, p_request_id uuid)
RETURNS uuid
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_reward public.rewards%ROWTYPE;
    v_user public.users%ROWTYPE;
    v_existing public.reward_redemptions%ROWTYPE;
    v_point_id uuid;
    v_balance integer;
BEGIN
    IF auth.uid() IS DISTINCT FROM p_child_id OR p_request_id IS NULL OR
       NOT EXISTS (SELECT 1 FROM public.users WHERE uid = auth.uid() AND role = 'child') THEN
        RAISE EXCEPTION 'Only the child can redeem';
    END IF;

    SELECT * INTO v_reward FROM public.rewards WHERE id = p_reward_id FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Reward not found'; END IF;

    SELECT * INTO v_existing FROM public.reward_redemptions WHERE id = p_request_id;
    IF FOUND THEN
        IF v_existing.child_id <> p_child_id OR v_existing.reward_id <> p_reward_id THEN
            RAISE EXCEPTION 'Request ID belongs to another redemption';
        END IF;
        RETURN v_existing.id;
    END IF;

    SELECT * INTO v_user FROM public.users WHERE uid = p_child_id FOR UPDATE;
    IF v_user.family_id IS DISTINCT FROM v_reward.family_id THEN
        RAISE EXCEPTION 'Reward is outside current family';
    END IF;

    IF v_reward.deleted_at IS NOT NULL OR NOT v_reward.is_active THEN
        RAISE EXCEPTION 'Reward is inactive';
    END IF;

    IF NOT v_reward.repeatable AND (
        EXISTS (SELECT 1 FROM public.reward_redemptions
                WHERE reward_id = v_reward.id AND status <> 'cancelled') OR
        EXISTS (SELECT 1 FROM public.point_records
                WHERE related_reward_id = v_reward.id AND type = 'reward_redeem'
                  AND related_redemption_id IS NULL)
    ) THEN
        RAISE EXCEPTION 'One-time reward already redeemed';
    END IF;

    IF v_user.total_points < v_reward.cost THEN
        RAISE EXCEPTION 'Insufficient points';
    END IF;

    v_balance := v_user.total_points - v_reward.cost;
    UPDATE public.users SET total_points = v_balance WHERE uid = p_child_id;

    INSERT INTO public.reward_redemptions (
        id, family_id, child_id, reward_id,
        title_snapshot, cost_snapshot, repeatable_snapshot, image_path_snapshot
    )
    VALUES (
        p_request_id, v_reward.family_id, p_child_id, v_reward.id,
        v_reward.title, v_reward.cost, v_reward.repeatable, v_reward.image_path
    );

    INSERT INTO public.point_records
        (family_id, child_id, amount, balance, reason, type, related_reward_id, related_redemption_id)
    VALUES (
        v_reward.family_id, p_child_id, -v_reward.cost, v_balance,
        '兑换奖励：' || v_reward.title, 'reward_redeem', v_reward.id, p_request_id
    )
    RETURNING id INTO v_point_id;

    UPDATE public.reward_redemptions
       SET redeem_point_record_id = v_point_id
     WHERE id = p_request_id;

    RETURN p_request_id;
END;
$$;

REVOKE ALL ON FUNCTION public.redeem_reward(uuid, uuid, uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.redeem_reward(uuid, uuid, uuid) TO authenticated;

-- 升级软删除 RPC：若原图片仍被兑换快照（或其它奖励）引用，则返回 NULL 以保留存储桶原图。
CREATE OR REPLACE FUNCTION public.delete_reward(p_reward_id uuid)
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

    IF v_image_path IS NOT NULL AND (
        EXISTS (SELECT 1 FROM public.rewards r WHERE r.image_path = v_image_path)
        OR EXISTS (SELECT 1 FROM public.reward_redemptions d WHERE d.image_path_snapshot = v_image_path)
    ) THEN
        v_image_path := NULL;
    END IF;

    RETURN QUERY SELECT v_image_path;
END;
$$;

REVOKE ALL ON FUNCTION public.delete_reward(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.delete_reward(uuid) TO authenticated;

NOTIFY pgrst, 'reload schema';

COMMIT;
