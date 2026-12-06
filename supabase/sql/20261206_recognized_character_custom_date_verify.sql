-- 核验 20261206_recognized_character_custom_date.sql：
-- 确认三个 RPC 均只有 1 个唯一签名、均包含 p_recognized_at 且仅授予 service_role。

select
    p.proname as function_name,
    pg_get_function_identity_arguments(p.oid) as identity_args,
    pg_get_function_arguments(p.oid) as full_args,
    has_function_privilege('service_role', p.oid, 'execute') as service_role_exec,
    has_function_privilege('authenticated', p.oid, 'execute') as authenticated_exec,
    has_function_privilege('anon', p.oid, 'execute') as anon_exec
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public'
  and p.proname in (
      'complete_literacy_character_with_phonetic_assets',
      'create_recognized_literacy_tasks_with_phonetic_assets',
      'complete_pending_literacy_content_from_help'
  )
order by p.proname;
