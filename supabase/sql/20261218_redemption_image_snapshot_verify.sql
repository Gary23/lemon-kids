-- 验证 20261218_redemption_image_snapshot.sql 的结构、快照写入与存储防误删保护。
-- 单事务执行，全部临时写入与余额改动在末尾 ROLLBACK，不污染业务数据。

BEGIN;

DO $$
DECLARE
    v_parent_uid uuid;
    v_child_uid uuid;
    v_family_id uuid;
    v_other_parent_uid uuid;
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
         WHERE table_schema = 'public' AND table_name = 'reward_redemptions' AND column_name = 'image_path_snapshot'
    ) THEN
        RAISE EXCEPTION 'reward_redemptions 缺少 image_path_snapshot 列';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conrelid = 'public.reward_redemptions'::regclass AND conname = 'reward_redemptions_image_path_family'
    ) THEN
        RAISE EXCEPTION 'reward_redemptions 缺少 reward_redemptions_image_path_family 约束';
    END IF;

    IF to_regprocedure('public.can_delete_reward_image(text)') IS NULL
       OR to_regprocedure('public.redeem_reward(uuid,uuid,uuid)') IS NULL
       OR to_regprocedure('public.delete_reward(uuid)') IS NULL THEN
        RAISE EXCEPTION '缺少目标 RPC 函数';
    END IF;

    SELECT p.uid, c.uid, p.family_id
      INTO v_parent_uid, v_child_uid, v_family_id
      FROM public.users p
      JOIN public.users c ON c.family_id = p.family_id
     WHERE p.role = 'parent' AND c.role = 'child'
     LIMIT 1;

    IF v_parent_uid IS NULL OR v_child_uid IS NULL OR v_family_id IS NULL THEN
        RAISE EXCEPTION '未找到同家庭家长与孩子账号，无法执行验证';
    END IF;

    SELECT u.uid INTO v_other_parent_uid
      FROM public.users u
     WHERE u.role = 'parent' AND u.family_id IS DISTINCT FROM v_family_id
     LIMIT 1;

    PERFORM set_config('verify.parent_uid', v_parent_uid::text, true);
    PERFORM set_config('verify.child_uid', v_child_uid::text, true);
    PERFORM set_config('verify.family_id', v_family_id::text, true);
    PERFORM set_config('verify.other_parent_uid', COALESCE(v_other_parent_uid::text, ''), true);
END $$;

UPDATE public.users
   SET total_points = 200
 WHERE uid = current_setting('verify.child_uid')::uuid;

DO $$
DECLARE
    v_family uuid := current_setting('verify.family_id')::uuid;
    v_redeemed_del_id uuid := gen_random_uuid();
    v_redeemed_edit_id uuid := gen_random_uuid();
    v_unredeemed_del_id uuid := gen_random_uuid();
    v_img_del text := v_family::text || '/' || gen_random_uuid()::text || '.jpg';
    v_img_edit_old text := v_family::text || '/' || gen_random_uuid()::text || '.jpg';
    v_img_edit_new text := v_family::text || '/' || gen_random_uuid()::text || '.jpg';
    v_img_unredeemed text := v_family::text || '/' || gen_random_uuid()::text || '.jpg';
BEGIN
    INSERT INTO public.rewards (id, family_id, title, cost, repeatable, is_active, cover_key, is_featured, image_path)
    VALUES
        (v_redeemed_del_id, v_family, '已兑换后删除', 10, true, true, 'gift', false, v_img_del),
        (v_redeemed_edit_id, v_family, '已兑换后换图', 15, true, true, 'gift', false, v_img_edit_old),
        (v_unredeemed_del_id, v_family, '未兑换直接删除', 20, true, true, 'gift', false, v_img_unredeemed);

    PERFORM set_config('verify.r_del', v_redeemed_del_id::text, true);
    PERFORM set_config('verify.r_edit', v_redeemed_edit_id::text, true);
    PERFORM set_config('verify.r_unredeemed', v_unredeemed_del_id::text, true);
    PERFORM set_config('verify.img_del', v_img_del, true);
    PERFORM set_config('verify.img_edit_old', v_img_edit_old, true);
    PERFORM set_config('verify.img_edit_new', v_img_edit_new, true);
    PERFORM set_config('verify.img_unredeemed', v_img_unredeemed, true);
END $$;

-- 1. 孩子兑换两个带图奖励，验证写入 image_path_snapshot 及读取权限
SELECT set_config('request.jwt.claim.sub', current_setting('verify.child_uid'), true);
SELECT set_config('request.jwt.claim.role', 'authenticated', true);
SET LOCAL ROLE authenticated;

DO $$
DECLARE
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_r_del uuid := current_setting('verify.r_del')::uuid;
    v_r_edit uuid := current_setting('verify.r_edit')::uuid;
    v_req_del uuid := gen_random_uuid();
    v_req_edit uuid := gen_random_uuid();
    v_snap text;
BEGIN
    PERFORM public.redeem_reward(v_r_del, v_child, v_req_del);
    PERFORM public.redeem_reward(v_r_edit, v_child, v_req_edit);

    SELECT image_path_snapshot INTO v_snap FROM public.reward_redemptions WHERE id = v_req_del;
    IF v_snap IS DISTINCT FROM current_setting('verify.img_del') THEN
        RAISE EXCEPTION 'redeem_reward 未写入 image_path_snapshot: %', v_snap;
    END IF;

    -- 孩子不能调用删图守卫通过
    IF public.can_delete_reward_image(current_setting('verify.img_unredeemed')) THEN
        RAISE EXCEPTION '孩子角色 can_delete_reward_image 应返回 false';
    END IF;

    PERFORM set_config('verify.req_del', v_req_del::text, true);
    PERFORM set_config('verify.req_edit', v_req_edit::text, true);
END $$;

RESET ROLE;

-- 2. 家长删除已兑换奖励、更换已兑换奖励图片、删除未兑换奖励
SELECT set_config('request.jwt.claim.sub', current_setting('verify.parent_uid'), true);
SET LOCAL ROLE authenticated;

DO $$
DECLARE
    v_r_del uuid := current_setting('verify.r_del')::uuid;
    v_r_edit uuid := current_setting('verify.r_edit')::uuid;
    v_r_unredeemed uuid := current_setting('verify.r_unredeemed')::uuid;
    v_img_del text := current_setting('verify.img_del');
    v_img_edit_old text := current_setting('verify.img_edit_old');
    v_img_edit_new text := current_setting('verify.img_edit_new');
    v_img_unredeemed text := current_setting('verify.img_unredeemed');
    v_ret text;
BEGIN
    -- 已兑换奖励删除：delete_reward 返回 NULL，且 can_delete_reward_image 为 false
    SELECT deleted_image_path INTO v_ret FROM public.delete_reward(v_r_del);
    IF v_ret IS NOT NULL THEN
        RAISE EXCEPTION '已兑换奖励删除不应返回待清理图片路径: %', v_ret;
    END IF;
    IF public.can_delete_reward_image(v_img_del) THEN
        RAISE EXCEPTION '被兑换记录引用的图片应禁止删除';
    END IF;

    -- 已兑换奖励换图：旧图仍被兑换快照引用，can_delete_reward_image 必须为 false
    UPDATE public.rewards SET image_path = v_img_edit_new WHERE id = v_r_edit;
    IF public.can_delete_reward_image(v_img_edit_old) THEN
        RAISE EXCEPTION '换图后的旧图片仍被兑换快照引用，应禁止删除';
    END IF;
    IF public.can_delete_reward_image(v_img_edit_new) THEN
        RAISE EXCEPTION '当前正被奖励引用的新图片应禁止删除';
    END IF;

    -- 未兑换奖励删除：delete_reward 返回原图路径，且 can_delete_reward_image 为 true
    SELECT deleted_image_path INTO v_ret FROM public.delete_reward(v_r_unredeemed);
    IF v_ret IS DISTINCT FROM v_img_unredeemed THEN
        RAISE EXCEPTION '未兑换奖励删除未返回原图路径: %', v_ret;
    END IF;
    IF NOT public.can_delete_reward_image(v_img_unredeemed) THEN
        RAISE EXCEPTION '无任何引用的已删除奖励图片应允许清理';
    END IF;
END $$;

RESET ROLE;

-- 3. 切回孩子：验证已删奖励的快照图仍可读，且取消退星后快照仍在历史记录中
SELECT set_config('request.jwt.claim.sub', current_setting('verify.child_uid'), true);
SET LOCAL ROLE authenticated;

DO $$
DECLARE
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_req_del uuid := current_setting('verify.req_del')::uuid;
    v_img_del text := current_setting('verify.img_del');
    v_snap text;
BEGIN
    IF NOT public.can_access_reward_image(v_img_del, false) THEN
        RAISE EXCEPTION '奖励删除后同家庭孩子应仍可读取快照图片';
    END IF;

    PERFORM public.cancel_reward_redemption(v_req_del, v_child);
    SELECT image_path_snapshot INTO v_snap FROM public.reward_redemptions WHERE id = v_req_del;
    IF v_snap IS DISTINCT FROM v_img_del THEN
        RAISE EXCEPTION '取消兑换后 image_path_snapshot 不应丢失';
    END IF;
END $$;

RESET ROLE;

-- 4. 跨家庭路径约束校验（违规路径必须被拒绝）
DO $$
DECLARE
    v_family uuid := current_setting('verify.family_id')::uuid;
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_r_edit uuid := current_setting('verify.r_edit')::uuid;
    v_blocked boolean := false;
BEGIN
    BEGIN
        INSERT INTO public.reward_redemptions (
            id, family_id, child_id, reward_id,
            title_snapshot, cost_snapshot, repeatable_snapshot, image_path_snapshot
        )
        VALUES (
            gen_random_uuid(), v_family, v_child, v_r_edit,
            '非法图片路径', 10, true, gen_random_uuid()::text || '/' || gen_random_uuid()::text || '.jpg'
        );
    EXCEPTION WHEN check_violation THEN
        v_blocked := true;
    END;
    IF NOT v_blocked THEN
        RAISE EXCEPTION 'reward_redemptions 跨家庭 image_path_snapshot 未被拦截';
    END IF;
END $$;

DO $$
BEGIN
    RAISE NOTICE '20261218_redemption_image_snapshot 验证全部通过';
END $$;

ROLLBACK;
