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

test('智能添加预览支持截断第 3 个词，保存严格校验 1～2 个词', () => {
  const allowed = new Set(['春', '天', '风', '花', '来', '了']);

  // 1. 预览模式（truncateExtraWords=true）自动截取前 2 个词
  const previewTasks = _private.validateGeneratedTasks(
    {
      items: [{
        character: '春',
        words: [{ text: '春天' }, { text: '春风' }, { text: '春花' }],
        sentence: { text: '春天来了' }
      }]
    },
    ['春'],
    allowed,
    { truncateExtraWords: true }
  );
  assert.equal(previewTasks[0].words.length, 2);
  assert.deepEqual(previewTasks[0].words.map((w) => w.text), ['春天', '春风']);

  // 2. 保存模式允许 1 个词和 2 个词
  const oneWord = _private.validateGeneratedTasks(
    {
      items: [{
        character: '春',
        words: [{ text: '春天' }],
        sentence: { text: '春天来了' }
      }]
    },
    ['春'],
    allowed
  );
  assert.equal(oneWord[0].words.length, 1);

  const twoWords = _private.validateGeneratedTasks(
    {
      items: [{
        character: '春',
        words: [{ text: '春天' }, { text: '春风' }],
        sentence: { text: '春天来了' }
      }]
    },
    ['春'],
    allowed
  );
  assert.equal(twoWords[0].words.length, 2);

  // 3. 保存模式拒绝 0 个词或 3 个词（返回 400）
  assert.throws(
    () => _private.validateGeneratedTasks(
      { items: [{ character: '春', words: [], sentence: { text: '春天来了' } }] },
      ['春'],
      allowed
    ),
    (err) => err.statusCode === 400 && /至少需要 1 个词语/.test(err.message)
  );
  assert.throws(
    () => _private.validateGeneratedTasks(
      {
        items: [{
          character: '春',
          words: [{ text: '春天' }, { text: '春风' }, { text: '春花' }],
          sentence: { text: '春天来了' }
        }]
      },
      ['春'],
      allowed
    ),
    (err) => err.statusCode === 400 && /最多保存 2 个词语/.test(err.message)
  );
});

test('帮助记录复用历史词句最多带出 2 个词', () => {
  const reused = _private.reusableHelpTask({
    words: [{ text: '朴素' }, { text: '简朴' }, { text: '古朴' }],
    sentences: [{ text: '他穿着很朴素。' }]
  }, '朴');
  assert.ok(reused);
  assert.deepEqual(reused.words.map((w) => w.text), ['朴素', '简朴']);
});

test('家长确认通过快照同时兼容老数据 3 词与新版前端 2 词', () => {
  const character = {
    id: '33333333-3333-4333-8333-333333333333',
    character: '朴',
    words: [{ text: '朴素' }, { text: '简朴' }, { text: '古朴' }],
    sentences: [{ text: '他穿着很朴素。' }]
  };

  // 新版客户端只传前 2 词快照
  const twoWordSnapshot = _private.normalizeParentPassStarSnapshot({
    character: { text: '朴', earned: 1, required: 2 },
    words: [
      { text: '朴素', earned: 0, required: 1 },
      { text: '简朴', earned: 1, required: 1 }
    ],
    sentences: [{ text: '他穿着很朴素。', earned: 0, required: 1 }]
  }, character, 'task');
  assert.equal(twoWordSnapshot.words.length, 2);

  // 映射为进度表条目时精准覆盖前 2 个词的 itemOrder
  const entries = _private.parentPassProgressEntries(
    '11111111-1111-4111-8111-111111111111',
    { character, contentSource: 'task' },
    twoWordSnapshot,
    true
  );
  const wordEntries = entries.filter((item) => item.targetType === 'word');
  assert.deepEqual(wordEntries.map((item) => item.itemOrder), [0, 1]);

  // 旧版客户端传 3 词快照同样兼容
  const threeWordSnapshot = _private.normalizeParentPassStarSnapshot({
    character: { text: '朴', earned: 1, required: 2 },
    words: [
      { text: '朴素', earned: 0, required: 1 },
      { text: '简朴', earned: 1, required: 1 },
      { text: '古朴', earned: 0, required: 1 }
    ],
    sentences: [{ text: '他穿着很朴素。', earned: 0, required: 1 }]
  }, character, 'task');
  assert.equal(threeWordSnapshot.words.length, 3);

  // 传 1 词快照（与 2 词、3 词都不符）必须拒绝
  assert.throws(
    () => _private.normalizeParentPassStarSnapshot({
      character: { text: '朴', earned: 1, required: 2 },
      words: [{ text: '朴素', earned: 0, required: 1 }],
      sentences: [{ text: '他穿着很朴素。', earned: 0, required: 1 }]
    }, character, 'task'),
    (err) => err.statusCode === 400 && /星级快照数量与当前教学内容不一致/.test(err.message)
  );
});
