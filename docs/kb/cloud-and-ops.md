# 云函数、Edge Function 与运维指南

## 1. 腾讯云 SCF Web 函数：`evaluate-reading`

- **源码目录**：`cloud-functions/evaluate-reading/`（核心文件：`index.js`、`server.js`、`scf_bootstrap`、`reading-eval-rules.js`、`audio-llm-client.js`、`tts-client.js`）
- **运行时与入口**：腾讯云 SCF Web 函数（`scf_bootstrap` 启动 `server.js`），函数 URL 保持开放，内部强制校验 `Authorization: Bearer <Supabase access token>`；路由器根据 JSON `body.action` 分发。

### 核心 `action` 契约

| 分组 | `action` | 关键规则与模型 |
| --- | --- | --- |
| 朗读评测与进度 | `get_reading_eval_config`、`evaluate_reading_audio`、`get_literacy_practice_progress`、`record_literacy_practice_progress` | 主链路使用 `qwen3.5-omni-flash` 无锚定盲听（`blind-fuzzy-v2` + 单字多音字宽容），异常统一返回 `RETRY_NEUTRAL`；保留 `READING_EVAL_MODE=legacy_soe` 及 `issue_credentials`/`issue_session`/`prepare_evaluation` 回退（旧 `match-tag-0-pron-accuracy-60-50-30-v2`） |
| 点读与任务语音合成 | `synthesize_literacy_audio`、`synthesize_task_audio` | 调用百炼 `qwen-audio-3.1-tts-flash`（专属音色 `judy`）合成 MP3 以 Base64 返回不落库。认字：单字 `0.9`（有有效词时拼读 `“XX的X”` + 部分 SSML，缓存 `qwen-v3`）、词 `0.85`、句 `0.9`（`qwen-v1`）；任务端：`title + description` 句号拼接截断 `200` 字（`rate=0.9`） |
| 智能添加与求助收录 | `preview_literacy_tasks`、`save_literacy_tasks`、`save_recognized_literacy_tasks`、`record_help_request`、`check_helped_character`、`preview_helped_character`、`save_helped_character` | 固定调用 `deepseek-v4-flash`（显式关闭思考模式、单次 `20s` / 整次 `65s` 预算、单字重绘最多 `9` 次）；词数限制 `1～2` 个，句子最多 2 个字库外汉字；`save_recognized_literacy_tasks` 与 `save_helped_character` 支持传北京时间 `recognizedDate`（不晚于今天） |
| 已认识转待认识 | `preview_recognized_to_pending`、`move_recognized_to_pending` | 孩子只取 JWT，按 `recognizedCharacterId` 校验原卡归属；预览总预算 `90s`（含 DeepSeek `65s`）、提交 `25s`；同字未完成冲突返回 `409 PENDING_CONFLICT`、原卡失效返回 `404 RECOGNIZED_NOT_FOUND`、生成不完整 `422 GENERATION_INCOMPLETE`、词句校验 `400 INVALID_CONTENT`、当日组变更 `409 DAILY_GROUP_CHANGED`、内部错误 `500 INTERNAL_ERROR`（`HttpError.businessCode` 白名单，不透传 Node/SDK 错误码）；移动写 RPC 后按 `pending + 新任务 ID` 精准领取音素资产，整套 `ready` 返回 `phoneticStatus: "ready"`，否则仍为 `201 + "pending_retry"` |
| 任务/通过/音素管理 | `complete_literacy_character`、`archive_recognized_character`、`top_recognized_character`、`record_parent_pass`、`undo_parent_pass`、`delete_parent_pass`、`clear_parent_pass_records`、`get_phonetic_assets`、`save_phonetic_asset`、`generate_phonetic_assets`、`run_phonetic_backfill` | `archive_recognized_character` 存库并物理移除复习记录；`record_parent_pass` 兼容 2 词与 3 词星级快照、与 `undo_parent_pass` 均改为原子 `apply_literacy_parent_pass` RPC；`undo_parent_pass` 仅撤销当天最新记录；音素全局/精准领取与完成/失败回写均必须携带 `claim_token`（缺失或过期令牌写回被拒） |
| CLS 诊断日志 | `record_failed_reading_diagnostic`、`list_failed_reading_diagnostics` | 认字端上报脱敏 `READING_EVAL_FAILED`（上限 `64 KiB`）；家长端校验家庭关系后查询固定 CLS 主题近 24 小时最多 50 条 |

### 环境变量与排障

- **必填变量**（禁止使用 `TENCENTCLOUD_*` 前缀）：
  - `SUPABASE_URL`、`SUPABASE_SERVICE_ROLE_KEY`
  - `LITERACY_STS_SECRET_ID`、`LITERACY_STS_SECRET_KEY`、`LITERACY_TENCENT_APP_ID`、`LITERACY_TENCENT_REGION`（如 `ap-beijing`）
  - `DEEPSEEK_API_KEY`
  - `AUDIO_LLM_BASE_URL`、`AUDIO_LLM_API_KEY`（可选 `AUDIO_LLM_MODEL=qwen3.5-omni-flash`、`READING_EVAL_MODE=blind_llm|legacy_soe`、`LITERACY_TTS_*` 覆盖）
  - 家长端诊断额外需要 `LITERACY_CLS_TOPIC_ID`（CAM 密钥须具 `cls:SearchLog` 权限）
- **诊断排障日志**：
  - 家长端提示“诊断日志查询服务暂不可用” → 在 SCF 日志查 `READING_DIAGNOSTIC_CLS_SEARCH_FAILED` 的 `code`、`requestId`。
  - 家长端刷新为空 → 查 `READING_DIAGNOSTIC_CLS_EMPTY` 的阶段计数与 `shapes`。

### 打包与部署规范（见 [AGENTS.md](../../AGENTS.md)）

1. 进入 `cloud-functions/evaluate-reading/` 运行 `npm install --omit=dev` 并确保 `chmod +x scf_bootstrap`。
2. 打包为 `evaluate-reading-web-YYYYMMDD-功能名.zip`，ZIP 根目录必须直接包含 `index.js`、`server.js`、`scf_bootstrap`、`reading-eval-rules.js`、`audio-llm-client.js`、`tts-client.js`、`package.json`、`package-lock.json` 与 `node_modules/`，并用 `unzip -l` 核验后更新下方的当前部署包记录。
3. 上传至腾讯云 SCF Web 函数发布 `$LATEST`，保持 URL“开放”。
4. **当前已交付部署包**：[`evaluate-reading-web-20261231-recognized-to-pending.zip`](../../cloud-functions/evaluate-reading/evaluate-reading-web-20261231-recognized-to-pending.zip)。

---

## 2. 腾讯云 SCF 事件函数：`generate-literacy-phonetics`

- **源码目录**：`cloud-functions/generate-literacy-phonetics/`（`index.js`、`package.json`、`package-lock.json`、`node_modules/`）
- **定位**：Node.js 18 事件函数（`index.main_handler`，256 MB / 30s），无 Web URL；由定时触发器 `literacy-phonetic-backfill-30min` 每 30 分钟触发（`{"action":"generate","limit":50}`），低频兜底遗留 `pending`、满 5 分钟后可重试的 `failed` 与超时 `processing` 音素资产；领取后必须携带 `claim_token` 回写（逐条异常隔离）。
- **环境变量**：`SUPABASE_URL`、`SUPABASE_SERVICE_ROLE_KEY`。
- **当前部署包**：[`generate-literacy-phonetics-20261231-recognized-to-pending.zip`](../../cloud-functions/generate-literacy-phonetics/generate-literacy-phonetics-20261231-recognized-to-pending.zip)。

---

## 3. Supabase Edge Function：`family-video-drive`

- **源码目录**：`supabase/functions/family-video-drive/index.ts`
- **定位**：代理 123 云盘 OpenAPI（`/api/v1/access_token`、`/api/v2/file/list`、`/api/v1/file/download_info`），客户端不持有云盘凭证。支持 `connection_status`、`connect`、`browse`、`sync_collection`、`playback_url`、`folder_cover`。
- **部署命令**：`supabase functions deploy family-video-drive --project-ref <project-ref> --no-verify-jwt`（函数内自行校验 Supabase JWT 与 `users.family_id`；未登录请求须返回 HTTP 401）。
- **Secrets**：`PAN123_CLIENT_ID`、`PAN123_CLIENT_SECRET`（`SUPABASE_URL` 与 `SUPABASE_SERVICE_ROLE_KEY` 由运行时注入）。
- **运行边界**：必须先执行 `20260921_family_video_drive_token_cache.sql`；Token 按“Edge 内存 → `video_drive_token_cache` → 重新授权”三级复用；429/5xx 或超时重试最多 1 次（500ms），单页读 `25s`/常规 `20s`，总预算 `85s`（同步 `55s`）。

---

## 4. 离线基准与调试工具

- **认字评测离线基准套件**（[tools/reading-eval-benchmark/README.md](../../tools/reading-eval-benchmark/README.md)）：
  - 66 条真实录音用例（[TEST-CASES.md](../../tools/reading-eval-benchmark/TEST-CASES.md) / [BENCHMARK-SUMMARY.md](../../tools/reading-eval-benchmark/BENCHMARK-SUMMARY.md)）。
  - 生产回归门禁：任何 `BLIND_SYSTEM_PROMPT` 或 `qwen3.5-omni-flash` 模型版本上线前，须跑 `--only-recorded --groups B-Blind --model <新模型> --repeat 5` 回归确认无锚定放水与拦截率回退。
- **监控端 Debug 闹钟触发器**：见 [modules/kid-monitor-app.md](modules/kid-monitor-app.md)。
- **任务端本地调试包脚本**：`kid-task-app/scripts/build-local-debug.sh --url http://<IP>:54421`（先跑 `:shared` 与 `:kid-task-app` 单测再构建 `.local` APK）。
