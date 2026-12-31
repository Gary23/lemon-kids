'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
Object.assign(process.env, {
  SUPABASE_URL: 'https://example.supabase.co', SUPABASE_SERVICE_ROLE_KEY: 'test',
  LITERACY_STS_SECRET_ID: 'test', LITERACY_STS_SECRET_KEY: 'test',
  LITERACY_TENCENT_APP_ID: '1', LITERACY_TENCENT_REGION: 'ap-beijing', DEEPSEEK_API_KEY: 'test'
});
const { main_handler } = require('../index');
const id = '11111111-1111-4111-8111-111111111111';
const taskId = '22222222-2222-4222-8222-222222222222';
const task = { character: '春', words: [{ text: '春天' }], sentence: { text: '春天。' } };
const body = { action: 'move_recognized_to_pending', recognizedCharacterId: id, ...task };
const row = { id: taskId, character: '春', deleted_recognized_id: id, sort_order: -1 };
const assets = ['word', 'sentence'].map((type, i) => ({
  content_source: 'pending', literacy_character_id: taskId, item_type: type, item_index: 0,
  item_text: i ? '春天。' : '春天', status: 'ready', phoneme_tokens: ['chun1', 'tian1']
}));
const json = (data, status = 200) => new Response(JSON.stringify(data), { status });
async function invoke(t, options = {}) {
  const calls = [];
  const start = Date.now();
  let elapsed = 0;
  t.mock.method(Date, 'now', () => start + elapsed);
  t.mock.method(global, 'fetch', async (url, init) => {
    const path = url.split('/rest/v1/').pop().split('?')[0];
    calls.push([path, init.body && JSON.parse(init.body)]);
    if (url.includes('/auth/')) return json({ id: 'kid' });
    if (url.includes('deepseek')) return json({ choices: [{ message: { content: JSON.stringify({ items: options.items || [task] }) } }] });
    switch (path) {
      case 'recognized_characters': return json(options.cards || [{ id, family_id: 'family', character: '春' }]);
      case 'known_characters': return json([{ character: '天' }]);
      case 'child_literacy_characters': return json(options.pending || []);
      case 'rpc/move_recognized_character_to_pending_with_phonetic_assets':
        elapsed += options.delay || 0;
        return options.error ? json(options.error, 400) : json(options.rows || [row]);
      case 'rpc/claim_literacy_phonetic_assets_for_character': return json(options.claims || []);
      case 'rpc/complete_literacy_phonetic_asset': return json(false);
      case 'literacy_phonetic_assets': return json(options.assets || assets);
      default: throw new Error('unexpected ' + path);
    }
  });
  const res = await main_handler({ body: { ...body, ...options.input }, headers: options.noAuth ? {} : { authorization: 'Bearer jwt' } });
  return { status: res.statusCode, data: JSON.parse(res.body), calls };
}
const preview = { action: 'preview_recognized_to_pending' };
test('预览只按原卡生成，不信任请求指定的字，不写库', async t => {
  const { data, calls } = await invoke(t, { input: { ...preview, character: '夏' } });
  assert.deepEqual(data.preview, { recognizedCharacterId: id, task });
  assert.equal(calls.filter(([p]) => p.includes('deepseek')).length, 1);
  assert.ok(!calls.some(([p]) => p.startsWith('rpc/')));
});
for (const [name, options, status, code] of [
  ['无 JWT', { noAuth: true }, 401], ['旧错误兼容', { input: { action: 'unknown' } }, 400],
  ['原卡不存在', { cards: [] }, 404, 'RECOGNIZED_NOT_FOUND'],
  ['非法目标', { cards: [{ id, character: '春天' }] }, 400, 'INVALID_CONTENT'],
  ['预览冲突', { input: preview, pending: [{}] }, 409, 'PENDING_CONFLICT'],
  ['生成不完整', { input: preview, items: [] }, 422, 'GENERATION_INCOMPLETE'],
  ['句子按次数', { input: { sentence: { text: '春花花花' } } }, 400, 'INVALID_CONTENT'],
  ['空词', { input: { words: [] } }, 400, 'INVALID_CONTENT'],
  ['词缺字', { input: { words: [{ text: '秋' }] } }, 400, 'INVALID_CONTENT'],
  ['并发删除', { error: { code: 'P0002', message: 'RECOGNIZED_CHARACTER_NOT_FOUND' } }, 404, 'RECOGNIZED_NOT_FOUND'],
  ['同字冲突', { error: { code: '23505', message: 'PENDING_CHARACTER_ALREADY_EXISTS' } }, 409, 'PENDING_CONFLICT'],
  ['其他唯一约束', { error: { code: '23505', message: 'secret' } }, 500, 'INTERNAL_ERROR'],
  ['返回目标错误', { rows: [{ ...row, character: '秋' }] }, 500, 'INTERNAL_ERROR'],
  ['多行', { rows: [row, row] }, 500, 'INTERNAL_ERROR']
]) test(name, async t => {
  const r = await invoke(t, options);
  assert.equal(r.status, status);
  assert.equal(r.data.code, code);
  assert.ok(!JSON.stringify(r.data).includes('secret'));
  if (status !== 422) assert.ok(!r.calls.some(([p]) => p.includes('deepseek')));
  assert.ok(!r.calls.some(([p]) => p.includes('claim_')));
});
for (const [name, options] of [
  ['空领但全量已就绪', {}], ['缺项', { assets: assets.slice(1) }],
  ['重复项', { assets: [assets[0], assets[0]] }], ['部分处理', { assets: [assets[0], { ...assets[1], status: 'processing' }] }],
  ['超预算', { delay: 25000 }], ['迟到写回', { claims: [{ id, claim_token: 'token', item_text: '春天' }], assets: [] }]
]) test(name, async t => {
  const r = await invoke(t, options);
  assert.equal(r.status, 201);
  assert.equal(r.data.phoneticStatus, name.startsWith('空领') ? 'ready' : 'pending_retry');
  assert.equal(r.calls.filter(([p]) => p.startsWith('rpc/move_')).length, 1);
  if (options.delay) assert.ok(!r.calls.some(([p]) => p.includes('claim_')));
  if (options.claims) assert.equal(r.calls.find(([p]) => p.includes('complete_'))[1].p_claim_token, 'token');
});

test('家长通过只发一次原子写入，分组变化不返回数据库原文', async t => {
  const writes = [];
  const snapshot = { character: { text: '春', earned: 0, required: 2 }, words: [], sentences: [] };
  t.mock.method(global, 'fetch', async (url, init) => {
    if (url.includes('/auth/')) return json({ id: 'kid' });
    if (url.includes('child_literacy_characters?')) return json([{ id: taskId, character: '春', words: [], sentences: [] }]);
    writes.push([url.split('/rest/v1/')[1], JSON.parse(init.body)]);
    return json({ code: 'P0001', message: 'DAILY_GROUP_CHANGED', details: 'private' }, 400);
  });
  const res = await main_handler({ body: { action: 'record_parent_pass', contentSource: 'task',
    literacyCharacterId: taskId, starSnapshot: snapshot }, headers: { authorization: 'Bearer jwt' } });
  assert.equal(res.statusCode, 409);
  assert.equal(JSON.parse(res.body).code, 'DAILY_GROUP_CHANGED');
  assert.ok(!res.body.includes('private'));
  assert.equal(writes.length, 1);
  assert.equal(writes[0][0], 'rpc/apply_literacy_parent_pass');
  assert.deepEqual(writes[0][1].p_snapshot, snapshot);
});

test('旧日补传在加载目标前即拒绝', async t => {
  const result = await invoke(t, { input: { action: 'record_literacy_practice_progress', progressDate: '2001-01-01' } });
  assert.equal(result.status, 409);
  assert.equal(result.data.code, 'DAILY_GROUP_CHANGED');
  assert.equal(result.calls.length, 1);
});
