# `:shared`：跨端领域与基础设施

> 供 AI 修改所有 Android 业务前阅读。此模块是 `parent-app`、`kid-task-app`、`kid-reward-app`、`kid-monitor-app`、`kid-literacy-app` 的共同依赖。

## 职责与入口

- 领域模型：`src/main/java/com/lemonkids/shared/model/`。
- 业务接口：`repository/*Repository.kt`；应用层依赖接口，不直接拼 Supabase 请求。
- Supabase 实现：`repository/impl/Supabase*Repository.kt`。
- 依赖绑定：`di/SharedRepositoryModule.kt`；新增 Repository 时必须新增接口、实现和 Hilt 绑定。
- 认证/绑定码共享 UI：`ui/auth/AuthViewModel.kt`、`BindingCodeScreen.kt`。
- Supabase Client：`di/SupabaseModule.kt`。

## 不可破坏的边界

1. `model` 是 Android 三端的字段契约；改字段前同步检查 SQL 表、序列化字段、所有 Repository 与页面。
2. 任务完成与奖励兑换分别通过 `complete_task`、`redeem_reward` RPC 保持积分事务性；不要在 UI 层直接增减积分。
3. 绑定码只有 `task` 与 `monitor` 两种类型。任务码可复用；监控码涉及设备占用与强制重绑，具体协议在 `AuthRepository.exchangeBindingCode`。
4. Repository 的 `Flow` 观察接口可能包含轮询/Realtime 细节；不要把其生命周期迁到 Composable 中。
5. Supabase 认证会话保存在各应用私有数据中；认字端、任务端和奖励端（「星星银行」）还会分别保存已验证的 `task` 绑定码以静默恢复会话（奖励端使用独立 `reward_binding` 偏好）。刷新凭证失败或业务请求发现 token 缺失时，由单例 `auth/SessionRecoveryCoordinator` 通知对应应用根层阻断业务并执行刷新或绑定码恢复；恢复成功后必须调用 `markRecovered()` 解除阻断。清除应用数据或主动退出才应要求重新绑定。
   任务端另由 `auth/TaskSessionGuard.kt` 在任务查询、完成/撤销及番茄读写前检查会话，精确识别线上/本地任务包（`com.lemonkids.kidtask`、`com.lemonkids.kidtask.local`）；奖励端则由独立 `auth/RewardSessionGuard.kt` 精确识别线上/本地奖励包（`com.lemonkids.kidreward`、`com.lemonkids.kidreward.local`）保护 `SupabaseRewardRepository` 的 `getRewardSnapshot`、`redeemReward`、`cancelRewardRedemption`、`useRewardRedemption`，两者共用底层 `TaskSessionRequests` 逻辑且彼此隔离、不改变其他应用的请求行为。应用主动刷新互斥去重，SDK 自动刷新仍独立运行；仅明确 JWT 认证拒绝允许恢复后最多重试一次，未知响应/超时/业务权限失败不重放写操作，取消必须向上传播。会话恢复失败接入上述根层弹层，启动刷新清空 session 时任务端与奖励端均不可丢失恢复入口（`taskRecoveryMustRemainVisible`）。
6. 更新任务时，`SupabaseTaskRepository` 必须使用显式 `JsonObject` 载荷；不要以含 `List<Int>` 的 `Map<String, Any?>` 提交，Kotlinx Serialization 无法序列化 `Any`。重复系列同步未来任务时不得覆盖各实例自己的 `due_date`。
7. 奖励目录由家长维护，`RewardRepository.getAllRewards` 包含停用项并过滤 `deleted_at IS NULL`，孩子端观察与快照接口仅返回启用且未删除项。`is_active` 表示家长启停；`RewardRepository.deleteReward(rewardId, familyId)` 调用受控 `delete_reward` RPC 执行软删除（置 `deleted_at`、`is_active = false`、`is_featured = false` 并清空/返回 `image_path` 供客户端清理存储对象），保留 `rewards` 主键行以维护 `reward_redemptions` 与 `point_records` 外键及孩子端 `use_reward_redemption`、`cancel_reward_redemption` 退星链路（依赖 `../supabase/sql/20261218_reward_soft_delete.sql`）。一次性奖励是否仍可兑换须由兑换记录和服务端事务判断。孩子端通过奖励快照读取真实余额、月收益与本人兑换记录，并通过 `redeem_reward`、`use_reward_redemption`、`cancel_reward_redemption` RPC 执行兑换、使用和退款。家长端目录迁移见 `../supabase/sql/20260930_parent_reward_catalog.sql`；孩子端事务迁移见 `../supabase/sql/20260930_kid_real_rewards.sql`。
8. `Reward.imagePath` 是可空的家庭私有对象路径，不是公开 URL；`RewardRedemption.imagePath`（对应 `reward_redemptions.image_path_snapshot`，可空兼容旧记录）在兑换时记录当时主图路径快照。`RewardRepository` 创建/更新奖励时写入该路径，图片上传、删除和十分钟签名读取由仓库处理；对象路径须属于奖励家庭。家长端先上传新对象再保存奖励，失败时清理新对象；图片替换、移除或软删除前，`deleteRewardImage` 先查询 `can_delete_reward_image` RPC，仅当不再被任何奖励或 `reward_redemptions.image_path_snapshot` 引用时才物理删除存储对象，避免误删孩子兑换袋展示图。旧奖励可保持空路径；`cover_key` 仍作为旧客户端兼容字段，新版家长端不提供选择，新建写入 `gift`，编辑保留原值。依赖 `../supabase/sql/20261004_reward_images.sql` 与 `../supabase/sql/20261218_redemption_image_snapshot.sql`；权限由数据库及 Storage RLS 最终执行。
   `Reward.productUrl`（仅允许 `<= 2048` 字符的 `http/https` URL）与 `Reward.sourcePlatform`（`taobao`、`pinduoduo`、`douyin`、`other`，无链接时必为 `null`）由 `RewardSourcePlatforms` 在 `createReward` / `updateReward` 写入前规范化与校验，供家长端留存回看与孩子端区分手工普通奖励（`isLinkReward`）；依赖先部署 `../supabase/sql/20261218_reward_product_links.sql`。
9. 孩子端成长页经 `GrowthRepository.getOwnSnapshot()` 调用本人只读的 `growth_snapshot()`，模型在 `model/GrowthSnapshot.kt`，实现为 `repository/impl/SupabaseGrowthRepository.kt`。快照汇总任务事实、有效到账星星、奖励使用及家长手动勋章进度；任务领域不自动推进手动专项。数据库脚本在 `../supabase/sql/20261005_kid_growth_snapshot.sql`，家长端进度表及受控写入须先部署。孩子端不能写专项或读取其他孩子数据；读取失败不得伪装为零进度。
10. `TaskRepository.updateTaskDescription(taskId, description)` 只修改指定 `tasks.id` 的每日任务描述，经 `SupabaseTaskRepository` 调用 `update_daily_task_description` RPC。通用任务属性更新与重复系列同步不得写入 `description`，避免覆盖其他日期实例的内容；成功后须刷新任务观察流，日历选中日缓存由家长端刷新。依赖 `../supabase/sql/20261008_parent_daily_task_description.sql`，服务端校验家长身份、家庭、待完成状态和上海时区日期。
11. 家长端按分类任务包创建任务时，`TaskRepository.createTasksFromSelection` 向 `create_tasks_from_selection` RPC 传所选模板 ID；服务端校验模板与家庭、分类的归属，并在单次事务中只为所选模板排程。旧七参数 RPC 保持包内全选行为，供旧客户端兼容。新版家长端依赖先部署 `../supabase/sql/20261010_parent_task_package_selection.sql`。
12. 家长端认字每日每组字数经 `LiteracySettingsRepository`（模型 `model/ChildLiteracySettings.kt`，实现 `repository/impl/SupabaseLiteracySettingsRepository.kt`）调用 `get_child_literacy_settings` / `set_child_literacy_group_size` RPC。生效日期必须以服务端返回的 `server_china_date` 为准，客户端不得本地推算或缓存生效值；保存只影响次日，今天的生效值不变。依赖 `../supabase/sql/20261204_literacy_group_size_setting.sql`，认字端消费同一配置。
13. 任务端番茄钟经 `PomodoroRepository.recordCompletion()` 调用 `record_pomodoro_completion`，经 `getDailyCounts()` 调用 `get_pomodoro_daily_counts`；模型为 `model/PomodoroDailyCount.kt`，实现为 `repository/impl/SupabasePomodoroRepository.kt`。三个番茄接口的 `expectedChildId` 仅在本机校验队列归属与当前会话一致，不进入 RPC，防止账号切换期间串传；服务端从 `auth.uid()` 确定孩子和家庭，只允许孩子读取本人记录，写入仅经受控 RPC；`(child_id, session_id)` 唯一键保证重试幂等，`completed_date` 由服务端按 Asia/Shanghai 生成。进行中的计时只存在于任务端内存，不进 `:shared`；本机设置、已完成记录和数量缓存由任务端 `PomodoroLocalStore` 按孩子+环境隔离保存。RPC 参数必须为显式 `JsonObject`，避免 String/Int 混合 Map 序列化失败；协程取消必须向上传播。`getRecordedSessionIds()` 按 sessionId 分批只读查询、依赖现有 RLS 确认上传结果；任务端将已确认记录与对应日期聚合一起归并，未确认日期保留旧聚合以避免双计。完成时间必须为有限真实时间且不早于开始时间加专注时长，不可伪造时间抹去暂停。新环境先部署 `../supabase/sql/20261111_pomodoro_completions.sql`；已部署旧版的环境需增量执行 `../supabase/sql/20261111_pomodoro_pause_compatibility.sql`，再运行同目录 `_verify.sql`。暂停兼容增量已交付、目标环境部署未确认，未部署时暂停记录可能只保留任务端本机待同步。
14. 家长端星星管理经 `RewardRepository.getChildPointsSummary(childId)` 与 `adjustChildPoints(childId, amount, reason)`（模型 `model/PointManagement.kt`，规则 `PointAdjustmentRules`）读写；必须显式返回 `Result` 并将 `CancellationException` 向上传播，不得静默吞错或伪装为 `0`。`adjustChildPoints` 使用显式 `JsonObject` 参数调用 `adjust_child_points` RPC（单次 `±1..99`、原因最多 100 字），成功后触发 `requestPointsRefresh()`。依赖先部署 `../supabase/sql/20261208_parent_star_management.sql`（同时将 `get_monthly_task_points` 纳入 `manual` 并允许同家庭家长读取，且放开 `undo_task_completion` 扣至负余额）。
15. 番茄钟提醒音乐配置经 `PomodoroSettingsRepository`（模型 `model/ChildPomodoroSettings.kt`，实现 `repository/impl/SupabasePomodoroSettingsRepository.kt`）调用 `get_child_pomodoro_settings` / `set_child_pomodoro_alert_music` RPC；与 `AlarmBackgroundMusicRepository.createDownloadUrl` 一同受 `TaskSessionGuard` 保护（非任务端透传无影响）。`alertMusicId = null` 表示系统默认铃声，非空且服务端元信息通过 `AlarmBackgroundMusicAsset.isUsable()` 时组装曲目信息供任务端下载校验。依赖先部署 `../supabase/sql/20261221_pomodoro_alert_music.sql`。
16. 任务展示顺序由 `Task.sortOrder`（对应 `public.tasks.sort_order`，默认 `0`）维护；`SupabaseTaskRepository` 的任务查询按 `sort_order ASC, created_at ASC, id ASC`（跨日查询前置 `due_date ASC`）确定性排序，普通更新载荷（`toUpdatePayload`）不得包含 `sort_order`。家长端排序通过 `TaskRepository.reorderTasks(childId, dueDate, taskIds)` 调用受控 `reorder_tasks` RPC 原子更新，成功后触发 `taskRefreshEvents`；依赖先部署 `../supabase/sql/20261224_task_sort_order.sql`。

## 配置与安全

`SupabaseModule.kt` 与 `SupabaseAuthRepository.kt` 当前包含项目 URL 和 anon key。它们不是 service-role 密钥，但新代码不得提交任何管理员密钥、账号或个人环境配置。若改为注入式配置，必须同时覆盖所有 Android 应用的构建配置。

本地调试环境由 `di/SupabaseEnvironment.kt` 和构建参数 `-PlocalSupabase=true` 决定：仅该开关下的 `debug` 包使用本地地址，启动时优先读取应用内保存的地址，其次 `local.properties` 与同名 Gradle 参数/环境变量；`assembleDebug`、`assembleRelease` 仍指向线上。包名识别集中在 `auth/ChildBindingStore.kt`，分别精确匹配线上与本地任务包（`com.lemonkids.kidtask`、`com.lemonkids.kidtask.local`）以及奖励包（`com.lemonkids.kidreward`、`com.lemonkids.kidreward.local`，对应 `clearRewardBinding`、`clearLocalRewardSession`），并让会话、绑定码缓存按完整包名精确匹配；切换环境要清理旧会话与绑定缓存，不得静默沿用旧绑定码。

## 验证

```bash
./gradlew :shared:assembleDebug
./gradlew :parent-app:assembleDebug :kid-task-app:assembleDebug :kid-monitor-app:assembleDebug
```

## 跨端资料

- [产品与领域规则](docs/PRODUCT-SPEC.md)
- [架构记录](docs/ARCHITECTURE.md)
- [跨端 UI 参考](docs/UI-SPEC.md)
- [数据库与 RPC](../supabase/README.md)
