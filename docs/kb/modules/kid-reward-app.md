# `:kid-reward-app`：星星银行（独立孩子奖励端）

## 职责

独立儿童端奖励兑换应用（包名 `com.lemonkids.kidreward`），锁定横屏平板布局，复用 `task` 绑定码登录，承担真实星星余额、大/小心愿橱窗、幂等兑换、兑换袋使用与取消退星。跨端业务规则见 [domain-rules.md](../domain-rules.md)。

## 源码入口

| 目标 | 入口文件（`kid-reward-app/src/main/java/com/lemonkids/kidreward/`） |
| --- | --- |
| 应用与 Hilt | `StarBankApp.kt`、`MainActivity.kt`、`di/StarBankModule.kt` |
| 顶层路由与会话恢复 | `navigation/StarBankNavGraph.kt`（含 `StarBankBindingCodeScreen`、`SessionRecoveryDialog`） |
| 奖励与兑换页面 | `feature/reward/RewardScreen.kt`、`RewardViewModel.kt` |
| 展示与负数规则 | `feature/reward/RewardDisplay.kt`、`RewardEligibility.kt`、`RewardDisplayFormat.kt` |
| `.local` 地址切换 | `feature/local/LocalServerScreen.kt`、`LocalRestartActivity.kt`、`LocalServerAddress.kt`、`LocalEnvironmentSwitch.kt` |
| 主题与组件 | `ui/theme/StarBankTheme.kt`（柔粉薰衣草配色）、`ui/components/StatusBadge.kt` |

## 工程约束

- **横屏与权限**：`MainActivity` 与 `:local_restart` 进程 `LocalRestartActivity` 均锁定 `screenOrientation="landscape"`；Manifest 仅声明 `INTERNET` 权限。
- **独立绑定隔离**：`:shared` 的 `ChildBindingStore` 使用 `reward_binding` 偏好按完整包名隔离 `com.lemonkids.kidreward` 与 `.local`；请求受独立 `RewardSessionGuard` 保护，与任务端隔离。
- **严禁透出商品链接**：无论目录是否带商品链接，孩子端严禁渲染价格、电商平台标签或购买/跳转链接。
- **唤醒重试与错误兜底**：`ON_RESUME` 对唤醒瞬断按 `600ms`、`1200ms` 退避重试最多 2 次；读取失败展示中文错误与重试入口，绝不伪装为 `0` 颗星或空奖励。

## 验证命令

```bash
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :shared:testDebugUnitTest :kid-reward-app:testDebugUnitTest :kid-reward-app:assembleDebug
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew -PlocalSupabase=true :kid-reward-app:assembleDebug
```
