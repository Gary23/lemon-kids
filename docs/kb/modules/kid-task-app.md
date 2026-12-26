# `:kid-task-app`：柠檬任务（孩子任务端）

## 职责

横屏平板应用，供孩子查看/完成今日任务、查看任务日历、只读浏览未来计划、使用番茄钟及语音朗读。奖励兑换已拆至 `:kid-reward-app`；跨端业务规则见 [domain-rules.md](../domain-rules.md)。

## 源码入口

| 目标 | 入口文件（`kid-task-app/src/main/java/com/lemonkids/kidtask/`） |
| --- | --- |
| 应用与 Hilt | `KidTaskApp.kt`、`MainActivity.kt`（锁定横屏） |
| 顶层路由与壳层 | `navigation/KidTaskNavGraph.kt`、`ui/components/KidTaskShellComponents.kt` |
| 今日任务与特效 | `feature/home/HomeScreen.kt`、`HomeDashboard.kt`、`HomeViewModel.kt`、`HomeFxOverlay.kt`、`HomeTaskLayout.kt` |
| 任务日历 | `feature/calendar/CalendarScreen.kt`、`CalendarViewModel.kt` |
| 未来计划 | `feature/plan/PlanScreen.kt` |
| 番茄钟 | `feature/pomodoro/PomodoroSidePanel.kt`、`PomodoroHost.kt`、`PomodoroManager.kt`、`PomodoroTimerService.kt`、`PomodoroMusicCache.kt`、`PomodoroLocalStore.kt` |
| 语音朗读 | `util/KidTtsManager.kt`、`TaskTtsTextFormatter.kt`、`TaskTtsAudioCache.kt`、`TaskTtsRemoteDataSource.kt`、`TaskAudioPlayer.kt`、`di/KidTtsEntryPoint.kt` |

## 工程约束

- **绑定与会话守护**：传递 `type = "task"` 与 `ANDROID_ID`；核心读写受 `:shared` 的 `TaskSessionGuard` 保护，失效时由根层不可关闭恢复弹层以本机绑定码静默恢复，超时或未知响应绝不重放写请求。
- **后台恢复与容错**：`ON_RESUME` 统一触发 8 秒限时会话检查；首页分类读取失败或超时仅顶部提示与 `15s/30s/60s` 退避重试，不阻断任务打卡。
- **权限与进程**：仅申请 `POST_NOTIFICATIONS`（用于番茄钟前台服务与到点提醒）；不声明 `RECORD_AUDIO`、桌面小部件或任务截止本地通知。
- **纯内存番茄计时**：进行中倒计时不写本机快照、退出即结束；已完成计数按 `Asia/Shanghai` 日期归属并以 `(child_id, session_id)` 幂等上报，未同步记录本机暂存且不伪装为 `0`。
- **任务朗读缓存**：优先调用 `evaluate-reading` `synthesize_task_audio`（`judy` 音色、`rate=0.9`、`200` 字截断），命中 `cacheDir/task-tts-mp3` 20MB LRU 缓存可离线秒播，并发度 `2` 静默预取，异常时回退系统 TTS。
- **本地调试包**：`kid-task-app/scripts/build-local-debug.sh --url http://<IP>:54421` 先跑单测再生成 `com.lemonkids.kidtask.local`。
- **UI 参照顺序**：UI 修改优先通过 Stitch MCP 获取目标屏幕实际截图和 HTML，缺失部分再参考本地 `ui/` 目录。

## 验证命令

```bash
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :kid-task-app:assembleDebug :kid-task-app:testDebugUnitTest
```
