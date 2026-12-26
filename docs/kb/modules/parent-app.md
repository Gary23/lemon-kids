# `:parent-app`：家长端

## 职责

家长登录/注册并创建家庭，管理孩子、任务模板/分类包与排序、心愿奖励与星星、专项勋章进度、认字诊断与参数设置、番茄钟提醒音乐、远程闹钟、使用监管及绑定码。跨端业务规则见 [domain-rules.md](../domain-rules.md)。

## 源码入口

| 目标 | 入口文件（`parent-app/src/main/java/com/lemonkids/parent/`） |
| --- | --- |
| 应用与启动页 | `LemonParentsApp.kt`、`MainActivity.kt` |
| 认证 / 家庭创建 | `feature/auth/` |
| 主题配色与语义色 | `ui/theme/ParentTheme.kt`（柠檬琥珀主色、柔白画布、状态语义色） |
| 路由 | `navigation/ParentNavGraph.kt`（未登录 `login`/`register`/`create_family`；主 Tab：`tasks`、`alarm`、`monitor`、`profile`） |
| 任务与日历排序 | `feature/tasks/TasksScreen.kt`、`TaskEditScreen.kt`、`CalendarView.kt`、`TaskListItem.kt`、`TaskDragSortHelper.kt`、`TaskSortComponents.kt`、`TaskCompletionNotifier.kt` |
| 远程闹钟 | `feature/alarm/AlarmScreen.kt`、`AlarmViewModel.kt` |
| 任务库 / 勋章 / 诊断 / 设置 / 奖励 / 星星 | `feature/profile/`（`TaskTemplateManageScreen.kt`、`BadgeProgressScreen.kt`、`BadgeLevelDetails.kt`、`ReadingDiagnosticScreen.kt`、`ReadingDiagnosticGuide.kt`、`ParameterSettingsScreen.kt`、`RewardManageScreen.kt`、`StarManageScreen.kt` 等） |
| 使用监管 | `feature/monitor/MonitorScreen.kt`、`MonitorViewModel.kt` |

## 工程约束

- **模块依赖**：业务读写统一经 `:shared` Repository / RPC；按 `family_id` 隔离，不得绕过 RLS 或自行生成孩子凭据。
- **路由边界**：`alarm` 为独立主 Tab，不能合并进 `monitor`；应用运行时收到新完成任务显示系统通知（离线推送未接入）。
- **加载恢复**：管理页加载失败时保留既有界面并提示重试，绝不将失败伪装为空数据；页面退出或重试需取消对应加载协程。
- **本地调试包**：`-PlocalSupabase=true` 构建 `.local` 测试包（默认端口 `54421`，支持在未提交 `local.properties` 配置 `localSupabaseUrl` / `localSupabaseAnonKey` 或环境变量，见 [architecture.md](../architecture.md)）。

## 验证命令

```bash
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :parent-app:assembleDebug :parent-app:testDebugUnitTest
```
