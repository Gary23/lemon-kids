'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const {
  PROMPT_VERSION,
  ANCHORED_AUDIT_SYSTEM_PROMPT,
  BLIND_SYSTEM_PROMPT,
  normalizePinyinToken,
  evaluatePinyinAlignment,
  extractRecheckSegments,
  isValidRecheckSegment,
  evaluateOptionCDecision,
  evaluateAnchoredAuditDecision,
  evaluateBlindFuzzyDecision
} = require('../reading-eval-rules');
const {
  parseAndValidateBlindPayload,
  parseAndValidateAnchoredPayload,
  callAudioLlmBlind,
  callAudioLlmAnchored
} = require('../audio-llm-client');

test('冻结 Prompt 版本与无高频锚定污染示例词', () => {
  assert.equal(PROMPT_VERSION, 'blind-fuzzy-v2');
  assert.equal(ANCHORED_AUDIT_SYSTEM_PROMPT.includes('小学语文老师'), true);
  assert.equal(ANCHORED_AUDIT_SYSTEM_PROMPT.includes('挑错审查员'), false);
  assert.equal(ANCHORED_AUDIT_SYSTEM_PROMPT.includes('纠错考题'), false);
  assert.equal(ANCHORED_AUDIT_SYSTEM_PROMPT.includes('hua1'), false);
  assert.equal(ANCHORED_AUDIT_SYSTEM_PROMPT.includes('ao3'), false);
  assert.equal(ANCHORED_AUDIT_SYSTEM_PROMPT.includes('qu4'), false);
  assert.equal(ANCHORED_AUDIT_SYSTEM_PROMPT.includes('shan1'), false);
  assert.equal(BLIND_SYSTEM_PROMPT.includes('hua1'), false);
  assert.equal(BLIND_SYSTEM_PROMPT.includes('ao3'), false);
  assert.equal(BLIND_SYSTEM_PROMPT.includes('qu4'), false);
  assert.equal(BLIND_SYSTEM_PROMPT.includes('shan1'), false);
  assert.equal(BLIND_SYSTEM_PROMPT.includes('禁止省略声调数字'), true);
});

test('儿化音三形态（r2 / er5 / 合并 huar1）读对全 PASS，花读四声 hua4 精准触发补读', () => {
  for (const heard of [
    ['hua1', 'r2', 'zhen1', 'piao4', 'liang4'],
    ['hua1', 'er5', 'zhen1', 'piao4', 'liang4'],
    ['huar1', 'zhen1', 'piao4', 'liang4']
  ]) {
    const align = evaluatePinyinAlignment('花儿真漂亮', heard);
    assert.equal(align.strictTonePass, true, `expected strict pass for ${heard.join(' ')}`);
    const dec = evaluateOptionCDecision({
      targetType: 'sentence',
      targetText: '花儿真漂亮',
      alignment: align
    });
    assert.equal(dec.decision, 'PASS');
  }

  for (const heard of [
    ['hua4', 'r2', 'zhen1', 'piao4', 'liang4'],
    ['hua4', 'er5', 'zhen1', 'piao4', 'liang4'],
    ['huar4', 'zhen1', 'piao4', 'liang4']
  ]) {
    const align = evaluatePinyinAlignment('花儿真漂亮', heard);
    assert.equal(align.strictTonePass, false);
    assert.equal(align.laxTonePass, true);
    assert.deepEqual(align.toneMismatchChars.map((m) => m.char), ['花']);
    const dec = evaluateOptionCDecision({
      targetType: 'sentence',
      targetText: '花儿真漂亮',
      alignment: align
    });
    assert.equal(dec.decision, 'TRIGGER_WORD_RECHECK');
    assert.deepEqual(dec.recheckSegments.map((s) => s.text), ['花儿']);
  }
});

test('实义字无调（如 G1-22 实测 qu）绝不豁免，标记 missing_heard_tone 并触发选项 C 补读', () => {
  const align = evaluatePinyinAlignment(
    '妈妈带我去动物园看大象',
    ['ma1', 'ma5', 'dai4', 'wo3', 'qu', 'dong4', 'wu4', 'yuan2', 'kan4', 'da4', 'xiang4']
  );
  assert.equal(align.strictTonePass, false);
  assert.equal(align.laxTonePass, true);
  assert.ok(align.failureReasons.includes('missing_heard_tone'));
  assert.deepEqual(align.toneMismatchChars.map((m) => m.char), ['去']);

  const dec = evaluateOptionCDecision({
    targetType: 'sentence',
    targetText: '妈妈带我去动物园看大象',
    alignment: align
  });
  assert.equal(dec.decision, 'TRIGGER_WORD_RECHECK');
  assert.deepEqual(dec.recheckSegments.map((s) => s.text), ['我去']);
});

test('自然变调放行，且禁止全局前后鼻音宽容（金鱼->鲸鱼必须拦截）', () => {
  assert.equal(evaluatePinyinAlignment('你好', ['ni2', 'hao3']).strictTonePass, true);
  assert.equal(evaluatePinyinAlignment('水果', ['shui2', 'guo3']).strictTonePass, true);
  assert.equal(evaluatePinyinAlignment('一个', ['yi2', 'ge4']).strictTonePass, true);
  assert.equal(evaluatePinyinAlignment('不对', ['bu2', 'dui4']).strictTonePass, true);

  // 常见轻声后缀（pinyin-pro 漏标轻声的“坛子/鞋子”等）与叠词次字允许轻声 5/0，但仍拦截错误实调
  assert.equal(evaluatePinyinAlignment('坛子', ['tan2', 'zi5']).strictTonePass, true);
  assert.equal(evaluatePinyinAlignment('鞋子', ['xie2', 'zi5']).strictTonePass, true);
  assert.equal(evaluatePinyinAlignment('星星', ['xing1', 'xing5']).strictTonePass, true);
  assert.equal(evaluatePinyinAlignment('坛子', ['tan2', 'zi4']).strictTonePass, false);

  const nasalErr = evaluatePinyinAlignment('金鱼', ['jing1', 'yu2']);
  assert.equal(nasalErr.strictTonePass, false);
  assert.equal(nasalErr.laxTonePass, false);
});

test('选项 C 边界：句子 1~2 处声调存疑触发补读，>=3 处回落整句重读；词语与局部补读直接终裁', () => {
  // 2 处声调错配 -> TRIGGER_WORD_RECHECK
  const twoErr = evaluatePinyinAlignment('小猫吃鱼', ['xiao3', 'mao2', 'chi2', 'yu2']);
  assert.equal(twoErr.toneMismatchChars.length, 2);
  const dec2 = evaluateOptionCDecision({
    targetType: 'sentence',
    targetText: '小猫吃鱼',
    alignment: twoErr
  });
  assert.equal(dec2.decision, 'TRIGGER_WORD_RECHECK');
  assert.deepEqual(dec2.recheckSegments.map((s) => s.text), ['小猫', '吃鱼']);

  // 3 处声调错配 -> FAIL_RETRY_FULL
  const threeErr = evaluatePinyinAlignment('小猫吃鱼', ['xiao2', 'mao2', 'chi2', 'yu2']);
  assert.equal(threeErr.toneMismatchChars.length, 3);
  const dec3 = evaluateOptionCDecision({
    targetType: 'sentence',
    targetText: '小猫吃鱼',
    alignment: threeErr
  });
  assert.equal(dec3.decision, 'FAIL_RETRY_FULL');

  // 局部补读轮次不递归触发补读
  const recheckFail = evaluatePinyinAlignment('买菜', ['mai4', 'cai4']);
  const decRecheck = evaluateOptionCDecision({
    targetType: 'sentence',
    targetText: '买菜',
    recheckSegment: '买菜',
    alignment: recheckFail
  });
  assert.equal(decRecheck.decision, 'FAIL_RETRY_FULL');
});

test('确定性选词规则：仅取原句分句内连续子串、不跨标点、1字先右后左合并', () => {
  assert.deepEqual(
    extractRecheckSegments('天气真好，我们去公园玩吧', [{ index: 1, char: '气' }]).map((s) => s.text),
    ['天气']
  );
  assert.deepEqual(
    extractRecheckSegments('太阳公公出来了', [{ index: 1, char: '阳' }]).map((s) => s.text),
    ['太阳']
  );
  assert.deepEqual(
    extractRecheckSegments('妈妈去买菜', [{ index: 3, char: '买' }]).map((s) => s.text),
    ['买菜']
  );
  assert.deepEqual(
    extractRecheckSegments('我吃苹果', [{ index: 1, char: '吃' }]).map((s) => s.text),
    ['我吃']
  );

  // recheckSegment 归属校验：允许原句分句内连续子串，拒绝跨标点与句外词
  assert.equal(isValidRecheckSegment('天气真好，我们去公园玩吧', '天气'), true);
  assert.equal(isValidRecheckSegment('天气真好，我们去公园玩吧', '好我'), false);
  assert.equal(isValidRecheckSegment('天气真好，我们去公园玩吧', '出去'), false);
});

test('音频大模型客户端：SSE 解析、Schema 强校验、429 与超时统一归一为失败（中性重试）', async () => {
  const valid = parseAndValidateBlindPayload('{"v":true,"t":"天气","p":["tian1","qi4"]}');
  assert.deepEqual(valid, {
    isValidSpeech: true,
    heardText: '天气',
    heardPinyin: ['tian1', 'qi4']
  });
  assert.throws(() => parseAndValidateBlindPayload('{"v":"yes","t":"天气","p":[]}'), /schema_invalid_v/);

  const baseConfig = {
    baseUrl: 'https://example.invalid/v1',
    apiKey: 'sk-test',
    model: 'qwen3.5-omni-flash'
  };

  // 正常 SSE 流
  const okRes = await callAudioLlmBlind({
    config: baseConfig,
    audioBase64: 'UklGRg==',
    timeoutMs: 1000,
    fetchImpl: async () => ({
      ok: true,
      status: 200,
      headers: { get: () => 'text/event-stream' },
      text: async () =>
        'data: {"choices":[{"delta":{"content":"{\\"v\\":true,\\"t\\":\\"太阳\\","}}]}\n' +
        'data: {"choices":[{"delta":{"content":"\\"p\\":[\\"tai4\\",\\"yang2\\"]}"}}]}\n' +
        'data: [DONE]\n'
    })
  });
  assert.equal(okRes.ok, true);
  assert.deepEqual(okRes.payload.heardPinyin, ['tai4', 'yang2']);

  // HTTP 429 限流 -> ok=false, llm_rate_limited
  const rateLimited = await callAudioLlmBlind({
    config: baseConfig,
    audioBase64: 'UklGRg==',
    timeoutMs: 1000,
    fetchImpl: async () => ({ ok: false, status: 429, headers: { get: () => '' }, text: async () => '' })
  });
  assert.equal(rateLimited.ok, false);
  assert.equal(rateLimited.errorCode, 'llm_rate_limited');

  // 超时中止 -> ok=false, llm_timeout
  const timedOut = await callAudioLlmBlind({
    config: baseConfig,
    audioBase64: 'UklGRg==',
    timeoutMs: 30,
    fetchImpl: (_url, opts) => new Promise((_resolve, reject) => {
      opts.signal.addEventListener('abort', () => {
        const err = new Error('aborted');
        err.name = 'AbortError';
        reject(err);
      });
    })
  });
  assert.equal(timedOut.ok, false);
  assert.equal(timedOut.errorCode, 'llm_timeout');
});

test('normalizePinyinToken 兼容声调符号、ü/v 与独立 r 归一', () => {
  assert.deepEqual(normalizePinyinToken('ǎo'), { base: 'ao', tone: '3' });
  assert.deepEqual(normalizePinyinToken('yú'), { base: 'yu', tone: '2' });
  assert.deepEqual(normalizePinyinToken('lǜ'), { base: 'lv', tone: '4' });
  assert.deepEqual(normalizePinyinToken('r2'), { base: 'er', tone: '2' });
});

test('语文老师锚定裁决：全题型拼音自洽兜底、wrong_chars 标红映射与 SSE 客户端校验', async () => {
  // 1. 单字自洽兜底：模型听出 ['ao3'] 却误写 passed=false -> 修正为 PASS
  const aoFixed = evaluateAnchoredAuditDecision({
    targetType: 'character',
    targetText: '袄',
    payload: { isValidSpeech: true, passed: false, heardText: '袄', heardPinyin: ['ao3'], wrongChars: [] }
  });
  assert.equal(aoFixed.decision, 'PASS');

  // 1b. 词语/句子全题型自洽兜底：模型听出正确拼音（含自然变调/轻声后缀）却误写 passed=false -> 修正为 PASS
  const wordFixed = evaluateAnchoredAuditDecision({
    targetType: 'word',
    targetText: '坛子',
    payload: { isValidSpeech: true, passed: false, heardText: '坛子', heardPinyin: ['tan2', 'zi5'], wrongChars: [] }
  });
  assert.equal(wordFixed.decision, 'PASS');

  const sentenceFixed = evaluateAnchoredAuditDecision({
    targetType: 'sentence',
    targetText: '春天来了',
    payload: { isValidSpeech: true, passed: false, heardText: '春天来了', heardPinyin: ['chun1', 'tian1', 'lai2', 'le5'], wrongChars: [] }
  });
  assert.equal(sentenceFixed.decision, 'PASS');

  // 1c. 词句存在任意音节/声调错读时，自洽兜底绝不误放行
  const wordRealFail = evaluateAnchoredAuditDecision({
    targetType: 'word',
    targetText: '金鱼',
    payload: { isValidSpeech: true, passed: false, heardText: '鲸鱼', heardPinyin: ['jing1', 'yu2'], wrongChars: ['金'] }
  });
  assert.equal(wordRealFail.decision, 'FAIL_RETRY_FULL');
  assert.deepEqual(wordRealFail.wrongCharacterIndexes, [0]);

  // 2. 单字真错读（如 chi2 / hao3）绝不误放行
  const chiFail = evaluateAnchoredAuditDecision({
    targetType: 'character',
    targetText: '吃',
    payload: { isValidSpeech: true, passed: false, heardText: '吃', heardPinyin: ['chi2'], wrongChars: ['吃'] }
  });
  assert.equal(chiFail.decision, 'FAIL_RETRY_FULL');
  assert.deepEqual(chiFail.wrongCharacterIndexes, [0]);

  // 3. 词句错读按 wrong_chars 精准定位标红索引
  const sentFail = evaluateAnchoredAuditDecision({
    targetType: 'sentence',
    targetText: '我们一起看花',
    payload: { isValidSpeech: true, passed: false, heardText: '我们一起看瓜', heardPinyin: ['wo3', 'men5', 'yi4', 'qi3', 'kan4', 'gua1'], wrongChars: ['花'] }
  });
  assert.equal(sentFail.decision, 'FAIL_RETRY_FULL');
  assert.deepEqual(sentFail.wrongCharacterIndexes, [5]);

  // 4. 无效语音 -> RETRY_NEUTRAL
  const noSpeech = evaluateAnchoredAuditDecision({
    targetType: 'word',
    targetText: '坛子',
    payload: { isValidSpeech: false, passed: false, heardText: '', heardPinyin: [], wrongChars: [] }
  });
  assert.equal(noSpeech.decision, 'RETRY_NEUTRAL');

  // 5. callAudioLlmAnchored SSE 解析与校验
  const parsed = parseAndValidateAnchoredPayload('{"is_valid_speech":true,"heard_text":"坛子","heard_pinyin":["tan2","zi5"],"passed":true,"wrong_chars":[]}');
  assert.equal(parsed.passed, true);
  assert.deepEqual(parsed.heardPinyin, ['tan2', 'zi5']);

  const llmRes = await callAudioLlmAnchored({
    config: { baseUrl: 'https://example.invalid/v1', apiKey: 'sk-test', model: 'qwen3.5-omni-flash' },
    audioBase64: 'UklGRg==',
    targetText: '坛子',
    targetType: 'word',
    timeoutMs: 1000,
    fetchImpl: async () => ({
      ok: true,
      status: 200,
      headers: { get: () => 'text/event-stream' },
      text: async () =>
        'data: {"choices":[{"delta":{"content":"{\\"is_valid_speech\\":true,\\"heard_text\\":\\"坛子\\",\\"heard_pinyin\\":[\\"tan2\\",\\"zi5\\"],\\"passed\\":true,\\"wrong_chars\\":[]}"}}]}\n' +
        'data: [DONE]\n'
    })
  });
  assert.equal(llmRes.ok, true);
  assert.equal(llmRes.payload.passed, true);
});

test('无锚定盲听口径 1（blind-fuzzy-v2）：莺歌->歌歌必拦，平翘舌/前后鼻音/非首字轻声放行，漏字必拦', () => {
  // 1. 莺歌读成歌歌 -> 精准标红索引 0 拦截
  const yinggeFail = evaluateBlindFuzzyDecision({
    targetText: '莺歌',
    payload: { isValidSpeech: true, heardText: '歌歌', heardPinyin: ['ge1', 'ge1'] }
  });
  assert.equal(yinggeFail.decision, 'FAIL_RETRY_FULL');
  assert.deepEqual(yinggeFail.wrongCharacterIndexes, [0]);

  // 2. 其他明显换字与漏实义字必拦
  const guaFail = evaluateBlindFuzzyDecision({
    targetText: '我们一起看花',
    payload: { isValidSpeech: true, heardText: '我们一起看瓜', heardPinyin: ['wo3', 'men5', 'yi4', 'qi3', 'kan4', 'gua1'] }
  });
  assert.equal(guaFail.decision, 'FAIL_RETRY_FULL');
  assert.deepEqual(guaFail.wrongCharacterIndexes, [5]);

  const omitFail = evaluateBlindFuzzyDecision({
    targetText: '春天来了',
    payload: { isValidSpeech: true, heardText: '春来了', heardPinyin: ['chun1', 'lai2', 'le5'] }
  });
  assert.equal(omitFail.decision, 'FAIL_RETRY_FULL');
  assert.deepEqual(omitFail.wrongCharacterIndexes, [1]);

  // 3. 平翘舌与前后鼻音放行
  assert.equal(
    evaluateBlindFuzzyDecision({
      targetText: '山羊',
      payload: { isValidSpeech: true, heardText: '三羊', heardPinyin: ['san1', 'yang2'] }
    }).decision,
    'PASS'
  );
  assert.equal(
    evaluateBlindFuzzyDecision({
      targetText: '金鱼',
      payload: { isValidSpeech: true, heardText: '鲸鱼', heardPinyin: ['jing1', 'yu2'] }
    }).decision,
    'PASS'
  );

  // 4. 常见口语非首字轻声与口径 1 音节对放行
  assert.equal(
    evaluateBlindFuzzyDecision({
      targetText: '衣服',
      payload: { isValidSpeech: true, heardText: '衣服', heardPinyin: ['yi1', 'fu5'] }
    }).decision,
    'PASS'
  );
  assert.equal(
    evaluateBlindFuzzyDecision({
      targetText: '太阳公公出来了',
      payload: { isValidSpeech: true, heardText: '太阳公公出来了', heardPinyin: ['tai4', 'yang3', 'gong1', 'gong5', 'chu1', 'lai2', 'le5'] }
    }).decision,
    'PASS'
  );

  // 5. 无有效人声 -> RETRY_NEUTRAL
  assert.equal(
    evaluateBlindFuzzyDecision({
      targetText: '莺歌',
      payload: { isValidSpeech: false, heardText: '', heardPinyin: [] }
    }).decision,
    'RETRY_NEUTRAL'
  );
});

test('单字多音字任意合法读音均算对；词语和句子保持上下文语境读音不放开无关多音', () => {
  // 1. 同音节异调多音字：数（shu4 / shu3 / shuo4）在 strictTonePass 和盲听裁决下均通过
  for (const py of ['shu4', 'shu3', 'shuo4']) {
    const align = evaluatePinyinAlignment('数', [py], { allowSingleCharPolyphone: true });
    assert.equal(align.strictTonePass, true, `数 should strict-pass for ${py}`);
    const decision = evaluateBlindFuzzyDecision({
      targetType: 'character',
      targetText: '数',
      payload: { isValidSpeech: true, heardText: '数', heardPinyin: [py] }
    });
    assert.equal(decision.decision, 'PASS', `数 blind-fuzzy should PASS for ${py}`);
  }

  // 2. 异音节多音字：长(chang2/zhang3)、乐(le4/yue4)、行(xing2/hang2)、重(zhong4/chong2)、觉(jue2/jiao4)
  const polyCases = [
    ['长', ['chang2', 'zhang3', 'zang3']],
    ['乐', ['le4', 'yue4']],
    ['行', ['xing2', 'hang2']],
    ['重', ['zhong4', 'chong2']],
    ['觉', ['jue2', 'jiao4']]
  ];
  for (const [ch, readings] of polyCases) {
    for (const py of readings) {
      const res = evaluateBlindFuzzyDecision({
        targetType: 'character',
        targetText: ch,
        payload: { isValidSpeech: true, heardText: ch, heardPinyin: [py] }
      });
      assert.equal(res.decision, 'PASS', `${ch} should PASS for ${py}`);
    }
  }

  // 3. 单字明显读成无关音节仍拦截
  const wrongSingle = evaluateBlindFuzzyDecision({
    targetType: 'character',
    targetText: '数',
    payload: { isValidSpeech: true, heardText: '花', heardPinyin: ['hua1'] }
  });
  assert.equal(wrongSingle.decision, 'FAIL_RETRY_FULL');
  assert.deepEqual(wrongSingle.wrongCharacterIndexes, [0]);

  // 4. 词语/句子不放开无关多音：如“长大”应读 zhang3 da4，读成 chang2 da4 必拦
  const wordPolyFail = evaluateBlindFuzzyDecision({
    targetType: 'word',
    targetText: '长大',
    payload: { isValidSpeech: true, heardText: '长打', heardPinyin: ['chang2', 'da4'] }
  });
  assert.equal(wordPolyFail.decision, 'FAIL_RETRY_FULL');
  assert.deepEqual(wordPolyFail.wrongCharacterIndexes, [0]);

  const sentencePolyFail = evaluateBlindFuzzyDecision({
    targetType: 'sentence',
    targetText: '音乐很好听',
    payload: { isValidSpeech: true, heardText: '音了很好听', heardPinyin: ['yin1', 'le4', 'hen3', 'hao3', 'ting1'] }
  });
  assert.equal(sentencePolyFail.decision, 'FAIL_RETRY_FULL');
  assert.deepEqual(sentencePolyFail.wrongCharacterIndexes, [1]);
});
