# `:kid-monitor-app`：孩子设备监控端（柠檬闹钟管家）

## 职责

采集设备使用情况、执行应用限时拦截，并作为已绑定 Pad 的远程闹钟执行端（面向 Android Pad；使用 `AlarmManager.setAlarmClock` 保证进程被回收或 Doze 状态下准点响铃）。跨端规则见 [domain-rules.md](../domain-rules.md)。

## 源码入口

| 目标 | 入口文件（`kid-monitor-app/src/main/java/com/lemonkids/kidmonitor/`） |
| --- | --- |
| 启动调度 | `KidMonitorApp.kt` |
| 路由 | `navigation/KidMonitorNavGraph.kt` |
| 远程闹钟 | `alarm/`（`AlarmPresentationCoordinator.kt`、`AlarmOverlayController.kt`、`AlarmAudioController`、`RemoteAlarmApplier`、`RemoteAlarmSyncCoordinator`、`AlarmScheduler`、`AlarmReceiver`、`AlarmRingService`、`AlarmActivity`、`AlarmSyncWorker`） |
| 监控执行 | `monitor/LimitEnforcementService.kt`、`AppLimitAccessibilityService.kt`、`AppLimitEvaluator.kt` |
| 数据采集 / 保活 | `monitor/UsageCollectWorker.kt`、`KeepAliveWorker.kt`、`DeviceStatusWorker.kt`、`BootReceiver.kt` |
| 悬浮与拦截 UI | `UsageFloatingService.kt`、`LimitBlockActivity.kt` |
| 使用详情 | `feature/usage/` |

## 高风险工程约束

1. **启动调度**：`KidMonitorApp.onCreate` 会调度 Worker、上报启动状态并启动限制服务，改动需防重复调度与后台启动限制；恢复会话前须先初始化 Auth 再初始化 PostgREST。
2. **关键权限**：Manifest 中 `PACKAGE_USAGE_STATS`、悬浮窗、前台服务、无障碍服务、开机广播及 Android 12+ 精确闹钟权限均为功能前提。
3. **设备绑定**：使用 `type = "monitor"`，对应一设备一绑定语义（重绑确认归共享 `BindingCodeScreen`）；家长端只可向当前孩子已绑定的 `target_device_id` 下发闹钟。
4. **限时与闹钟隔离**：限时决策必须经 `AppLimitEvaluator`；不得用 `LimitEnforcementService` 充当闹钟计时器。准点触发必须经 `AlarmScheduler`（`setAlarmClock`），云端下发唯一入口为 `RemoteAlarmApplier`（先落 Room `device_alarms` 与 device-protected storage，再按 `revision` 幂等登记）。
5. **闹钟音频与离线路径**：`AlarmReceiver` 到点路径**严禁联网**；音频仅在 `RemoteAlarmSyncCoordinator` 联网同步期校验下载。`AlarmAudioController` 优先播本地已验证音乐缓存，缺失/损坏回退内置 `gentle_bell_v1` / `seaside_sunrise_v1`；背景音乐固定以原设定 3 倍响度与 TTS 共用 `USAGE_ALARM` 焦点。

## 远程闹钟云端协议与故障策略

- **数据表**（迁移见 `20260906_remote_alarms.sql`、`20260907_alarm_time_range.sql`、`20260914_alarm_*.sql`、`20260915_alarm_*_rls_fix.sql`）：
  - `alarms`（含 `revision`、`trigger_at`/`end_at`、时区、目标设备 `target_device_id`）
  - `alarm_deliveries`（`deployed`/`exact_alarm_denied`/`notification_denied`/`full_screen_denied`/`missed_offline` 等回执）
  - `alarm_events`（不可变审计事件）
- **下发一致性**：家长端写入并递增 `revision` → 触发器重置 `alarm_deliveries` 为 `pending` → Pad 在启动/开机/解锁及有网每 `15min` `AlarmSyncWorker` 对账（正式路径为轮询，Realtime 不作唯一投递）；`TIMESTAMPTZ` `+00:00` 须规范化为 `Z`。单次最长响铃 `5` 分钟。
- **权限降级**：Android 12+ 未授精确闹钟不登记并上报 `exact_alarm_denied`；13+ 禁通知仍尝试响铃并上报 `notification_denied`；14+ 关全屏资格改为高优先级点击通知并上报 `full_screen_denied`。

## 验证命令与 Debug 触发器

```bash
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :kid-monitor-app:assembleDebug
```

构建成功不等于闹钟/监控可用，须在 API 26/31/33/34+ 真机验证授权、熄屏/Doze、进程回收与开机恢复。仅 Debug APK 包含 `DebugAlarmReceiver`（HUAWEI BZT3-AL00 等限制冷启动设备需先打开一次监控端）：

```bash
adb shell am broadcast -a com.lemonkids.kidmonitor.debug.TRIGGER_ALARM \
  -n com.lemonkids.kidmonitor/.debug.DebugAlarmReceiver \
  --es alarm_id debug-overlay --el revision 1 \
  --es title '作业时间' --es message '请开始完成数学作业' \
  --es background_music_id gentle_bell_v1 --ez voice_enabled true \
  --es voice_text '作业时间。请开始完成数学作业'

adb shell am broadcast -a com.lemonkids.kidmonitor.debug.STOP_ALARM \
  -n com.lemonkids.kidmonitor/.debug.DebugAlarmReceiver \
  --es alarm_id debug-overlay --el revision 1
```
