'use strict';

/**
 * 腾讯云 SCF Web 函数：认字口语评测的可信服务端。
 *
 * 路由由 JSON body.action 区分：
 * - issue_credentials：验证 Supabase JWT 后签发短期腾讯临时凭证。凭证在认字页内
 *   复用，参考文本仍由客户端从已授权读取的教学内容中按当前字、词、句单独传给腾讯。
 * - issue_session：旧版客户端兼容接口；同时校验指定教学内容并签发短期凭证。
 * - synthesize_literacy_audio：按当前孩子已授权教学内容调用百炼 Qwen-Audio-TTS 实时合成 MP3，不落库。
 * - record_failed_reading_diagnostic：鉴权并核对教学目标后，输出失败评测诊断日志。
 * - list_failed_reading_diagnostics：核对家长家庭关系后，从 CLS 查询最近诊断日志。
 * - record_help_request：按被长按的字是否属于对应字库，记录孩子请求朗读的动作。
 * - get_literacy_practice_progress / record_literacy_practice_progress：读写当天字、词、句朗读进度，供同码多设备同步。
 * - record_parent_pass / undo_parent_pass：记录家长手动通过前的星级并同步补满；撤销时按快照精确恢复。
 * - delete_parent_pass / clear_parent_pass_records：删除当前孩子自己的家长通过审计记录。
 * - complete_literacy_character：本地完成字、词、句练习后，按主字是否点读转入已认识字表或字库。
 * - archive_recognized_character：将一条已认识字存入字库，并移除其复习卡与音素资产。
 * - preview_literacy_tasks：基于字库和输入汉字生成可编辑的词、句预览。
 * - check_helped_character：确认帮助记录的目标字是否已在当前孩子的已认识列表。
 * - save_literacy_tasks：校验家长确认后的预览内容并创建待认识任务。
 * - save_recognized_literacy_tasks：先创建任务，再在同一数据库事务内转入已认识字。
 *
 * 所有朗读文字均以 Supabase 数据为准；绝不信任客户端上传的内容。
 */
const tencentcloud = require('tencentcloud-sdk-nodejs-sts');
const StsClient = tencentcloud.sts.v20180813.Client;
const { pinyin } = require('pinyin-pro');
const crypto = require('crypto');
const ClsClient = require('tencentcloud-sdk-nodejs-cls').cls.v20201016.Client;
const {
  PROMPT_VERSION,
  chineseChars,
  evaluateBlindFuzzyDecision,
  isValidRecheckSegment
} = require('./reading-eval-rules');
const {
  resolveAudioLlmConfig,
  callAudioLlmBlind
} = require('./audio-llm-client');
const {
  resolveLiteracyTtsConfig,
  synthesizeLiteracySpeech,
  synthesizeTaskSpeech
} = require('./tts-client');

const SUPABASE_URL = requiredEnv('SUPABASE_URL').replace(/\/$/, '');
const SUPABASE_SERVICE_ROLE_KEY = requiredEnv('SUPABASE_SERVICE_ROLE_KEY');
const STS_SECRET_ID = requiredEnv('LITERACY_STS_SECRET_ID');
const STS_SECRET_KEY = requiredEnv('LITERACY_STS_SECRET_KEY');
const TENCENT_APP_ID = Number(requiredEnv('LITERACY_TENCENT_APP_ID'));
const TENCENT_REGION = requiredEnv('LITERACY_TENCENT_REGION');
const DEEPSEEK_API_URL = 'https://api.deepseek.com/chat/completions';
// 识字内容固定使用 Flash 模型，避免函数环境变量意外切换到 Pro 模型。
const DEEPSEEK_MODEL = 'deepseek-v4-flash';
const MAX_GENERATED_CHARACTERS_PER_REQUEST = 12;
const MAX_LITERACY_WORDS_PER_CHARACTER = 2;
// 首次先批量生成；其中词语越界的字再逐个请求九次。这样一个字最多有十次机会，
// 同时不会让某个字的失败拖累同批已经合规的结果。
const DEEPSEEK_PER_CHARACTER_RETRY_COUNT = 9;
// 识字生成是受严格字库和格式约束的短 JSON 任务。实测在 1600 token 的响应上限内，
// 思考模式会将全部预算消耗在 reasoning_content，导致没有最终 content；因此这里
// 保持同一个 V4 Flash 模型，但显式关闭思考模式，把预算全部留给可校验的最终 JSON。
const DEEPSEEK_MAX_TOKENS = 1_600;
// Web 函数的总超时为 90 秒。单次上游调用必须主动截止，避免某次重试一直等待到
// 平台强制终止；平台终止会让客户端只能收到无业务语义的 433。
const DEEPSEEK_REQUEST_TIMEOUT_MILLIS = 20_000;
// 多个字都需要逐字修复时，仍要给鉴权和返回响应预留时间，不能再次触发 SCF 的
// 90 秒硬超时。正常的快速校验失败仍可完成一个字的十次生成尝试。
const DEEPSEEK_GENERATION_BUDGET_MILLIS = 65_000;
// Supabase 调用同样必须主动超时。否则鉴权或字库读取连接卡住时，函数仍会被
// SCF 在 90 秒后强制终止，并在客户端表现为没有业务语义的 433。
const SUPABASE_REQUEST_TIMEOUT_MILLIS = 15_000;
const MAX_UPLOAD_AUDIO_BASE64_CHARS = 820_000; // 约 600KB 原始 WAV
const AUDIO_LLM_TIMEOUT_WORD_MS = 2_800;
const AUDIO_LLM_TIMEOUT_SENTENCE_MS = 4_300;

function requiredEnv(name) {
  const value = process.env[name];
  if (!value) throw new Error(`缺少 SCF 环境变量 ${name}`);
  return value;
}

function response(statusCode, body) {
  return {
    statusCode,
    headers: { 'content-type': 'application/json; charset=utf-8' },
    body: JSON.stringify(body)
  };
}

function requestBody(event) {
  if (!event.body) return {};
  if (typeof event.body === 'object') return event.body;
  try { return JSON.parse(event.body); } catch (_) { throw new HttpError(400, '请求 JSON 格式不正确'); }
}

function bearer(event) {
  const headers = event.headers || {};
  const authorization = headers.authorization || headers.Authorization;
  if (!authorization || !authorization.startsWith('Bearer ')) {
    throw new HttpError(401, '缺少登录凭证');
  }
  return authorization.slice('Bearer '.length).trim();
}

/**
 * 历史音素回填不应依赖某个孩子的短期登录态。该入口只接受部署时单独配置的密钥，
 * 便于安全地由运维脚本或定时 HTTP 调用持续处理队列；未配置密钥时入口默认关闭。
 */
function requirePhoneticBackfillKey(event) {
  const expected = process.env.LITERACY_PHONETIC_BACKFILL_KEY;
  if (!expected) throw new HttpError(503, '未配置音素回填密钥，后台回填入口未启用');
  const headers = event.headers || {};
  const received = headers['x-phonetic-backfill-key'] || headers['X-Phonetic-Backfill-Key'];
  if (typeof received !== 'string') throw new HttpError(401, '缺少音素回填密钥');
  const expectedBuffer = Buffer.from(expected, 'utf8');
  const receivedBuffer = Buffer.from(received, 'utf8');
  if (expectedBuffer.length !== receivedBuffer.length || !crypto.timingSafeEqual(expectedBuffer, receivedBuffer)) {
    throw new HttpError(401, '音素回填密钥不正确');
  }
}

class HttpError extends Error {
  constructor(statusCode, message, businessCode) { super(message); this.statusCode = statusCode; this.businessCode = businessCode; }
}

const businessCodes = new Set([
  'RECOGNIZED_NOT_FOUND', 'PENDING_CONFLICT', 'INVALID_CONTENT',
  'GENERATION_INCOMPLETE', 'DAILY_GROUP_CHANGED', 'INTERNAL_ERROR'
]);

function requestTimeout(deadline) {
  const remaining = Math.min(SUPABASE_REQUEST_TIMEOUT_MILLIS, deadline - Date.now());
  if (remaining <= 0) throw new HttpError(504, '请求超时，请稍后重试');
  return remaining;
}

function missingRecognized() {
  return new HttpError(404, '该字已不在已认识列表中，请刷新', 'RECOGNIZED_NOT_FOUND');
}

function pendingConflict() {
  return new HttpError(409, '该字已在待认识列表中，无需重复添加', 'PENDING_CONFLICT');
}

function postJson(body) {
  return { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) };
}

async function recognizedToPending(childId, body, preview, start) {
  const deadline = start + (preview ? 89000 : 20000);
  const id = requireUuid(body.recognizedCharacterId, 'recognizedCharacterId').toLowerCase();
  const rows = await supabase(`recognized_characters?id=eq.${id}&child_id=eq.${encodeURIComponent(childId)}&select=id,family_id,character&limit=1`, {}, deadline);
  if (Array.isArray(rows) && !rows.length) throw missingRecognized();
  if (!Array.isArray(rows) || rows.length !== 1 || rows[0]?.id !== id) throw new Error('原卡查询结果异常');
  const { character, family_id: familyId } = rows[0];
  if (typeof character !== 'string' || !/^[一-鿿]$/.test(character) || (!preview && !familyId)) {
    throw new HttpError(400, '原卡信息不完整，请刷新', 'INVALID_CONTENT');
  }
  const [allowed, pending] = await Promise.all([
    loadKnownCharacterSet(childId, deadline),
    supabase(`child_literacy_characters?child_id=eq.${encodeURIComponent(childId)}&character=eq.${encodeURIComponent(character)}&learned_at=is.null&select=id&limit=1`, {}, deadline)
  ]);
  if (!Array.isArray(pending)) throw new Error('待认识查询异常');
  if (pending.length) throw pendingConflict();
  allowed.add(character);
  if (preview) {
    try {
      const tasks = await generateWithDeepSeek([character], allowed, deadline);
      if (tasks?.length !== 1 || tasks[0]?.character !== character ||
          ![1, 2].includes(tasks[0].words?.length) || !tasks[0].sentence?.text) throw new Error('生成不完整');
      console.info('转待认识预览', { quality: literacyTaskQualitySummary(tasks) });
      return response(200, { status: 'previewed', preview: { recognizedCharacterId: id, task: tasks[0] } });
    } catch (error) {
      if (error instanceof HttpError && error.statusCode !== 422) throw new HttpError(error.statusCode, '生成服务暂不可用，请稍后重试');
      throw new HttpError(422, '未能生成完整词句，请稍后重试', 'GENERATION_INCOMPLETE');
    }
  }
  let task;
  try {
    [task] = validateGeneratedTasks({ items: [{ character, words: body.words, sentence: body.sentence }] },
      [character], allowed, { allowOutOfLibraryWords: true });
  } catch (error) {
    throw new HttpError(400, error.message, 'INVALID_CONTENT');
  }
  let row;
  try {
    const result = await supabase('rpc/move_recognized_character_to_pending_with_phonetic_assets', postJson({
      p_child_id: childId, p_family_id: familyId, p_recognized_character_id: id,
      p_words: task.words, p_sentences: [task.sentence]
    }), deadline);
    row = result?.[0];
    if (!Array.isArray(result) || result.length !== 1 || row?.deleted_recognized_id !== id ||
        row.character !== character || !Number.isInteger(row.sort_order)) throw new Error('转入响应身份不匹配');
    requireUuid(row.id, 'id');
  } catch (error) {
    if (error.pgCode === 'P0002' && error.pgMessage === 'RECOGNIZED_CHARACTER_NOT_FOUND') throw missingRecognized();
    if (error.pgCode === '23505' && (error.pgMessage === 'PENDING_CHARACTER_ALREADY_EXISTS' ||
        /"child_literacy_characters_child_unlearned_character_key"/.test(error.pgMessage))) throw pendingConflict();
    if (error.pgCode === '22023') throw new HttpError(400, '词句格式不正确，请检查后重试', 'INVALID_CONTENT');
    if (error.businessCode === 'DAILY_GROUP_CHANGED') throw error;
    throw new HttpError(500, '添加到待认识失败，请稍后重试', 'INTERNAL_ERROR');
  }
  const postDeadline = Math.min(start + 24000, Date.now() + 4000);
  let phoneticGeneration;
  let ready = false;
  try {
    const claimed = await supabase('rpc/claim_literacy_phonetic_assets_for_character', postJson({
      p_content_source: 'pending', p_literacy_character_id: row.id
    }), postDeadline);
    await processPhoneticAssets(claimed, postDeadline);
    const assets = await supabase(`literacy_phonetic_assets?content_source=eq.pending&literacy_character_id=eq.${row.id}&select=*`, {}, postDeadline);
    const expected = new Map(task.words.map((word, i) => ['word:' + i, word.text]));
    expected.set('sentence:0', task.sentence.text);
    phoneticGeneration = { ready: 0, failed: 0 };
    for (const asset of assets) {
      const key = asset.item_type + ':' + asset.item_index;
      if (asset.status === 'failed') phoneticGeneration.failed++;
      if (asset.status !== 'ready' || asset.content_source !== 'pending' || asset.literacy_character_id !== row.id ||
          !Number.isInteger(asset.item_index) || !expected.has(key) || expected.get(key) !== asset.item_text?.trim()) continue;
      normalizePhonemeTokens(asset.phoneme_tokens, expected.get(key));
      expected.delete(key);
      phoneticGeneration.ready++;
    }
    ready = expected.size === 0 && assets.length === task.words.length + 1 && Date.now() < postDeadline;
  } catch (error) {
    console.warn('转入后音素待重试', { id: row.id, reason: error.name });
    phoneticGeneration = undefined;
  }
  return response(201, { status: 'moved_to_pending', moved: {
    literacyCharacterId: row.id, deletedRecognizedCharacterId: id, character, sortOrder: row.sort_order
  }, phoneticStatus: ready ? 'ready' : 'pending_retry', phoneticGeneration,
  phoneticError: ready ? null : '发音标注暂未全部就绪' });
}

async function supabase(path, options = {}, deadline = Infinity) {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), requestTimeout(deadline));
  try {
    const result = await fetch(`${SUPABASE_URL}/rest/v1/${path}`, {
      ...options,
      headers: {
        apikey: SUPABASE_SERVICE_ROLE_KEY,
        Authorization: `Bearer ${SUPABASE_SERVICE_ROLE_KEY}`,
        ...(options.headers || {})
      },
      signal: controller.signal
    });
    if (!result.ok) {
      const raw = await result.text();
      const error = new Error(`Supabase ${result.status}: ${raw}`);
      error.supabaseStatus = result.status;
      try {
        const pg = JSON.parse(raw);
        Object.assign(error, { pgCode: pg.code, pgMessage: pg.message, pgDetails: pg.details });
      } catch (_) { /* 保留非 JSON 网关响应的旧错误格式 */ }
      if (error.pgMessage === 'DAILY_GROUP_CHANGED') throw new HttpError(409, '今日分组已变化，请重新加载', 'DAILY_GROUP_CHANGED');
      throw error;
    }
    if (result.status === 204) return null;
    const text = await result.text();
    return text ? JSON.parse(text) : null;
  } catch (error) {
    if (controller.signal.aborted) {
      console.error(`Supabase 请求超时（${SUPABASE_REQUEST_TIMEOUT_MILLIS}ms）`, { path });
      throw new HttpError(504, '数据服务响应超时，请稍后重试');
    }
    throw error;
  } finally {
    clearTimeout(timeout);
  }
}

async function authenticatedChild(event, deadline = Infinity) {
  const token = bearer(event);
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), requestTimeout(deadline));
  try {
    const result = await fetch(`${SUPABASE_URL}/auth/v1/user`, {
      headers: { apikey: SUPABASE_SERVICE_ROLE_KEY, Authorization: `Bearer ${token}` },
      signal: controller.signal
    });
    if (!result.ok) throw new HttpError(401, '登录已过期，请重新进入应用');
    const user = await result.json();
    if (!user.id) throw new HttpError(401, '无法识别当前用户');
    return user.id;
  } catch (error) {
    if (controller.signal.aborted) {
      console.error(`Supabase 鉴权请求超时（${SUPABASE_REQUEST_TIMEOUT_MILLIS}ms）`);
      throw new HttpError(504, '登录服务响应超时，请稍后重试');
    }
    throw error;
  } finally {
    clearTimeout(timeout);
  }
}

function chineseCharacters(text) {
  return [...text].filter((character) => /[\u4E00-\u9FFF]/.test(character));
}

function normalizeRequestedCharacters(value) {
  if (typeof value !== 'string') throw new HttpError(400, 'characters 必须是汉字文本');
  const text = value.trim();
  if (!text) throw new HttpError(400, '请至少输入一个汉字');
  if ([...text].some((character) => !/[\u4E00-\u9FFF]/.test(character))) {
    throw new HttpError(400, '只能输入汉字，不能包含空格、标点或其他字符');
  }
  const characters = [...new Set(text)];
  if (characters.length > MAX_GENERATED_CHARACTERS_PER_REQUEST) {
    throw new HttpError(400, `一次最多生成 ${MAX_GENERATED_CHARACTERS_PER_REQUEST} 个汉字`);
  }
  return characters;
}

async function loadKnownCharacterSet(childId, deadline = Infinity) {
  const knownCharacters = new Set();
  const pageSize = 1000;
  for (let offset = 0; ; offset += pageSize) {
    const rows = await supabase(
      `known_characters?user_id=eq.${encodeURIComponent(childId)}&select=character&order=character.asc&offset=${offset}&limit=${pageSize}`, {}, deadline
    );
    for (const row of rows || []) {
      if (typeof row.character === 'string' && /^[\u4E00-\u9FFF]$/.test(row.character)) {
        knownCharacters.add(row.character);
      }
    }
    if (!Array.isArray(rows) && deadline !== Infinity) throw new Error('字库查询异常');
    if (!Array.isArray(rows) || rows.length < pageSize) break;
  }
  return knownCharacters;
}

/**
 * 只有尚未完成的任务才能占用“待认识”位置。
 *
 * 已完成任务会保留在 child_literacy_characters 中作为学习历史，但客户端会依据
 * learned_at 将其从待认识列表隐藏；若这里不同时过滤，就会把已完成字误报成
 * “已有待认识任务”，导致家长无法重新添加复习任务。
 */
async function loadUnlearnedLiteracyCharacters(childId) {
  const rows = await supabase(
    `child_literacy_characters?child_id=eq.${encodeURIComponent(childId)}&learned_at=is.null&select=character`
  );
  return new Set((rows || []).map((row) => row.character).filter((character) => typeof character === 'string'));
}

/** 已认识字仍在复习表中时不可重新添加；存入字库后该记录会被物理移除，届时允许添加。 */
async function loadRecognizedLiteracyCharacters(childId) {
  const rows = await supabase(
    `recognized_characters?child_id=eq.${encodeURIComponent(childId)}&select=character`
  );
  return new Set((rows || []).map((row) => row.character).filter((character) => typeof character === 'string'));
}

async function loadChildFamilyId(childId) {
  const rows = await supabase(
    `users?uid=eq.${encodeURIComponent(childId)}&select=family_id&limit=1`
  );
  const familyId = rows?.[0]?.family_id;
  if (typeof familyId !== 'string' || !familyId) throw new HttpError(422, '当前孩子未加入家庭，不能创建识字任务');
  return familyId;
}

function stripMarkdownCodeFence(text) {
  return text.trim()
    .replace(/^```(?:json)?\s*/i, '')
    .replace(/\s*```$/, '')
    .trim();
}

function parseDeepSeekJson(content) {
  if (typeof content !== 'string' || !content.trim()) throw generationFormatError('DeepSeek 未返回生成内容');
  try {
    return JSON.parse(stripMarkdownCodeFence(content));
  } catch (_) {
    throw generationFormatError('DeepSeek 返回的不是 JSON');
  }
}

function generationFormatError(message) {
  const error = new Error(message);
  error.generationFailureCategory = 'format';
  return error;
}

function exampleValueType(value) {
  if (value === null) return 'null';
  if (Array.isArray(value)) return 'array';
  return typeof value;
}

function deepSeekContentOrError(responseBody) {
  const choice = responseBody?.choices?.[0];
  const content = choice?.message?.content;
  if (typeof content === 'string' && content.trim()) return content;

  // 思考模式下 reasoning_content 与最终 content 是两个同级字段。不能把思维链当作
  // 业务 JSON 使用；仅记录长度和结束原因，避免把模型的思维链写入云函数日志。
  const finishReason = typeof choice?.finish_reason === 'string' ? choice.finish_reason : 'unknown';
  const reasoningLength = typeof choice?.message?.reasoning_content === 'string'
    ? choice.message.reasoning_content.length
    : 0;
  const completionTokens = Number.isFinite(responseBody?.usage?.completion_tokens)
    ? responseBody.usage.completion_tokens
    : 'unknown';
  throw new Error(
    `DeepSeek 未返回最终生成内容（finish_reason=${finishReason}，思考文本长度=${reasoningLength}，completion_tokens=${completionTokens}）`
  );
}

function retryConstraintPrompt(previousError, previousContent) {
  if (!previousError) return '';
  const forbiddenCharacters = [...new Set(
    [...previousError.matchAll(/字库外汉字“([\u4E00-\u9FFF])”/g)].map((match) => match[1])
  )];
  const rejectedCharacters = [...new Set(
    [...previousError.matchAll(/“([\u4E00-\u9FFF])”的(?:词语|句子)/g)].map((match) => match[1])
  )];
  const hasForbiddenCharacters = forbiddenCharacters.length > 0;
  const hasFormatError = previousError.includes('格式不正确') || previousError.includes('必须包含 text');
  return [
    '【服务端硬性修复指令】上一次 JSON 已被逐字校验拒绝，不能原样重复。',
    hasFormatError
      ? `拒绝原因：${previousError}。句子必须使用 {"text":"完整句子"} 对象，不能省略 text 字段。`
      : hasForbiddenCharacters
      ? `本轮输出中严禁出现这些字：${forbiddenCharacters.join('、')}。${rejectedCharacters.length ? `请重写目标字“${rejectedCharacters.join('、')}”的违规内容。` : ''}不要复用上一次的违规词句。`
      : `拒绝原因：${previousError}`,
    '重新生成时仍须提供有学习意义的词句。不要把单独的目标字同时当作词语和句子；绝不能为了通顺加入字库外汉字。',
    '必须输出一个新的完整 JSON 对象；输出前逐字检查：words 不应含字库外汉字，sentence 最多可含 2 个字库外汉字。',
    // 对于字库外字，不把原句再次贴进上下文。模型会强烈倾向复制它，反而更难修复。
    hasForbiddenCharacters || hasFormatError ? '' : `上次被拒绝的 JSON：\n${previousContent || '（无可用 JSON，请完整重写）'}`
  ].filter(Boolean).join('\n');
}

function hasOnlyPermittedCharacters(text) {
  return [...text].every((character) =>
    /[\u4E00-\u9FFF]/.test(character) || /^[，。！？、]$/.test(character)
  );
}

function outOfLibraryChineseCharacters(text, allowedCharacters) {
  return [...text].filter((character) =>
    /[\u4E00-\u9FFF]/.test(character) && !allowedCharacters.has(character)
  );
}

function textForExample(rawExample, label, { allowString = false } = {}) {
  if (allowString && typeof rawExample === 'string') {
    const text = rawExample.trim();
    if (!text) throw generationFormatError(`${label}格式不正确（sentence=string，text=empty）`);
    return { text };
  }
  if (!rawExample || typeof rawExample !== 'object' || Array.isArray(rawExample)) {
    throw generationFormatError(`${label}格式不正确（字段类型=${exampleValueType(rawExample)}，text=missing）：必须包含 text`);
  }
  const text = typeof rawExample.text === 'string' ? rawExample.text.trim() : '';
  if (!text) {
    throw generationFormatError(`${label}格式不正确（字段类型=object，text=${typeof rawExample.text === 'string' ? 'empty' : exampleValueType(rawExample.text)}）`);
  }
  return { text };
}

function validateGeneratedTasks(payload, requestedCharacters, allowedCharacters, options = {}) {
  const {
    allowOutOfLibraryWords = false,
    allowStringSentence = false,
    maxWords = MAX_LITERACY_WORDS_PER_CHARACTER,
    truncateExtraWords = false
  } = options;
  if (!payload || !Array.isArray(payload.items)) throw generationFormatError('返回中缺少 items 数组（字段类型=' + exampleValueType(payload?.items) + '）');
  if (payload.items.length !== requestedCharacters.length) {
    throw new Error(`返回的任务数量不正确：需要 ${requestedCharacters.length} 条，实际 ${payload.items.length} 条`);
  }

  const itemsByCharacter = new Map();
  for (const item of payload.items) {
    const character = typeof item?.character === 'string' ? item.character : '';
    if (!requestedCharacters.includes(character) || itemsByCharacter.has(character)) {
      throw new Error('返回了重复或未请求的汉字');
    }
    // 词数、词长和句长是内容质量建议，不是生成失败条件；但每个词、句都必须
    // 包含对应目标字，避免把不相关的内容写入该字的学习任务。
    // 仅保留可显示的字符串；空词不写入任务。
    const words = Array.isArray(item.words) ? item.words : [];
    const sentence = textForExample(item.sentence, `“${character}”的句子`, { allowString: allowStringSentence });
    let normalizedWords = words
      .map((word) => textForExample(word, `“${character}”的词语`));
    if (!normalizedWords.length) {
      const message = `“${character}”至少需要 1 个词语`;
      if (!truncateExtraWords) throw new HttpError(400, message);
      throw new Error(message);
    }
    if (normalizedWords.length > maxWords) {
      if (truncateExtraWords) {
        normalizedWords = normalizedWords.slice(0, maxWords);
      } else {
        throw new HttpError(400, `“${character}”最多保存 ${maxWords} 个词语`);
      }
    }
    for (const word of normalizedWords) {
      if (!word.text.includes(character)) {
        throw new Error(`“${character}”的词语“${word.text}”必须包含该字`);
      }
      if (!hasOnlyPermittedCharacters(word.text)) {
        throw new Error(`“${character}”的词语“${word.text}”含有不支持的字符`);
      }
      const outOfLibraryCharacters = outOfLibraryChineseCharacters(word.text, allowedCharacters);
      if (!allowOutOfLibraryWords && outOfLibraryCharacters.length) {
        throw new Error(`“${character}”的词语“${word.text}”含有字库外汉字“${outOfLibraryCharacters.join('')}”`);
      }
    }
    if (!sentence.text.includes(character)) {
      throw new Error(`“${character}”的句子必须包含该字`);
    }
    if (!hasOnlyPermittedCharacters(sentence.text)) {
      throw new Error(`“${character}”的句子“${sentence.text}”含有不支持的字符`);
    }
    const sentenceOutOfLibraryCharacters = outOfLibraryChineseCharacters(sentence.text, allowedCharacters);
    if (sentenceOutOfLibraryCharacters.length > 2) {
      throw new Error(`“${character}”的句子“${sentence.text}”含有 ${sentenceOutOfLibraryCharacters.length} 个字库外汉字，最多允许 2 个（${sentenceOutOfLibraryCharacters.join('')}）`);
    }
    itemsByCharacter.set(character, { character, words: normalizedWords, sentence });
  }
  return requestedCharacters.map((character) => itemsByCharacter.get(character));
}

// 只记录生成质量的统计信息，不记录儿童的完整词句内容，便于从 SCF 日志诊断模型
// 是否退化成“目标字本身”的最小输出。
function literacyTaskQualitySummary(tasks) {
  return (tasks || []).map((task) => ({
    character: task.character,
    wordCount: Array.isArray(task.words) ? task.words.length : 0,
    targetOnlyWordCount: (task.words || []).filter((word) => word.text === task.character).length,
    sentenceChineseLength: chineseCharacters(task.sentence?.text || '').length,
    targetOnlySentence: task.sentence?.text === task.character
  }));
}

/**
 * 从一次批量生成中收集合规项。遇到个别字生成越界时，保留其他合规项，下一轮只让
 * DeepSeek 重生成这些不合规或缺失的目标字，绝不对词句做删字修补。
 */
function collectValidGeneratedTasks(payload, requestedCharacters, allowedCharacters) {
  if (!payload || !Array.isArray(payload.items)) {
    throw generationFormatError('返回中缺少 items 数组（字段类型=' + exampleValueType(payload?.items) + '）');
  }
  const validTasks = new Map();
  const errors = [];
  let failureCategory = '';
  for (const item of payload.items) {
    const character = typeof item?.character === 'string' ? item.character : '';
    if (!requestedCharacters.includes(character) || validTasks.has(character)) continue;
    try {
      const [task] = validateGeneratedTasks({ items: [item] }, [character], allowedCharacters, { allowStringSentence: true, truncateExtraWords: true });
      validTasks.set(character, task);
    } catch (error) {
      errors.push(error.message || `“${character || '未知'}”生成内容不合规`);
      if (!failureCategory) failureCategory = error.generationFailureCategory || 'content';
    }
  }
  const missingCharacters = requestedCharacters.filter((character) => !validTasks.has(character));
  if (missingCharacters.length && !errors.length) {
    errors.push(`未返回目标字“${missingCharacters.join('、')}”的内容`);
  }
  return { validTasks, missingCharacters, error: errors[0] || '', failureCategory: failureCategory || (missingCharacters.length ? 'format' : '') };
}

/**
 * 词语越界时，句子仍可能已符合“至多两个字库外字”的规则。保留该轮的完整
 * DeepSeek 结果，供同一目标字累计十次重试仍无合规词语时原样采用；不删字、不拼接。
 */
function collectWordFallbackTasks(payload, requestedCharacters, allowedCharacters) {
  const fallbackTasks = new Map();
  if (!payload || !Array.isArray(payload.items)) return fallbackTasks;
  for (const item of payload.items) {
    const character = typeof item?.character === 'string' ? item.character : '';
    if (!requestedCharacters.includes(character) || fallbackTasks.has(character)) continue;
    try {
      const [task] = validateGeneratedTasks(
        { items: [item] },
        [character],
        allowedCharacters,
        { allowOutOfLibraryWords: true, allowStringSentence: true, truncateExtraWords: true }
      );
      if (task.words.some((word) => outOfLibraryChineseCharacters(word.text, allowedCharacters).length)) {
        fallbackTasks.set(character, task);
      }
    } catch (_) {
      // 句子超过两个字库外汉字或含非法字符时，不能作为词语兜底结果。
    }
  }
  return fallbackTasks;
}

function literacyGenerationPrompt(requestedCharacters, allowedCharacters, previousError, previousContent) {
  return [
    '你是儿童识字教材编辑。只输出一个 JSON 对象，不要 Markdown、解释或额外字段。',
    '请为每个目标汉字生成一条识字任务。JSON 格式必须为：{"items":[{"character":"字","words":[{"text":"词语"}],"sentence":{"text":"句子"}}]}。',
    `每个目标字必须恰好出现一次。每个 words 提供 ${MAX_LITERACY_WORDS_PER_CHARACTER} 个词语（至少 1 个、最多 ${MAX_LITERACY_WORDS_PER_CHARACTER} 个）；优先提供至少两个汉字的、有学习意义的词语，不要只返回目标字本身。`,
    '每个词语和句子都必须包含对应目标字。这是硬性要求。句子不限制长度，但应是可供儿童朗读的完整短句，不要只返回目标字本身。绝对不要返回拼音、注音、pinyins 或其他发音字段。',
    '词语中的汉字应全部取自“允许汉字”；句子最多可出现 2 个“允许汉字”之外的汉字。不得使用英文、数字、空格或任何其他符号。句中只可使用中文逗号、句号、问号、叹号、顿号，标点可省略。',
    '输出前请逐项自检：items 数量等于目标字数量；每个词语和句子均包含对应目标字；词语不含字库外汉字，句子最多含 2 个字库外汉字。不要输出自检过程。',
    `目标汉字：${requestedCharacters.join('')}`,
    `允许汉字：${[...allowedCharacters].sort().join('')}`,
    retryConstraintPrompt(previousError, previousContent)
  ].filter(Boolean).join('\n');
}

async function generateWithDeepSeek(requestedCharacters, allowedCharacters, deadline = Infinity) {
  const apiKey = process.env.DEEPSEEK_API_KEY;
  if (!apiKey) throw new HttpError(503, '尚未配置 DeepSeek 服务，请联系管理员');
  const completedTasks = new Map();
  const generationDeadline = Math.min(deadline, Date.now() + DEEPSEEK_GENERATION_BUDGET_MILLIS);
  async function requestTasks(characters, attempt, previousError = '', previousContent = '') {
    const remainingMillis = generationDeadline - Date.now();
    if (remainingMillis <= 0) {
      throw new Error('DeepSeek 逐字重试时间已用完');
    }
    const requestTimeoutMillis = Math.min(DEEPSEEK_REQUEST_TIMEOUT_MILLIS, remainingMillis);
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), requestTimeoutMillis);
    let responseBody;
    try {
      const result = await fetch(DEEPSEEK_API_URL, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${apiKey}` },
        body: JSON.stringify({
          model: DEEPSEEK_MODEL,
          // 修复轮适度提高采样差异，防止模型连续原样输出已被拒绝的常用句。
          temperature: attempt === 1 ? 0.4 : 0.7,
          max_tokens: DEEPSEEK_MAX_TOKENS,
          thinking: { type: 'disabled' },
          response_format: { type: 'json_object' },
          messages: [{ role: 'user', content: literacyGenerationPrompt(characters, allowedCharacters, previousError, previousContent) }]
        }),
        signal: controller.signal
      });
      if (!result.ok) {
        const detail = await result.text();
        throw new HttpError(502, `DeepSeek 生成失败（${result.status}）：${detail.slice(0, 300)}`);
      }
      // 定时器要覆盖读取响应体，不能在仅收到响应头时提前清理。
      responseBody = await result.json();
    } catch (error) {
      if (controller.signal.aborted) {
        console.error(`DeepSeek 第 ${attempt} 次请求超时（${requestTimeoutMillis}ms）`);
        throw new Error(`DeepSeek 响应超时（${requestTimeoutMillis}ms）`);
      }
      if (error instanceof HttpError) throw error;
      throw new HttpError(502, `DeepSeek 服务请求失败：${String(error.message || error).slice(0, 200)}`);
    } finally {
      clearTimeout(timeout);
    }
    const content = deepSeekContentOrError(responseBody);
    const payload = parseDeepSeekJson(content);
    return {
      content,
      collected: collectValidGeneratedTasks(payload, characters, allowedCharacters),
      wordFallbackTasks: collectWordFallbackTasks(payload, characters, allowedCharacters)
    };
  }

  // 首次仍批量生成，先尽量减少 API 调用；合规项立即保留。
  let firstFailure = '';
  let firstFailureCategory = '';
  let firstContent = '';
  const unresolvedFailureCategories = new Map();
  const wordFallbackTasks = new Map();
  try {
    const { content, collected, wordFallbackTasks: initialFallbackTasks } = await requestTasks(requestedCharacters, 1);
    for (const [character, task] of collected.validTasks) completedTasks.set(character, task);
    for (const [character, task] of initialFallbackTasks) wordFallbackTasks.set(character, task);
    firstFailure = collected.error;
    firstFailureCategory = collected.failureCategory;
    firstContent = content.slice(0, 12_000);
    if (!collected.missingCharacters.length) {
      return requestedCharacters.map((character) => completedTasks.get(character));
    }
    console.warn(`DeepSeek 第 1 次结果未通过校验：${firstFailure || `仍需生成目标字“${collected.missingCharacters.join('、')}”的合规内容`}`);
  } catch (error) {
    if (error instanceof HttpError) throw error;
    firstFailure = error.message || '生成内容不符合约束';
    firstFailureCategory = error.generationFailureCategory || 'content';
    console.warn(`DeepSeek 第 1 次结果未通过校验：${firstFailure}`);
  }

  // 不合规字逐个重试，避免一个字反复失败时让已合规字或其他待生成字陪同重试。
  retryCharacters: for (const character of requestedCharacters.filter((item) => !completedTasks.has(item))) {
    let previousError = firstFailure || `未返回目标字“${character}”的内容`;
    let previousFailureCategory = firstFailureCategory || 'format';
    let previousContent = firstContent;
    let generated = false;
    for (let retry = 1; retry <= DEEPSEEK_PER_CHARACTER_RETRY_COUNT; retry += 1) {
      if (Date.now() >= generationDeadline) {
        console.warn('DeepSeek 逐字重试已达到 65 秒总时间预算，停止继续请求以避免 SCF 超时');
        break retryCharacters;
      }
      const attempt = retry + 1;
      try {
        const { content, collected, wordFallbackTasks: retryFallbackTasks } = await requestTasks([character], attempt, previousError, previousContent);
        const wordFallbackTask = retryFallbackTasks.get(character);
        if (wordFallbackTask) wordFallbackTasks.set(character, wordFallbackTask);
        const task = collected.validTasks.get(character);
        if (task) {
          completedTasks.set(character, task);
          generated = true;
          break;
        }
        previousError = collected.error || `未返回目标字“${character}”的内容`;
        previousFailureCategory = collected.failureCategory || 'format';
        previousContent = content.slice(0, 12_000);
      } catch (error) {
        if (error instanceof HttpError) throw error;
        previousError = error.message || '生成内容不符合约束';
        previousFailureCategory = error.generationFailureCategory || 'content';
        previousContent = '';
      }
      console.warn(`DeepSeek “${character}”第 ${attempt} 次结果未通过校验：${previousError}`);
    }
    if (!generated) {
      unresolvedFailureCategories.set(character, previousFailureCategory);
      const wordFallbackTask = wordFallbackTasks.get(character);
      if (wordFallbackTask) {
        completedTasks.set(character, wordFallbackTask);
        const outOfLibraryWords = wordFallbackTask.words
          .filter((word) => outOfLibraryChineseCharacters(word.text, allowedCharacters).length)
          .map((word) => word.text)
          .join('、');
        console.warn(`DeepSeek “${character}”已完成 ${DEEPSEEK_PER_CHARACTER_RETRY_COUNT + 1} 次生成尝试；词语“${outOfLibraryWords}”仍含字库外汉字，按规则采用最后一版结果`);
      } else {
        console.warn(`DeepSeek “${character}”已完成 ${DEEPSEEK_PER_CHARACTER_RETRY_COUNT + 1} 次生成尝试，最后失败类别=${previousFailureCategory}`);
      }
    }
  }
  if (completedTasks.size === requestedCharacters.length) {
    return requestedCharacters.map((character) => completedTasks.get(character));
  }
  for (const character of requestedCharacters.filter((item) => !completedTasks.has(item))) {
    if (!unresolvedFailureCategories.has(character)) unresolvedFailureCategories.set(character, firstFailureCategory || 'format');
  }
  if ([...unresolvedFailureCategories.values()].includes('format')) {
    throw new HttpError(422, '生成内容格式不正确，请稍后重试');
  }
  throw new HttpError(422, '未能生成符合字库范围的词句，请稍后重试或先扩充字库');
}

async function previewGeneratedLiteracyTasks(childId, rawCharacters) {
  const requestedCharacters = normalizeRequestedCharacters(rawCharacters);
  const [knownCharacters, unlearnedCharacters, recognizedCharacters] = await Promise.all([
    loadKnownCharacterSet(childId),
    loadUnlearnedLiteracyCharacters(childId),
    loadRecognizedLiteracyCharacters(childId)
  ]);
  // 字库已有字和已认识字都仍生成可编辑的字词句。已认识字可由家长转回待认识，
  // 或在确认添加到已认识时重新置顶；只有未完成任务不能重复创建。
  const knownCharactersInRequest = requestedCharacters.filter((character) => knownCharacters.has(character));
  const skippedRecognizedCharacters = requestedCharacters.filter((character) => recognizedCharacters.has(character));
  const skippedExistingCharacters = requestedCharacters.filter(
    (character) => !recognizedCharacters.has(character) && unlearnedCharacters.has(character)
  );
  const charactersToCreate = requestedCharacters.filter(
    (character) => !unlearnedCharacters.has(character)
  );
  if (!charactersToCreate.length) {
    return { tasks: [], knownCharacters: knownCharactersInRequest, skippedExistingCharacters, skippedRecognizedCharacters };
  }
  const allowedCharacters = new Set([...knownCharacters, ...requestedCharacters]);
  const tasks = await generateWithDeepSeek(charactersToCreate, allowedCharacters);
  return { tasks, knownCharacters: knownCharactersInRequest, skippedExistingCharacters, skippedRecognizedCharacters };
}

async function loadHelpedCharacter(childId, helpRequestId) {
  requireUuid(helpRequestId, '帮助记录 ID');
  const rows = await supabase(`child_literacy_character_help_requests?select=id,requested_character,character_index,target_text&child_id=eq.${encodeURIComponent(childId)}&id=eq.${encodeURIComponent(helpRequestId)}&limit=1`);
  const help = rows?.[0];
  if (!help) throw new HttpError(404, '未找到这条帮助记录');
  const character = help.requested_character;
  const directMatch = Number.isInteger(help.character_index) && help.target_text?.[help.character_index] === character;
  const uniqueLegacyMatch = typeof help.target_text === 'string' &&
    help.target_text.indexOf(character) >= 0 && help.target_text.indexOf(character) === help.target_text.lastIndexOf(character);
  if (typeof character !== 'string' || !/^[\u4e00-\u9fff]$/.test(character) ||
      (!directMatch && !uniqueLegacyMatch)) {
    throw new HttpError(400, '这条帮助记录无法定位标红的字');
  }
  return character;
}

function reusableHelpTask(row, character) {
  const words = Array.isArray(row?.words) ? row.words.filter((item) =>
    typeof item?.text === 'string' && item.text.includes(character)).slice(0, MAX_LITERACY_WORDS_PER_CHARACTER) : [];
  const sentence = Array.isArray(row?.sentences) ? row.sentences.find((item) =>
    typeof item?.text === 'string' && item.text.includes(character)) : null;
  return words.length && sentence ? { character, words, sentence } : null;
}

async function previewHelpedCharacter(childId, helpRequestId) {
  const character = await loadHelpedCharacter(childId, helpRequestId);
  const [recognized, history, knownCharacters] = await Promise.all([
    supabase(`recognized_characters?select=words,sentences&child_id=eq.${encodeURIComponent(childId)}&character=eq.${encodeURIComponent(character)}&limit=1`),
    supabase(`child_literacy_characters?select=words,sentences&child_id=eq.${encodeURIComponent(childId)}&character=eq.${encodeURIComponent(character)}&order=created_at.desc&limit=30`),
    loadKnownCharacterSet(childId)
  ]);
  const task = reusableHelpTask(recognized?.[0], character) ||
    history.map((row) => reusableHelpTask(row, character)).find(Boolean) ||
    (await generateWithDeepSeek([character], new Set([...knownCharacters, character])))[0];
  return { tasks: [task], knownCharacters: knownCharacters.has(character) ? [character] : [],
    skippedExistingCharacters: [], skippedRecognizedCharacters: recognized?.length ? [character] : [] };
}

async function checkHelpedCharacter(childId, helpRequestId) {
  const character = await loadHelpedCharacter(childId, helpRequestId);
  const recognized = await supabase(`recognized_characters?select=id&child_id=eq.${encodeURIComponent(childId)}&character=eq.${encodeURIComponent(character)}&limit=1`);
  return { character, alreadyRecognized: Boolean(recognized?.length) };
}

function resolveRecognizedAt(rawRecognizedDate, today = chinaToday()) {
  if (rawRecognizedDate === undefined || rawRecognizedDate === null || rawRecognizedDate === '') {
    return null;
  }
  if (typeof rawRecognizedDate !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(rawRecognizedDate)) {
    throw new HttpError(400, '收录日期格式不正确');
  }
  const [year, month, day] = rawRecognizedDate.split('-').map(Number);
  const parsed = new Date(Date.UTC(year, month - 1, day));
  if (
    parsed.getUTCFullYear() !== year
    || parsed.getUTCMonth() + 1 !== month
    || parsed.getUTCDate() !== day
  ) {
    throw new HttpError(400, '收录日期不存在');
  }
  if (rawRecognizedDate > today) {
    throw new HttpError(400, '收录日期不能晚于今天');
  }
  // 选今天时走默认 now()，保留同一天内先后顺序且兼容旧版 SQL；
  // 选历史日期时统一落到北京时间当日中午，避免 UTC 偏移跨日。
  return rawRecognizedDate === today ? null : `${rawRecognizedDate}T12:00:00+08:00`;
}

async function saveHelpedCharacter(childId, helpRequestId, rawItems, rawRecognizedDate = undefined) {
  const recognizedAt = resolveRecognizedAt(rawRecognizedDate);
  const character = await loadHelpedCharacter(childId, helpRequestId);
  const recognized = await supabase(`recognized_characters?select=id&child_id=eq.${encodeURIComponent(childId)}&character=eq.${encodeURIComponent(character)}&limit=1`);
  if (recognized?.length) throw new HttpError(409, '该字已在已认识的字中，无需重复添加');
  const allowed = new Set([...await loadKnownCharacterSet(childId), character]);
  const tasks = validateGeneratedTasks({ items: rawItems }, [character], allowed, { allowOutOfLibraryWords: true });
  const pending = await supabase(`child_literacy_characters?select=id&child_id=eq.${encodeURIComponent(childId)}&character=eq.${encodeURIComponent(character)}&learned_at=is.null&limit=1`);
  if (pending?.length) {
    const rpcBody = {
      p_child_id: childId,
      p_character: character,
      p_words: tasks[0].words,
      p_sentences: [tasks[0].sentence],
      ...(recognizedAt !== null ? { p_recognized_at: recognizedAt } : {})
    };
    const taskId = await supabase('rpc/complete_pending_literacy_content_from_help', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(rpcBody)
    });
    if (!taskId) throw new HttpError(500, '待认识字收录失败');
    const created = [{ id: taskId, character }];
    await generatePhoneticAssets(4);
    return { created, knownCharacters: [], skippedExistingCharacters: [], skippedRecognizedCharacters: [] };
  }
  const generated = await saveGeneratedLiteracyTasks(
    childId,
    character,
    rawItems,
    'recognized',
    true,
    rawRecognizedDate
  );
  if (!generated.created.some((item) => item.character === character)) {
    throw new HttpError(409, '目标字未能加入已认识，请重试');
  }
  await generatePhoneticAssets(4);
  return generated;
}

async function saveGeneratedLiteracyTasks(
  childId,
  rawCharacters,
  rawItems,
  destination = 'pending',
  rejectRecognized = false,
  rawRecognizedDate = undefined
) {
  if (!['pending', 'recognized'].includes(destination)) {
    throw new HttpError(400, '保存目标不正确');
  }
  const recognizedAt = destination === 'recognized' ? resolveRecognizedAt(rawRecognizedDate) : null;
  const requestedCharacters = normalizeRequestedCharacters(rawCharacters);
  if (!Array.isArray(rawItems)) throw new HttpError(400, 'items 必须是识字任务数组');
  if (rawItems.some((item) => !requestedCharacters.includes(item?.character))) {
    throw new HttpError(400, '提交内容包含未输入的汉字');
  }
  const [knownCharactersAtStart, unlearnedCharacters, recognizedCharacters] = await Promise.all([
    loadKnownCharacterSet(childId),
    loadUnlearnedLiteracyCharacters(childId),
    loadRecognizedLiteracyCharacters(childId)
  ]);
  // 字库已有字及历史已完成任务均允许再次创建；未完成同字任务不能覆盖。
  // 已认识字则可转回待认识，或在“添加到已认识”时更新收录时间。
  const knownCharactersInRequest = requestedCharacters.filter((character) => knownCharactersAtStart.has(character));
  const skippedRecognizedCharacters = requestedCharacters.filter((character) => recognizedCharacters.has(character));
  if (rejectRecognized && skippedRecognizedCharacters.length) {
    throw new HttpError(409, '该字已在已认识的字中，无需重复添加');
  }
  const skippedExistingCharacters = requestedCharacters.filter(
    (character) => !recognizedCharacters.has(character) && unlearnedCharacters.has(character)
  );
  const charactersToCreate = requestedCharacters.filter(
    (character) => !unlearnedCharacters.has(character)
  );

  const [familyId, knownCharacters, sortRows] = await Promise.all([
    loadChildFamilyId(childId),
    loadKnownCharacterSet(childId),
    supabase(`child_literacy_characters?child_id=eq.${encodeURIComponent(childId)}&select=sort_order&order=sort_order.desc&limit=1`)
  ]);
  const allowedCharacters = new Set([...knownCharacters, ...requestedCharacters]);
  // 家长可删除整组字词句；只校验并保存仍在提交列表中的项目。
  // 添加到已认识时，已有复习字只需更新收录时间，不用再创建一份根任务。
  const itemsToSave = rawItems.filter(
    (item) => charactersToCreate.includes(item.character)
      && (destination === 'pending' || !recognizedCharacters.has(item.character))
  );
  const charactersToSave = itemsToSave.map((item) => item.character);
  // 已在预览中经历十次生成后保留的词语可含字库外汉字；句子仍严格限制最多两个。
  const generatedTasks = validateGeneratedTasks(
    { items: itemsToSave },
    charactersToSave,
    allowedCharacters,
    { allowOutOfLibraryWords: true }
  );
  const recognizedCharactersInItems = new Set(
    rawItems.map((item) => item?.character).filter((character) => recognizedCharacters.has(character))
  );
  // 已认识入口中，原本就在已认识列表里的字不新建任务，只更新收录时间为选定日期（默认置顶到今天）。
  // 若家长在预览中删除该卡片，则不做任何变更。
  if (destination === 'recognized') {
    await Promise.all(
      [...recognizedCharactersInItems].map((character) => topRecognizedCharacterByCharacter(childId, character, recognizedAt))
    );
  }
  if (!generatedTasks.length) {
    return {
      created: [],
      knownCharacters: knownCharactersInRequest,
      skippedExistingCharacters,
      skippedRecognizedCharacters: [...recognizedCharactersInItems]
    };
  }
  const nextSortOrder = Number(sortRows?.[0]?.sort_order || 0) + 1;
  const rows = generatedTasks.map((task, index) => ({
    family_id: familyId,
    child_id: childId,
    character: task.character,
    words: task.words,
    sentences: [task.sentence],
    sort_order: nextSortOrder + index
  }));
  // 任务正文与 pending 音素资产必须由同一个 RPC 落库，避免新任务在异步生成器
  // 第一次扫描时丢失固定索引，也避免请求中断留下无法评测的半成品任务。
  // “已认识”入口仍创建同样的根任务，但数据库 RPC 会在同一事务内固定按
  // has_character_audio_point_read=true 完成它，复用既有任务→已认识及音素迁移逻辑。
  // 该值不接受客户端控制，因此绝不会误走“未点读→字库”分支。
  const rpcBody = {
    p_child_id: childId,
    p_family_id: familyId,
    p_rows: rows,
    ...(destination === 'recognized' && recognizedAt !== null ? { p_recognized_at: recognizedAt } : {})
  };
  const created = await supabase(
    destination === 'recognized'
      ? 'rpc/create_recognized_literacy_tasks_with_phonetic_assets'
      : 'rpc/create_literacy_tasks_replacing_recognized_with_phonetic_assets',
    {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(rpcBody)
    }
  );
  return {
    created: (created || []).map((row) => ({ id: row.id, character: row.character })),
    knownCharacters: knownCharactersInRequest,
    skippedExistingCharacters,
    skippedRecognizedCharacters: [...recognizedCharactersInItems]
  };
}

function normalizePhonemeTokens(value, itemText) {
  if (!Array.isArray(value)) throw new HttpError(400, 'phonemeTokens 必须是数组');
  const characters = chineseCharacters(itemText);
  if (value.length !== characters.length) {
    throw new HttpError(400, `音素数量必须与汉字数量一致（应为 ${characters.length} 个）`);
  }
  return value.map((token, index) => {
    if (token === null) return null;
    if (typeof token !== 'string' || !/^[a-zv]+[1-4]$/.test(token.trim().toLowerCase())) {
      throw new HttpError(400, `第 ${index + 1} 个汉字“${characters[index]}”的数字拼音格式不正确`);
    }
    return token.trim().toLowerCase();
  });
}

function wordListForPhonemeTokens(itemText, tokens) {
  const normalized = normalizePhonemeTokens(tokens, itemText);
  return chineseCharacters(itemText).map((word, index) =>
    normalized[index] === null ? { word } : { word, pron: [[normalized[index]]] }
  );
}

function phonemesForText(text) {
  const sourceCharacters = [...text];
  const generated = pinyin(text, { toneType: 'num', type: 'array', v: true });
  if (!Array.isArray(generated) || generated.length !== sourceCharacters.length) {
    throw new Error('词组拼音词典返回长度与原文不一致');
  }
  const tokens = [];
  sourceCharacters.forEach((character, index) => {
    if (!/[\u4E00-\u9FFF]/.test(character)) return;
    const token = typeof generated[index] === 'string' ? generated[index].toLowerCase() : '';
    // pinyin-pro 以 0 表示轻声；腾讯不支持该标注，因此保留位置但让组装器省略 pron。
    if (/^[a-zv]+0$/.test(token)) {
      tokens.push(null);
    } else if (/^[a-zv]+[1-4]$/.test(token)) {
      tokens.push(token);
    } else {
      throw new Error(`词典无法为“${character}”生成腾讯支持的数字拼音`);
    }
  });
  if (tokens.length !== chineseCharacters(text).length) throw new Error('音素数量与汉字数量不一致');
  return tokens;
}

async function generatePhoneticAssets(limit = 50) {
  const assets = await supabase('rpc/claim_literacy_phonetic_assets', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ p_limit: Math.max(1, Math.min(Number(limit) || 50, 50)) })
  });
  return processPhoneticAssets(assets);
}

async function processPhoneticAssets(assets, deadline = Infinity) {
  const result = { ready: 0, failed: 0 };
  for (const asset of assets || []) {
    const claim = { p_asset_id: asset.id, p_claim_token: asset.claim_token };
    try {
      if (!claim.p_claim_token) throw new Error('缺少领取令牌');
      const accepted = await supabase('rpc/complete_literacy_phonetic_asset', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ ...claim, p_phoneme_tokens: phonemesForText(asset.item_text), p_generator_version: 'pinyin-pro-3.27.0' })
      }, deadline);
      if (accepted === true) result.ready++;
    } catch (error) {
      console.warn('音素处理失败', { id: asset.id, reason: error.name });
      try {
        if (claim.p_claim_token) await supabase('rpc/fail_literacy_phonetic_asset', {
          method: 'POST', headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ ...claim, p_reason: String(error.message || error).slice(0, 1000) })
        }, deadline);
      } catch (writeError) {
        console.warn('音素失败状态待超时回收', { id: asset.id, reason: writeError.name });
      }
      result.failed++;
    }
  }
  return result;
}

function resolveCharacterFirstWord(words) {
  for (const item of examplesFromJson(words)) {
    const firstWord = item.text
      .split(/[，,、\s]+/)
      .map((segment) => segment.trim())
      .find((segment) => Boolean(segment) && /[\u4E00-\u9FFF]/.test(segment));
    if (firstWord) return firstWord;
  }
  return '';
}

function resolveCharacterPreferredPinyin(characterChar, words, sentences) {
  const charText = String(characterChar || '').trim();
  if (!charText) return '';
  const contextTexts = [
    ...examplesFromJson(words).map((item) => item.text),
    ...examplesFromJson(sentences).map((item) => item.text)
  ];
  for (const text of contextTexts) {
    const chars = Array.from(text);
    const charIndex = chars.indexOf(charText);
    if (charIndex < 0) continue;
    const pinyins = pinyin(text, { toneType: 'num', type: 'array', v: true });
    const candidate = typeof pinyins?.[charIndex] === 'string'
      ? pinyins[charIndex].trim().toLowerCase()
      : '';
    if (/^[a-zv]+0$/.test(candidate)) {
      return `${candidate.slice(0, -1)}5`;
    }
    if (/^[a-zv]+[1-5]$/.test(candidate)) {
      return candidate;
    }
  }
  const fallback = pinyin(charText, { toneType: 'num', type: 'array', v: true })?.[0];
  const normalizedFallback = typeof fallback === 'string' ? fallback.trim().toLowerCase() : '';
  if (/^[a-zv]+0$/.test(normalizedFallback)) {
    return `${normalizedFallback.slice(0, -1)}5`;
  }
  return /^[a-zv]+[1-5]$/.test(normalizedFallback) ? normalizedFallback : '';
}

async function synthesizeLiteracyAudio(childId, body) {
  const target = await loadTarget(
    childId,
    body.literacyCharacterId,
    body.targetType,
    body.sentenceText,
    body.wordText,
    body.contentSource
  );
  let spokenText = target.targetText;
  let preferredPinyin = '';
  let targetCharacter = '';
  if (target.targetType === 'character') {
    const firstWord = resolveCharacterFirstWord(target.character.words);
    spokenText = firstWord ? `${firstWord}的${target.targetText}` : target.targetText;
    preferredPinyin = resolveCharacterPreferredPinyin(
      target.targetText,
      target.character.words,
      target.character.sentences
    );
    targetCharacter = target.targetText;
  } else if (target.targetType === 'word' && typeof body.clickedText === 'string' && body.clickedText.trim()) {
    const requestedWord = body.clickedText.trim();
    const validWords = target.targetText.split(/[，,、\s]+/).filter(Boolean);
    if (!validWords.includes(requestedWord)) {
      throw new HttpError(400, '点读词语不属于当前教学内容');
    }
    spokenText = requestedWord;
  }
  return synthesizeLiteracySpeech({
    text: spokenText,
    targetType: target.targetType,
    preferredPinyin,
    targetCharacter,
    config: resolveLiteracyTtsConfig(process.env)
  });
}

async function synthesizeTaskAudio(
  childId,
  body,
  supabaseRequest = supabase,
  synthesizeTaskSpeechImpl = synthesizeTaskSpeech
) {
  const taskId = requireUuid(body?.taskId, 'taskId');
  const tasks = await supabaseRequest(
    `tasks?id=eq.${encodeURIComponent(taskId)}&child_id=eq.${encodeURIComponent(childId)}&deleted_at=is.null&select=id,title,description`
  );
  const task = Array.isArray(tasks) ? tasks[0] : null;
  if (!task) {
    throw new HttpError(404, '未找到该任务');
  }
  return synthesizeTaskSpeechImpl({
    title: task.title,
    description: task.description,
    config: resolveLiteracyTtsConfig(process.env)
  });
}

function examplesFromJson(value) {
  if (!Array.isArray(value)) return [];
  return value
    .map((item, sortOrder) => ({
      text: typeof item === 'string' ? item.trim() : String(item?.text || '').trim(),
      sortOrder
    }))
    .filter((item) => item.text);
}

async function loadTarget(childId, literacyCharacterId, targetType, sentenceText, wordText, contentSource = 'task') {
  if (!['character', 'word', 'sentence'].includes(targetType)) {
    throw new HttpError(400, 'targetType 必须是 character、word 或 sentence');
  }
  if (!['task', 'recognized'].includes(contentSource)) {
    throw new HttpError(400, 'contentSource 必须是 task 或 recognized');
  }
  const table = contentSource === 'recognized'
    ? 'recognized_characters'
    : 'child_literacy_characters';
  const characters = await supabase(
    // 每类内容仅从自己的主表读取，客户端不能自行提供朗读文本。
    `${table}?id=eq.${encodeURIComponent(literacyCharacterId)}&child_id=eq.${encodeURIComponent(childId)}&select=id,family_id,child_id,character,words,sentences`
  );
  const character = characters[0];
  if (!character) throw new HttpError(404, contentSource === 'recognized' ? '未找到该已认识汉字' : '未找到该识字任务');

  if (targetType === 'character') {
    return {
      character,
      contentSource,
      targetText: character.character,
      targetType,
      examples: []
    };
  }

  let examples = targetType === 'word'
    ? examplesFromJson(character.words)
    : examplesFromJson(character.sentences);
  if (targetType === 'sentence') {
    if (!sentenceText) throw new HttpError(400, '句子评测必须传 sentenceText');
    // 客户端只用于选择已有句子；实际内容仍由数据库查询结果决定，不能任意上送。
    examples = examples.filter((item) => item.text === sentenceText);
  }
  if (targetType === 'word' && wordText !== undefined) {
    if (typeof wordText !== 'string' || !wordText.trim()) {
      throw new HttpError(400, 'wordText 必须是一个词');
    }
    // 不接受客户端自定义文本，只允许从当前识字任务已有的词中选择一项。
    examples = examples.filter((item) => item.text === wordText);
  }
  if (!examples.length) throw new HttpError(422, targetType === 'word' ? '暂无可评测的词' : '未找到该句子');

  return {
    character,
    contentSource,
    targetText: examples.map((item) => item.text).join('，'),
    targetType,
    examples
  };
}

function diagnosticChildHash(childId) {
  return crypto.createHash('sha256').update(`reading-diagnostic:${childId}`).digest('hex');
}

function diagnosticLogObjects(value) {
  if (typeof value === 'string') {
    const start = value.indexOf('{');
    if (start < 0) return [];
    try { return diagnosticLogObjects(JSON.parse(value.slice(start))); } catch (_) { return []; }
  }
  if (!value || typeof value !== 'object') return [];
  if (Array.isArray(value)) return value.flatMap(diagnosticLogObjects);
  // CLS 的结构化字段可能同时存在 event 与 SCF_Message。以后者的原始业务事件为准，
  // 但只有完整匹配固定事件名和孩子哈希的对象才会进入返回值。
  return ['SCF_Message', 'message', 'content', '__CONTENT__', 'LogJson', 'RawLog']
    .flatMap(key => diagnosticLogObjects(value[key])).concat(value);
}

const DIAGNOSTIC_RAW_MAX_BYTES = 64 * 1024;
const DIAGNOSTIC_SECRET_KEY = /secret|token|credential|authorization|password|audio|voice|base64|payload|private.?key|access.?key/i;

function safeTencentEvaluation(value) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return { status: 'invalid_json' };
  let redacted = false;
  function clean(node, depth) {
    if (depth > 24) { redacted = true; return '[depth limit]'; }
    if (Array.isArray(node)) return node.map(item => clean(item, depth + 1));
    if (node && typeof node === 'object') {
      return Object.fromEntries(Object.entries(node).flatMap(([key, item]) => {
        if (DIAGNOSTIC_SECRET_KEY.test(key)) { redacted = true; return []; }
        return [[key, clean(item, depth + 1)]];
      }));
    }
    return node;
  }
  const raw = clean(value, 0);
  if (Buffer.byteLength(JSON.stringify(raw), 'utf8') > DIAGNOSTIC_RAW_MAX_BYTES) return { status: 'too_large' };
  return { status: redacted ? 'redacted' : 'complete', raw };
}

function validateDiagnostic(body, target) {
  if (Buffer.byteLength(JSON.stringify(body), 'utf8') > 80 * 1024) throw new HttpError(413, '诊断数据过大');
  if (typeof body.attemptId !== 'string' || !/^[0-9a-f-]{36}$/i.test(body.attemptId)) throw new HttpError(400, 'attemptId 无效');
  if (!Number.isInteger(body.itemOrder) || body.itemOrder < 0 || body.itemOrder > 50) throw new HttpError(400, 'itemOrder 无效');
  if (target.targetType !== 'character' && target.examples[0]?.sortOrder !== body.itemOrder) throw new HttpError(400, '教学内容顺序不符');
  if (target.targetType === 'character' && body.itemOrder !== 0) throw new HttpError(400, '主字顺序无效');
  const length = target.targetType === 'character' ? target.targetText.length * 10 : target.targetText.length;
  if (!Number.isInteger(body.evaluationTextLength) || body.evaluationTextLength < target.targetText.length || body.evaluationTextLength > length) throw new HttpError(400, '参考文本长度无效');
  if (![0, 1].includes(body.textMode)) throw new HttpError(400, 'textMode 无效');
  if (!Array.isArray(body.wrongCharacterIndexes) || body.wrongCharacterIndexes.length < 1 || body.wrongCharacterIndexes.length > 80 ||
      body.wrongCharacterIndexes.some(i => !Number.isInteger(i) || i < 0 || i >= body.evaluationTextLength)) throw new HttpError(400, '标红位置无效');
  const reasons = ['low_pron_accuracy', 'match_tag_fallback', 'nonzero_match_tag', 'missing_match_tag',
    'missing_words', 'unreturned_expected_characters', 'mapping_uncertain'];
  if (!Array.isArray(body.failureReason) || body.failureReason.length < 1 || body.failureReason.some(r => !reasons.includes(r))) throw new HttpError(400, '判定原因无效');
  const fields = ['Word', 'PronAccuracy', 'MatchTag', 'PronFluency', 'PronCompletion', 'TotalScore'];
  if (!Array.isArray(body.words) || body.words.length > 80 || body.words.some(w => !w || typeof w !== 'object' || Array.isArray(w) ||
      Object.keys(w).some(k => !fields.includes(k) || typeof w[k] !== 'string' || w[k].length > 120))) throw new HttpError(400, '腾讯逐项数据无效');
  const raw = body.rawEvaluation === undefined ? null : safeTencentEvaluation(body.rawEvaluation);
  const clientStatus = body.rawEvaluationStatus;
  const absentStatus = ['invalid_json', 'too_large'].includes(clientStatus) ? clientStatus : 'unavailable';
  return { wrongCharacterIndexes: [...new Set(body.wrongCharacterIndexes)].sort((a, b) => a - b),
    failureReason: [...new Set(body.failureReason)], words: body.words,
    rawEvaluation: raw?.raw,
    rawEvaluationStatus: !raw ? absentStatus : raw.status === 'complete' && clientStatus === 'redacted'
      ? 'redacted' : raw.status };
}

async function listFailedDiagnostics(parentId, body) {
  if (typeof body.childId !== 'string' || !/^[0-9a-f-]{36}$/i.test(body.childId)) throw new HttpError(400, 'childId 无效');
  const rows = await supabase(`users?uid=in.(${encodeURIComponent(`${parentId},${body.childId}`)})&select=uid,role,family_id`);
  const parent = rows.find(row => row.uid === parentId);
  const child = rows.find(row => row.uid === body.childId);
  if (parent?.role !== 'parent' || !parent.family_id || child?.role !== 'child' || child.family_id !== parent.family_id) throw new HttpError(403, '没有查看该孩子记录的权限');
  const topicId = process.env.LITERACY_CLS_TOPIC_ID;
  if (!topicId) throw new HttpError(503, '诊断日志查询服务尚未配置');
  const hash = diagnosticChildHash(body.childId);
  const client = new ClsClient({ credential: { secretId: STS_SECRET_ID, secretKey: STS_SECRET_KEY }, region: TENCENT_REGION });
  const now = Date.now();
  let result;
  try {
    result = await client.SearchLog({ TopicId: topicId, From: now - 86400000, To: now,
      // childHash 位于 SCF_Message 的 JSON 字符串内；部分 CLS 索引不会把整段哈希
      // 作为可检索词。先按事件检索，再在服务端严格核对孩子哈希。
      QueryString: 'READING_EVAL_FAILED', Limit: 1000, Sort: 'desc' });
  } catch (error) {
    // SDK 异常可能包含请求参数和凭证；仅记录可用于腾讯云定位的安全字段。
    const safeField = value => typeof value === 'string' && /^[\w.-]{1,120}$/.test(value) ? value : undefined;
    console.error(JSON.stringify({ event: 'READING_DIAGNOSTIC_CLS_SEARCH_FAILED',
      code: safeField(error?.code) || 'unknown', requestId: safeField(error?.requestId) || undefined }));
    throw new HttpError(503, '诊断日志查询服务暂不可用');
  }
  const counts = { returned: 0, parsed: 0, eventMatched: 0, childMatched: 0 };
  const shapes = { scfMessage: 0, content: 0, rootEvent: 0, other: 0 };
  const records = (result.Results || []).flatMap(row => {
    counts.returned++;
    try {
      const raw = row.LogJson || row.RawLog || '';
      const log = typeof raw === 'string' ? JSON.parse(raw) : raw;
      counts.parsed++;
      if (log && typeof log === 'object' && !Array.isArray(log)) {
        if ('SCF_Message' in log) shapes.scfMessage++;
        else if ('content' in log || '__CONTENT__' in log || 'message' in log) shapes.content++;
        else if ('event' in log) shapes.rootEvent++;
        else shapes.other++;
      } else shapes.other++;
      const data = diagnosticLogObjects(log).find(item => item.event === 'READING_EVAL_FAILED');
      if (!data) return [];
      counts.eventMatched++;
      if (data.childHash !== hash) return [];
      counts.childMatched++;
      const evaluation = data.rawEvaluation === undefined ? null : safeTencentEvaluation(data.rawEvaluation);
      return [{ time: data.time, attemptId: data.attemptId, targetType: data.targetType,
        targetText: data.targetText, itemOrder: data.itemOrder, contentSource: data.contentSource,
        wrongCharacterIndexes: data.wrongCharacterIndexes, failureReason: data.failureReason,
        textMode: data.textMode, words: data.words,
        rawEvaluation: evaluation?.raw,
        rawEvaluationStatus: evaluation ? (evaluation.status === 'complete' && data.rawEvaluationStatus === 'redacted'
          ? 'redacted' : evaluation.status) : (data.rawEvaluationStatus || 'not_saved') }];
    } catch (_) { return []; }
  });
  if (records.length === 0) console.info(JSON.stringify({ event: 'READING_DIAGNOSTIC_CLS_EMPTY', ...counts, shapes }));
  return records.slice(0, 50);
}

async function evaluateReadingAudio(childId, body) {
  const config = resolveAudioLlmConfig(process.env);
  const target = await loadTarget(
    childId,
    body.literacyCharacterId,
    body.targetType,
    body.sentenceText,
    body.wordText,
    body.contentSource
  );
  const audioBase64 = typeof body.audioBase64 === 'string' ? body.audioBase64.trim() : '';
  if (!audioBase64 || audioBase64.length > MAX_UPLOAD_AUDIO_BASE64_CHARS) {
    throw new HttpError(400, 'audioBase64 无效或超出大小限制');
  }
  const attemptId = typeof body.attemptId === 'string' && /^[0-9a-f-]{36}$/i.test(body.attemptId)
    ? body.attemptId
    : crypto.randomUUID();
  const itemOrder = Number.isInteger(body.itemOrder) && body.itemOrder >= 0 ? body.itemOrder : 0;

  let recheckSegment = null;
  if (body.recheckSegment !== undefined && body.recheckSegment !== null && body.recheckSegment !== '') {
    if (target.targetType !== 'sentence' || !isValidRecheckSegment(target.targetText, body.recheckSegment)) {
      throw new HttpError(400, 'recheckSegment 不是目标句的合法连续子串');
    }
    recheckSegment = String(body.recheckSegment).trim();
  }

  const evalText = recheckSegment || target.targetText;
  const timeoutMs = (target.targetType === 'sentence' && !recheckSegment)
    ? AUDIO_LLM_TIMEOUT_SENTENCE_MS
    : AUDIO_LLM_TIMEOUT_WORD_MS;

  // 无锚定盲听：绝不向百炼传入目标文本，从根源阻断脑补幻觉；音频仅在函数内存流转，零留存。
  const llmResult = await callAudioLlmBlind({
    config,
    audioBase64,
    timeoutMs
  });

  if (!llmResult.ok) {
    console.warn(JSON.stringify({
      event: 'READING_EVAL_LLM_NEUTRAL_FALLBACK',
      time: new Date().toISOString(),
      childHash: diagnosticChildHash(childId),
      attemptId,
      targetType: target.targetType,
      isRecheck: Boolean(recheckSegment),
      errorCode: llmResult.errorCode,
      latencyMs: llmResult.latencyMs
    }));
    return {
      decision: 'RETRY_NEUTRAL',
      engine: config.model,
      promptVersion: PROMPT_VERSION,
      wrongCharacterIndexes: [],
      recheckSegments: [],
      heardSummary: { text: '', pinyin: [] },
      reasons: [llmResult.errorCode],
      userMessage: '没听清，请再读一遍',
      latencyMs: llmResult.latencyMs
    };
  }

  const payload = llmResult.payload;
  const outcome = evaluateBlindFuzzyDecision({
    targetType: target.targetType,
    targetText: evalText,
    payload
  });

  if (outcome.decision === 'FAIL_RETRY_FULL') {
    const targetChars = chineseChars(evalText);
    const wrongSet = new Set(outcome.wrongCharacterIndexes);
    // 兼容现有 READING_EVAL_FAILED CLS 日志结构与家长端诊断查询；严禁包含任何音频内容。
    console.info(JSON.stringify({
      event: 'READING_EVAL_FAILED',
      time: new Date().toISOString(),
      childHash: diagnosticChildHash(childId),
      attemptId,
      targetType: target.targetType,
      targetText: evalText,
      contentSource: target.contentSource,
      itemOrder,
      wrongCharacterIndexes: outcome.wrongCharacterIndexes,
      failureReason: outcome.reasons.join(',') || 'anchored_audit_failed',
      decisionVersion: PROMPT_VERSION,
      promptVersion: PROMPT_VERSION,
      engine: config.model,
      isRecheck: Boolean(recheckSegment),
      heardText: payload.heardText,
      heardPinyin: payload.heardPinyin,
      latencyMs: llmResult.latencyMs,
      words: targetChars.map((ch, idx) => ({
        word: ch,
        passed: !wrongSet.has(idx)
      })),
      rawEvaluationStatus: 'not_saved'
    }));
  }

  return {
    decision: outcome.decision,
    engine: config.model,
    promptVersion: PROMPT_VERSION,
    wrongCharacterIndexes: outcome.wrongCharacterIndexes,
    recheckSegments: outcome.recheckSegments,
    heardSummary: {
      text: payload.heardText,
      pinyin: payload.heardPinyin
    },
    reasons: outcome.reasons,
    userMessage: outcome.userMessage,
    latencyMs: llmResult.latencyMs
  };
}

async function prepareEvaluation(childId, body) {
  const target = await loadTarget(
    childId,
    body.literacyCharacterId,
    body.targetType,
    body.sentenceText,
    body.wordText,
    body.contentSource
  );
  const repeatCount = Number.isInteger(body.repeatCount) ? body.repeatCount : 1;
  if (repeatCount < 1 || repeatCount > 3) throw new HttpError(400, 'repeatCount 必须在 1 到 3 之间');
  if (target.targetType === 'character') {
    return { refText: target.targetText.repeat(repeatCount), textMode: 0, targetText: target.targetText };
  }
  // loadTarget 已将 wordText / sentenceText 收窄为单条数据库内容，因此固定索引可
  // 与音素资产精确对应。任何未就绪资产均不可静默回退到 TEXT_MODE=0。
  const item = target.examples[0];
  const assets = await supabase(
    `literacy_phonetic_assets?content_source=eq.${encodeURIComponent(target.contentSource === 'task' ? 'pending' : 'recognized')}` +
    `&literacy_character_id=eq.${encodeURIComponent(target.character.id)}` +
    `&item_type=eq.${encodeURIComponent(target.targetType)}` +
    `&item_index=eq.${item.sortOrder}&status=eq.ready&select=id,item_text,phoneme_tokens&limit=1`
  );
  const asset = assets?.[0];
  if (!asset || asset.item_text !== item.text || !Array.isArray(asset.phoneme_tokens)) {
    throw new HttpError(409, '正在准备发音，请稍后再试');
  }
  const wordList = wordListForPhonemeTokens(item.text, asset.phoneme_tokens);
  return { refText: JSON.stringify({ wordList }), textMode: 1, targetText: item.text };
}

function chinaToday() {
  // sv-SE 的日期格式固定为 YYYY-MM-DD，适合直接用于 Supabase 的 date 过滤条件。
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date());
}

async function loadPracticeProgress(childId) {
  const progressDate = chinaToday();
  const rows = await supabase(
    `child_literacy_practice_progress?child_id=eq.${encodeURIComponent(childId)}` +
    `&progress_date=eq.${encodeURIComponent(progressDate)}` +
    '&select=content_source,literacy_character_id,target_type,item_order,correct_readings'
  );
  return (Array.isArray(rows) ? rows : []).map((item) => ({
    contentSource: item.content_source,
    literacyCharacterId: item.literacy_character_id,
    targetType: item.target_type,
    itemOrder: item.item_order,
    correctReadings: item.correct_readings
  }));
}

async function applyParentPass(childId, target, snapshot, date, undoId = null) {
  return supabase('rpc/apply_literacy_parent_pass', postJson({
    p_child_id: childId, p_content_source: target.contentSource,
    p_literacy_character_id: target.character.id, p_progress_date: date,
    p_snapshot: snapshot, p_undo_id: undoId
  }));
}

async function recordPracticeProgress(childId, body) {
  if (!Number.isInteger(body.itemOrder) || body.itemOrder < 0) {
    throw new HttpError(400, 'itemOrder 必须是非负整数');
  }
  if (!Number.isInteger(body.correctReadings) || body.correctReadings < 0 || body.correctReadings > 3) {
    throw new HttpError(400, 'correctReadings 必须是 0 到 3 的整数');
  }
  // 复用评测接口的服务端内容校验：客户端只能上报自己拥有的字、词、句，且顺序不能伪造。
  const target = await loadTarget(
    childId,
    body.literacyCharacterId,
    body.targetType,
    body.sentenceText,
    body.wordText,
    body.contentSource
  );
  const expectedOrder = target.targetType === 'character' ? 0 : target.examples[0].sortOrder;
  if (body.itemOrder !== expectedOrder) {
    throw new HttpError(400, 'itemOrder 与认字内容不匹配');
  }
  const stored = await supabase('rpc/record_literacy_practice_progress', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      p_child_id: childId,
      p_content_source: target.contentSource,
      p_literacy_character_id: target.character.id,
      p_target_type: target.targetType,
      p_item_order: expectedOrder,
      p_progress_date: body.progressDate || chinaToday(),
      p_correct_readings: body.correctReadings
    })
  });
  return Number(stored);
}

async function loadPhoneticAssets(childId, literacyCharacterId, contentSource = 'task') {
  if (!['task', 'recognized'].includes(contentSource)) throw new HttpError(400, 'contentSource 必须是 task 或 recognized');
  const target = await loadTarget(childId, literacyCharacterId, 'character', undefined, undefined, contentSource);
  const source = contentSource === 'task' ? 'pending' : 'recognized';
  const assets = await supabase(
    `literacy_phonetic_assets?content_source=eq.${source}&literacy_character_id=eq.${encodeURIComponent(target.character.id)}` +
    '&select=id,item_type,item_index,item_text,phoneme_tokens,status,last_error&order=item_type.asc,item_index.asc'
  );
  return { character: target.character.character, assets: assets || [] };
}

async function savePhoneticAsset(childId, body) {
  if (typeof body.assetId !== 'string' || !body.assetId.trim()) throw new HttpError(400, 'assetId 必填');
  const assets = await supabase(
    `literacy_phonetic_assets?id=eq.${encodeURIComponent(body.assetId)}&select=id,content_source,literacy_character_id,item_text&limit=1`
  );
  const asset = assets?.[0];
  if (!asset) throw new HttpError(404, '未找到音素资产');
  await loadTarget(childId, asset.literacy_character_id, 'character', undefined, undefined,
    asset.content_source === 'pending' ? 'task' : 'recognized');
  const tokens = normalizePhonemeTokens(body.phonemeTokens, asset.item_text);
  await supabase(`literacy_phonetic_assets?id=eq.${encodeURIComponent(asset.id)}`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json', Prefer: 'return=minimal' },
    body: JSON.stringify({ phoneme_tokens: tokens, status: 'ready', last_error: null, updated_at: new Date().toISOString() })
  });
  return { saved: true };
}

function resolveHelpContext(target, characterIndex) {
  if (target.targetType === 'character') return target.targetText;
  let start = 0;
  for (const example of target.examples) {
    const end = start + example.text.length;
    if (characterIndex >= start && characterIndex < end) return example.text;
    start = end + 1; // targetText 用一个中文逗号拼接多个词。
  }
  return target.targetText;
}

/**
 * 求助记录的判定与待认识/已认识入口及当前内容类型都无关：
 * 只有被长按的单字已存在于孩子的字库（known_characters）时才记录。
 *
 * 这样词句中临时出现的字库外汉字，以及尚未存入字库的已认识主字，都会只朗读而
 * 不写入帮助表。
 */
async function shouldRecordHelpRequest(childId, character) {
  const rows = await supabase(
    `known_characters?user_id=eq.${encodeURIComponent(childId)}&character=eq.${encodeURIComponent(character)}&select=character&limit=1`
  );
  return Array.isArray(rows) && rows.length > 0;
}

/**
 * 审计快照只记录客户端当天的本地星级，但文本、数组长度和数值范围必须与服务端
 * 当前教学内容相符，避免客户端将其它字的状态伪装到本次“通过”记录中。
 */
function normalizeParentPassStarSnapshot(value, character, contentSource = 'task') {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new HttpError(400, 'starSnapshot 必须是星级快照对象');
  }
  const normalizeState = (state, expectedText, label) => {
    if (!state || typeof state !== 'object' || Array.isArray(state) || state.text !== expectedText) {
      throw new HttpError(400, `${label}星级快照与当前教学内容不一致`);
    }
    if (!Number.isInteger(state.earned) || !Number.isInteger(state.required) ||
        state.earned < 0 || state.required < 1 || state.earned > state.required || state.required > 3) {
      throw new HttpError(400, `${label}星级快照数值不合法`);
    }
    return { text: expectedText, earned: state.earned, required: state.required };
  };
  const normalizeExamples = (states, examples, label, allowOmitted = false) => {
    // 星级快照描述的是弹层中实际展示的教学项。部分历史任务和已认识字
    // 会保留旧句子数据，但复习弹层只展示字词。Android Kotlin Serialization
    // 默认不输出等于默认值的空列表，因此兼容客户端传来的空数组或缺失字段，
    // 不能因此阻塞家长的“通过”操作；其它非数组值仍然必须拒绝。
    if (allowOmitted && (states === undefined || (Array.isArray(states) && states.length === 0))) return [];
    if (!Array.isArray(states) || states.length !== examples.length) {
      throw new HttpError(400, `${label}星级快照数量与当前教学内容不一致`);
    }
    return states.map((state, index) => normalizeState(state, examples[index].text, `${label}${index + 1}`));
  };
  const allWords = examplesFromJson(character.words);
  const visibleWords = allWords.slice(0, MAX_LITERACY_WORDS_PER_CHARACTER);
  const expectedWords = Array.isArray(value.words) && value.words.length === visibleWords.length
    ? visibleWords
    : allWords;
  return {
    character: normalizeState(value.character, character.character, '字'),
    words: normalizeExamples(value.words, expectedWords, '词'),
    // 已认识字是复习模式，客户端只展示字和词；数据库保留的历史句子不属于本次
    // 可通过的学习项，审计快照也必须为空。
    sentences: normalizeExamples(
      value.sentences,
      contentSource === 'recognized' ? [] : examplesFromJson(character.sentences),
      '句',
      // 旧版或历史卡片可能没有将句子渲染到当前弹层；空数组准确表示没有
      // 可补星的句子。非空时仍逐项校验文本和数量，防止混入其它字的状态。
      true
    )
  };
}

async function recordParentPass(childId, body) {
  const date = body.progressDate || chinaToday();
  if (!['task', 'recognized'].includes(body.contentSource)) {
    throw new HttpError(400, 'contentSource 必须是 task 或 recognized');
  }
  // 以主字加载方式校验 ID 归属；词句文本只以服务端主表为准。
  const target = await loadTarget(childId, body.literacyCharacterId, 'character', undefined, undefined, body.contentSource);
  const snapshot = normalizeParentPassStarSnapshot(body.starSnapshot, target.character, target.contentSource);
  await applyParentPass(childId, target, snapshot, date);
}

/** 将已校验的审计快照映射为当天进度表的精确行；true 表示补满，false 表示恢复 earned。 */
function parentPassProgressEntries(childId, target, snapshot, fillToRequired) {
  const count = (state) => fillToRequired ? state.required : state.earned;
  const entries = [{
    childId,
    contentSource: target.contentSource,
    literacyCharacterId: target.character.id,
    targetType: 'character',
    itemOrder: 0,
    correctReadings: count(snapshot.character)
  }];
  const appendExamples = (states, examples, targetType) => {
    states.forEach((state, index) => {
      const example = examples[index];
      if (!example) return;
      entries.push({
        childId,
        contentSource: target.contentSource,
        literacyCharacterId: target.character.id,
        targetType,
        itemOrder: example.sortOrder,
        correctReadings: count(state)
      });
    });
  };
  appendExamples(snapshot.words, examplesFromJson(target.character.words), 'word');
  appendExamples(snapshot.sentences, examplesFromJson(target.character.sentences), 'sentence');
  return entries;
}

function requireUuid(value, fieldName) {
  if (typeof value !== 'string' || !/^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value)) {
    throw new HttpError(400, `${fieldName} 必须是有效的 UUID`);
  }
  return value;
}

/** service_role 会绕过 RLS，因此每次删除都必须同时按当前 JWT 对应的 child_id 限定。 */
async function deleteParentPass(childId, body) {
  const recordId = requireUuid(body.recordId, 'recordId');
  const deleted = await supabase(
    `literacy_parent_pass_records?id=eq.${encodeURIComponent(recordId)}&child_id=eq.${encodeURIComponent(childId)}&select=id`,
    { method: 'DELETE', headers: { Prefer: 'return=representation' } }
  );
  if (!Array.isArray(deleted) || deleted.length !== 1) throw new HttpError(404, '未找到这条通过记录');
  return deleted[0].id;
}

function isSameChinaDay(value) {
  return typeof value === 'string' && !Number.isNaN(Date.parse(value)) &&
    new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date(value)) === chinaToday();
}

/**
 * 只允许撤销当天、同一学习项最新的一次“通过”。恢复前会再次加载当前教学内容，
 * 因而不会把陈旧快照套到已变化的字词句上。审计记录保留并标记撤销，供其它 Pad
 * 在刷新时获得一次强制回退信号。
 */
async function undoParentPass(childId, body) {
  const date = chinaToday();
  const recordId = requireUuid(body.recordId, 'recordId');
  const rows = await supabase(
    `literacy_parent_pass_records?id=eq.${encodeURIComponent(recordId)}&child_id=eq.${encodeURIComponent(childId)}` +
    '&undone_at=is.null&select=id,literacy_character_id,content_source,character,star_snapshot,passed_at&limit=1'
  );
  const record = Array.isArray(rows) ? rows[0] : null;
  if (!record) throw new HttpError(404, '未找到可撤销的通过记录');
  if (!isSameChinaDay(record.passed_at)) throw new HttpError(409, '仅支持撤销今天的通过记录');

  const later = await supabase(
    `literacy_parent_pass_records?child_id=eq.${encodeURIComponent(childId)}` +
    `&literacy_character_id=eq.${encodeURIComponent(record.literacy_character_id)}` +
    `&content_source=eq.${encodeURIComponent(record.content_source)}` +
    `&passed_at=gt.${encodeURIComponent(record.passed_at)}&undone_at=is.null&select=id&limit=1`
  );
  if (Array.isArray(later) && later.length) {
    throw new HttpError(409, '请先撤销这一个字最新的通过记录');
  }

  const target = await loadTarget(
    childId, record.literacy_character_id, 'character', undefined, undefined, record.content_source
  );
  const snapshot = normalizeParentPassStarSnapshot(record.star_snapshot, target.character, target.contentSource);
  const result = await applyParentPass(childId, target, snapshot, date, recordId);
  if (result?.recordId !== recordId || !result.undoneAt) throw new HttpError(409, '通过记录状态已变化，请刷新后重试');
  return result;
}

/** 返回今天已撤销记录的快照行。客户端会先精确回退，再合并数据库当前进度。 */
async function loadParentPassProgressResets(childId) {
  const rows = await supabase(
    `literacy_parent_pass_records?child_id=eq.${encodeURIComponent(childId)}` +
    `&undone_at=gte.${encodeURIComponent(`${chinaToday()}T00:00:00+08:00`)}` +
    '&select=id,literacy_character_id,content_source,star_snapshot,undone_at&order=undone_at.asc'
  );
  const resets = [];
  for (const record of (Array.isArray(rows) ? rows : [])) {
    try {
      const target = await loadTarget(childId, record.literacy_character_id, 'character', undefined, undefined, record.content_source);
      const snapshot = normalizeParentPassStarSnapshot(record.star_snapshot, target.character, target.contentSource);
      resets.push(...parentPassProgressEntries(childId, target, snapshot, false).map(entry => ({ ...entry, undoneAt: record.undone_at })));
    } catch (error) {
      // 已完成收录或已存库的历史任务不在当天首页中，跳过它不能阻塞其它项目同步。
      console.warn('跳过无法映射的撤销通过快照', { recordId: record.id, error: String(error.message || error) });
    }
  }
  return resets.map(({ childId: ignoredChildId, ...entry }) => entry);
}

/** 清空操作同样只影响当前已登录孩子，返回实际删除数量以便客户端刷新本地列表。 */
async function clearParentPassRecords(childId) {
  const deleted = await supabase(
    `literacy_parent_pass_records?child_id=eq.${encodeURIComponent(childId)}&select=id`,
    { method: 'DELETE', headers: { Prefer: 'return=representation' } }
  );
  return Array.isArray(deleted) ? deleted.length : 0;
}

async function issueStsCredentials() {
  const client = new StsClient({
    credential: { secretId: STS_SECRET_ID, secretKey: STS_SECRET_KEY },
    region: TENCENT_REGION,
    profile: { httpProfile: { endpoint: 'sts.tencentcloudapi.com' } }
  });
  const policy = {
    version: '2.0',
    statement: [{ effect: 'allow', action: ['name/soe:*'], resource: ['*'] }]
  };
  const data = await client.GetFederationToken({
    Name: `literacy-${Date.now()}`,
    Policy: JSON.stringify(policy),
    DurationSeconds: 1800
  });
  return data;
}

async function completeLiteracyCharacter(childId, literacyCharacterId, hasCharacterAudioPointRead, progressDate) {
  if (typeof literacyCharacterId !== 'string' || !literacyCharacterId.trim()) {
    throw new HttpError(400, 'literacyCharacterId 必填');
  }
  if (hasCharacterAudioPointRead !== undefined && typeof hasCharacterAudioPointRead !== 'boolean') {
    throw new HttpError(400, 'hasCharacterAudioPointRead 必须是布尔值');
  }
  // 旧版客户端没有该字段，为避免它们在函数先发布时改变既有行为，仍按“点读过”处理。
  const shouldRecognize = hasCharacterAudioPointRead !== false;
  // 主表更新及 pending 资产的迁移/清理都由一个数据库 RPC 提交，网络失败时不会
  // 出现“已认识记录已创建但音素仍留在待认识任务”的中间状态。
  const completed = await supabase('rpc/complete_literacy_character_with_phonetic_assets', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      p_child_id: childId,
      p_literacy_character_id: literacyCharacterId,
      p_progress_date: progressDate || chinaToday(),
      p_has_character_audio_point_read: shouldRecognize
    })
  });
  return completed || { recognized: shouldRecognize };
}

/**
 * 将已认识字存入字库并移除复习卡与对应音素资产；点读音频已改为端云无状态实时合成，
 * 不再触发 Storage 删除或因旧音频清理失败而阻塞存库。
 */
async function archiveRecognizedCharacter(childId, recognizedCharacterId, supabaseRequest = supabase) {
  if (typeof recognizedCharacterId !== 'string' || !recognizedCharacterId.trim()) {
    throw new HttpError(400, 'recognizedCharacterId 必填');
  }
  const result = await supabaseRequest('rpc/archive_recognized_character_with_phonetic_assets', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      p_child_id: childId,
      p_recognized_character_id: recognizedCharacterId
    })
  });
  return result || { archived: true };
}

/**
 * 将复习字重新排到首页的“新字”队列：只允许孩子本人更新自己的收录时间。
 * 复习内容与学习记录不变，首页会据此从当天开始重新计算三天学习期。
 */
async function topRecognizedCharacter(childId, recognizedCharacterId) {
  if (typeof recognizedCharacterId !== 'string' || !recognizedCharacterId.trim()) {
    throw new HttpError(400, 'recognizedCharacterId 必填');
  }
  const recognizedAt = new Date().toISOString();
  const updated = await supabase(
    `recognized_characters?id=eq.${encodeURIComponent(recognizedCharacterId)}&child_id=eq.${encodeURIComponent(childId)}`,
    {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json', Prefer: 'return=representation' },
      body: JSON.stringify({ recognized_at: recognizedAt })
    }
  );
  if (!Array.isArray(updated) || updated.length !== 1) {
    throw new HttpError(404, '未找到该已认识汉字');
  }
  return { recognizedAt: updated[0].recognized_at || recognizedAt };
}

/** 智能添加按汉字处理已有复习卡，服务端仍限定为当前孩子的数据。 */
async function topRecognizedCharacterByCharacter(childId, character, recognizedAt = null) {
  const nextRecognizedAt = recognizedAt || new Date().toISOString();
  const updated = await supabase(
    `recognized_characters?child_id=eq.${encodeURIComponent(childId)}&character=eq.${encodeURIComponent(character)}`,
    {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json', Prefer: 'return=representation' },
      body: JSON.stringify({ recognized_at: nextRecognizedAt })
    }
  );
  if (!Array.isArray(updated) || updated.length !== 1) {
    throw new HttpError(404, `未找到已认识汉字“${character}”`);
  }
  return { recognizedAt: updated[0].recognized_at || nextRecognizedAt };
}

async function handler(event) {
  const start = Date.now();
  const body = requestBody(event);
  // 后台回填只访问内部 service_role 队列，不读取或修改任何单个孩子的业务数据。
  // 必须先匹配独立密钥；不要将此分支放到普通 JWT 鉴权之后，否则定时任务仍无法调用。
  if (body.action === 'run_phonetic_backfill') {
    requirePhoneticBackfillKey(event);
    const generated = await generatePhoneticAssets(body.limit);
    console.info('音素资产后台回填完成一批', generated);
    return response(200, { generated });
  }
  const preview = body.action === 'preview_recognized_to_pending';
  const moving = body.action === 'move_recognized_to_pending';
  const childId = await authenticatedChild(event, preview ? start + 89000 : moving ? start + 20000 : Infinity);
  if (preview || moving) {
    try { return await recognizedToPending(childId, body, preview, start); }
    catch (error) {
      if (error instanceof HttpError) throw error;
      throw new HttpError(500, '请求未成功返回，请刷新或重试', 'INTERNAL_ERROR');
    }
  }
  if (body.action === 'list_failed_reading_diagnostics') {
    return response(200, { records: await listFailedDiagnostics(childId, body) });
  }
  if (body.action === 'record_failed_reading_diagnostic') {
    const target = await loadTarget(childId, body.literacyCharacterId, body.targetType, body.sentenceText, body.wordText, body.contentSource);
    const diagnostic = validateDiagnostic(body, target);
    console.info(JSON.stringify({ event: 'READING_EVAL_FAILED', time: new Date().toISOString(),
      childHash: diagnosticChildHash(childId), attemptId: body.attemptId, targetType: target.targetType,
      targetText: target.targetText, contentSource: target.contentSource, itemOrder: body.itemOrder,
      wrongCharacterIndexes: diagnostic.wrongCharacterIndexes, failureReason: diagnostic.failureReason,
      decisionVersion: 'match-tag-0-pron-accuracy-50-50-30-v3', textMode: body.textMode,
      evaluationTextLength: body.evaluationTextLength, words: diagnostic.words,
      rawEvaluationStatus: diagnostic.rawEvaluationStatus,
      ...(diagnostic.rawEvaluation ? { rawEvaluation: diagnostic.rawEvaluation } : {}) }));
    return response(201, { status: 'recorded' });
  }
  if (body.action === 'issue_credentials') {
    const sts = await issueStsCredentials();
    return response(200, {
      appId: TENCENT_APP_ID,
      credentials: {
        secretId: sts.Credentials.TmpSecretId,
        secretKey: sts.Credentials.TmpSecretKey,
        token: sts.Credentials.Token,
        expiredTime: sts.ExpiredTime
      }
    });
  }
  if (body.action === 'issue_session') {
    // 评测统一使用腾讯内置词典；拼音字段不再是发起评测的前置条件。
    const target = await loadTarget(childId, body.literacyCharacterId, body.targetType, body.sentenceText, body.wordText, body.contentSource);
    const sts = await issueStsCredentials();
    return response(200, {
      appId: TENCENT_APP_ID,
      credentials: {
        secretId: sts.Credentials.TmpSecretId,
        secretKey: sts.Credentials.TmpSecretKey,
        token: sts.Credentials.Token,
        expiredTime: sts.ExpiredTime
      },
      evaluation: {
        // 字、词、句均由腾讯词典按完整文本进行发音归一化，覆盖轻声、变调和常见多音字。
        refText: target.targetText,
        textMode: 0,
        // 客户端据此确认词组评测已被云端收敛为当前的一个词，避免旧服务静默回退成整组评测。
        targetText: target.targetText
      }
    });
  }
  if (body.action === 'get_reading_eval_config') {
    const config = resolveAudioLlmConfig(process.env);
    return response(200, {
      mode: config.mode,
      engine: config.model,
      promptVersion: config.promptVersion
    });
  }
  if (body.action === 'evaluate_reading_audio') {
    return response(200, await evaluateReadingAudio(childId, body));
  }
  if (body.action === 'synthesize_literacy_audio') {
    return response(200, await synthesizeLiteracyAudio(childId, body));
  }
  if (body.action === 'synthesize_task_audio') {
    return response(200, await synthesizeTaskAudio(childId, body));
  }
  if (body.action === 'prepare_evaluation') {
    return response(200, { evaluation: await prepareEvaluation(childId, body) });
  }
  if (body.action === 'get_literacy_practice_progress') {
    const [progress, resets] = await Promise.all([
      loadPracticeProgress(childId),
      loadParentPassProgressResets(childId)
    ]);
    return response(200, { progress, resets });
  }
  if (['record_literacy_practice_progress', 'complete_literacy_character', 'record_parent_pass'].includes(body.action) &&
      body.progressDate !== undefined && body.progressDate !== chinaToday()) {
    throw new HttpError(409, '今日分组已变化，请重新加载', 'DAILY_GROUP_CHANGED');
  }
  if (body.action === 'record_literacy_practice_progress') {
    const correctReadings = await recordPracticeProgress(childId, body);
    return response(200, { status: 'recorded', correctReadings });
  }
  if (body.action === 'get_phonetic_assets') {
    return response(200, await loadPhoneticAssets(childId, body.literacyCharacterId, body.contentSource));
  }
  if (body.action === 'save_phonetic_asset') {
    return response(200, await savePhoneticAsset(childId, body));
  }
  // 供受控的定时调用或故障恢复使用；函数仍要求有效的孩子登录凭证，避免暴露
  // service_role 的音素写入能力。正常新建会在保存后立即执行一次。
  if (body.action === 'generate_phonetic_assets') {
    return response(200, { generated: await generatePhoneticAssets(body.limit) });
  }
  if (body.action === 'record_help_request') {
    if (typeof body.character !== 'string' || !/^[\u4E00-\u9FFF]$/.test(body.character)) {
      throw new HttpError(400, 'character 必须是一个汉字');
    }
    if (!Number.isInteger(body.characterIndex) || body.characterIndex < 0) {
      throw new HttpError(400, 'characterIndex 必须是非负整数');
    }
    const target = await loadTarget(childId, body.literacyCharacterId, body.targetType, body.sentenceText, body.wordText, body.contentSource);
    if (target.targetText[body.characterIndex] !== body.character) {
      throw new HttpError(400, '请求帮助的汉字不属于当前朗读内容');
    }
    // 求助历史既保留完整词/句，也保留被长按的具体字和位置，供客户端回看时精确高亮。
    const contextText = resolveHelpContext(target, body.characterIndex);
    if (!await shouldRecordHelpRequest(childId, body.character)) {
      return response(200, { status: 'skipped', help: { character: body.character, contextText } });
    }
    await supabase('child_literacy_character_help_requests?on_conflict=child_id,target_type,target_text,requested_character,character_index', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Prefer: 'resolution=ignore-duplicates,return=minimal' },
      body: JSON.stringify({
        child_id: target.character.child_id,
        target_type: target.targetType,
        target_text: contextText,
        requested_character: body.character,
        character_index: body.characterIndex,
        ...(target.contentSource === 'recognized'
          ? { recognized_character_id: target.character.id }
          : { literacy_character_id: target.character.id })
      })
    });
    return response(201, { status: 'recorded', help: { character: body.character, contextText } });
  }
  if (body.action === 'record_parent_pass') {
    await recordParentPass(childId, body);
    return response(201, { status: 'recorded' });
  }
  if (body.action === 'undo_parent_pass') {
    const undone = await undoParentPass(childId, body);
    return response(200, { status: 'undone', ...undone });
  }
  if (body.action === 'delete_parent_pass') {
    const recordId = await deleteParentPass(childId, body);
    return response(200, { status: 'deleted', recordId });
  }
  if (body.action === 'clear_parent_pass_records') {
    const deletedCount = await clearParentPassRecords(childId);
    return response(200, { status: 'cleared', deletedCount });
  }
  if (body.action === 'complete_literacy_character') {
    const completed = await completeLiteracyCharacter(childId, body.literacyCharacterId, body.hasCharacterAudioPointRead, body.progressDate);
    return response(201, { status: 'completed', completed });
  }
  if (body.action === 'archive_recognized_character') {
    const archived = await archiveRecognizedCharacter(childId, body.recognizedCharacterId);
    return response(201, { status: 'archived', archived });
  }
  if (body.action === 'top_recognized_character') {
    const topped = await topRecognizedCharacter(childId, body.recognizedCharacterId);
    return response(200, { status: 'topped', topped });
  }
  if (body.action === 'preview_literacy_tasks') {
    console.info('识字任务预览开始');
    const preview = await previewGeneratedLiteracyTasks(childId, body.characters);
    console.info('识字任务预览完成', {
      taskCount: preview.tasks.length,
      quality: literacyTaskQualitySummary(preview.tasks)
    });
    return response(200, { status: 'previewed', preview });
  }
  if (body.action === 'preview_helped_character') {
    return response(200, { status: 'previewed', preview: await previewHelpedCharacter(childId, body.helpRequestId) });
  }
  if (body.action === 'check_helped_character') {
    return response(200, { status: 'checked', helpedCharacter: await checkHelpedCharacter(childId, body.helpRequestId) });
  }
  if (body.action === 'save_helped_character') {
    return response(201, { status: 'recognized_created', generated: await saveHelpedCharacter(childId, body.helpRequestId, body.items, body.recognizedDate) });
  }
  if (body.action === 'save_literacy_tasks') {
    const generated = await saveGeneratedLiteracyTasks(childId, body.characters, body.items);
    const phoneticGeneration = await generatePhoneticAssets(Math.max(1, generated.created.length * 4));
    return response(201, { status: 'created', generated, phoneticGeneration });
  }
  if (body.action === 'save_recognized_literacy_tasks') {
    const generated = await saveGeneratedLiteracyTasks(childId, body.characters, body.items, 'recognized', false, body.recognizedDate);
    const phoneticGeneration = await generatePhoneticAssets(Math.max(1, generated.created.length * 4));
    return response(201, { status: 'recognized_created', generated, phoneticGeneration });
  }
  throw new HttpError(400, '未知 action');
}

exports.main_handler = async (event) => {
  try { return await handler(event || {}); }
  catch (error) {
    console.error(error);
    const payload = { error: error.message || '服务暂时不可用' };
    if (error instanceof HttpError && businessCodes.has(error.businessCode)) payload.code = error.businessCode;
    return response(error.statusCode || 500, payload);
  }
};

exports._private = {
  previewGeneratedLiteracyTasks,
  validateGeneratedTasks,
  loadHelpedCharacter,
  reusableHelpTask,
  previewHelpedCharacter,
  checkHelpedCharacter,
  saveHelpedCharacter,
  archiveRecognizedCharacter,
  topRecognizedCharacter,
  synthesizeLiteracyAudio,
  synthesizeTaskAudio,
  resolveCharacterFirstWord,
  resolveCharacterPreferredPinyin,
  phonemesForText,
  normalizePhonemeTokens,
  wordListForPhonemeTokens,
  requirePhoneticBackfillKey,
  normalizeParentPassStarSnapshot,
  requireUuid,
  parentPassProgressEntries,
  isSameChinaDay,
  validateDiagnostic,
  diagnosticChildHash,
  resolveRecognizedAt,
  saveGeneratedLiteracyTasks
};
