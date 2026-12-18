# `:kid-reward-app`：星星银行（独立孩子奖励端）

## 当前职责

独立的儿童端奖励兑换应用「星星银行」（包名 `com.lemonkids.kidreward`），锁定横屏平板布局，复用儿童 `task` 绑定码登录，完整承接真实星星余额、本月累计净值、大/小心愿展示、幂等兑换、使用与取消退星能力。模块依赖 `:shared`，不在应用层复制底层 Supabase 访问实现。

## AI 定位入口

| 目标 | 入口文件 |
| --- | --- |
| 应用与 Hilt | `StarBankApp.kt`、`MainActivity.kt`、`di/StarBankModule.kt` |
| 顶层路由与会话恢复弹层 | `navigation/StarBankNavGraph.kt`（含 `StarBankBindingCodeScreen`、`SessionRecoveryDialog`） |
| 奖励兑换页面与状态管理 | `feature/reward/RewardScreen.kt`、`RewardViewModel.kt` |
| 展示与资格/负数规则 | `feature/reward/RewardDisplay.kt`、`RewardEligibility.kt`、`RewardDisplayFormat.kt` |
| `.local` 本地服务地址切换 | `feature/local/LocalServerScreen.kt`、`LocalRestartActivity.kt`、`LocalServerAddress.kt`、`LocalEnvironmentSwitch.kt` |
| 主题与组件 | `ui/theme/StarBankTheme.kt`（柔粉薰衣草配色）、`ui/components/StatusBadge.kt` |

## 关键规则与数据边界

- **横屏与权限**：`MainActivity` 与 `:local_restart` 进程 `LocalRestartActivity` 均锁定 `screenOrientation="landscape"`；清单仅声明 `INTERNET` 权限（不携带任务端录音、通知、闹钟、番茄钟前台服务或桌面小部件）。
- **认证与绑定码**：
  - 复用 `type = "task"` 儿童绑定码协议（与「柠檬任务」共用同一 6 位绑定码，关联同一孩子账号）；登录页采用 `StarBankBindingCodeScreen` 上下居中布局（欢迎引导在上、6 位分段绑定码输入在下）；
  - `:shared` 的 `ChildBindingStore` 与 `AuthViewModel` 使用独立偏好 `reward_binding` 精确识别 `com.lemonkids.kidreward` 与 `com.lemonkids.kidreward.local`，支持会话失效时以本机绑定码静默恢复；点击头栏「切换账号」二次确认后调用 `signOut()` 清除本机绑定码并返回 `reward_binding_code`。
- **奖励展示与业务规则**：
  - 顶部栏展示「星星银行」、孩子昵称胶囊（`childDisplayLabel` 兜底）、「刷新奖励」、「切换账号」及 `.local` 模式下的本地地址修改入口；底部双 Tab 主导航为「心愿橱窗」与「我的兑换袋」（不展示待使用数量角标）；
  - **心愿橱窗**：上半区宽屏双栏展示「可用零花星 + 本月累计星星（副标签「任务与家长调整」，依赖 `../supabase/sql/20261208_parent_star_management.sql`）」丝滑钱包卡与右侧「大心愿」卡片（本人存在有效兑换、家庭一次性名额占用或未配置时展示「暂无进行中的大心愿」提示卡，保持双栏比例）；下半区为自适应 1～4 列小心愿网格，图片保持 `4:3` 比例并展示已有/目标星星进度条。兼容并存手动普通奖励（无商品链接）与家长端录入的商品链接奖励（依赖 `../supabase/sql/20261218_reward_product_links.sql`）：小心愿网格将手动普通奖励前置、商品链接奖励后置且组内维持原目录顺序；孩子端全程仅展示主图、名称与星星数，严禁展示价格、电商平台标签或任何购买/跳转链接；
  - **我的兑换袋**：独立页面，顶部设「待使用」与「历史记录」2 个页签，采用 `104.dp` 方形大图横卡展示；兑换使用幂等 `requestId`，提交中禁止并发操作；待使用记录支持「使用」（固定 `96.dp` 宽度按钮）或「取消兑换」退星；已使用、已取消及旧版兑换记录归入「历史记录」（旧版只读）。兑换袋卡片优先读取兑换记录保存的 `RewardRedemption.imagePath` 快照并按路径去重独立签名（兜底活跃目录 `Reward.imagePath`），确保家长删除、停用奖励或更换主图后，待使用与历史记录仍正常展示兑换当时的图片（更早未留存快照或已删图的记录维持默认礼物占位图标；依赖 `../supabase/sql/20261218_redemption_image_snapshot.sql`）；
  - **缩略图放大预览**：心愿橱窗（大/小心愿）与我的兑换袋（待使用/历史记录）中已加载出有效图片的缩略图支持点击弹出完整无裁剪大图预览弹窗（`ContentScale.Fit`），支持双指捏合（`1x～3x`）、双击放大/还原与拖动，点击关闭按钮或空白遮罩关闭；无图占位卡片点击不弹窗。
- **负数星星边界**：
  - 可用零花星与本月累计支持展示正数、0 与负数，均完整保留 `" 颗 ⭐"` 单位，负值以警示色呈现；
  - 可用余额 `< 0` 时副标签显示 `"当前欠星 · 暂不可兑换"` 且禁止兑换任何奖励；
  - 大心愿进度条维持 `0%`，进度分子通过 `bigWishProgressNumerator` 钳制在 `0..cost`（显示 `0 / cost 颗`），状态行按真实差值显示 `"还差 cost - balance 颗星星"`。
- **锁屏解锁与会话恢复**：
  - `:shared` 的 `RewardSessionGuard`（精确按 `com.lemonkids.kidreward` 与 `.local` 启用）保护 `getRewardSnapshot`、`redeemReward`、`cancelRewardRedemption`、`useRewardRedemption`，请求前等待会话就绪并在明确 JWT 拒绝时刷新重试一次；
  - `ON_RESUME` 调用 `RewardViewModel.refreshOnResume()`，对非会话不可用的唤醒瞬断按 `600ms`、`1200ms` 自动退避重试最多 2 次；若触发 `TaskSessionUnavailableException`，交由根层不可关闭的 `SessionRecoveryDialog` 恢复并在恢复后自动刷新快照；
  - 最终读取失败时展示明确中文错误与「重试」入口，绝不伪装为空奖励或 0 颗星。

## 本地调试包与验证命令

- `-PlocalSupabase=true` 构建 `debug` 时自动启用 `applicationIdSuffix = ".local"`、`versionNameSuffix = "-local"`，应用名为「星星银行·本地」，启动进入 `LocalServerScreen`（校验私有局域网/`127.0.0.1` + 端口及 `/auth/v1/health`）；变更地址时经 `:local_restart` 进程先清理本地 session、清除 `reward_binding` 并保存新地址后重启进入。

```bash
# 单元测试与标准 Debug 构建
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :shared:testDebugUnitTest :kid-reward-app:testDebugUnitTest :kid-reward-app:assembleDebug

# 本地调试包构建
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew -PlocalSupabase=true :kid-reward-app:assembleDebug
```
