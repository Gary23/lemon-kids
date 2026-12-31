# 数据模型、RPC 与 SQL 索引

## 1. `:shared` 领域模型与 Repository 清单

位置：`shared/src/main/java/com/lemonkids/shared/`

| 领域 | Model (`model/`) | Repository (`repository/`) | 关键约束 |
| --- | --- | --- | --- |
| 认证与家庭 | `User.kt`、`Family.kt` | `AuthRepository`、`FamilyRepository` | `ChildBindingStore` 按完整包名隔离；绑定码仅 `task` / `monitor` |
| 任务与模板 | `Task.kt`、`TaskTemplate.kt`、`Category.kt`、`CategoryTaskTemplate.kt` | `TaskRepository`、`TaskTemplateRepository`、`CategoryRepository` | 更新需显式 `JsonObject`；`toUpdatePayload` 严禁含 `sort_order` 与跨实例覆盖 `due_date` / `description` |
| 奖励与星星 | `Reward.kt`、`RewardRedemption.kt`、`PointRecord.kt`、`PointManagement.kt` | `RewardRepository` | 兑换/使用/退星/软删除/调星全部走原子 RPC；商品链接经 `RewardSourcePlatforms` 规范化 |
| 番茄钟 | `PomodoroDailyCount.kt`、`ChildPomodoroSettings.kt` | `PomodoroRepository`、`PomodoroSettingsRepository`、`AlarmBackgroundMusicRepository` | `expectedChildId` 仅本机校验不传 RPC；闹钟/番茄音乐共用下载接口 |
| 认字 | `ChildLiteracyCharacter.kt`、`RecognizedCharacter.kt`、`KnownCharacter.kt`、`ChildLiteracySettings.kt` | `ChildLiteracyCharacterRepository`、`RecognizedCharacterRepository`、`KnownCharacterRepository`、`LiteracySettingsRepository` | `server_china_date` 由服务端返回；组数变更次日生效；`getOrCreateTodayCharacters` 支持默认 `false` 的 `forceRebuildIfUnstarted`（序列化 `p_force_rebuild_if_unstarted`），旧调用保持普通加载 |
| 成长与勋章 | `GrowthDomain.kt`、`GrowthSnapshot.kt`、`BadgeCatalog.kt`、`BadgeProgress.kt` | `GrowthRepository`、`BadgeProgressRepository` | `GrowthSnapshot` 只读本人；`manual` 调星不影响 `total_exp` |
| 监控与闹钟 | `AppLimit.kt`、`AppUsageRecord.kt`、`DeviceStatusLog.kt`、`RemoteAlarm.kt` | `AppUsageRepository`、`DeviceStatusRepository`、`RemoteAlarmRepository` | 闹钟以 `revision` 幂等同步 |

---

## 2. 核心 Storage Buckets

| Bucket | 访问权限 | 用途与保护规则 |
| --- | --- | --- |
| `reward-images` | 私有 | 奖励主图（`{family_id}/{uuid}.jpg`，`<= 5MB` JPEG）；`can_delete_reward_image` 保护仍被 `reward_redemptions.image_path_snapshot` 引用的对象不被删除 |
| `alarm-background-music` | 私有受控 | 平台运营闹钟/番茄钟提醒曲目；已放行绑定 `type = 'task'` 与 `monitor` 设备只读下载 |
| `alarm-family-background-music` | 私有受控 | 家庭上传自定义提醒音乐（`custom/{family_id}/{music_id}/v1/background.{mp3\|ogg}`）；仅本家庭家长可写，本家庭 `task`/`monitor` 设备可读 |
| `literacy-audio` | 公开只读 | 旧版教学音频存储桶（当前认字主链路已切至实时百炼 TTS + 客户端缓存） |
| `voices`、`photos`、`avatars` | 按 `init.sql` 策略 | 家庭基础媒体存储桶 |

---

## 3. SQL 迁移台账（`supabase/sql/`）

> 注意：`supabase/sql/` 为人工审查执行的历史与增量脚本集合，**不是空库全自动顺序迁移链**（完整全量脚本地图见 [modules/supabase.md](modules/supabase.md)）。

### A. 基线与本地环境（`lemon-kids-local`）

| 脚本 | 说明 |
| --- | --- |
| `init.sql` / `patch.sql` / `functions-fix.sql` / `binding-codes-patch.sql` | 早期线上核心表、RLS 与 RPC 修复 |
| `20261022_local_core_baseline.sql` / `20261022_local_parent_onboarding.sql` | 独立本地空库核心基线与家长受限注册（严禁用于生产） |
| `20261029_local_parent_business_*.sql` | 本地库家长端业务基线与 Storage 策略（经 `supabase/tests/apply_local_parent_business.py` 执行） |
| `20261030_local_kid_task_support.sql` / `20261109_local_drop_task_timer.sql` | 本地库任务端增量支持与移除任务计时字段 |

### B. 任务、番茄钟与监控闹钟域

| 脚本（含核验脚本） | 关键表 / RPC | 状态 |
| --- | --- | --- |
| `20260901_task_templates.sql`、`20260904_task_history_and_cancellation.sql`、`20260904_remove_task_rejection.sql` | `task_templates`、任务取消历史、移除 `reject_task` | 基线历史 |
| `20260906_category_task_bundles.sql`（**破坏性**）、`20261010_parent_task_package_selection.sql` | 分类-模板关联、`create_tasks_from_selection` | 已部署目标库 |
| `20261008_parent_daily_task_description.sql` | `update_daily_task_description`（按 `tasks.id` 与上海日期校验） | 目标库状态以环境为准 |
| `20261224_task_sort_order.sql`（`_verify.sql`） | `tasks.sort_order`、`tasks_guard_sort_order` 触发器、`reorder_tasks` RPC | **已部署并双端验收** |
| `20261111_pomodoro_completions.sql`、`20261111_pomodoro_pause_compatibility.sql`（`_verify.sql`） | `pomodoro_completions`、`record_pomodoro_completion`、`get_pomodoro_daily_counts` | 原迁移已部署；**暂停兼容增量待目标库确认** |
| `20261221_pomodoro_alert_music.sql`（`_verify.sql`） | `child_pomodoro_settings`、`get_child_pomodoro_settings`、`set_child_pomodoro_alert_music`、放行 `task` 设备读音乐 | **已部署并双端验收** |
| `20260906_remote_alarms.sql`、`20260914_alarm_*.sql`、`20260915_alarm_*_rls_fix.sql` | `alarms`、下发回执、平台/家庭背景音乐 bucket 与 RLS 修复 | 监控闹钟基线 |

### C. 星星、奖励与成长勋章域

| 脚本（含核验脚本） | 关键表 / RPC | 状态 |
| --- | --- | --- |
| `20260930_parent_reward_catalog.sql`、`20260930_kid_real_rewards.sql` | 家庭奖励目录、`reward_redemptions`、`redeem_reward`、`use_reward_redemption`、`cancel_reward_redemption` | **已部署并验收** |
| `20261004_reward_images.sql`（`preflight`/`postflight`/`role_verify`） | `rewards.image_path`、私有 `reward-images` bucket | 已在测试项目执行 |
| `20261005_parent_badge_progress.sql`、`20261005_kid_growth_snapshot.sql`（`_verify.sql`） | `badge_progress`、`growth_snapshot()` | 已部署并核验 |
| `20261208_parent_star_management.sql`（`_verify.sql`） | `adjust_child_points`、升级 `get_monthly_task_points`（含 `manual`）与 `undo_task_completion`（允许负余额） | **已部署并核验** |
| `20261218_reward_product_links.sql`（`_verify.sql`） | `rewards.product_url`、`rewards.source_platform` | **已部署并验证** |
| `20261218_reward_soft_delete.sql`（`_verify.sql`） | `rewards.deleted_at`、禁止物理 `DELETE`、`delete_reward(uuid)` | **已部署并验收** |
| `20261218_redemption_image_snapshot.sql`（`_verify.sql`） | `reward_redemptions.image_path_snapshot`、升级 `redeem_reward` 与 `can_delete_reward_image` | **已部署并验收** |

### D. 认字与家庭视频域

| 脚本（含核验脚本） | 关键表 / RPC | 状态 |
| --- | --- | --- |
| `20260801~20260920` 系列认字与音素迁移 | `known_characters`、`recognized_characters`、`child_literacy_characters`、音素资产表、家长通过记录、跨 Pad 当日快照 | 认字核心基线（`20260731_*` 已废弃勿执行） |
| `20261009_helped_character_recognized_content.sql`、`20261206_recognized_character_custom_date.sql`（`_verify.sql`） | 帮助字收录及可选 `p_recognized_at` 自定义日期（仅 `service_role`） | **已部署并验收** |
| `20261204_literacy_group_size_setting.sql`（`_verify.sql`） | `child_literacy_settings`、`get_child_literacy_settings`、`set_child_literacy_group_size`（放宽 `position 0..98`） | **已部署并验证** |
| `20261218_cleanup_literacy_tts_assets.sql` | 清理旧版 TTS 资产队列历史 | 认字 TTS 清理 |
| `20261230_recognized_to_pending.sql`（`_verify.sql`、`_concurrency.sql`） | 新增 `move_recognized_character_to_pending_with_phonetic_assets`（按孩子与 `recognized_character_id` 锁行、同字未完成冲突 `409`、队首 `min(sort_order) - 1`、原子删旧卡与 `recognized` 资产/建 `pending` 资产，仅 `service_role`）与 `claim_literacy_phonetic_assets_for_character`（按 `pending` + 新任务 ID 精准领取）；`claim_literacy_phonetic_assets`、`complete_literacy_phonetic_asset`、`fail_literacy_phonetic_asset` 增加 `claim_token` 令牌领取与过期回收；`get_or_create_today_literacy_tasks(uuid, uuid[], boolean)` 三参签名与 `p_force_rebuild_if_unstarted`（旧二参签名已 `drop`）；新增 `lock_literacy_day`、`reconcile_literacy_group`、`apply_literacy_parent_pass` 并统一各写入口的日期锁/队列锁/行锁顺序；`child_literacy_daily_task_snapshots` 增 `prior_groups`/`group_count`/`outside_help_ids`、`literacy_phonetic_assets.claim_token` 与 `literacy_pending_queue_order` 索引 | 已通过隔离测试库 `_verify.sql` 与双连接 `_concurrency.sql` 核验；目标库按发布顺序执行 |
| `20260906_family_video_library.sql`、`20260906_family_video_all_family_access.sql`、`20260919_family_video_explicit_library.sql`、`20260921_family_video_drive_token_cache.sql` | 家庭视频显式媒体库与仅供 `service_role` 读写的 `video_drive_token_cache` | 柠檬视频完整链 |
