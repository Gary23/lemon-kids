# 项目协作约定

- 所有面向用户的回复使用简体中文。
- **入口分流（改内容前先询问并附带推荐）**：除纯问答、只读调研及纯 Git 维护操作（对已完成分支的合并、推送、回退、变基等）外，任何涉及代码、配置、SQL、云函数或业务规则修改的请求，动手前必须先询问用户走 **「开发流程」** 还是 **「简单改动」**，并**主动给出明确推荐及简短理由**。若纯 Git 合并冲突需修改业务代码，或用户要求追加功能，则从该改动起进入分流。
- **开发流程（Full Flow）**：遵循 [`docs/README.md`](docs/README.md) 的 5 步流程，每步开启固定模型与思考强度的子 Agent 执行并落盘阶段文档（`01-需求与方案.md` 至 `05-验收与交付.md`），并在 `01-需求与方案.md` 中固定写入 5 步执行模型计划：
  1. 需求与方案设计：`antigravity` / `gemini-4-neon`（`thought_level: "high"`）
  2. 方案防跑偏审查：`codex` / `gpt-6.2-sol`（`reasoningEffort: "high"`）→ `antigravity` / `gemini-helium`（`thought_level: "medium"`）转述
  3. 开发编码：`antigravity` / `gemini-4-hydrogen`（`thought_level: "high"`）
  4. 代码质量把关：`codex` / `gpt-6.3-astra`（`reasoningEffort: "medium"`）→ `antigravity` / `gemini-helium`（`thought_level: "medium"`）转述
  5. 验收、更新知识库与交付：`antigravity` / `gemini-helium`（`thought_level: "medium"`）
- **简单改动（Fast Track）**：适用于局部文案、UI 微调、明确单点小修复，不创建需求目录；固定由 `antigravity` / `gemini-4-hydrogen`（`thought_level: "medium"`）编码、`codex` / `gpt-6.2-sol`（`reasoningEffort: "medium"`）做独立代码质量把关（经 `antigravity` / `gemini-helium` 转述后汇报）并跑通相关自动测试；如需端侧验证则询问安装并等待人工测试；若影响现行规则则最小化同步 [`docs/kb/`](docs/kb/README.md) 后再提交推送。
- **模型路由与子 Agent 调度**：所有子 Agent 必须读取 [`docs/model-routing.md`](docs/model-routing.md)，严格按固定模型 ID 与思考强度参数调用，并在对应阶段文档头部记录实际调用配置；严禁擅自更改模型或使用未授权模型。
- **ChatGPT 产出强制 Gemini 转述**：凡由 ChatGPT（`codex` / `gpt-*` 系列）模型生成的文档、审查意见、问题清单或报告，落盘为正式阶段文档或向用户汇报前，**必须由 `antigravity` / `gemini-helium`（`thought_level: "medium"`）转述为清晰、通俗易懂的简体中文**。
- **关键节点停顿确认原则**：开发流程在两大关键节点必须停下等待用户明确确认——① **方案拍板节点**（完成「需求与方案设计 + 方案防跑偏审查」后，确认无误再开始编码）；② **验收安装节点**（完成「开发编码 + 代码质量把关」后，汇报质量结果并询问安装测试）。此外，任一步骤遇到需求歧义、现有逻辑冲突、多方案权衡或模型/环境受阻时必须立即停下讨论。人工测试完成前，不得推送远程或标为完成。
- **单应用范围约束**：开发流程每次只覆盖一个应用（或一个独立模块）。涉及多个应用时，按应用拆分为多个独立流程与文档目录；共享模块、云函数、数据库等改动归入受影响应用的流程并注明依赖影响。
- **知识库交付同步**：人工验收通过、提交推送前，必须先读取 [`docs/kb/`](docs/kb/README.md) 相关文档原文，按“原地改写/删除旧述、新增按语义归位、严禁末尾追加”原则最小化更新受影响的模块手册、领域规则、数据/SQL 清单、云函数运维及 [`docs/kb/changelog.md`](docs/kb/changelog.md) 需求台账。
- **腾讯云 SCF 部署包**：修改 `cloud-functions/evaluate-reading/` 中会影响腾讯云 SCF 部署的源码、依赖或启动文件后，结束任务前必须生成一个新的可部署 ZIP。文件名使用 `evaluate-reading-web-YYYYMMDD-功能名.zip`，并保证 ZIP 根目录直接包含 `index.js`、`server.js`、`scf_bootstrap`、`package.json`、`package-lock.json` 和生产依赖 `node_modules/`；生成后必须用 `unzip -l` 核验其根目录结构，并在 [`docs/kb/cloud-and-ops.md`](docs/kb/cloud-and-ops.md) 中更新当前部署包文件名。
- **Android / Gradle 环境隔离**：所有 Android / Gradle 命令（构建、测试、APK 打包）必须使用工作区内的 Gradle 用户目录，避免写入 `~/.gradle` 触发沙箱越界审批：命令前加 `GRADLE_USER_HOME="$PWD/.gradle-system"`；该目录已被 `.gitignore` 忽略，不要改用或删除。
