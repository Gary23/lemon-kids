-- 家长端商品链接奖励扩展：为 public.rewards 增加可选的商品原始链接与来源平台标识。
-- 纯加法可空字段迁移，兼容既有手动普通奖励与旧版客户端；可重复执行。

BEGIN;

ALTER TABLE public.rewards
    ADD COLUMN IF NOT EXISTS product_url TEXT,
    ADD COLUMN IF NOT EXISTS source_platform TEXT;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM public.rewards
         WHERE product_url IS NOT NULL
           AND (product_url !~ '^https?://[^[:space:]]+$' OR length(product_url) > 2048)
    ) THEN
        RAISE EXCEPTION 'rewards.product_url 存在非法格式或超长链接，请先核对旧数据';
    END IF;

    IF EXISTS (
        SELECT 1
          FROM public.rewards
         WHERE (product_url IS NULL AND source_platform IS NOT NULL)
            OR (product_url IS NOT NULL AND (source_platform IS NULL OR source_platform NOT IN ('taobao', 'pinduoduo', 'douyin', 'other')))
    ) THEN
        RAISE EXCEPTION 'rewards.source_platform 与 product_url 不匹配，请先核对旧数据';
    END IF;

    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint
         WHERE conrelid = 'public.rewards'::regclass
           AND conname = 'rewards_product_url_valid'
    ) THEN
        ALTER TABLE public.rewards
            ADD CONSTRAINT rewards_product_url_valid
            CHECK (
                product_url IS NULL
                OR (product_url ~ '^https?://[^[:space:]]+$' AND length(product_url) <= 2048)
            );
    END IF;

    IF NOT EXISTS (
        SELECT 1
          FROM pg_constraint
         WHERE conrelid = 'public.rewards'::regclass
           AND conname = 'rewards_source_platform_valid'
    ) THEN
        ALTER TABLE public.rewards
            ADD CONSTRAINT rewards_source_platform_valid
            CHECK (
                (product_url IS NULL AND source_platform IS NULL)
                OR (product_url IS NOT NULL AND source_platform IN ('taobao', 'pinduoduo', 'douyin', 'other'))
            );
    END IF;
END $$;

NOTIFY pgrst, 'reload schema';

COMMIT;
