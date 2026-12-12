"""音频预处理工具：格式标准化（16kHz/16bit/单声道 WAV）、音量统计与首尾静音裁剪。"""

from __future__ import annotations

import math
import shutil
import struct
import subprocess
import wave
from dataclasses import dataclass
from pathlib import Path
from typing import Tuple


TARGET_SAMPLE_RATE = 16000
TARGET_SAMPLE_WIDTH = 2
TARGET_CHANNELS = 1
FRAME_MS = 20


@dataclass(frozen=True)
class AudioMetrics:
    duration_ms: int
    peak_dbfs: float
    rms_dbfs: float
    noise_floor_dbfs: float
    speech_ms: int
    speech_ratio: float
    is_valid_speech: bool
    trimmed_start_ms: int
    trimmed_end_ms: int
    trimmed_duration_ms: int


def ensure_standard_wav(source_path: Path, cache_dir: Path) -> Path:
    """将常见录音文件（wav/m4a/mp3/aac）统一转换为 16kHz 16bit 单声道 PCM WAV。"""
    if source_path.suffix.lower() == ".wav" and _is_standard_wav(source_path):
        return source_path

    cache_dir.mkdir(parents=True, exist_ok=True)
    target_wav = cache_dir / f"{source_path.stem}_16k.wav"
    if target_wav.exists() and target_wav.stat().st_mtime >= source_path.stat().st_mtime:
        return target_wav

    afconvert = Path("/usr/bin/afconvert")
    if afconvert.exists():
        subprocess.run(
            [
                str(afconvert),
                "-f",
                "WAVE",
                "-d",
                "LEI16@16000",
                "-c",
                "1",
                str(source_path),
                str(target_wav),
            ],
            check=True,
            capture_output=True,
            text=True,
        )
        return target_wav

    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg:
        subprocess.run(
            [
                ffmpeg,
                "-y",
                "-i",
                str(source_path),
                "-ar",
                "16000",
                "-ac",
                "1",
                "-sample_fmt",
                "s16",
                str(target_wav),
            ],
            check=True,
            capture_output=True,
            text=True,
        )
        return target_wav

    raise RuntimeError(
        f"无法转换音频格式 {source_path.name}：未找到 /usr/bin/afconvert 或 ffmpeg，请直接提供 16kHz 16bit 单声道 WAV。"
    )


def _is_standard_wav(path: Path) -> bool:
    try:
        with wave.open(str(path), "rb") as wf:
            return (
                wf.getframerate() == TARGET_SAMPLE_RATE
                and wf.getsampwidth() == TARGET_SAMPLE_WIDTH
                and wf.getnchannels() == TARGET_CHANNELS
            )
    except wave.Error:
        return False


def read_wav_samples(wav_path: Path) -> Tuple[list[int], int]:
    """读取 16kHz 16bit 单声道 WAV 采样点。"""
    with wave.open(str(wav_path), "rb") as wf:
        if (
            wf.getframerate() != TARGET_SAMPLE_RATE
            or wf.getsampwidth() != TARGET_SAMPLE_WIDTH
            or wf.getnchannels() != TARGET_CHANNELS
        ):
            raise ValueError(f"{wav_path.name} 不是 16kHz/16bit/单声道 WAV")
        raw = wf.readframes(wf.getnframes())
    count = len(raw) // 2
    samples = list(struct.unpack(f"<{count}h", raw[: count * 2]))
    return samples, TARGET_SAMPLE_RATE


def write_wav_samples(wav_path: Path, samples: list[int], sample_rate: int = TARGET_SAMPLE_RATE) -> None:
    wav_path.parent.mkdir(parents=True, exist_ok=True)
    pcm = struct.pack(f"<{len(samples)}h", *samples)
    with wave.open(str(wav_path), "wb") as wf:
        wf.setnchannels(TARGET_CHANNELS)
        wf.setsampwidth(TARGET_SAMPLE_WIDTH)
        wf.setframerate(sample_rate)
        wf.writeframes(pcm)


def _dbfs(linear_amp: float) -> float:
    if linear_amp <= 1.0:
        return -90.3
    return 20.0 * math.log10(linear_amp / 32768.0)


def analyze_and_trim_wav(
    source_wav: Path,
    trimmed_wav_out: Path,
    min_peak_dbfs: float = -38.0,
    min_speech_ms: int = 120,
    trim_pad_ms: int = 180,
) -> AudioMetrics:
    """
    分析音频音量并裁剪首尾静音。
    如果整段为纯噪音或极弱语音，保留原始音频并标记 is_valid_speech=False。
    """
    samples, sample_rate = read_wav_samples(source_wav)
    total_samples = len(samples)
    duration_ms = int(round(total_samples * 1000 / sample_rate)) if total_samples else 0
    if total_samples == 0:
        write_wav_samples(trimmed_wav_out, [], sample_rate)
        return AudioMetrics(0, -90.3, -90.3, -90.3, 0, 0.0, False, 0, 0, 0)

    peak_amp = max(abs(s) for s in samples)
    peak_dbfs = _dbfs(float(peak_amp))
    mean_sq = sum(s * s for s in samples) / total_samples
    rms_dbfs = _dbfs(math.sqrt(mean_sq))

    frame_size = int(sample_rate * FRAME_MS / 1000)
    frame_dbfs: list[float] = []
    for start in range(0, total_samples, frame_size):
        chunk = samples[start : start + frame_size]
        if not chunk:
            continue
        rms = math.sqrt(sum(s * s for s in chunk) / len(chunk))
        frame_dbfs.append(_dbfs(rms))

    if not frame_dbfs:
        write_wav_samples(trimmed_wav_out, samples, sample_rate)
        return AudioMetrics(duration_ms, peak_dbfs, rms_dbfs, -90.3, 0, 0.0, False, 0, duration_ms, duration_ms)

    # 使用最低 20% 帧估算环境底噪，避免在安静房间阈值过高或在微噪环境漏切
    sorted_frames = sorted(frame_dbfs)
    floor_idx = max(0, int(len(sorted_frames) * 0.2) - 1)
    noise_floor = sorted_frames[floor_idx]
    speech_threshold = max(-45.0, min(-22.0, noise_floor + 10.0))

    active_indices = [idx for idx, val in enumerate(frame_dbfs) if val >= speech_threshold]
    speech_ms = len(active_indices) * FRAME_MS
    speech_ratio = (speech_ms / duration_ms) if duration_ms > 0 else 0.0
    is_valid_speech = peak_dbfs >= min_peak_dbfs and speech_ms >= min_speech_ms

    if not active_indices or not is_valid_speech:
        write_wav_samples(trimmed_wav_out, samples, sample_rate)
        return AudioMetrics(
            duration_ms=duration_ms,
            peak_dbfs=round(peak_dbfs, 2),
            rms_dbfs=round(rms_dbfs, 2),
            noise_floor_dbfs=round(noise_floor, 2),
            speech_ms=speech_ms,
            speech_ratio=round(speech_ratio, 3),
            is_valid_speech=is_valid_speech,
            trimmed_start_ms=0,
            trimmed_end_ms=duration_ms,
            trimmed_duration_ms=duration_ms,
        )

    pad_frames = max(1, int(round(trim_pad_ms / FRAME_MS)))
    start_frame = max(0, active_indices[0] - pad_frames)
    end_frame = min(len(frame_dbfs), active_indices[-1] + 1 + pad_frames)
    start_sample = start_frame * frame_size
    end_sample = min(total_samples, end_frame * frame_size)

    trimmed_samples = samples[start_sample:end_sample]
    write_wav_samples(trimmed_wav_out, trimmed_samples, sample_rate)

    trimmed_start_ms = int(round(start_sample * 1000 / sample_rate))
    trimmed_end_ms = int(round(end_sample * 1000 / sample_rate))
    return AudioMetrics(
        duration_ms=duration_ms,
        peak_dbfs=round(peak_dbfs, 2),
        rms_dbfs=round(rms_dbfs, 2),
        noise_floor_dbfs=round(noise_floor, 2),
        speech_ms=speech_ms,
        speech_ratio=round(speech_ratio, 3),
        is_valid_speech=is_valid_speech,
        trimmed_start_ms=trimmed_start_ms,
        trimmed_end_ms=trimmed_end_ms,
        trimmed_duration_ms=trimmed_end_ms - trimmed_start_ms,
    )
