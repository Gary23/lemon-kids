'use strict';

/**
 * 原生音频大模型盲听客户端（OpenAI 兼容 SSE 协议，默认阿里云百炼 qwen3.5-omni-flash）。
 *
 * 原则：
 * 1. 绝不向模型传入目标文本（物理隔离提示词锚定）；
 * 2. 固定 temperature = 0.0；
 * 3. 严格 JSON Schema 校验；
 * 4. 任何超时、429 限流、TLS/网络断连或解析异常均归一为 ok=false，供上层返回 RETRY_NEUTRAL，绝不放水。
 */

const {
  ANCHORED_AUDIT_SYSTEM_PROMPT,
  BLIND_SYSTEM_PROMPT,
  PROMPT_VERSION
} = require('./reading-eval-rules');

const DEFAULT_AUDIO_LLM_BASE_URL = 'https://dashscope.aliyuncs.com/compatible-mode/v1';
const DEFAULT_AUDIO_LLM_MODEL = 'qwen3.5-omni-flash';
const DEFAULT_EVAL_MODE = 'blind_llm';

function resolveAudioLlmConfig(env = process.env) {
  const modeRaw = String(env.READING_EVAL_MODE || DEFAULT_EVAL_MODE).trim().toLowerCase();
  const mode = modeRaw === 'legacy_soe' ? 'legacy_soe' : 'blind_llm';
  return {
    mode,
    baseUrl: String(env.AUDIO_LLM_BASE_URL || DEFAULT_AUDIO_LLM_BASE_URL).trim().replace(/\/$/, ''),
    apiKey: String(env.AUDIO_LLM_API_KEY || '').trim(),
    model: String(env.AUDIO_LLM_MODEL || DEFAULT_AUDIO_LLM_MODEL).trim(),
    promptVersion: PROMPT_VERSION
  };
}

function extractJsonObject(rawText) {
  let cleaned = String(rawText || '').trim();
  const fence = cleaned.match(/```(?:json)?\s*([\s\S]*?)```/i);
  if (fence) cleaned = fence[1].trim();
  const start = cleaned.indexOf('{');
  const end = cleaned.lastIndexOf('}');
  if (start !== -1 && end !== -1 && end > start) {
    cleaned = cleaned.slice(start, end + 1);
  }
  return JSON.parse(cleaned);
}

function parseAndValidateBlindPayload(rawText) {
  const parsed = extractJsonObject(rawText);
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error('schema_not_object');
  }
  const hasV = Object.prototype.hasOwnProperty.call(parsed, 'v');
  const hasValid = Object.prototype.hasOwnProperty.call(parsed, 'is_valid_speech');
  const rawValid = hasV ? parsed.v : (hasValid ? parsed.is_valid_speech : undefined);
  if (typeof rawValid !== 'boolean') {
    throw new Error('schema_invalid_v');
  }

  const rawTextVal = Object.prototype.hasOwnProperty.call(parsed, 't') ? parsed.t : parsed.heard_text;
  if (rawTextVal !== undefined && typeof rawTextVal !== 'string') {
    throw new Error('schema_invalid_t');
  }

  const rawPinyin = Object.prototype.hasOwnProperty.call(parsed, 'p') ? parsed.p : parsed.heard_pinyin;
  const tokens = [];
  if (typeof rawPinyin === 'string') {
    tokens.push(...rawPinyin.replace(/[,，]/g, ' ').split(/\s+/).filter(Boolean));
  } else if (Array.isArray(rawPinyin)) {
    for (const item of rawPinyin) {
      if (typeof item !== 'string') throw new Error('schema_invalid_p_item');
      tokens.push(...item.replace(/[,，]/g, ' ').split(/\s+/).filter(Boolean));
    }
  } else if (rawPinyin !== undefined) {
    throw new Error('schema_invalid_p');
  }

  return {
    isValidSpeech: rawValid,
    heardText: String(rawTextVal || '').trim(),
    heardPinyin: tokens
  };
}

function parseAndValidateAnchoredPayload(rawText) {
  const parsed = extractJsonObject(rawText);
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error('schema_not_object');
  }
  const hasV = Object.prototype.hasOwnProperty.call(parsed, 'v');
  const hasValid = Object.prototype.hasOwnProperty.call(parsed, 'is_valid_speech');
  const rawValid = hasValid ? parsed.is_valid_speech : (hasV ? parsed.v : undefined);
  if (typeof rawValid !== 'boolean') {
    throw new Error('schema_invalid_is_valid_speech');
  }
  const rawPassed = parsed.passed;
  if (typeof rawPassed !== 'boolean') {
    throw new Error('schema_invalid_passed');
  }

  const rawTextVal = Object.prototype.hasOwnProperty.call(parsed, 'heard_text') ? parsed.heard_text : parsed.t;
  if (rawTextVal !== undefined && typeof rawTextVal !== 'string') {
    throw new Error('schema_invalid_heard_text');
  }

  const rawPinyin = Object.prototype.hasOwnProperty.call(parsed, 'heard_pinyin') ? parsed.heard_pinyin : parsed.p;
  const tokens = [];
  if (typeof rawPinyin === 'string') {
    tokens.push(...rawPinyin.replace(/[,，]/g, ' ').split(/\s+/).filter(Boolean));
  } else if (Array.isArray(rawPinyin)) {
    for (const item of rawPinyin) {
      if (typeof item !== 'string') throw new Error('schema_invalid_p_item');
      tokens.push(...item.replace(/[,，]/g, ' ').split(/\s+/).filter(Boolean));
    }
  } else if (rawPinyin !== undefined) {
    throw new Error('schema_invalid_p');
  }

  const rawWrong = parsed.wrong_chars;
  const wrongChars = [];
  if (Array.isArray(rawWrong)) {
    for (const item of rawWrong) {
      if (typeof item === 'string' && item.trim()) wrongChars.push(item.trim());
    }
  } else if (typeof rawWrong === 'string' && rawWrong.trim()) {
    wrongChars.push(rawWrong.trim());
  }

  return {
    isValidSpeech: rawValid,
    passed: rawPassed,
    heardText: String(rawTextVal || '').trim(),
    heardPinyin: tokens,
    wrongChars
  };
}

function parseSseBody(rawBody) {
  const chunks = [];
  for (const rawLine of String(rawBody || '').split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line.startsWith('data:')) continue;
    const dataStr = line.slice(5).trim();
    if (dataStr === '[DONE]') break;
    let evt;
    try {
      evt = JSON.parse(dataStr);
    } catch (_) {
      continue;
    }
    const choices = evt && Array.isArray(evt.choices) ? evt.choices : [];
    if (!choices.length) continue;
    const delta = choices[0].delta || {};
    const content = delta.content;
    if (typeof content === 'string') {
      chunks.push(content);
    } else if (Array.isArray(content)) {
      for (const part of content) {
        if (part && typeof part === 'object' && typeof part.text === 'string') {
          chunks.push(part.text);
        }
      }
    }
  }
  return chunks.join('');
}

async function callAudioLlmBlind({
  config,
  audioBase64,
  timeoutMs = 2800,
  fetchImpl = global.fetch
}) {
  const startedAt = Date.now();
  if (!config || !config.apiKey || !config.baseUrl || !config.model) {
    return { ok: false, errorCode: 'llm_not_configured', latencyMs: 0 };
  }
  if (typeof fetchImpl !== 'function') {
    return { ok: false, errorCode: 'fetch_unavailable', latencyMs: 0 };
  }

  const endpoint = `${config.baseUrl.replace(/\/$/, '')}/chat/completions`;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);

  const requestBody = {
    model: config.model,
    messages: [
      { role: 'system', content: BLIND_SYSTEM_PROMPT },
      {
        role: 'user',
        content: [
          {
            type: 'input_audio',
            input_audio: {
              data: `data:audio/wav;base64,${audioBase64}`,
              format: 'wav'
            }
          },
          {
            type: 'text',
            text: '听写实际读音并只返回JSON：{"v":true,"t":"...","p":["..."]}'
          }
        ]
      }
    ],
    modalities: ['text'],
    temperature: 0.0,
    stream: true
  };

  try {
    const resp = await fetchImpl(endpoint, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${config.apiKey}`,
        'Content-Type': 'application/json'
      },
      body: JSON.stringify(requestBody),
      signal: controller.signal
    });

    if (!resp.ok) {
      const errorCode = resp.status === 429 ? 'llm_rate_limited' : `llm_http_${resp.status}`;
      return { ok: false, errorCode, latencyMs: Date.now() - startedAt };
    }

    const contentType = String(resp.headers && typeof resp.headers.get === 'function'
      ? (resp.headers.get('content-type') || '')
      : '');
    const rawBody = await resp.text();
    let modelText;
    if (contentType.includes('text/event-stream') || rawBody.trimStart().startsWith('data:')) {
      modelText = parseSseBody(rawBody);
    } else {
      const parsedResp = JSON.parse(rawBody);
      modelText = parsedResp?.choices?.[0]?.message?.content || '';
    }

    const payload = parseAndValidateBlindPayload(modelText);
    return {
      ok: true,
      payload,
      latencyMs: Date.now() - startedAt
    };
  } catch (err) {
    const isAbort = err && (err.name === 'AbortError' || err.code === 'ABORT_ERR');
    const isSchema = err && typeof err.message === 'string' && err.message.startsWith('schema_');
    const isJson = err instanceof SyntaxError;
    const errorCode = isAbort
      ? 'llm_timeout'
      : (isSchema || isJson ? 'llm_schema_invalid' : 'llm_network_error');
    return { ok: false, errorCode, latencyMs: Date.now() - startedAt };
  } finally {
    clearTimeout(timer);
  }
}

async function callAudioLlmAnchored({
  config,
  audioBase64,
  targetText,
  targetType,
  timeoutMs = 2800,
  fetchImpl = global.fetch
}) {
  const startedAt = Date.now();
  if (!config || !config.apiKey || !config.baseUrl || !config.model) {
    return { ok: false, errorCode: 'llm_not_configured', latencyMs: 0 };
  }
  if (typeof fetchImpl !== 'function') {
    return { ok: false, errorCode: 'fetch_unavailable', latencyMs: 0 };
  }

  const endpoint = `${config.baseUrl.replace(/\/$/, '')}/chat/completions`;
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);

  const requestBody = {
    model: config.model,
    messages: [
      { role: 'system', content: ANCHORED_AUDIT_SYSTEM_PROMPT },
      {
        role: 'user',
        content: [
          {
            type: 'input_audio',
            input_audio: {
              data: `data:audio/wav;base64,${audioBase64}`,
              format: 'wav'
            }
          },
          {
            type: 'text',
            text: `目标类型：${targetType}；目标文本：${targetText}。请先客观听写实际发音，再按小学语文朗读标准判断是否读对，仅返回 JSON。`
          }
        ]
      }
    ],
    modalities: ['text'],
    temperature: 0.0,
    stream: true
  };

  try {
    const resp = await fetchImpl(endpoint, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${config.apiKey}`,
        'Content-Type': 'application/json'
      },
      body: JSON.stringify(requestBody),
      signal: controller.signal
    });

    if (!resp.ok) {
      const errorCode = resp.status === 429 ? 'llm_rate_limited' : `llm_http_${resp.status}`;
      return { ok: false, errorCode, latencyMs: Date.now() - startedAt };
    }

    const contentType = String(resp.headers && typeof resp.headers.get === 'function'
      ? (resp.headers.get('content-type') || '')
      : '');
    const rawBody = await resp.text();
    let modelText;
    if (contentType.includes('text/event-stream') || rawBody.trimStart().startsWith('data:')) {
      modelText = parseSseBody(rawBody);
    } else {
      const parsedResp = JSON.parse(rawBody);
      modelText = parsedResp?.choices?.[0]?.message?.content || '';
    }

    const payload = parseAndValidateAnchoredPayload(modelText);
    return {
      ok: true,
      payload,
      latencyMs: Date.now() - startedAt
    };
  } catch (err) {
    const isAbort = err && (err.name === 'AbortError' || err.code === 'ABORT_ERR');
    const isSchema = err && typeof err.message === 'string' && err.message.startsWith('schema_');
    const isJson = err instanceof SyntaxError;
    const errorCode = isAbort
      ? 'llm_timeout'
      : (isSchema || isJson ? 'llm_schema_invalid' : 'llm_network_error');
    return { ok: false, errorCode, latencyMs: Date.now() - startedAt };
  } finally {
    clearTimeout(timer);
  }
}

module.exports = {
  DEFAULT_AUDIO_LLM_BASE_URL,
  DEFAULT_AUDIO_LLM_MODEL,
  resolveAudioLlmConfig,
  parseAndValidateBlindPayload,
  parseAndValidateAnchoredPayload,
  parseSseBody,
  callAudioLlmBlind,
  callAudioLlmAnchored
};
