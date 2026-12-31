-- 双连接 psql，限独占的一次性测试库。先在 A、B 分别执行本段，结果必须相同。
-- 使用全新空白孩子，测试结束销毁测试库或还原测试前备份；每组交换 A/B 并从同一备份开始。
select uid as c,family_id as f from public.users where role='child' order by uid limit 1 \gset
select set_config('request.jwt.claim.sub',:'c',false);
set lock_timeout='30s';
-- 下列分段请逐条复制执行。A 执行准备并提交，B 不重复准备。
-- begin;
-- insert into child_literacy_settings(child_id,family_id,effective_group_size) values(:'c',:'f',1);
-- insert into child_literacy_characters(child_id,family_id,character,sort_order,words,sentences) values(:'c',:'f','夏',0,'[]','[]');
-- select * from get_or_create_today_literacy_tasks(:'c');
-- insert into recognized_characters(child_id,family_id,character) values(:'c',:'f','春');
-- commit;
-- 两边都取 ID
-- select id as r from recognized_characters where child_id=:'c' and character='春' \gset
-- select id as x from child_literacy_characters where child_id=:'c' and character='夏' \gset
-- A: begin;
-- select * from move_recognized_character_to_pending_with_phonetic_assets(:'c',:'f',:'r','[{"text":"春天"}]','[{"text":"春天。"}]');
-- B: begin; 执行下列任一条，应等待 A commit 或 rollback，交换先后再验证。失败事务 rollback。
-- select archive_recognized_character_with_phonetic_assets(:'c',:'r');
-- select * from create_recognized_literacy_tasks_with_phonetic_assets(:'c',:'f','[{"character":"春"}]');
-- select complete_pending_literacy_content_from_help(:'c','春','[{"text":"春风"}]','[{"text":"春风。"}]');
-- select * from create_literacy_tasks_replacing_recognized_with_phonetic_assets(:'c',:'f','[{"character":"春"}]');
-- select * from move_recognized_character_to_pending_with_phonetic_assets(:'c',:'f',:'r','[{"text":"春天"}]','[{"text":"春天。"}]');
-- A 成功则重复转入找不到旧卡，存库幂等，直接/批量建同字冲突，求助可完成新任务。A 回滚则旧卡仍可操作。
-- 仅提交 A 转入后，两边取新任务 ID：
-- select id as y from child_literacy_characters where child_id=:'c' and character='春' and learned_at is null \gset
-- A: begin; select * from get_or_create_today_literacy_tasks(:'c','{}',true);
-- B: begin; 分别验证下列写入阻塞，A 提交后 B 应恢复夏；B 先提交则 A 保留夏。
-- select record_literacy_practice_progress(:'c','task',:'x','character',0,1::smallint);
-- select complete_literacy_character_with_phonetic_assets(:'c',:'x');
-- 若 A 在提交前先给春写星，B 应报 DAILY_GROUP_CHANGED。
-- 通过/撤销：先提交以下通过，再令 A 强刷与 B 撤销交错，只有撤销先提交才可换组。
-- select apply_literacy_parent_pass(:'c','task',:'x',timezone('Asia/Shanghai',now())::date,'{"character":{"text":"夏","earned":0,"required":2},"words":[],"sentences":[]}');
-- select apply_literacy_parent_pass(:'c','task',:'x',timezone('Asia/Shanghai',now())::date,star_snapshot,id) from literacy_parent_pass_records where literacy_character_id=:'x' and undone_at is null;
-- 音素：A begin; select * from claim_literacy_phonetic_assets(1);
-- B begin; select * from claim_literacy_phonetic_assets_for_character('pending',:'y');
-- B 立即仅领其余项，交换顺序全局空领。A rollback 后可重新领取，B rollback。
-- 每轮检查下列两项均为 0：
select count(*) from literacy_phonetic_assets a where
 (a.content_source='pending' and not exists(select from child_literacy_characters t where t.id=a.literacy_character_id))
 or (a.content_source='recognized' and not exists(select from recognized_characters r where r.id=a.literacy_character_id));
select count(*) from recognized_characters r join child_literacy_characters t using(child_id,character)
 where r.child_id=:'c' and t.learned_at is null;
