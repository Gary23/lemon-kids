'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { _private } = require('../index');
test('失效令牌不计成功，失败回写异常不阻断下一条', async t => {
  const writes = [];
  t.mock.method(global, 'fetch', async (url, init) => {
    if (url.includes('claim_')) return Response.json([1, 2, 3].map(id => ({ id, claim_token: 'token' + id, item_text: '春天' })));
    const data = JSON.parse(init.body);
    writes.push(data);
    if (data.p_asset_id === 1) throw new Error('timeout');
    return Response.json(data.p_asset_id === 3);
  });
  assert.deepEqual(await _private.generatePhoneticAssets({}, 3), { claimed: 3, ready: 1, failed: 1 });
  assert.deepEqual(writes.map(x => x.p_claim_token), ['token1', 'token1', 'token2', 'token3']);
});
