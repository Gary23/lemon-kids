# 系统架构与模块全景

## 1. 仓库模块地图

### Android / Gradle 模块（见 [settings.gradle.kts](../../settings.gradle.kts)）

| Gradle 模块 | 应用名 / 角色 | 工程手册 |
| --- | --- | --- |
| `:shared` | 跨端共享领域模型、仓库、DI 与认证/会话守护 | [modules/shared.md](modules/shared.md) |
| `:parent-app` | 家长端（手机竖屏为主） | [modules/parent-app.md](modules/parent-app.md) |
| `:kid-task-app` | 柠檬任务（孩子平板横屏） | [modules/kid-task-app.md](modules/kid-task-app.md) |
| `:kid-reward-app` | 星星银行（独立孩子奖励兑换端，平板横屏） | [modules/kid-reward-app.md](modules/kid-reward-app.md) |
| `:kid-literacy-app` | 柠檬认字（孩子平板横屏） | [modules/kid-literacy-app.md](modules/kid-literacy-app.md) · [UI 规范](modules/kid-literacy-ui.md) |
| `:kid-monitor-app` | 孩子设备监控端 / 柠檬闹钟管家 | [modules/kid-monitor-app.md](modules/kid-monitor-app.md) |
| `:family-video-app` | 柠檬视频（家庭私有动画媒体库） | [modules/family-video-app.md](modules/family-video-app.md) |

### 后端服务与辅助目录

| 目录 | 类型 | 说明与文档 |
| --- | --- | --- |
| `supabase/` | BaaS 与 SQL 运维脚本 | [modules/supabase.md](modules/supabase.md) · [data-and-sql.md](data-and-sql.md) |
| `supabase/functions/family-video-drive/` | Supabase Edge Function (Deno) | 123 云盘 OpenAPI 代理，详查 [cloud-and-ops.md](cloud-and-ops.md) |
| `cloud-functions/evaluate-reading/` | 腾讯云 SCF Web 函数 (Node.js) | 认字评测/点读/任务语音/智能添加/诊断，详查 [cloud-and-ops.md](cloud-and-ops.md) |
| `cloud-functions/generate-literacy-phonetics/` | 腾讯云 SCF 事件函数 (Node.js) | 每 30 分钟定时兜底回填音素资产，详查 [cloud-and-ops.md](cloud-and-ops.md) |
| `tools/reading-eval-benchmark/` | Python 离线基准套件 | 66 条真实录音盲测套件；见 [tools README](../../tools/reading-eval-benchmark/README.md) |
| `ui/app/` | 视觉原型（Next.js） | 独立视觉原型，不参与 Android Gradle 构建（见下节）；后续各应用如需留存 UI 素材/原型，直接放入对应应用模块内管理 |

---

## 2. 技术栈实测版本（来自 [gradle/libs.versions.toml](../../gradle/libs.versions.toml)）

| 技术组件 | 当前版本 | 用途 |
| --- | --- | --- |
| AGP / Kotlin / KSP | `8.9.1` / `2.0.0` / `2.0.0-1.0.22` | Android 构建与注解处理 |
| Jetpack Compose BOM | `2024.06.00` | 全端声明式 UI |
| Navigation Compose | `2.8.0` | 路由导航 |
| Hilt | `2.51.1`（`hiltNavigationCompose 1.2.0`） | 跨模块依赖注入 |
| Supabase-kt BOM | `2.6.1` | PostgREST / GoTrue Auth / Storage / Realtime |
| kotlinx.serialization | `1.7.3` | 显式 DTO 与 `JsonObject` RPC 载荷 |
| Room / WorkManager | `2.6.1` / `2.10.0` | 监控端本地持久化与后台调度 |
| Media3 ExoPlayer | `1.4.0` | 柠檬视频在线播放与任务端/认字端音频播放 |
| Coil / Lottie / Vico | `2.7.0` / `6.5.0` / `2.1.0` | 图片加载、动效与图表 |

---

## 3. 跨端认证、绑定码与会话恢复架构

1. **认证体系**：
   - **家长端 / 柠檬视频**：Supabase 邮箱 + 密码登录/注册，并归属到家庭（`families`）。
   - **孩子端（任务 / 奖励 / 认字 / 监控）**：通过家长端生成的 6 位绑定码经 `exchange_binding_code` RPC 换取孩子的 Supabase Auth 会话。
   - **两类绑定码**：
     - `type = "task"`：可复用任务码，由 `:kid-task-app`、`:kid-reward-app`（星星银行）、`:kid-literacy-app` 共用同一孩子账号。
     - `type = "monitor"`：设备绑定码，绑定 `:kid-monitor-app` 与设备 `device_id`，涉及单设备占用检查与重绑确认。
2. **集中式会话守护与静默恢复**（`shared/.../auth/`）：
   - `ChildBindingStore` 按完整包名精确隔离本地绑定码与偏好（区分线上包名与 `.local` 包名，奖励端使用独立 `reward_binding` 偏好）。
   - `SessionRecoveryCoordinator` 统一协调会话失效阻断：认字端、任务端、奖励端发现凭证失效时弹出不可关闭的根层恢复弹层，先支持「重试刷新」，失败后可用本机已验证的 `task` 绑定码静默重新换取会话。
   - `TaskSessionGuard`（任务端）与 `RewardSessionGuard`（奖励端）保护核心读写 RPC，仅对明确 JWT 拒绝触发恢复并最多重试一次，未知超时/网络错误绝不盲目重放写请求。

---

## 4. 本地调试环境（`.local`）与构建验证规范

- **`.local` 隔离机制**（`shared/di/SupabaseEnvironment.kt`）：
  - 仅在传入 `-PlocalSupabase=true` 时生效，生成 `*.local` 包名与 `-local` 版本后缀的 Debug 包（默认 `assembleDebug` / `assembleRelease` 始终连接线上 Supabase）。
  - 切换本地服务地址通过独立 `:local_restart` 进程清空旧会话、清除本地绑定缓存并重启应用。
  - 配置方式：未提交的 `local.properties` 中设置 `localSupabaseUrl`、`localSupabaseAnonKey`，或环境变量 `LEMON_KIDS_LOCAL_SUPABASE_URL` / `LEMON_KIDS_LOCAL_SUPABASE_ANON_KEY`。
- **Android 构建命令规范**（强制使用项目内 `.gradle-system/`）：

```bash
# 构建指定模块
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :<module>:assembleDebug

# 跨端模型/认证修改后联合验证
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :shared:testDebugUnitTest :parent-app:assembleDebug :kid-task-app:assembleDebug :kid-reward-app:assembleDebug :kid-monitor-app:assembleDebug

# 本地 Supabase 调试包
GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew -PlocalSupabase=true :parent-app:assembleDebug
```

---

## 5. `ui/app` 视觉原型边界

- `ui/app/` 是独立的 Next.js 原型（`app/page.tsx`、`components/lemon/`、`app/globals.css`，包管理器 `pnpm`），不参与根 Gradle 工程，也不等同于 Android 生产实现。
- 仅用于参考视觉与交互意图，严禁在 Android 端引入 React/Web 结构；验证命令为 `pnpm install && pnpm lint && pnpm build`。
