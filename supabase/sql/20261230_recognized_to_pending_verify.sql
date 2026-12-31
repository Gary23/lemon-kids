-- 仅用于隔离库，需一个无认字数据的测试孩子。以迁移所有者执行。
begin;
set local plpgsql.check_asserts=on;
select indexdef from pg_indexes where tablename='child_literacy_characters';
select conname,pg_get_constraintdef(oid) from pg_constraint where conrelid='public.child_literacy_characters'::regclass;
explain select id from public.child_literacy_characters where child_id='00000000-0000-0000-0000-000000000000'
 and learned_at is null order by sort_order,character,id limit 1;
do $$
declare
    initial_known bigint; c uuid; f uuid; r uuid; x uuid; y uuid; rec record; a record; bad jsonb; pass_id uuid;
    d date:=timezone('Asia/Shanghai',now())::date;
    w jsonb:='[{"text":"春天"},{"text":"春风"}]';
    s jsonb:='[{"text":"春天。"}]';
    snap jsonb:='{"character":{"text":"夏","earned":0,"required":2},"words":[],"sentences":[]}';
begin
    select u.uid,u.family_id into strict c,f from public.users u where u.role='child' and u.family_id is not null
     and not exists(select from public.child_literacy_characters where child_id=u.uid)
     and not exists(select from public.recognized_characters where child_id=u.uid) limit 1;
    select count(*) into initial_known from public.known_characters where user_id=c;
    assert (select count(*)=1 from pg_proc where pronamespace='public'::regnamespace and proname='get_or_create_today_literacy_tasks');
    assert not has_function_privilege('anon','public.get_or_create_today_literacy_tasks(uuid,uuid[],boolean)','execute');
    assert has_function_privilege('authenticated','public.get_or_create_today_literacy_tasks(uuid,uuid[],boolean)','execute');
    for rec in select oid from pg_proc where pronamespace='public'::regnamespace and proname in
        ('move_recognized_character_to_pending_with_phonetic_assets','apply_literacy_parent_pass',
         'claim_literacy_phonetic_assets_for_character','complete_literacy_phonetic_asset','fail_literacy_phonetic_asset') loop
        assert has_function_privilege('service_role',rec.oid,'execute') and not has_function_privilege('anon',rec.oid,'execute')
           and not has_function_privilege('authenticated',rec.oid,'execute');
    end loop;
    perform set_config('request.jwt.claim.sub',c::text,true);
    begin
        perform public.get_or_create_today_literacy_tasks(gen_random_uuid());
        raise exception '跨孩子读取未被拒绝';
    exception when others then if sqlerrm<>'只能读取自己的当天认字任务' then raise; end if; end;
    insert into public.child_literacy_settings(child_id,family_id,effective_group_size) values(c,f,1)
    on conflict(child_id) do update set effective_group_size=1,pending_effective_date=null,pending_group_size=null;
    insert into public.child_literacy_characters(child_id,family_id,character,sort_order,words,sentences)
    values(c,f,'夏',0,'[]','[]') returning id into x;
    assert (select id=x from public.get_or_create_today_literacy_tasks(c));
    select recognized_character_id into r from public.create_recognized_literacy_tasks_with_phonetic_assets(c,f,
        jsonb_build_array(jsonb_build_object('character','春','words',w,'sentences',s)));
    insert into public.child_literacy_character_help_requests(family_id,child_id,recognized_character_id,target_type,target_text)
        values(f,c,r,'character','春');
    insert into public.child_literacy_character_help_requests(family_id,child_id,literacy_character_id,target_type,target_text)
        select f,c,id,'character','春' from public.child_literacy_characters where child_id=c and character='春';
    insert into public.literacy_parent_pass_records(child_id,family_id,literacy_character_id,content_source,character,star_snapshot)
        values(c,f,r,'recognized','春','{}');
    foreach bad in array array[null::jsonb,'null','{}','[]','[null]','[{"text":4}]','[{"text":"秋"}]','[{"text":"春1"}]'] loop
        begin
            perform public.move_recognized_character_to_pending_with_phonetic_assets(c,f,r,bad,s);
            raise exception '非法词语被接受';
        exception when sqlstate '22023' then null; end;
    end loop;
    begin
        perform public.move_recognized_character_to_pending_with_phonetic_assets(c,gen_random_uuid(),r,w,s);
        raise exception '家庭未校验';
    exception when sqlstate '22023' then null; end;
    begin
        insert into public.child_literacy_characters(child_id,family_id,character,sort_order) values(c,f,'春',1);
        perform public.move_recognized_character_to_pending_with_phonetic_assets(c,f,r,w,s);
        raise exception '重复转入';
    exception when unique_violation then assert sqlerrm='PENDING_CHARACTER_ALREADY_EXISTS'; end;
    begin
        update public.child_literacy_characters set sort_order=-2147483648 where id=x;
        perform public.move_recognized_character_to_pending_with_phonetic_assets(c,f,r,w,s);
        raise exception '整数下溢未拒绝';
    exception when numeric_value_out_of_range then assert sqlerrm='SORT_ORDER_EXHAUSTED'; end;
    assert (select count(*)=3 from public.literacy_phonetic_assets where literacy_character_id=r);
    select * into strict rec from public.move_recognized_character_to_pending_with_phonetic_assets(c,f,r,w,s);
    y:=rec.id;
    assert (select count(*)=initial_known from public.known_characters where user_id=c);
    assert rec.deleted_recognized_id=r and rec.sort_order=-1 and rec.character='春';
    assert not exists(select from public.recognized_characters where id=r);
    assert not exists(select from public.literacy_phonetic_assets where literacy_character_id=r);
    assert not exists(select from public.child_literacy_character_help_requests where recognized_character_id=r);
    assert exists(select from public.child_literacy_character_help_requests where child_id=c and literacy_character_id is not null);
    assert exists(select from public.literacy_parent_pass_records where literacy_character_id=r);
    assert not exists(select from public.child_literacy_practice_progress where literacy_character_id=y);
    assert (select array_agg(item_text order by item_type,item_index)=array['春天。','春天','春风']
            from public.literacy_phonetic_assets where literacy_character_id=y and content_source='pending');
    begin
        perform public.record_literacy_practice_progress(c,'task',x,'character',0,1::smallint,d-1);
        raise exception '旧日期写星未拦截';
    exception when others then if sqlerrm<>'DAILY_GROUP_CHANGED' then raise; end if; end;
    assert (select id=x from public.get_or_create_today_literacy_tasks(c,array[y]));
    assert (select id=y from public.get_or_create_today_literacy_tasks(c,'{}',true));
    perform public.apply_literacy_parent_pass(c,'task',x,d,snap);
    assert (select id=x from public.get_or_create_today_literacy_tasks(c,'{}',true));
    select id into pass_id from public.literacy_parent_pass_records where literacy_character_id=x;
    perform public.apply_literacy_parent_pass(c,'task',x,d,snap,pass_id);
    assert (select id=y from public.get_or_create_today_literacy_tasks(c,'{}',true));
    perform public.record_literacy_practice_progress(c,'task',x,'character',0,1::smallint);
    assert (select id=x from public.get_or_create_today_literacy_tasks(c,'{}',true));
    begin
        perform public.record_literacy_practice_progress(c,'task',y,'character',0,1::smallint);
        raise exception '已开始组被换出';
    exception when others then if sqlerrm<>'DAILY_GROUP_CHANGED' then raise; end if; end;
    delete from public.child_literacy_daily_task_snapshots where child_id=c and snapshot_date=d;
    assert (select id=x from public.get_or_create_today_literacy_tasks(c,array[y],true));
    perform public.complete_literacy_character_with_phonetic_assets(c,x);
    assert (select id=x from public.get_or_create_today_literacy_tasks(c,'{}',true));
    select * into a from public.claim_literacy_phonetic_assets_for_character('pending',y) limit 1;
    assert a.claim_token is not null;
    assert not public.fail_literacy_phonetic_asset(a.id,'old',gen_random_uuid());
    update public.literacy_phonetic_assets set updated_at=now()-interval '11 minutes' where id=a.id;
    assert not public.complete_literacy_phonetic_asset(a.id,'["chun1"]','v',a.claim_token);
    perform public.claim_literacy_phonetic_assets();
    assert not public.fail_literacy_phonetic_asset(a.id,'late',a.claim_token);
    update public.literacy_phonetic_assets set attempt_count=3,updated_at=now()-interval '11 minutes' where id=a.id;
    perform public.claim_literacy_phonetic_assets();
    assert (select status='failed' and claim_token is null from public.literacy_phonetic_assets where id=a.id);
    -- 空队列取 0，并验证旧批量按队尾追加（含删除已有复习卡的分支）。
    perform public.complete_pending_literacy_content_from_help(c,'春',w,s);
    select id into r from public.recognized_characters where child_id=c and character='春';
    select * into strict rec from public.move_recognized_character_to_pending_with_phonetic_assets(c,f,r,w,s);
    assert rec.sort_order=0;
    perform public.create_literacy_tasks_replacing_recognized_with_phonetic_assets(c,f,'[{"character":"夏"}]');
    assert exists(select from public.child_literacy_characters where child_id=c and character='夏' and learned_at is null and sort_order>0);
end;
$$;
rollback;
-- 测试 PostgREST：使用该孩子 JWT 调 rpc/get_or_create_today_literacy_tasks，依次提交
-- {"p_child_id":"…"}，再加 p_preferred_literacy_character_ids: []，再加 p_force_rebuild_if_unstarted: false。
-- 三次均应 200，匿名/其他孩子拒绝；若 PGRST202/203，复查唯一签名并 reload schema。
