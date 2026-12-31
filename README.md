# LemonKids：AI 开发索引

> **纯 AI 开发与维护仓库**：全项目文档唯一收敛于 **[项目知识库 (`docs/kb/`)](docs/kb/README.md)**；**运行中的源码优先于文档**。

## 知识库唯一入口

- [项目知识库总入口](docs/kb/README.md)
- [系统架构与模块全景](docs/kb/architecture.md) · [跨端核心业务规则](docs/kb/domain-rules.md) · [数据模型、RPC 与 SQL 索引](docs/kb/data-and-sql.md) · [云函数与运维指南](docs/kb/cloud-and-ops.md) · [已交付需求台账](docs/kb/changelog.md)

## 模块工程手册

| 目录 | Gradle 模块 / 用途 | 知识库手册 |
| --- | --- | --- |
| `parent-app/` | `:parent-app`，家长端 | [parent-app](docs/kb/modules/parent-app.md) |
| `kid-task-app/` | `:kid-task-app`，孩子任务端 | [kid-task-app](docs/kb/modules/kid-task-app.md) |
| `kid-reward-app/` | `:kid-reward-app`，独立奖励兑换端「星星银行」 | [kid-reward-app](docs/kb/modules/kid-reward-app.md) |
| `kid-literacy-app/` | `:kid-literacy-app`，独立识字端 | [kid-literacy-app](docs/kb/modules/kid-literacy-app.md) · [UI 规范](docs/kb/modules/kid-literacy-ui.md) |
| `kid-monitor-app/` | `:kid-monitor-app`，孩子设备监控端 / 远程闹钟 | [kid-monitor-app](docs/kb/modules/kid-monitor-app.md) |
| `family-video-app/` | `:family-video-app`，家庭私有动画媒体库「柠檬视频」 | [family-video-app](docs/kb/modules/family-video-app.md) |
| `shared/` | `:shared`，领域模型、仓库、DI 与认证/会话守护 | [shared](docs/kb/modules/shared.md) |
| `supabase/` | 数据库、SQL 迁移与 Edge Function (`family-video-drive`) | [supabase](docs/kb/modules/supabase.md) · [云函数运维](docs/kb/cloud-and-ops.md) |
| `cloud-functions/` | 腾讯云 SCF（`evaluate-reading`、`generate-literacy-phonetics`） | [云函数运维](docs/kb/cloud-and-ops.md) |
| `tools/` | 离线评测基准套件（`reading-eval-benchmark`） | [基准工具说明](tools/reading-eval-benchmark/README.md) |
| `ui/app/` | Next.js 视觉原型，不参与 Android 构建 | [架构说明](docs/kb/architecture.md#5-uiapp-视觉原型边界) |

## AI 核心工作规则

1. 修改跨端数据、认证、Repository 或 RPC 前，先读 [shared](docs/kb/modules/shared.md) 与 [data-and-sql.md](docs/kb/data-and-sql.md)；禁止在应用模块复制模型或网络逻辑。
2. Android 构建固定从根目录运行：`GRADLE_USER_HOME="$PWD/.gradle-system" ./gradlew :<module>:assembleDebug`（避免写入 `~/.gradle` 触发沙箱审批）。
3. 所有改动前先询问分流「开发流程」或「简单改动」并附带推荐；5 步开发流程、关键节点停顿和交付后知识库同步遵循 [需求开发流程](docs/README.md)，子 Agent 模型路由与转述规范遵循 [模型路由与调度规范](docs/model-routing.md)。
