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
  DEEPSEEK_API_KEY: 'test-deepseek'
});

const { _private } = require('../index');
const child = '11111111-1111-4111-8111-111111111111';
const family = '44444444-4444-4444-8444-444444444444';
const helpId = '22222222-2222-4222-8222-222222222222';

function mockSupabase(routes) {
  const calls = [];
  const previous = global.fetch;
  global.fetch = async (url, options = {}) => {
    const path = String(url).split('/rest/v1/')[1] || String(url);
    const body = options.body ? JSON.parse(options.body) : null;
    calls.push({ path, method: options.method || 'GET', body });
    const route = routes.find(([prefix]) => path.startsWith(prefix));
    assert.ok(route, `unexpected request: ${path}`);
    const payload = typeof route[1] === 'function' ? route[1]({ path, method: options.method || 'GET', body }) : route[1];
    return new Response(JSON.stringify(payload), { status: 200 });
  };
  return { calls, restore: () => { global.fetch = previous; } };
}

test('resolveRecognizedAt 正确校验今天、历史日期及非法边界', () => {
  assert.equal(_private.resolveRecognizedAt(undefined, '2026-12-06'), null);
  assert.equal(_private.resolveRecognizedAt(null, '2026-12-06'), null);
  assert.equal(_private.resolveRecognizedAt('', '2026-12-06'), null);
  assert.equal(_private.resolveRecognizedAt('2026-12-06', '2026-12-06'), null);
  assert.equal(_private.resolveRecognizedAt('2026-12-01', '2026-12-06'), '2026-12-01T12:00:00+08:00');

  assert.throws(() => _private.resolveRecognizedAt('2026-12-07', '2026-12-06'), /不能晚于今天/);
  assert.throws(() => _private.resolveRecognizedAt('2026-02-30', '2026-12-06'), /不存在/);
  assert.throws(() => _private.resolveRecognizedAt('2026/12/05', '2026-12-06'), /格式不正确/);
  assert.throws(() => _private.resolveRecognizedAt(12345, '2026-12-06'), /格式不正确/);
});

test('智能添加到已认识选择历史日期时向 RPC 传 p_recognized_at', async () => {
  const mock = mockSupabase([
    ['known_characters?', [{ character: '天' }]],
    ['child_literacy_characters?select=character', []],
    ['recognized_characters?child_id=', []],
    ['users?uid=', [{ family_id: family }]],
    ['child_literacy_characters?child_id=', [{ sort_order: 5 }]],
    ['rpc/create_recognized_literacy_tasks_with_phonetic_assets', [{ id: 'task-1', character: '春' }]]
  ]);
  try {
    await _private.saveGeneratedLiteracyTasks(
      child,
      '春',
      [{ character: '春', words: [{ text: '春天' }], sentence: { text: '春天来了' } }],
      'recognized',
      false,
      '2026-12-03'
    );
    const rpcCall = mock.calls.find((call) => call.path === 'rpc/create_recognized_literacy_tasks_with_phonetic_assets');
    assert.ok(rpcCall);
    assert.equal(rpcCall.body.p_recognized_at, '2026-12-03T12:00:00+08:00');
  } finally { mock.restore(); }
});

test('智能添加到已认识选今天或未传日期时不传 p_recognized_at，保证兼容旧 SQL', async () => {
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date());
  const mock = mockSupabase([
    ['known_characters?', [{ character: '天' }]],
    ['child_literacy_characters?select=character', []],
    ['recognized_characters?child_id=', []],
    ['users?uid=', [{ family_id: family }]],
    ['child_literacy_characters?child_id=', [{ sort_order: 5 }]],
    ['rpc/create_recognized_literacy_tasks_with_phonetic_assets', [{ id: 'task-1', character: '春' }]]
  ]);
  try {
    await _private.saveGeneratedLiteracyTasks(
      child,
      '春',
      [{ character: '春', words: [{ text: '春天' }], sentence: { text: '春天来了' } }],
      'recognized',
      false,
      today
    );
    const rpcCall = mock.calls.find((call) => call.path === 'rpc/create_recognized_literacy_tasks_with_phonetic_assets');
    assert.ok(rpcCall);
    assert.equal('p_recognized_at' in rpcCall.body, false);
  } finally { mock.restore(); }
});

test('智能添加到已认识遇到已有已认识字时按所选历史日期更新 recognized_at', async () => {
  const mock = mockSupabase([
    ['known_characters?', []],
    ['child_literacy_characters?select=character', []],
    ['recognized_characters?child_id=', ({ method }) => (
      method === 'PATCH'
        ? [{ id: 'rec-1', recognized_at: '2026-12-02T12:00:00+08:00' }]
        : [{ character: '春' }]
    )],
    ['users?uid=', [{ family_id: family }]],
    ['child_literacy_characters?child_id=', [{ sort_order: 5 }]]
  ]);
  try {
    const result = await _private.saveGeneratedLiteracyTasks(
      child,
      '春',
      [{ character: '春', words: [{ text: '春天' }], sentence: { text: '春天来了' } }],
      'recognized',
      false,
      '2026-12-02'
    );
    const patchCall = mock.calls.find((call) => call.method === 'PATCH' && call.path.startsWith('recognized_characters?'));
    assert.ok(patchCall);
    assert.equal(patchCall.body.recognized_at, '2026-12-02T12:00:00+08:00');
    assert.deepEqual(result.skippedRecognizedCharacters, ['春']);
  } finally { mock.restore(); }
});

test('帮助过的内容收录待认识转已认识时透传 p_recognized_at；未来日期直接拒绝不写库', async () => {
  const futureMock = mockSupabase([]);
  try {
    await assert.rejects(
      _private.saveHelpedCharacter(
        child,
        helpId,
        [{ character: '春', words: [{ text: '春天' }], sentence: { text: '春天来了' } }],
        '2099-01-01'
      ),
      /不能晚于今天/
    );
    assert.equal(futureMock.calls.length, 0);
  } finally { futureMock.restore(); }

  const mock = mockSupabase([
    ['child_literacy_character_help_requests?', [{ id: helpId, requested_character: '春', character_index: 0, target_text: '春天' }]],
    ['recognized_characters?select=id', []],
    ['known_characters?', [{ character: '天' }]],
    ['child_literacy_characters?select=id', [{ id: 'pending-1' }]],
    ['rpc/complete_pending_literacy_content_from_help', 'pending-1'],
    ['rpc/claim_literacy_phonetic_assets', []],
    ['child_literacy_characters?select=id,character,', [{ id: 'pending-1', character: '春', words: [{ text: '春天' }], sentences: [{ text: '春天来了' }] }]],
    ['literacy_phonetic_assets?', []]
  ]);
  try {
    await _private.saveHelpedCharacter(
      child,
      helpId,
      [{ character: '春', words: [{ text: '春天' }], sentence: { text: '春天来了' } }],
      '2026-12-04'
    );
    const rpcCall = mock.calls.find((call) => call.path === 'rpc/complete_pending_literacy_content_from_help');
    assert.ok(rpcCall);
    assert.equal(rpcCall.body.p_recognized_at, '2026-12-04T12:00:00+08:00');
  } finally { mock.restore(); }
});
