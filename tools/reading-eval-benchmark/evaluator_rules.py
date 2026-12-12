"""评测判定规则引擎：对齐客户端 SOE 逻辑、pinyin-pro 组装与双策略拼音比对。"""

from __future__ import annotations

import json
import re
import subprocess
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Tuple


REPO_ROOT = Path(__file__).resolve().parents[2]
PINYIN_PRO_DIR = REPO_ROOT / "cloud-functions" / "evaluate-reading" / "node_modules" / "pinyin-pro"

# 轻声高频助词/语气词白名单（仅用于句子语流吞音对比观测，不放宽实义字）
WEAK_FUNCTION_CHARS = set("的得地了着过吗呢啊吧呀哇")

DEFAULT_SOE_THRESHOLDS = {
    "character": 60.0,
    "word": 50.0,
    "sentence": 30.0,
}


def is_chinese_char(ch: str) -> bool:
    return "\u4e00" <= ch <= "\u9fff"


def chinese_chars(text: str) -> List[str]:
    return [ch for ch in text if is_chinese_char(ch)]


@lru_cache(maxsize=512)
def _raw_pinyin_for_text(text: str) -> Tuple[str, ...]:
    """调用 pinyin-pro 按完整上下文获取每个汉字原始数字拼音（保留轻声的词境基音如 le0）。"""
    chars = chinese_chars(text)
    if not chars:
        return ()
    if not PINYIN_PRO_DIR.exists():
        raise RuntimeError(f"未找到 pinyin-pro 目录：{PINYIN_PRO_DIR}")

    js = (
        f"const {{ pinyin }} = require({json.dumps(str(PINYIN_PRO_DIR))});"
        f"const text = {json.dumps(text, ensure_ascii=False)};"
        "const arr = pinyin(text, { toneType: 'num', type: 'array', v: true });"
        "console.log(JSON.stringify(arr));"
    )
    out = subprocess.check_output(["node", "-e", js], text=True).strip()
    arr = json.loads(out)
    tokens: List[str] = []
    for ch, raw in zip(text, arr):
        if not is_chinese_char(ch):
            continue
        tokens.append(str(raw).strip().lower())
    return tuple(tokens)


@lru_cache(maxsize=512)
def pinyin_for_text(text: str) -> Tuple[Optional[str], ...]:
    """
    复用 cloud-functions/evaluate-reading 中的 pinyin-pro，
    返回与文本中每个汉字一一对应的数字拼音（轻声以 None 表示，与生产一致）。
    """
    tokens: List[Optional[str]] = []
    for token in _raw_pinyin_for_text(text):
        if re.fullmatch(r"[a-zv]+0", token):
            tokens.append(None)
        elif re.fullmatch(r"[a-zv]+[1-4]", token):
            tokens.append(token)
        else:
            tokens.append(token or None)
    return tuple(tokens)


def build_tencent_word_list_ref_text(text: str) -> str:
    """与 cloud-functions/evaluate-reading/index.js:wordListForPhonemeTokens 完全一致。"""
    chars = chinese_chars(text)
    tokens = pinyin_for_text(text)
    word_list = []
    for ch, tok in zip(chars, tokens):
        if tok is None:
            word_list.append({"word": ch})
        else:
            word_list.append({"word": ch, "pron": [[tok]]})
    return json.dumps({"wordList": word_list}, ensure_ascii=False, separators=(",", ":"))


def build_pinyin_eval_ref_text(text: str) -> str:
    """为 SOE EvalMode=8（拼音评测）生成空格分隔的数字拼音参考文本。"""
    chars = chinese_chars(text)
    tokens = pinyin_for_text(text)
    parts: List[str] = []
    for ch, tok in zip(chars, tokens):
        if tok is not None:
            parts.append(tok)
        else:
            # 轻声在拼音评测模式下需给出合法音节形式，取不带声调形式或补 0
            js = (
                f"const {{ pinyin }} = require({json.dumps(str(PINYIN_PRO_DIR))});"
                f"console.log(pinyin({json.dumps(ch, ensure_ascii=False)}, {{ toneType: 'num', type: 'array', v: true }})[0] || '');"
            )
            fallback = subprocess.check_output(["node", "-e", js], text=True).strip().lower()
            parts.append(fallback or ch)
    return " ".join(parts)


def _to_percent_score(value: float) -> float:
    return value * 100.0 if 0.0 <= value <= 1.0 else value


def extract_soe_words(response: Dict[str, Any]) -> List[Dict[str, Any]]:
    """
    从 SOE 响应中抽取逐字/词评测列表。
    优先汇总 SentenceInfoSet 中的 Words（避免仅取首句漏掉分句），否则退回顶层 Words。
    """
    sentence_info = response.get("SentenceInfoSet")
    if isinstance(sentence_info, list) and sentence_info:
        collected: List[Dict[str, Any]] = []
        for item in sentence_info:
            if isinstance(item, dict) and isinstance(item.get("Words"), list):
                collected.extend(w for w in item["Words"] if isinstance(w, dict))
        if collected:
            return collected
    words = response.get("Words")
    if isinstance(words, list):
        return [w for w in words if isinstance(w, dict)]
    return []


@dataclass
class SoeEvaluationSummary:
    passed_current_rule: bool
    passed_threshold_60: bool
    passed_threshold_50: bool
    passed_threshold_40: bool
    wrong_indexes: List[int]
    reasons: List[str]
    min_pron_accuracy: Optional[float]
    avg_pron_accuracy: Optional[float]
    pron_fluency: Optional[float]
    words_detail: List[Dict[str, Any]]


def evaluate_soe_response(
    response: Dict[str, Any],
    expected_text: str,
    target_type: str,
    eval_mode: int,
    thresholds: Optional[Dict[str, float]] = None,
) -> SoeEvaluationSummary:
    """
    按照客户端 LemonLiteracyApp.kt 规则评估 SOE 响应，并同步测算 60/50/40 分数线。
    对 EvalMode=8（拼音评测模式），返回 Word 为拼音字符串而非汉字，按顺序映射每个目标位置。
    """
    thresh_map = thresholds or DEFAULT_SOE_THRESHOLDS
    target_threshold = thresh_map.get(target_type, 60.0)
    words = extract_soe_words(response)
    expected_chars = chinese_chars(expected_text)

    if not words:
        return SoeEvaluationSummary(
            passed_current_rule=False,
            passed_threshold_60=False,
            passed_threshold_50=False,
            passed_threshold_40=False,
            wrong_indexes=list(range(len(expected_chars))),
            reasons=["missing_words"],
            min_pron_accuracy=None,
            avg_pron_accuracy=None,
            pron_fluency=None,
            words_detail=[],
        )

    def _eval_with_threshold(limit: float) -> Tuple[List[int], List[str]]:
        wrong: set[int] = set()
        reasons: set[str] = set()
        expected_joined = "".join(expected_chars)
        cursor = 0

        for w in words:
            raw_word = str(w.get("Word") or "")
            if eval_mode == 8:
                # 拼音模式：跳过 "*" 静音/噪音分段，有效拼音按顺序映射到期待字位
                cleaned = raw_word.strip().lower()
                if not cleaned or cleaned == "*" or not re.search(r"[a-zv]", cleaned):
                    continue
                if cursor < len(expected_chars):
                    mapped = [cursor]
                    cursor += 1
                else:
                    mapped = []
            else:
                returned_hanzi = "".join(chinese_chars(raw_word))
                if not returned_hanzi:
                    continue
                matched_start = expected_joined.find(returned_hanzi, cursor)
                char_start = matched_start if matched_start >= 0 else cursor
                mapped = list(range(char_start, min(len(expected_chars), char_start + len(returned_hanzi))))
                cursor = min(len(expected_chars), char_start + len(returned_hanzi))
                if not expected_joined.find(returned_hanzi) >= 0:
                    reasons.add("mapping_uncertain")

            match_tag = w.get("MatchTag")
            match_tag_int = int(match_tag) if match_tag is not None else None
            raw_acc = w.get("PronAccuracy")
            acc = _to_percent_score(float(raw_acc)) if raw_acc is not None else None

            if match_tag_int is None:
                reasons.add("missing_match_tag")
            elif match_tag_int != 0:
                reasons.add("nonzero_match_tag")

            if acc is not None and acc < limit:
                reasons.add("low_pron_accuracy")

            item_wrong = (match_tag_int != 0) or (acc is not None and acc < limit)
            if item_wrong:
                wrong.update(mapped)

        if cursor < len(expected_chars):
            reasons.add("unreturned_expected_characters")
            wrong.update(range(cursor, len(expected_chars)))

        return sorted(wrong), sorted(reasons)

    wrong_cur, reasons_cur = _eval_with_threshold(target_threshold)
    wrong_60, _ = _eval_with_threshold(60.0)
    wrong_50, _ = _eval_with_threshold(50.0)
    wrong_40, _ = _eval_with_threshold(40.0)

    accs: List[float] = []
    fluencies: List[float] = []
    detail: List[Dict[str, Any]] = []
    for w in words:
        raw_word = str(w.get("Word") or "")
        if eval_mode != 8 and not any(is_chinese_char(c) for c in raw_word):
            continue
        if eval_mode == 8 and (raw_word.strip() == "*" or not re.search(r"[a-zv]", raw_word.lower())):
            continue
        acc_val = w.get("PronAccuracy")
        acc_num = _to_percent_score(float(acc_val)) if acc_val is not None else None
        if acc_num is not None:
            accs.append(acc_num)
        flu_val = w.get("PronFluency")
        if flu_val is not None:
            fluencies.append(float(flu_val))
        detail.append(
            {
                "Word": raw_word,
                "PronAccuracy": round(acc_num, 2) if acc_num is not None else None,
                "MatchTag": w.get("MatchTag"),
                "PronFluency": w.get("PronFluency"),
            }
        )

    min_acc = round(min(accs), 2) if accs else None
    avg_acc = round(sum(accs) / len(accs), 2) if accs else None
    avg_flu = round(sum(fluencies) / len(fluencies), 3) if fluencies else None

    return SoeEvaluationSummary(
        passed_current_rule=len(wrong_cur) == 0,
        passed_threshold_60=len(wrong_60) == 0,
        passed_threshold_50=len(wrong_50) == 0,
        passed_threshold_40=len(wrong_40) == 0,
        wrong_indexes=wrong_cur,
        reasons=reasons_cur,
        min_pron_accuracy=min_acc,
        avg_pron_accuracy=avg_acc,
        pron_fluency=avg_flu,
        words_detail=detail,
    )


def normalize_pinyin_token(raw: str) -> Tuple[str, str]:
    """将数字拼音拆分为 (base_syllable, tone)，并兼容 jv/qv/xv/yv 等 ü 写法。"""
    s = raw.strip().lower().replace("ü", "v").replace("u:", "v")
    m = re.fullmatch(r"([a-zv]+)([0-5]?)", s)
    if not m:
        return s, ""
    base, tone = m.group(1), m.group(2)
    base = re.sub(r"^([jqxy])v", r"\1u", base)
    return base, tone


@dataclass
class PinyinMatchSummary:
    strict_tone_pass: bool
    lax_tone_pass: bool
    mismatched_content_chars: List[Dict[str, Any]]
    tone_mismatch_chars: List[Dict[str, Any]]
    omitted_function_chars: List[str]
    omitted_content_chars: List[str]
    failure_reasons: List[str]


def evaluate_pinyin_alignment(
    target_text: str,
    heard_pinyin_list: Iterable[str],
    allow_function_char_omission: bool = True,
) -> PinyinMatchSummary:
    """
    使用动态规划把“实际听写出的拼音序列”与“目标汉字拼音序列”对齐。
    明确区分：
    - 异音节替换（读成别的字，零容忍）
    - 实义字漏读（零容忍）
    - 轻声虚词弱读省略（允许观测统计）
    - 异调（strict_tone_pass 拦截，lax_tone_pass 豁免）
    """
    chars = chinese_chars(target_text)
    raw_tokens = _raw_pinyin_for_text(target_text)
    heard_norm = [normalize_pinyin_token(str(p)) for p in heard_pinyin_list if str(p).strip()]
    heard_norm = [(b, t) for b, t in heard_norm if b]

    if not chars:
        return PinyinMatchSummary(False, False, [], [], [], [], ["empty_target"])
    if not heard_norm:
        return PinyinMatchSummary(
            strict_tone_pass=False,
            lax_tone_pass=False,
            mismatched_content_chars=[],
            tone_mismatch_chars=[],
            omitted_function_chars=[],
            omitted_content_chars=chars,
            failure_reasons=["no_heard_speech"],
        )

    target_norm: List[Tuple[str, str, str]] = []
    for ch, tok in zip(chars, raw_tokens):
        b, t = normalize_pinyin_token(tok)
        target_norm.append((ch, b, t or "0"))

    n, m = len(target_norm), len(heard_norm)
    # DP 对齐：代价函数优先对齐相同基音，其次同调，最后替换/删除/插入
    INF = 10**6
    dp = [[INF] * (m + 1) for _ in range(n + 1)]
    back: List[List[Optional[str]]] = [[None] * (m + 1) for _ in range(n + 1)]
    dp[0][0] = 0
    for i in range(1, n + 1):
        del_cost = 1 if (allow_function_char_omission and target_norm[i - 1][0] in WEAK_FUNCTION_CHARS) else 4
        dp[i][0] = dp[i - 1][0] + del_cost
        back[i][0] = "del"
    for j in range(1, m + 1):
        dp[0][j] = dp[0][j - 1] + 3
        back[0][j] = "ins"

    for i in range(1, n + 1):
        ch, tb, tt = target_norm[i - 1]
        del_cost = 1 if (allow_function_char_omission and ch in WEAK_FUNCTION_CHARS) else 4
        for j in range(1, m + 1):
            hb, ht = heard_norm[j - 1]
            if tb == hb:
                sub_cost = 0 if (tt == ht or tt == "0" or ht == "0" or not ht) else 1
            else:
                sub_cost = 5

            best = dp[i - 1][j - 1] + sub_cost
            op = "match"
            if dp[i - 1][j] + del_cost < best:
                best = dp[i - 1][j] + del_cost
                op = "del"
            if dp[i][j - 1] + 3 < best:
                best = dp[i][j - 1] + 3
                op = "ins"
            dp[i][j] = best
            back[i][j] = op

    # 回溯路径
    i, j = n, m
    ops: List[Tuple[str, Optional[int], Optional[int]]] = []
    while i > 0 or j > 0:
        op = back[i][j]
        if op == "match":
            ops.append(("match", i - 1, j - 1))
            i -= 1
            j -= 1
        elif op == "del":
            ops.append(("del", i - 1, None))
            i -= 1
        else:
            ops.append(("ins", None, j - 1))
            j -= 1
    ops.reverse()

    mismatched_content: List[Dict[str, Any]] = []
    tone_mismatches: List[Dict[str, Any]] = []
    omitted_func: List[str] = []
    omitted_content: List[str] = []
    extra_count = 0

    for op, ti, hj in ops:
        if op == "match" and ti is not None and hj is not None:
            ch, tb, tt = target_norm[ti]
            hb, ht = heard_norm[hj]
            if tb != hb:
                mismatched_content.append(
                    {"index": ti, "char": ch, "expected": f"{tb}{tt}", "heard": f"{hb}{ht}"}
                )
            elif tt not in ("", "0") and ht not in ("", "0") and tt != ht:
                tone_mismatches.append(
                    {"index": ti, "char": ch, "expected": f"{tb}{tt}", "heard": f"{hb}{ht}"}
                )
        elif op == "del" and ti is not None:
            ch = target_norm[ti][0]
            if allow_function_char_omission and ch in WEAK_FUNCTION_CHARS:
                omitted_func.append(ch)
            else:
                omitted_content.append(ch)
        elif op == "ins":
            extra_count += 1

    # 多读多余字超过 1 个时（如单字“袄”连乱读出一整句话）同样拒绝
    too_many_extras = extra_count > max(1, len(chars) // 3)
    lax_pass = (not mismatched_content) and (not omitted_content) and (not too_many_extras)
    strict_pass = lax_pass and (not tone_mismatches)

    reasons: List[str] = []
    if mismatched_content:
        reasons.append("syllable_mismatch")
    if omitted_content:
        reasons.append("omitted_content_character")
    if tone_mismatches:
        reasons.append("tone_mismatch")
    if too_many_extras:
        reasons.append("extra_speech_inserted")

    return PinyinMatchSummary(
        strict_tone_pass=strict_pass,
        lax_tone_pass=lax_pass,
        mismatched_content_chars=mismatched_content,
        tone_mismatch_chars=tone_mismatches,
        omitted_function_chars=omitted_func,
        omitted_content_chars=omitted_content,
        failure_reasons=reasons,
    )


@lru_cache(maxsize=128)
def _base_pinyin_for_char(ch: str) -> str:
    js = (
        f"const {{ pinyin }} = require({json.dumps(str(PINYIN_PRO_DIR))});"
        f"console.log(pinyin({json.dumps(ch, ensure_ascii=False)}, {{ toneType: 'none', type: 'array', v: true }})[0] || '');"
    )
    return subprocess.check_output(["node", "-e", js], text=True).strip().lower()
