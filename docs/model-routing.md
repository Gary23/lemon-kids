# 模型路由与子 Agent 调度规范

本文档记录本项目**授权可用的模型清单**、**参数精确映射**、**主流程配置**、**各阶段固定子 Agent 模型与思考强度**以及 **ChatGPT 产出强制 Gemini 转述规则**。

调度任何子 Agent 前，主流程必须先读取本文档，严格使用下表固定的 `providerInstanceId`、`model` ID 与思考强度参数启动子 Agent，并在对应阶段文档顶部如实记录实际调用情况。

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

## 2. 主流程与固定转述配置

| 角色 | 固定 Provider | 固定模型 (`model`) | 固定思考强度 (`options`) | 职责定位 |
| --- | --- | --- | --- | --- |
| **主流程编排者** | `antigravity` | `gemini-4-hydrogen` | `thought_level: "high"` | 入口分流询问与推荐、能力预检、编排各阶段子 Agent、关键节点汇报确认与最终提交 |
| **ChatGPT 产出转述** | `antigravity` | `gemini-helium` | `thought_level: "medium"` | 将所有 `codex`（`gpt-*`）生成的审查报告、问题清单或过程记录转述为通俗易懂的简体中文后再落盘/汇报 |

> 说明：主会话模型与思考强度由用户在界面选择，Agent 运行中不可自行切换主会话配置。当主会话为 Gemini 系列模型时，可直接完成转述或开启 `antigravity` / `gemini-helium`（`thought_level: "medium"`）子 Agent 转述；若主会话非 Gemini 系列，必须显式开启该子 Agent 执行转述。

---

## 3. 核心分工与强制转述铁律

- **头尾旗舰守门 + 中间主力提速**：
  - **`antigravity` / `gemini-4-neon`（`thought_level: "high"`）** 固定承担**需求与方案设计**：吃透知识库与多模块源码，从源头定准需求、现有逻辑对齐与文件级实施步骤；
  - **`codex` / `gpt-6.2-sol`（`reasoningEffort: "high"`）** 固定承担**方案防跑偏审查**：异构核查是否跑偏、是否与现有逻辑/跨端契约冲突及实施步骤遗漏；
  - **`antigravity` / `gemini-4-hydrogen`（`thought_level: "high"`）** 固定承担**开发编码**：按定稿实施步骤高效稳健编码并跑本地构建与单测；
  - **`codex` / `gpt-6.3-astra`（`reasoningEffort: "medium"`）** 固定承担**代码质量把关**：旗舰把守最后一道质量关，跑全量测试并严格审计 `git diff`；
  - **`antigravity` / `gemini-helium`（`thought_level: "medium"`）** 固定承担 **ChatGPT 产出转述**与**验收后更新知识库及交付归档**。
- **ChatGPT 产出强制 Gemini 转述**：
  - 凡由 `codex`（`gpt-*` 系列）子 Agent 产出的文档、审查意见、问题清单或过程记录，**严禁原样落盘为面向用户的阶段文档，也严禁直接照搬回复给用户**；
  - 必须经 `antigravity` / `gemini-helium`（`thought_level: "medium"`）改写为结构清晰、语言通俗、直奔结论与影响的简体中文后，再写入对应阶段文档并汇报给用户。

---

## 4. 开发流程（Full Flow）5 阶段固定模型路由表

下表为每个阶段的**唯一固定配置**，并须同步写入每次需求的 `01-需求与方案.md`「阶段执行模型计划」中。备选模型仅在固定模型遭遇临时限流或不可用时才可启用。

| 阶段 | 产出阶段文档 | `delegate_task` `role` | 固定 Provider | 固定模型 (`model`) | 固定思考强度 (`options`) | 转述配置 | 故障备选模型（仅不可用时降级） |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **1. 需求与方案设计** | `01-需求与方案.md` | `design` | `antigravity` | `gemini-4-neon` | `thought_level: "high"` | 无 | `antigravity` / `gemini-4-hydrogen` (`thought_level: "high"`) |
| **2. 方案防跑偏审查** | `02-方案审查.md` | `review` | `codex` | `gpt-6.2-sol` | `reasoningEffort: "high"` | `antigravity` / `gemini-helium` (`thought_level: "medium"`) | `codex` / `gpt-6.3-astra` (`reasoningEffort: "medium"`) |
| **3. 开发编码** | `03-编码记录.md` | `implementation` | `antigravity` | `gemini-4-hydrogen` | `thought_level: "high"` | 无 | `antigravity` / `gemini-4-neon` (`thought_level: "high"`) |
| **4. 代码质量把关** | `04-质量检查.md` | `review` | `codex` | `gpt-6.3-astra` | `reasoningEffort: "medium"` | `antigravity` / `gemini-helium` (`thought_level: "medium"`) | `codex` / `gpt-6.2-sol` (`reasoningEffort: "high"`) |
| **5. 验收、更新知识库与交付** | `05-验收与交付.md` | `research` | `antigravity` | `gemini-helium` | `thought_level: "medium"` | 无 | `deepseek` / `["deepseek-official","deepseek-flash"]` (`reasoning_effort: "high"`) |

---

## 5. 简单改动（Fast Track）固定模型路由表

简单改动不创建需求目录，执行以下固定配置：

| 阶段 | `delegate_task` `role` | 固定 Provider | 固定模型 (`model`) | 固定思考强度 (`options`) | 转述配置 | 故障备选模型（仅不可用时降级） |
| --- | --- | --- | --- | --- | --- | --- |
| **开发编码** | `implementation` | `antigravity` | `gemini-4-hydrogen` | `thought_level: "medium"` | 无 | `antigravity` / `gemini-helium` (`thought_level: "high"`) |
| **代码质量把关** | `review` | `codex` | `gpt-6.2-sol` | `reasoningEffort: "medium"` | `antigravity` / `gemini-helium` (`thought_level: "medium"`) | `codex` / `gpt-6.1-terra` (`reasoningEffort: "medium"`) |

---

## 6. 调度与降级规则

1. **能力预检**：每个线程首次调用 `delegate_task` 前，必须先调用 `orchestrator_capabilities` 核验目标 Provider 的 `canRunChildTask: true`。
2. **显式传参**：调用 `delegate_task` 时必须在 `target.providerInstanceId`、`target.model`、`target.options` 中显式传入上述固定值（尤其 Codex 系列必须显式传入 `reasoningEffort`）。
3. **上下文交接**：子 Agent 不继承父对话历史。派发任务时，必须在 `task` 中提供相关知识库路径、已落盘的阶段文档路径及明确边界约束。
4. **独立复审**：每次代码修改后的质量评审或复查，必须开启新的 `delegate_task`，不得复用旧评审子会话（禁止用 `t3_thread_send` 续写评审）。步骤 4 发现明确缺陷时，交回 `antigravity` / `gemini-4-hydrogen`（`thought_level: "high"`）修复重测后，再新开 `codex` / `gpt-6.3-astra`（`reasoningEffort: "medium"`）复核。
5. **降级策略**：
   - 平时严禁擅自更改固定模型与思考强度；仅当固定模型遇到临时限流或不可用时，才可切换至同阶段**故障备选模型**，并在阶段文档头部及 `05-验收与交付.md` 中注明实际模型与降级原因；
   - 若备选模型也不可用，或整个 Provider 失效（`canRunChildTask: false`），**立即停下通知用户排查授权/配置**，严禁擅自改用未授权模型或破坏编码/评审异构原则。
