# Supabase：数据库与 RPC 运维说明

> 本目录保存当前项目已使用的 SQL 脚本。它们是部署历史资料，**不是已验证的、可从空库直接顺序执行的迁移链**。

## 脚本地图

| 文件 | 用途 | 前置条件 |
| --- | --- | --- |
| `sql/init.sql` | 初始业务表、RLS、Storage 策略、任务/奖励 RPC | 空项目或兼容的既有 schema |
| `sql/patch.sql` | 邀请码、RLS、限时字段、设备日志等增量 | 已有初始表；重复执行约束语句前需检查状态 |
| `sql/functions-fix.sql` | 重新创建任务/奖励 RPC 的历史修复 | 已有相关表；会覆盖函数定义 |
| `sql/binding-codes-patch.sql` | 绑定码 RPC 修复 | `binding_codes` 表及相关 RPC 已由既有环境创建 |
| `sql/20260901_task_templates.sql` | 创建家庭任务模板表和 RLS 策略 | 已有 `families`、`users` 表；家长端任务管理上线前执行 |
| `sql/20260930_parent_reward_catalog_preflight.sql` | 只读检查奖励表、旧数据与兑换函数授权 | 执行家长端奖励目录迁移前，在目标项目 SQL Editor 审查结果 |
| `sql/20260930_parent_reward_catalog.sql` | 扩展家庭奖励目录字段、约束及家长写入 RLS，并暂停旧兑换函数授权 | 已有 `rewards`、`users`；预检后执行，先于孩子端兑换事务迁移 |
| `sql/20260930_kid_real_rewards.sql` | 孩子兑换记录、原子兑换/使用/取消与退款流水、权限和一次性奖励限制 | 已执行家长端奖励目录迁移；由用户报告在目标项目 SQL Editor 执行成功 |
| `sql/20261004_reward_images_preflight.sql` | 只读检查奖励图片字段、同名 bucket、现有 Storage 与奖励 RLS 策略 | 在任何目标项目执行图片迁移前审查结果 |
| `sql/20261004_reward_images.sql` | 增加可空奖励图片路径、私有 `reward-images` bucket 和家庭隔离 Storage 策略 | 已有奖励目录迁移与 `users`；先运行图片预检，确认无冲突后执行 |
| `sql/20261004_reward_images_postflight.sql` | 六项结构与权限配置核验 | 图片迁移完成后执行，所有检查项须为 `true` |
| `sql/20261004_reward_images_role_verify.sql` | 家长、孩子及匿名角色的 Storage 权限判定 | 图片迁移完成后在测试项目执行；需要可用的家庭角色样本 |
| `sql/20261005_kid_growth_snapshot.sql` | 孩子端只读 `growth_snapshot()`，汇总本人任务、有效到账星星、手动勋章进度和成长足迹 | 先部署家长端 `badge_progress` 及奖励兑换记录表；已在当前关联项目部署并核验 |
| `sql/20261005_kid_growth_snapshot_verify.sql` | 事务内核对孩子本人快照数值与家长/匿名拒绝访问 | 上述快照函数已部署，目标环境有可用的角色样本 |
| `sql/20261008_parent_daily_task_description.sql` | 单条任务每日描述更新 RPC；新排程任务描述初始为空且重复创建不覆盖已发布描述 | 先于新版家长端每日描述功能部署；保留旧任务实例和旧模板描述，执行状态须在目标环境核实 |
| `sql/20261010_parent_task_package_selection.sql` | 扩展 `create_tasks_from_selection`，按家长勾选的分类任务模板原子排程；保留旧七参数入口的全选行为 | 已有分类任务包迁移；新版家长端安装前执行。用户已反馈在目标项目执行完成 |
| `sql/20261111_pomodoro_completions.sql` | 孩子端番茄完成记录表、RLS、幂等 `record_pomodoro_completion` 和按日聚合 `get_pomodoro_daily_counts` | 已有 `users`、`families`；已在目标环境执行，加法迁移不影响任务、积分和旧计时表 |
| `sql/20261111_pomodoro_pause_compatibility.sql` | 已有番茄环境暂停兼容增量，放宽真实经过时长为不小于专注时长，同时拒绝无限时间，保留身份、未来时间及幂等校验 | 原番茄迁移已部署；单事务，短暂获取表锁。已交付用户，目标环境部署未确认 |
| `sql/20261111_pomodoro_completions_verify.sql` | 事务内验证番茄写入、暂停真实耗时、幂等、上海日期/跨午夜、过短或无限时间等非法载荷、直接写表拒绝、聚合和匿名拒绝，末尾 `rollback` | 新版原迁移或暂停兼容增量已部署且目标环境有孩子账号；测试数据回滚 |
| `sql/20260906_category_task_bundles.sql` | 分类任务包：模板与分类多对多、原子排程、同日同模板去重及分类改名同步 | **破坏性**：清空孩子积分/积分流水、任务、任务模板和分类；依赖任务模板与任务历史迁移 |
| `sql/20260906_remote_alarms.sql` | 远程闹钟表、Pad 下发回执/审计、最小权限 RLS 与监控设备查询 RPC | 已有 `binding_codes`（含 `device_id`）、监控绑定 RPC、`families`、`users`；不清空业务数据 |
| `sql/20260914_alarm_background_music_storage.sql` | 私有 `alarm-background-music` bucket、运营曲目目录、下架兼容校验、受控短时下载与 Pad 缓存状态 | 已执行远程闹钟及语音/音乐字段迁移；上线前必须以临时项目核验 RLS，且先上传经授权曲目 |
| `sql/20260914_alarm_family_background_music.sql` | 家庭私有上传 bucket、家庭曲目目录和家长上传/Pad 只读 RLS | 已执行运营背景音乐迁移；须在其后执行，动态曲目校验由本迁移接管 |
| `sql/20260915_alarm_family_background_music_storage_rls_fix.sql` | 修复家长向家庭私有音乐 bucket 上传时被 Storage RLS 误拒绝 | 已执行两份 20260914 闹钟音乐迁移；执行后用家长端上传验证 |
| `sql/20260915_alarm_family_background_music_storage_read_rls_fix.sql` | 修复已绑定监控 Pad 的家庭音乐对象读取策略字段遮蔽问题 | 已执行家庭音乐迁移；须在上传修复后执行并由 Pad 试听验证 |
| `sql/20260904_task_history_and_cancellation.sql` | 将任务删除改为受控取消；保留历史任务，并提供完成/撤销完成的原子 RPC | 已有任务、用户、积分流水及 `20260812_task_calendar_core.sql` 的任务状态/RPC |
| `sql/20260904_remove_task_rejection.sql` | 移除已完成任务的家长驳回 RPC；保留既有驳回历史及积分流水 | 已执行创建 `reject_task` 的旧脚本 |
| `sql/20260906_family_video_library.sql` | 柠檬视频的云盘连接、分类、剧集、视频、播放记录和同步日志表及初版仅家长 RLS | 已有 `users`、`families`；上线前先执行。令牌与云盘密码不得入库。 |
| `sql/20260906_family_video_all_family_access.sql` | 将柠檬视频的 RLS 从仅家长改为家庭内所有登录成员可访问 | 已执行 `20260906_family_video_library.sql`；当前 App 不区分家长/孩子权限，必须继续执行。 |
| `sql/20260919_family_video_explicit_library.sql` | 将自动发现的媒体库升级为手工条目、显式父子关系与封面存储策略 | 已执行两项 20260906 视频迁移；上线手工建库、子剧集和封面功能前执行。完整开发与验收见 `../family-video-app/docs/DEVELOPMENT.md`。 |
| `sql/20260921_family_video_drive_token_cache.sql` | 创建仅供 `family-video-drive` service-role 使用的短期 123 access token 缓存表 | 已执行柠檬视频三份前置迁移；须先审查并在 SQL Editor 执行，确认 RLS 开启且 `anon`/`authenticated` 没有策略。此脚本有意允许服务端短期明文 token 持久化，以跨 Edge 冷启动复用授权。 |
| `sql/20260901_reset_tasks_and_child_points.sql` | 清空全部任务、孩子积分及其积分流水 | 破坏性维护脚本；执行前确认目标环境与备份 |
| `sql/20260731_literacy_pronunciation_evaluation.sql` | 已废弃的旧版认字评测建表脚本 | 勿执行；已由 20260802 清理迁移替代 |
| `sql/20260731_literacy_pronunciation_batch_upgrade.sql` | 已废弃的旧版评测表升级脚本 | 勿执行 |
| `sql/20260731_literacy_pronunciation_pending_attempt.sql` | 已废弃的旧版评测状态升级脚本 | 勿执行 |
| `sql/20260801_literacy_help_requests.sql` | 孩子请求朗读内容的记录表 | 已有 `child_literacy_characters` |
| `sql/20260801_literacy_help_content.sql` | 将旧版按字求助记录迁移为按词/句记录并去重 | 已执行求助记录表脚本 |
| `sql/20260802_remove_literacy_pinyin.sql` | 删除认字模块的拼音字段与逐字拼音表 | 已切换腾讯内置词典评测 |
| `sql/20260802_simplify_literacy_schema.sql` | 删除重复词句表、旧评测历史表和求助表冗余字段 | 已执行拼音清理脚本；会删除旧评测历史 |
| `sql/20260804_literacy_learning_items.sql` | 新建字、词、句独立学习项记录表，并增加整字首次学习时间 | 三星学习状态上线前执行 |
| `sql/20260804_recognized_characters.sql` | 新建独立的已认识字表，供首页已认识分组使用 | 已有孩子登录与认字模块 |
| `sql/20260806_literacy_help_request_clicked_character.sql` | 求助记录保存被长按的具体字和位置 | 已执行 `20260805_literacy_help_request_sources.sql` |
| `sql/20260806_literacy_tts_assets.sql` | 为字、词、句添加点读音频元数据，并创建 TTS 生成/清理资产队列表 | 已执行 `20260804` 认字学习项与已认识字表迁移 |
| `sql/20260806_literacy_tts_storage.sql` | 创建公开只读的 `literacy-audio` bucket；客户端没有写策略，生成/清理 SCF 以 `service_role` 写入 | 已执行 TTS 资产表迁移；确认教学音频可公开读取 |
| `sql/20260806_literacy_tts_storage_paths.sql` | 强制 TTS 资产按版本、根任务/已认识字、类别和顺序保存，禁止全局文本哈希路径 | 已执行 TTS 资产表与 Storage bucket 脚本 |
| `sql/20260806_literacy_tts_generator_rpc.sql` | 为音频生成 SCF 提供原子抢占、日字符硬限、对象校验后回写和延后处理 RPC | 已执行 TTS 资产、Storage 与对象路径约束脚本 |
| `sql/20260807_literacy_tts_cleanup.sql` | 已认识字存库后的原子投递、可重试对象删除和最终移除已认识记录 RPC | 已执行 TTS 资产、生成器 RPC 与对象路径约束脚本 |
| `sql/20260809_literacy_tts_purge_deleted_assets.sql` | 清理成功后自动物理删除已删除资产记录 | 已执行 `20260807_literacy_tts_cleanup.sql` |
| `sql/20260811_backfill_recognized_character_audio.sql` | 回填旧版自动收录时遗漏的主字音频元数据 | 已执行 TTS 音频元数据迁移；仅需对受影响历史数据执行一次 |
| `sql/20260823_literacy_phonetic_assets.sql` | 创建词句腾讯数字拼音资产队列、领取/完成/失败 RPC，并回填历史待认识/已认识内容 | 已执行认字任务与已认识字迁移及本迁移；不向客户端授予资产权限 |
| `sql/20260823_literacy_phonetic_asset_lifecycle_atomic.sql` | 将待认识完成、已认识存库与音素资产迁移/清理合并为原子 RPC | 已执行 `20260823_literacy_phonetic_assets.sql`、`20260807_literacy_tts_cleanup.sql` 及本迁移 |
| `sql/20260827_smart_add_recognized_literacy_tasks.sql` | 智能添加直接收录已认识：原子创建根任务、完成迁移，并关联后续 TTS 回写 | 已执行音素资产及其生命周期原子迁移；须在部署支持该入口的评测函数前执行 |
| `sql/20260827_smart_add_recognized_existing_task_fix.sql` | 允许同字已完成历史任务再次创建，仅限制同字待认识任务唯一 | 已执行直接收录已认识迁移；须在启用该入口前执行 |
| `sql/20260823_literacy_purge_legacy_example_pinyins.sql` | 从待认识、已认识词句 JSON 中物理删除已废弃的 `pinyins` 键 | 已在旧客户端淘汰、音素资产回填完成后执行；脚本末尾四项计数均为 0 |
| `sql/20260907_literacy_daily_task_snapshot.sql` | 将当天待认识的 6 个任务及顺序存为跨 Pad 共享快照，并提供原子读取/创建 RPC | 已有 `child_literacy_characters` 和孩子端登录；须先审查并在 Supabase SQL Editor 执行 |
| `sql/20261204_literacy_group_size_setting.sql` | 新建按孩子的每日每组字数配置表（默认 6、范围 1～99、严格次日生效）与读写 RPC；放宽当天快照 `position` 至 `0..98`，并让 `get_or_create_today_literacy_tasks` 按当日生效字数选字 | 已执行 `20260907_literacy_daily_task_snapshot.sql`；已在目标环境执行并通过验证脚本 |
| `sql/20261206_recognized_character_custom_date.sql` | 为 `complete_literacy_character_with_phonetic_assets`、`create_recognized_literacy_tasks_with_phonetic_assets`、`complete_pending_literacy_content_from_help` 增加可选 `p_recognized_at`（`default null`），支持指定已认识收录日期并对齐历史根任务 `learned_at`（先删旧签名防 PostgREST 重载歧义，仅限 `service_role`） | 已执行 `20260823_literacy_phonetic_asset_lifecycle_atomic.sql`、`20260827_smart_add_recognized_literacy_tasks.sql`、`20261009_helped_character_recognized_content.sql`；先于新版 `evaluate-reading` 部署执行 |
| `sql/20261206_recognized_character_custom_date_verify.sql` | 核验上述 3 个 RPC 仅存在 1 个唯一签名、均含 `p_recognized_at` 且仅授予 `service_role` 执行权限 | 已执行 `20261206_recognized_character_custom_date.sql` |
| `sql/20261208_parent_star_management.sql` | 新增同家庭家长手动加/扣星 RPC `adjust_child_points(uuid, integer, text)`（`±1..99`、原因 `<= 100` 字、允许负余额）；升级 `get_monthly_task_points` 纳入 `manual` 并允许同家庭家长读取；升级 `undo_task_completion` 移除余额不足拦截允许扣至负数 | 已部署奖励与任务基线（`users`、`point_records`、`tasks`、`redeem_reward`）；先于新版家长端「星星管理」部署 |
| `sql/20261208_parent_star_management_verify.sql` | 单事务内验证家长加/扣星至负数、边界输入拦截、RLS/触发器保护、跨家庭/孩子/匿名拒绝、`growth_snapshot().total_exp` 不受 `manual` 影响、负余额禁止 `redeem_reward` 与允许 `undo_task_completion`，末尾 `ROLLBACK` | 已执行 `20261208_parent_star_management.sql` 且库中存在同家庭家长与孩子账号 |
| `sql/20261218_reward_product_links.sql` | 为 `public.rewards` 增加可空 `product_url`（`http(s)` 且 `<= 2048` 字符）与 `source_platform`（`taobao`、`pinduoduo`、`douyin`、`other`）列及约束，刷新 PostgREST schema 缓存 | 已有 `public.rewards` 表与奖励目录基线；已在目标环境执行通过 |
| `sql/20261218_reward_product_links_verify.sql` | 单事务内验证 `product_url` / `source_platform` 列、合法/非法约束、清空链接更新与同家庭家长写/孩子只读权限，末尾 `ROLLBACK` | 已执行 `20261218_reward_product_links.sql` 且库中存在同家庭家长与孩子账号 |
| `sql/20261218_reward_soft_delete.sql` | 为 `public.rewards` 增加 `deleted_at` 列、状态约束、部分索引、收紧 RLS（过滤已删除行且禁止物理 `DELETE`）并新增受控 `delete_reward(uuid)` RPC（软删除、释放大心愿名额并返回原图片路径） | 已有 `public.rewards`、`public.users`、`public.reward_redemptions`；先于新版家长端删除功能部署 |
| `sql/20261218_reward_soft_delete_verify.sql` | 单事务内验证 `deleted_at` 列/约束/RPC、大心愿名额释放、物理删除禁止、孩子端隐藏/禁兑/幂等重放/标记已使用/取消退星及越权拒绝，末尾 `ROLLBACK` | 已执行 `20261218_reward_soft_delete.sql` 且库中存在同家庭家长与孩子账号 |
| `sql/20261218_redemption_image_snapshot.sql` | 为 `public.reward_redemptions` 增加 `image_path_snapshot` 列并回填既有未删图兑换记录；升级 `redeem_reward` 写入图片快照；升级 `can_delete_reward_image` 与 `delete_reward` 保护仍在兑换快照中的存储图片不被删除 | 已执行 `20261004_reward_images.sql`、`20260930_kid_real_rewards.sql` 与 `20261218_reward_soft_delete.sql`；已在目标环境执行 |
| `sql/20261218_redemption_image_snapshot_verify.sql` | 单事务内验证 `image_path_snapshot` 列/约束/写入、已兑换删奖与换图防误删、未兑换清理、跨家庭路径拦截及孩子读取/退星留存，末尾 `ROLLBACK` | 已执行 `20261218_redemption_image_snapshot.sql` 且库中存在同家庭家长与孩子账号 |
| `sql/20261221_pomodoro_alert_music.sql` | 扩展 `can_read_alarm_background_music` / `can_read_family_alarm_background_music` 放行已绑定 `type = 'task'` 设备；新建 `child_pomodoro_settings` 表、只读 RLS 与 `get_child_pomodoro_settings` / `set_child_pomodoro_alert_music` RPC | 已执行 `20260914_alarm_background_music_storage.sql` 与 `20260914_alarm_family_background_music.sql`；已在目标环境执行并通过真机联调 |
| `sql/20261221_pomodoro_alert_music_verify.sql` | 单事务内验证家长读写/清空、`task` 绑定孩子只读、无效曲目拦截与匿名拒绝，末尾 `ROLLBACK` | 已执行 `20261221_pomodoro_alert_music.sql` 且库中存在同家庭家长与已绑定 `task` 孩子账号 |
| `sql/20261224_task_sort_order.sql` | 为 `public.tasks` 新增 `sort_order` 列、部分索引、`tasks_guard_sort_order` 保护触发器、受控 `reorder_tasks` RPC 及更新 `create_tasks_from_selection`（新任务追加至当日末尾） | 已有 `tasks`、`users` 与 `20261109_local_drop_task_timer.sql` 基线；已在目标环境执行通过并完成双端真机验收 |
| `sql/20261224_task_sort_order_verify.sql` | 单事务内验证 `sort_order` 结构、回填、触发器拦截直改、越权/非法入参/集合不一致拦截及新建追加末尾，末尾 `ROLLBACK` | 已执行 `20261224_task_sort_order.sql` 且库中存在同家庭家长与孩子账号 |

## AI 必须遵守的规则

1. 不要把上述脚本当作自动部署流水线，也不要凭猜测在生产库执行。
2. `binding-codes-patch.sql` 不创建 `binding_codes` 表，而 Android 端调用 `generate_binding_code`、`exchange_binding_code`、`get_child_binding_codes`。空环境部署前必须先补齐并审查该表与全部 RPC 的基线迁移。
3. 表、RLS、RPC 的任何变动必须同时检查 `shared/repository/impl/`、三个 Android 应用和对应的绑定码/积分流程。
4. 不要在客户端、SQL 或文档提交 service-role 密钥；RLS 变更必须以最小权限为目标。

## 当前人工操作

- 番茄暂停兼容：原番茄迁移曾已部署不代表本次增量已生效；新版原脚本供新环境使用，不应以重跑原脚本替代已有环境升级。已有环境在 SQL Editor 审查并执行 `sql/20261111_pomodoro_pause_compatibility.sql`，随后运行番茄验证脚本。客户端人工测试已通过，增量 SQL 已交付用户，但尚无目标库执行/验证回执；未部署时暂停后的完成记录可能被旧等式校验拒绝并在本机等待上传。迁移不删除历史记录、不增加客户端权限；回滚前须检查暂停记录，不能直接恢复旧等式约束。

- 番茄钟迁移 `sql/20261111_pomodoro_completions.sql` 已在目标环境执行，创建 `pomodoro_completions`、RLS 及两个受控 RPC；授权探针确认 `record_pomodoro_completion` 和 `get_pomodoro_daily_counts` 存在，匿名调用返回 `42501`；以孩子会话提交非法专注时长返回 `22023`，确认修正后的函数体已生效。部署后验证脚本为 `_verify.sql`，全部写入在事务末尾回滚。函数内输出参数与表列同名曾触发 `session_id` 歧义，已用 `#variable_conflict use_column` 和具名唯一约束修正。
- 家长端奖励目录迁移 `sql/20260930_parent_reward_catalog.sql` 与孩子端兑换事务迁移 `sql/20260930_kid_real_rewards.sql` 均已由用户报告在目标 Supabase 执行成功。后者替换旧 `redeem_reward`，增加兑换记录及原子使用、取消退款接口；孩子端真实兑换已在 Pad 人工验收。
- 奖励图片迁移 `sql/20261004_reward_images.sql` 已在测试 Supabase 执行，六项结构检查和十一项角色权限判定全部通过；测试项目只有一个家庭，尚无第二家庭账号的独立登录实测。其他目标环境上线图片功能前，须先运行预检、审查后执行迁移，并运行结构与角色验证脚本。`rewards.image_path` 只保存 `{family_id}/{object_uuid}.jpg` 相对路径；`reward-images` 为 5 MB、仅 JPEG 的私有 bucket。本家庭已登录成员可读、仅家长可新增和删除未被奖励引用的图片；匿名及跨家庭不可访问，客户端不能覆盖对象。数据库路径约束和限制性 Storage 策略防止错误家庭引用及旧宽泛策略绕过。
- 在 Supabase Dashboard 创建 `voices`、`photos`、`avatars` Storage bucket 后，才可应用 `init.sql` 中的 Storage 策略。
- 在目标项目的 SQL Editor 执行 `sql/20260806_literacy_tts_storage.sql`，创建 `literacy-audio` bucket。该脚本只在 bucket 不存在时创建；同名 bucket 若不是公开读取会中止，避免静默放宽权限。执行后运行脚本末尾两段查询，确认 bucket 配置正确且没有客户端写策略。
- 随后执行 `sql/20260806_literacy_tts_storage_paths.sql`，使 `literacy_tts_assets.object_path` 只能保存约定的相对路径。该约束是后续生成/清理 SCF 的删除隔离保护，不会写入或删除现有对象。
- 部署 `cloud-functions/generate-literacy-audio/` 前，审查并执行 `sql/20260806_literacy_tts_generator_rpc.sql`。该脚本仅给 `service_role` 授予生成器 RPC 权限；不要给 anon、authenticated 或客户端增加资产表/Storage 写权限。
- 已在目标 Supabase 审查并执行 `sql/20260807_literacy_tts_cleanup.sql` 和 `sql/20260809_literacy_tts_purge_deleted_assets.sql`。为 `generate-literacy-audio` 配置每 5 分钟一次的 `{ "action": "cleanup", "limit": 50, "concurrency": 3 }` 事件触发器，以及每天一次的 `{ "action": "reconcile", "limit": 1000, "concurrency": 3 }` 对账触发器。清理器按资产精确删除对象，并在关联对象全部删除成功后自动物理删除资产记录；对账器会删除专用 bucket 中没有非 `deleted` 资产记录的孤儿对象，并输出可告警日志。
- Realtime replication 的启用仍需在 Dashboard 核对；以脚本注释和实际控制台状态为准。
- 上线任务历史保留规则前，在目标项目的 SQL Editor 审查并执行 `sql/20260904_task_history_and_cancellation.sql`。执行后，删除只会取消上海时区当天及之后的待完成任务；回收站只可物理清理没有完成或积分历史的已取消任务。
- 移除任务驳回能力前，在目标项目的 SQL Editor 审查并执行 `sql/20260904_remove_task_rejection.sql`。该脚本会删除 `reject_task` RPC，但不会删除既有的已驳回任务和积分流水。
- 上线分类任务包前，在目标项目的 SQL Editor 审查并执行 `sql/20260906_category_task_bundles.sql`。该脚本按新版规则清空任务域数据（含孩子积分和积分流水），创建分类-任务模板关联、分类改名与原子排程 RPC；确认目标环境允许清空后才能执行。
- 上线家长端每日任务描述前，审查并执行 `sql/20261008_parent_daily_task_description.sql`。`update_daily_task_description` 只允许家庭内家长修改当天或未来尚未完成的一条任务，按上海时区判断日期；排程函数给新实例写入空描述，不从模板复制，重复创建不覆盖已发布描述。脚本不会清空既有实例或模板描述。当前仓库未保留目标环境的独立部署回执，部署状态以目标环境为准。
- 上线柠檬视频授权复用前，在目标项目 SQL Editor 审查并执行 `sql/20260921_family_video_drive_token_cache.sql`。执行其末尾验证查询时不得展示 `access_token`；应确认表已启用 RLS 且策略查询为空。随后再部署依赖该表的 `family-video-drive` 函数版本。该表只允许 service-role 访问，严禁添加客户端策略或把查询结果、token、请求头、下载链接写入日志。
- 上线远程闹钟前，先确认 `binding_codes` 中 monitor 绑定成功后会保留 `device_id` 且状态为 `active` 或 `used`，再审查并执行 `sql/20260906_remote_alarms.sql`。执行后在 Dashboard 核对 `alarms` 的 Realtime 复制；当前 Android 正式保障路径仍是启动/解锁立即对账与 15 分钟网络同步，不能把 Realtime 当作唯一投递机制。
- 家庭自定义音乐按顺序审查并执行 `20260914_alarm_background_music_storage.sql`、`20260914_alarm_family_background_music.sql`、`20260915_alarm_family_background_music_storage_rls_fix.sql` 与 `20260915_alarm_family_background_music_storage_read_rls_fix.sql`。家长端上传 MP3/OGG 到私有 `alarm-family-background-music` 的 `custom/{family_id}/{music_id}/v1/background.{ogg|mp3}`；仅本人家庭家长可写，本家庭已绑定 Pad 可读。不得向客户端配置 service-role 或对象删除策略。
- 认字每日每组字数迁移 `sql/20261204_literacy_group_size_setting.sql` 已在目标 Supabase 执行；验证脚本 `20261204_literacy_group_size_setting_verify.sql` 全部通过（默认 6、次日晋升、同日覆盖、改回取消、越界拦截、孩子只读、匿名拒绝、`position` 0..98、动态 8 字、无配置回退 6），真实配置确认当天仍 6 字、`2026-12-05` 起生效 8 字。认字端读取同一配置的逻辑在认字端流程单独交付。
- 已认识字自定义收录日期迁移 `sql/20261206_recognized_character_custom_date.sql` 及其核验脚本 `sql/20261206_recognized_character_custom_date_verify.sql` 已在目标环境部署，配合新版 `evaluate-reading` 与认字端完成 Pad 真机人工验收。先 drop 旧签名再重建带 `p_recognized_at timestamptz default null` 的唯一签名，历史日期直接收录已认识时根任务 `learned_at` 同步落到所选日期，避免误触当天待认识快照重建。
- 家长端星星管理迁移 `sql/20261208_parent_star_management.sql` 与验证脚本 `sql/20261208_parent_star_management_verify.sql` 已在线上 Supabase 执行并核验通过（测试写入全部回滚）。家长仅可通过受控 `adjust_child_points` RPC 增减孩子星星（单次 `±1..99`、原因 `<= 100` 字），允许余额扣至负数；`get_monthly_task_points` 统计当月（`Asia/Shanghai`）`task_complete` 与 `manual` 净累计且对同家庭家长开放只读；`undo_task_completion` 允许扣至负数；`redeem_reward` 仍拦截负余额兑换，`growth_snapshot().total_exp` 不受 `manual` 流水影响。
- 家长端商品链接扩展迁移 `sql/20261218_reward_product_links.sql` 与验证脚本 `sql/20261218_reward_product_links_verify.sql` 已由用户在目标 Supabase SQL Editor 执行通过（均返回 `Success. No rows returned`）。两列均为可空加法迁移，向后兼容既有手动奖励。
- 家长端奖励软删除迁移 `sql/20261218_reward_soft_delete.sql` 已由用户在目标 Supabase 部署并完成家长端真机联调（家长删除后星星银行不可再兑换，待使用记录的撤销退星与使用均正常）。`rewards` 表保留主键行、禁用物理 `DELETE`，通过 `deleted_at`、`rewards_deleted_state_valid` 与 `delete_reward(uuid)` 保证外键与历史流水完整。
- 兑换记录图片快照迁移 `sql/20261218_redemption_image_snapshot.sql` 已由用户在目标 Supabase 执行并完成家长端真机测试。`reward_redemptions.image_path_snapshot` 记录兑换瞬间主图并回填历史未删图记录，`can_delete_reward_image` 与 `delete_reward` 自动保护仍被兑换快照引用的存储桶图片，供后续 `:kid-reward-app` 兑换袋展示。
- 番茄钟提醒音乐迁移 `sql/20261221_pomodoro_alert_music.sql` 已在目标 Supabase 执行并完成家长端手机与任务端平板真机验收。扩展背景音乐读取函数放行已绑定 `type = 'task'` 设备，并通过 `child_pomodoro_settings` 与受控 RPC 维护孩子级提醒音乐（`NULL` 为系统默认铃声）。
- 任务排序迁移 `sql/20261224_task_sort_order.sql` 已在目标 Supabase 执行并完成家长端手机与任务端平板真机验收。为 `public.tasks` 增加 `sort_order` 列及 `tasks_guard_sort_order` 触发器（禁止客户端直接 `UPDATE sort_order`），通过受控 `reorder_tasks` RPC 原子更新同孩子当日任务顺序，并更新 `create_tasks_from_selection` 使新任务追加至当日末尾。
- 已执行初版求助表脚本的环境，先执行 `sql/20260801_literacy_help_content.sql`，再依次执行两个 `20260802` 认字迁移、`sql/20260804_literacy_learning_items.sql`、`sql/20260804_recognized_characters.sql`、`sql/20260805_literacy_help_request_sources.sql`、`sql/20260806_literacy_help_request_clicked_character.sql` 和 `sql/20260806_literacy_tts_assets.sql`；完成后不要再执行旧评测或旧建表脚本。

## 后续迁移规范

新增数据库变更时，应新增编号迁移文件、说明依赖/回滚/验证查询，并在临时 Supabase 项目完成从空库验证后再标记为可自动执行。完成基线整理前，请继续把本目录脚本视为人工审查对象。

认字业务数据规则见 [学习与数据规则](../kid-literacy-app/docs/LEARNING-RULES.md)，评测云函数边界见 [评测云函数说明](../cloud-functions/evaluate-reading/README.md)，音频资产与清理运维见 [音频生成云函数说明](../cloud-functions/generate-literacy-audio/README.md)。

## 家长端本地认证

独立 `lemon-kids-local` 空库先审查执行 `sql/20261022_local_core_baseline.sql`，再执行 `sql/20261022_local_parent_onboarding.sql`；不得对已有生产库执行空库基线。前者提供家庭、用户、绑定码及隔离策略，后者提供受限家长资料注册和原子创建家庭 RPC，并保护角色、家庭与积分字段。客户端仅使用公开 key 及本人 Auth 会话，不能自行变更敏感字段或访问其他家庭。

家长端显式本地 debug 包连接该独立服务，默认 API 端口为 `54421`；手机通过可互访 Wi-Fi 使用电脑私有 IP。账号属于所选本地数据库，不自动导入线上账号。应用配置及入口见 [家长端说明](../parent-app/README.md)。核心基线仅提供认证与家庭能力；家长端业务能力还依赖下述本地增量迁移。

## 家长端本地业务迁移

`lemon-kids-local` 的家长端业务基线支持首页任务、任务库、分类任务包、取消/恢复与受限清理、每日描述与成长领域、奖励目录与兑换依赖、勋章进度、设备日志及应用统计/限制。没有记录时返回真实空数据，不自动生成分类、奖励或历史记录。设备日志和应用统计仍依赖设备实际上报；外部腾讯云 SCF 诊断需单独配置。

迁移前必须已有 `families`、`users`、`binding_codes`、基础 `tasks` 四表和 `20261022_local_parent_onboarding.sql` 提供的本地注册入口。本方案是现有本地库的增量升级，不是空库初始化入口。先在目标环境预检，并在隔离副本执行验证：

```sh
python3 supabase/tests/apply_local_parent_business.py
python3 supabase/tests/verify_local_parent_business.py
```

脚本固定目标容器 `supabase_db_lemon-kids-local`，Docker 路径及环境见 [本地部署核对](LOCAL_REVIEW.md)。隔离验证复制源数据库及角色到临时容器，仅在副本生成测试数据，结束后清理。需要先启动本地 Docker 服务并保证临时端口可用。

自动验证通过且取得应用确认后运行：

```sh
python3 supabase/tests/apply_local_parent_business.py --apply
```

应用入口在同一事务内依次执行 `20261029_local_parent_business_prerequisites.sql`、`20261029_local_parent_business_baseline.sql` 和 `20261029_local_parent_business_storage.sql`，显式切换管理员与普通 postgres 角色，安装 pg_cron、创建业务结构及私有奖励图片策略。不要绕过入口分别执行 SQL。事务内锁定原四表并比较全部原字段，任何变更使整笔迁移回滚；提交后再次核验并将 SQL SHA256、数量和保留结果写入 `/tmp/lemon-parent-business-deployment.json`。

分类关联通过受控 RPC 原子替换，家长写操作和孩子读取均校验家庭权限；勋章更新使用版本冲突检测。奖励图片保存在私有 `reward-images` bucket，按家庭路径隔离，禁止覆盖对象或删除被奖励引用的图片。任务取消保留历史。共享的兑换接口具备隔离测试覆盖，其他应用仍需各自完成客户端验收。

本地迁移已应用，家长端首页及“我的”核心菜单已通过手机人工验收。后续目标库仍需独立预检和部署确认；不得对生产环境直接套用。详细支持边界、权限与验证范围见 [本地部署核对](LOCAL_REVIEW.md)。
