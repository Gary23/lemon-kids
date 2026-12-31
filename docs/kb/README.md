# LemonKids 项目知识库

> **本项目为纯 AI 开发维护项目**。全仓库除根目录引导文件（[AGENTS.md](../../AGENTS.md)、[README.md](../../README.md)、[docs/README.md](../README.md)、[docs/model-routing.md](../model-routing.md)）及离线工具套件 [reading-eval-benchmark](../../tools/reading-eval-benchmark/README.md) 外，**所有文档统一收敛于本知识库 `docs/kb/`**，各代码模块目录下不再维护分散的 README/docs。
>
> 原则：**运行中的源码优先于一切文档**。

## 知识库导航

| 文档 | 内容定位 | 何时查阅 / 更新 |
| --- | --- | --- |
| [系统架构与模块全景](architecture.md) | 仓库目录、技术栈版本、认证/会话恢复、`.local` 环境、视觉原型边界与构建命令 | 新增/拆分模块、升级依赖、调整跨端认证或构建方式 |
| [跨端核心业务规则](domain-rules.md) | 按 7 个业务域汇总当前有效规则（任务、星星与奖励、番茄钟、认字、监控闹钟、家庭视频） | **每次需求验收通过后**，修订或新增对应业务域的当前有效规则 |
| [数据模型、RPC 与 SQL 索引](data-and-sql.md) | `:shared` Model/Repository 契约、Storage Buckets 与按域归类的 SQL 台账 | 修改模型字段、新增/变更 SQL 迁移、RLS、RPC 或 Storage 策略 |
| [云函数与运维指南](cloud-and-ops.md) | `evaluate-reading`、`generate-literacy-phonetics`、`family-video-drive` 接口、打包、CLS 诊断与工具 | 修改 SCF/Edge Function 接口、环境变量、部署 ZIP 或排查工具 |
| [已交付需求台账](changelog.md) | 按时间倒序归档的 `docs/` 需求清单与核心演进脉络 | **每次需求完成提交前**，在顶部追加本次需求目录、范围与摘要 |

## 模块工程手册（`modules/`）

| 模块 | 覆盖内容 |
| --- | --- |
| [parent-app](modules/parent-app.md) | 家长端源码入口、路由/加载约束、`.local` 构建与测试 |
| [kid-task-app](modules/kid-task-app.md) | 柠檬任务源码入口、会话守护、纯内存番茄钟、百炼 TTS 缓存、Stitch MCP 约束 |
| [kid-reward-app](modules/kid-reward-app.md) | 星星银行源码入口、独立绑定隔离、链接屏蔽与唤醒重试 |
| [kid-literacy-app](modules/kid-literacy-app.md) | 柠檬认字源码入口、学习/评测/点读/求助/智能添加规则及 `legacy_soe` 回退 |
| [kid-literacy-ui](modules/kid-literacy-ui.md) | 柠檬认字 UI v0.7 疯狂动物城主题、布局倍率与按页面验收规范 |
| [kid-monitor-app](modules/kid-monitor-app.md) | 监控端与远程闹钟架构、权限降级矩阵、`DebugAlarmReceiver` 广播命令 |
| [family-video-app](modules/family-video-app.md) | 柠檬视频源码入口、123 云盘超时/缓存边界与 SQL 前置链 |
| [shared](modules/shared.md) | `:shared` 源码入口、原子 RPC/序列化/协程取消红线 |
| [supabase](modules/supabase.md) | `supabase/sql/` 全量脚本地图、本地容器部署命令与常用排查 SQL |

## 需求完成后更新知识库流程

遵循 [需求开发流程](../README.md) 并在人工测试通过、准备提交合并前，按下列原则与清单更新 `docs/kb/`：

### 更新铁律（先读、原地改、按位插）

- **更新前先读原文**：修改任何知识库文档前，必须先读取该文档当前内容与章节结构。
- **删除/修改直接原地改写**：删除或修改已有功能、规则时，直接原地删去或改写对应正文，**严禁**新增“已删除/移除了 xxx”“原为 xxx 现改为 yyy”等补丁段落或旧规则说明。
- **新增内容按语义归位**：新增内容必须插入到语义对应的已有章节或段落中（确实无归属章节时，再在结构合理位置新建小节），**严禁**图省事直接追加到文档末尾（[changelog.md](changelog.md) 按时间倒序插在顶部台账表第一行除外）。

### 同步清单

1. **更新对应模块手册（`docs/kb/modules/<module>.md`）**：更新源码入口、工程红线、局部约束与验证命令。
2. **更新 [domain-rules.md](domain-rules.md)**：在对应业务域下修订最新用户可见规则、数据边界与跨端联动约定。
3. **涉及模型 / 表 / RLS / RPC / SQL 时**：同步更新 [data-and-sql.md](data-and-sql.md) 与 [modules/supabase.md](modules/supabase.md)。
4. **涉及云函数 / Edge Function / 部署包时**：同步更新 [cloud-and-ops.md](cloud-and-ops.md)。
5. **涉及模块结构 / 依赖 / 构建方式时**：同步更新 [architecture.md](architecture.md)。
6. **在 [changelog.md](changelog.md) 登记本次需求**：记录日期、目录链接、所属模块、关键变动与关联提交/SQL。
7. **在对应需求目录的 `阶段执行记录.md` 记录同步核对表**，将整体状态置为 `已完成`，再提交推送。
