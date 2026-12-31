-- 前置 20261206 认字日期、20261218 存库及其依赖。停写并排空两个旧音素消费者后执行。
begin;
alter table public.child_literacy_daily_task_snapshots
    add column if not exists prior_groups jsonb not null default '[]',
    add column if not exists group_count integer,
    add column if not exists outside_help_ids uuid[] not null default '{}';
alter table public.literacy_phonetic_assets add column if not exists claim_token uuid;
create index if not exists literacy_pending_queue_order
    on public.child_literacy_characters(child_id,sort_order,character,id) where learned_at is null;

-- 所有写入口统一当日锁 -> 跨日队列锁 -> 行锁，等待跨零点须重新加载。
create or replace function public.lock_literacy_day(p_child_id uuid)
returns void language plpgsql set search_path = pg_catalog, pg_temp as $$
declare d date := timezone('Asia/Shanghai',now())::date;
begin
    if p_child_id is null then raise exception 'INVALID_CHILD'; end if;
    perform pg_advisory_xact_lock(hashtext('literacy-daily-snapshot:' || p_child_id::text || ':' || d::text));
    perform pg_advisory_xact_lock(hashtextextended('literacy-pending-queue:' || p_child_id::text,0));
    if d <> timezone('Asia/Shanghai',clock_timestamp())::date then raise exception 'DAILY_GROUP_CHANGED'; end if;
end;
$$;

create or replace function public.move_recognized_character_to_pending_with_phonetic_assets(
    p_child_id uuid,
    p_family_id uuid,
    p_recognized_character_id uuid,
    p_words jsonb,
    p_sentences jsonb
)
returns table (
    id uuid,
    "character" text,
    sort_order integer,
    deleted_recognized_id uuid
)
language plpgsql
security definer
set search_path = pg_catalog, pg_temp
as $$
declare
    v_recognized public.recognized_characters%rowtype;
    v_created public.child_literacy_characters%rowtype;
    v_min_sort_order integer;
    v_next_sort_order integer;
    v_item jsonb;
    v_item_index integer;
    v_item_text text;
begin
    -- 1. 基础结构防御（与 SCF 层校验形成双重防线）
    if p_child_id is null or p_family_id is null or p_recognized_character_id is null then
        raise exception 'INVALID_ARGUMENTS' using errcode = '22023', detail = '缺少必要参数';
    end if;
    if jsonb_typeof(p_words) is distinct from 'array'
       or jsonb_typeof(p_sentences) is distinct from 'array' then
        raise exception 'INVALID_ARRAYS' using errcode = '22023';
    end if;
    if jsonb_array_length(p_words) not between 1 and 2
       or jsonb_array_length(p_sentences) <> 1 then
        raise exception 'INVALID_ITEM_COUNT' using errcode = '22023';
    end if;

    -- 2. 先取当日锁，再取队列锁
    perform public.lock_literacy_day(p_child_id);

    -- 3. 按 id + child_id 精确锁行，校验归属与存在性
    select r.* into v_recognized
      from public.recognized_characters r
     where r.id = p_recognized_character_id
       and r.child_id = p_child_id
     for update;

    if not found then
        raise exception 'RECOGNIZED_CHARACTER_NOT_FOUND'
            using errcode = 'P0002', detail = '该字已不在已认识列表中';
    end if;

    if v_recognized.family_id is distinct from p_family_id
       or v_recognized.character is null
       or v_recognized.character !~ '^[一-鿿]$' then
        raise exception 'INVALID_TARGET' using errcode = '22023';
    end if;

    -- 4. 删旧前显式校验是否存在同字未完成待认识任务，冲突直接回滚不删原已认识卡
    if exists (
        select 1
          from public.child_literacy_characters t
         where t.child_id = p_child_id
           and t.character = v_recognized.character
           and t.learned_at is null
    ) then
        raise exception 'PENDING_CHARACTER_ALREADY_EXISTS'
            using errcode = '23505', detail = '该字已存在于待认识列表中';
    end if;

    -- 5. 计算队首 sort_order（严格小于当前所有未完成任务；队列为空时取 0）
    select min(t.sort_order) into v_min_sort_order
      from public.child_literacy_characters t
     where t.child_id = p_child_id
       and t.learned_at is null;
    if v_min_sort_order = -2147483648 then
        raise exception 'SORT_ORDER_EXHAUSTED' using errcode = '22003';
    end if;
    v_next_sort_order := coalesce(v_min_sort_order - 1, 0);

    -- 6. 删除原已认识记录的音素资产与主记录（触发 child_literacy_character_help_requests 级联删除）
    delete from public.literacy_phonetic_assets
     where content_source = 'recognized'
       and literacy_character_id = v_recognized.id;

    delete from public.recognized_characters as r
     where r.id = v_recognized.id and r.child_id = p_child_id;

    -- 7. 插入新待认识任务（若极端并发撞上部分唯一索引 child_literacy_characters_child_unlearned_character_key，
    --    PostgreSQL 自动抛 23505 并完整回滚上述删除）
    insert into public.child_literacy_characters (
        family_id, child_id, character, words, sentences, sort_order
    ) values (
        v_recognized.family_id, p_child_id, v_recognized.character, p_words, p_sentences, v_next_sort_order
    )
    returning * into v_created;

    -- 8. 同事务创建与 words/sentences 数组下标严格对应的 pending 音素资产
    for v_item, v_item_index in
        select value, ordinality - 1
          from jsonb_array_elements(coalesce(v_created.words, '[]'::jsonb)) with ordinality
    loop
        v_item_text := btrim(coalesce(v_item->>'text', ''));
        if jsonb_typeof(v_item->'text') is distinct from 'string'
           or v_item_text !~ '^[一-鿿，。！？、]+$'
           or strpos(v_item_text, v_recognized.character) = 0 then
            raise exception 'INVALID_WORD_TEXT' using errcode = '22023', detail = '词语不能为空';
        end if;
        insert into public.literacy_phonetic_assets (
            content_source, literacy_character_id, item_type, item_index, item_text
        ) values ('pending', v_created.id, 'word', v_item_index, v_item_text);
    end loop;

    for v_item, v_item_index in
        select value, ordinality - 1
          from jsonb_array_elements(coalesce(v_created.sentences, '[]'::jsonb)) with ordinality
    loop
        v_item_text := btrim(coalesce(v_item->>'text', ''));
        if jsonb_typeof(v_item->'text') is distinct from 'string'
           or v_item_text !~ '^[一-鿿，。！？、]+$'
           or strpos(v_item_text, v_recognized.character) = 0 then
            raise exception 'INVALID_SENTENCE_TEXT' using errcode = '22023', detail = '句子不能为空';
        end if;
        insert into public.literacy_phonetic_assets (
            content_source, literacy_character_id, item_type, item_index, item_text
        ) values ('pending', v_created.id, 'sentence', v_item_index, v_item_text);
    end loop;

    id := v_created.id;
    "character" := v_created.character;
    sort_order := v_created.sort_order;
    deleted_recognized_id := v_recognized.id;
    return next;
end;
$$;

revoke all on function public.move_recognized_character_to_pending_with_phonetic_assets(uuid, uuid, uuid, jsonb, jsonb)
    from public, anon, authenticated;
grant execute on function public.move_recognized_character_to_pending_with_phonetic_assets(uuid, uuid, uuid, jsonb, jsonb)
    to service_role;
create or replace function public.finish_literacy_task_internal(
    p_child_id uuid,
    p_literacy_character_id uuid,
    p_has_character_audio_point_read boolean,
    p_recognized_at timestamptz,
    p_origin text
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, pg_temp
as $$
declare
    task public.child_literacy_characters%rowtype;
    recognized_id uuid;
    should_recognize boolean := coalesce(p_has_character_audio_point_read, true);
    v_recognized_at timestamptz := coalesce(p_recognized_at, now());
begin
    perform public.lock_literacy_day(p_child_id);
    if p_origin = 'practice' and p_literacy_character_id is null then raise exception 'INVALID_TARGET'; end if;
    if p_origin = 'practice' then
        perform public.reconcile_literacy_group(p_child_id, '{}', false, p_literacy_character_id);
    end if;
    select * into task
      from public.child_literacy_characters
     where id = p_literacy_character_id
       and child_id = p_child_id
     for update;
    if not found then raise exception '未找到该识字任务'; end if;

    -- 迟到的重复完成不得复活已转走的卡。
    if task.learned_at is not null then
        return jsonb_build_object('character', task.character, 'recognized', should_recognize);
    end if;
    -- 已换出的旧成员经求助收录时，不能仅凭 prior_groups 与 learned_at 将其恢复为组内完成。
    if p_origin = 'help' then
        update public.child_literacy_daily_task_snapshots h
           set outside_help_ids = array_append(h.outside_help_ids,task.id)
         where h.child_id=p_child_id and h.snapshot_date=timezone('Asia/Shanghai',now())::date
           and not exists (select 1 from public.child_literacy_daily_task_snapshot_items i
                           where i.snapshot_id=h.id and i.literacy_character_id=task.id);
    end if;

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

drop function if exists public.complete_literacy_character_with_phonetic_assets(uuid,uuid,boolean,timestamptz);
create or replace function public.complete_literacy_character_with_phonetic_assets(
    p_child_id uuid,
    p_literacy_character_id uuid,
    p_has_character_audio_point_read boolean default true,
    p_recognized_at timestamptz default null,
    p_progress_date date default null
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, pg_temp
as $$
begin
    if p_progress_date is not null and p_progress_date<>timezone('Asia/Shanghai',now())::date then
        raise exception 'DAILY_GROUP_CHANGED';
    end if;
    return public.finish_literacy_task_internal(p_child_id,p_literacy_character_id,
        p_has_character_audio_point_read,p_recognized_at,'practice');
end;
$$;

create or replace function public.create_recognized_literacy_tasks_with_phonetic_assets(
    p_child_id uuid,
    p_family_id uuid,
    p_rows jsonb,
    p_recognized_at timestamptz default null
)
returns table (id uuid, recognized_character_id uuid, "character" text)
language plpgsql
security definer
set search_path = pg_catalog, pg_temp
as $$
declare
    row_value jsonb;
    created public.child_literacy_characters%rowtype;
    recognized_id uuid;
    item jsonb;
    item_index integer;
begin
    perform public.lock_literacy_day(p_child_id);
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
        perform public.finish_literacy_task_internal(
            p_child_id, created.id, true, p_recognized_at, 'direct'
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
set search_path = pg_catalog, pg_temp
as $$
declare
    task_id uuid;
    item jsonb;
    item_index integer;
begin
    perform public.lock_literacy_day(p_child_id);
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
    perform public.finish_literacy_task_internal(
        p_child_id, task_id, true, p_recognized_at, 'help'
    );
    return task_id;
end;
$$;

create or replace function public.update_recognized_literacy_content_from_help(
    p_child_id uuid, p_character text, p_words jsonb, p_sentences jsonb
)
returns uuid
language plpgsql
security definer
set search_path = pg_catalog, pg_temp
as $$
declare
    target_id uuid;
    old_words jsonb;
    old_sentences jsonb;
    item jsonb;
    item_index integer;
begin
    perform public.lock_literacy_day(p_child_id);
    select id, words, sentences into target_id, old_words, old_sentences
      from public.recognized_characters
     where child_id = p_child_id and character = p_character
     for update;
    if target_id is null then raise exception '未找到该已认识汉字'; end if;
    if jsonb_typeof(p_words) <> 'array' or jsonb_typeof(p_sentences) <> 'array'
       or jsonb_array_length(p_words) < 1 or jsonb_array_length(p_sentences) <> 1 then
        raise exception '词句内容不完整';
    end if;

    if (select jsonb_agg(value->>'text' order by ordinality)
          from jsonb_array_elements(coalesce(old_words, '[]'::jsonb)) with ordinality)
       is not distinct from
       (select jsonb_agg(value->>'text' order by ordinality)
          from jsonb_array_elements(p_words) with ordinality)
       and
       (select jsonb_agg(value->>'text' order by ordinality)
          from jsonb_array_elements(coalesce(old_sentences, '[]'::jsonb)) with ordinality)
       is not distinct from
       (select jsonb_agg(value->>'text' order by ordinality)
          from jsonb_array_elements(p_sentences) with ordinality) then
        update public.recognized_characters set recognized_at = now() where id = target_id;
    else
        update public.recognized_characters
           set words = p_words, sentences = p_sentences, recognized_at = now()
         where id = target_id;
        delete from public.literacy_phonetic_assets
         where content_source = 'recognized' and literacy_character_id = target_id;
        for item, item_index in
            select value, ordinality - 1 from jsonb_array_elements(p_words) with ordinality
        loop
            insert into public.literacy_phonetic_assets (
                content_source, literacy_character_id, item_type, item_index, item_text
            ) values ('recognized', target_id, 'word', item_index, btrim(item->>'text'));
        end loop;
        for item, item_index in
            select value, ordinality - 1 from jsonb_array_elements(p_sentences) with ordinality
        loop
            insert into public.literacy_phonetic_assets (
                content_source, literacy_character_id, item_type, item_index, item_text
            ) values ('recognized', target_id, 'sentence', item_index, btrim(item->>'text'));
        end loop;
    end if;
    return target_id;
end;
$$;

create or replace function public.archive_recognized_character(
    p_child_id uuid,
    p_recognized_character_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, pg_temp
as $$
declare
    recognized public.recognized_characters%rowtype;
begin
    perform public.lock_literacy_day(p_child_id);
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

    delete from public.literacy_phonetic_assets
     where content_source = 'recognized' and literacy_character_id = recognized.id;
    delete from public.recognized_characters
     where id = recognized.id;

    return jsonb_build_object(
        'archived', true,
        'character', recognized.character,
        'already_archived', false
    );
end;
$$;

create or replace function public.archive_recognized_character_with_phonetic_assets(
    p_child_id uuid,
    p_recognized_character_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = pg_catalog, pg_temp
as $$
begin
    return public.archive_recognized_character(p_child_id,p_recognized_character_id);
end;
$$;

create or replace function public.create_literacy_tasks_replacing_recognized_with_phonetic_assets(
    p_child_id uuid,
    p_family_id uuid,
    p_rows jsonb
)
returns table (id uuid, "character" text)
language plpgsql
security definer
set search_path = pg_catalog, pg_temp
as $$
declare
    row_value jsonb;
    created public.child_literacy_characters%rowtype;
    replaced_recognized_id uuid;
    v_tail integer;
    item jsonb;
    item_index integer;
begin
    perform public.lock_literacy_day(p_child_id);
    if jsonb_typeof(p_rows) <> 'array' then raise exception 'p_rows 必须为数组'; end if;
    select coalesce(max(t.sort_order),0) into v_tail
      from public.child_literacy_characters t where t.child_id = p_child_id;
    for row_value in select value from jsonb_array_elements(p_rows)
    loop
        -- 锁定后再删除，防止与其他“置顶”或存库操作并发时留下孤立音素资产。
        select r.id into replaced_recognized_id
          from public.recognized_characters r
         where r.child_id = p_child_id
           and r.character = row_value->>'character'
         for update;

        if replaced_recognized_id is not null then
            delete from public.literacy_phonetic_assets
             where content_source = 'recognized'
               and literacy_character_id = replaced_recognized_id;

            delete from public.recognized_characters
             where recognized_characters.id = replaced_recognized_id;
        end if;

        insert into public.child_literacy_characters (
            family_id, child_id, character, words, sentences, sort_order
        ) values (
            p_family_id, p_child_id, row_value->>'character',
            coalesce(row_value->'words', '[]'::jsonb),
            coalesce(row_value->'sentences', '[]'::jsonb),
            v_tail + 1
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

        v_tail := created.sort_order;
        id := created.id;
        "character" := created.character;
        return next;
    end loop;
end;
$$;

create or replace function public.create_literacy_tasks_with_phonetic_assets(
    p_child_id uuid,
    p_family_id uuid,
    p_rows jsonb
)
returns table (id uuid, "character" text)
language plpgsql
security definer
set search_path = pg_catalog, pg_temp
as $$
declare
    row_value jsonb;
    created public.child_literacy_characters%rowtype;
    item jsonb;
    item_index integer;
begin
    perform public.lock_literacy_day(p_child_id);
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
        id := created.id;
        "character" := created.character;
        return next;
    end loop;
end;
$$;


-- p_write 仅由普通学习写入口提供。既有短组也可能完整，group_count 区分短组与级联删除。
create or replace function public.reconcile_literacy_group(
    p_child_id uuid, p_preferred uuid[], p_force boolean, p_write uuid
) returns uuid[] language plpgsql set search_path = pg_catalog, pg_temp as $$
declare
    d date := timezone('Asia/Shanghai',now())::date;
    cap integer;
    h public.child_literacy_daily_task_snapshots%rowtype;
    original uuid[];
    preferred uuid[];
    protected_ids uuid[];
    chosen uuid[];
    history jsonb;
begin
    perform public.lock_literacy_day(p_child_id);
    select case when pending_effective_date <= d then pending_group_size else effective_group_size end
      into cap from public.child_literacy_settings where child_id=p_child_id;
    cap := greatest(1,least(99,coalesce(cap,6)));
    select * into h from public.child_literacy_daily_task_snapshots
     where child_id=p_child_id and snapshot_date=d for update;
    history := coalesce(h.prior_groups,'[]');
    original := array(select literacy_character_id from public.child_literacy_daily_task_snapshot_items
                       where snapshot_id=h.id order by position);
    if exists(select 1 from public.child_literacy_characters t
              where t.id=any(original) and t.child_id<>p_child_id) then
        raise exception 'DAILY_GROUP_CHANGED';
    end if;
    -- 当日普通进度或快照成员才是完成证据。直接收录的历史根任务没有这些证据。
    protected_ids := array(
        select t.id from public.child_literacy_characters t
        left join (
            select p.literacy_character_id,max(p.correct_readings) as stars
              from public.child_literacy_practice_progress p
             where p.child_id=p_child_id and p.progress_date=d and p.content_source='task'
             group by p.literacy_character_id
        ) progress on progress.literacy_character_id=t.id
        where t.child_id=p_child_id and (progress.stars>0 or
            (timezone('Asia/Shanghai',t.learned_at)::date=d and not t.id=any(coalesce(h.outside_help_ids,'{}')) and
              (t.id=any(original) or progress.stars is not null or history @> jsonb_build_array(jsonb_build_array(t.id)))))
        order by t.sort_order,t.character,t.id);
    preferred := original;
    if p_write is not null and not (p_write=any(original)) then
        if not exists(select 1 from public.child_literacy_characters t where t.id=p_write
                      and t.child_id=p_child_id and t.learned_at is null) then
            raise exception 'DAILY_GROUP_CHANGED';
        end if;
        if cardinality(original)>0 then
            select array(select jsonb_array_elements_text(g.ids)::uuid) into preferred
              from jsonb_array_elements(history) with ordinality g(ids,n)
             where g.ids ? p_write::text order by g.n desc limit 1;
            if preferred is null or protected_ids && original then raise exception 'DAILY_GROUP_CHANGED'; end if;
        else
            preferred := array[p_write];
        end if;
        if not p_write=any(protected_ids) then protected_ids := protected_ids || p_write; end if;
    elsif cardinality(original)>0 and cardinality(original)=coalesce(h.group_count,cardinality(original))
       and protected_ids <@ original and (p_force is not true or cardinality(protected_ids)>0) then
        return original;
    elsif p_force is true and cardinality(protected_ids)=0 then
        preferred := '{}';
    elsif cardinality(original)=0 then
        preferred := coalesce(p_preferred,'{}');
    end if;
    if cardinality(protected_ids)>cap then raise exception 'DAILY_GROUP_CHANGED'; end if;

    -- 先预留全部受保护席位，再按原组次序呈现，余位才按队列排序。
    chosen := array(
        select q.id from (
            select t.id, array_position(preferred,t.id) pos,t.sort_order,t.character
              from public.child_literacy_characters t
             where t.child_id=p_child_id and (t.learned_at is null or t.id=any(protected_ids))
             order by (t.id=any(protected_ids)) desc,pos,t.sort_order,t.character,t.id limit cap
        ) q order by q.pos,q.sort_order,q.character,q.id);
    if cardinality(chosen)=0 then
        delete from public.child_literacy_daily_task_snapshots where id=h.id;
        return chosen;
    end if;
    if chosen<>original and cardinality(original)>0 and history->-1 is distinct from to_jsonb(original) then
        history := history || jsonb_build_array(original);
    end if;
    insert into public.child_literacy_daily_task_snapshots(child_id,snapshot_date,prior_groups,group_count)
    values(p_child_id,d,history,cardinality(chosen))
    on conflict(child_id,snapshot_date) do update set prior_groups=excluded.prior_groups,group_count=excluded.group_count
    returning id into h.id;
    delete from public.child_literacy_daily_task_snapshot_items where snapshot_id=h.id;
    insert into public.child_literacy_daily_task_snapshot_items(snapshot_id,literacy_character_id,position)
    select h.id,x.id,x.n-1 from unnest(chosen) with ordinality x(id,n);
    return chosen;
end;
$$;

drop function if exists public.get_or_create_today_literacy_tasks(uuid,uuid[]);
create or replace function public.get_or_create_today_literacy_tasks(
    p_child_id uuid, p_preferred_literacy_character_ids uuid[] default '{}',
    p_force_rebuild_if_unstarted boolean default false
) returns setof public.child_literacy_characters language plpgsql security definer
set search_path = pg_catalog, pg_temp as $$
declare ids uuid[];
begin
    if auth.uid() is null or auth.uid() is distinct from p_child_id then raise exception '只能读取自己的当天认字任务'; end if;
    ids := public.reconcile_literacy_group(p_child_id,p_preferred_literacy_character_ids,p_force_rebuild_if_unstarted,null);
    return query select t.* from public.child_literacy_characters t
                  where t.child_id=p_child_id and t.id=any(ids) order by array_position(ids,t.id);
end;
$$;

create or replace function public.lock_literacy_target(p_child_id uuid,p_source text,p_id uuid)
returns jsonb language plpgsql set search_path = pg_catalog, pg_temp as $$
declare target jsonb;
begin
    perform public.lock_literacy_day(p_child_id);
    if p_source='task' then
        perform public.reconcile_literacy_group(p_child_id,'{}',false,p_id);
        select to_jsonb(t) into target from public.child_literacy_characters t
         where t.child_id=p_child_id and t.id=p_id for update;
    elsif p_source='recognized' then
        select to_jsonb(t) into target from public.recognized_characters t
         where t.child_id=p_child_id and t.id=p_id for update;
    end if;
    if target is null then raise exception 'DAILY_GROUP_CHANGED'; end if;
    return target;
end;
$$;

drop function if exists public.record_literacy_practice_progress(uuid,text,uuid,text,integer,smallint);
create or replace function public.record_literacy_practice_progress(
    p_child_id uuid,
    p_content_source text,
    p_literacy_character_id uuid,
    p_target_type text,
    p_item_order integer,
    p_correct_readings smallint,
    p_progress_date date default null
)
returns smallint
language plpgsql
security definer
set search_path = pg_catalog, pg_temp
as $$
declare
    stored_count smallint;
begin
    if p_progress_date is not null and p_progress_date<>timezone('Asia/Shanghai',now())::date then
        raise exception 'DAILY_GROUP_CHANGED';
    end if;
    perform public.lock_literacy_target(p_child_id,p_content_source,p_literacy_character_id);
    if p_content_source not in ('task', 'recognized') then
        raise exception '无效的认字内容来源';
    end if;
    if p_target_type not in ('character', 'word', 'sentence') then
        raise exception '无效的认字内容类型';
    end if;
    if p_item_order < 0 or p_correct_readings not between 0 and 3 then
        raise exception '无效的认字朗读进度';
    end if;

    insert into public.child_literacy_practice_progress (
        child_id, progress_date, content_source, literacy_character_id,
        target_type, item_order, correct_readings
    ) values (
        p_child_id,
        (timezone('Asia/Shanghai', now()))::date,
        p_content_source,
        p_literacy_character_id,
        p_target_type,
        p_item_order,
        p_correct_readings
    )
    on conflict (child_id, progress_date, content_source, literacy_character_id, target_type, item_order)
    do update set
        correct_readings = greatest(
            public.child_literacy_practice_progress.correct_readings,
            excluded.correct_readings
        ),
        updated_at = now()
    returning correct_readings into stored_count;

    return stored_count;
end;
$$;

-- 审计和精确星数共用事务，锁后从当前教学内容推导真实下标。
create or replace function public.apply_literacy_parent_pass(
    p_child_id uuid,p_content_source text,p_literacy_character_id uuid,
    p_progress_date date,p_snapshot jsonb,p_undo_id uuid default null
) returns jsonb language plpgsql security definer set search_path = pg_catalog, pg_temp as $$
declare
    target jsonb;
    latest public.literacy_parent_pass_records%rowtype;
    kind text;
    states jsonb;
    examples jsonb;
    entry record;
    star jsonb;
    changed timestamptz := clock_timestamp();
begin
    target := public.lock_literacy_target(p_child_id,p_content_source,p_literacy_character_id);
    changed := clock_timestamp();
    if p_progress_date is distinct from timezone('Asia/Shanghai',changed)::date then raise exception 'DAILY_GROUP_CHANGED'; end if;
    if jsonb_typeof(p_snapshot->'character') is distinct from 'object' then raise exception 'INVALID_SNAPSHOT'; end if;
    if p_undo_id is not null then
        select * into latest from public.literacy_parent_pass_records
         where child_id=p_child_id and content_source=p_content_source and literacy_character_id=p_literacy_character_id
           and undone_at is null order by passed_at desc,id desc limit 1 for update;
        if latest.id is distinct from p_undo_id or timezone('Asia/Shanghai',latest.passed_at)::date<>p_progress_date
           or latest.star_snapshot is distinct from p_snapshot then raise exception 'DAILY_GROUP_CHANGED'; end if;
        update public.literacy_parent_pass_records set undone_at=changed where id=p_undo_id;
    else
        insert into public.literacy_parent_pass_records(family_id,child_id,content_source,literacy_character_id,character,star_snapshot,passed_at)
        values((target->>'family_id')::uuid,p_child_id,p_content_source,p_literacy_character_id,target->>'character',p_snapshot,changed);
    end if;
    foreach kind in array array['character','word','sentence'] loop
        if kind='character' then
            states := jsonb_build_array(p_snapshot->kind);
            examples := jsonb_build_array(target->kind);
        else
            states := coalesce(p_snapshot->(kind||'s'),'[]');
            examples := coalesce(target->(kind||'s'),'[]');
        end if;
        if jsonb_typeof(states) is distinct from 'array' then raise exception 'INVALID_SNAPSHOT'; end if;
        if kind='sentence' and states='[]' then continue; end if;
        if kind='sentence' and p_content_source='recognized' then raise exception 'INVALID_SNAPSHOT'; end if;
        for entry in
            select item.*,row_number() over(order by idx)-1 as n,count(*) over() as total from (
                select btrim(coalesce(v->>'text',v#>>'{}')) txt,ord-1 idx
                  from jsonb_array_elements(examples) with ordinality e(v,ord)
            ) item where txt<>''
        loop
            if kind='word' and entry.n>=2 and jsonb_array_length(states)=2 then continue; end if;
            star := states->(entry.n::int);
            if jsonb_typeof(star->'earned') is distinct from 'number'
               or jsonb_typeof(star->'required') is distinct from 'number'
               or star->>'text' is distinct from entry.txt or jsonb_array_length(states)>entry.total
               or coalesce(star->>'earned','') !~ '^[0-3]$' or coalesce(star->>'required','') !~ '^[1-3]$'
               or (star->>'earned')::int>(star->>'required')::int then raise exception 'INVALID_SNAPSHOT'; end if;
            insert into public.child_literacy_practice_progress(child_id,progress_date,content_source,literacy_character_id,
                target_type,item_order,correct_readings)
            values(p_child_id,p_progress_date,p_content_source,p_literacy_character_id,kind,entry.idx,
                (star->>(case when p_undo_id is null then 'required' else 'earned' end))::smallint)
            on conflict(child_id,progress_date,content_source,literacy_character_id,target_type,item_order)
            do update set correct_readings=excluded.correct_readings,updated_at=changed;
        end loop;
        if not found and states<>'[]' then raise exception 'INVALID_SNAPSHOT'; end if;
    end loop;
    return jsonb_build_object('recordId',p_undo_id,'undoneAt',changed);
end;
$$;

-- 人工修正、重置和迁移均使旧领取失效。
create or replace function public.invalidate_phonetic_claim() returns trigger
language plpgsql set search_path = pg_catalog, pg_temp as $$
begin
    if new.status<>'processing' then new.claim_token:=null;
    elsif (new.content_source,new.literacy_character_id,new.item_text) is distinct from
          (old.content_source,old.literacy_character_id,old.item_text) then
        new.status:='pending'; new.claim_token:=null; new.attempt_count:=0;
    end if;
    return new;
end;
$$;
drop trigger if exists invalidate_phonetic_claim on public.literacy_phonetic_assets;
create trigger invalidate_phonetic_claim before update on public.literacy_phonetic_assets
for each row execute function public.invalidate_phonetic_claim();

create or replace function public.claim_literacy_phonetic_assets_for_character(
    p_content_source text,p_literacy_character_id uuid
) returns setof public.literacy_phonetic_assets language plpgsql security definer
set search_path = pg_catalog, pg_temp as $$
begin
    if p_content_source is distinct from 'pending' or p_literacy_character_id is null then raise exception 'INVALID_TARGET'; end if;
    return query with candidates as (
        select id from public.literacy_phonetic_assets
         where content_source='pending' and literacy_character_id=p_literacy_character_id
           and status='pending' and attempt_count<3 order by item_type,item_index,id for update skip locked
    ) update public.literacy_phonetic_assets a set status='processing',claim_token=gen_random_uuid(),
             attempt_count=a.attempt_count+1,updated_at=clock_timestamp()
      from candidates c where a.id=c.id returning a.*;
end;
$$;

create or replace function public.claim_literacy_phonetic_assets(p_limit integer default 50)
returns setof public.literacy_phonetic_assets language plpgsql security definer
set search_path = pg_catalog, pg_temp as $$
declare exhausted uuid;
begin
    for exhausted in
        with expired as (
            select id from public.literacy_phonetic_assets where status='processing'
             and attempt_count>=3 and updated_at<=now()-interval '10 minutes' for update skip locked
        ) update public.literacy_phonetic_assets a set status='failed',last_error='processing timeout',updated_at=clock_timestamp()
          from expired e where a.id=e.id returning a.id
    loop
        raise warning 'phonetic attempts exhausted: %',exhausted;
    end loop;
    return query with candidates as (
        select id from public.literacy_phonetic_assets where attempt_count<3 and
            (status='pending' or (status='failed' and updated_at<=now()-interval '5 minutes')
             or (status='processing' and updated_at<=now()-interval '10 minutes'))
         order by created_at,id limit greatest(1,least(p_limit,50)) for update skip locked
    ) update public.literacy_phonetic_assets a set status='processing',claim_token=gen_random_uuid(),
             attempt_count=a.attempt_count+1,updated_at=clock_timestamp()
      from candidates c where a.id=c.id returning a.*;
end;
$$;

drop function if exists public.complete_literacy_phonetic_asset(uuid,jsonb,text);
drop function if exists public.fail_literacy_phonetic_asset(uuid,text);
create or replace function public.complete_literacy_phonetic_asset(
    p_asset_id uuid,p_phoneme_tokens jsonb,p_generator_version text,p_claim_token uuid
) returns boolean language plpgsql security definer set search_path = pg_catalog, pg_temp as $$
begin
    if jsonb_typeof(p_phoneme_tokens) is distinct from 'array' or p_phoneme_tokens='[]' then raise exception 'INVALID_TOKENS'; end if;
    update public.literacy_phonetic_assets set status='ready',phoneme_tokens=p_phoneme_tokens,
           generator_version=p_generator_version,last_error=null,updated_at=clock_timestamp()
     where id=p_asset_id and status='processing' and claim_token=p_claim_token
       and updated_at>clock_timestamp()-interval '10 minutes';
    return found;
end;
$$;
create or replace function public.fail_literacy_phonetic_asset(p_asset_id uuid,p_reason text,p_claim_token uuid)
returns boolean language plpgsql security definer set search_path = pg_catalog, pg_temp as $$
declare attempts int;
begin
    update public.literacy_phonetic_assets set status='failed',phoneme_tokens=null,last_error=left(p_reason,1000),
           updated_at=clock_timestamp()
     where id=p_asset_id and status='processing' and claim_token=p_claim_token
       and updated_at>clock_timestamp()-interval '10 minutes' returning attempt_count into attempts;
    if attempts>=3 then raise warning 'phonetic attempts exhausted: %',p_asset_id; end if;
    return attempts is not null;
end;
$$;
revoke all on function public.lock_literacy_day(uuid) from public,anon,authenticated,service_role;
revoke all on function public.finish_literacy_task_internal(uuid,uuid,boolean,timestamptz,text) from public,anon,authenticated,service_role;
revoke all on function public.complete_literacy_character_with_phonetic_assets(uuid,uuid,boolean,timestamptz,date) from public,anon,authenticated,service_role;
grant execute on function public.complete_literacy_character_with_phonetic_assets(uuid,uuid,boolean,timestamptz,date) to service_role;
revoke all on function public.create_recognized_literacy_tasks_with_phonetic_assets(uuid,uuid,jsonb,timestamptz) from public,anon,authenticated,service_role;
grant execute on function public.create_recognized_literacy_tasks_with_phonetic_assets(uuid,uuid,jsonb,timestamptz) to service_role;
revoke all on function public.complete_pending_literacy_content_from_help(uuid,text,jsonb,jsonb,timestamptz) from public,anon,authenticated,service_role;
grant execute on function public.complete_pending_literacy_content_from_help(uuid,text,jsonb,jsonb,timestamptz) to service_role;
revoke all on function public.update_recognized_literacy_content_from_help(uuid,text,jsonb,jsonb) from public,anon,authenticated,service_role;
grant execute on function public.update_recognized_literacy_content_from_help(uuid,text,jsonb,jsonb) to service_role;
revoke all on function public.archive_recognized_character(uuid,uuid) from public,anon,authenticated,service_role;
grant execute on function public.archive_recognized_character(uuid,uuid) to service_role;
revoke all on function public.archive_recognized_character_with_phonetic_assets(uuid,uuid) from public,anon,authenticated,service_role;
grant execute on function public.archive_recognized_character_with_phonetic_assets(uuid,uuid) to service_role;
revoke all on function public.create_literacy_tasks_replacing_recognized_with_phonetic_assets(uuid,uuid,jsonb) from public,anon,authenticated,service_role;
grant execute on function public.create_literacy_tasks_replacing_recognized_with_phonetic_assets(uuid,uuid,jsonb) to service_role;
revoke all on function public.create_literacy_tasks_with_phonetic_assets(uuid,uuid,jsonb) from public,anon,authenticated,service_role;
grant execute on function public.create_literacy_tasks_with_phonetic_assets(uuid,uuid,jsonb) to service_role;
revoke all on function public.reconcile_literacy_group(uuid,uuid[],boolean,uuid) from public,anon,authenticated,service_role;
revoke all on function public.get_or_create_today_literacy_tasks(uuid,uuid[],boolean) from public,anon,authenticated,service_role;
grant execute on function public.get_or_create_today_literacy_tasks(uuid,uuid[],boolean) to authenticated;
revoke all on function public.lock_literacy_target(uuid,text,uuid) from public,anon,authenticated,service_role;
revoke all on function public.record_literacy_practice_progress(uuid,text,uuid,text,integer,smallint,date) from public,anon,authenticated,service_role;
grant execute on function public.record_literacy_practice_progress(uuid,text,uuid,text,integer,smallint,date) to service_role;
revoke all on function public.apply_literacy_parent_pass(uuid,text,uuid,date,jsonb,uuid) from public,anon,authenticated,service_role;
grant execute on function public.apply_literacy_parent_pass(uuid,text,uuid,date,jsonb,uuid) to service_role;
revoke all on function public.invalidate_phonetic_claim() from public,anon,authenticated,service_role;
revoke all on function public.claim_literacy_phonetic_assets_for_character(text,uuid) from public,anon,authenticated,service_role;
grant execute on function public.claim_literacy_phonetic_assets_for_character(text,uuid) to service_role;
revoke all on function public.claim_literacy_phonetic_assets(integer) from public,anon,authenticated,service_role;
grant execute on function public.claim_literacy_phonetic_assets(integer) to service_role;
revoke all on function public.complete_literacy_phonetic_asset(uuid,jsonb,text,uuid) from public,anon,authenticated,service_role;
grant execute on function public.complete_literacy_phonetic_asset(uuid,jsonb,text,uuid) to service_role;
revoke all on function public.fail_literacy_phonetic_asset(uuid,text,uuid) from public,anon,authenticated,service_role;
grant execute on function public.fail_literacy_phonetic_asset(uuid,text,uuid) to service_role;
notify pgrst, 'reload schema';
commit;
