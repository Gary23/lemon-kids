"""腾讯云 TC3-HMAC-SHA256 客户端：零外部依赖直连 SOE（口语评测）与 ASR（一句话识别）。"""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import socket
import ssl
import struct
import time
import urllib.error
import urllib.parse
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
    app_id: str = ""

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


def build_soe_websocket_url(
    creds: TencentCredentials,
    ref_text: str,
    eval_mode: int,
    text_mode: int = 0,
    score_coeff: float = 1.0,
    rec_mode: int = 0,
    server_engine_type: str = "16k_zh",
    voice_format: int = 1,
    timestamp: Optional[int] = None,
    voice_id: Optional[str] = None,
) -> str:
    """
    构造与客户端 qcloud-soe AAR 完全一致的 wss://soe.cloud.tencent.com/soe/api/{app_id} 签名 URL。
    """
    if not creds.app_id:
        raise ValueError("缺少 TENCENT_APP_ID")
    ts = timestamp if timestamp is not None else int(time.time())
    vid = voice_id or str(uuid.uuid4())
    params: Dict[str, str] = {
        "eval_mode": str(eval_mode),
        "expired": str(ts + 36000),
        "nonce": str(ts),
        "rec_mode": str(rec_mode),
        "ref_text": ref_text,
        "score_coeff": str(score_coeff),
        "secretid": creds.secret_id,
        "sentence_info_enabled": "1",
        "server_engine_type": server_engine_type,
        "text_mode": str(text_mode),
        "timestamp": str(ts),
        "voice_format": str(voice_format),
        "voice_id": vid,
    }
    sorted_items = sorted(params.items(), key=lambda kv: kv[0])
    raw_query = "&".join(f"{k}={v}" for k, v in sorted_items)
    sign_str = f"soe.cloud.tencent.com/soe/api/{creds.app_id}?{raw_query}"
    digest = hmac.new(creds.secret_key.encode("utf-8"), sign_str.encode("utf-8"), hashlib.sha1).digest()
    signature = base64.b64encode(digest).decode("ascii")
    encoded_query = "&".join(
        f"{urllib.parse.quote(k, safe='')}={urllib.parse.quote(v, safe='')}"
        for k, v in sorted_items
    )
    return f"wss://soe.cloud.tencent.com/soe/api/{creds.app_id}?{encoded_query}&signature={urllib.parse.quote(signature, safe='')}"


def _ws_send_frame(sock: ssl.SSLSocket, opcode: int, payload: bytes) -> None:
    header = bytearray([0x80 | opcode])
    length = len(payload)
    if length < 126:
        header.append(0x80 | length)
    elif length < 65536:
        header.append(0x80 | 126)
        header.extend(struct.pack("!H", length))
    else:
        header.append(0x80 | 127)
        header.extend(struct.pack("!Q", length))
    mask = os.urandom(4)
    header.extend(mask)
    masked = bytes(b ^ mask[i % 4] for i, b in enumerate(payload))
    sock.sendall(bytes(header) + masked)


def _recv_exact(sock: ssl.SSLSocket, n: int) -> bytes:
    buf = bytearray()
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise ConnectionError("WebSocket 连接提前关闭")
        buf.extend(chunk)
    return bytes(buf)


def _ws_recv_frame(sock: ssl.SSLSocket) -> tuple[int, bytes]:
    b1, b2 = _recv_exact(sock, 2)
    opcode = b1 & 0x0F
    masked = bool(b2 & 0x80)
    length = b2 & 0x7F
    if length == 126:
        length = struct.unpack("!H", _recv_exact(sock, 2))[0]
    elif length == 127:
        length = struct.unpack("!Q", _recv_exact(sock, 8))[0]
    mask_key = _recv_exact(sock, 4) if masked else b""
    payload = _recv_exact(sock, length) if length else b""
    if masked:
        payload = bytes(b ^ mask_key[i % 4] for i, b in enumerate(payload))
    return opcode, payload


def call_soe_websocket(
    creds: TencentCredentials,
    wav_bytes: bytes,
    ref_text: str,
    eval_mode: int,
    text_mode: int = 0,
    score_coeff: float = 1.0,
    rec_mode: int = 0,
    timeout_s: int = 20,
) -> Dict[str, Any]:
    """通过与客户端 SDK 相同的 wss://soe.cloud.tencent.com/soe/api/{app_id} 接口进行评测。"""
    url = build_soe_websocket_url(
        creds,
        ref_text=ref_text,
        eval_mode=eval_mode,
        text_mode=text_mode,
        score_coeff=score_coeff,
        rec_mode=rec_mode,
    )
    parsed = urllib.parse.urlparse(url)
    path_with_query = f"{parsed.path}?{parsed.query}"
    ws_key = base64.b64encode(os.urandom(16)).decode("ascii")

    raw_sock = socket.create_connection((parsed.hostname, 443), timeout=timeout_s)
    ctx = ssl.create_default_context()
    sock = ctx.wrap_socket(raw_sock, server_hostname=parsed.hostname)
    try:
        handshake = (
            f"GET {path_with_query} HTTP/1.1\r\n"
            f"Host: {parsed.hostname}\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Key: {ws_key}\r\n"
            "Sec-WebSocket-Version: 13\r\n\r\n"
        )
        sock.sendall(handshake.encode("utf-8"))
        resp_buf = bytearray()
        while b"\r\n\r\n" not in resp_buf:
            chunk = sock.recv(4096)
            if not chunk:
                raise ConnectionError("WebSocket 握手失败：连接关闭")
            resp_buf.extend(chunk)
        status_line = resp_buf.split(b"\r\n", 1)[0].decode("utf-8", errors="replace")
        if "101" not in status_line:
            raise RuntimeError(f"WebSocket 握手拒绝: {status_line}")

        pcm_bytes = _strip_wav_header(wav_bytes)
        if rec_mode == 1:
            # 腾讯云录音识别模式 (rec_mode=1) 严格要求只发送一个二进制数据包
            _ws_send_frame(sock, 0x2, pcm_bytes)
        else:
            slice_size = 1280
            for offset in range(0, len(pcm_bytes), slice_size):
                _ws_send_frame(sock, 0x2, pcm_bytes[offset : offset + slice_size])
                time.sleep(0.01)
        _ws_send_frame(sock, 0x1, b'{"type": "end"}')

        while True:
            opcode, payload = _ws_recv_frame(sock)
            if opcode == 0x8:  # close
                raise RuntimeError("WebSocket 未返回 final 结果即关闭")
            if opcode == 0x9:  # ping
                _ws_send_frame(sock, 0xA, payload)
                continue
            if opcode != 0x1:
                continue
            msg = json.loads(payload.decode("utf-8"))
            code = int(msg.get("code", 0))
            if code != 0:
                raise RuntimeError(f"SOE WS {code}: {msg.get('message', '')}")
            if str(msg.get("final", "0")) == "1":
                result = msg.get("result")
                if isinstance(result, dict):
                    return result
                return msg
    finally:
        try:
            _ws_send_frame(sock, 0x8, b"")
        except Exception:
            pass
        sock.close()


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
    若配置了 TENCENT_APP_ID，优先走与客户端一致的 WebSocket 接口（rec_mode=work_mode）；
    否则走云 API TransmitOralProcessWithInit。
    """
    if creds.app_id:
        return call_soe_websocket(
            creds=creds,
            wav_bytes=wav_bytes,
            ref_text=ref_text,
            eval_mode=eval_mode,
            text_mode=text_mode,
            score_coeff=score_coeff,
            rec_mode=work_mode,
        )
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
