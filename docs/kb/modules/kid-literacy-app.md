# `:kid-literacy-app`：柠檬认字

## 职责

横屏平板端独立认字应用，通过共享 `task` 绑定码恢复孩子登录态，提供疯狂动物城主题今日认字闯关、千问语音评测、百炼点读、智能添加、求助字收录、字库维护与全任务通关胜利结算。UI 详细验收规范见 [kid-literacy-ui.md](kid-literacy-ui.md)。

## 源码入口

| 目标 | 入口文件（`kid-literacy-app/src/main/java/com/lemonkids/kidliteracy/`） |
| --- | --- |
| 应用与主交互舞台 | `MainActivity.kt`、`LemonLiteracyApp.kt` |
| 今日认字 / 全任务完成判定 | `feature/home/LiteracyHomeViewModel.kt`、`DailyMissionCompletion.kt` |
| 朗读评测与点读控制 | `ReadingEvaluationViewModel`、`AudioCaptureController`、`ScfKeepAliveController` |
| 待认识 / 字库 | `feature/pending/PendingCharactersViewModel.kt`、`feature/library/LibraryViewModel.kt` |
| 动物城 UI 与胜利庆典 | `ui/theme/LiteracyTheme.kt`、`ui/components/ZootopiaArt.kt`、`GardenComponents.kt`、`ZootopiaVictoryCelebration.kt`、`ZootopiaVictoryFeedback.kt` |

## 工程与学习规则

- **密钥与权限**：评测、点读合成、DeepSeek 生成与诊断上报均走腾讯云 SCF `evaluate-reading`（见 [cloud-and-ops.md](../cloud-and-ops.md)），APK 不保存任何长期密钥；需 `RECORD_AUDIO` 权限。
- **会话恢复**：凭证不可用时由 `SessionRecoveryCoordinator` 通知根层弹出不可关闭恢复弹层，覆盖朗读/智能添加等所有弹层，支持刷新或本机 `task` 绑定码静默恢复。
- **每日分组与快照**：
  - 首页最多 `1` 组待认识（跨 Pad 共享当日快照）+ 最多 `3` 组已认识（按 `recognized_at` 从近到远）。每组字数 `N`（`1~99`，默认 `6`）由家长端次日生效配置提供，加载首页时并发直查服务端、不缓存，失败静默兜底 `6`。
  - 已认识 3 组按“孩子 + 北京日期”在本机持久化当日分组快照；刷新前并发合并云端进度，3 组均无整字读完时重分组，任一组已有整字读完时锁定当天 3 组不变。
- **采音与评测主链路（`blind_llm`）**：
  - `AudioRecord`（`MIC`、16kHz/16bit 单声道）接入端侧 `SpeechEndDetector`：手动点读跳过前 `120ms` 防触屏震动；连续静音达 `650ms`（字）/ `800ms`（词）/ `1200ms`（句）自动送评，未开口超 `10s` 超时结束（上限 `12s/14s/20s`）；裁掉最后 `60ms` 敲屏帧及本地 `-38 dBFS / 120ms` 静音拦截（保留 `180ms` 气口）。
  - 云端 `evaluate_reading_audio` 调用 `qwen3.5-omni-flash` 无锚定盲听（`blind-fuzzy-v2`）+ 确定性拼音裁决：放行平翘舌、前后鼻音、轻声与儿化音；单字放行多音字全部合法读音；云端异常返回 `RETRY_NEUTRAL` 重试且不扣星不标红。
  - 端侧 `ScfKeepAliveController` 负责前台 `30min` 滑动预热保活（`ON_START` 预热、空闲 `3.5min` 补发 `GET /health`，`ON_STOP` 暂停）。
- **学习门槛与通关结算**：
  - 待认识：主字 `2` 遍、前 `2` 非空词各 `1` 遍、句 `1` 遍；已认识：主字 `1` 遍、前 `2` 非空词各 `1` 遍（不再连读拼接；老数据第 3 词不展示不练习）。
  - 仅在 `missionKey` 从未完成真实跃迁至全部完成时自动弹出全屏「疯狂动物城胜利结算庆典」并立即停音停麦。
- **点读、求助与存库**：
  - 百炼 TTS 优先，失败回退系统 TTS；单字（`character`）有有效词时拼读第 1 词为 `“XX的X”` + 部分 SSML 锁定尾字读音（缓存 `qwen-v3`，词/句 `qwen-v1`）。
  - 仅当被长按汉字存在于 `known_characters` 时写入求助；求助收录与智能添加「添加到已认识」均支持选今天或前 `1~7` 天，历史日期同步落根任务 `learned_at`。
  - 已认识字「存库」同步写 `known_characters` 并物理移除复习记录；`child_literacy_learning_items` 已废弃禁用。
- **`legacy_soe` 回退与音素资产边界**：
  - 服务端切至 `READING_EVAL_MODE=legacy_soe` 时，端侧回退旧 `CharacterStudyDialog`，主字走 `TEXT_MODE=0`，词句经 `prepare_evaluation` 读取 `literacy_phonetic_assets`（`ready` 态 `TEXT_MODE=1` `wordList`，轻声存 `null` 且不启用声调判定）。

## 验证命令

```bash
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :kid-literacy-app:assembleDebug :kid-literacy-app:lintDebug :kid-literacy-app:testDebugUnitTest
```
