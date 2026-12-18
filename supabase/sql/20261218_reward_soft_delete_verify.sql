-- 验证 20261218_reward_soft_delete.sql 的结构、权限与星星银行端全链路兼容性。
-- 单事务执行，全部临时写入与余额改动在末尾 ROLLBACK，不污染业务数据。

BEGIN;

DO $$
DECLARE
    v_parent_uid uuid;
    v_child_uid uuid;
    v_family_id uuid;
    v_other_parent_uid uuid;
BEGIN
    -- 1. 检查列、约束与函数签名
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
         WHERE table_schema = 'public' AND table_name = 'rewards' AND column_name = 'deleted_at'
    ) THEN
        RAISE EXCEPTION 'rewards 缺少 deleted_at 列';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conrelid = 'public.rewards'::regclass AND conname = 'rewards_deleted_state_valid'
    ) THEN
        RAISE EXCEPTION 'rewards 缺少 rewards_deleted_state_valid 约束';
    END IF;

    IF (SELECT count(*) FROM pg_proc WHERE pronamespace = 'public'::regnamespace AND proname = 'delete_reward') <> 1
       OR to_regprocedure('public.delete_reward(uuid)') IS NULL THEN
        RAISE EXCEPTION 'delete_reward 签名数量或参数类型不符合预期';
    END IF;

    -- 2. 查找测试家庭与账号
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

-- 3. 准备测试奖励（含普通奖励、待撤销大心愿、待使用奖励）与孩子起始星星（事务末尾全部 ROLLBACK）
UPDATE public.users
   SET total_points = 100
 WHERE uid = current_setting('verify.child_uid')::uuid;

UPDATE public.rewards
   SET is_featured = false
 WHERE family_id = current_setting('verify.family_id')::uuid
   AND is_active
   AND is_featured;

DO $$
DECLARE
    v_family uuid := current_setting('verify.family_id')::uuid;
    v_featured_id uuid := gen_random_uuid();
    v_used_id uuid := gen_random_uuid();
    v_unclaimed_id uuid := gen_random_uuid();
    v_dummy_img text := v_family::text || '/' || gen_random_uuid()::text || '.jpg';
BEGIN
    INSERT INTO public.rewards (id, family_id, title, cost, repeatable, is_active, cover_key, is_featured, image_path)
    VALUES
        (v_featured_id, v_family, '待删除大心愿', 20, false, true, 'gift', true, v_dummy_img),
        (v_used_id, v_family, '待删除已兑使用', 15, true, true, 'gift', false, NULL),
        (v_unclaimed_id, v_family, '待删除未兑换', 10, true, true, 'gift', false, NULL);

    PERFORM set_config('verify.featured_id', v_featured_id::text, true);
    PERFORM set_config('verify.used_id', v_used_id::text, true);
    PERFORM set_config('verify.unclaimed_id', v_unclaimed_id::text, true);
    PERFORM set_config('verify.dummy_img', v_dummy_img, true);
END $$;

-- 4. 孩子端先兑换两个奖励（模拟已进入兑换袋的 HELD 记录）
SELECT set_config('request.jwt.claim.sub', current_setting('verify.child_uid'), true);
SELECT set_config('request.jwt.claim.role', 'authenticated', true);
SET LOCAL ROLE authenticated;

DO $$
DECLARE
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_featured uuid := current_setting('verify.featured_id')::uuid;
    v_used uuid := current_setting('verify.used_id')::uuid;
    v_req_cancel uuid := gen_random_uuid();
    v_req_use uuid := gen_random_uuid();
BEGIN
    PERFORM public.redeem_reward(v_featured, v_child, v_req_cancel);
    PERFORM public.redeem_reward(v_used, v_child, v_req_use);

    PERFORM set_config('verify.req_cancel', v_req_cancel::text, true);
    PERFORM set_config('verify.req_use', v_req_use::text, true);
END $$;

RESET ROLE;

-- 5. 孩子/匿名调用 delete_reward 均应被拒绝；若存在跨家庭家长也应被拒绝
SELECT set_config('request.jwt.claim.sub', current_setting('verify.child_uid'), true);
SET LOCAL ROLE authenticated;
DO $$
DECLARE v_blocked boolean := false;
BEGIN
    BEGIN
        PERFORM * FROM public.delete_reward(current_setting('verify.unclaimed_id')::uuid);
    EXCEPTION WHEN insufficient_privilege THEN
        v_blocked := true;
    END;
    IF NOT v_blocked THEN
        RAISE EXCEPTION '孩子角色调用 delete_reward 未被拦截';
    END IF;
END $$;
RESET ROLE;

SET LOCAL ROLE anon;
DO $$
DECLARE v_blocked boolean := false;
BEGIN
    BEGIN
        PERFORM * FROM public.delete_reward(current_setting('verify.unclaimed_id')::uuid);
    EXCEPTION WHEN insufficient_privilege THEN
        v_blocked := true;
    END;
    IF NOT v_blocked THEN
        RAISE EXCEPTION '匿名角色调用 delete_reward 未被拦截';
    END IF;
END $$;
RESET ROLE;

DO $$
DECLARE
    v_other text := current_setting('verify.other_parent_uid', true);
    v_blocked boolean := false;
BEGIN
    IF v_other IS NOT NULL AND v_other <> '' THEN
        PERFORM set_config('request.jwt.claim.sub', v_other, true);
        EXECUTE 'SET LOCAL ROLE authenticated';
        BEGIN
            PERFORM * FROM public.delete_reward(current_setting('verify.unclaimed_id')::uuid);
        EXCEPTION WHEN no_data_found THEN
            v_blocked := true;
        END;
        EXECUTE 'RESET ROLE';
        IF NOT v_blocked THEN
            RAISE EXCEPTION '跨家庭家长调用 delete_reward 未被拦截';
        END IF;
    END IF;
END $$;

-- 6. 本家庭家长删除三个奖励（含大心愿与带图奖励），验证幂等、隐藏、图片路径返回与大心愿名额释放
SELECT set_config('request.jwt.claim.sub', current_setting('verify.parent_uid'), true);
SET LOCAL ROLE authenticated;

DO $$
DECLARE
    v_family uuid := current_setting('verify.family_id')::uuid;
    v_featured uuid := current_setting('verify.featured_id')::uuid;
    v_used uuid := current_setting('verify.used_id')::uuid;
    v_unclaimed uuid := current_setting('verify.unclaimed_id')::uuid;
    v_img text;
    v_img_2 text;
    v_new_featured uuid := gen_random_uuid();
    v_blocked boolean := false;
BEGIN
    SELECT deleted_image_path INTO v_img FROM public.delete_reward(v_featured);
    IF v_img IS DISTINCT FROM current_setting('verify.dummy_img') THEN
        RAISE EXCEPTION 'delete_reward 未返回被清理的原图片路径: %', v_img;
    END IF;

    -- 重复删除幂等，第二次应返回 NULL
    SELECT deleted_image_path INTO v_img_2 FROM public.delete_reward(v_featured);
    IF v_img_2 IS NOT NULL THEN
        RAISE EXCEPTION '重复调用 delete_reward 未幂等返回 NULL';
    END IF;

    PERFORM * FROM public.delete_reward(v_used);
    PERFORM * FROM public.delete_reward(v_unclaimed);

    -- 家长端不可再查到已删除奖励
    IF EXISTS (SELECT 1 FROM public.rewards WHERE id IN (v_featured, v_used, v_unclaimed)) THEN
        RAISE EXCEPTION '已删除奖励仍对家长 SELECT 可见';
    END IF;

    -- 物理 DELETE 必须被禁止
    BEGIN
        DELETE FROM public.rewards WHERE id = v_unclaimed;
    EXCEPTION WHEN insufficient_privilege THEN
        v_blocked := true;
    END;
    IF NOT v_blocked THEN
        RAISE EXCEPTION '客户端物理 DELETE rewards 未被禁止';
    END IF;

    -- 释放后的大心愿名额允许新建大心愿
    INSERT INTO public.rewards (id, family_id, title, cost, repeatable, is_active, cover_key, is_featured)
    VALUES (v_new_featured, v_family, '新大心愿', 50, false, true, 'gift', true);
END $$;

RESET ROLE;

-- 7. 切回孩子端：验证橱窗隐藏、待使用使用/取消退星、幂等重放、并发新兑换拦截
SELECT set_config('request.jwt.claim.sub', current_setting('verify.child_uid'), true);
SET LOCAL ROLE authenticated;

DO $$
DECLARE
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_featured uuid := current_setting('verify.featured_id')::uuid;
    v_used uuid := current_setting('verify.used_id')::uuid;
    v_unclaimed uuid := current_setting('verify.unclaimed_id')::uuid;
    v_req_cancel uuid := current_setting('verify.req_cancel')::uuid;
    v_req_use uuid := current_setting('verify.req_use')::uuid;
    v_balance integer;
    v_status text;
    v_blocked boolean := false;
BEGIN
    -- 心愿橱窗不可再见已删除奖励
    IF EXISTS (SELECT 1 FROM public.rewards WHERE id IN (v_featured, v_used, v_unclaimed)) THEN
        RAISE EXCEPTION '已删除奖励仍对孩子 SELECT 可见';
    END IF;

    -- 我的兑换袋中两条已兑换记录仍可查询
    IF (SELECT count(*) FROM public.reward_redemptions WHERE id IN (v_req_cancel, v_req_use)) <> 2 THEN
        RAISE EXCEPTION '家长删除奖励后，孩子兑换记录丢失';
    END IF;

    -- 幂等重放：已落库的 p_request_id 在奖励删除后重试仍应成功不二次扣星
    IF public.redeem_reward(v_used, v_child, v_req_use) <> v_req_use THEN
        RAISE EXCEPTION '已删除奖励的幂等兑换重放失败';
    END IF;

    -- 并发新兑换必须被拦截，且不扣星
    BEGIN
        PERFORM public.redeem_reward(v_unclaimed, v_child, gen_random_uuid());
    EXCEPTION WHEN OTHERS THEN
        v_blocked := true;
    END;
    IF NOT v_blocked THEN
        RAISE EXCEPTION '已删除奖励仍允许孩子发起新兑换';
    END IF;

    -- 标记已使用成功
    PERFORM public.use_reward_redemption(v_req_use, v_child);
    SELECT status INTO v_status FROM public.reward_redemptions WHERE id = v_req_use;
    IF v_status <> 'used' THEN
        RAISE EXCEPTION '已删除奖励的待使用记录未能标记为 used';
    END IF;

    -- 取消兑换并退星成功（初始 100 - 20 - 15 = 65，退回 20 后应为 85）
    PERFORM public.cancel_reward_redemption(v_req_cancel, v_child);
    SELECT status INTO v_status FROM public.reward_redemptions WHERE id = v_req_cancel;
    SELECT total_points INTO v_balance FROM public.users WHERE uid = v_child;
    IF v_status <> 'cancelled' OR v_balance <> 85 THEN
        RAISE EXCEPTION '取消兑换退星异常: status=%, balance=%', v_status, v_balance;
    END IF;
END $$;

RESET ROLE;

DO $$
BEGIN
    RAISE NOTICE '20261218_reward_soft_delete 验证全部通过';
END $$;

ROLLBACK;
