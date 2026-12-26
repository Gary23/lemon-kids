# 模型路由与子 Agent 调度规范

本文档基于 T3 Code `orchestrator_capabilities` 实测可用能力编制（最后核验时间：2026-12-26），记录本项目**授权可用的模型清单**、**参数精确映射**、**主流程推荐配置**以及**各阶段子 Agent 路由表**。

在「开发流程」或「简单改动」中调度子 Agent 前，主流程必须先读取本文档，严格使用下表记录的 `providerInstanceId`、`model` ID 与思考强度参数启动子 Agent，并在需求目录的 `阶段执行记录.md` 中如实记录实际调用情况。

---

## 1. 授权可用模型与参数映射（实测精确值）

本项目仅授权使用以下 3 个 Provider 下的 **8 个指定模型**；未列入的模型（以及被禁用的 Provider）严禁擅自选用。

| Provider (`providerInstanceId`) | 授权模型精确 ID (`model`) | 思考强度字段名 | 可选值 | 默认值与必填提醒 |
| --- | --- | --- | --- | --- |
| `antigravity` | `gemini-4-neon` | `thought_level` | `low`, `medium`, `high`, `xhigh` | 默认 `high`；另含 `mode`（可选 `default`/`accept-edits`/`auto`/`plan`） |
| `antigravity` | `gemini-4-hydrogen` | `thought_level` | `low`, `medium`, `high`, `xhigh` | 默认 `high` |
| `antigravity` | `gemini-helium` | `thought_level` | `low`, `medium`, `high`, `xhigh` | 默认 `high`（注意 ID 中间无 `-4-`） |
| `codex` | `gpt-6.3-astra` | `reasoningEffort` | `low`, `medium`, `high`, `xhigh`, `max`, `ultra` | **默认 `low`，调用时必须显式传入 `reasoningEffort`！** |
| `codex` | `gpt-6.2-sol` | `reasoningEffort` | `low`, `medium`, `high`, `xhigh`, `max`, `ultra` | **默认 `low`，调用时必须显式传入 `reasoningEffort`！** |
| `codex` | `gpt-6.1-terra` | `reasoningEffort` | `low`, `medium`, `high`, `xhigh`, `max`, `ultra` | **默认 `low`，调用时必须显式传入 `reasoningEffort`！** |
| `codex` | `gpt-6-luna` | `reasoningEffort` | `low`, `medium`, `high`, `xhigh`, `max` | 默认 `medium` |
| `deepseek` | `["deepseek-official","deepseek-flash"]` | `reasoning_effort` | `off`, `low`, `high`, `max` | 默认 `high`；**无 `medium` 档**；**`model` 为 JSON 数组字符串** |

---

## 2. 主流程推荐配置

| 角色 | 推荐 Provider | 推荐模型 (`model`) | 推荐思考强度 | 职责定位 |
| --- | --- | --- | --- | --- |
| **主流程编排者** | `antigravity` | `gemini-4-hydrogen` | `thought_level: "high"` | 入口分流询问、调用 `orchestrator_capabilities` 校验可用性、按阶段编排子 Agent、统一维护 `阶段执行记录.md`、在需确认或安装测试时与用户交互 |

> 说明：主会话模型与思考强度由用户在 T3 Code 界面选择，Agent 运行中不可自行切换主会话配置。若当前主会话并非推荐配置，启动开发流程时应在 `阶段执行记录.md` 中如实记录实际运行的主会话模型与思考强度，并在首轮提示用户。

---

## 3. 开发流程（Full Flow）各阶段子 Agent 路由表

| 阶段 | `delegate_task` `role` | 推荐 Provider | 推荐模型 (`model`) | 推荐思考强度 (`options`) | 备选 / 降级模型 | 任务重点 |
| --- | --- | --- | --- | --- | --- | --- |
| **1. 需求编写** | `research` / `design` | `antigravity` | `gemini-4-hydrogen` | `thought_level: "high"` | `antigravity` / `gemini-4-neon` (`high`) | 调研目标模块代码与 `docs/kb/` 现状，产出 `需求.md` |
| **2. 需求评审** | `review` | `codex` | `gpt-6.2-sol` | `reasoningEffort: "high"` | `antigravity` / `gemini-4-neon` (`high`) | 异构审需求边界、歧义、跨端影响与验收可测性 |
| **3. 技术设计** | `design` | `antigravity` | `gemini-4-neon` | `thought_level: "high"`（复杂/跨模块架构用 `"xhigh"`） | `codex` / `gpt-6.3-astra` (`high`) | 输出 `设计.md`；存在多个可行方案时标出并触发确认 |
| **4. 设计评审** | `review` | `codex` | `gpt-6.3-astra` | `reasoningEffort: "high"`（重大改动用 `"xhigh"`） | `codex` / `gpt-6.2-sol` (`xhigh`) | 跨模型对抗式评审，排查架构风险、竞态与遗漏边界 |
| **5. 实施计划** | `design` | `codex` | `gpt-6.1-terra` | `reasoningEffort: "medium"` | `antigravity` / `gemini-4-hydrogen` (`medium`) | 将已定稿 `设计.md` 拆解为可执行、可验证的 `实施计划.md` |
| **6. 开发编码** | `implementation` | `codex` | `gpt-6.3-astra`（复杂/核心逻辑）<br>`gpt-6.2-sol`（常规功能） | `reasoningEffort: "high"`（常规可 `"medium"`） | `antigravity` / `gemini-4-hydrogen` (`high`) | 按 `实施计划.md` 编码并执行局部单测/构建，实时勾选计划 |
| **7a. 代码评审** | `review` | `antigravity` | `gemini-4-neon` | `thought_level: "high"` | `codex` / `gpt-6.3-astra` (`high`) | 交叉评审工作区 `git diff`（优先与编码模型异构） |
| **7b. 自动测试/日志汇总** | `test` | `antigravity`<br>或 `deepseek` | `gemini-helium`<br>或 `["deepseek-official","deepseek-flash"]` | `thought_level: "low"` / `"medium"`<br>`reasoning_effort: "low"` / `"high"` | `codex` / `gpt-6-luna` (`medium`) | 运行自动测试/构建校验（也可由第 6 步编码子 Agent 直接跑完后由本步复核） |
| **8. 安装测试** | 主流程 + 用户 | — | — | — | — | 询问设备并安装，等待人工测试结论；期间新诉求按 `补充-*`/`缺陷-*` 重跑 1~7 |
| **9. 知识库同步辅助** | `research` / `general` | `deepseek`<br>或 `antigravity` | `["deepseek-official","deepseek-flash"]`<br>或 `gemini-helium` | `reasoning_effort: "high"`<br>`thought_level: "medium"` | `antigravity` / `gemini-4-hydrogen` (`medium`) | 辅助核对 `docs/kb/` 与 `changelog.md` 遗漏；最终 Git 提交与收尾由主流程确认完成 |

---

## 4. 简单改动（Fast Track）模型路由表

简单改动跳过阶段 1~5，**直接从开发编码开始**，但仍需走**独立代码评审子 Agent + 自动测试**：

| 阶段 | `delegate_task` `role` | 推荐 Provider | 推荐模型 (`model`) | 推荐思考强度 (`options`) | 备选 / 降级模型 |
| --- | --- | --- | --- | --- | --- |
| **开发编码** | `implementation` | `codex` | `gpt-6.1-terra` | `reasoningEffort: "medium"` | `antigravity` / `gemini-4-hydrogen` (`medium`) |
| **代码评审** | `review` | `antigravity` | `gemini-helium`（轻量）或 `gemini-4-neon`（中度） | `thought_level: "medium"` | `codex` / `gpt-6.1-terra`（与编码模型保持异构） |
| **自动测试** | `test` / 编码子 Agent / 主流程 | — | 同开发编码子 Agent 或主流程执行 | — | `deepseek` / `["deepseek-official","deepseek-flash"]` (`low`) |

---

## 5. 调度与降级规则

1. **能力预检**：每个线程首次调用 `delegate_task` 前，必须先调用 `orchestrator_capabilities` 核验目标 Provider 的 `canRunChildTask: true`。
2. **显式传参**：调用 `delegate_task` 时必须在 `target.providerInstanceId`、`target.model`、`target.options` 中显式指定完整参数（尤其 Codex 系列必须显式传入 `reasoningEffort`）。
3. **上下文交接**：子 Agent 不继承父对话历史。派发任务时，必须在 `task` 中提供目标文档路径（`需求.md`、`设计.md`、`实施计划.md`、`阶段执行记录.md`）与必要的边界约束。
4. **独立复审**：每次代码修改后的评审或复查，必须开启新的 `delegate_task`，不得复用旧评审子会话（禁止用 `t3_thread_send` 续写评审）。小问题由编码子 Agent 或主流程修复后重新测试，再启新评审子 Agent 复核。
5. **降级策略**：
   - 若推荐模型遇到临时限流/不可用，主流程可切换至同阶段**备选/降级模型**，并在 `阶段执行记录.md` 注明原因；
   - 若备选模型也不可用，或整个 Provider 失效（`canRunChildTask: false`），**立即停下通知用户排查授权/配置**，禁止擅自改用未授权模型。
