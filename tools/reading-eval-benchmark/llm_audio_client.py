"""原生音频大模型客户端：支持 B-Blind（无锚定盲听）及可选 B-Anchored（锚定对照）。"""

from __future__ import annotations

import base64
import json
import re
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Any, Dict, Optional


@dataclass(frozen=True)
class AudioLlmConfig:
    base_url: str
    api_key: str
    model: str
    timeout_s: int = 30

    @property
    def configured(self) -> bool:
        return bool(self.base_url and self.api_key and self.model)


BLIND_SYSTEM_PROMPT = (
    "严谨儿童普通话语音听写员（无目标文本先验）。纯按真实声音听写，禁止脑补：\n"
    "1. 无清晰人声(底噪/敲击/过弱) -> v=false, t=\"\", p=[]\n"
    "2. 有清晰人声 -> 输出逐音节数字声调拼音，每个音节末尾必须带声调数字(1-4声，轻声标5，如ao3,shan1,san1,qu4,de5)，禁止省略声调数字；"
    "儿化音请拆为前后两音节(如hua1,er5)，不要合并写huar1也不要单写r2；"
    "严禁把平翘舌z/c/s与zh/ch/sh、n/l、前后鼻音或声调脑补改对\n"
    "3. 只能输出一行合法JSON，不要解释、标点外文本或代码块：\n"
    '{"v":true,"t":"汉字","p":["pin1"]}'
)

ANCHORED_SYSTEM_PROMPT = (
    "你是一个儿童识字助教。请听这段录音，对照参考文本判断孩子是否认读正确。\n"
    "要求：\n"
    "1. 允许儿童自然稚嫩口音，但如果读成了明显不同的音节（或漏读实义字、仅环境噪音），必须判为不通过。\n"
    "2. 仅返回合法 JSON，不要输出任何额外解释或 markdown 代码块：\n"
    '{"is_valid_speech":true,"passed":true,"heard_text":"实际听到的汉字","heard_pinyin":["ao3"],"notes":"简短说明"}'
)


def _extract_json_object(raw_text: str) -> Dict[str, Any]:
    cleaned = raw_text.strip()
    fence = re.search(r"```(?:json)?\s*([\s\S]*?)```", cleaned)
    if fence:
        cleaned = fence.group(1).strip()
    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start != -1 and end != -1 and end > start:
        cleaned = cleaned[start : end + 1]
    return json.loads(cleaned)


def _post_chat_completions_sse(
    config: AudioLlmConfig,
    messages: list[Dict[str, Any]],
    timeout_s: int = 30,
) -> str:
    endpoint = config.base_url.rstrip("/") + "/chat/completions"
    body = {
        "model": config.model,
        "messages": messages,
        "modalities": ["text"],
        "temperature": 0.0,
        "stream": True,
    }
    payload = json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(
        endpoint,
        data=payload,
        headers={
            "Authorization": f"Bearer {config.api_key}",
            "Content-Type": "application/json",
        },
        method="POST",
    )
    chunks: list[str] = []
    try:
        with urllib.request.urlopen(req, timeout=timeout_s) as resp:
            content_type = resp.headers.get("Content-Type", "")
            raw_body = resp.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as exc:
        err_body = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"Audio LLM HTTP {exc.code}: {err_body}") from exc

    if "text/event-stream" in content_type or raw_body.lstrip().startswith("data:"):
        for line in raw_body.splitlines():
            line = line.strip()
            if not line.startswith("data:"):
                continue
            data_str = line[5:].strip()
            if data_str == "[DONE]":
                break
            try:
                evt = json.loads(data_str)
            except json.JSONDecodeError:
                continue
            choices = evt.get("choices") or []
            if not choices:
                continue
            delta = choices[0].get("delta") or {}
            text_part = delta.get("content")
            if isinstance(text_part, str):
                chunks.append(text_part)
            elif isinstance(text_part, list):
                for part in text_part:
                    if isinstance(part, dict) and isinstance(part.get("text"), str):
                        chunks.append(part["text"])
        return "".join(chunks)

    parsed = json.loads(raw_body)
    return parsed["choices"][0]["message"]["content"]


def _normalize_blind_payload(parsed: Dict[str, Any]) -> Dict[str, Any]:
    """统一精简键(v/t/p)与完整键(is_valid_speech/heard_text/heard_pinyin)。"""
    valid = parsed.get("v") if "v" in parsed else parsed.get("is_valid_speech")
    heard_text = parsed.get("t") if "t" in parsed else parsed.get("heard_text", "")
    raw_pinyin = parsed.get("p") if "p" in parsed else parsed.get("heard_pinyin", [])
    tokens: list[str] = []
    if isinstance(raw_pinyin, str):
        tokens = [tok for tok in raw_pinyin.replace(",", " ").split() if tok]
    elif isinstance(raw_pinyin, list):
        for item in raw_pinyin:
            if isinstance(item, str):
                tokens.extend([tok for tok in item.replace(",", " ").split() if tok])
    return {
        "is_valid_speech": bool(valid),
        "heard_text": str(heard_text or ""),
        "heard_pinyin": tokens,
        "clarity": str(parsed.get("clarity", "")),
        "notes": str(parsed.get("notes", "")),
    }


def call_audio_llm_blind(config: AudioLlmConfig, wav_bytes: bytes) -> Dict[str, Any]:
    """B-Blind：完全不传入目标文字，纯粹要求音频模型做无偏听写。"""
    b64 = base64.b64encode(wav_bytes).decode("ascii")
    messages = [
        {"role": "system", "content": BLIND_SYSTEM_PROMPT},
        {
            "role": "user",
            "content": [
                {
                    "type": "input_audio",
                    "input_audio": {"data": f"data:audio/wav;base64,{b64}", "format": "wav"},
                },
                {
                    "type": "text",
                    "text": '听写实际读音并只返回JSON：{"v":true,"t":"...","p":["..."]}',
                },
            ],
        },
    ]
    raw_text = _post_chat_completions_sse(config, messages, timeout_s=config.timeout_s)
    try:
        parsed = _extract_json_object(raw_text)
    except Exception as exc:
        return {
            "parse_error": str(exc),
            "raw_text": raw_text,
            "is_valid_speech": False,
            "heard_text": "",
            "heard_pinyin": [],
        }
    return _normalize_blind_payload(parsed)


def call_audio_llm_anchored(
    config: AudioLlmConfig,
    wav_bytes: bytes,
    target_text: str,
    target_type: str,
) -> Dict[str, Any]:
    """B-Anchored（对照用）：传入目标字词句，用于量化提示词锚定放水率。"""
    b64 = base64.b64encode(wav_bytes).decode("ascii")
    messages = [
        {"role": "system", "content": ANCHORED_SYSTEM_PROMPT},
        {
            "role": "user",
            "content": [
                {
                    "type": "input_audio",
                    "input_audio": {"data": f"data:audio/wav;base64,{b64}", "format": "wav"},
                },
                {
                    "type": "text",
                    "text": f"目标类型：{target_type}；目标文本：{target_text}。请听写实际发音并判断是否通过，按 JSON 返回。",
                },
            ],
        },
    ]
    raw_text = _post_chat_completions_sse(config, messages)
    try:
        parsed = _extract_json_object(raw_text)
    except Exception as exc:
        return {
            "parse_error": str(exc),
            "raw_text": raw_text,
            "is_valid_speech": False,
            "passed": False,
            "heard_text": "",
            "heard_pinyin": [],
        }
    return parsed
