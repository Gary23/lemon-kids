# `:kid-literacy-app`：柠檬认字

## 模块概览

Compose 平板端孩子应用。模块依赖 `:shared`、Hilt 和 Supabase，通过共享绑定码恢复孩子登录态；评测与智能生成均经云函数调用，APK 不保存腾讯或 DeepSeek 长期密钥。

当前业务行为的唯一正式来源是 [学习与数据规则](docs/LEARNING-RULES.md)。页面布局、状态和交互验收见 [UI 规范](docs/UI-SPEC.md)。
词句指定读音的协议、数据规则与运维验收见 [音素资产文档](docs/phonetic-assets/README.md)。

## AI 定位入口

- 启动：`MainActivity.kt` → `LemonLiteracyApp()`。
- 首页分组、单字学习弹层与朗读交互：`LemonLiteracyApp.kt`。
- 首页任务与已认识字加载：`feature/home/LiteracyHomeViewModel.kt`。
- 待认识字全量展示：`feature/pending/PendingCharactersViewModel.kt`。
- 字库状态与加载逻辑：`feature/library/LibraryViewModel.kt`。
- 字库查询接口：`shared` 模块的 `KnownCharacterRepository` / `SupabaseKnownCharacterRepository`。
- 主题与颜色：`ui/theme/LiteracyTheme.kt`。
- 当前学习、点读和数据流转规则：[LEARNING-RULES.md](docs/LEARNING-RULES.md)。
- 详细页面/验收状态：[UI-SPEC.md](docs/UI-SPEC.md)。
- 词句音素资产：[概览](docs/phonetic-assets/README.md)、[设计](docs/phonetic-assets/design.md)、[部署与验收](docs/phonetic-assets/operations.md)。
- 评测接口、凭证与部署：[认字口语评测云函数](../cloud-functions/evaluate-reading/README.md)。
- 预生成点读音频的运行与部署说明：[认字教学音频生成云函数](../cloud-functions/generate-literacy-audio/README.md)。

## 技术边界

字库已通过 `LibraryViewModel` 接入 Repository；认字首页通过 `LiteracyHomeViewModel` 读取真实任务，待认识字排在已认识字之前，点击单字打开统一学习弹层：待认识字练习字、词、句，已认识字复习只练字、词。首页每组字数由家长端按孩子设置（1～99，默认 6，次日生效）：每次加载并发向服务端查询当日生效值后再生成分组，不做本地缓存、不加额外短超时，查询失败静默兜底默认 6 且不阻断页面；首页“刷新”按钮加载期间禁用并显示旋转动画，尺寸稳定。刷新不影响待认识组；已认识 3 组按“孩子 + 北京日期”在本机持久化当天分组快照，刷新前并发合并云端进度，3 组均无整字读完时按最新日期重分组，任一分组已有整字读完时锁定当天分组不变（不弹多余提示）。评测请求由 `ReadingEvaluationViewModel` 调用腾讯 SCF `evaluate-reading`：主链路在端侧由 `AudioCaptureController`（`MIC` 音源）完成采音、实时音量回调、本地静音拦截与首尾裁剪后上传短 WAV 至 `evaluate_reading_audio` 由云端 `qwen3.5-omni-flash`（`anchored-audit-v1`）统一裁决，主字每次独立读 1 遍得 1 星；端侧 `ScfKeepAliveController` 负责前台活跃态 30 分钟滑动预热保活。云端保留 `READING_EVAL_MODE=legacy_soe` 回退开关，APK 不保存任何长期密钥。`RECORD_AUDIO`、拒绝授权态与取消录音逻辑已接入。

## 横屏疯狂动物城界面

应用支持两个横屏方向。全站统一使用疯狂动物城 3D 全景背景（`res/drawable-nodpi/zootopia_city_bg.jpg`）与高通透半透明毛玻璃卡片（移除半透明 `Surface` 硬件阴影 `shadowElevation = 0.dp` 避免外圈脏暗边）。页面按安全区可用宽度调整主要内容：1000dp 及以下保持标准尺寸，更宽时按宽度适度放大，倍率最高 1.35；背景铺满窗口，纵向内容可滚动。

- **统一首页（`HomeHubScreen`，取消底部「认字 / 我的」切换栏）**：顶部左侧为孩子头像（兜底 3D 朱迪头像）、应用标题与欢迎语，右侧为累计识字胶囊（仅在当前孩子已有本地字库缓存时显示，点击进字库）和最小化独立「+ 智能添加识字」入口；中部为通栏醒目主入口卡（不展示具体汉字），含今日巡逻进度条、3D 朱迪&尼克透明立绘与「去认字 →」按钮，点击进入「今日认字」页（当当日全部任务组完整认完时，主卡切为全城结案绿色/金橙态并展示「🏆 荣耀结案 · 再看庆典动画 ✨」回看入口）；底部为 5 个高通透毛玻璃副入口（已认识的字 / 待认识的字 / 字库 / 帮助过的内容 / 通过记录），分别配牛警长、羊副市长、豹警官、闪电、狮市长 3D 圆形肖像且不显示角色名牌。
- **今日认字（`TodayReadingScreen`，左右分栏无弹窗）**：默认千问评测模式下取消朗读弹窗，宽屏采用左右分栏（窄窗 `< 640dp` 降级为上下布局）。左侧栏（`290dp * scale`）顶部提供「← 首页」与金色进度刷新胶囊（加载中禁用并显示旋转指示），当日全部任务组认完后其下方展示「🏆 全部认完！回看结案庆典 ✨」回看按钮；下方按每组 4 列两行（4×2，支持超过 8 字自然折行）展示全部分组，`30.sp` 大字格纯颜色区分待认识（暖金橙）与已认识（清透天蓝），已读完字格呈绿色，当前选中字格呈亮蓝色。右侧整屏满高直接内嵌 `FocusedReadingStagePanel` 单层闯关朗读舞台：顶栏单行展示可随时自由切换的加大步骤胶囊（`主字 / 词 / 句子`）与右上角还原版 **ZPD 黄金警徽**（`46.dp`，带旋转弹跳与金色光环点亮动画）；其下方靠上展示焦点白卡（主字 `80.sp` / 词语 `80.sp` / 句子 `44.sp`），白卡正下方居中展示放大版 **朱迪胡萝卜录音笔**（录音时切为实时声波），下方为 1.5 倍放大的 3D 朱迪&尼克与 ZPD 伴读搭档对话气泡；底部三段控制栏随时支持点击 `下一项 →`（或 `完成 ✓`），整字全部达标切换至下个未完成字时自动进入聆听录音；若当日全部任务组均已完成，则停止自动开麦并触发全屏「疯狂动物城胜利结算庆典」（含 4 大巡逻区点亮、荣耀结案印章、礼花、点击彩蛋与纯客户端 PCM 离线合成音效）。`READING_EVAL_MODE=legacy_soe` 回退模式仍兼容旧 `CharacterStudyDialog`。
- **5 个内部子页与智能添加弹层**：已认识的字、待认识的字、字库、帮助过的内容和通过记录均由首页副入口进入并返回首页，统一采用宽幅（最大 `980dp * scale`）高通透玻璃卡片与对应角色 3D 页头头像；已认识的字保留「查看」「置顶」「存库」，字库保留搜索、「更新字库」「导出字库」及「开始序号 / 结束序号」，智能添加识字弹窗（`GardenDialogFrame`）采用 3D 朱迪头像 + 爪印水印 + 显式白底深字输入框 + 暖金汉字徽章词句预览卡，允许用空格、换行、顿号和逗号分隔输入汉字，去重后最多 12 字；详细页面规则见 [UI 规范](docs/UI-SPEC.md) 和 [学习与数据规则](docs/LEARNING-RULES.md)。

展示组件位于 `ui/components/`（含 `ZootopiaArt.kt`、`GardenComponents.kt`、`ZootopiaVictoryCelebration.kt`、`ZootopiaVictoryFeedback.kt`），全任务同源完成判定位于 `feature/home/DailyMissionCompletion.kt`，主题位于 `ui/theme/`，运行时主题素材位于 `res/drawable-nodpi/zootopia_*`。本次 UI 重构与胜利结算沿用真实数据、共享认证及既有学习规则，不新增数据库迁移或云函数部署前提。交付过程见 [疯狂动物城 UI 重构](../docs/12180029-kid-literacy-app-zootopia-ui-redesign/执行.md) 与 [胜利结算动画](../docs/12241410-kid-literacy-app-zootopia-victory-celebration/执行.md)。

## 帮助过的内容

“我的 → 帮助过的内容”按目标字聚合展示记录，不显示原词句；同一汉字的多条记录只显示一张卡片，日期取组内最新。可将目标字加入“已认识的字”：已认识时提示无需重复添加；仅在字库中仍可编辑收录。弹层优先读取当前孩子该字的历史词句，没有完整内容时请求 DeepSeek，并可选择今天或前 1～7 天作为收录日期（同智能添加的“添加到已认识”入口，禁止未来日期）；成功后按所选日期收录并清理该字全部关联帮助记录。“删除”同样清理该字全部关联记录，逐条执行，失败记录保留并可重试。无法定位目标字的记录以占位卡展示，可删除但不能收录；本页不提供 TXT 下载。此流程依赖 `evaluate-reading` 的 `check_helped_character`、`preview_helped_character`、`save_helped_character` 接口及 `supabase/sql/20261009_helped_character_recognized_content.sql`、`20261206_recognized_character_custom_date.sql` 迁移。

## 登录会话恢复

启动或业务请求发现 Supabase 登录凭证不可用时，`SessionRecoveryCoordinator` 通知 `LemonLiteracyApp` 根层显示不可关闭的恢复弹层，覆盖朗读、智能添加识字等所有业务弹层，避免继续提交受保护请求。孩子可先“重试刷新”；仍失败时，可用本机已保存且已验证的 `task` 绑定码静默换取新会话。恢复成功后自动关闭弹层；没有可用绑定码时保留失败提示，需重新进入应用按绑定流程处理。

## 字库数据约定

字库读取当前已登录孩子的 `uid`，查询 `public.known_characters`：

| 字段 | 用途 |
|---|---|
| `user_id` | 孩子的 Supabase Auth UUID |
| `character` | 单个已认识汉字；与 `user_id` 组成唯一键，避免同一孩子重复入库 |
| `learned_at` | 收录时间，查询按 `learned_at`、`character` 升序；客户端更新及缓存加载时会按 `character` 去重 |

进入字库只读取当前孩子的本地缓存；没有缓存时不自动联网。点击“更新字库”才按每批 100 字查询全部数据，去重后覆盖本地缓存，失败保留旧数据并允许重试。搜索仅过滤当前缓存，没有“加载更多”；加载、未缓存、空数据、无搜索结果和更新失败均有真实状态提示。

“导出字库”按完整缓存顺序导出，不受搜索影响，不额外联网。序号从 1 开始且包含首尾，结束必须大于开始；开始越界报错，结束越界截断到最后一个字。汉字以顿号分隔，通过系统文件保存窗口写为 UTF-8 文本。

## 验证

```bash
./gradlew :kid-literacy-app:assembleDebug :kid-literacy-app:lintDebug :kid-literacy-app:testDebugUnitTest
```
