'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

Object.assign(process.env, {
  SUPABASE_URL: 'https://example.supabase.co',
  SUPABASE_SERVICE_ROLE_KEY: 'test-service-role',
  LITERACY_STS_SECRET_ID: 'test-id',
  LITERACY_STS_SECRET_KEY: 'test-key',
  LITERACY_TENCENT_APP_ID: '1',
  LITERACY_TENCENT_REGION: 'ap-beijing',
  LITERACY_PHONETIC_BACKFILL_KEY: 'test-phonetic-backfill-key'
});

const { _private } = require('../index');

test('智能添加分别识别未完成待认识任务和已认识复习字', () => {
  const source = fs.readFileSync(path.resolve(__dirname, '../index.js'), 'utf8');
  assert.match(
    source,
    /child_literacy_characters\?child_id=eq\.\$\{encodeURIComponent\(childId\)\}&learned_at=is\.null&select=character/
  );
  assert.match(
    source,
    /recognized_characters\?child_id=eq\.\$\{encodeURIComponent\(childId\)\}&select=character/
  );
  assert.match(source, /skippedRecognizedCharacters/);
  assert.doesNotMatch(source, /async function loadExistingLiteracyCharacters/);
});

test('智能添加允许已认识字重新生成：转待认识会原子替换，转已认识会置顶', () => {
  const source = fs.readFileSync(path.resolve(__dirname, '../index.js'), 'utf8');
  const migration = fs.readFileSync(
    path.resolve(__dirname, '../../../supabase/sql/20260912_smart_add_recognized_to_pending.sql'),
    'utf8'
  );
  assert.match(source, /!unlearnedCharacters\.has\(character\)/);
  assert.match(source, /topRecognizedCharacterByCharacter/);
  assert.match(source, /rpc\/create_literacy_tasks_replacing_recognized_with_phonetic_assets/);
  assert.match(migration, /create or replace function public\.create_literacy_tasks_replacing_recognized_with_phonetic_assets/i);
  assert.match(migration, /delete from public\.literacy_phonetic_assets[\s\S]*delete from public\.recognized_characters[\s\S]*insert into public\.child_literacy_characters/i);
});

test('智能添加到已认识固定复用任务完成迁移，不允许落入字库分支', () => {
  const source = fs.readFileSync(path.resolve(__dirname, '../index.js'), 'utf8');
  const migration = fs.readFileSync(
    path.resolve(__dirname, '../../../supabase/sql/20260827_smart_add_recognized_literacy_tasks.sql'),
    'utf8'
  );
  assert.match(source, /body\.action === 'save_recognized_literacy_tasks'/);
  assert.match(source, /rpc\/create_recognized_literacy_tasks_with_phonetic_assets/);
  assert.match(migration, /create or replace function public\.create_recognized_literacy_tasks_with_phonetic_assets/i);
  assert.match(migration, /complete_literacy_character_with_phonetic_assets\([\s\S]*created\.id, true/);
  assert.match(migration, /attach_recognized_character_to_literacy_tts_asset/);
  const conflictFix = fs.readFileSync(
    path.resolve(__dirname, '../../../supabase/sql/20260827_smart_add_recognized_existing_task_fix.sql'),
    'utf8'
  );
  assert.match(conflictFix, /drop constraint if exists child_literacy_characters_child_id_character_key/i);
  assert.match(conflictFix, /where learned_at is null/i);
});

test('词组级字典会区分组长和长城的多音字', () => {
  assert.deepEqual(_private.phonemesForText('组长'), ['zu3', 'zhang3']);
  assert.deepEqual(_private.phonemesForText('长城'), ['chang2', 'cheng2']);
});

test('轻声保留位置但不伪造腾讯不支持的调号', () => {
  assert.deepEqual(_private.phonemesForText('妈妈'), ['ma1', null]);
});

test('家长通过快照保留补星前状态，并且必须与当前字词句一一对应', () => {
  const character = {
    character: '春',
    words: [{ text: '春天' }],
    sentences: [{ text: '春天来了' }]
  };
  const snapshot = _private.normalizeParentPassStarSnapshot({
    character: { text: '春', earned: 1, required: 3 },
    words: [{ text: '春天', earned: 0, required: 2 }],
    sentences: [{ text: '春天来了', earned: 0, required: 1 }]
  }, character);
  assert.deepEqual(snapshot.words[0], { text: '春天', earned: 0, required: 2 });
  assert.throws(() => _private.normalizeParentPassStarSnapshot({
    ...snapshot,
    words: [{ text: '夏天', earned: 0, required: 2 }]
  }, character), /教学内容不一致/);
  const recognizedSnapshot = _private.normalizeParentPassStarSnapshot({
    ...snapshot,
    sentences: []
  }, character, 'recognized');
  assert.deepEqual(recognizedSnapshot.sentences, []);
  const sentenceHiddenSnapshot = _private.normalizeParentPassStarSnapshot({
    ...snapshot,
    sentences: []
  }, character);
  assert.deepEqual(sentenceHiddenSnapshot.sentences, []);
  const sentenceOmittedSnapshot = _private.normalizeParentPassStarSnapshot({
    character: snapshot.character,
    words: snapshot.words
  }, character);
  assert.deepEqual(sentenceOmittedSnapshot.sentences, []);
});

test('家长通过审计表仅由云函数写入，客户端仅可读取自己的记录', () => {
  const source = fs.readFileSync(path.resolve(__dirname, '../index.js'), 'utf8');
  const migration = fs.readFileSync(
    path.resolve(__dirname, '../../../supabase/sql/20260920_literacy_parent_pass_records.sql'),
    'utf8'
  );
  assert.match(source, /body\.action === 'record_parent_pass'/);
  assert.match(source, /literacy_parent_pass_records/);
  assert.match(migration, /for select using \(child_id = auth\.uid\(\)\)/i);
  assert.doesNotMatch(migration, /for insert/i);
});

test('家长通过记录的删除和清空均由云函数按当前孩子范围执行', () => {
  const source = fs.readFileSync(path.resolve(__dirname, '../index.js'), 'utf8');
  assert.match(source, /body\.action === 'delete_parent_pass'/);
  assert.match(source, /body\.action === 'clear_parent_pass_records'/);
  assert.match(source, /literacy_parent_pass_records\?id=eq\.\$\{encodeURIComponent\(recordId\)\}&child_id=eq\.\$\{encodeURIComponent\(childId\)\}/);
  assert.match(source, /literacy_parent_pass_records\?child_id=eq\.\$\{encodeURIComponent\(childId\)\}/);
  assert.equal(_private.requireUuid('6ba7b810-9dad-11d1-80b4-00c04fd430c8', 'recordId'), '6ba7b810-9dad-11d1-80b4-00c04fd430c8');
  assert.throws(() => _private.requireUuid('not-a-uuid', 'recordId'), /有效的 UUID/);
});

test('家长通过会同步补满星级，撤销会按快照恢复并保留撤销标记', () => {
  const source = fs.readFileSync(path.resolve(__dirname, '../index.js'), 'utf8');
  const migration = fs.readFileSync(
    path.resolve(__dirname, '../../../supabase/sql/20260920_literacy_parent_pass_records.sql'),
    'utf8'
  );
  assert.match(source, /async function replacePracticeProgress/);
  assert.match(source, /parentPassProgressEntries\(childId, target, snapshot, true\)/);
  assert.match(source, /body\.action === 'undo_parent_pass'/);
  assert.match(source, /parentPassProgressEntries\(childId, target, snapshot, false\)/);
  assert.match(source, /loadParentPassProgressResets/);
  assert.match(migration, /undone_at timestamptz/i);
});

test('人工音素仅允许腾讯数字拼音格式', () => {
  assert.deepEqual(_private.normalizePhonemeTokens(['zu3', 'zhang3'], '组长'), ['zu3', 'zhang3']);
  assert.throws(() => _private.normalizePhonemeTokens(['zu', 'zhang3'], '组长'), /第 1 个汉字/);
  assert.throws(() => _private.normalizePhonemeTokens(['zu3'], '组长'), /数量/);
});

test('TEXT_MODE=1 只为有标注的汉字组装 wordList，轻声省略 pron', () => {
  assert.deepEqual(
    _private.wordListForPhonemeTokens('组长妈妈', ['zu3', 'zhang3', 'ma1', null]),
    [
      { word: '组', pron: [['zu3']] },
      { word: '长', pron: [['zhang3']] },
      { word: '妈', pron: [['ma1']] },
      { word: '妈' }
    ]
  );
  assert.throws(() => _private.wordListForPhonemeTokens('组长', ['zu3']), /数量/);
});

test('音素生命周期 RPC 将主业务写入与资产转移/清理置于同一事务', () => {
  const migration = fs.readFileSync(
    path.resolve(__dirname, '../../../supabase/sql/20260823_literacy_phonetic_asset_lifecycle_atomic.sql'),
    'utf8'
  );
  assert.match(migration, /create or replace function public\.complete_literacy_character_with_phonetic_assets/i);
  assert.match(migration, /insert into public\.recognized_characters[\s\S]*insert into public\.literacy_phonetic_assets[\s\S]*delete from public\.literacy_phonetic_assets/i);
  assert.match(migration, /insert into public\.known_characters[\s\S]*delete from public\.literacy_phonetic_assets/i);
  assert.match(migration, /create or replace function public\.archive_recognized_character_with_phonetic_assets[\s\S]*archived := public\.archive_recognized_character[\s\S]*delete from public\.literacy_phonetic_assets/i);
});

test('置顶只更新当前孩子的已认识字收录时间', async () => {
  const originalFetch = global.fetch;
  const calls = [];
  global.fetch = async (url, options) => {
    calls.push({ url, options });
    return {
      ok: true,
      status: 200,
      text: async () => JSON.stringify([{ recognized_at: '2026-08-27T08:00:00.000Z' }])
    };
  };
  try {
    const result = await _private.topRecognizedCharacter('child-1', 'recognized-1');
    assert.equal(result.recognizedAt, '2026-08-27T08:00:00.000Z');
    assert.match(calls[0].url, /recognized_characters\?id=eq\.recognized-1&child_id=eq\.child-1/);
    assert.equal(calls[0].options.method, 'PATCH');
    assert.match(calls[0].options.body, /recognized_at/);
  } finally {
    global.fetch = originalFetch;
  }
});

test('后台回填必须使用独立密钥，不能依赖或绕过儿童登录凭证', () => {
  assert.doesNotThrow(() => _private.requirePhoneticBackfillKey({
    headers: { 'x-phonetic-backfill-key': 'test-phonetic-backfill-key' }
  }));
  assert.throws(
    () => _private.requirePhoneticBackfillKey({ headers: { 'x-phonetic-backfill-key': 'wrong-key' } }),
    /密钥不正确/
  );
  assert.throws(() => _private.requirePhoneticBackfillKey({ headers: {} }), /缺少音素回填密钥/);
});
