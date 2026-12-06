-- 添加到已认识的字支持选择日期（今天及以前），同步写入 recognized_characters.recognized_at
-- 与历史根任务的 learned_at。
--
-- 前置：已执行 20260823_literacy_phonetic_asset_lifecycle_atomic.sql、
--       20260827_smart_add_recognized_literacy_tasks.sql、
--       20261009_helped_character_recognized_content.sql。
-- 注意：PostgREST 调用带默认参数的函数重载会报错，因此升级前先 drop 旧签名，
-- 再创建带可选 p_recognized_at timestamptz default null 的唯一签名。

begin;

drop function if exists public.complete_literacy_character_with_phonetic_assets(uuid, uuid, boolean);

create or replace function public.complete_literacy_character_with_phonetic_assets(
    p_child_id uuid,
    p_literacy_character_id uuid,
    p_has_character_audio_point_read boolean default true,
    p_recognized_at timestamptz default null
)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    task public.child_literacy_characters%rowtype;
    recognized_id uuid;
    should_recognize boolean := coalesce(p_has_character_audio_point_read, true);
    v_recognized_at timestamptz := coalesce(p_recognized_at, now());
begin
    select * into task
      from public.child_literacy_characters
     where id = p_literacy_character_id
       and child_id = p_child_id
     for update;
    if not found then raise exception '未找到该识字任务'; end if;

    if should_recognize then
        -- 不覆盖同字的手工/既有复习卡；冲突时读取它的 ID 后合并资产。
        insert into public.recognized_characters (
            family_id, child_id, character,
            character_audio_url, character_audio_version, character_audio_hash,
            words, sentences, recognized_at, source, source_literacy_character_id
        ) values (
            task.family_id, task.child_id, task.character,
            task.character_audio_url, task.character_audio_version, task.character_audio_hash,
            task.words, task.sentences, v_recognized_at, 'system', task.id
        )
        on conflict (child_id, character) do nothing
        returning id into recognized_id;

        if recognized_id is null then
            select id into recognized_id
              from public.recognized_characters
             where child_id = task.child_id and character = task.character
             for update;
        end if;

        -- 若同一复习卡已有资产，ready（包括人工维护）优先；否则以刚完成任务的
        -- ready 资产补齐。processing/failed 资产重置为 pending，避免工作者在转移
        -- 期间持有旧 ID 后把新资产永久卡在 processing。最后删除 pending 来源，确保
        -- 不会留下双份资产。
        insert into public.literacy_phonetic_assets (
            content_source, literacy_character_id, item_type, item_index, item_text,
            phoneme_tokens, status, attempt_count, last_error, generator_version
        )
        select 'recognized', recognized_id, item_type, item_index, item_text,
               case when status = 'ready' then phoneme_tokens else null end,
               case when status = 'ready' then 'ready' else 'pending' end,
               case when status = 'ready' then attempt_count else 0 end,
               case when status = 'ready' then last_error else null end,
               generator_version
          from public.literacy_phonetic_assets
         where content_source = 'pending'
           and literacy_character_id = task.id
        on conflict (content_source, literacy_character_id, item_type, item_index) do update
            set phoneme_tokens = excluded.phoneme_tokens,
                status = excluded.status,
                attempt_count = excluded.attempt_count,
                last_error = excluded.last_error,
                generator_version = excluded.generator_version,
                updated_at = now()
          where public.literacy_phonetic_assets.status <> 'ready'
            and excluded.status = 'ready';

        delete from public.literacy_phonetic_assets
         where content_source = 'pending' and literacy_character_id = task.id;
    else
        insert into public.known_characters (user_id, character, learned_at)
        values (task.child_id, task.character, now())
        on conflict (user_id, character) do nothing;

        delete from public.literacy_phonetic_assets
         where content_source = 'pending' and literacy_character_id = task.id;
    end if;

    -- 选择历史日期直接收录已认识时，根任务 learned_at 同步写入所选日期，
    -- 避免 get_or_create_today_literacy_tasks 将历史根任务误判为今天完成的任务。
    update public.child_literacy_characters
       set learned_at = coalesce(
           learned_at,
           case when should_recognize then v_recognized_at else now() end
       )
     where id = task.id;

    return jsonb_build_object('character', task.character, 'recognized', should_recognize);
end;
$$;

revoke all on function public.complete_literacy_character_with_phonetic_assets(uuid, uuid, boolean, timestamptz)
    from public, anon, authenticated;
grant execute on function public.complete_literacy_character_with_phonetic_assets(uuid, uuid, boolean, timestamptz)
    to service_role;

drop function if exists public.create_recognized_literacy_tasks_with_phonetic_assets(uuid, uuid, jsonb);

create or replace function public.create_recognized_literacy_tasks_with_phonetic_assets(
    p_child_id uuid,
    p_family_id uuid,
    p_rows jsonb,
    p_recognized_at timestamptz default null
)
returns table (id uuid, recognized_character_id uuid, "character" text)
language plpgsql
security definer
set search_path = public
as $$
declare
    row_value jsonb;
    created public.child_literacy_characters%rowtype;
    recognized_id uuid;
    item jsonb;
    item_index integer;
begin
    if jsonb_typeof(p_rows) <> 'array' then raise exception 'p_rows 必须为数组'; end if;
    for row_value in select value from jsonb_array_elements(p_rows)
    loop
        insert into public.child_literacy_characters (
            family_id, child_id, character, words, sentences, sort_order
        ) values (
            p_family_id, p_child_id, row_value->>'character',
            coalesce(row_value->'words', '[]'::jsonb),
            coalesce(row_value->'sentences', '[]'::jsonb),
            coalesce((row_value->>'sort_order')::integer, 0)
        ) returning * into created;

        for item, item_index in
            select value, ordinality - 1
              from jsonb_array_elements(coalesce(created.words, '[]'::jsonb)) with ordinality
        loop
            insert into public.literacy_phonetic_assets (
                content_source, literacy_character_id, item_type, item_index, item_text
            ) values ('pending', created.id, 'word', item_index, btrim(item->>'text'));
        end loop;
        for item, item_index in
            select value, ordinality - 1
              from jsonb_array_elements(coalesce(created.sentences, '[]'::jsonb)) with ordinality
        loop
            insert into public.literacy_phonetic_assets (
                content_source, literacy_character_id, item_type, item_index, item_text
            ) values ('pending', created.id, 'sentence', item_index, btrim(item->>'text'));
        end loop;

        -- 固定 true：智能添加到已认识不得因任何客户端点读状态写入 known_characters。
        perform public.complete_literacy_character_with_phonetic_assets(
            p_child_id, created.id, true, p_recognized_at
        );

        select r.id into recognized_id
          from public.recognized_characters r
         where r.child_id = p_child_id
           and r.character = created.character;
        if recognized_id is null then raise exception '已认识字迁移失败'; end if;

        id := created.id;
        recognized_character_id := recognized_id;
        "character" := created.character;
        return next;
    end loop;
end;
$$;

revoke all on function public.create_recognized_literacy_tasks_with_phonetic_assets(uuid, uuid, jsonb, timestamptz)
    from public, anon, authenticated;
grant execute on function public.create_recognized_literacy_tasks_with_phonetic_assets(uuid, uuid, jsonb, timestamptz)
    to service_role;

drop function if exists public.complete_pending_literacy_content_from_help(uuid, text, jsonb, jsonb);

create or replace function public.complete_pending_literacy_content_from_help(
    p_child_id uuid,
    p_character text,
    p_words jsonb,
    p_sentences jsonb,
    p_recognized_at timestamptz default null
)
returns uuid
language plpgsql
security definer
set search_path = public
as $$
declare
    task_id uuid;
    item jsonb;
    item_index integer;
begin
    select id into task_id from public.child_literacy_characters
     where child_id = p_child_id and character = p_character and learned_at is null
     for update;
    if task_id is null then raise exception '未找到该待认识任务'; end if;
    if jsonb_typeof(p_words) <> 'array' or jsonb_typeof(p_sentences) <> 'array'
       or jsonb_array_length(p_words) < 1 or jsonb_array_length(p_sentences) <> 1 then
        raise exception '词句内容不完整';
    end if;
    update public.child_literacy_characters
       set words = p_words, sentences = p_sentences where id = task_id;
    delete from public.literacy_phonetic_assets
     where content_source = 'pending' and literacy_character_id = task_id;
    for item, item_index in
        select value, ordinality - 1 from jsonb_array_elements(p_words) with ordinality
    loop
        insert into public.literacy_phonetic_assets (
            content_source, literacy_character_id, item_type, item_index, item_text
        ) values ('pending', task_id, 'word', item_index, btrim(item->>'text'));
    end loop;
    for item, item_index in
        select value, ordinality - 1 from jsonb_array_elements(p_sentences) with ordinality
    loop
        insert into public.literacy_phonetic_assets (
            content_source, literacy_character_id, item_type, item_index, item_text
        ) values ('pending', task_id, 'sentence', item_index, btrim(item->>'text'));
    end loop;
    perform public.complete_literacy_character_with_phonetic_assets(
        p_child_id, task_id, true, p_recognized_at
    );
    return task_id;
end;
$$;

revoke all on function public.complete_pending_literacy_content_from_help(uuid, text, jsonb, jsonb, timestamptz)
    from public, anon, authenticated;
grant execute on function public.complete_pending_literacy_content_from_help(uuid, text, jsonb, jsonb, timestamptz)
    to service_role;

commit;
