"""腾讯云 TC3-HMAC-SHA256 客户端：零外部依赖直连 SOE（口语评测）与 ASR（一句话识别）。"""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import time
import urllib.error
import urllib.request
import uuid
from dataclasses import dataclass
from typing import Any, Dict, Optional


@dataclass(frozen=True)
class TencentCredentials:
    secret_id: str
    secret_key: str
    region: str = "ap-beijing"
    soe_app_id: str = ""

    @property
    def configured(self) -> bool:
        return bool(self.secret_id and self.secret_key)


def _hmac_sha256(key: bytes, msg: str) -> bytes:
    return hmac.new(key, msg.encode("utf-8"), hashlib.sha256).digest()


def _sha256_hex(content: str) -> str:
    return hashlib.sha256(content.encode("utf-8")).hexdigest()


def build_tc3_headers(
    creds: TencentCredentials,
    service: str,
    host: str,
    action: str,
    version: str,
    payload_str: str,
    timestamp: Optional[int] = None,
) -> Dict[str, str]:
    ts = timestamp if timestamp is not None else int(time.time())
    date = time.strftime("%Y-%m-%d", time.gmtime(ts))
    content_type = "application/json; charset=utf-8"

    canonical_headers = f"content-type:{content_type}\nhost:{host}\n"
    signed_headers = "content-type;host"
    hashed_payload = _sha256_hex(payload_str)
    canonical_request = (
        f"POST\n/\n\n{canonical_headers}\n{signed_headers}\n{hashed_payload}"
    )

    credential_scope = f"{date}/{service}/tc3_request"
    string_to_sign = (
        f"TC3-HMAC-SHA256\n{ts}\n{credential_scope}\n{_sha256_hex(canonical_request)}"
    )

    secret_date = _hmac_sha256(("TC3" + creds.secret_key).encode("utf-8"), date)
    secret_service = _hmac_sha256(secret_date, service)
    secret_signing = _hmac_sha256(secret_service, "tc3_request")
    signature = hmac.new(
        secret_signing, string_to_sign.encode("utf-8"), hashlib.sha256
    ).hexdigest()

    authorization = (
        f"TC3-HMAC-SHA256 Credential={creds.secret_id}/{credential_scope}, "
        f"SignedHeaders={signed_headers}, Signature={signature}"
    )

    headers = {
        "Authorization": authorization,
        "Content-Type": content_type,
        "Host": host,
        "X-TC-Action": action,
        "X-TC-Timestamp": str(ts),
        "X-TC-Version": version,
    }
    if creds.region:
        headers["X-TC-Region"] = creds.region
    return headers


def _post_tc3(
    creds: TencentCredentials,
    service: str,
    host: str,
    action: str,
    version: str,
    body: Dict[str, Any],
    timeout_s: int = 20,
) -> Dict[str, Any]:
    payload_str = json.dumps(body, ensure_ascii=False, separators=(",", ":"))
    headers = build_tc3_headers(creds, service, host, action, version, payload_str)
    req = urllib.request.Request(
        f"https://{host}",
        data=payload_str.encode("utf-8"),
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout_s) as resp:
            raw = resp.read().decode("utf-8")
    except urllib.error.HTTPError as exc:
        err_body = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {exc.code}: {err_body}") from exc

    parsed = json.loads(raw)
    response = parsed.get("Response", {})
    if "Error" in response:
        err = response["Error"]
        raise RuntimeError(f"{err.get('Code', 'Unknown')}: {err.get('Message', '')}")
    return response


def call_soe_transmit_with_init(
    creds: TencentCredentials,
    wav_bytes: bytes,
    ref_text: str,
    eval_mode: int,
    text_mode: int = 0,
    score_coeff: float = 1.0,
    work_mode: int = 1,
    server_type: int = 1,
    voice_file_type: int = 2,
) -> Dict[str, Any]:
    """
    调用腾讯云智聆口语评测 TransmitOralProcessWithInit（中文评测默认 ServerType=1）。
    对于超过流式单包建议大小（> 300KB）且 WorkMode=0 时自动分片，WorkMode=1 时一次性发送。
    """
    session_id = str(uuid.uuid4())
    base_params: Dict[str, Any] = {
        "SeqId": 1,
        "IsEnd": 1,
        "VoiceFileType": voice_file_type,
        "VoiceEncodeType": 1,
        "SessionId": session_id,
        "RefText": ref_text,
        "WorkMode": work_mode,
        "EvalMode": eval_mode,
        "ScoreCoeff": score_coeff,
        "ServerType": server_type,
        "TextMode": text_mode,
        "SentenceInfoEnabled": 1,
    }
    if creds.soe_app_id:
        base_params["SoeAppId"] = creds.soe_app_id

    if work_mode == 1:
        base_params["UserVoiceData"] = base64.b64encode(wav_bytes).decode("ascii")
        return _post_tc3(
            creds,
            service="soe",
            host="soe.tencentcloudapi.com",
            action="TransmitOralProcessWithInit",
            version="2018-07-24",
            body=base_params,
        )

    # WorkMode=0 模拟流式分片（每片约 16KB ≈ 0.5 秒 16k PCM），剥离 WAV 头按 PCM 分片传输
    pcm_bytes = _strip_wav_header(wav_bytes) if voice_file_type == 2 else wav_bytes
    stream_file_type = 1
    base_params["VoiceFileType"] = stream_file_type
    chunk_size = 16000
    if len(pcm_bytes) <= chunk_size:
        base_params["UserVoiceData"] = base64.b64encode(pcm_bytes).decode("ascii")
        return _post_tc3(
            creds,
            service="soe",
            host="soe.tencentcloudapi.com",
            action="TransmitOralProcessWithInit",
            version="2018-07-24",
            body=base_params,
        )

    last_resp: Dict[str, Any] = {}
    seq = 1
    for offset in range(0, len(pcm_bytes), chunk_size):
        chunk = pcm_bytes[offset : offset + chunk_size]
        is_last = offset + chunk_size >= len(pcm_bytes)
        if seq == 1:
            req_body = dict(base_params)
            req_body["SeqId"] = 1
            req_body["IsEnd"] = 1 if is_last else 0
            req_body["UserVoiceData"] = base64.b64encode(chunk).decode("ascii")
            last_resp = _post_tc3(
                creds,
                service="soe",
                host="soe.tencentcloudapi.com",
                action="TransmitOralProcessWithInit",
                version="2018-07-24",
                body=req_body,
            )
        else:
            req_body = {
                "SeqId": seq,
                "IsEnd": 1 if is_last else 0,
                "VoiceFileType": stream_file_type,
                "VoiceEncodeType": 1,
                "SessionId": session_id,
                "UserVoiceData": base64.b64encode(chunk).decode("ascii"),
            }
            if creds.soe_app_id:
                req_body["SoeAppId"] = creds.soe_app_id
            last_resp = _post_tc3(
                creds,
                service="soe",
                host="soe.tencentcloudapi.com",
                action="TransmitOralProcess",
                version="2018-07-24",
                body=req_body,
            )
        seq += 1
    return last_resp


def _strip_wav_header(wav_bytes: bytes) -> bytes:
    if len(wav_bytes) >= 44 and wav_bytes[:4] == b"RIFF":
        idx = wav_bytes.find(b"data")
        if idx != -1 and idx + 8 <= len(wav_bytes):
            return wav_bytes[idx + 8 :]
        return wav_bytes[44:]
    return wav_bytes


def call_asr_sentence_recognition(
    creds: TencentCredentials,
    wav_bytes: bytes,
    eng_service_type: str = "16k_zh",
    voice_format: str = "wav",
) -> Dict[str, Any]:
    """调用腾讯云一句话语音识别 SentenceRecognition。"""
    body = {
        "ProjectId": 0,
        "SubServiceType": 2,
        "EngSerViceType": eng_service_type,
        "SourceType": 1,
        "VoiceFormat": voice_format,
        "UsrAudioKey": str(uuid.uuid4()),
        "Data": base64.b64encode(wav_bytes).decode("ascii"),
        "DataLen": len(wav_bytes),
        "WordInfo": 2,
    }
    return _post_tc3(
        creds,
        service="asr",
        host="asr.tencentcloudapi.com",
        action="SentenceRecognition",
        version="2019-06-14",
        body=body,
    )
