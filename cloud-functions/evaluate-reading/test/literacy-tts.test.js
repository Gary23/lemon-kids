'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

Object.assign(process.env, {
  SUPABASE_URL: 'https://example.supabase.co',
  SUPABASE_SERVICE_ROLE_KEY: 'test-service-role',
  LITERACY_STS_SECRET_ID: 'test-id',
  LITERACY_STS_SECRET_KEY: 'test-key',
  LITERACY_TENCENT_APP_ID: '1',
  LITERACY_TENCENT_REGION: 'ap-beijing',
  DEEPSEEK_API_KEY: 'test-deepseek',
  AUDIO_LLM_BASE_URL: 'https://ws-test.cn-beijing.maas.aliyuncs.com/compatible-mode/v1',
  AUDIO_LLM_API_KEY: 'test-bailian-key'
});

const { main_handler, _private } = require('../index');
const ttsClient = require('../tts-client');

const childId = '11111111-1111-4111-8111-111111111111';
const taskId = '22222222-2222-4222-8222-222222222222';
const fakeMp3 = Buffer.from([0x49, 0x44, 0x33, 0x03, 0x00, 0x00]); // ID3 header

test('resolveLiteracyTtsConfig 复用百炼 Host 与 Key 并支持分档语速', () => {
  const cfg = ttsClient.resolveLiteracyTtsConfig({
    AUDIO_LLM_BASE_URL: 'https://ws-abc.cn-beijing.maas.aliyuncs.com/compatible-mode/v1/',
    AUDIO_LLM_API_KEY: 'sk-abc'
  });
  assert.equal(cfg.baseHost, 'https://ws-abc.cn-beijing.maas.aliyuncs.com');
  assert.equal(cfg.apiKey, 'sk-abc');
  assert.equal(cfg.model, 'qwen-audio-3.1-tts-flash');
  assert.equal(cfg.voiceId, 'qwen-audio-3.1-tts-flash-judy-2c05466a07e24e1987236c60625d3e20');
  assert.equal(ttsClient.rateForTargetType('character'), 0.9);
  assert.equal(ttsClient.rateForTargetType('word'), 0.85);
  assert.equal(ttsClient.rateForTargetType('sentence'), 0.9);
});

test('synthesize_literacy_audio 鉴权并校验当前孩子教学内容后按类型语速合成 MP3', async () => {
  const previousFetch = global.fetch;
  const fetchCalls = [];
  global.fetch = async (url, options = {}) => {
    const rawUrl = String(url);
    fetchCalls.push({ url: rawUrl, method: options.method || 'GET', body: options.body ? JSON.parse(options.body) : null });
    if (rawUrl.endsWith('/auth/v1/user')) {
      return new Response(JSON.stringify({ id: childId }), { status: 200 });
    }
    if (rawUrl.includes('/rest/v1/child_literacy_characters?')) {
      return new Response(JSON.stringify([{
        id: taskId,
        family_id: 'fam-1',
        child_id: childId,
        character: '山',
        words: [{ text: '高山' }, { text: '山水，山峰' }],
        sentences: [{ text: '高山上有大树。' }]
      }]), { status: 200 });
    }
    if (rawUrl.endsWith('/api/v1/services/audio/tts/SpeechSynthesizer')) {
      return new Response(JSON.stringify({
        output: { audio: { url: 'http://oss.example.com/test.mp3' } }
      }), { status: 200 });
    }
    if (rawUrl === 'http://oss.example.com/test.mp3') {
      return new Response(fakeMp3, { status: 200 });
    }
    throw new Error(`unexpected fetch: ${rawUrl}`);
  };

  try {
    // 1. 词语（含旧词组分词点读）使用 rate=0.85
    const wordResp = await main_handler({
      headers: { authorization: 'Bearer valid-jwt' },
      body: JSON.stringify({
        action: 'synthesize_literacy_audio',
        literacyCharacterId: taskId,
        contentSource: 'task',
        targetType: 'word',
        wordText: '山水，山峰',
        clickedText: '山峰'
      })
    });
    assert.equal(wordResp.statusCode, 200);
    const wordBody = JSON.parse(wordResp.body);
    assert.equal(wordBody.rate, 0.85);
    assert.equal(wordBody.mimeType, 'audio/mpeg');
    assert.equal(Buffer.from(wordBody.audioBase64, 'base64').equals(fakeMp3), true);
    assert.match(wordBody.cacheKey, /^qwen-v1\|.*\|word\|0\.85\|山峰$/);

    const synthCall = fetchCalls.find((c) => c.url.endsWith('/SpeechSynthesizer'));
    assert.equal(synthCall.body.model, 'qwen-audio-3.1-tts-flash');
    assert.equal(synthCall.body.input.text, '山峰');
    assert.equal(synthCall.body.parameters.rate, 0.85);
    assert.equal(synthCall.body.parameters.format, 'mp3');

    // 2. 单字使用 rate=0.9，升级为 qwen-v2 且通过 SSML 锁定唯一读音
    const charResp = await main_handler({
      headers: { authorization: 'Bearer valid-jwt' },
      body: JSON.stringify({
        action: 'synthesize_literacy_audio',
        literacyCharacterId: taskId,
        contentSource: 'task',
        targetType: 'character'
      })
    });
    assert.equal(charResp.statusCode, 200);
    const charBody = JSON.parse(charResp.body);
    assert.equal(charBody.rate, 0.9);
    assert.match(charBody.cacheKey, /^qwen-v2\|.*\|character\|0\.9\|山$/);
    const charSynthCall = fetchCalls.filter((c) => c.url.endsWith('/SpeechSynthesizer'))[1];
    assert.equal(charSynthCall.body.input.enable_ssml, true);
    assert.equal(charSynthCall.body.input.text, '<speak><phoneme alphabet="py" ph="shan1">山</phoneme></speak>');

    // 3. 句子使用 rate=0.9
    const sentResp = await main_handler({
      headers: { authorization: 'Bearer valid-jwt' },
      body: JSON.stringify({
        action: 'synthesize_literacy_audio',
        literacyCharacterId: taskId,
        contentSource: 'task',
        targetType: 'sentence',
        sentenceText: '高山上有大树。'
      })
    });
    assert.equal(sentResp.statusCode, 200);
    assert.equal(JSON.parse(sentResp.body).rate, 0.9);
  } finally {
    global.fetch = previousFetch;
  }
});

test('synthesize_literacy_audio 拒绝不属于当前教学内容的点读词语', async () => {
  const previousFetch = global.fetch;
  global.fetch = async (url) => {
    const rawUrl = String(url);
    if (rawUrl.endsWith('/auth/v1/user')) {
      return new Response(JSON.stringify({ id: childId }), { status: 200 });
    }
    if (rawUrl.includes('/rest/v1/child_literacy_characters?')) {
      return new Response(JSON.stringify([{
        id: taskId,
        family_id: 'fam-1',
        child_id: childId,
        character: '山',
        words: [{ text: '高山' }],
        sentences: []
      }]), { status: 200 });
    }
    throw new Error(`unexpected fetch: ${rawUrl}`);
  };

  try {
    const resp = await main_handler({
      headers: { authorization: 'Bearer valid-jwt' },
      body: JSON.stringify({
        action: 'synthesize_literacy_audio',
        literacyCharacterId: taskId,
        contentSource: 'task',
        targetType: 'word',
        wordText: '高山',
        clickedText: '随便读一句'
      })
    });
    assert.equal(resp.statusCode, 400);
    assert.match(JSON.parse(resp.body).error, /不属于当前教学内容/);
  } finally {
    global.fetch = previousFetch;
  }
});

test('synthesizeLiteracySpeech 校验返回 MP3 格式，非音频数据报错 502', async () => {
  await assert.rejects(
    () => ttsClient.synthesizeLiteracySpeech({
      text: '山',
      targetType: 'character',
      config: ttsClient.resolveLiteracyTtsConfig({ AUDIO_LLM_API_KEY: 'sk-test' }),
      fetchImpl: async (url) => {
        if (String(url).endsWith('/SpeechSynthesizer')) {
          return new Response(JSON.stringify({ output: { audio: { url: 'http://oss.example.com/bad.mp3' } } }), { status: 200 });
        }
        return new Response('<html>not mp3</html>', { status: 200 });
      }
    }),
    /不是有效 MP3/
  );
});

test('存库直接调用原子归档 RPC，不再查询或清理旧 Storage 教学音频', async () => {
  const calls = [];
  const res = await _private.archiveRecognizedCharacter(childId, 'rec-1', async (path, options) => {
    calls.push({ path, body: JSON.parse(options.body) });
    return { archived: true, character: '山' };
  });
  assert.deepEqual(res, { archived: true, character: '山' });
  assert.equal(calls.length, 1);
  assert.equal(calls[0].path, 'rpc/archive_recognized_character_with_phonetic_assets');
  assert.deepEqual(calls[0].body, { p_child_id: childId, p_recognized_character_id: 'rec-1' });
});

test('多音字单字点读优先按教学语境锁定唯一读音并升级 qwen-v2 缓存键', async () => {
  assert.equal(
    _private.resolveCharacterPreferredPinyin('朴', [{ text: '朴素' }, { text: '简朴' }], []),
    'pu3'
  );
  assert.equal(
    _private.resolveCharacterPreferredPinyin('长', [{ text: '长大' }], []),
    'zhang3'
  );
  assert.equal(
    _private.resolveCharacterPreferredPinyin('乐', [], [{ text: '我很快乐' }]),
    'le4'
  );
  assert.equal(
    _private.resolveCharacterPreferredPinyin('朴', [], []),
    'pu3'
  );

  const previousFetch = global.fetch;
  const synthBodies = [];
  global.fetch = async (url, options = {}) => {
    const rawUrl = String(url);
    if (rawUrl.endsWith('/auth/v1/user')) {
      return new Response(JSON.stringify({ id: childId }), { status: 200 });
    }
    if (rawUrl.includes('/rest/v1/child_literacy_characters?')) {
      return new Response(JSON.stringify([{
        id: taskId,
        family_id: 'fam-1',
        child_id: childId,
        character: '朴',
        words: [{ text: '朴素' }, { text: '简朴' }],
        sentences: [{ text: '他穿着很朴素。' }]
      }]), { status: 200 });
    }
    if (rawUrl.endsWith('/api/v1/services/audio/tts/SpeechSynthesizer')) {
      synthBodies.push(JSON.parse(options.body));
      return new Response(JSON.stringify({
        output: { audio: { url: 'http://oss.example.com/pu3.mp3' } }
      }), { status: 200 });
    }
    if (rawUrl === 'http://oss.example.com/pu3.mp3') {
      return new Response(fakeMp3, { status: 200 });
    }
    throw new Error(`unexpected fetch: ${rawUrl}`);
  };

  try {
    const resp = await main_handler({
      headers: { authorization: 'Bearer valid-jwt' },
      body: JSON.stringify({
        action: 'synthesize_literacy_audio',
        literacyCharacterId: taskId,
        contentSource: 'task',
        targetType: 'character'
      })
    });
    assert.equal(resp.statusCode, 200);
    const body = JSON.parse(resp.body);
    assert.match(body.cacheKey, /^qwen-v2\|.*\|character\|0\.9\|朴$/);
    assert.equal(synthBodies.length, 1);
    assert.equal(synthBodies[0].input.enable_ssml, true);
    assert.equal(
      synthBodies[0].input.text,
      '<speak><phoneme alphabet="py" ph="pu3">朴</phoneme></speak>'
    );
  } finally {
    global.fetch = previousFetch;
  }
});
