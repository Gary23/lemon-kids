# 需求开发流程

本目录记录「开发流程」中每一次需求的阶段文档与交付验收记录。历史需求目录保持不动，新需求统一按本规范执行。

> 授权模型清单、参数精确映射、降级策略与调度细则见：[模型路由与子 Agent 调度规范](model-routing.md)。

---

## 1. 入口分流（改内容前先询问并推荐）

- **免询问直接执行**：纯问答、只读代码/文档调研、纯 Git 维护操作（对已完成分支的合并、推送、回退、变基等；若解决冲突需修改业务代码或追加功能，则从该改动起进入分流）。
- **改内容前必须先询问并附带推荐**：任何涉及业务代码、配置、SQL、云函数或规则修改的请求，动手前必须先向用户询问走 **「开发流程」** 还是 **「简单改动」**，并基于本次改动体量、风险与跨端影响，**主动给出推荐选项及简短理由**。

### 分支 A：简单改动（Fast Track）

适用于局部文案修改、UI 样式微调、明确的单点小修复等改动。不创建 `docs/mmddhhmm-*` 需求目录：

1. **开发编码**：固定开启 `antigravity` / `gemini-4-hydrogen`（`thought_level: "medium"`）子 Agent 完成修改并执行局部构建/单测；
2. **代码质量把关**：运行相关自动测试/构建校验，并固定开启独立 `codex` / `gpt-6.2-sol`（`reasoningEffort: "medium"`）评审子 Agent 审查工作区 `git diff`；明确问题由编码方修复、重测并新开评审复核；评审结论经 `antigravity` / `gemini-helium`（`thought_level: "medium"`）**转述为通俗中文**后汇报给用户；
3. **安装测试（如需）**：涉及客户端真机验证时，停下询问安装设备并等待用户确认人工测试结果；
4. **知识库同步（如有影响）与提交**：若改动影响了 `docs/kb/` 中已记录的现行规则/入口/运维信息，最小化同步对应文档与 [changelog.md](kb/changelog.md)；确认无误后执行 Git 提交与推送。

### 分支 B：开发流程（Full Flow）

适用于新功能、交互/业务逻辑调整、架构重构、跨模块联动、数据结构/SQL/云函数变更。

---

## 2. 目录与阶段文档结构（开发流程）

### 范围与命名

- **单应用/单模块原则**：一次流程只覆盖一个应用或独立模块。涉及多个应用时，拆分为多个独立流程与独立目录依次推进；跨模块的共享代码、数据库或云函数改动需在受影响流程中标明调用链与依赖。
- **目录格式**：`docs/mmddhhmm-应用名称-需求简述/`
  - 前缀为需求开始时的北京时间（`Asia/Shanghai`）8 位数字（月、日、24 小时制时、分，各两位补零，不含年份）；
  - 应用名称使用仓库目录名（如 `parent-app`、`kid-task-app`、`kid-reward-app`、`kid-literacy-app`、`kid-monitor-app`、`family-video-app`、`shared`、`supabase`、`evaluate-reading`）；
  - 需求简述使用简短小写连字符英文或拼音（如 `12262130-parent-app-task-filter`）。

### 每步落盘的 5 份阶段文档

每个步骤均开启对应固定模型子 Agent 执行，并在完成后落盘该步骤文档：

```text
01-需求与方案.md
02-方案审查.md
03-编码记录.md
04-质量检查.md
05-验收与交付.md
```

- **`01-需求与方案.md`**：基于用户想法、项目知识库 `docs/kb/` 与实际源码，写清需求目标与非目标、现有业务逻辑对齐情况、技术设计方案、影响范围与风险、可验证验收标准、预期影响的 `docs/kb/` 清单、按序可勾选的文件级实施步骤与验证命令，以及**固定的 5 阶段执行模型与思考强度计划表**。
- **`02-方案审查.md`**：`codex` / `gpt-6.2-sol`（`reasoningEffort: "high"`）对 `01-需求与方案.md` 的防跑偏与冲突审查结论（经 `antigravity` / `gemini-helium` 转述），列出是否偏离想法、是否与现有逻辑/跨端契约冲突、遗漏边界及实施步骤风险，并记录修订结论。
- **`03-编码记录.md`**：实际修改的文件清单、核心实现说明、实施步骤完成勾选情况，以及本地构建与局部单元测试命令及结果。
- **`04-质量检查.md`**：全量相关自动测试/构建校验结果，以及 `codex` / `gpt-6.3-astra`（`reasoningEffort: "medium"`）独立代码评审对 `git diff` 的审查结论（经 `antigravity` / `gemini-helium` 转述）、发现问题的修复与复核闭环。
- **`05-验收与交付.md`**：人工测试验收结论、各阶段实际模型调用核对表、知识库 `docs/kb/` 同步核对表、云函数部署包核验记录（如适用）与最终交付状态。

#### 阶段文档顶部元信息格式

每份阶段文档顶部统一记录执行元数据，确保过程可追溯：

```markdown
# <阶段标题>

- 需求目录：docs/mmddhhmm-应用名称-需求简述/
- 执行模型：<provider> / <model> (<options>)
- 转述模型：<provider> / <model> (<options>)（仅 ChatGPT 产出时填写）
- 更新时间：YYYY-MM-DD HH:mm（Asia/Shanghai）
- 阶段结论：通过 / 待用户确认 / 需修订
```

#### `01-需求与方案.md` 必含的固定执行模型计划表

每次进入开发流程，必须在 `01-需求与方案.md` 中固定包含以下计划表（如某次需求需用户特批调整，须在停顿节点 1 经用户确认后方可改写）：

```markdown
## 阶段执行模型计划

| 阶段 | 阶段文档 | 固定执行模型 | 固定思考强度 | 转述模型 |
| --- | --- | --- | --- | --- |
| 1. 需求与方案设计 | `01-需求与方案.md` | `antigravity` / `gemini-4-neon` | `thought_level: "high"` | 无 |
| 2. 方案防跑偏审查 | `02-方案审查.md` | `codex` / `gpt-6.2-sol` | `reasoningEffort: "high"` | `antigravity` / `gemini-helium` (`thought_level: "medium"`) |
| 3. 开发编码 | `03-编码记录.md` | `antigravity` / `gemini-4-hydrogen` | `thought_level: "high"` | 无 |
| 4. 代码质量把关 | `04-质量检查.md` | `codex` / `gpt-6.3-astra` | `reasoningEffort: "medium"` | `antigravity` / `gemini-helium` (`thought_level: "medium"`) |
| 5. 验收、更新知识库与交付 | `05-验收与交付.md` | `antigravity` / `gemini-helium` | `thought_level: "medium"` | 无 |
```

---

## 3. 开发流程 5 步流转与停顿规则

### 核心原则

1. **每步固定模型 + 落盘文档**：步骤 1~5 严格按固定模型与思考强度调度子 Agent 执行（仅遇到限流或不可用时按 [model-routing.md](model-routing.md) 降级并注明原因），每步完成后落盘对应阶段文档。
2. **头尾旗舰守门 + 中间主力提速**：`gemini-4-neon (high)` 定方案、`gpt-6.2-sol (high)` 防跑偏、`gemini-4-hydrogen (high)` 按图编码、`gpt-6.3-astra (medium)` 严守最终代码质量、`gemini-helium (medium)` 完成转述与知识库同步。
3. **ChatGPT 产出强制 Gemini 转述**：凡由 `codex`（`gpt-*` 系列）生成的审查报告、问题清单或过程记录，落盘为阶段文档或向用户汇报前，**必须由 `antigravity` / `gemini-helium`（`thought_level: "medium"`）转述为清晰、通俗易懂的简体中文**。
4. **两大关键节点停顿 + 异常随时停顿**：
   - **关键节点 1（方案拍板）**：完成步骤 1 和步骤 2 后停下，向用户一次性汇报需求、设计、实施步骤、固定模型计划及防跑偏审查结论，**等待用户明确确认后再开始编码**；
   - **关键节点 2（验收与安装）**：完成步骤 3 和步骤 4 后停下，向用户汇报编码与质量检查结论，询问是否安装及目标设备，**等待用户人工测试通过后再进入收尾**；
   - **随时停顿**：任一步骤中只要出现需求歧义、与现有业务逻辑冲突、多方案权衡、子 Agent 连续失败或授权模型不可用，必须立即停下与用户讨论，不得自行拍板或硬推。

### 5 步执行全景

```text
[入口询问] 主流程（antigravity / gemini-4-hydrogen, thought_level: "high"）附带推荐，用户确认走「开发流程」
  ↓
步骤 1：需求与方案设计
  固定子 Agent：antigravity / gemini-4-neon（thought_level: "high"）
  读取 docs/kb/ 与相关源码，将用户想法转化为需求目标、现有逻辑对齐、技术设计、文件级实施步骤与 5 阶段执行模型计划
  → 落盘 01-需求与方案.md
  ↓
步骤 2：方案防跑偏审查
  固定子 Agent：codex / gpt-6.2-sol（reasoningEffort: "high"）
  固定转述：antigravity / gemini-helium（thought_level: "medium"）
  对照 docs/kb/ 与真实代码审查 01-需求与方案.md：
  检查是否跑偏、是否与现有逻辑/跨端契约冲突、边界是否遗漏、实施步骤是否可行
  → 经 Gemini 转述落盘 02-方案审查.md（明确缺陷直接同步修订 01-需求与方案.md）
  ↓
══【停顿节点 1：方案拍板】══════════════════════════════════════════
  主流程向用户清晰汇报方案要点、实施步骤与审查结论（有分歧/选项一并讨论）
  等待用户明确确认后，进入步骤 3
════════════════════════════════════════════════════════════════════
  ↓
步骤 3：开发编码
  固定子 Agent：antigravity / gemini-4-hydrogen（thought_level: "high"）
  严格按定稿的 01-需求与方案.md 实施步骤编码、勾选完成项，跑通本地构建与相关单测
  → 落盘 03-编码记录.md
  ↓
步骤 4：代码质量把关
  固定子 Agent：codex / gpt-6.3-astra（reasoningEffort: "medium"）
  固定转述：antigravity / gemini-helium（thought_level: "medium"）
  执行全量相关自动测试与构建校验，独立审查工作区 git diff（缺陷、边界、并发/状态、方案一致性、红线）
  - 发现明确问题：交回 antigravity / gemini-4-hydrogen（thought_level: "high"）修复并重跑测试，
    再新开 codex / gpt-6.3-astra（reasoningEffort: "medium"）评审子 Agent 复核直至通过
  - 发现需权衡取舍的问题：立即停下向用户汇报讨论
  → 经 Gemini 转述落盘 04-质量检查.md
  ↓
══【停顿节点 2：编码与质量汇报 / 安装测试】══════════════════════════
  主流程向用户汇报改动内容、测试与质量评审结论
  涉及端侧验证时询问是否安装及目标设备，安装后等待用户人工测试反馈
  （人工测试通过前，严禁推送远程或标为完成）
════════════════════════════════════════════════════════════════════
  ↓
步骤 5：验收、更新知识库与交付
  固定知识库同步子 Agent：antigravity / gemini-helium（thought_level: "medium"）
  - 用户确认测试通过后，读取受影响的 docs/kb/ 原文并最小化更新对应模块手册、domain-rules.md、data-and-sql.md、cloud-and-ops.md 及 changelog.md
  - 落盘 05-验收与交付.md（含验收结论、各阶段实际模型核对表、知识库同步核对表）
  - 如修改了 cloud-functions/evaluate-reading/，按红线生成部署 ZIP 并用 unzip -l 核验
  - 主流程执行 Git 提交与推送，需求交付完成
```

---

## 4. 人工测试期间的缺陷与新诉求回环

在停顿节点 2 等待人工测试期间，若用户发现缺陷或提出新调整：

1. **先区分性质**：明确属于“代码缺陷修复”还是“涉及方案/规则变更的调整”（无法判断时先询问用户）；
2. **轻量回环执行**：
   - **明确的代码缺陷**（实现 Bug、报错、崩溃、未按定稿方案生效）：直接从步骤 3 回环——由 `antigravity` / `gemini-4-hydrogen`（`thought_level: "high"`）修复编码并跑局部测试，再新开 `codex` / `gpt-6.3-astra`（`reasoningEffort: "medium"`）做代码质量把关（经 `antigravity` / `gemini-helium` 转述），并将本轮修复与复检记录追加到 `03-编码记录.md` 与 `04-质量检查.md`；
   - **涉及方案/规则变更或补充调整**：先由 `antigravity` / `gemini-4-neon`（`thought_level: "high"`）更新 `01-需求与方案.md`，经 `codex` / `gpt-6.2-sol`（`reasoningEffort: "high"`）防跑偏审查与 `antigravity` / `gemini-helium` 转述后在停顿节点 1 确认，再执行步骤 3 与步骤 4；
3. **重新验证与统一收尾**：再次汇报并询问安装测试；全部复测通过前不推送远程，通过后统一进入步骤 5 更新知识库并提交推送。

---

## 5. 工程与交付红线

1. **Android / Gradle 缓存隔离**：所有 Gradle 构建、单测、打包命令必须前置 `GRADLE_USER_HOME="$PWD/.gradle-system"`，禁止写入 `~/.gradle`。
2. **腾讯云 SCF 部署包**：修改 `cloud-functions/evaluate-reading/` 中影响线上部署的源码、依赖或启动文件后，提交前必须生成 `evaluate-reading-web-YYYYMMDD-功能名.zip`（ZIP 根目录直接包含 `index.js`、`server.js`、`scf_bootstrap`、`package.json`、`package-lock.json` 和生产 `node_modules/`），使用 `unzip -l` 核验根目录结构，并更新 [cloud-and-ops.md](kb/cloud-and-ops.md) 中的当前部署包文件名。
3. **知识库一致性**：知识库更新遵循 [项目知识库说明](kb/README.md)，更新前必须先读原文；删除/修改功能时直接原地删改对应段落，不留旧规则对比说明；新增内容按语义归位到对应章节；运行中的源码优先于文档。
