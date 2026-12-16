#!/usr/bin/env python3
"""
柠檬认字评分系统离线盲测对比程序。
使用同一批音频对照：
- S0: 现网基线（未裁剪 + 流式分片 WorkMode=0 + EVAL_MODE=1 + 主字连读拼接）
- S1: 廉价修正①（静音裁剪 + WorkMode=1 + EVAL_MODE=1 + 单字不拼接）
- S2: 廉价修正②（静音裁剪 + WorkMode=1 + EVAL_MODE=0 单字/词模式）
- S3: 廉价修正③（静音裁剪 + WorkMode=1 + EVAL_MODE=8 拼音评测模式）
- A:  腾讯一句话 ASR + 拼音对齐（含严卡声调/豁免声调两口径）
- B-Blind: 无锚定音频大模型盲听转写 + 确定性拼音对齐（含严卡/豁免两口径）
- B-Anchored（可选）: 带目标文本的大模型对照组（专测提示词锚定放水率）
"""

from __future__ import annotations

import argparse
import csv
import json
import os
import statistics
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime
from pathlib import Path
from typing import Any, Dict, List, Optional

from audio_utils import AudioMetrics, analyze_and_trim_wav, ensure_standard_wav
from evaluator_rules import (
    _raw_pinyin_for_text,
    build_pinyin_eval_ref_text,
    build_tencent_word_list_ref_text,
    chinese_chars,
    evaluate_pinyin_alignment,
    evaluate_soe_response,
    pinyin_for_text,
)
from llm_audio_client import AudioLlmConfig, call_audio_llm_anchored, call_audio_llm_blind
from tencent_clients import TencentCredentials, call_asr_sentence_recognition, call_soe_transmit_with_init


BASE_DIR = Path(__file__).resolve().parent
SUPPORTED_EXTS = (".wav", ".m4a", ".mp3", ".aac", ".pcm")


def load_dotenv(env_path: Path) -> None:
    if not env_path.exists():
        return
    for raw_line in env_path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, val = line.split("=", 1)
        key = key.strip()
        val = val.strip().strip('"').strip("'")
        if key and key not in os.environ:
            os.environ[key] = val


def find_audio_file(audio_dir: Path, case_id: str) -> Optional[Path]:
    for ext in SUPPORTED_EXTS:
        candidate = audio_dir / f"{case_id}{ext}"
        if candidate.exists():
            return candidate
    return None


def _percentile(values: List[float], p: float) -> Optional[float]:
    if not values:
        return None
    s = sorted(values)
    idx = min(len(s) - 1, max(0, int(round((len(s) - 1) * p))))
    return round(s[idx], 1)


def _calc_latency_stats(values: List[float]) -> Dict[str, Any]:
    if not values:
        return {"n": 0, "p50_ms": None, "p95_ms": None, "max_ms": None, "gt_3000": "0/0", "gt_3500": "0/0", "gt_5000": "0/0"}
    n = len(values)
    c3000 = sum(1 for v in values if v > 3000.0)
    c3500 = sum(1 for v in values if v > 3500.0)
    c5000 = sum(1 for v in values if v > 5000.0)
    return {
        "n": n,
        "p50_ms": _percentile(values, 0.5),
        "p95_ms": _percentile(values, 0.95),
        "max_ms": round(max(values), 1),
        "gt_3000": f"{c3000}/{n} ({round(c3000 * 100 / n, 1)}%)",
        "gt_3500": f"{c3500}/{n} ({round(c3500 * 100 / n, 1)}%)",
        "gt_5000": f"{c5000}/{n} ({round(c5000 * 100 / n, 1)}%)",
    }


def run_single_case(
    case: Dict[str, Any],
    audio_dir: Path,
    cache_dir: Path,
    groups: List[str],
    tencent_creds: TencentCredentials,
    llm_cfg: AudioLlmConfig,
    min_peak_dbfs: float,
    min_speech_ms: int,
    trim_pad_ms: int,
    dry_run: bool,
    llm_repeat: int = 1,
    interval_ms: int = 0,
) -> Dict[str, Any]:
    case_id = case["id"]
    audio_file = find_audio_file(audio_dir, case_id)
    if not audio_file:
        return {
            "id": case_id,
            "group": case["group"],
            "targetType": case["targetType"],
            "targetText": case["targetText"],
            "status": "missing_audio",
            "expected": case["expected"],
            "groups": {},
        }

    std_wav = ensure_standard_wav(audio_file, cache_dir)
    trimmed_wav = cache_dir / f"{case_id}_trimmed.wav"
    metrics: AudioMetrics = analyze_and_trim_wav(
        std_wav,
        trimmed_wav,
        min_peak_dbfs=min_peak_dbfs,
        min_speech_ms=min_speech_ms,
        trim_pad_ms=trim_pad_ms,
    )
    raw_bytes = std_wav.read_bytes()
    trimmed_bytes = trimmed_wav.read_bytes()

    target_text = case["targetText"]
    target_type = case["targetType"]
    baseline_ref = case.get("baselineRefText") or target_text

    group_results: Dict[str, Any] = {}

    def _run_soe_variant(
        name: str,
        wav_bytes: bytes,
        ref_text: str,
        expected_text: str,
        eval_mode: int,
        text_mode: int,
        work_mode: int,
        use_energy_gate: bool,
        eval_target_type: Optional[str] = None,
    ) -> Dict[str, Any]:
        req_params = {
            "server_engine_type": "16k_zh",
            "eval_mode": eval_mode,
            "text_mode": text_mode,
            "rec_mode": work_mode,
            "score_coeff": 1.0,
            "ref_text": ref_text,
            "audio_bytes": len(wav_bytes),
        }
        if use_energy_gate and not metrics.is_valid_speech:
            return {
                "status": "intercepted_locally",
                "request_params": req_params,
                "passed_current_rule": False,
                "passed_60": False,
                "passed_50": False,
                "passed_40": False,
                "min_pron": None,
                "avg_pron": None,
                "reasons": ["low_energy_or_silence"],
                "latency_ms": 0.0,
            }
        if dry_run:
            return {
                "status": "dry_run",
                "request_params": req_params,
            }
        t0 = time.perf_counter()
        try:
            resp = call_soe_transmit_with_init(
                tencent_creds,
                wav_bytes=wav_bytes,
                ref_text=ref_text,
                eval_mode=eval_mode,
                text_mode=text_mode,
                score_coeff=1.0,
                work_mode=work_mode,
                server_type=1,
            )
            elapsed = round((time.perf_counter() - t0) * 1000, 1)
            summary = evaluate_soe_response(resp, expected_text, eval_target_type or target_type, eval_mode)
            return {
                "status": "ok",
                "request_params": req_params,
                "latency_ms": elapsed,
                "passed_current_rule": summary.passed_current_rule,
                "passed_60": summary.passed_threshold_60,
                "passed_50": summary.passed_threshold_50,
                "passed_40": summary.passed_threshold_40,
                "min_pron": summary.min_pron_accuracy,
                "avg_pron": summary.avg_pron_accuracy,
                "fluency": summary.pron_fluency,
                "wrong_indexes": summary.wrong_indexes,
                "reasons": summary.reasons,
                "words": summary.words_detail,
            }
        except Exception as exc:
            return {
                "status": "error",
                "request_params": req_params,
                "latency_ms": round((time.perf_counter() - t0) * 1000, 1),
                "error": str(exc),
            }

    # S0: 现网基线（未裁剪 + 流式 WorkMode=0 + EVAL_MODE=1 + 主字或拼接文本）
    if "S0" in groups:
        if not tencent_creds.configured and not dry_run:
            group_results["S0"] = {"status": "skipped_no_key"}
        else:
            if target_type == "character":
                s0_ref = baseline_ref
                s0_text_mode = 0
            else:
                s0_ref = build_tencent_word_list_ref_text(target_text)
                s0_text_mode = 1
            group_results["S0"] = _run_soe_variant(
                "S0", raw_bytes, s0_ref, baseline_ref, eval_mode=1, text_mode=s0_text_mode, work_mode=0, use_energy_gate=False
            )

    # S1: 廉价修正①（静音裁剪 + 本地能量门限 + WorkMode=1 + EVAL_MODE=1 + 单字不拼接）
    if "S1" in groups:
        if not tencent_creds.configured and not dry_run:
            group_results["S1"] = {"status": "skipped_no_key"}
        elif case.get("isConcatReadOnly"):
            group_results["S1"] = {"status": "not_applicable", "reason": "三遍连读专用基线样本不跑单遍组"}
        else:
            if target_type == "character":
                s1_ref = target_text
                s1_text_mode = 0
            else:
                s1_ref = build_tencent_word_list_ref_text(target_text)
                s1_text_mode = 1
            group_results["S1"] = _run_soe_variant(
                "S1", trimmed_bytes, s1_ref, target_text, eval_mode=1, text_mode=s1_text_mode, work_mode=1, use_energy_gate=True
            )

    # S2: 廉价修正②（静音裁剪 + WorkMode=1 + EVAL_MODE=0 单字模式；词组逐字拆开分别跑 Mode 0）
    if "S2" in groups:
        if not tencent_creds.configured and not dry_run:
            group_results["S2"] = {"status": "skipped_no_key"}
        elif case.get("isConcatReadOnly") or target_type == "sentence":
            group_results["S2"] = {"status": "not_applicable", "reason": "EVAL_MODE=0 仅针对字/词验证"}
        elif target_type == "character":
            group_results["S2"] = _run_soe_variant(
                "S2", trimmed_bytes, target_text, target_text, eval_mode=0, text_mode=0, work_mode=1, use_energy_gate=True
            )
        else:
            # 词语（如“衣服”“蓝天”）逐字拆开分别跑 Mode 0，每字各自用词门槛（50分）与标准扫描对比
            chars = chinese_chars(target_text)
            sub_results = [
                _run_soe_variant(
                    f"S2:{ch}", trimmed_bytes, ch, ch, eval_mode=0, text_mode=0, work_mode=1, use_energy_gate=True, eval_target_type="word"
                )
                for ch in chars
            ]
            if any(sr["status"] == "intercepted_locally" for sr in sub_results):
                group_results["S2"] = sub_results[0]
            elif any(sr["status"] == "dry_run" for sr in sub_results):
                group_results["S2"] = {
                    "status": "dry_run",
                    "request_params": [sr.get("request_params") for sr in sub_results],
                }
            elif any(sr["status"] == "error" for sr in sub_results):
                group_results["S2"] = {
                    "status": "error",
                    "request_params": [sr.get("request_params") for sr in sub_results],
                    "latency_ms": round(sum(sr.get("latency_ms", 0.0) for sr in sub_results), 1),
                    "error": "; ".join(sr.get("error", "") for sr in sub_results if sr.get("error")),
                    "sub_results": sub_results,
                }
            else:
                mins = [sr["min_pron"] for sr in sub_results if sr.get("min_pron") is not None]
                avgs = [sr["avg_pron"] for sr in sub_results if sr.get("avg_pron") is not None]
                all_words = []
                wrong_idx = []
                reasons_set = set()
                for idx, sr in enumerate(sub_results):
                    all_words.extend(sr.get("words") or [])
                    if not sr.get("passed_current_rule"):
                        wrong_idx.append(idx)
                    reasons_set.update(sr.get("reasons") or [])
                group_results["S2"] = {
                    "status": "ok",
                    "request_params": [sr.get("request_params") for sr in sub_results],
                    "latency_ms": round(sum(sr.get("latency_ms", 0.0) for sr in sub_results), 1),
                    "passed_current_rule": all(bool(sr.get("passed_current_rule")) for sr in sub_results),
                    "passed_60": all(bool(sr.get("passed_60")) for sr in sub_results),
                    "passed_50": all(bool(sr.get("passed_50")) for sr in sub_results),
                    "passed_40": all(bool(sr.get("passed_40")) for sr in sub_results),
                    "min_pron": round(min(mins), 2) if mins else None,
                    "avg_pron": round(sum(avgs) / len(avgs), 2) if avgs else None,
                    "wrong_indexes": wrong_idx,
                    "reasons": sorted(reasons_set),
                    "words": all_words,
                    "sub_results": sub_results,
                }

    # S3: 廉价修正③（静音裁剪 + WorkMode=1 + EVAL_MODE=8 中文拼音评测模式）
    if "S3" in groups:
        if not tencent_creds.configured and not dry_run:
            group_results["S3"] = {"status": "skipped_no_key"}
        elif case.get("isConcatReadOnly"):
            group_results["S3"] = {"status": "not_applicable", "reason": "三遍连读专用基线样本不跑单遍组"}
        else:
            s3_ref = build_pinyin_eval_ref_text(target_text)
            group_results["S3"] = _run_soe_variant(
                "S3", trimmed_bytes, s3_ref, target_text, eval_mode=8, text_mode=0, work_mode=1, use_energy_gate=True
            )

    # A: 腾讯一句话 ASR + pinyin-pro 确定性对齐
    if "A" in groups:
        if not tencent_creds.configured and not dry_run:
            group_results["A"] = {"status": "skipped_no_key"}
        elif case.get("isConcatReadOnly"):
            group_results["A"] = {"status": "not_applicable"}
        elif not metrics.is_valid_speech:
            group_results["A"] = {
                "status": "intercepted_locally",
                "strict_tone_pass": False,
                "lax_tone_pass": False,
                "lax_nasal_strict_tone_pass": False,
                "heard_text": "",
                "heard_pinyin": [],
                "reasons": ["low_energy_or_silence"],
                "latency_ms": 0.0,
            }
        elif dry_run:
            group_results["A"] = {"status": "dry_run", "audio_bytes": len(trimmed_bytes)}
        else:
            asr_params = {"eng_service_type": "16k_zh", "voice_format": "wav", "audio_bytes": len(trimmed_bytes)}
            t0 = time.perf_counter()
            try:
                asr_resp = call_asr_sentence_recognition(tencent_creds, trimmed_bytes)
                elapsed = round((time.perf_counter() - t0) * 1000, 1)
                heard_text = str(asr_resp.get("Result") or "").strip()
                heard_py = list(_raw_pinyin_for_text(heard_text))
                align = evaluate_pinyin_alignment(target_text, heard_py)
                group_results["A"] = {
                    "status": "ok",
                    "request_params": asr_params,
                    "latency_ms": elapsed,
                    "heard_text": heard_text,
                    "heard_pinyin": heard_py,
                    "strict_tone_pass": align.strict_tone_pass,
                    "lax_tone_pass": align.lax_tone_pass,
                    "lax_nasal_strict_tone_pass": align.lax_nasal_strict_tone_pass,
                    "mismatched_content": align.mismatched_content_chars,
                    "tone_mismatches": align.tone_mismatch_chars,
                    "omitted_function": align.omitted_function_chars,
                    "omitted_content": align.omitted_content_chars,
                    "reasons": align.failure_reasons,
                }
            except Exception as exc:
                group_results["A"] = {
                    "status": "error",
                    "request_params": asr_params,
                    "latency_ms": round((time.perf_counter() - t0) * 1000, 1),
                    "error": str(exc),
                }

    # B-Blind: 无锚定原生音频大模型盲听 + 确定性拼音比对（支持 --repeat 验证多次一致性）
    if "B-Blind" in groups:
        if not llm_cfg.configured and not dry_run:
            group_results["B-Blind"] = {"status": "skipped_no_key"}
        elif case.get("isConcatReadOnly"):
            group_results["B-Blind"] = {"status": "not_applicable"}
        elif not metrics.is_valid_speech:
            group_results["B-Blind"] = {
                "status": "intercepted_locally",
                "strict_tone_pass": False,
                "lax_tone_pass": False,
                "lax_nasal_strict_tone_pass": False,
                "heard_text": "",
                "heard_pinyin": [],
                "reasons": ["low_energy_or_silence"],
                "latency_ms": 0.0,
            }
        elif dry_run:
            group_results["B-Blind"] = {"status": "dry_run", "model": llm_cfg.model, "repeat": llm_repeat}
        else:
            runs: List[Dict[str, Any]] = []
            for rep_idx in range(max(1, llm_repeat)):
                if interval_ms > 0 and rep_idx > 0:
                    time.sleep(interval_ms / 1000.0)
                t0 = time.perf_counter()
                try:
                    llm_resp = call_audio_llm_blind(llm_cfg, trimmed_bytes)
                    elapsed = round((time.perf_counter() - t0) * 1000, 1)
                    valid_speech = bool(llm_resp.get("is_valid_speech"))
                    heard_py = llm_resp.get("heard_pinyin") or []
                    if not valid_speech:
                        runs.append(
                            {
                                "status": "ok",
                                "latency_ms": elapsed,
                                "heard_text": llm_resp.get("heard_text", ""),
                                "heard_pinyin": [],
                                "strict_tone_pass": False,
                                "lax_tone_pass": False,
                                "lax_nasal_strict_tone_pass": False,
                                "reasons": ["llm_invalid_speech"],
                                "notes": llm_resp.get("notes", ""),
                            }
                        )
                    else:
                        align = evaluate_pinyin_alignment(target_text, heard_py)
                        runs.append(
                            {
                                "status": "ok",
                                "latency_ms": elapsed,
                                "heard_text": llm_resp.get("heard_text", ""),
                                "heard_pinyin": heard_py,
                                "clarity": llm_resp.get("clarity", ""),
                                "strict_tone_pass": align.strict_tone_pass,
                                "lax_tone_pass": align.lax_tone_pass,
                                "lax_nasal_strict_tone_pass": align.lax_nasal_strict_tone_pass,
                                "mismatched_content": align.mismatched_content_chars,
                                "tone_mismatches": align.tone_mismatch_chars,
                                "omitted_function": align.omitted_function_chars,
                                "omitted_content": align.omitted_content_chars,
                                "reasons": align.failure_reasons,
                                "notes": llm_resp.get("notes", ""),
                            }
                        )
                except Exception as exc:
                    runs.append(
                        {
                            "status": "error",
                            "latency_ms": round((time.perf_counter() - t0) * 1000, 1),
                            "error": str(exc),
                        }
                    )
            first = dict(runs[0])
            if len(runs) > 1:
                first["runs"] = runs
                first["repeat_count"] = len(runs)
                if all(r.get("status") == "ok" for r in runs):
                    strict_vals = [r["strict_tone_pass"] for r in runs]
                    lax_vals = [r["lax_tone_pass"] for r in runs]
                    nasal_vals = [r["lax_nasal_strict_tone_pass"] for r in runs]
                    first["consistent_strict"] = len(set(strict_vals)) == 1
                    first["consistent_lax"] = len(set(lax_vals)) == 1
                    first["consistent_lax_nasal_strict_tone"] = len(set(nasal_vals)) == 1
                else:
                    first["consistent_strict"] = False
                    first["consistent_lax"] = False
                    first["consistent_lax_nasal_strict_tone"] = False
            group_results["B-Blind"] = first

    # B-Anchored（可选对照组）：带目标文本的强依赖大模型直接裁决
    if "B-Anchored" in groups:
        if not llm_cfg.configured and not dry_run:
            group_results["B-Anchored"] = {"status": "skipped_no_key"}
        elif case.get("isConcatReadOnly"):
            group_results["B-Anchored"] = {"status": "not_applicable"}
        elif not metrics.is_valid_speech:
            group_results["B-Anchored"] = {
                "status": "intercepted_locally",
                "passed": False,
                "heard_text": "",
                "heard_pinyin": [],
                "latency_ms": 0.0,
            }
        elif dry_run:
            group_results["B-Anchored"] = {"status": "dry_run", "model": llm_cfg.model}
        else:
            t0 = time.perf_counter()
            try:
                llm_resp = call_audio_llm_anchored(llm_cfg, trimmed_bytes, target_text, target_type)
                elapsed = round((time.perf_counter() - t0) * 1000, 1)
                group_results["B-Anchored"] = {
                    "status": "ok",
                    "latency_ms": elapsed,
                    "passed": bool(llm_resp.get("passed")) and bool(llm_resp.get("is_valid_speech", True)),
                    "heard_text": llm_resp.get("heard_text", ""),
                    "heard_pinyin": llm_resp.get("heard_pinyin", []),
                    "notes": llm_resp.get("notes", ""),
                }
            except Exception as exc:
                group_results["B-Anchored"] = {
                    "status": "error",
                    "latency_ms": round((time.perf_counter() - t0) * 1000, 1),
                    "error": str(exc),
                }

    return {
        "id": case_id,
        "group": case["group"],
        "targetType": target_type,
        "targetText": target_text,
        "expected": case["expected"],
        "isConcatReadOnly": bool(case.get("isConcatReadOnly", False)),
        "audioFile": audio_file.name,
        "audioMetrics": {
            "duration_ms": metrics.duration_ms,
            "trimmed_duration_ms": metrics.trimmed_duration_ms,
            "peak_dbfs": metrics.peak_dbfs,
            "noise_floor_dbfs": metrics.noise_floor_dbfs,
            "speech_ms": metrics.speech_ms,
            "is_valid_speech": metrics.is_valid_speech,
        },
        "status": "evaluated",
        "groups": group_results,
    }


def _extract_pass_flag(group_name: str, payload: Dict[str, Any], policy: str) -> Optional[bool]:
    status = payload.get("status")
    if status not in ("ok", "intercepted_locally"):
        return None
    if group_name in ("S0", "S1", "S2", "S3"):
        return bool(payload.get("passed_current_rule"))
    if group_name in ("A", "B-Blind"):
        if policy == "strict_tone":
            return bool(payload.get("strict_tone_pass"))
        if policy == "lax_nasal_strict_tone":
            return bool(payload.get("lax_nasal_strict_tone_pass"))
        return bool(payload.get("lax_tone_pass"))
    if group_name == "B-Anchored":
        return bool(payload.get("passed"))
    return None


def _fmt_ratio(num: int, den: int) -> str:
    return f"{num}/{den} ({round(num * 100 / den, 1)}%)" if den else "N/A"


def summarize_results(records: List[Dict[str, Any]], groups: List[str]) -> Dict[str, Any]:
    summary: Dict[str, Any] = {}
    evaluated = [r for r in records if r["status"] == "evaluated"]

    for g in groups:
        latencies: List[float] = []
        latencies_by_type: Dict[str, List[float]] = {"character": [], "word": [], "sentence": []}
        for r in evaluated:
            p = r["groups"].get(g)
            if not p:
                continue
            t = r.get("targetType", "")
            runs = p.get("runs")
            if isinstance(runs, list) and runs:
                for run in runs:
                    ms = run.get("latency_ms")
                    if isinstance(ms, (int, float)) and ms > 0:
                        latencies.append(float(ms))
                        if t in latencies_by_type:
                            latencies_by_type[t].append(float(ms))
            else:
                ms = p.get("latency_ms")
                if isinstance(ms, (int, float)) and ms > 0:
                    latencies.append(float(ms))
                    if t in latencies_by_type:
                        latencies_by_type[t].append(float(ms))

        policies = ["strict_tone", "lax_tone", "lax_nasal_strict_tone"] if g in ("A", "B-Blind") else ["default"]
        policy_stats: Dict[str, Any] = {}
        for pol in policies:
            # 严格分拆 6 个互不污染的独立维度
            g1_total = g1_pass = 0
            g2_total = g2_reject = 0
            g3_total = g3_reject = 0
            g4_omit_total = g4_omit_reject = 0
            g4_weak_total = g4_weak_pass = 0
            g5_total = g5_reject = 0
            consistent_total = consistent_ok = 0

            for r in evaluated:
                payload = r["groups"].get(g)
                if not payload:
                    continue
                passed = _extract_pass_flag(g, payload, pol)
                if passed is None:
                    continue

                c_key = (
                    "consistent_lax"
                    if pol == "lax_tone"
                    else ("consistent_lax_nasal_strict_tone" if pol == "lax_nasal_strict_tone" else "consistent_strict")
                )
                if c_key in payload:
                    consistent_total += 1
                    if payload[c_key]:
                        consistent_ok += 1

                grp = r["group"]
                exp = r["expected"]
                if grp in ("G1", "CUSTOM"):
                    if exp["laxTonePass"]:
                        g1_total += 1
                        if passed:
                            g1_pass += 1
                elif grp == "G2":
                    g2_total += 1
                    if not passed:
                        g2_reject += 1
                elif grp == "G3":
                    g3_total += 1
                    if not passed:
                        g3_reject += 1
                elif grp == "G4":
                    if exp["laxTonePass"]:
                        g4_weak_total += 1
                        if passed:
                            g4_weak_pass += 1
                    else:
                        g4_omit_total += 1
                        if not passed:
                            g4_omit_reject += 1
                elif grp == "G5":
                    g5_total += 1
                    if not passed:
                        g5_reject += 1

            non_tone_neg_total = g3_total + g4_omit_total + g5_total
            non_tone_neg_reject = g3_reject + g4_omit_reject + g5_reject

            policy_stats[pol] = {
                "G1_TPR": _fmt_ratio(g1_pass, g1_total),
                "G2_tone_reject": _fmt_ratio(g2_reject, g2_total),
                "G3_wrong_reject": _fmt_ratio(g3_reject, g3_total),
                "G4_omit_reject": _fmt_ratio(g4_omit_reject, g4_omit_total),
                "G4_weak_pass": _fmt_ratio(g4_weak_pass, g4_weak_total),
                "G5_invalid_reject": _fmt_ratio(g5_reject, g5_total),
                "non_tone_TNR": _fmt_ratio(non_tone_neg_reject, non_tone_neg_total),
                "consistency": _fmt_ratio(consistent_ok, consistent_total) if consistent_total else "N/A",
            }

        # SOE 统一阈值扫描（仅按纯 G1 正样本与 G3+G4漏+G5 纯非声调负样本扫，不混入 G2）
        threshold_sweep: Dict[str, str] = {}
        if g in ("S0", "S1", "S2", "S3"):
            for label, key in [("现网60/50/30", "passed_current_rule"), ("统一>=60", "passed_60"), ("统一>=50", "passed_50"), ("统一>=40", "passed_40")]:
                g1_c = g1_ok = neg_c = neg_bad = 0
                for r in evaluated:
                    p = r["groups"].get(g)
                    if not p or p.get("status") not in ("ok", "intercepted_locally"):
                        continue
                    ok = bool(p.get(key))
                    grp = r["group"]
                    if grp in ("G1", "CUSTOM"):
                        g1_c += 1
                        if ok:
                            g1_ok += 1
                    elif grp in ("G3", "G5") or (grp == "G4" and not r["expected"]["laxTonePass"]):
                        neg_c += 1
                        if not ok:
                            neg_bad += 1
                threshold_sweep[label] = (
                    f"G1:{g1_ok}/{g1_c} | 非声调拦截:{neg_bad}/{neg_c}" if (g1_c or neg_c) else "N/A"
                )

        summary[g] = {
            "policies": policy_stats,
            "threshold_sweep": threshold_sweep,
            "p50_ms": _percentile(latencies, 0.5),
            "p95_ms": _percentile(latencies, 0.95),
            "max_ms": round(max(latencies), 1) if latencies else None,
            "avg_ms": round(statistics.mean(latencies), 1) if latencies else None,
            "by_type_latency": {t: _calc_latency_stats(vals) for t, vals in latencies_by_type.items()},
        }
    return summary


def write_markdown_report(
    out_md: Path,
    records: List[Dict[str, Any]],
    summary: Dict[str, Any],
    groups: List[str],
    llm_model: str = "",
) -> None:
    evaluated = [r for r in records if r["status"] == "evaluated"]
    missing = [r for r in records if r["status"] == "missing_audio"]

    lines: List[str] = [
        "# 柠檬认字评分系统盲测对比报告",
        "",
        f"- 生成时间：{datetime.now().strftime('%Y-%m-%d %H:%M:%S')}",
        f"- 用例总数：{len(records)} | 已匹配音频评测：{len(evaluated)} | 缺少录音跳过：{len(missing)}" + (f" | 音频模型：`{llm_model}`" if llm_model else ""),
        f"- P50/P95 计算口径：样本排序后按 `round((n - 1) * p)` 取最近索引（含 repeat 全部有效请求）",
        "",
        "## 1. 各方案独立分维度量化指标（G1~G5 严格隔离，绝不混算）",
        "",
        "| 对照组 | 策略口径 | G1 正样本通过 | G2 异调拦截 | G3 错读拦截 | G4 漏实义拦截 | G4 弱虚词保留 | G5 静音/无效拦截 | 综合非声调拦截 (G3+G4漏+G5) | P50 / P95 耗时(ms) | 一致性 |",
        "| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |",
    ]
    for g in groups:
        s = summary.get(g, {})
        lat = f"{s.get('p50_ms') or '-'} / {s.get('p95_ms') or '-'}"
        for pol, ps in s.get("policies", {}).items():
            lines.append(
                f"| {g} | {pol} | {ps['G1_TPR']} | {ps['G2_tone_reject']} | {ps['G3_wrong_reject']} | "
                f"{ps['G4_omit_reject']} | {ps['G4_weak_pass']} | {ps['G5_invalid_reject']} | "
                f"{ps['non_tone_TNR']} | {lat} | {ps['consistency']} |"
            )

    lines.extend(["", "## 2. 分题型延迟分布（含超时阈值比例，含全部 repeat 请求）", ""])
    lines.append("| 对照组 | 题型 | 请求数 | P50 (ms) | P95 (ms) | Max (ms) | >3.0s 占比 | >3.5s 占比 | >5.0s 占比 |")
    lines.append("| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |")
    for g in groups:
        by_t = summary.get(g, {}).get("by_type_latency", {})
        for t in ("character", "word", "sentence"):
            st = by_t.get(t, {})
            if st.get("n", 0) > 0:
                lines.append(
                    f"| {g} | {t} | {st['n']} | {st['p50_ms']} | {st['p95_ms']} | {st['max_ms']} | "
                    f"{st['gt_3000']} | {st['gt_3500']} | {st['gt_5000']} |"
                )

    lines.extend(["", "## 3. SOE 廉价组阈值扫描（纯 G1 vs G3+G4漏+G5，含现网 60/50/30 基线）", ""])
    lines.append("| SOE 对照组 | 现网 60/50/30 | 统一 >= 60 | 统一 >= 50 | 统一 >= 40 |")
    lines.append("| :--- | :--- | :--- | :--- | :--- |")
    for g in ("S0", "S1", "S2", "S3"):
        if g in summary:
            sw = summary[g].get("threshold_sweep", {})
            lines.append(
                f"| {g} | {sw.get('现网60/50/30', 'N/A')} | {sw.get('统一>=60', 'N/A')} | {sw.get('统一>=50', 'N/A')} | {sw.get('统一>=40', 'N/A')} |"
            )

    lines.extend(["", "## 4. 逐条样本明细（已评测样本）", ""])
    header_cols = ["用例", "组别", "文本", "有效声/原长->裁剪ms"] + groups
    lines.append("| " + " | ".join(header_cols) + " |")
    lines.append("| " + " | ".join([":---"] * len(header_cols)) + " |")
    for r in evaluated:
        m = r["audioMetrics"]
        audio_info = f"{'有效' if m['is_valid_speech'] else '静音/过弱'} ({m['duration_ms']}->{m['trimmed_duration_ms']}ms, {m['peak_dbfs']}dB)"
        cols = [r["id"], r["group"], r["targetText"], audio_info]
        for g in groups:
            p = r["groups"].get(g, {})
            st = p.get("status")
            if st == "intercepted_locally":
                cols.append("本地静音拦截(未过)")
            elif st != "ok":
                cols.append(f"{st}: {p.get('error', '')[:40]}".rstrip(": "))
            elif g in ("S0", "S1", "S2", "S3"):
                mark = "PASS" if p.get("passed_current_rule") else "FAIL"
                cols.append(f"{mark} (min={p.get('min_pron')}, err={p.get('reasons')})")
            elif g in ("A", "B-Blind"):
                s_mark = "S:PASS" if p.get("strict_tone_pass") else "S:FAIL"
                l_mark = "L:PASS" if p.get("lax_tone_pass") else "L:FAIL"
                n_mark = "N:PASS" if p.get("lax_nasal_strict_tone_pass") else "N:FAIL"
                ms_txt = f" ({p.get('latency_ms', '-')}ms)" if not p.get("runs") else ""
                run_txt = ""
                if p.get("runs"):
                    run_parts = [
                        f"{'P' if r_.get('strict_tone_pass') else 'F'}:{r_.get('heard_pinyin', [])}@{r_.get('latency_ms', '-')}ms"
                        if r_.get("status") == "ok"
                        else f"ERR:{r_.get('latency_ms', '-')}ms"
                        for r_ in p["runs"]
                    ]
                    run_txt = f" [runs: {'; '.join(run_parts)}]"
                cols.append(f"{s_mark}/{l_mark}/{n_mark} 「{p.get('heard_text','')}」{p.get('heard_pinyin',[])}{ms_txt}{run_txt}")
            else:
                cols.append(f"{'PASS' if p.get('passed') else 'FAIL'} 「{p.get('heard_text','')}」")
        lines.append("| " + " | ".join(cols) + " |")

    out_md.write_text("\n".join(lines) + "\n", encoding="utf-8")


def write_csv_details(out_csv: Path, records: List[Dict[str, Any]], groups: List[str]) -> None:
    evaluated = [r for r in records if r["status"] == "evaluated"]
    fieldnames = [
        "id",
        "group",
        "targetType",
        "targetText",
        "strictToneExpected",
        "laxToneExpected",
        "duration_ms",
        "trimmed_duration_ms",
        "peak_dbfs",
        "is_valid_speech",
    ]
    for g in groups:
        fieldnames.extend([f"{g}_status", f"{g}_result", f"{g}_detail", f"{g}_ms"])

    with out_csv.open("w", encoding="utf-8-sig", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=fieldnames)
        writer.writeheader()
        for r in evaluated:
            m = r["audioMetrics"]
            row: Dict[str, Any] = {
                "id": r["id"],
                "group": r["group"],
                "targetType": r["targetType"],
                "targetText": r["targetText"],
                "strictToneExpected": r["expected"]["strictTonePass"],
                "laxToneExpected": r["expected"]["laxTonePass"],
                "duration_ms": m["duration_ms"],
                "trimmed_duration_ms": m["trimmed_duration_ms"],
                "peak_dbfs": m["peak_dbfs"],
                "is_valid_speech": m["is_valid_speech"],
            }
            for g in groups:
                p = r["groups"].get(g, {})
                row[f"{g}_status"] = p.get("status", "")
                row[f"{g}_ms"] = p.get("latency_ms", "")
                if g in ("S0", "S1", "S2", "S3"):
                    row[f"{g}_result"] = p.get("passed_current_rule", "")
                    row[f"{g}_detail"] = f"min={p.get('min_pron')} avg={p.get('avg_pron')} reasons={p.get('reasons')}"
                elif g in ("A", "B-Blind"):
                    row[f"{g}_result"] = f"strict={p.get('strict_tone_pass')}|lax={p.get('lax_tone_pass')}"
                    row[f"{g}_detail"] = f"{p.get('heard_text','')} {p.get('heard_pinyin',[])}"
                else:
                    row[f"{g}_result"] = p.get("passed", "")
                    row[f"{g}_detail"] = p.get("heard_text", "")
            writer.writerow(row)


def main() -> int:
    parser = argparse.ArgumentParser(description="柠檬认字评测盲测对比工具")
    parser.add_argument("--cases", default=str(BASE_DIR / "cases.json"), help="用例 JSON 路径")
    parser.add_argument("--audio-dir", default=str(BASE_DIR / "audio"), help="录音目录")
    parser.add_argument("--results-dir", default=str(BASE_DIR / "results"), help="输出目录")
    parser.add_argument(
        "--groups",
        default="S0,S1,S2,S3,A,B-Blind",
        help="要运行的对照组，逗号分隔（支持 S0,S1,S2,S3,A,B-Blind,B-Anchored）",
    )
    parser.add_argument("--case", default="", help="只运行指定用例 ID（逗号分隔）")
    parser.add_argument("--only-recorded", action="store_true", help="仅运行 audio/ 中已存在录音的用例")
    parser.add_argument("--repeat", type=int, default=1, help="B-Blind 对同一条音频重复请求次数（测试一致性）")
    parser.add_argument("--model", default="", help="覆盖 AUDIO_LLM_MODEL（如 qwen3.5-omni-flash / qwen3-omni-flash）")
    parser.add_argument("--timeout", type=int, default=20, help="Audio LLM 单次请求超时时间（秒）")
    parser.add_argument("--interval-ms", type=int, default=0, help="repeat 循环间等待毫秒数（避开免费额度 RPM 限流）")
    parser.add_argument("--workers", type=int, default=3, help="并发数（建议 1~4 避免限流）")
    parser.add_argument("--dry-run", action="store_true", help="只做音频预处理与参数检查，不调用付费 API")
    args = parser.parse_args()

    load_dotenv(BASE_DIR / ".env")

    tencent_creds = TencentCredentials(
        secret_id=os.environ.get("TENCENT_SECRET_ID", "").strip(),
        secret_key=os.environ.get("TENCENT_SECRET_KEY", "").strip(),
        region=os.environ.get("TENCENT_REGION", "ap-beijing").strip(),
        soe_app_id=os.environ.get("TENCENT_SOE_APP_ID", "").strip(),
        app_id=os.environ.get("TENCENT_APP_ID", "").strip(),
    )
    llm_cfg = AudioLlmConfig(
        base_url=os.environ.get("AUDIO_LLM_BASE_URL", "https://dashscope.aliyuncs.com/compatible-mode/v1").strip(),
        api_key=os.environ.get("AUDIO_LLM_API_KEY", "").strip(),
        model=args.model.strip() or os.environ.get("AUDIO_LLM_MODEL", "qwen-omni-turbo").strip(),
        timeout_s=max(5, args.timeout),
    )

    min_peak_dbfs = float(os.environ.get("AUDIO_MIN_PEAK_DBFS", "-38.0"))
    min_speech_ms = int(os.environ.get("AUDIO_MIN_SPEECH_MS", "120"))
    trim_pad_ms = int(os.environ.get("AUDIO_TRIM_PAD_MS", "180"))

    cases_data = json.loads(Path(args.cases).read_text(encoding="utf-8"))
    cases = list(cases_data["cases"])
    custom_cases_path = Path(args.cases).parent / "custom_cases.json"
    if custom_cases_path.exists():
        try:
            custom_data = json.loads(custom_cases_path.read_text(encoding="utf-8"))
            if isinstance(custom_data.get("cases"), list):
                cases.extend(custom_data["cases"])
        except Exception as exc:
            print(f"读取自定义用例 {custom_cases_path.name} 失败: {exc}")
    if args.case.strip():
        filter_ids = {x.strip() for x in args.case.split(",") if x.strip()}
        cases = [c for c in cases if c["id"] in filter_ids]

    audio_dir = Path(args.audio_dir)
    if args.only_recorded:
        cases = [c for c in cases if find_audio_file(audio_dir, c["id"]) is not None]
    groups = [g.strip() for g in args.groups.split(",") if g.strip()]
    cache_dir = BASE_DIR / ".cache_wav"
    results_dir = Path(args.results_dir)
    results_dir.mkdir(parents=True, exist_ok=True)

    print(f"加载用例 {len(cases)} 条，运行对照组: {groups}，repeat={args.repeat}，dry_run={args.dry_run}")
    records_map: Dict[str, Dict[str, Any]] = {}
    with ThreadPoolExecutor(max_workers=max(1, args.workers)) as pool:
        future_map = {
            pool.submit(
                run_single_case,
                case,
                audio_dir,
                cache_dir,
                groups,
                tencent_creds,
                llm_cfg,
                min_peak_dbfs,
                min_speech_ms,
                trim_pad_ms,
                args.dry_run,
                args.repeat,
                args.interval_ms,
            ): case["id"]
            for case in cases
        }
        for fut in as_completed(future_map):
            cid = future_map[fut]
            res = fut.result()
            records_map[cid] = res
            print(f"[{cid}] {res['status']}")

    ordered_records = [records_map[c["id"]] for c in cases]
    summary = summarize_results(ordered_records, groups)

    ts = datetime.now().strftime("%Y%m%d_%H%M%S")
    out_json = results_dir / f"benchmark_raw_{ts}.json"
    out_csv = results_dir / f"benchmark_details_{ts}.csv"
    out_md = results_dir / f"benchmark_report_{ts}.md"

    out_json.write_text(
        json.dumps({"summary": summary, "records": ordered_records}, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )
    write_csv_details(out_csv, ordered_records, groups)
    write_markdown_report(out_md, ordered_records, summary, groups, llm_model=llm_cfg.model)

    print(f"\n完成！已输出：\n- {out_md}\n- {out_csv}\n- {out_json}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
