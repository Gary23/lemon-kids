#!/usr/bin/env python3
"""
柠檬认字平板网页提词录音板。
功能：
1. 在平板浏览器展示大字提词、朗读指引与实时麦克风音量条；
2. 用 Web Audio API 直接录为标准 16kHz 16bit 单声道 WAV 保存至 audio/<case_id>.wav；
3. 自动检测 adb 并配置 adb reverse，或支持 --https 局域网无线访问（满足浏览器麦克风安全上下文）。
"""

from __future__ import annotations

import argparse
import json
import os
import socket
import ssl
import subprocess
import tempfile
import urllib.parse
import wave
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Dict, List, Optional

from audio_utils import analyze_and_trim_wav, ensure_standard_wav


BASE_DIR = Path(__file__).resolve().parent
CORE_CASE_IDS = ["G1-01", "G1-01b", "G1-13", "G1-10", "G3-01", "G3-08", "G4-01", "G5-01"]
ROUND2_CASE_IDS = [
    "G2-01", "G2-02", "G2-05",
    "G4-04", "G4-05", "G4-02",
    "G1-02", "G1-04", "G1-06", "G1-09", "G1-11", "G1-12",
    "G3-06", "G3-11",
]
ROUND3_CASE_IDS = [
    "G1-14", "G1-15", "G1-16", "G1-17", "G1-18", "G1-19",
    "G3-12", "G3-13",
    "G5-02", "G5-03", "G5-04", "G5-05", "G5-06",
]
ROUND4_CASE_IDS = [
    "G2-07", "G2-08", "G2-09", "G2-10",
    "G1-20", "G1-21", "G1-22",
]
ROUND5_CASE_IDS = [
    "G2-11", "G2-12", "G2-13", "G2-14",
    "G1-23", "G1-24",
]
SUPPORTED_EXTS = (".wav", ".m4a", ".mp3", ".aac", ".pcm")


def _find_audio_file(audio_dir: Path, case_id: str) -> Optional[Path]:
    for ext in SUPPORTED_EXTS:
        p = audio_dir / f"{case_id}{ext}"
        if p.exists():
            return p
    return None


def _get_lan_ip() -> str:
    try:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.connect(("8.8.8.8", 80))
        ip = sock.getsockname()[0]
        sock.close()
        return ip
    except Exception:
        return "127.0.0.1"


def _try_adb_reverse(port: int) -> List[str]:
    """若检测到已连接 USB/无线调试的 Android 设备，自动执行 adb reverse。"""
    reversed_devices: List[str] = []
    try:
        out = subprocess.check_output(["adb", "devices"], text=True, stderr=subprocess.DEVNULL, timeout=3)
    except Exception:
        return reversed_devices
    for line in out.splitlines()[1:]:
        parts = line.strip().split()
        if len(parts) >= 2 and parts[1] == "device":
            serial = parts[0]
            try:
                subprocess.run(
                    ["adb", "-s", serial, "reverse", f"tcp:{port}", f"tcp:{port}"],
                    check=True,
                    capture_output=True,
                    timeout=3,
                )
                reversed_devices.append(serial)
            except Exception:
                pass
    return reversed_devices


def _ensure_self_signed_cert(cert_dir: Path, lan_ip: str) -> tuple[Path, Path]:
    cert_dir.mkdir(parents=True, exist_ok=True)
    cert_file = cert_dir / "server.crt"
    key_file = cert_dir / "server.key"
    ext_file = cert_dir / "san.cnf"
    ext_file.write_text(
        "[req]\n"
        "distinguished_name=req_distinguished_name\n"
        "x509_extensions=v3_req\n"
        "prompt=no\n"
        "[req_distinguished_name]\n"
        "CN=lemon-kids-recorder\n"
        "[v3_req]\n"
        "subjectAltName=@alt_names\n"
        "[alt_names]\n"
        "DNS.1=localhost\n"
        "IP.1=127.0.0.1\n"
        f"IP.2={lan_ip}\n",
        encoding="utf-8",
    )
    subprocess.run(
        [
            "openssl",
            "req",
            "-x509",
            "-newkey",
            "rsa:2048",
            "-nodes",
            "-keyout",
            str(key_file),
            "-out",
            str(cert_file),
            "-days",
            "30",
            "-config",
            str(ext_file),
        ],
        check=True,
        capture_output=True,
    )
    return cert_file, key_file


HTML_PAGE = r"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
  <title>柠檬认字 · 平板提词录音板</title>
  <style>
    :root {
      --bg: #f6faf4;
      --card: #ffffff;
      --ink: #1f2e24;
      --muted: #617367;
      --leaf: #3a9c5a;
      --leaf-light: #e7f6ec;
      --coral: #e45d4f;
      --coral-light: #fdeceb;
      --sky: #2f89c5;
      --sky-light: #eaf4fc;
      --line: #dbe6dd;
    }
    * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
    body {
      margin: 0; font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei", sans-serif;
      background: var(--bg); color: var(--ink);
    }
    .wrap { max-width: 820px; margin: 0 auto; padding: 16px 18px 36px; }
    .topbar {
      display: flex; flex-wrap: wrap; gap: 10px; align-items: center; justify-content: space-between;
      margin-bottom: 14px;
    }
    .title { font-size: 20px; font-weight: 700; }
    .mode-switch {
      display: inline-flex; flex-wrap: wrap; gap: 4px; background: #e6efe8; border-radius: 16px; padding: 4px;
    }
    .mode-btn {
      border: 0; background: transparent; padding: 7px 12px; border-radius: 12px;
      font-size: 13px; font-weight: 600; color: var(--muted); cursor: pointer;
    }
    .mode-btn.active { background: var(--card); color: var(--leaf); box-shadow: 0 1px 4px rgba(0,0,0,.08); }
    .custom-bar {
      display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-bottom: 12px;
      background: var(--card); border: 1px solid var(--line); border-radius: 16px; padding: 10px 14px;
    }
    .custom-bar input, .custom-bar select {
      border: 1px solid var(--line); border-radius: 10px; padding: 8px 10px; font-size: 15px;
      background: #fbfdfb; color: var(--ink);
    }
    .custom-bar input[type="text"] { flex: 1; min-width: 150px; }
    .btn-add {
      border: 0; border-radius: 10px; padding: 9px 14px; font-size: 14px; font-weight: 700;
      background: var(--leaf); color: #fff; cursor: pointer;
    }
    .auto-next {
      display: inline-flex; align-items: center; gap: 6px; font-size: 13px; color: var(--muted);
      cursor: pointer; user-select: none;
    }
    .card {
      background: var(--card); border: 1px solid var(--line); border-radius: 22px;
      padding: 20px 22px; box-shadow: 0 6px 20px rgba(31,46,36,.05);
    }
    .progress-row {
      display: flex; flex-wrap: wrap; gap: 10px; align-items: center; justify-content: space-between;
      margin-bottom: 12px;
    }
    .badge {
      display: inline-flex; align-items: center; gap: 6px; padding: 6px 12px;
      border-radius: 999px; font-size: 13px; font-weight: 700;
      background: var(--sky-light); color: var(--sky);
    }
    .badge.done { background: var(--leaf-light); color: var(--leaf); }
    .select-case {
      padding: 8px 12px; border-radius: 12px; border: 1px solid var(--line);
      font-size: 14px; background: #fbfdfb; color: var(--ink); max-width: 100%;
    }
    .target-box {
      text-align: center; background: #f9fcf9; border: 2px dashed var(--line);
      border-radius: 18px; padding: 24px 16px; margin: 12px 0 14px;
    }
    .target-type { font-size: 13px; color: var(--muted); margin-bottom: 8px; }
    .target-text {
      font-size: clamp(38px, 7vw, 68px); font-weight: 800; letter-spacing: 2px;
      line-height: 1.25; color: var(--ink); word-break: break-word;
    }
    .guide-box {
      background: #fff9ec; border: 1px solid #f4dfb1; border-radius: 14px;
      padding: 12px 14px; font-size: 16px; line-height: 1.5; color: #5f4510;
    }
    .meter-wrap { margin: 16px 0 10px; }
    .meter-label { display: flex; justify-content: space-between; font-size: 13px; color: var(--muted); margin-bottom: 6px; }
    .meter-track { width: 100%; height: 14px; background: #e8efe9; border-radius: 999px; overflow: hidden; }
    .meter-fill { width: 0%; height: 100%; background: linear-gradient(90deg, #4db870, #f5a623); transition: width 40ms linear; }
    .status-msg {
      min-height: 24px; text-align: center; font-size: 15px; font-weight: 600;
      margin: 10px 0; color: var(--muted);
    }
    .status-msg.err { color: var(--coral); }
    .status-msg.ok { color: var(--leaf); }
    .actions { display: grid; grid-template-columns: 1fr; gap: 12px; margin-top: 10px; }
    .btn-primary {
      border: 0; border-radius: 18px; padding: 18px 20px; font-size: 20px; font-weight: 800;
      color: #fff; background: var(--sky); cursor: pointer;
    }
    .btn-primary.recording { background: var(--coral); animation: pulse 1.2s infinite; }
    .btn-primary:disabled { opacity: .55; cursor: not-allowed; animation: none; }
    @keyframes pulse {
      0%,100% { box-shadow: 0 0 0 0 rgba(228,93,79,.35); }
      50% { box-shadow: 0 0 0 12px rgba(228,93,79,0); }
    }
    .nav-row {
      display: grid; grid-template-columns: 1fr 1fr 1fr; gap: 10px; margin-top: 12px;
    }
    .btn-sec {
      border: 1px solid var(--line); background: #fff; border-radius: 14px;
      padding: 13px 10px; font-size: 15px; font-weight: 700; color: var(--ink); cursor: pointer;
    }
    .btn-sec.danger { color: var(--coral); border-color: #f3c6c1; background: var(--coral-light); }
    .btn-sec:disabled { opacity: .45; cursor: not-allowed; }
    .playback { margin-top: 14px; display: none; align-items: center; gap: 10px; }
    .playback.show { display: flex; flex-wrap: wrap; }
    audio { flex: 1; min-width: 220px; height: 42px; }
    .tips {
      margin-top: 14px; font-size: 13px; color: var(--muted); line-height: 1.6;
      background: #f1f6f2; padding: 12px 14px; border-radius: 12px;
    }
  </style>
</head>
<body>
<div class="wrap">
  <div class="topbar">
    <div class="title">🍋 柠檬认字 · 平板提词录音板</div>
    <div class="mode-switch">
      <button id="btnRound5" class="mode-btn active" onclick="setMode('round5')">第五轮词级补读 (6条)</button>
      <button id="btnRound4" class="mode-btn" onclick="setMode('round4')">第四轮验证 (7条)</button>
      <button id="btnRound3" class="mode-btn" onclick="setMode('round3')">第三轮新样本 (13条)</button>
      <button id="btnRound2" class="mode-btn" onclick="setMode('round2')">第二轮补测 (14条)</button>
      <button id="btnCore" class="mode-btn" onclick="setMode('core')">核心 8 条</button>
      <button id="btnCustom" class="mode-btn" onclick="setMode('custom')">自选难字 (0)</button>
      <button id="btnAll" class="mode-btn" onclick="setMode('all')">全部 66+</button>
    </div>
  </div>

  <div class="custom-bar" style="background:#fffdf2;border-color:#ead9a7;">
    <span style="font-size:13px;font-weight:700;color:#7a4e00;">🔊 复听校准 G1-12（核实“气”实际读音）：</span>
    <audio controls src="/api/audio?id=G1-12" style="height:36px;max-width:340px;"></audio>
  </div>

  <div class="custom-bar">
    <span style="font-size:13px;font-weight:700;color:var(--ink);">➕ 随手加测自家难字：</span>
    <select id="customType">
      <option value="character">单字</option>
      <option value="word">词语</option>
      <option value="sentence">句子</option>
    </select>
    <input id="customText" type="text" placeholder="输入平时易标红的字/词/句（如：桂）" />
    <button class="btn-add" onclick="addCustomCase()">加入并录制</button>
    <label class="auto-next"><input id="autoNextChk" type="checkbox" checked /> 保存后自动跳下一条</label>
  </div>

  <div class="card">
    <div class="progress-row">
      <div style="display:flex;gap:8px;align-items:center;flex-wrap:wrap;">
        <span id="groupBadge" class="badge">G1</span>
        <span id="recordedBadge" class="badge">未录制</span>
        <span id="progressText" style="font-size:14px;font-weight:700;color:#4f6155;">0 / 8 已录</span>
      </div>
      <select id="caseSelect" class="select-case" onchange="jumpToSelected()"></select>
    </div>

    <div class="target-box">
      <div id="targetType" class="target-type">单字</div>
      <div id="targetText" class="target-text">加载中…</div>
    </div>

    <div id="guideBox" class="guide-box">加载朗读指引中…</div>

    <div class="meter-wrap">
      <div class="meter-label">
        <span>麦克风实时音量</span>
        <span id="timerText">0.0 秒</span>
      </div>
      <div class="meter-track"><div id="meterFill" class="meter-fill"></div></div>
    </div>

    <div id="statusMsg" class="status-msg">点击下方按钮开始录制本条音频</div>

    <div class="actions">
      <button id="recordBtn" class="btn-primary" onclick="toggleRecord()">🎙️ 开始录音</button>
    </div>

    <div id="playbackBox" class="playback">
      <audio id="audioPlayer" controls></audio>
      <button class="btn-sec danger" onclick="deleteCurrent()">🗑️ 删除重录</button>
    </div>

    <div class="nav-row">
      <button id="prevBtn" class="btn-sec" onclick="move(-1)">⬅️ 上一条</button>
      <button id="nextUnrecBtn" class="btn-sec" onclick="jumpNextUnrecorded()">⏭️ 下条未录</button>
      <button id="nextBtn" class="btn-sec" onclick="move(1)">下一条 ➡️</button>
    </div>
  </div>

  <div class="tips">
    <strong>使用小贴士：</strong><br/>
    1. 请尽量保持孩子平时拿平板的距离和音量自然朗读（<code>G1-13</code> 按指引前后留 2 秒安静再停）。<br/>
    2. 点【结束并保存】后会自动上传并存成电脑里对应的 <code>audio/用例ID.wav</code>，可直接点击试听。<br/>
    3. 全部录完后，回到电脑终端运行 <code>python3 tools/reading-eval-benchmark/run_benchmark.py</code> 即可出评分对比报告。
  </div>
</div>

<script>
const GROUP_LABELS = {
  G1: 'G1 · 正常读对（正样本）',
  G2: 'G2 · 异调测试（故意读错声调）',
  G3: 'G3 · 错字拦截（故意读成别的字）',
  G4: 'G4 · 句子完整性（漏实义/弱虚词）',
  G5: 'G5 · 无效音频（底噪/截断）',
  CUSTOM: 'CUSTOM · 孩子常错难字实测'
};
const TYPE_LABELS = { character: '单字', word: '词语', sentence: '句子' };

let allCases = [];
let coreIds = [];
let round2Ids = [];
let round3Ids = [];
let round4Ids = [];
let round5Ids = [];
let viewMode = 'round5';
let filteredCases = [];
let currentIndex = 0;

let isRecording = false;
let mediaStream = null;
let audioCtx = null;
let sourceNode = null;
let processorNode = null;
let pcmChunks = [];
let inputSampleRate = 48000;
let startTs = 0;
let timerHandle = null;

async function fetchCases(keepCaseId = null) {
  const res = await fetch('/api/cases');
  const data = await res.json();
  allCases = data.cases;
  coreIds = data.core_ids;
  round2Ids = data.round2_ids || [];
  round3Ids = data.round3_ids || [];
  round4Ids = data.round4_ids || [];
  round5Ids = data.round5_ids || [];
  const customCount = allCases.filter(c => c.group === 'CUSTOM').length;
  document.getElementById('btnCustom').textContent = `自选难字 (${customCount})`;
  applyFilter(keepCaseId);
}

function setMode(mode) {
  if (isRecording) return;
  viewMode = mode;
  document.getElementById('btnRound5').classList.toggle('active', mode === 'round5');
  document.getElementById('btnRound4').classList.toggle('active', mode === 'round4');
  document.getElementById('btnRound3').classList.toggle('active', mode === 'round3');
  document.getElementById('btnRound2').classList.toggle('active', mode === 'round2');
  document.getElementById('btnCore').classList.toggle('active', mode === 'core');
  document.getElementById('btnCustom').classList.toggle('active', mode === 'custom');
  document.getElementById('btnAll').classList.toggle('active', mode === 'all');
  const curId = filteredCases[currentIndex]?.id || null;
  applyFilter(curId);
}

function applyFilter(keepCaseId = null) {
  if (viewMode === 'round5') {
    filteredCases = round5Ids.map(id => allCases.find(c => c.id === id)).filter(Boolean);
  } else if (viewMode === 'round4') {
    filteredCases = round4Ids.map(id => allCases.find(c => c.id === id)).filter(Boolean);
  } else if (viewMode === 'round3') {
    filteredCases = round3Ids.map(id => allCases.find(c => c.id === id)).filter(Boolean);
  } else if (viewMode === 'round2') {
    filteredCases = round2Ids.map(id => allCases.find(c => c.id === id)).filter(Boolean);
  } else if (viewMode === 'core') {
    filteredCases = coreIds.map(id => allCases.find(c => c.id === id)).filter(Boolean);
  } else if (viewMode === 'custom') {
    filteredCases = allCases.filter(c => c.group === 'CUSTOM');
  } else {
    filteredCases = allCases.slice();
  }
  let idx = keepCaseId ? filteredCases.findIndex(c => c.id === keepCaseId) : -1;
  if (idx < 0) {
    idx = filteredCases.findIndex(c => !c.recorded);
    if (idx < 0) idx = 0;
  }
  currentIndex = idx;
  renderSelect();
  renderCurrent();
}

function renderSelect() {
  const sel = document.getElementById('caseSelect');
  sel.innerHTML = '';
  filteredCases.forEach((c, i) => {
    const opt = document.createElement('option');
    opt.value = i;
    opt.textContent = `${c.recorded ? '✅' : '⬜'} ${c.id} · ${c.targetText}`;
    if (i === currentIndex) opt.selected = true;
    sel.appendChild(opt);
  });
  const doneCount = filteredCases.filter(c => c.recorded).length;
  document.getElementById('progressText').textContent = `${doneCount} / ${filteredCases.length} 已录`;
}

function renderCurrent() {
  const c = filteredCases[currentIndex];
  const pb = document.getElementById('playbackBox');
  const player = document.getElementById('audioPlayer');
  if (!c) {
    document.getElementById('groupBadge').textContent = viewMode === 'custom' ? 'CUSTOM' : '空';
    document.getElementById('recordedBadge').textContent = '暂无用例';
    document.getElementById('targetType').textContent = '提示';
    document.getElementById('targetText').textContent = '暂无内容';
    document.getElementById('guideBox').textContent = '请在上方输入框添加孩子平时易标红的字、词或句子。';
    player.removeAttribute('src');
    pb.classList.remove('show');
    document.getElementById('recordBtn').disabled = true;
    return;
  }
  document.getElementById('recordBtn').disabled = false;
  document.getElementById('caseSelect').selectedIndex = currentIndex;
  document.getElementById('groupBadge').textContent = GROUP_LABELS[c.group] || c.group;
  const recBadge = document.getElementById('recordedBadge');
  recBadge.textContent = c.recorded ? `✅ 已保存 (${c.duration_ms || '?'}ms)` : '未录制';
  recBadge.classList.toggle('done', !!c.recorded);

  const typeLabel = TYPE_LABELS[c.targetType] || c.targetType;
  document.getElementById('targetType').textContent =
    c.isConcatReadOnly ? `${typeLabel} · 现网三连读对照（请连读 3 遍）` : typeLabel;
  document.getElementById('targetText').textContent = c.baselineRefText || c.targetText;
  document.getElementById('guideBox').textContent = `朗读指引：${c.recordingGuide}`;

  if (c.recorded) {
    player.src = `/api/audio?id=${encodeURIComponent(c.id)}&t=${Date.now()}`;
    pb.classList.add('show');
  } else {
    player.removeAttribute('src');
    pb.classList.remove('show');
  }
  document.getElementById('prevBtn').disabled = currentIndex <= 0 || isRecording;
  document.getElementById('nextBtn').disabled = currentIndex >= filteredCases.length - 1 || isRecording;
  setStatus(c.recorded ? '本条已录制，可试听或直接跳到下一条' : '点击下方按钮开始录制本条音频', '');
}

function setStatus(text, kind) {
  const el = document.getElementById('statusMsg');
  el.textContent = text;
  el.className = 'status-msg' + (kind ? ` ${kind}` : '');
}

function jumpToSelected() {
  if (isRecording) return;
  currentIndex = parseInt(document.getElementById('caseSelect').value, 10) || 0;
  renderCurrent();
}

function move(delta) {
  if (isRecording) return;
  const next = currentIndex + delta;
  if (next >= 0 && next < filteredCases.length) {
    currentIndex = next;
    renderCurrent();
  }
}

function jumpNextUnrecorded() {
  if (isRecording) return;
  const after = filteredCases.findIndex((c, i) => i > currentIndex && !c.recorded);
  const anyIdx = after >= 0 ? after : filteredCases.findIndex(c => !c.recorded);
  if (anyIdx >= 0) {
    currentIndex = anyIdx;
    renderCurrent();
  } else {
    setStatus('当前列表全部用例都已录制完成！', 'ok');
  }
}

async function toggleRecord() {
  if (!isRecording) {
    await startRecording();
  } else {
    await stopAndUpload();
  }
}

async function startRecording() {
  if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
    setStatus('当前浏览器不允许访问麦克风：请确认使用 localhost 或 https 访问本页面。', 'err');
    return;
  }
  try {
    mediaStream = await navigator.mediaDevices.getUserMedia({
      audio: {
        channelCount: 1,
        echoCancellation: false,
        noiseSuppression: false,
        autoGainControl: false
      }
    });
  } catch (err) {
    setStatus(`麦克风权限获取失败：${err.message || err}`, 'err');
    return;
  }

  audioCtx = new (window.AudioContext || window.webkitAudioContext)();
  if (audioCtx.state === 'suspended') await audioCtx.resume();
  inputSampleRate = audioCtx.sampleRate || 48000;
  sourceNode = audioCtx.createMediaStreamSource(mediaStream);
  processorNode = audioCtx.createScriptProcessor(2048, 1, 1);
  pcmChunks = [];

  processorNode.onaudioprocess = (ev) => {
    if (!isRecording) return;
    const ch = ev.inputBuffer.getChannelData(0);
    pcmChunks.push(new Float32Array(ch));
    let sum = 0;
    for (let i = 0; i < ch.length; i++) sum += ch[i] * ch[i];
    const rms = Math.sqrt(sum / ch.length);
    const pct = Math.min(100, Math.round(rms * 380));
    document.getElementById('meterFill').style.width = `${pct}%`;
  };

  sourceNode.connect(processorNode);
  processorNode.connect(audioCtx.destination);

  isRecording = true;
  startTs = performance.now();
  const btn = document.getElementById('recordBtn');
  btn.textContent = '⏹️ 结束并保存';
  btn.classList.add('recording');
  document.getElementById('prevBtn').disabled = true;
  document.getElementById('nextBtn').disabled = true;
  setStatus('正在录音，请对着平板自然朗读…', '');
  timerHandle = setInterval(() => {
    const sec = ((performance.now() - startTs) / 1000).toFixed(1);
    document.getElementById('timerText').textContent = `${sec} 秒`;
  }, 100);
}

function downsampleTo16kWav(chunks, srcRate) {
  let totalLen = 0;
  for (const c of chunks) totalLen += c.length;
  const merged = new Float32Array(totalLen);
  let offset = 0;
  for (const c of chunks) { merged.set(c, offset); offset += c.length; }

  const dstRate = 16000;
  let outSamples;
  if (srcRate === dstRate) {
    outSamples = merged;
  } else {
    const ratio = srcRate / dstRate;
    const outLen = Math.max(1, Math.floor(merged.length / ratio));
    outSamples = new Float32Array(outLen);
    for (let i = 0; i < outLen; i++) {
      const pos = i * ratio;
      const idx = Math.floor(pos);
      const frac = pos - idx;
      const s0 = merged[idx] || 0;
      const s1 = merged[Math.min(merged.length - 1, idx + 1)] || 0;
      outSamples[i] = s0 + (s1 - s0) * frac;
    }
  }

  const buffer = new ArrayBuffer(44 + outSamples.length * 2);
  const view = new DataView(buffer);
  const writeStr = (off, s) => { for (let i = 0; i < s.length; i++) view.setUint8(off + i, s.charCodeAt(i)); };
  writeStr(0, 'RIFF');
  view.setUint32(4, 36 + outSamples.length * 2, true);
  writeStr(8, 'WAVE');
  writeStr(12, 'fmt ');
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true);
  view.setUint16(22, 1, true);
  view.setUint32(24, dstRate, true);
  view.setUint32(28, dstRate * 2, true);
  view.setUint16(32, 2, true);
  view.setUint16(34, 16, true);
  writeStr(36, 'data');
  view.setUint32(40, outSamples.length * 2, true);
  let pos = 44;
  for (let i = 0; i < outSamples.length; i++) {
    const clamped = Math.max(-1, Math.min(1, outSamples[i]));
    view.setInt16(pos, clamped < 0 ? clamped * 0x8000 : clamped * 0x7fff, true);
    pos += 2;
  }
  return new Blob([buffer], { type: 'audio/wav' });
}

async function stopAndUpload() {
  isRecording = false;
  clearInterval(timerHandle);
  document.getElementById('meterFill').style.width = '0%';
  try { processorNode && processorNode.disconnect(); } catch (_) {}
  try { sourceNode && sourceNode.disconnect(); } catch (_) {}
  try { mediaStream && mediaStream.getTracks().forEach(t => t.stop()); } catch (_) {}
  try { audioCtx && await audioCtx.close(); } catch (_) {}

  const btn = document.getElementById('recordBtn');
  btn.disabled = true;
  btn.classList.remove('recording');
  btn.textContent = '⏳ 正在上传保存…';

  const cur = filteredCases[currentIndex];
  const wavBlob = downsampleTo16kWav(pcmChunks, inputSampleRate);
  try {
    const resp = await fetch(`/api/upload?id=${encodeURIComponent(cur.id)}`, {
      method: 'POST',
      headers: { 'Content-Type': 'audio/wav' },
      body: wavBlob
    });
    const result = await resp.json();
    if (!resp.ok) throw new Error(result.error || '上传失败');
    await fetchCases(cur.id);
    const tip = (!result.is_valid_speech && cur.group !== 'G5')
      ? '⚠️ 已保存，但声音偏小或过短，如非刻意录静音建议重录'
      : `✅ 已保存 ${cur.id}.wav（${result.duration_ms}ms，峰值 ${result.peak_dbfs}dB）`;
    const isGood = result.is_valid_speech || cur.group === 'G5';
    setStatus(tip, isGood ? 'ok' : 'err');
    if (isGood && document.getElementById('autoNextChk').checked) {
      setTimeout(() => {
        if (isRecording) return;
        const after = filteredCases.findIndex((c, i) => i > currentIndex && !c.recorded);
        if (after >= 0) {
          currentIndex = after;
          renderCurrent();
        }
      }, 700);
    }
  } catch (err) {
    setStatus(`保存失败：${err.message || err}`, 'err');
  } finally {
    btn.disabled = false;
    btn.textContent = '🎙️ 重新录制本条';
    document.getElementById('timerText').textContent = '0.0 秒';
    document.getElementById('prevBtn').disabled = currentIndex <= 0;
    document.getElementById('nextBtn').disabled = currentIndex >= filteredCases.length - 1;
  }
}

async function addCustomCase() {
  if (isRecording) return;
  const textEl = document.getElementById('customText');
  const typeEl = document.getElementById('customType');
  const text = (textEl.value || '').trim();
  if (!text) {
    setStatus('请先输入要加测的汉字、词语或句子', 'err');
    return;
  }
  const resp = await fetch('/api/custom_cases', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ targetType: typeEl.value, targetText: text })
  });
  const data = await resp.json();
  if (!resp.ok) {
    setStatus(data.error || '添加失败', 'err');
    return;
  }
  textEl.value = '';
  viewMode = 'custom';
  document.getElementById('btnRound3').classList.remove('active');
  document.getElementById('btnRound2').classList.remove('active');
  document.getElementById('btnCore').classList.remove('active');
  document.getElementById('btnCustom').classList.add('active');
  document.getElementById('btnAll').classList.remove('active');
  await fetchCases(data.case.id);
  setStatus(`已添加自定义难字 ${data.case.id}，直接点击下方开始录音即可`, 'ok');
}

async function deleteCurrent() {
  const cur = filteredCases[currentIndex];
  if (!cur || !cur.recorded) return;
  await fetch(`/api/audio?id=${encodeURIComponent(cur.id)}`, { method: 'DELETE' });
  await fetchCases(cur.id);
  setStatus(`已删除 ${cur.id}，可以重新录制`, '');
}

fetchCases();
</script>
</body>
</html>
"""


def make_handler(cases_path: Path, audio_dir: Path, cache_dir: Path):
    base_cases_data = json.loads(cases_path.read_text(encoding="utf-8"))
    custom_cases_path = cases_path.parent / "custom_cases.json"

    def _load_all_cases() -> List[Dict[str, Any]]:
        merged = list(base_cases_data["cases"])
        if custom_cases_path.exists():
            try:
                cdata = json.loads(custom_cases_path.read_text(encoding="utf-8"))
                if isinstance(cdata.get("cases"), list):
                    merged.extend(cdata["cases"])
            except Exception:
                pass
        return merged

    def _find_case(case_id: str) -> Optional[Dict[str, Any]]:
        for c in _load_all_cases():
            if c["id"] == case_id:
                return c
        return None

    class RecorderHandler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:
            return

        def _send_json(self, status: int, payload: Any) -> None:
            body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self) -> None:
            parsed = urllib.parse.urlparse(self.path)
            if parsed.path == "/":
                body = HTML_PAGE.encode("utf-8")
                self.send_response(HTTPStatus.OK)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)
                return

            if parsed.path == "/api/cases":
                enriched: List[Dict[str, Any]] = []
                for c in _load_all_cases():
                    item = dict(c)
                    af = _find_audio_file(audio_dir, c["id"])
                    if af is not None:
                        item["recorded"] = True
                        item["audioFile"] = af.name
                        try:
                            std = ensure_standard_wav(af, cache_dir)
                            with wave.open(str(std), "rb") as wf:
                                item["duration_ms"] = int(round(wf.getnframes() * 1000 / wf.getframerate()))
                        except Exception:
                            pass
                    else:
                        item["recorded"] = False
                    enriched.append(item)
                self._send_json(
                    HTTPStatus.OK,
                    {
                        "cases": enriched,
                        "core_ids": CORE_CASE_IDS,
                        "round2_ids": ROUND2_CASE_IDS,
                        "round3_ids": ROUND3_CASE_IDS,
                        "round4_ids": ROUND4_CASE_IDS,
                        "round5_ids": ROUND5_CASE_IDS,
                    },
                )
                return

            if parsed.path == "/api/audio":
                qs = urllib.parse.parse_qs(parsed.query)
                case_id = (qs.get("id") or [""])[0]
                if not _find_case(case_id):
                    self._send_json(HTTPStatus.NOT_FOUND, {"error": "无效用例 ID"})
                    return
                af = _find_audio_file(audio_dir, case_id)
                if af is None:
                    self._send_json(HTTPStatus.NOT_FOUND, {"error": "尚未录制该条音频"})
                    return
                std = ensure_standard_wav(af, cache_dir)
                data = std.read_bytes()
                self.send_response(HTTPStatus.OK)
                self.send_header("Content-Type", "audio/wav")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return

            self._send_json(HTTPStatus.NOT_FOUND, {"error": "Not found"})

        def do_POST(self) -> None:
            parsed = urllib.parse.urlparse(self.path)
            if parsed.path == "/api/custom_cases":
                length = int(self.headers.get("Content-Length") or "0")
                if length <= 0 or length > 64 * 1024:
                    self._send_json(HTTPStatus.BAD_REQUEST, {"error": "请求内容无效"})
                    return
                try:
                    req_body = json.loads(self.rfile.read(length).decode("utf-8"))
                except Exception:
                    self._send_json(HTTPStatus.BAD_REQUEST, {"error": "JSON 格式错误"})
                    return
                target_type = str(req_body.get("targetType") or "character").strip()
                target_text = str(req_body.get("targetText") or "").strip()
                if target_type not in ("character", "word", "sentence") or not target_text:
                    self._send_json(HTTPStatus.BAD_REQUEST, {"error": "请输入有效的字/词/句和类型"})
                    return
                existing_custom: List[Dict[str, Any]] = []
                if custom_cases_path.exists():
                    try:
                        existing_custom = json.loads(custom_cases_path.read_text(encoding="utf-8")).get("cases", [])
                    except Exception:
                        existing_custom = []
                used_nums = {
                    int(c["id"].split("-")[1])
                    for c in existing_custom
                    if isinstance(c.get("id"), str) and c["id"].startswith("CUSTOM-") and c["id"].split("-")[1].isdigit()
                }
                next_num = 1
                while next_num in used_nums:
                    next_num += 1
                new_case = {
                    "id": f"CUSTOM-{next_num:02d}",
                    "group": "CUSTOM",
                    "targetType": target_type,
                    "targetText": target_text,
                    "baselineRefText": target_text,
                    "isConcatReadOnly": False,
                    "recordingGuide": f"孩子按平时自然语速正常朗读 1 遍「{target_text}」。",
                    "focus": "家长自选高频难点字词句实测。",
                    "expected": {"strictTonePass": True, "laxTonePass": True},
                }
                existing_custom.append(new_case)
                custom_cases_path.write_text(
                    json.dumps({"cases": existing_custom}, ensure_ascii=False, indent=2),
                    encoding="utf-8",
                )
                self._send_json(HTTPStatus.OK, {"case": new_case})
                return

            if parsed.path != "/api/upload":
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "Not found"})
                return
            qs = urllib.parse.parse_qs(parsed.query)
            case_id = (qs.get("id") or [""])[0]
            if not _find_case(case_id):
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "无效用例 ID"})
                return

            length = int(self.headers.get("Content-Length") or "0")
            if length <= 44 or length > 10 * 1024 * 1024:
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "音频数据大小异常"})
                return
            raw = self.rfile.read(length)
            audio_dir.mkdir(parents=True, exist_ok=True)
            target_wav = audio_dir / f"{case_id}.wav"

            # 先写临时文件再标准化为 16kHz 16bit 单声道 WAV（保存未裁剪原声，确保 S0 基线准确）
            with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as tmp:
                tmp.write(raw)
                tmp_path = Path(tmp.name)
            std_wav = None
            try:
                std_wav = ensure_standard_wav(tmp_path, cache_dir)
                target_wav.write_bytes(std_wav.read_bytes())
                # 清理同 ID 的其他格式旧录音（如 .m4a），防止后续匹配冲突
                for ext in SUPPORTED_EXTS:
                    if ext != ".wav":
                        old = audio_dir / f"{case_id}{ext}"
                        if old.exists():
                            old.unlink()
                with tempfile.NamedTemporaryFile(suffix=".wav", delete=True) as tmp_trim:
                    metrics = analyze_and_trim_wav(target_wav, Path(tmp_trim.name))
            finally:
                if std_wav is not None and std_wav != tmp_path and std_wav.exists():
                    std_wav.unlink()
                if tmp_path.exists():
                    tmp_path.unlink()

            self._send_json(
                HTTPStatus.OK,
                {
                    "id": case_id,
                    "file": target_wav.name,
                    "duration_ms": metrics.duration_ms,
                    "peak_dbfs": metrics.peak_dbfs,
                    "is_valid_speech": metrics.is_valid_speech,
                },
            )

        def do_DELETE(self) -> None:
            parsed = urllib.parse.urlparse(self.path)
            if parsed.path != "/api/audio":
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "Not found"})
                return
            qs = urllib.parse.parse_qs(parsed.query)
            case_id = (qs.get("id") or [""])[0]
            if not _find_case(case_id):
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "无效用例 ID"})
                return
            for ext in SUPPORTED_EXTS:
                p = audio_dir / f"{case_id}{ext}"
                if p.exists():
                    p.unlink()
            self._send_json(HTTPStatus.OK, {"deleted": case_id})

    return RecorderHandler


def main() -> int:
    parser = argparse.ArgumentParser(description="柠檬认字平板网页提词录音板")
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--https", action="store_true", help="启用自签名 HTTPS，支持平板不插线无线录音")
    args = parser.parse_args()

    cases_path = BASE_DIR / "cases.json"
    audio_dir = BASE_DIR / "audio"
    cache_dir = BASE_DIR / ".cache_wav"
    audio_dir.mkdir(parents=True, exist_ok=True)

    server = ThreadingHTTPServer((args.host, args.port), make_handler(cases_path, audio_dir, cache_dir))
    lan_ip = _get_lan_ip()

    if args.https:
        cert_file, key_file = _ensure_self_signed_cert(BASE_DIR / ".cache_cert", lan_ip)
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(certfile=str(cert_file), keyfile=str(key_file))
        server.socket = ctx.wrap_socket(server.socket, server_side=True)
        print("🍋 平板网页提词录音板已启动（HTTPS 无线模式）")
        print(f"👉 平板浏览器直接访问: https://{lan_ip}:{args.port}")
        print("   （首次打开会提示证书风险，点“高级 → 继续前往”即可授权麦克风）")
    else:
        devices = _try_adb_reverse(args.port)
        print("🍋 平板网页提词录音板已启动（HTTP 模式）")
        if devices:
            print(f"✅ 已检测到 ADB 设备 {devices} 并自动执行 adb reverse tcp:{args.port} tcp:{args.port}")
            print(f"👉 平板浏览器直接访问: http://localhost:{args.port}")
        else:
            print("⚠️ 未检测到已连接的 ADB 设备：")
            print(f"   - 若平板用数据线连电脑：连接后重启本脚本，或在平板访问 http://localhost:{args.port}")
            print(f"   - 若不想插线：请改用无线模式重启：python3 tools/reading-eval-benchmark/record_server.py --https")
        print(f"   （本机电脑调试也可直接访问: http://localhost:{args.port}）")

    print("按 Ctrl+C 停止服务。")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n已停止录音板服务。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
