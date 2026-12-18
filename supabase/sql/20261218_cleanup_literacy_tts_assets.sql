-- 清理遗留的认字预生成 TTS 队列、函数及归档音频状态操作。
--
-- 背景：认字点读已切换为 evaluate-reading 按需调用百炼 qwen-audio-3.1-tts-flash
-- 合成 + 客户端本地文件缓存，不再依赖服务端预生成队列、Storage 持久化或存库清理。
-- 本脚本可重复执行；执行前请先在腾讯云控制台停用 generate-literacy-audio 及定时触发器。

create or replace function public.archive_recognized_character(
    p_child_id uuid,
    p_recognized_character_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    recognized public.recognized_characters%rowtype;
begin
    select * into recognized
      from public.recognized_characters
     where id = p_recognized_character_id
       and child_id = p_child_id
     for update;

    if not found then
        return jsonb_build_object('archived', true, 'already_archived', true);
    end if;

    insert into public.known_characters (user_id, character, learned_at)
    values (recognized.child_id, recognized.character, coalesce(recognized.recognized_at, now()))
    on conflict (user_id, character) do nothing;

    delete from public.recognized_characters
     where id = recognized.id;

    return jsonb_build_object(
        'archived', true,
        'character', recognized.character,
        'already_archived', false
    );
end;
$$;

revoke all on function public.archive_recognized_character(uuid, uuid) from public, anon, authenticated;
grant execute on function public.archive_recognized_character(uuid, uuid) to service_role;

drop trigger if exists attach_recognized_character_to_literacy_tts_asset on public.literacy_tts_assets;
drop function if exists public.attach_recognized_character_to_literacy_tts_asset();

drop function if exists public.enqueue_literacy_tts_assets(text, uuid, text, smallint);
drop function if exists public.claim_literacy_tts_assets(text, uuid, integer, boolean, integer);
drop function if exists public.reserve_literacy_tts_characters(integer, integer);
drop function if exists public.mark_literacy_tts_asset_ready(uuid, text, text, text);
drop function if exists public.defer_literacy_tts_asset(uuid, text);
drop function if exists public.claim_literacy_tts_assets_for_deletion(integer);
drop function if exists public.mark_literacy_tts_asset_deleted(uuid);
drop function if exists public.defer_literacy_tts_asset_deletion(uuid, text);

drop table if exists public.literacy_tts_assets;
drop table if exists public.literacy_tts_daily_usage;
