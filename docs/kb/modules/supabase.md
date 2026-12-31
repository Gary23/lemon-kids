# Supabase：数据库脚本、本地环境与运维手册

> `supabase/sql/` 为**人工审查执行的历史与增量脚本集合，不是可从空库全自动顺序执行的迁移链**。按业务域索引见 [data-and-sql.md](../data-and-sql.md)。

## 1. `supabase/sql/` 全量脚本地图

| 脚本 | 用途 | 前置条件 / 状态 |
| --- | --- | --- |
| `init.sql` | 初始业务表、RLS、Storage 策略、任务/奖励 RPC | 空项目（需先建 `voices`/`photos`/`avatars` bucket） |
| `patch.sql` / `functions-fix.sql` / `binding-codes-patch.sql` | 邀请码/RLS/设备日志增量、历史 RPC 与绑定码 RPC 修复 | `binding-codes-patch.sql` 不建 `binding_codes` 表，空库须先补表 |
| `20260801~20260920` 认字系列 | 认字任务、求助、已认识、音素资产队列与生命周期原子 RPC、家长通过与跨 Pad 当日快照 | `20260731_*` 已废弃勿执行 |
| `20260901_task_templates.sql` | 家庭任务模板表与 RLS | 已有 `families`、`users` |
| `20260901_reset_tasks_and_child_points.sql` | **破坏性**：清空全部任务、孩子积分与流水 | 执行前务必备份与确认环境 |
| `20260904_task_history_and_cancellation.sql`、`20260904_remove_task_rejection.sql` | 任务受控取消/历史保留、移除 `reject_task` | 已有任务、积分流水及 `20260812_task_calendar_core.sql` |
| `20260906_category_task_bundles.sql` | **破坏性**（清空任务与积分）：分类-模板多对多、原子排程、分类改名同步 | 已有任务模板与任务历史迁移 |
| `20260906_remote_alarms.sql`、`20260907_alarm_time_range.sql`、`20260914_alarm_*.sql`、`20260915_alarm_*_rls_fix.sql` | 远程闹钟、回执与平台/家庭背景音乐 bucket 及 RLS 修复 | `binding_codes` 须含 `device_id`；按日期顺序执行 |
| `20260906_family_video_*.sql`、`20260919_family_video_explicit_library.sql`、`20260921_family_video_drive_token_cache.sql` | 柠檬视频显式媒体库、全家庭读取策略与 `service_role` 专用 123 token 缓存表 | 禁止给 `video_drive_token_cache` 开放客户端策略 |
| `20260930_parent_reward_catalog.sql`（含 `preflight`）、`20260930_kid_real_rewards.sql` | 家庭奖励目录、孩子兑换记录及原子兑换/使用/退星 RPC | 先预检再目录迁移，最后兑换迁移 |
| `20261004_reward_images.sql`（含 `preflight`/`postflight`/`role_verify`） | `rewards.image_path` 与私有 `reward-images` bucket | 已有奖励目录迁移 |
| `20261005_parent_badge_progress.sql`、`20261005_kid_growth_snapshot.sql`（含 `_verify`） | 家长专项勋章进度与孩子只读 `growth_snapshot()` | 先部署 `badge_progress` 与兑换记录表 |
| `20261008_parent_daily_task_description.sql` | 单条任务每日描述更新 RPC（上海时区校验） | 目标库状态以环境为准 |
| `20261009_helped_character_recognized_content.sql` | 帮助字按词句收录已认识 | 已有认字与音素生命周期基线 |
| `20261010_parent_task_package_selection.sql` | `create_tasks_from_selection` 支持勾选子集排程 | 已部署目标库 |
| `20261022_local_*`、`20261029_local_*`、`20261030_local_*`、`20261109_local_*` | 独立 `lemon-kids-local` 本地库基线、家长注册/业务与任务端支持 | **仅限本地容器，严禁用于生产** |
| `20261111_pomodoro_completions.sql`、`20261111_pomodoro_pause_compatibility.sql`（含 `_verify`） | 番茄钟完成记录表、幂等上报与暂停真实耗时兼容增量 | 原迁移已部署；**已有库须补跑 `pause_compatibility`** |
| `20261204_literacy_group_size_setting.sql`（含 `_verify`） | 认字每日每组字数配置表与次日生效 RPC（放宽 `position 0..98`） | 已部署并验证 |
| `20261206_recognized_character_custom_date.sql`（含 `_verify`） | 认字收录支持可选 `p_recognized_at`（仅 `service_role`） | 已部署并验收 |
| `20261208_parent_star_management.sql`（含 `_verify`） | `adjust_child_points`、升级 `get_monthly_task_points` 与 `undo_task_completion` | 已部署并核验 |
| `20261218_cleanup_literacy_tts_assets.sql` | 清理旧版 TTS 异步生成资产队列记录 | 认字切百炼实时 TTS 后清理 |
| `20261218_reward_product_links.sql`（含 `_verify`） | `rewards.product_url` / `source_platform` 列及校验约束 | 已部署并验证 |
| `20261218_reward_soft_delete.sql`（含 `_verify`） | `rewards.deleted_at`、禁止物理 `DELETE`、`delete_reward(uuid)` | 已部署并验收 |
| `20261218_redemption_image_snapshot.sql`（含 `_verify`） | `reward_redemptions.image_path_snapshot` 与 `can_delete_reward_image` | 已部署并验收 |
| `20261221_pomodoro_alert_music.sql`（含 `_verify`） | 放行 `task` 设备读音乐、`child_pomodoro_settings` 与读写 RPC | 已部署并双端验收 |
| `20261224_task_sort_order.sql`（含 `_verify`） | `tasks.sort_order`、`tasks_guard_sort_order` 触发器、`reorder_tasks` RPC | 已部署并双端验收 |
| `20261230_recognized_to_pending.sql`（含 `_verify`、`_concurrency`） | 认字严格单字转待认识与队首排序、精准音素领取与 `claim_token` 令牌回写、`get_or_create_today_literacy_tasks` 三参签名及方案 A 重建、`apply_literacy_parent_pass` 与统一锁序 | 已在隔离测试库核验；目标库按发布顺序执行（先停写与排空调度） |

## 2. AI 安全规则与待办运维

1. 严禁自动批跑或凭猜测在生产库执行；先审查并在测试环境运行对应 `_verify.sql`（写入均在末尾 `ROLLBACK`）。
2. 表/RLS/RPC 变更须同步检查 `:shared` `repository/impl/` 与全部受影响端；严禁提交 `service_role` 密钥。
3. **待确认 — 番茄暂停兼容**：已有环境须审查执行 `20261111_pomodoro_pause_compatibility.sql`（含 `#variable_conflict use_column` 修正）并运行 `20261111_pomodoro_completions_verify.sql`。

## 3. 独立本地数据库（`lemon-kids-local`）部署核对

- **运行环境**：项目位于 `/Volumes/pan/lemon-kids-local-supabase`，容器固定 `supabase_db_lemon-kids-local`（API 端口 `54421`），运行于 `/Volumes/LemonKidsContainer`（`DOCKER_HOST=unix:///Volumes/LemonKidsContainer/colima/default/docker.sock`、`DOCKER_CONFIG=/Volumes/LemonKidsContainer/docker-config`）。
- **前置顺序**：空库先依次审查执行 `20261022_local_core_baseline.sql` 与 `20261022_local_parent_onboarding.sql`，再按以下顺序验证并升级家长业务基线（事务锁定旧四表并写入 `/tmp/lemon-parent-business-deployment.json`）：
  ```sh
  python3 supabase/tests/apply_local_parent_business.py
  python3 supabase/tests/verify_local_parent_business.py
  python3 supabase/tests/apply_local_parent_business.py --apply
  ```
- **常见认字排查 SQL**：待学习主字查 `child_literacy_characters where child_id = ... and learned_at is null`；已认识查 `recognized_characters`（按 `recognized_at desc`）；求助统计查 `child_literacy_helped_characters`。
