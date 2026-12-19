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

const { main_handler } = require('../index');
const ttsClient = require('../tts-client');

const childId = '11111111-1111-4111-8111-111111111111';
const taskId = '33333333-3333-4333-8333-333333333333';
const fakeMp3 = Buffer.from([0x49, 0x44, 0x33, 0x03, 0x00, 0x00]);

test('buildTaskSpokenText 按句号拼接标题与详情并做 200 字符截断', () => {
  assert.equal(ttsClient.rateForTargetType('task'), 0.9);
  assert.equal(ttsClient.buildTaskSpokenText('练琴', '弹完小星星'), '练琴。弹完小星星');
  assert.equal(ttsClient.buildTaskSpokenText('练琴。', '弹完小星星'), '练琴。弹完小星星');
  assert.equal(ttsClient.buildTaskSpokenText('练琴！', '弹完小星星'), '练琴！弹完小星星');
  assert.equal(ttsClient.buildTaskSpokenText('  整理书包  ', '  '), '整理书包');
  assert.equal(ttsClient.buildTaskSpokenText('', '  写完一页口算  '), '写完一页口算');

  const longDesc = '字'.repeat(250);
  const truncated = ttsClient.buildTaskSpokenText('阅读', longDesc);
  assert.equal(truncated.length, 200);
  assert.equal(truncated.startsWith('阅读。字'), true);
});

test('synthesize_task_audio 鉴权并校验 tasks 归属后按 rate=0.9 合成 MP3', async () => {
  const previousFetch = global.fetch;
  const fetchCalls = [];
  global.fetch = async (url, options = {}) => {
    const rawUrl = String(url);
    fetchCalls.push({
      url: rawUrl,
      method: options.method || 'GET',
      body: options.body ? JSON.parse(options.body) : null
    });
    if (rawUrl.endsWith('/auth/v1/user')) {
      return new Response(JSON.stringify({ id: childId }), { status: 200 });
    }
    if (rawUrl.includes('/rest/v1/tasks?')) {
      assert.equal(rawUrl.includes(`id=eq.${taskId}`), true);
      assert.equal(rawUrl.includes(`child_id=eq.${childId}`), true);
      assert.equal(rawUrl.includes('deleted_at=is.null'), true);
      return new Response(JSON.stringify([{
        id: taskId,
        title: '整理书包',
        description: '把语文书和铅笔盒放进书包'
      }]), { status: 200 });
    }
    if (rawUrl.endsWith('/api/v1/services/audio/tts/SpeechSynthesizer')) {
      return new Response(JSON.stringify({
        output: { audio: { url: 'http://oss.example.com/task.mp3' } }
      }), { status: 200 });
    }
    if (rawUrl === 'http://oss.example.com/task.mp3') {
      return new Response(fakeMp3, { status: 200 });
    }
    throw new Error(`unexpected fetch: ${rawUrl}`);
  };

  try {
    const resp = await main_handler({
      headers: { authorization: 'Bearer valid-jwt' },
      body: JSON.stringify({
        action: 'synthesize_task_audio',
        taskId
      })
    });
    assert.equal(resp.statusCode, 200);
    const body = JSON.parse(resp.body);
    assert.equal(body.rate, 0.9);
    assert.equal(body.mimeType, 'audio/mpeg');
    assert.equal(Buffer.from(body.audioBase64, 'base64').equals(fakeMp3), true);
    assert.match(body.cacheKey, /^qwen-v1\|.*\|task\|0\.9\|整理书包。把语文书和铅笔盒放进书包$/);

    const synthCall = fetchCalls.find((c) => c.url.endsWith('/SpeechSynthesizer'));
    assert.equal(synthCall.body.model, 'qwen-audio-3.1-tts-flash');
    assert.equal(synthCall.body.input.text, '整理书包。把语文书和铅笔盒放进书包');
    assert.equal(synthCall.body.parameters.rate, 0.9);
  } finally {
    global.fetch = previousFetch;
  }
});

test('synthesize_task_audio 校验 taskId 格式与任务归属拦截', async () => {
  const previousFetch = global.fetch;
  global.fetch = async (url) => {
    const rawUrl = String(url);
    if (rawUrl.endsWith('/auth/v1/user')) {
      return new Response(JSON.stringify({ id: childId }), { status: 200 });
    }
    if (rawUrl.includes('/rest/v1/tasks?')) {
      return new Response(JSON.stringify([]), { status: 200 });
    }
    throw new Error(`unexpected fetch: ${rawUrl}`);
  };

  try {
    const badIdResp = await main_handler({
      headers: { authorization: 'Bearer valid-jwt' },
      body: JSON.stringify({
        action: 'synthesize_task_audio',
        taskId: 'not-a-uuid'
      })
    });
    assert.equal(badIdResp.statusCode, 400);

    const notFoundResp = await main_handler({
      headers: { authorization: 'Bearer valid-jwt' },
      body: JSON.stringify({
        action: 'synthesize_task_audio',
        taskId
      })
    });
    assert.equal(notFoundResp.statusCode, 404);
  } finally {
    global.fetch = previousFetch;
  }
});
