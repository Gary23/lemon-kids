# 已交付需求台账

> 每次需求在人工测试通过、合并提交前，在此台账顶部按模块补充记录，确保可直接回溯“某功能在哪次需求完成、涉及哪些文档和 SQL”。

---

## 2026 年 12 月核心交付（按时间倒序）

| 日期 / 需求目录 | 应用 / 模块 | 核心变动摘要 | 关联 SQL / 云函数 |
| --- | --- | --- | --- |
| `2026-12-30`（缺陷回环 `12-31`） [12302302-kid-literacy-app-known-to-pending](../12302302-kid-literacy-app-known-to-pending/需求.md) | `kid-literacy-app` / `shared` / `evaluate-reading` / `generate-literacy-phonetics` | 已认识字支持「待认识」转入：卡片 2×2 扁平按钮与暖橙 `#FF8A2B` 入口、独立 `MoveRecognizedToPendingDialog`（仅回填当前 `recognized_characters` 词句、按需 DeepSeek 全量覆盖）、原子转入并排待认识队首、首页待认识快照方案 A 手动零进度刷新、本机已认识快照零完成不误锁 `preserveOrder` | `20261230_recognized_to_pending.sql`（`_verify.sql`、`_concurrency.sql`）；`evaluate-reading-web-20261231-recognized-to-pending.zip`、`generate-literacy-phonetics-20261231-recognized-to-pending.zip` |
| `2026-12-25` [12250922-parent-app-calendar-task-sort](../12250922-parent-app-calendar-task-sort/需求.md) | `parent-app` | 日历视图选中日接入「排序」按钮与同孩子当日拖动排序（仅今天及未来且至少一孩 ≥ 2 条任务可用） | 复用 `20261224_task_sort_order.sql` |
| `2026-12-24` [12242123-parent-app-task-flat-sort](../12242123-parent-app-task-flat-sort/需求.md) | `parent-app` / `shared` | 首页与日历取消分类折叠改为按孩子平铺（分类作胶囊标签），首页新增拖动排序并经 `reorder_tasks` 持久化 | `20261224_task_sort_order.sql` |
| `2026-12-24` [12242123-kid-task-app-task-sort](../12242123-kid-task-app-task-sort/需求.md) | `kid-task-app` | 首页/日历/未来计划同日任务按 `sortOrder` 升序同步家长端排序，移除任务端本地拖动排序与存储 | 复用 `20261224_task_sort_order.sql` |
| `2026-12-24` [12241410-kid-literacy-app-zootopia-victory-celebration](../12241410-kid-literacy-app-zootopia-victory-celebration/需求.md) | `kid-literacy-app` | 新增全任务同源完成判定与全屏「疯狂动物城胜利结算庆典」动画/音效及回看入口 | 无新增迁移 |
| `2026-12-22` [12221701-kid-task-app-description-three-lines](../12221701-kid-task-app-description-three-lines/需求.md) | `kid-task-app` | 首页与日历待办卡片支持最多 3 行每日描述展示，移除按条数缩小卡片高度逻辑 | 无新增迁移 |
| `2026-12-21` [12212303-kid-literacy-app-char-word-context-point-read](../12212303-kid-literacy-app-char-word-context-point-read/需求.md) | `kid-literacy-app` / `evaluate-reading` | 单字点读结合首个有效词拼读为 `“XX的X”` 并通过局部 SSML 锁定末尾读音（缓存 `qwen-v3`） | `evaluate-reading-web-20261221-char-word-context-tts.zip` |
| `2026-12-21` [12212052-kid-literacy-app-polyphone-and-two-words](../12212052-kid-literacy-app-polyphone-and-two-words/需求.md) | `kid-literacy-app` | 词句上限收敛为最多 2 个非空词，单字点读锁定单音 | — |
| `2026-12-21` [12212038-parent-app-pomodoro-music](../12212038-parent-app-pomodoro-music/需求.md) & [12212038-kid-task-app-pomodoro-music](../12212038-kid-task-app-pomodoro-music/需求.md) | `parent-app` / `kid-task-app` / `shared` | 家长端按孩子配置/上传番茄钟提醒音乐，任务端校验缓存并离线循环播放 | `20261221_pomodoro_alert_music.sql` |
| `2026-12-21` [12212018-kid-task-app-manual-refresh](../12212018-kid-task-app-manual-refresh/需求.md) | `kid-task-app` | 顶栏新增手动刷新按钮并发刷新任务、总积分、分类与番茄统计 | 无新增迁移 |
| `2026-12-20` [12200038-parent-app-ui-refactor](../12200038-parent-app-ui-refactor/需求.md) | `parent-app` | 重构家长端柠檬琥珀主题、「今日/日历」切换及「我的」高频瓷片布局 | 无新增迁移 |
| `2026-12-19` [12192229-kid-task-app-qwen-tts](../12192229-kid-task-app-qwen-tts/需求.md) | `kid-task-app` / `evaluate-reading` | 任务朗读接入百炼 `qwen-audio-3.1-tts-flash` 与 20MB LRU 缓存、静默预取及系统 TTS 兜底 | `evaluate-reading` (`synthesize_task_audio`) |
| `2026-12-19` [12191543-kid-task-app-home-ui-redesign](../12191543-kid-task-app-home-ui-redesign/需求.md) & [12191200-kid-task-app-simplify](../12191200-kid-task-app-simplify/需求.md) | `kid-task-app` | 精简为任务/日历/计划/番茄钟，重构极简横屏一屏任务板、常驻番茄钟与飞星礼花动效 | 无新增迁移 |
| `2026-12-19` [12191437-parent-app-remove-monitor-badges](../12191437-parent-app-remove-monitor-badges/需求.md) | `parent-app` | 移除家长端部分监控/勋章旧入口调整 | — |
| `2026-12-18` [12182317-kid-literacy-app-qwen-tts-point-read](../12182317-kid-literacy-app-qwen-tts-point-read/需求.md) & [12190042-kid-literacy-app-stage-ux-and-auto-listen](../12190042-kid-literacy-app-stage-ux-and-auto-listen/需求.md) | `kid-literacy-app` / `evaluate-reading` | 点读切换为百炼 TTS 实时合成+本地缓存（清理旧异步 TTS 链路），优化闯关舞台自动开麦与 ZPD 警徽 | `20261218_cleanup_literacy_tts_assets.sql` |
| `2026-12-18` [12181052-parent-app-reward-link-import](../12181052-parent-app-reward-link-import/需求.md) ~ [12182048-kid-reward-app-redemption-image-display](../12182048-kid-reward-app-redemption-image-display/需求.md) | `parent-app` / `kid-reward-app` / `shared` | 奖励商品链接录入与孩子端前置普通奖励+大图预览、奖励软删除、兑换图片快照与防误删保护 | `20261218_reward_product_links.sql`、`20261218_reward_soft_delete.sql`、`20261218_redemption_image_snapshot.sql` |
| `2026-12-18` [12180029-kid-literacy-app-zootopia-ui-redesign](../12180029-kid-literacy-app-zootopia-ui-redesign/需求.md) & [12180121-kid-literacy-app-loading-ui-redesign](../12180121-kid-literacy-app-loading-ui-redesign/需求.md) | `kid-literacy-app` | 疯狂动物城主题 UI 与左右分栏无弹窗今日认字重设计 | — |
| `2026-12-15~17` [12152355-kid-literacy-app-reading-eval-rebuild](../12152355-kid-literacy-app-reading-eval-rebuild/需求.md) ~ [12172028-kid-literacy-app-reading-tuning](../12172028-kid-literacy-app-reading-tuning/需求.md) | `kid-literacy-app` / `evaluate-reading` | 评测主链路重构为 `qwen3.5-omni-flash`（`anchored-audit-v1`）与前端闯关交互重设计 | `evaluate-reading` |
| `2026-12-16` [12162258-kid-reward-app-ui-redesign](../12162258-kid-reward-app-ui-redesign/需求.md) | `kid-reward-app` | 星星银行 UI 视觉与交互全面升级 | — |
| `2026-12-08` [12081410-parent-app-star-management](../12081410-parent-app-star-management/需求.md) / [12081458-kid-reward-app-standalone-star-bank](../12081458-kid-reward-app-standalone-star-bank/需求.md) / [12081616-kid-task-app-remove-reward-and-negative-points](../12081616-kid-task-app-remove-reward-and-negative-points/需求.md) | `parent-app` / `kid-reward-app` / `kid-task-app` / `shared` | 独立「星星银行」应用拆分、任务端剥离奖励与成长、家长手工调星与负余额体系 | `20261208_parent_star_management.sql` |
| `2026-12-06` [12062035-kid-literacy-app-recognized-date-and-refresh](../12062035-kid-literacy-app-recognized-date-and-refresh/需求.md) | `kid-literacy-app` / `evaluate-reading` | 支持指定前 1～7 天或今天作为已认识收录日期并优化首页刷新锁定规则 | `20261206_recognized_character_custom_date.sql` |
| `2026-12-04` [12042041-parent-app-literacy-group-size](../12042041-parent-app-literacy-group-size/需求.md) & [12042041-kid-literacy-app-dynamic-group-size](../12042041-kid-literacy-app-dynamic-group-size/需求.md) | `parent-app` / `kid-literacy-app` / `shared` | 认字每日每组字数可配置（1～99，严格次日生效） | `20261204_literacy_group_size_setting.sql` |

---

## 早期需求归档索引（2026-09 ~ 2026-11）

完整过程文档保留在 `docs/` 下各目录，主要涵盖以下里程碑：

- **2026-11**：认字读音次数与字评分调优（`11192056-*`、`20261110-*`）、任务端番茄钟与暂停优化（`20261111-*`）、会话恢复与分类容错（`20261112-*`、`20261113-*`）、家长端诊断阈值与已兑换愿望移除（`20261110-*`、`20261111-*`）。
- **2026-10**：家长端本地环境认证与业务迁移（`20261022-*`、`20261029-*`、`20261030-*`）、认字诊断日志与花园主题 UI（`20261013~1019-*`）、每日任务描述与分类包勾选（`20261008~1010-*`）、奖励图片上传与成长勋章进度（`20261004~1005-*`）。
- **2026-09**：真实奖励与兑换体系重构（`20260930-*`）、柠檬任务页与日历重构（`20260922-*`）、柠檬视频创建封面与缓存（`20260921-*`）、认字家长通过记录审计（`20260921-*`）。
