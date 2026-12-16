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
NEUTRAL_SUFFIX_BASE = {"子": "zi", "头": "tou", "们": "men", "么": "me"}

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
    """
    为 SOE EvalMode=8（拼音评测）生成空格分隔的 [1-4] 数字拼音参考文本。
    实测表明 EvalMode=8 拒绝 0/5/无调并报 4103 OOV，因此将词境轻声基音统一补为 1 声（如 le1/de1/fu1）。
    """
    chars = chinese_chars(text)
    raw_tokens = _raw_pinyin_for_text(text)
    parts: List[str] = []
    for ch, raw in zip(chars, raw_tokens):
        b, t = normalize_pinyin_token(raw)
        if not b:
            parts.append(ch)
        elif t in ("1", "2", "3", "4"):
            parts.append(f"{b}{t}")
        else:
            parts.append(f"{b}1")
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


_UNICODE_TONE_MARKS: Dict[str, Tuple[str, str]] = {
    "ā": ("a", "1"), "á": ("a", "2"), "ǎ": ("a", "3"), "à": ("a", "4"),
    "ē": ("e", "1"), "é": ("e", "2"), "ě": ("e", "3"), "è": ("e", "4"),
    "ī": ("i", "1"), "í": ("i", "2"), "ǐ": ("i", "3"), "ì": ("i", "4"),
    "ō": ("o", "1"), "ó": ("o", "2"), "ǒ": ("o", "3"), "ò": ("o", "4"),
    "ū": ("u", "1"), "ú": ("u", "2"), "ǔ": ("u", "3"), "ù": ("u", "4"),
    "ǖ": ("v", "1"), "ǘ": ("v", "2"), "ǚ": ("v", "3"), "ǜ": ("v", "4"),
    "ń": ("n", "2"), "ň": ("n", "3"), "ǹ": ("n", "4"),
    "ḿ": ("m", "2"),
}


def normalize_pinyin_token(raw: str) -> Tuple[str, str]:
    """将数字拼音或声调符号拼音拆分为 (base_syllable, tone)，并兼容 jv/qv/xv/yv 等 ü 写法与独立 r 儿化音。"""
    s = raw.strip().lower().replace("'", "").replace("ü", "v").replace("u:", "v")
    detected_tone = ""
    chars: List[str] = []
    for ch in s:
        if ch in _UNICODE_TONE_MARKS:
            base_ch, tone_digit = _UNICODE_TONE_MARKS[ch]
            chars.append(base_ch)
            if not detected_tone:
                detected_tone = tone_digit
        else:
            chars.append(ch)
    s_clean = "".join(chars)
    m = re.fullmatch(r"([a-zv]+)([0-5]?)", s_clean)
    if not m:
        return s_clean, detected_tone
    base, tone = m.group(1), (m.group(2) or detected_tone)
    base = re.sub(r"^([jqxy])v", r"\1u", base)
    if base == "r":
        base = "er"
    return base, tone


def _expand_heard_pinyin_tokens(heard_pinyin_list: Iterable[str]) -> List[Tuple[str, str]]:
    """
    展开并归一化听写拼音序列：
    1. 拆分单元素内空格/逗号拼接的拼音；
    2. 兼容独立儿化标记 r/r2/r5 -> er；
    3. 拆分合并式儿化音节（如 huar1 -> hua1 + er5, wanr2 -> wan2 + er5）。
    """
    expanded: List[Tuple[str, str]] = []
    for item in heard_pinyin_list:
        for part in re.split(r"[\s,，]+", str(item).strip()):
            if not part:
                continue
            base, tone = normalize_pinyin_token(part)
            if not base:
                continue
            # 标准普通话中除 er 外没有以 r 结尾的音节，长度 >= 3 且以 r 结尾视为合并儿化音节
            if base != "er" and len(base) >= 3 and base.endswith("r"):
                expanded.append((base[:-1], tone))
                expanded.append(("er", "5"))
            else:
                expanded.append((base, tone))
    return expanded


def _is_erhua_char(target_norm: List[Tuple[str, str, str]], idx: int) -> bool:
    """判断目标序列第 idx 位是否为词/句中非首字的儿化“儿”（如“花儿”）。"""
    ch, base, _ = target_norm[idx]
    return idx > 0 and ch == "儿" and base == "er"


def _allowed_tones_for_index(
    target_norm: List[Tuple[str, str, str]], idx: int
) -> set[str]:
    """
    依据普通话自然音变规则，返回第 idx 个汉字在严格声调模式下允许的声调集合：
    1. 本调本身始终允许；
    2. 儿化后缀“儿”（非首字，如“花儿”）：允许轻声 0/5 或本调 2（以及无调标记）；
    3. 连续三声（如“你好”ni3 hao3、“水果”shui3 guo3）：非末字的三声在三声前允许变读 2 声；
    4. “一”(yi1) 在词句非末尾时，在 4 声前允许读 yi2，在 1/2/3 声前允许读 yi4；
    5. “不”(bu4) 在词句非末尾且在 4 声前允许读 bu2。
    """
    ch, base, tone = target_norm[idx]
    if _is_erhua_char(target_norm, idx):
        return {"0", "2", "5", ""}

    allowed = {tone} if tone else set()
    if not allowed or tone == "0":
        return {"0", "1", "2", "3", "4", "5", ""}

    if idx > 0 and NEUTRAL_SUFFIX_BASE.get(ch) == base:
        allowed.update({"5", "0"})
    if idx > 0:
        prev_ch, prev_base, _ = target_norm[idx - 1]
        if prev_ch == ch and prev_base == base:
            allowed.update({"5", "0"})

    next_tone = target_norm[idx + 1][2] if idx + 1 < len(target_norm) else None
    if tone == "3" and next_tone == "3":
        allowed.add("2")
    if ch == "一" and base == "yi" and next_tone is not None:
        allowed.add("1")
        if next_tone == "4":
            allowed.add("2")
        elif next_tone in ("1", "2", "3"):
            allowed.add("4")
    if ch == "不" and base == "bu" and next_tone is not None:
        allowed.add("4")
        if next_tone == "4":
            allowed.add("2")
    return allowed


def _base_syllable_equal(tb: str, hb: str, allow_nasal_confusion: bool) -> bool:
    if tb == hb:
        return True
    if not allow_nasal_confusion:
        return False
    # 仅针对显式开启的前后鼻音（in/ing, en/eng）宽容
    pairs = [("ing", "in"), ("eng", "en")]
    for a, b in pairs:
        if (tb.endswith(a) and hb.endswith(b) and tb[:-len(a)] == hb[:-len(b)]) or (
            tb.endswith(b) and hb.endswith(a) and tb[:-len(b)] == hb[:-len(a)]
        ):
            return True
    return False


@dataclass
class PinyinMatchSummary:
    strict_tone_pass: bool
    lax_tone_pass: bool
    lax_nasal_strict_tone_pass: bool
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
    优先级铁律：声学听写出的 heard_pinyin 始终优先于字形 heard_text，绝不因文字猜中而绕过音节/声调检查。
    """
    chars = chinese_chars(target_text)
    raw_tokens = _raw_pinyin_for_text(target_text)
    heard_norm = _expand_heard_pinyin_tokens(heard_pinyin_list)

    if not chars:
        return PinyinMatchSummary(False, False, False, [], [], [], [], ["empty_target"])
    if not heard_norm:
        return PinyinMatchSummary(
            strict_tone_pass=False,
            lax_tone_pass=False,
            lax_nasal_strict_tone_pass=False,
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

    def _run_dp(allow_nasal_confusion: bool) -> Tuple[bool, bool, List[Dict[str, Any]], List[Dict[str, Any]], List[str], List[str], List[str]]:
        n, m = len(target_norm), len(heard_norm)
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
            allowed_tones = _allowed_tones_for_index(target_norm, i - 1)
            del_cost = 1 if (allow_function_char_omission and ch in WEAK_FUNCTION_CHARS) else 4
            for j in range(1, m + 1):
                hb, ht = heard_norm[j - 1]
                if _base_syllable_equal(tb, hb, allow_nasal_confusion):
                    sub_cost = 0 if (tt == "0" or ht in allowed_tones) else 1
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
        missing_tone_count = 0
        omitted_func: List[str] = []
        omitted_content: List[str] = []
        extra_count = 0

        for op, ti, hj in ops:
            if op == "match" and ti is not None and hj is not None:
                ch, tb, tt = target_norm[ti]
                hb, ht = heard_norm[hj]
                allowed_tones = _allowed_tones_for_index(target_norm, ti)
                if not _base_syllable_equal(tb, hb, allow_nasal_confusion):
                    mismatched_content.append(
                        {"index": ti, "char": ch, "expected": f"{tb}{tt}", "heard": f"{hb}{ht}"}
                    )
                elif tt not in ("", "0") and ht not in allowed_tones:
                    if ht == "":
                        missing_tone_count += 1
                    tone_mismatches.append(
                        {
                            "index": ti,
                            "char": ch,
                            "expected": f"{tb}{tt}",
                            "heard": f"{hb}{ht}",
                            "kind": "missing_tone" if ht == "" else "tone_mismatch",
                        }
                    )
            elif op == "del" and ti is not None:
                ch = target_norm[ti][0]
                if allow_function_char_omission and ch in WEAK_FUNCTION_CHARS:
                    omitted_func.append(ch)
                else:
                    omitted_content.append(ch)
            elif op == "ins":
                extra_count += 1

        too_many_extras = extra_count > max(1, len(chars) // 3)
        lax_pass = (not mismatched_content) and (not omitted_content) and (not too_many_extras)
        strict_pass = lax_pass and (not tone_mismatches)

        reasons: List[str] = []
        if mismatched_content:
            reasons.append("syllable_mismatch")
        if omitted_content:
            reasons.append("omitted_content_character")
        if missing_tone_count > 0:
            reasons.append("missing_heard_tone")
        if any(item.get("kind") != "missing_tone" for item in tone_mismatches):
            reasons.append("tone_mismatch")
        if too_many_extras:
            reasons.append("extra_speech_inserted")
        return strict_pass, lax_pass, mismatched_content, tone_mismatches, omitted_func, omitted_content, reasons

    strict_pass, lax_pass, mis_c, tone_m, om_f, om_c, reasons = _run_dp(allow_nasal_confusion=False)
    lax_nasal_strict_tone, _, _, _, _, _, _ = _run_dp(allow_nasal_confusion=True)

    return PinyinMatchSummary(
        strict_tone_pass=strict_pass,
        lax_tone_pass=lax_pass,
        lax_nasal_strict_tone_pass=lax_nasal_strict_tone,
        mismatched_content_chars=mis_c,
        tone_mismatch_chars=tone_m,
        omitted_function_chars=om_f,
        omitted_content_chars=om_c,
        failure_reasons=reasons,
    )


@dataclass(frozen=True)
class OptionCDecision:
    """选项 C 分流决策：PASS | TRIGGER_WORD_RECHECK | FAIL_RETRY_FULL。"""
    action: str
    recheck_chars: List[Dict[str, Any]]
    reason: str


def evaluate_option_c_decision(
    target_type: str,
    alignment: PinyinMatchSummary,
    max_tone_recheck_chars: int = 2,
) -> OptionCDecision:
    """
    选项 C 分流规则：
    1. strict_tone_pass == True -> PASS；
    2. lax_tone_pass == False（异音节/漏实义字/多余插入）-> FAIL_RETRY_FULL；
    3. 句子且仅存在 1~max_tone_recheck_chars 处声调存疑（异调或实义字无调）-> TRIGGER_WORD_RECHECK；
    4. 单字/词语声调存疑，或句子声调存疑 > max_tone_recheck_chars -> FAIL_RETRY_FULL。
    """
    if alignment.strict_tone_pass:
        return OptionCDecision(action="PASS", recheck_chars=[], reason="strict_pass")
    if not alignment.lax_tone_pass:
        return OptionCDecision(
            action="FAIL_RETRY_FULL",
            recheck_chars=[],
            reason=",".join(alignment.failure_reasons) or "syllable_or_omission_failure",
        )
    suspects = list(alignment.tone_mismatch_chars)
    if target_type == "sentence" and 1 <= len(suspects) <= max_tone_recheck_chars:
        return OptionCDecision(
            action="TRIGGER_WORD_RECHECK",
            recheck_chars=suspects,
            reason=f"sentence_tone_suspect_count_{len(suspects)}",
        )
    if target_type == "sentence" and len(suspects) > max_tone_recheck_chars:
        return OptionCDecision(
            action="FAIL_RETRY_FULL",
            recheck_chars=suspects,
            reason=f"sentence_tone_suspect_exceeded_{len(suspects)}",
        )
    return OptionCDecision(
        action="FAIL_RETRY_FULL",
        recheck_chars=suspects,
        reason="word_or_char_tone_failure",
    )


@lru_cache(maxsize=128)
def _base_pinyin_for_char(ch: str) -> str:
    js = (
        f"const {{ pinyin }} = require({json.dumps(str(PINYIN_PRO_DIR))});"
        f"console.log(pinyin({json.dumps(ch, ensure_ascii=False)}, {{ toneType: 'none', type: 'array', v: true }})[0] || '');"
    )
    return subprocess.check_output(["node", "-e", js], text=True).strip().lower()
