-- 验证 20261218_reward_product_links.sql 的结构、约束与权限。
-- 单事务执行，全部临时写入在末尾 ROLLBACK，不污染业务数据。

BEGIN;

DO $$
DECLARE
    v_parent_uid uuid;
    v_child_uid uuid;
    v_family_id uuid;
    v_manual_id uuid := gen_random_uuid();
    v_link_id uuid := gen_random_uuid();
    v_blocked boolean := false;
BEGIN
    -- 1. 核对列与约束存在
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
         WHERE table_schema = 'public' AND table_name = 'rewards' AND column_name = 'product_url'
    ) OR NOT EXISTS (
        SELECT 1 FROM information_schema.columns
         WHERE table_schema = 'public' AND table_name = 'rewards' AND column_name = 'source_platform'
    ) THEN
        RAISE EXCEPTION 'rewards 缺少 product_url 或 source_platform 列';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conrelid = 'public.rewards'::regclass AND conname = 'rewards_product_url_valid'
    ) OR NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conrelid = 'public.rewards'::regclass AND conname = 'rewards_source_platform_valid'
    ) THEN
        RAISE EXCEPTION 'rewards 缺少 product_url 或 source_platform 校验约束';
    END IF;

    -- 2. 查找测试家庭与家长/孩子
    SELECT p.uid, c.uid, p.family_id
      INTO v_parent_uid, v_child_uid, v_family_id
      FROM public.users p
      JOIN public.users c ON c.family_id = p.family_id
     WHERE p.role = 'parent' AND c.role = 'child'
     LIMIT 1;

    IF v_parent_uid IS NULL OR v_child_uid IS NULL OR v_family_id IS NULL THEN
        RAISE EXCEPTION '未找到同家庭家长与孩子账号，无法执行 RLS 与约束验证';
    END IF;

    -- 3. 模拟同家庭家长写入手动奖励与链接奖励
    PERFORM set_config('request.jwt.claim.sub', v_parent_uid::text, true);
    PERFORM set_config('request.jwt.claim.role', 'authenticated', true);
    SET LOCAL ROLE authenticated;

    INSERT INTO public.rewards (id, family_id, title, cost, repeatable, is_active, cover_key, is_featured)
    VALUES (v_manual_id, v_family_id, '手动验证奖励', 10, true, true, 'gift', false);

    INSERT INTO public.rewards (id, family_id, title, cost, repeatable, is_active, cover_key, is_featured, product_url, source_platform)
    VALUES (v_link_id, v_family_id, '链接验证商品', 50, false, true, 'gift', false, 'https://item.taobao.com/item.htm?id=123456', 'taobao');

    -- 4. 验证非法链接与非法平台均被拒绝
    v_blocked := false;
    BEGIN
        INSERT INTO public.rewards (id, family_id, title, cost, repeatable, is_active, cover_key, is_featured, product_url, source_platform)
        VALUES (gen_random_uuid(), v_family_id, '非法协议', 10, true, true, 'gift', false, 'taobao://item.taobao.com', 'taobao');
    EXCEPTION WHEN check_violation THEN
        v_blocked := true;
    END;
    IF NOT v_blocked THEN
        RAISE EXCEPTION '非 http(s) 商品链接未被拦截';
    END IF;

    v_blocked := false;
    BEGIN
        INSERT INTO public.rewards (id, family_id, title, cost, repeatable, is_active, cover_key, is_featured, product_url, source_platform)
        VALUES (gen_random_uuid(), v_family_id, '缺少链接的平台', 10, true, true, 'gift', false, NULL, 'pinduoduo');
    EXCEPTION WHEN check_violation THEN
        v_blocked := true;
    END;
    IF NOT v_blocked THEN
        RAISE EXCEPTION '无链接但填写 source_platform 未被拦截';
    END IF;

    v_blocked := false;
    BEGIN
        INSERT INTO public.rewards (id, family_id, title, cost, repeatable, is_active, cover_key, is_featured, product_url, source_platform)
        VALUES (gen_random_uuid(), v_family_id, '非法平台标识', 10, true, true, 'gift', false, 'https://v.douyin.com/abc/', 'jd');
    EXCEPTION WHEN check_violation THEN
        v_blocked := true;
    END;
    IF NOT v_blocked THEN
        RAISE EXCEPTION '非法 source_platform 未被拦截';
    END IF;

    -- 5. 验证清空链接与平台更新成功
    UPDATE public.rewards
       SET product_url = NULL,
           source_platform = NULL
     WHERE id = v_link_id;

    -- 6. 验证孩子端只读权限与禁止写权限
    RESET ROLE;
    PERFORM set_config('request.jwt.claim.sub', v_child_uid::text, true);
    PERFORM set_config('request.jwt.claim.role', 'authenticated', true);
    SET LOCAL ROLE authenticated;

    IF NOT EXISTS (SELECT 1 FROM public.rewards WHERE id = v_link_id) THEN
        RAISE EXCEPTION '同家庭孩子应可读取已启用奖励';
    END IF;

    v_blocked := false;
    BEGIN
        INSERT INTO public.rewards (id, family_id, title, cost, repeatable, is_active, cover_key, is_featured, product_url, source_platform)
        VALUES (gen_random_uuid(), v_family_id, '孩子越权写入', 10, true, true, 'gift', false, 'https://v.douyin.com/abc/', 'douyin');
    EXCEPTION WHEN insufficient_privilege THEN
        v_blocked := true;
    END;
    IF NOT v_blocked THEN
        RAISE EXCEPTION '孩子角色写入 rewards 未被 RLS 拦截';
    END IF;

    RESET ROLE;
    RAISE NOTICE '20261218_reward_product_links 验证全部通过';
END $$;

ROLLBACK;
