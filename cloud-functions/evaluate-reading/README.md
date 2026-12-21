# 认字口语评测云函数

部署目标：腾讯云 SCF **Web 函数** `evaluate-reading`。Web 函数通过
`scf_bootstrap` 启动 HTTP 服务，因此控制台没有“执行方法”配置是正常的。

## 环境变量

函数配置中必须包含以下变量（不要使用 `TENCENTCLOUD_*` 前缀，SCF 会拒绝）：

```text
SUPABASE_URL
SUPABASE_SERVICE_ROLE_KEY
LITERACY_STS_SECRET_ID
LITERACY_STS_SECRET_KEY
LITERACY_TENCENT_APP_ID
LITERACY_TENCENT_REGION
DEEPSEEK_API_KEY
```

家长端诊断查询只需额外配置 `LITERACY_CLS_TOPIC_ID`，填写当前 SCF 自定义日志投递所用 CLS 主题的 Topic ID。查询复用已有的 `LITERACY_TENCENT_REGION` 和 `LITERACY_STS_SECRET_ID` / `LITERACY_STS_SECRET_KEY`；主题必须位于该地域，现有 CAM 密钥须获授该主题的 `cls:SearchLog` 权限。无需更换日志投递主题。未配置主题 ID 时该查询动作返回服务不可用，其他动作照常运行。

`LITERACY_TENCENT_REGION` 应填写有效腾讯云地域，例如函数部署在北京时填写 `ap-beijing`。
`DEEPSEEK_API_KEY` 是 DeepSeek 平台创建的 API Key，只配置在 SCF 环境变量中，绝不能写入 APK 或提交到仓库。识字生成固定调用官方当前模型名 `deepseek-v4-flash`，不接受环境变量切换模型。识字接口显式关闭思考模式：该模式不会切换或关闭模型，而是避免短 JSON 请求将全部 `max_tokens: 1600` 消耗在 `reasoning_content`、没有最终 `content`。首次会批量生成；词语含有字库外汉字时，合规项会保留，问题字随后单独重试 9 次（含首次最多 10 次）。第 10 次仍无法生成纯字库词语时，会原样保留 DeepSeek 最后一版词语，但前提是该句子至多含 2 个字库外汉字。整次生成的 DeepSeek 时间预算为 65 秒，防止多字逐个重试时触发 SCF 的 90 秒硬超时。思维链绝不作为生成结果或写入日志。每次 DeepSeek 请求最多等待 20 秒；Supabase 鉴权和数据读取最多等待 15 秒。

点读合成复用已有的百炼环境变量 `AUDIO_LLM_BASE_URL`、`AUDIO_LLM_API_KEY`（可选 `LITERACY_TTS_BASE_URL`、`LITERACY_TTS_API_KEY`、`LITERACY_TTS_MODEL`、`LITERACY_TTS_VOICE_ID` 覆盖），默认模型 `qwen-audio-3.1-tts-flash`、默认音色 `qwen-audio-3.1-tts-flash-judy-2c05466a07e24e1987236c60625d3e20`，按单字 `0.9`、词语 `0.85`、句子 `0.9` 合成 MP3。已移除旧 `generate-literacy-audio` 异步投递、`tencentcloud-sdk-nodejs-scf` 依赖与存库 Storage 清理回滚链路。

## 部署

1. 进入此目录后运行 `npm install --omit=dev`。
2. 运行 `chmod +x scf_bootstrap`，确保启动文件有可执行权限。
3. 将 `index.js`、`server.js`、`scf_bootstrap`、`reading-eval-rules.js`、`audio-llm-client.js`、`tts-client.js`、`package.json`、`package-lock.json`、`node_modules` 压缩为 ZIP（ZIP 根目录必须直接包含这些项）。
4. 在现有 Web 函数的“代码”页上传 ZIP，并保存发布到 `$LATEST`。
5. 访问函数 URL 时仍保持“开放”；函数内部会强制校验 `Authorization: Bearer <Supabase access token>`。

当前已交付部署包为 [`evaluate-reading-web-20261221-char-word-context-tts.zip`](evaluate-reading-web-20261221-char-word-context-tts.zip)：在既有包基础上将 `synthesize_literacy_audio` 单字点读（`targetType === 'character'`）改为结合 `words` 第 1 个有效词拼读为 `“XX的X”`（如 `“朴素的朴”`），句内通过部分 SSML `<speak>XX的<phoneme alphabet="py" ph="...">X</phoneme></speak>` 锁定末尾单字读音，无有效词时回退裸单字并保留单字 SSML，同时将端云单字缓存版本升级为 `qwen-v3`（词语、句子与 `kid-task-app` 保持 `qwen-v1`）。此前已交付部署包为 [`evaluate-reading-web-20261221-polyphone-two-words.zip`](evaluate-reading-web-20261221-polyphone-two-words.zip)：为 `synthesize_literacy_audio` 增加单字唯一目标拼音消歧（优先按当前教学词句语境抽取拼音，通过百炼 SSML `<phoneme alphabet="py" ph="...">` 锁定单音节，消除多音字连读），并将单字缓存版本升级为 `qwen-v2`（词语、句子与 `kid-task-app` 保持 `qwen-v1`）；同时将「智能添加识字」与「帮助过的内容」生成/复用/保存词数收敛为 1～2 个词，且 `normalizeParentPassStarSnapshot` 同时兼容新版 2 词与存量 3 词快照。此前待部署验证包为 [`evaluate-reading-web-20261219-kid-task-tts.zip`](evaluate-reading-web-20261219-kid-task-tts.zip)：在既有包基础上新增 `synthesize_task_audio` 接口，供柠檬任务（`kid-task-app`）按 `taskId` 校验当前孩子 `tasks` 表记录后，复用百炼 `qwen-audio-3.1-tts-flash` 与专属复刻音色（`judy`，`rate=0.9`）将 `title` 与 `description` 用句号拼接并做 200 字符上限截断后合成 MP3 返回（不落库、不写 Storage）。此前包为 [`evaluate-reading-web-20261219-word-rate-085.zip`](evaluate-reading-web-20261219-word-rate-085.zip)（此前初版包为 `evaluate-reading-web-20261218-qwen-tts-point-read.zip`）：新增 `synthesize_literacy_audio` 接口按需调用百炼 `qwen-audio-3.1-tts-flash` 合成点读 MP3 并直接以 Base64 返回客户端缓存（单字 `0.9`、词语 `0.85`、句子 `0.9`），彻底移除 `generate-literacy-audio` 异步投递与存库 Storage 删除/回滚逻辑；无需新增必填环境变量（复用现有 `AUDIO_LLM_BASE_URL` 与 `AUDIO_LLM_API_KEY`），可选清理迁移为 `supabase/sql/20261218_cleanup_literacy_tts_assets.sql`。此前已交付部署包为 [`evaluate-reading-web-20261217-single-char-polyphone.zip`](evaluate-reading-web-20261217-single-char-polyphone.zip)，在 `blind-fuzzy-v2` 基础上为单字朗读（`targetType === 'character'`）启用 `pinyin-pro` 多音字全部合法读音宽容（读出该字任意一个合法读音均判 `PASS`，例如“数”的 `shu4`/`shu3`/`shuo4`、“长”的 `chang2`/`zhang3`、“乐”的 `le4`/`yue4`；词语与句子仍严格按上下文语境读音评判）；无新增环境变量或 SQL 迁移，用户已确认需求完成。此前已交付部署包为 [`evaluate-reading-web-20261216-blind-fuzzy.zip`](evaluate-reading-web-20261216-blind-fuzzy.zip)，将 `evaluate_reading_audio` 定型为“无锚定盲听（`qwen3.5-omni-flash`，冻结 Prompt `blind-fuzzy-v2`，绝不向模型传入目标文本以物理阻断脑补幻觉）+ 服务端可控确定性拼音规则（口径 1：放行平翘舌 `z/zh`、`c/ch`、`s/sh`、前后鼻音 `in/ing`、`en/eng` 与多字词/句非首字自然轻声，音节匹配即通过；明显换字、漏读实义字、杂音/无效语音 100% 拦截；48 条离线实测有效 G1 19/19、明显换字 3/3、漏实义 2/2、弱虚词 2/2、G5 6/6，P50 0.90s）”；无新增环境变量或 SQL 迁移，已完成 SCF 部署与真机人工验收。此前已交付部署包为 [`evaluate-reading-web-20261216-anchored-audit-v3.zip`](evaluate-reading-web-20261216-anchored-audit-v3.zip)，新增 `get_reading_eval_config` 与 `evaluate_reading_audio` 接口，将认字主裁决器升级为“挑错对抗审查员（`qwen3.5-omni-flash`，冻结 Prompt `anchored-audit-v1`）+ 单字拼音自洽兜底”，超时/限流/异常统一返回中性重试 `RETRY_NEUTRAL`（绝不走 ASR 自动放行），音频仅在内存流转零留存。部署前需在 SCF 环境变量中配置 `AUDIO_LLM_BASE_URL`、`AUDIO_LLM_API_KEY`、`AUDIO_LLM_MODEL=qwen3.5-omni-flash`（可选 `READING_EVAL_MODE=blind_llm|legacy_soe`，默认 `blind_llm`），无新增 SQL 迁移；已随认字端完成 Pad 真机人工测试。此前已交付部署包为 [`evaluate-reading-web-20261206-recognized-date.zip`](evaluate-reading-web-20261206-recognized-date.zip)，为 `save_recognized_literacy_tasks` 和 `save_helped_character` 增加可选的 `recognizedDate`（`YYYY-MM-DD`，北京时间且不能晚于今天）校验与落库透传：选历史日期时写入对应日期的 `recognized_at`（并同步根任务 `learned_at`），选今天或不传时保持实时 `now()` 兼容旧版客户端。部署前须先执行 `supabase/sql/20261206_recognized_character_custom_date.sql` 与核验脚本；已随认字端完成 Pad 真机人工测试。此前待部署包 [`evaluate-reading-web-20261119-grouped-word-rollback.zip`](evaluate-reading-web-20261119-grouped-word-rollback.zip) 新增认字朗读失败诊断原因 `nonzero_match_tag`、`missing_match_tag`，规则版本为 `match-tag-0-pron-accuracy-60-50-30-v2`；历史原因仍可接收。此前已交付包 `evaluate-reading-web-20261019-smart-add-preview-format.zip` 包含智能添加识字预览的句子格式兼容、格式诊断，以及此前的认字失败诊断上报与家长受控查询。预览生成器接受 DeepSeek 返回的非空字符串句子或 `{text}` 对象，统一为 `{text}` 后执行目标字及字库校验；保存入口仍要求对象句子。格式失败与字库越界分别返回对应提示，日志只记录目标字、失败类别和字段类型。用户已上传部署包并确认 Pad 人工测试通过。查询复用现有腾讯云地域和 CAM 密钥，按固定事件检索 CLS 日志，再由服务端核对孩子哈希并解析 `SCF_Message`；因此事件名须可检索，哈希无需单独建立全文索引。现有 CAM 密钥须获授该主题 `cls:SearchLog` 权限。若家长端提示“诊断日志查询服务暂不可用”，在函数运行日志中检索 `READING_DIAGNOSTIC_CLS_SEARCH_FAILED` 的 `code`、`requestId`。若家长端成功刷新但显示空记录，检索 `READING_DIAGNOSTIC_CLS_EMPTY` 的各阶段计数及结构计数 `shapes`；该日志不含日志正文、密钥、孩子 ID 或哈希。缺少主题 ID 时家长端提示服务未配置。

此前交付包 `evaluate-reading-web-20261010-helped-recognized-check.zip` 包含帮助记录的已认识状态检查。部署前需执行 `supabase/sql/20261009_helped_character_recognized_content.sql`；补充功能无新增 SQL 迁移。既有认字迁移之后已按顺序执行 `supabase/sql/20260823_literacy_phonetic_assets.sql`、`supabase/sql/20260823_literacy_phonetic_asset_lifecycle_atomic.sql`、`supabase/sql/20260827_smart_add_recognized_literacy_tasks.sql`、`supabase/sql/20260827_smart_add_recognized_existing_task_fix.sql`、`supabase/sql/20260903_literacy_practice_progress_sync.sql`、`supabase/sql/20260907_literacy_daily_task_snapshot.sql`、`supabase/sql/20260912_smart_add_recognized_to_pending.sql`、`supabase/sql/20260920_literacy_parent_pass_records.sql`；智能添加可在同一事务中创建根任务并立即转入已认识，同时仅限制未完成同字任务，允许保留和再次创建已完成历史任务；已认识字重新添加到待认识时会原子删除旧已认识记录及其音素资产，再写入新的待认识任务，重新添加到已认识时则更新收录时间置顶。朗读进度迁移创建同码多设备共享的当天进度表，任务快照迁移固定同一孩子当天各 Pad 展示的待认识任务及顺序；家长通过记录会保存点击前的星级快照、同步补满进度并允许当天撤销恢复，删除和清空操作会严格按当前登录孩子的范围执行。TTS 生成结果会同时回写已认识记录。评测函数使用的 CAM 身份仍需具有目标 `generate-literacy-audio` 函数的 `scf:InvokeFunction` 权限。

待认识内容保存后会在本次请求内立即生成音素。遗留 `pending` 和可重试 `failed` 的低频兜底由独立事件函数
[`generate-literacy-phonetics`](../generate-literacy-phonetics/README.md) 每 30 分钟处理；不要为本 Web 函数配置携带后台密钥的定时 HTTP 请求。

部署后的验收：确认 `evaluate-reading` 新包上传并发布后，在认字端长按单字、词语、句子应正常播放百炼音色（且再次长按直接命中本地缓存）；执行“已认识字存库”不再受 Storage 音频清理阻断。

## 当前接口契约

所有请求为 `POST` JSON，并必须带上述 Bearer Token。

`synthesize_literacy_audio`：核验当前孩子教学目标后调用百炼 `qwen-audio-3.1-tts-flash` 合成 MP3（单字 `rate=0.9`、词语 `rate=0.85`、句子 `rate=0.9`），返回 `{ audioBase64, mimeType, cacheKey, voiceId, model, rate }`。

`synthesize_task_audio`：接收 `{ action: "synthesize_task_audio", taskId }`，校验 `taskId` UUID 及当前登录孩子 `tasks` 表归属（`deleted_at is null`），将数据库中的 `title` 与 `description` 用句号拼接并截断至 200 字符后调用百炼 `qwen-audio-3.1-tts-flash`（专属复刻音色 `judy`、`rate=0.9`）合成 MP3，返回 `{ audioBase64, mimeType, cacheKey, voiceId, model, rate }`。

失败评测完成后，认字端以 `record_failed_reading_diagnostic` 上报 `attemptId`、教学目标定位、标红位置、原因、文本模式及腾讯逐项白名单字段；新记录可附经敏感字段剔除、64 KiB 大小限制的腾讯评测 JSON 和保存状态，旧记录无法补齐。函数核对登录孩子和教学内容，只向 SCF 日志写入 `READING_EVAL_FAILED` 单行 JSON；上报失败不影响朗读。家长端用 `list_failed_reading_diagnostics` 与 `childId` 查询本家庭孩子近 24 小时最多 50 条，服务端校验家长身份与家庭关系，并用 CLS 只读凭证查询固定主题。日志可能延迟，腾讯 `Word` 字段不能当作实际语音转写。此查询接口不接受客户端提供 CLS 语句或主题 ID。

Android 进入认字页时先调用一次 `issue_credentials` 领取 STS；凭证有效期为
30 分钟，客户端在剩余不足 5 分钟时刷新，因此同一认字页内最多约每 25 分钟
领取一次。字、词、句均复用该凭证，但每一次录音仍是独立的腾讯实时评测。

```json
{
  "action": "issue_credentials"
}
```

`issue_session` 保留给旧版客户端兼容使用；新版客户端不再按每个字、词、句分别
调用它。

认字端“我的 → 智能添加识字”先调用 `preview_literacy_tasks`：输入只允许汉字，去重后每次最多 12 个。DeepSeek 只返回字、词、句文本，预览页仅允许编辑词句。保存时服务端会在同一数据库事务内创建待认识任务及 `pending` 音素资产；随后用 `pinyin-pro` 按完整词句生成腾讯数字拼音，例如“组长”为 `zu3 zhang3`，“长城”为 `chang2 cheng2`。轻声位置保存为 `null`，绝不伪造 `0`、`5` 或一声。长按词、句中的任意字时，云函数仍会实时查询 `known_characters`：在字库内才写入帮助请求表，字库外字直接返回 `skipped`，不留记录。

家长确认后，客户端可调用 `save_literacy_tasks` 添加到待认识，或调用 `save_recognized_literacy_tasks` 添加到已认识；两者均提交原输入字和未删除的 `items`，`save_recognized_literacy_tasks` 可选传 `recognizedDate`（`YYYY-MM-DD`，北京时间且不晚于今天）。后者对新字仍创建同样的根任务，再在同一数据库事务中强制复用完成迁移并进入 `recognized_characters`（选历史日期时同步写入 `recognized_at` 与根任务 `learned_at`），不会因点读状态进入字库；输入已认识字时仅更新其收录时间为选定日期（默认置顶到今天）。输入已认识字并保存到待认识时，会在同一数据库事务中删除旧 `recognized_characters` 记录及其音素资产，再创建新的待认识任务。服务端会重新读取最新字库用于标记和字词句校验；字库已有字、以及历史上已完成的同字任务，仍可再次写入 `child_literacy_characters`。仅未完成的同字任务会以“待认识”提示跳过；删除的整组也不会提交或写入。成功写入后，会立即以异步事件定向触发每条新任务的音频生成；客户端不会等待 MP3 合成完成，原定时扫描不受影响。

```json
{
  "action": "preview_literacy_tasks",
  "characters": "春夏秋冬"
}
```

```json
{
  "action": "save_literacy_tasks",
  "characters": "春夏秋冬",
  "items": [{"character":"春","words":[{"text":"春天"}],"sentence":{"text":"春天来了我们一起看花"}}]
}
```

```json
{
  "action": "save_recognized_literacy_tasks",
  "characters": "春夏秋冬",
  "recognizedDate": "2026-12-05",
  "items": [{"character":"春","words":[{"text":"春天"}],"sentence":{"text":"春天来了我们一起看花"}}]
}
```

```json
{
  "action": "issue_session",
  "literacyCharacterId": "字任务 UUID",
  "targetType": "character",
  "contentSource": "task"
}
```

`targetType` 还可以是 `word` 或 `sentence`；句子模式额外需要 `sentenceText`（它只能匹配所选数据源中已有句子）。服务端始终从 Supabase 的实际教学内容读取文字。

`contentSource` 默认为 `task`，从认字任务读取内容；设为 `recognized` 时，`literacyCharacterId` 为 `recognized_characters.id`，服务端从该独立已认识字记录读取字、词、句。两类来源都可正常领取评测会话；求助记录的归属由新迁移支持两种来源，是否写入则由被长按字的字库状态决定。

词组逐词评测时，客户端会额外携带 `wordText`，例如 `"白霜"`。该字段只能精确匹配当前识字任务数据库内已有的一项词语；云函数会只为这一个词生成 `REF_TEXT`。这样三个词会使用三个独立的腾讯会话，不会再把连续朗读音频交给同一次评测。

每次朗读的原始对错结果不持久化；当天的星星及“已读/未读”先按天保存在孩子端本地，并静默调用 `record_literacy_practice_progress` 写入数据库。上传失败会留在本地并于下次首页加载时重试，上传请求不会阻塞下一轮朗读；首页同时调用 `get_literacy_practice_progress` 合并同一绑定码其他设备的当天进度。应用次日启动会清理本地当天进度，服务端读取也只返回北京时间当天的数据。未学习任务中主字读对 3 次、每个词读对 2 次、每个句子读对 1 次；全部达标后客户端调用 `complete_literacy_character`，并首次写入 `child_literacy_characters.learned_at`。若本次学习中曾长按**主字**播放音频，云函数会复制主字及其音频元数据、字词句，幂等写入 `recognized_characters`；若未长按主字，则直接幂等写入 `known_characters`。词、句中的长按不影响该判断。已认识字复习仅展示字、词：列表按 `recognized_at` 从近到远取最近 24 个，前 8 个主字读 3 次、中间 8 个读 2 次、后 8 个读 1 次；每个词始终读 1 次，不调用此完成接口或更新数据表。

当天朗读进度接口：

```json
{"action":"get_literacy_practice_progress"}
```

```json
{"action":"record_literacy_practice_progress","literacyCharacterId":"字任务或已认识字 UUID","contentSource":"task","targetType":"word","itemOrder":0,"wordText":"春天","correctReadings":2}
```

记录接口会从数据库重新校验字、词、句及其顺序，并以最大值合并同一学习项的累计次数，避免多设备请求使进度倒退。

当腾讯评测误判、家长在字词句弹层点击“通过”并二次确认时，客户端会先调用 `record_parent_pass`，服务端校验当前字归属和快照文本后，将**补星前**的字、词、句星级以及服务端时间写入 `literacy_parent_pass_records`，并将全部可见项的满星状态写入当天共享进度；因此另一台 Pad 点击刷新后也会显示满星。通过记录页面可撤销当天、该字最新的一条通过记录：`undo_parent_pass` 会按审计快照精确恢复星级、保留记录并标记 `undone_at`，其它 Pad 刷新时会先应用该恢复值再合并普通朗读进度。已因通过而完成收录的待认识任务不能仅靠星级撤销，需按重新学习流程处理。该表仅允许孩子读取自己的记录，客户端没有直接写、改、删权限；单条删除和清空均须经云函数按当前登录孩子的 `child_id` 限定后执行。部署前须先执行（或对已部署环境补执行）`supabase/sql/20260920_literacy_parent_pass_records.sql`。

```json
{
  "action": "record_parent_pass",
  "literacyCharacterId": "待认识任务或已认识字 UUID",
  "contentSource": "task",
  "starSnapshot": {
    "character": {"text": "春", "earned": 1, "required": 3},
    "words": [{"text": "春天", "earned": 0, "required": 2}],
    "sentences": [{"text": "春天来了", "earned": 0, "required": 1}]
  }
}
```

```json
{"action":"delete_parent_pass","recordId":"通过记录 UUID"}
```

```json
{"action":"undo_parent_pass","recordId":"今天的通过记录 UUID"}
```

```json
{"action":"clear_parent_pass_records"}
```

```json
{
  "action": "complete_literacy_character",
  "literacyCharacterId": "字任务 UUID",
  "hasCharacterAudioPointRead": false
}
```

`hasCharacterAudioPointRead` 仅表示主字是否被长按点读；传 `true` 时收录到已认识字表，传 `false` 时直接写入字库。旧版客户端未传此字段时，为兼容既有发布版本，云函数仍按 `true` 处理。该动作依赖 `supabase/sql/20260804_recognized_characters.sql` 已执行。

已认识字列表的“存库”调用会先将这条记录写入 `known_characters`（同字重复操作不会重复写入），再同步删除关联教学音频。只有全部对象删除且复习记录物理移除后，认字端才会收到成功提示；系统转入记录会同时覆盖原认字任务的字、词、句音频，手工/导入记录仅覆盖自身。Storage 暂时失败会让本次请求返回失败：函数会删除本次新增的字库记录、恢复复习数据及尚未删除音频的原状态，不投递后台清理；由孩子再次点击“存库”发起新的尝试。若同字在本次操作前已存在于字库，则保留该历史字库记录：

```json
{
  "action": "archive_recognized_character",
  "recognizedCharacterId": "已认识字 UUID"
}
```

已认识字列表的“置顶”调用仅更新当前孩子该条记录的 `recognized_at` 为当前时间，用于重新进入首页三天学习周期，不改动字词句或音频资产：

```json
{
  "action": "top_recognized_character",
  "recognizedCharacterId": "已认识字 UUID"
}
```

长按词句中的某个汉字、请求系统读出正确发音时，客户端调用：

```json
{
  "action": "record_help_request",
  "literacyCharacterId": "字任务 UUID",
  "targetType": "sentence",
  "sentenceText": "已有句子全文",
  "character": "行",
  "characterIndex": 2
}
```

云函数会重新从数据库确认该字任务、朗读内容和字符位置，再写入
`child_literacy_character_help_requests`，但并非每次长按都会写入：无论从待认识还是已认识列表进入，也无论长按主字、词或句，只有该被长按的字已存在于 `known_characters`（字库）时才记录；字库外汉字只朗读，不留下记录。记录会同时保存完整词/句、被长按的汉字和它在内容中的位置；同一内容点到不同位置会分别保留，客户端可在“帮助过的内容”中精确高亮当时点击的字。部署前需执行 `supabase/sql/20260806_literacy_help_request_clicked_character.sql`；如需在客户端删除单条记录，还需执行 `supabase/sql/20260810_literacy_help_request_delete.sql`。

“帮助过的内容”将标红字加入已认识时，客户端先用 `check_helped_character` 按当前孩子和帮助记录 ID 检查 `recognized_characters`。已认识则只提示，无收录、置顶或删除；仅在字库中的字仍可继续。未认识时用 `preview_helped_character` 优先读取该字完整历史词句，缺失时由 DeepSeek 生成；编辑后用 `save_helped_character` 收录。保存接口再次检查已认识冲突，成功后客户端仅删除被点击的帮助记录，删除失败可单独重试。同字的其他帮助记录不变。三个动作均需 Bearer Token，且只接受当前孩子的有效帮助记录。

```json
{"action":"check_helped_character","helpRequestId":"帮助记录 UUID"}
```

```json
{"action":"preview_helped_character","helpRequestId":"帮助记录 UUID"}
```

```json
{"action":"save_helped_character","helpRequestId":"帮助记录 UUID","recognizedDate":"2026-12-05","items":[{"character":"春","words":[{"text":"春天"}],"sentence":{"text":"春天来了"}}]}
```

## 评测模式

主字评测继续以腾讯 `TEXT_MODE=0` 传递汉字原文。词、句朗读前，Android 调用 `prepare_evaluation`；服务端只从对应的 `ready` 音素资产组装 `TEXT_MODE=1` 的 `wordList` JSON 并返回 `{ refText, textMode: 1 }`。资产未就绪时返回“正在准备发音”，客户端不得回退到 `TEXT_MODE=0`。客户端不再拼接 `RefText`、补一声或传递 `F_TDET=false`；服务端也不会开启腾讯的声调检测命令，因此声调不参与正误判断，而多音字的声母、韵母会按指定参考音严格区分。
