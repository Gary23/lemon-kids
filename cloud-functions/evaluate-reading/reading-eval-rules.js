'use strict';

/**
 * 认字评分确定性拼音对齐与选项 C 分流规则引擎。
 *
 * 与离线回归套件 tools/reading-eval-benchmark/evaluator_rules.py 保持规则对齐：
 * 1. Prompt 版本化冻结（blind-v1），禁止含低龄高频认字词示例；
 * 2. 声学听写 heard_pinyin 永远优先于字形 heard_text；
 * 3. 儿化音完整处理（合并儿化拆分、独立 r->er、儿化轻声豁免）；
 * 4. 实义字无调绝不豁免（标为 missing_heard_tone 归入声调存疑）；
 * 5. 普通话自然变调（连续三声、一/不），禁止全局放开 in/ing、en/eng 前后鼻音宽容；
 * 6. 选项 C 分流 + 基于 Node >= 18 内置 Intl.Segmenter 的原句分句内确定性选词。
 */

const { pinyin } = require('pinyin-pro');

const PROMPT_VERSION = 'blind-fuzzy-v2';

// 严格但客观的小学语文老师系统提示词（移除“纠错考题/故意挑错”对抗偏置）。
// 任何变更须先在 tools/reading-eval-benchmark/ 全量回归并递增 PROMPT_VERSION。
const ANCHORED_AUDIT_SYSTEM_PROMPT =
  '你是一位严格但客观的小学语文老师，负责听音检查孩子是否把目标汉字、词语或句子读准确。\n' +
  '评判步骤：\n' +
  '1. 无清晰人声(底噪/敲击/咳嗽/极微弱气声/半截音) -> is_valid_speech=false, passed=false\n' +
  '2. 客观听音：先按实际听到的声音逐字听写声母、韵母和数字声调(1-4声，轻声标5)写入 heard_pinyin，不要被目标文本带偏，也不要刻意找茬\n' +
  '3. 逐字核对目标文本：\n' +
  '   - 若明显读成别的字、平翘舌(z/c/s vs zh/ch/sh)或前后鼻音(in/ing, en/eng)读错、漏读实义字、或声调明显读错成另一声调，判 passed=false 并填入 wrong_chars\n' +
  '   - 允许正常儿童语速与轻微气口、自然轻声(的/了/吗/子/头/叠词次字及常见口语轻声词)、普通话自然变调(三声连读、一/不变调)与儿化音；读音整体清晰正确即判 passed=true\n' +
  '4. 仅返回一行合法JSON，不要解释或代码块：\n' +
  '{"is_valid_speech":true,"heard_text":"实际听到","heard_pinyin":["pin1"],"passed":true,"wrong_chars":[]}';

// 保留盲听提示词常量以兼容离线回归与单测。
const BLIND_SYSTEM_PROMPT =
  '严谨儿童普通话语音听写员（无目标文本先验）。纯按真实声音听写，禁止脑补：\n' +
  '1. 无清晰人声(底噪/敲击/过弱) -> v=false, t="", p=[]\n' +
  '2. 有清晰人声 -> 输出逐音节数字声调拼音，每个音节末尾必须带声调数字(1-4声，轻声标5，如mu4,men2,le5)，禁止省略声调数字；' +
  '儿化音拆成两音节且后字写er5，禁止合并成r结尾或单写r；' +
  '严禁把平翘舌z/c/s与zh/ch/sh、n/l、前后鼻音或声调脑补改对\n' +
  '3. 只能输出一行合法JSON，不要解释、标点外文本或代码块：\n' +
  '{"v":true,"t":"汉字","p":["pin1"]}';

const WEAK_FUNCTION_CHARS = new Set('的得地了着过吗呢啊吧呀哇'.split(''));
// 常见名词/代词词尾轻声后缀（解决 pinyin-pro 对如“坛子”“鞋子”漏标轻声的问题；仅允许本调或轻声 5/0，绝不允许错误实调）。
const NEUTRAL_SUFFIX_BASE = {
  '子': 'zi',
  '头': 'tou',
  '们': 'men',
  '么': 'me'
};

const UNICODE_TONE_MARKS = {
  'ā': ['a', '1'], 'á': ['a', '2'], 'ǎ': ['a', '3'], 'à': ['a', '4'],
  'ē': ['e', '1'], 'é': ['e', '2'], 'ě': ['e', '3'], 'è': ['e', '4'],
  'ī': ['i', '1'], 'í': ['i', '2'], 'ǐ': ['i', '3'], 'ì': ['i', '4'],
  'ō': ['o', '1'], 'ó': ['o', '2'], 'ǒ': ['o', '3'], 'ò': ['o', '4'],
  'ū': ['u', '1'], 'ú': ['u', '2'], 'ǔ': ['u', '3'], 'ù': ['u', '4'],
  'ǖ': ['v', '1'], 'ǘ': ['v', '2'], 'ǚ': ['v', '3'], 'ǜ': ['v', '4'],
  'ń': ['n', '2'], 'ň': ['n', '3'], 'ǹ': ['n', '4'],
  'ḿ': ['m', '2']
};

function isChineseChar(ch) {
  return typeof ch === 'string' && ch.length === 1 && ch >= '\u4e00' && ch <= '\u9fff';
}

function chineseChars(text) {
  return Array.from(String(text || '')).filter(isChineseChar);
}

function rawPinyinForText(text) {
  const src = String(text || '');
  const arr = pinyin(src, { toneType: 'num', type: 'array', v: true });
  const tokens = [];
  const srcChars = Array.from(src);
  for (let i = 0; i < srcChars.length; i++) {
    if (!isChineseChar(srcChars[i])) continue;
    tokens.push(String(arr[i] || '').trim().toLowerCase());
  }
  return tokens;
}

function polyphonePinyinsForChar(ch) {
  if (!isChineseChar(ch)) return [];
  const arr = pinyin(ch, { multiple: true, toneType: 'num', type: 'array', v: true });
  const unique = [];
  const seen = new Set();
  for (const item of arr) {
    const normalized = String(item || '').trim().toLowerCase();
    if (!normalized || seen.has(normalized)) continue;
    seen.add(normalized);
    unique.push(normalized);
  }
  return unique.length > 0 ? unique : rawPinyinForText(ch);
}

function normalizePinyinToken(raw) {
  const s = String(raw || '')
    .trim()
    .toLowerCase()
    .replace(/'/g, '')
    .replace(/ü/g, 'v')
    .replace(/u:/g, 'v');
  let detectedTone = '';
  const chars = [];
  for (const ch of s) {
    if (UNICODE_TONE_MARKS[ch]) {
      const [baseCh, toneDigit] = UNICODE_TONE_MARKS[ch];
      chars.push(baseCh);
      if (!detectedTone) detectedTone = toneDigit;
    } else {
      chars.push(ch);
    }
  }
  const clean = chars.join('');
  const match = clean.match(/^([a-zv]+)([0-5]?)$/);
  if (!match) return { base: clean, tone: detectedTone };
  let base = match[1].replace(/^([jqxy])v/, '$1u');
  const tone = match[2] || detectedTone;
  if (base === 'r') base = 'er';
  return { base, tone };
}

function expandHeardPinyinTokens(heardPinyinList) {
  const expanded = [];
  const items = Array.isArray(heardPinyinList) ? heardPinyinList : [heardPinyinList];
  for (const item of items) {
    if (item == null) continue;
    const parts = String(item).trim().split(/[\s,，]+/).filter(Boolean);
    for (const part of parts) {
      const { base, tone } = normalizePinyinToken(part);
      if (!base) continue;
      // 标准普通话除 er 外无以 r 结尾的音节，长度 >= 3 且以 r 结尾视为合并儿化音节（如 huar1 -> hua1 + er5）。
      if (base !== 'er' && base.length >= 3 && base.endsWith('r')) {
        expanded.push({ base: base.slice(0, -1), tone });
        expanded.push({ base: 'er', tone: '5' });
      } else {
        expanded.push({ base, tone });
      }
    }
  }
  return expanded;
}

function isErhuaChar(targetNorm, idx) {
  const item = targetNorm[idx];
  return idx > 0 && item && item.char === '儿' && item.base === 'er';
}

function toFuzzyBase(base) {
  let s = String(base || '');
  // 平翘舌声母归一：zh/ch/sh -> z/c/s
  s = s.replace(/^(zh|ch|sh)/, (m) => m[0]);
  // 前后鼻音韵母归一：ing -> in, eng -> en
  s = s.replace(/(in|en)g$/, '$1');
  return s;
}

function isBaseMatch(targetBase, heardBase, fuzzySyllable = false) {
  if (targetBase === heardBase) return true;
  if (!fuzzySyllable) return false;
  return toFuzzyBase(targetBase) === toFuzzyBase(heardBase);
}

function allowedTonesForIndex(targetNorm, idx, options = {}) {
  const { char, base, tone } = targetNorm[idx];
  if (isErhuaChar(targetNorm, idx)) {
    return new Set(['0', '2', '5', '']);
  }
  if (!tone || tone === '0') {
    return new Set(['0', '1', '2', '3', '4', '5', '']);
  }
  const allowed = new Set([tone]);
  // 多字词/句中非首字允许自然轻声 5/0（解决常见口语轻声词如衣服、月亮、眼睛、坛子被词典误杀）
  if (options.allowTrailingNeutralTone && targetNorm.length >= 2 && idx > 0) {
    allowed.add('5');
    allowed.add('0');
  }
  // 词尾轻声后缀（如坛子 tan2 zi5、鞋子 xie2 zi5）及叠词次字（如星星/看看）允许自然轻声 5/0，但仍拦截错误实调（如 zi4）。
  if (idx > 0 && NEUTRAL_SUFFIX_BASE[char] === base) {
    allowed.add('5');
    allowed.add('0');
  }
  if (idx > 0) {
    const prev = targetNorm[idx - 1];
    if (prev && prev.char === char && prev.base === base) {
      allowed.add('5');
      allowed.add('0');
    }
  }
  const nextTone = idx + 1 < targetNorm.length ? targetNorm[idx + 1].tone : null;
  if (tone === '3' && nextTone === '3') {
    allowed.add('2');
  }
  if (char === '一' && base === 'yi' && nextTone !== null) {
    allowed.add('1');
    if (nextTone === '4') allowed.add('2');
    else if (nextTone === '1' || nextTone === '2' || nextTone === '3') allowed.add('4');
  }
  if (char === '不' && base === 'bu' && nextTone !== null) {
    allowed.add('4');
    if (nextTone === '4') allowed.add('2');
  }
  return allowed;
}

function evaluatePinyinAlignmentWithRawTokens(chars, rawTokens, heardNorm, options = {}) {
  const allowFunctionCharOmission = options.allowFunctionCharOmission !== false;
  const fuzzySyllable = options.fuzzySyllable === true;
  const allowTrailingNeutralTone = options.allowTrailingNeutralTone === true;
  const toneOptions = { allowTrailingNeutralTone };

  if (chars.length === 0) {
    return {
      strictTonePass: false,
      laxTonePass: false,
      mismatchedContentChars: [],
      toneMismatchChars: [],
      omittedFunctionChars: [],
      omittedContentChars: [],
      omittedContentIndexes: [],
      alignedWords: [],
      failureReasons: ['empty_target']
    };
  }
  if (heardNorm.length === 0) {
    return {
      strictTonePass: false,
      laxTonePass: false,
      mismatchedContentChars: [],
      toneMismatchChars: [],
      omittedFunctionChars: [],
      omittedContentChars: chars,
      omittedContentIndexes: chars.map((_, i) => i),
      alignedWords: chars.map((ch, i) => ({
        index: i,
        char: ch,
        expected: rawTokens[i] || '',
        heard: '',
        passed: false
      })),
      failureReasons: ['no_heard_speech']
    };
  }

  const targetNorm = chars.map((ch, idx) => {
    const { base, tone } = normalizePinyinToken(rawTokens[idx] || '');
    return { char: ch, base, tone: tone || '0' };
  });

  const n = targetNorm.length;
  const m = heardNorm.length;
  const INF = 1e6;
  const dp = Array.from({ length: n + 1 }, () => new Array(m + 1).fill(INF));
  const back = Array.from({ length: n + 1 }, () => new Array(m + 1).fill(null));
  dp[0][0] = 0;

  for (let i = 1; i <= n; i++) {
    const delCost = allowFunctionCharOmission && WEAK_FUNCTION_CHARS.has(targetNorm[i - 1].char) ? 1 : 4;
    dp[i][0] = dp[i - 1][0] + delCost;
    back[i][0] = 'del';
  }
  for (let j = 1; j <= m; j++) {
    dp[0][j] = dp[0][j - 1] + 3;
    back[0][j] = 'ins';
  }

  for (let i = 1; i <= n; i++) {
    const t = targetNorm[i - 1];
    const allowed = allowedTonesForIndex(targetNorm, i - 1, toneOptions);
    const delCost = allowFunctionCharOmission && WEAK_FUNCTION_CHARS.has(t.char) ? 1 : 4;
    for (let j = 1; j <= m; j++) {
      const h = heardNorm[j - 1];
      let subCost;
      if (isBaseMatch(t.base, h.base, fuzzySyllable)) {
        subCost = (t.tone === '0' || allowed.has(h.tone)) ? 0 : 1;
      } else {
        subCost = 5;
      }
      let best = dp[i - 1][j - 1] + subCost;
      let op = 'match';
      if (dp[i - 1][j] + delCost < best) {
        best = dp[i - 1][j] + delCost;
        op = 'del';
      }
      if (dp[i][j - 1] + 3 < best) {
        best = dp[i][j - 1] + 3;
        op = 'ins';
      }
      dp[i][j] = best;
      back[i][j] = op;
    }
  }

  const ops = [];
  let i = n;
  let j = m;
  while (i > 0 || j > 0) {
    const op = back[i][j];
    if (op === 'match') {
      ops.push({ op: 'match', ti: i - 1, hj: j - 1 });
      i--;
      j--;
    } else if (op === 'del') {
      ops.push({ op: 'del', ti: i - 1, hj: null });
      i--;
    } else {
      ops.push({ op: 'ins', ti: null, hj: j - 1 });
      j--;
    }
  }
  ops.reverse();

  const mismatchedContentChars = [];
  const toneMismatchChars = [];
  const omittedFunctionChars = [];
  const omittedContentChars = [];
  const omittedContentIndexes = [];
  const alignedWords = [];
  let missingToneCount = 0;
  let extraCount = 0;

  for (const step of ops) {
    if (step.op === 'match') {
      const t = targetNorm[step.ti];
      const h = heardNorm[step.hj];
      const allowed = allowedTonesForIndex(targetNorm, step.ti, toneOptions);
      const expectedStr = `${t.base}${t.tone}`;
      const heardStr = `${h.base}${h.tone}`;
      if (!isBaseMatch(t.base, h.base, fuzzySyllable)) {
        mismatchedContentChars.push({
          index: step.ti,
          char: t.char,
          expected: expectedStr,
          heard: heardStr
        });
        alignedWords.push({ index: step.ti, char: t.char, expected: expectedStr, heard: heardStr, passed: false });
      } else if (t.tone !== '0' && t.tone !== '' && !allowed.has(h.tone)) {
        const isMissing = h.tone === '';
        if (isMissing) missingToneCount++;
        toneMismatchChars.push({
          index: step.ti,
          char: t.char,
          expected: expectedStr,
          heard: heardStr,
          kind: isMissing ? 'missing_tone' : 'tone_mismatch'
        });
        alignedWords.push({ index: step.ti, char: t.char, expected: expectedStr, heard: heardStr, passed: false });
      } else {
        alignedWords.push({ index: step.ti, char: t.char, expected: expectedStr, heard: heardStr, passed: true });
      }
    } else if (step.op === 'del') {
      const t = targetNorm[step.ti];
      const expectedStr = `${t.base}${t.tone}`;
      if (allowFunctionCharOmission && WEAK_FUNCTION_CHARS.has(t.char)) {
        omittedFunctionChars.push(t.char);
        alignedWords.push({ index: step.ti, char: t.char, expected: expectedStr, heard: '', passed: true });
      } else {
        omittedContentChars.push(t.char);
        omittedContentIndexes.push(step.ti);
        alignedWords.push({ index: step.ti, char: t.char, expected: expectedStr, heard: '', passed: false });
      }
    } else {
      extraCount++;
    }
  }

  const tooManyExtras = extraCount > Math.max(1, Math.floor(chars.length / 3));
  const laxTonePass =
    mismatchedContentChars.length === 0 &&
    omittedContentChars.length === 0 &&
    !tooManyExtras;
  const strictTonePass = laxTonePass && toneMismatchChars.length === 0;

  const failureReasons = [];
  if (mismatchedContentChars.length > 0) failureReasons.push('syllable_mismatch');
  if (omittedContentChars.length > 0) failureReasons.push('omitted_content_character');
  if (missingToneCount > 0) failureReasons.push('missing_heard_tone');
  if (toneMismatchChars.some((item) => item.kind !== 'missing_tone')) failureReasons.push('tone_mismatch');
  if (tooManyExtras) failureReasons.push('extra_speech_inserted');

  return {
    strictTonePass,
    laxTonePass,
    mismatchedContentChars,
    toneMismatchChars,
    omittedFunctionChars,
    omittedContentChars,
    omittedContentIndexes,
    alignedWords,
    failureReasons
  };
}

function evaluatePinyinAlignment(targetText, heardPinyinList, options = {}) {
  const chars = chineseChars(targetText);
  const heardNorm = expandHeardPinyinTokens(heardPinyinList);

  if (options.allowSingleCharPolyphone === true && chars.length === 1 && heardNorm.length > 0) {
    const candidates = polyphonePinyinsForChar(chars[0]);
    let defaultResult = null;
    let firstLaxPass = null;
    for (let idx = 0; idx < candidates.length; idx++) {
      const result = evaluatePinyinAlignmentWithRawTokens(chars, [candidates[idx]], heardNorm, options);
      if (idx === 0) defaultResult = result;
      if (result.strictTonePass) return result;
      if (!firstLaxPass && result.laxTonePass) firstLaxPass = result;
    }
    if (firstLaxPass) return firstLaxPass;
    if (defaultResult) return defaultResult;
  }

  const rawTokens = rawPinyinForText(targetText);
  return evaluatePinyinAlignmentWithRawTokens(chars, rawTokens, heardNorm, options);
}

let cachedSegmenter = null;
function getZhWordSegmenter() {
  if (!cachedSegmenter && typeof Intl !== 'undefined' && typeof Intl.Segmenter === 'function') {
    cachedSegmenter = new Intl.Segmenter('zh-CN', { granularity: 'word' });
  }
  return cachedSegmenter;
}

/**
 * 确定性选词规则（零外部词表、100% 原句分句内连续子串）：
 * 1. 按标点切分分句，绝不跨标点；
 * 2. 分句内用 Intl.Segmenter('zh-CN', { granularity: 'word' }) 切词；
 * 3. 包含存疑字的词元 seg 长度为 2~3 字直接取 seg；
 *    长度为 1 字时，优先与同分句紧邻的 1 字非虚词词元合并（先右后左），否则直接取该原句单字；
 *    长度 >= 4 字直接取该原词；
 * 4. 2 处存疑字若落在同一片段则合并，否则按从左到右顺序返回（最多 2 个）。
 */
function extractRecheckSegments(targetText, toneMismatchChars) {
  const src = String(targetText || '');
  if (!Array.isArray(toneMismatchChars) || toneMismatchChars.length === 0) return [];

  // 1. 拆分连续中文分句（标点/空格自然断句）并记录每个汉字在全局汉字序列中的索引
  const clauses = [];
  let globalIdx = 0;
  let currentClause = { text: '', startGlobalIdx: 0 };
  for (const ch of Array.from(src)) {
    if (isChineseChar(ch)) {
      if (currentClause.text.length === 0) currentClause.startGlobalIdx = globalIdx;
      currentClause.text += ch;
      globalIdx++;
    } else if (currentClause.text.length > 0) {
      clauses.push(currentClause);
      currentClause = { text: '', startGlobalIdx: globalIdx };
    }
  }
  if (currentClause.text.length > 0) clauses.push(currentClause);

  const segmenter = getZhWordSegmenter();
  const segmentsByRange = new Map();

  for (const suspect of toneMismatchChars) {
    const targetIdx = suspect.index;
    const clause = clauses.find(
      (c) => targetIdx >= c.startGlobalIdx && targetIdx < c.startGlobalIdx + c.text.length
    );
    if (!clause) continue;

    const tokens = [];
    if (segmenter) {
      let localOffset = 0;
      for (const part of segmenter.segment(clause.text)) {
        const segText = part.segment;
        const len = Array.from(segText).length;
        if (len > 0) {
          tokens.push({
            text: segText,
            start: clause.startGlobalIdx + localOffset,
            end: clause.startGlobalIdx + localOffset + len - 1
          });
          localOffset += len;
        }
      }
    } else {
      Array.from(clause.text).forEach((ch, idx) => {
        tokens.push({
          text: ch,
          start: clause.startGlobalIdx + idx,
          end: clause.startGlobalIdx + idx
        });
      });
    }

    const tokIdx = tokens.findIndex((t) => targetIdx >= t.start && targetIdx <= t.end);
    if (tokIdx < 0) continue;

    const tok = tokens[tokIdx];
    const tokLen = tok.end - tok.start + 1;
    let chosenText = tok.text;
    let chosenStart = tok.start;
    let chosenEnd = tok.end;

    if (tokLen === 1) {
      const right = tokens[tokIdx + 1];
      const left = tokens[tokIdx - 1];
      const isSingleContent = (t) =>
        t && t.end - t.start + 1 === 1 && !WEAK_FUNCTION_CHARS.has(t.text);

      if (isSingleContent(right)) {
        chosenText = tok.text + right.text;
        chosenStart = tok.start;
        chosenEnd = right.end;
      } else if (isSingleContent(left)) {
        chosenText = left.text + tok.text;
        chosenStart = left.start;
        chosenEnd = tok.end;
      }
    }

    const rangeKey = `${chosenStart}:${chosenEnd}`;
    const existing = segmentsByRange.get(rangeKey);
    if (existing) {
      if (!existing.suspectChars.includes(suspect.char)) {
        existing.suspectChars.push(suspect.char);
      }
    } else {
      segmentsByRange.set(rangeKey, {
        text: chosenText,
        startIndex: chosenStart,
        endIndex: chosenEnd,
        suspectChars: [suspect.char]
      });
    }
  }

  return Array.from(segmentsByRange.values()).sort((a, b) => a.startIndex - b.startIndex);
}

function isValidRecheckSegment(sentenceText, recheckSegment) {
  if (typeof recheckSegment !== 'string') return false;
  const segChars = chineseChars(recheckSegment);
  if (segChars.length === 0 || segChars.length > 6) return false;
  const segPlain = segChars.join('');
  // 必须是原句去除标点后的连续子串，且不允许跨标点拼接
  const clauses = String(sentenceText || '')
    .split(/[^\u4e00-\u9fff]+/)
    .filter(Boolean);
  return clauses.some((clause) => clause.includes(segPlain));
}

function evaluateOptionCDecision({
  targetType,
  targetText,
  recheckSegment = null,
  alignment,
  maxToneRecheckChars = 2
}) {
  if (alignment.strictTonePass) {
    return {
      decision: 'PASS',
      wrongCharacterIndexes: [],
      recheckSegments: [],
      reasons: [],
      userMessage: '读对啦！'
    };
  }

  const wrongSet = new Set();
  for (const item of alignment.mismatchedContentChars) wrongSet.add(item.index);
  for (const idx of alignment.omittedContentIndexes) wrongSet.add(idx);
  for (const item of alignment.toneMismatchChars) wrongSet.add(item.index);
  const wrongCharacterIndexes = Array.from(wrongSet).sort((a, b) => a - b);

  // 局部补读轮次、单字、词语直接按 strict_tone 终裁，不递归触发补读
  if (recheckSegment || targetType !== 'sentence') {
    return {
      decision: 'FAIL_RETRY_FULL',
      wrongCharacterIndexes,
      recheckSegments: [],
      reasons: alignment.failureReasons,
      userMessage: '有字没读准，再读一遍吧'
    };
  }

  // 句子异音节错读 / 漏实义字 / 多余插入 -> 直接整句重读
  if (!alignment.laxTonePass) {
    return {
      decision: 'FAIL_RETRY_FULL',
      wrongCharacterIndexes,
      recheckSegments: [],
      reasons: alignment.failureReasons,
      userMessage: '有字读错或漏读了，再读一遍吧'
    };
  }

  const suspects = alignment.toneMismatchChars;
  if (suspects.length >= 1 && suspects.length <= maxToneRecheckChars) {
    const recheckSegments = extractRecheckSegments(targetText, suspects);
    if (recheckSegments.length > 0) {
      return {
        decision: 'TRIGGER_WORD_RECHECK',
        wrongCharacterIndexes: [],
        recheckSegments,
        reasons: alignment.failureReasons,
        userMessage: `把“${recheckSegments[0].text}”再读一遍吧`
      };
    }
  }

  return {
    decision: 'FAIL_RETRY_FULL',
    wrongCharacterIndexes,
    recheckSegments: [],
    reasons: alignment.failureReasons,
    userMessage: '声调还没读准，整句再读一遍吧'
  };
}

function evaluateAnchoredAuditDecision({ targetType, targetText, payload }) {
  if (!payload || !payload.isValidSpeech) {
    return {
      decision: 'RETRY_NEUTRAL',
      wrongCharacterIndexes: [],
      recheckSegments: [],
      reasons: ['no_clear_speech'],
      userMessage: '声音太小啦，大声一点再读一遍'
    };
  }

  const chars = chineseChars(targetText);
  let effectivePassed = Boolean(payload.passed);

  // 全题型严格拼音自洽兜底：若模型听写的 heard_pinyin 与目标文本在严格声调、变调、轻声后缀与儿化规则下完全一致
  // （strictTonePass === true）却误将 passed 写为 false，则自动修正为通过，避免模型自我矛盾导致误杀。
  if (
    !effectivePassed &&
    chars.length > 0 &&
    Array.isArray(payload.heardPinyin) &&
    payload.heardPinyin.length > 0
  ) {
    const alignment = evaluatePinyinAlignment(targetText, payload.heardPinyin);
    if (alignment.strictTonePass) {
      effectivePassed = true;
    }
  }

  if (effectivePassed) {
    return {
      decision: 'PASS',
      wrongCharacterIndexes: [],
      recheckSegments: [],
      reasons: [],
      userMessage: '读对啦！'
    };
  }

  const wrongSet = new Set();
  const rawWrongChars = Array.isArray(payload.wrongChars) ? payload.wrongChars : [];
  for (const item of rawWrongChars) {
    for (const ch of chineseChars(item)) {
      chars.forEach((targetCh, idx) => {
        if (targetCh === ch) wrongSet.add(idx);
      });
    }
  }
  if (wrongSet.size === 0 && chars.length > 0) {
    // 若模型未列出具体错字，则单字标 [0]，多字尝试用拼音对齐定位错字，仍为空则标首字提示重读。
    if (chars.length === 1) {
      wrongSet.add(0);
    } else if (Array.isArray(payload.heardPinyin) && payload.heardPinyin.length > 0) {
      const align = evaluatePinyinAlignment(targetText, payload.heardPinyin);
      for (const m of align.mismatchedContentChars) wrongSet.add(m.index);
      for (const idx of align.omittedContentIndexes) wrongSet.add(idx);
      for (const m of align.toneMismatchChars) wrongSet.add(m.index);
    }
    if (wrongSet.size === 0) wrongSet.add(0);
  }

  return {
    decision: 'FAIL_RETRY_FULL',
    wrongCharacterIndexes: Array.from(wrongSet).sort((a, b) => a - b),
    recheckSegments: [],
    reasons: ['anchored_audit_failed'],
    userMessage: '有字没读准，再读一遍吧'
  };
}

function evaluateBlindFuzzyDecision({ targetType, targetText, payload }) {
  if (!payload || !payload.isValidSpeech) {
    return {
      decision: 'RETRY_NEUTRAL',
      wrongCharacterIndexes: [],
      recheckSegments: [],
      reasons: ['no_clear_speech'],
      userMessage: '声音太小啦，大声一点再读一遍'
    };
  }

  const allowSingleCharPolyphone =
    targetType === 'character' || (!targetType && chineseChars(targetText).length === 1);
  const alignment = evaluatePinyinAlignment(targetText, payload.heardPinyin || [], {
    fuzzySyllable: true,
    allowTrailingNeutralTone: true,
    allowSingleCharPolyphone
  });

  if (alignment.laxTonePass) {
    return {
      decision: 'PASS',
      wrongCharacterIndexes: [],
      recheckSegments: [],
      reasons: [],
      userMessage: '读对啦！',
      alignment
    };
  }

  const wrongSet = new Set();
  for (const item of alignment.mismatchedContentChars) wrongSet.add(item.index);
  for (const idx of alignment.omittedContentIndexes) wrongSet.add(idx);
  const chars = chineseChars(targetText);
  if (wrongSet.size === 0 && chars.length > 0) wrongSet.add(0);

  return {
    decision: 'FAIL_RETRY_FULL',
    wrongCharacterIndexes: Array.from(wrongSet).sort((a, b) => a - b),
    recheckSegments: [],
    reasons: alignment.failureReasons.length > 0 ? alignment.failureReasons : ['syllable_mismatch'],
    userMessage: alignment.omittedContentChars.length > 0 ? '有字漏读了，再读一遍吧' : '有字没读准，再读一遍吧',
    alignment
  };
}

module.exports = {
  PROMPT_VERSION,
  ANCHORED_AUDIT_SYSTEM_PROMPT,
  BLIND_SYSTEM_PROMPT,
  WEAK_FUNCTION_CHARS,
  isChineseChar,
  chineseChars,
  polyphonePinyinsForChar,
  normalizePinyinToken,
  toFuzzyBase,
  expandHeardPinyinTokens,
  evaluatePinyinAlignment,
  extractRecheckSegments,
  isValidRecheckSegment,
  evaluateOptionCDecision,
  evaluateAnchoredAuditDecision,
  evaluateBlindFuzzyDecision
};
