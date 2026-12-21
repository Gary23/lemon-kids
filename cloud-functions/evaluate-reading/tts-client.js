'use strict';

/**
 * 阿里云百炼 Qwen-Audio-TTS 认字点读合成客户端。
 *
 * 使用专属复刻音色按需合成单字、词语与句子 MP3，服务端不落库也不写 Storage，
 * 返回音频内容与稳定内容键供客户端本地缓存。
 */

const DEFAULT_LITERACY_TTS_BASE_URL = 'https://dashscope.aliyuncs.com';
const DEFAULT_LITERACY_TTS_MODEL = 'qwen-audio-3.1-tts-flash';
const DEFAULT_LITERACY_TTS_VOICE_ID = 'qwen-audio-3.1-tts-flash-judy-2c05466a07e24e1987236c60625d3e20';
const LITERACY_TTS_VERSION = 'qwen-v1';
const CHARACTER_LITERACY_TTS_VERSION = 'qwen-v3';
const LITERACY_TTS_SAMPLE_RATE = 24000;
const LITERACY_TTS_FORMAT = 'mp3';

const LITERACY_TTS_RATE_BY_TYPE = Object.freeze({
  character: 0.9,
  word: 0.85,
  sentence: 0.9,
  task: 0.9
});
const TASK_TTS_MAX_LENGTH = 200;
const TRAILING_PUNCTUATION_RE = /[。！？!?.；;，,：:]$/;

function normalizeTtsBaseHost(rawUrl) {
  const trimmed = String(rawUrl || DEFAULT_LITERACY_TTS_BASE_URL).trim();
  return trimmed
    .replace(/\/compatible-mode(?:\/v1)?\/?$/i, '')
    .replace(/\/+$/, '');
}

function resolveLiteracyTtsConfig(env = process.env) {
  return {
    baseHost: normalizeTtsBaseHost(env.LITERACY_TTS_BASE_URL || env.AUDIO_LLM_BASE_URL || DEFAULT_LITERACY_TTS_BASE_URL),
    apiKey: String(env.LITERACY_TTS_API_KEY || env.AUDIO_LLM_API_KEY || '').trim(),
    model: String(env.LITERACY_TTS_MODEL || DEFAULT_LITERACY_TTS_MODEL).trim(),
    voiceId: String(env.LITERACY_TTS_VOICE_ID || DEFAULT_LITERACY_TTS_VOICE_ID).trim(),
    sampleRate: LITERACY_TTS_SAMPLE_RATE,
    format: LITERACY_TTS_FORMAT
  };
}

function rateForTargetType(targetType) {
  const rate = LITERACY_TTS_RATE_BY_TYPE[targetType];
  if (typeof rate !== 'number') {
    throw new Error(`不支持的点读类型: ${targetType}`);
  }
  return rate;
}

function cacheVersionForTargetType(targetType) {
  return targetType === 'character' ? CHARACTER_LITERACY_TTS_VERSION : LITERACY_TTS_VERSION;
}

function buildLiteracyTtsCacheKey({ voiceId, targetType, rate, text }) {
  return `${cacheVersionForTargetType(targetType)}|${voiceId}|${targetType}|${rate}|${text}`;
}

function normalizePreferredPinyin(raw) {
  const normalized = String(raw || '')
    .trim()
    .toLowerCase()
    .replace(/ü/g, 'v')
    .replace(/u:/g, 'v');
  return /^[a-zv]+[1-5]$/.test(normalized) ? normalized : '';
}

function escapeXmlText(raw) {
  return String(raw || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

function buildCharacterSsmlText(normalizedText, preferredPinyin, targetCharacter) {
  const normalizedTargetChar = String(targetCharacter || '').trim();
  if (
    normalizedTargetChar &&
    normalizedText.length > normalizedTargetChar.length &&
    normalizedText.endsWith(normalizedTargetChar)
  ) {
    const prefix = normalizedText.slice(0, normalizedText.length - normalizedTargetChar.length);
    return `<speak>${escapeXmlText(prefix)}<phoneme alphabet="py" ph="${preferredPinyin}">${escapeXmlText(normalizedTargetChar)}</phoneme></speak>`;
  }
  return `<speak><phoneme alphabet="py" ph="${preferredPinyin}">${escapeXmlText(normalizedText)}</phoneme></speak>`;
}

function isMp3Buffer(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 4) return false;
  return buffer.subarray(0, 3).toString('ascii') === 'ID3'
    || (buffer[0] === 0xff && (buffer[1] & 0xe0) === 0xe0);
}

async function synthesizeLiteracySpeech({
  text,
  targetType,
  preferredPinyin = '',
  targetCharacter = '',
  config = resolveLiteracyTtsConfig(),
  fetchImpl = fetch,
  synthTimeoutMs = 6_000,
  downloadTimeoutMs = 5_000
}) {
  if (!config.apiKey) {
    const error = new Error('点读语音服务未配置百炼 API Key');
    error.statusCode = 503;
    throw error;
  }
  const normalizedText = String(text || '').trim();
  if (!normalizedText) {
    const error = new Error('点读文本不能为空');
    error.statusCode = 400;
    throw error;
  }

  const rate = rateForTargetType(targetType);
  const cacheKey = buildLiteracyTtsCacheKey({
    voiceId: config.voiceId,
    targetType,
    rate,
    text: normalizedText
  });
  const normalizedPreferredPinyin = targetType === 'character'
    ? normalizePreferredPinyin(preferredPinyin)
    : '';
  const useCharacterSsml = targetType === 'character' && Boolean(normalizedPreferredPinyin);
  const inputPayload = {
    text: useCharacterSsml
      ? buildCharacterSsmlText(normalizedText, normalizedPreferredPinyin, targetCharacter)
      : normalizedText,
    voice: config.voiceId,
    ...(useCharacterSsml ? { enable_ssml: true } : {})
  };

  const synthResponse = await fetchImpl(
    `${config.baseHost}/api/v1/services/audio/tts/SpeechSynthesizer`,
    {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${config.apiKey}`,
        'Content-Type': 'application/json'
      },
      body: JSON.stringify({
        model: config.model,
        input: inputPayload,
        parameters: {
          format: config.format,
          sample_rate: config.sampleRate,
          rate
        }
      }),
      signal: AbortSignal.timeout(synthTimeoutMs)
    }
  );
  const synthText = await synthResponse.text();
  if (!synthResponse.ok) {
    const error = new Error(`百炼语音合成失败（HTTP ${synthResponse.status}）: ${synthText.slice(0, 200)}`);
    error.statusCode = synthResponse.status >= 500 || synthResponse.status === 429 ? 503 : 502;
    throw error;
  }

  let synthPayload;
  try {
    synthPayload = JSON.parse(synthText);
  } catch (_) {
    const error = new Error('百炼语音合成返回 JSON 解析失败');
    error.statusCode = 502;
    throw error;
  }
  const audioUrl = synthPayload?.output?.audio?.url;
  if (typeof audioUrl !== 'string' || !audioUrl.trim()) {
    const error = new Error('百炼语音合成未返回音频地址');
    error.statusCode = 502;
    throw error;
  }

  const audioResponse = await fetchImpl(audioUrl, {
    method: 'GET',
    signal: AbortSignal.timeout(downloadTimeoutMs)
  });
  if (!audioResponse.ok) {
    const error = new Error(`百炼音频拉取失败（HTTP ${audioResponse.status}）`);
    error.statusCode = 502;
    throw error;
  }
  const audioBuffer = Buffer.from(await audioResponse.arrayBuffer());
  if (!isMp3Buffer(audioBuffer)) {
    const error = new Error('百炼返回内容不是有效 MP3 音频');
    error.statusCode = 502;
    throw error;
  }

  return {
    audioBase64: audioBuffer.toString('base64'),
    mimeType: 'audio/mpeg',
    cacheKey,
    voiceId: config.voiceId,
    model: config.model,
    rate
  };
}

function buildTaskSpokenText(title, description) {
  const normalizedTitle = String(title || '').trim();
  const normalizedDescription = String(description || '').trim();
  let combined = '';
  if (normalizedTitle && normalizedDescription) {
    const separator = TRAILING_PUNCTUATION_RE.test(normalizedTitle) ? '' : '。';
    combined = `${normalizedTitle}${separator}${normalizedDescription}`;
  } else {
    combined = normalizedTitle || normalizedDescription;
  }
  return combined.slice(0, TASK_TTS_MAX_LENGTH);
}

async function synthesizeTaskSpeech({
  title,
  description,
  config = resolveLiteracyTtsConfig(),
  fetchImpl = fetch,
  synthTimeoutMs = 6_000,
  downloadTimeoutMs = 5_000
}) {
  const text = buildTaskSpokenText(title, description);
  if (!text) {
    const error = new Error('任务语音文本不能为空');
    error.statusCode = 400;
    throw error;
  }
  return synthesizeLiteracySpeech({
    text,
    targetType: 'task',
    config,
    fetchImpl,
    synthTimeoutMs,
    downloadTimeoutMs
  });
}

module.exports = {
  CHARACTER_LITERACY_TTS_VERSION,
  DEFAULT_LITERACY_TTS_BASE_URL,
  DEFAULT_LITERACY_TTS_MODEL,
  DEFAULT_LITERACY_TTS_VOICE_ID,
  LITERACY_TTS_RATE_BY_TYPE,
  LITERACY_TTS_VERSION,
  TASK_TTS_MAX_LENGTH,
  buildLiteracyTtsCacheKey,
  buildTaskSpokenText,
  cacheVersionForTargetType,
  isMp3Buffer,
  normalizePreferredPinyin,
  normalizeTtsBaseHost,
  rateForTargetType,
  resolveLiteracyTtsConfig,
  synthesizeLiteracySpeech,
  synthesizeTaskSpeech
};
