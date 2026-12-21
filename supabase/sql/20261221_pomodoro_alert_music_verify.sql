-- 验证 20261221_pomodoro_alert_music.sql 的部署结果与权限隔离。
-- 在已部署迁移的数据库执行；使用现有家长/孩子数据，所有写入在末尾回滚。

begin;

-- 固定测试账号（与现有 verify 脚本一致，可按实际环境替换）：
--   家长 uid：7b42e86a-7826-45e8-b6b7-34f39436e88c
--   孩子 uid：b6b1843a-be34-4570-9212-bbca21a1bb75
--   家庭 id ：88a063c5-f1dc-4c1e-b311-458f33eb1e4a
select set_config('verify.parent_uid', '7b42e86a-7826-45e8-b6b7-34f39436e88c', true);
select set_config('verify.child_uid', 'b6b1843a-be34-4570-9212-bbca21a1bb75', true);
select set_config('verify.family_id', '88a063c5-f1dc-4c1e-b311-458f33eb1e4a', true);

do $$
begin
    if not exists (
        select 1 from public.users p
         where p.uid = current_setting('verify.parent_uid')::uuid
           and p.role = 'parent'
           and p.family_id = current_setting('verify.family_id')::uuid
    ) then
        raise exception '家长账号不存在、不是家长或家庭不匹配';
    end if;
    if not exists (
        select 1 from public.users c
         where c.uid = current_setting('verify.child_uid')::uuid
           and c.role = 'child'
           and c.family_id = current_setting('verify.family_id')::uuid
    ) then
        raise exception '孩子账号不存在、不是孩子或家庭不匹配';
    end if;
end;
$$;

-- 准备一条测试用的运营曲目与家庭曲目（事务结束自动回滚）
insert into public.alarm_background_music (
    id, name, version, object_path, mime_type, size_bytes, sha256, duration_ms, status
) values (
    'verify_pomodoro_op_1', '验证运营曲目', '1',
    'published/verify_pomodoro_op_1/1/background.mp3',
    'audio/mpeg', 102400, repeat('a', 64), 45000, 'published'
)
on conflict (id) do nothing;

insert into public.alarm_family_background_music (
    id, family_id, name, version, object_path, mime_type, size_bytes, sha256, duration_ms, status
) values (
    'family_00000000000000000000000000000001',
    current_setting('verify.family_id')::uuid,
    '验证家庭曲目', '1',
    'custom/' || current_setting('verify.family_id') || '/family_00000000000000000000000000000001/v1/background.ogg',
    'audio/ogg', 204800, repeat('b', 64), 60000, 'published'
)
on conflict (id) do nothing;

-- 确保存在一条已绑定的 task 设备绑定码，以验证 task 设备读权限
insert into public.binding_codes (
    code, family_id, child_uid, type, status, device_id, expires_at
) values (
    'VRFTSK01',
    current_setting('verify.family_id')::uuid,
    current_setting('verify.child_uid')::uuid,
    'task', 'used', 'verify-task-device-01', now() + interval '1 day'
)
on conflict (code) do nothing;

delete from public.child_pomodoro_settings
 where child_id = current_setting('verify.child_uid')::uuid;

-- ============ 1. 家长读写与回退默认 ============
select set_config('request.jwt.claim.sub', current_setting('verify.parent_uid'), true);
set local role authenticated;

do $$
declare
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_row record;
    v_denied boolean;
begin
    -- 无记录时返回默认（alert_music_id 为 NULL）
    select * into v_row from public.get_child_pomodoro_settings(v_child);
    if v_row.alert_music_id is not null or v_row.storage_bucket is not null then
        raise exception '默认配置应为空: %', row_to_json(v_row);
    end if;

    -- 选择运营曲目
    select * into v_row from public.set_child_pomodoro_alert_music(v_child, 'verify_pomodoro_op_1');
    if v_row.alert_music_id <> 'verify_pomodoro_op_1'
       or v_row.storage_bucket <> 'alarm-background-music'
       or v_row.music_name <> '验证运营曲目' then
        raise exception '设置运营曲目返回不符合预期: %', row_to_json(v_row);
    end if;

    -- 选择本家庭曲目
    select * into v_row from public.set_child_pomodoro_alert_music(v_child, 'family_00000000000000000000000000000001');
    if v_row.alert_music_id <> 'family_00000000000000000000000000000001'
       or v_row.storage_bucket <> 'alarm-family-background-music'
       or v_row.music_name <> '验证家庭曲目' then
        raise exception '设置家庭曲目返回不符合预期: %', row_to_json(v_row);
    end if;

    -- 不存在的曲目应报错
    v_denied := false;
    begin
        perform public.set_child_pomodoro_alert_music(v_child, 'non_existent_music_id');
    exception when others then v_denied := true;
    end;
    if not v_denied then raise exception '无效曲目 ID 未被拦截'; end if;

    -- 切回系统默认
    select * into v_row from public.set_child_pomodoro_alert_music(v_child, null);
    if v_row.alert_music_id is not null or v_row.music_name is not null then
        raise exception '切回默认未清空配置: %', row_to_json(v_row);
    end if;

    -- 恢复一条配置供孩子端读取验证
    perform public.set_child_pomodoro_alert_music(v_child, 'family_00000000000000000000000000000001');
end;
$$;

-- ============ 2. 孩子（task 设备）可读但不可写 ============
select set_config('request.jwt.claim.sub', current_setting('verify.child_uid'), true);
set local role authenticated;

do $$
declare
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_family uuid := current_setting('verify.family_id')::uuid;
    v_row record;
    v_denied boolean;
begin
    if not public.can_read_alarm_background_music() then
        raise exception '已绑定 task 设备的孩子应可读运营曲库';
    end if;
    if not public.can_read_family_alarm_background_music(v_family) then
        raise exception '已绑定 task 设备的孩子应可读本家庭曲库';
    end if;

    select * into v_row from public.get_child_pomodoro_settings(v_child);
    if v_row.alert_music_id <> 'family_00000000000000000000000000000001' then
        raise exception '孩子读取番茄钟设置失败: %', row_to_json(v_row);
    end if;

    v_denied := false;
    begin
        perform public.set_child_pomodoro_alert_music(v_child, null);
    exception when others then v_denied := true;
    end;
    if not v_denied then raise exception '孩子不应允许修改番茄钟设置'; end if;
end;
$$;

-- ============ 3. 匿名用户被拒绝 ============
reset role;
select set_config('request.jwt.claim.sub', '', true);
set local role anon;

do $$
declare
    v_child uuid := current_setting('verify.child_uid')::uuid;
    v_denied boolean := false;
begin
    begin
        perform public.get_child_pomodoro_settings(v_child);
    exception when others then v_denied := true;
    end;
    if not v_denied then raise exception '匿名用户不应允许调用 get_child_pomodoro_settings'; end if;
end;
$$;

rollback;
