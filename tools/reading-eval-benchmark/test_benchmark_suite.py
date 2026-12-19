"""盲测工具套件自测：音频裁剪、TC3签名、SOE规则对齐、双口径拼音比对及 cases.json 校验。"""

from __future__ import annotations

import json
import math
import subprocess
import sys
import tempfile
import threading
import unittest
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

SUITE_DIR = Path(__file__).resolve().parent
if str(SUITE_DIR) not in sys.path:
    sys.path.insert(0, str(SUITE_DIR))

from audio_utils import analyze_and_trim_wav, write_wav_samples
from evaluator_rules import (
    build_pinyin_eval_ref_text,
    build_tencent_word_list_ref_text,
    evaluate_option_c_decision,
    evaluate_pinyin_alignment,
    evaluate_soe_response,
    normalize_pinyin_token,
    pinyin_for_text,
)
from llm_audio_client import _normalize_blind_payload
from record_server import (
    CORE_CASE_IDS,
    ROUND2_CASE_IDS,
    ROUND3_CASE_IDS,
    ROUND4_CASE_IDS,
    ROUND5_CASE_IDS,
    make_handler,
)
from run_benchmark import summarize_results
from tencent_clients import TencentCredentials, _strip_wav_header, build_soe_websocket_url, build_tc3_headers


def _sine_wave(freq_hz: float, duration_ms: int, amplitude: int, sample_rate: int = 16000) -> list[int]:
    count = int(sample_rate * duration_ms / 1000)
    return [
        int(amplitude * math.sin(2.0 * math.pi * freq_hz * i / sample_rate))
        for i in range(count)
    ]


class BenchmarkSuiteTests(unittest.TestCase):
    def test_cases_json_schema_and_counts(self) -> None:
        data = json.loads((SUITE_DIR / "cases.json").read_text(encoding="utf-8"))
        cases = data["cases"]
        self.assertEqual(66, len(cases))
        ids = [c["id"] for c in cases]
        self.assertEqual(len(ids), len(set(ids)))
        for c in cases:
            self.assertIn(c["group"], {"G1", "G2", "G3", "G4", "G5"})
            self.assertIn(c["targetType"], {"character", "word", "sentence"})
            self.assertIsInstance(c["expected"]["strictTonePass"], bool)
            self.assertIsInstance(c["expected"]["laxTonePass"], bool)
            if c["group"] == "G2":
                self.assertFalse(c["expected"]["strictTonePass"])
                self.assertTrue(c["expected"]["laxTonePass"])

    def test_audio_silence_detection_and_trimming(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            silent_wav = tmp_dir / "silent.wav"
            silent_out = tmp_dir / "silent_trim.wav"
            write_wav_samples(silent_wav, [10] * 16000)  # 1 秒极微弱底噪
            m_silent = analyze_and_trim_wav(silent_wav, silent_out)
            self.assertFalse(m_silent.is_valid_speech)

            # 1s 静音 + 0.4s 440Hz 语音 + 1s 静音 = 2.4s
            samples = [5] * 16000 + _sine_wave(440.0, 400, 12000) + [5] * 16000
            speech_wav = tmp_dir / "speech.wav"
            speech_out = tmp_dir / "speech_trim.wav"
            write_wav_samples(speech_wav, samples)
            m_speech = analyze_and_trim_wav(speech_wav, speech_out, trim_pad_ms=180)
            self.assertTrue(m_speech.is_valid_speech)
            self.assertGreater(m_speech.peak_dbfs, -15.0)
            self.assertEqual(2400, m_speech.duration_ms)
            # 裁剪后应大幅缩短至约 400 + 2*180 ≈ 760ms
            self.assertLess(m_speech.trimmed_duration_ms, 1000)
            self.assertGreater(m_speech.trimmed_duration_ms, 650)

    def test_tc3_signature_and_wav_strip(self) -> None:
        creds = TencentCredentials(secret_id="AKIDTEST", secret_key="SECRETKEY", region="ap-beijing")
        headers = build_tc3_headers(
            creds, "soe", "soe.tencentcloudapi.com", "TransmitOralProcessWithInit", "2018-07-24", "{}", timestamp=1700000000
        )
        self.assertIn("TC3-HMAC-SHA256 Credential=AKIDTEST/2023-11-14/soe/tc3_request", headers["Authorization"])
        self.assertEqual("TransmitOralProcessWithInit", headers["X-TC-Action"])

        ws_creds = TencentCredentials(secret_id="SID", secret_key="SKEY", app_id="1255826305")
        ws_url = build_soe_websocket_url(ws_creds, ref_text="袄", eval_mode=1, rec_mode=0, timestamp=1700000000, voice_id="vid-1")
        self.assertTrue(ws_url.startswith("wss://soe.cloud.tencent.com/soe/api/1255826305?"))
        self.assertIn("rec_mode=0", ws_url)
        self.assertIn("signature=", ws_url)

        with tempfile.TemporaryDirectory() as tmp:
            wav_p = Path(tmp) / "test.wav"
            write_wav_samples(wav_p, [100, -100, 200, -200])
            raw = wav_p.read_bytes()
            pcm = _strip_wav_header(raw)
            self.assertEqual(8, len(pcm))

    def test_pinyin_pro_and_word_list_assembly(self) -> None:
        self.assertEqual(("zu3", "zhang3"), pinyin_for_text("组长"))
        self.assertEqual(("yi1", None), pinyin_for_text("衣服"))
        wl = json.loads(build_tencent_word_list_ref_text("衣服"))
        self.assertEqual([{"word": "衣", "pron": [["yi1"]]}, {"word": "服"}], wl["wordList"])
        self.assertEqual("ao3", build_pinyin_eval_ref_text("袄"))
        self.assertEqual("chun1 tian1 lai2 le1", build_pinyin_eval_ref_text("春天来了"))

    def test_soe_evaluation_reproduces_ao_failure_log(self) -> None:
        resp = {
            "Words": [
                {"Word": "袄", "PronAccuracy": 38.49, "MatchTag": 0, "PronFluency": 0.95},
                {"Word": "袄", "PronAccuracy": -1, "MatchTag": 2, "PronFluency": 0},
                {"Word": "袄", "PronAccuracy": 37.80, "MatchTag": 0, "PronFluency": 0.99},
            ]
        }
        summary = evaluate_soe_response(resp, "袄袄袄", "character", eval_mode=1)
        self.assertFalse(summary.passed_current_rule)
        self.assertEqual([0, 1, 2], summary.wrong_indexes)
        self.assertIn("nonzero_match_tag", summary.reasons)
        self.assertIn("low_pron_accuracy", summary.reasons)
        self.assertEqual(-1.0, summary.min_pron_accuracy)

        # EvalMode=8 拼音模式
        resp_py = {"Words": [{"Word": "*", "PronAccuracy": -1, "MatchTag": 0}, {"Word": "ao3", "PronAccuracy": 72.5, "MatchTag": 0}]}
        summary_py = evaluate_soe_response(resp_py, "袄", "character", eval_mode=8)
        self.assertTrue(summary_py.passed_current_rule)
        self.assertEqual(72.5, summary_py.min_pron_accuracy)

    def test_pinyin_alignment_strict_vs_lax_tone_and_weak_chars(self) -> None:
        # 1. 完全同音字算对（如袄 -> ao3）
        ok = evaluate_pinyin_alignment("袄", ["ao3"])
        self.assertTrue(ok.strict_tone_pass)
        self.assertTrue(ok.lax_tone_pass)

        # 2. 异调：袄(ao3) 读成 奥(ao4) -> strict拦截, lax通过
        tone_err = evaluate_pinyin_alignment("袄", ["ao4"])
        self.assertFalse(tone_err.strict_tone_pass)
        self.assertTrue(tone_err.lax_tone_pass)

        # 3. 句内异调：小猫吃鱼 读成 小毛吃鱼 -> strict拦截, lax通过
        tone_word = evaluate_pinyin_alignment("小猫吃鱼", ["xiao3", "mao2", "chi1", "yu2"])
        self.assertFalse(tone_word.strict_tone_pass)
        self.assertTrue(tone_word.lax_tone_pass)

        # 4. 异音节错读：小猫吃鱼 读成 小闹吃鱼 -> 双口径均拦截
        wrong_word = evaluate_pinyin_alignment("小猫吃鱼", ["xiao3", "nao4", "chi1", "yu2"])
        self.assertFalse(wrong_word.strict_tone_pass)
        self.assertFalse(wrong_word.lax_tone_pass)
        self.assertEqual("猫", wrong_word.mismatched_content_chars[0]["char"])

        # 4. 轻声助词弱读省略：春天来了 -> chun1 tian1 lai2
        weak_omitted = evaluate_pinyin_alignment("春天来了", ["chun1", "tian1", "lai2"])
        self.assertTrue(weak_omitted.strict_tone_pass)
        self.assertEqual(["了"], weak_omitted.omitted_function_chars)

        # 5. 实义字漏读：春天来了 -> chun1 lai2 le0（漏了“天”）-> 双口径均拦截
        content_omitted = evaluate_pinyin_alignment("春天来了", ["chun1", "lai2", "le0"])
        self.assertFalse(content_omitted.strict_tone_pass)
        self.assertFalse(content_omitted.lax_tone_pass)
        self.assertEqual(["天"], content_omitted.omitted_content_chars)

    def test_unicode_tone_marks_and_compact_blind_payload(self) -> None:
        self.assertEqual(("ao", "3"), normalize_pinyin_token("ǎo"))
        self.assertEqual(("yu", "2"), normalize_pinyin_token("yú"))
        self.assertEqual(("lv", "4"), normalize_pinyin_token("lǜ"))
        self.assertEqual(("ju", "3"), normalize_pinyin_token("jǔ"))
        normalized = _normalize_blind_payload({"v": True, "t": "山羊", "p": ["san1", "yang2"]})
        self.assertTrue(normalized["is_valid_speech"])
        self.assertEqual("山羊", normalized["heard_text"])
        self.assertEqual(["san1", "yang2"], normalized["heard_pinyin"])
        align = evaluate_pinyin_alignment("山羊", normalized["heard_pinyin"])
        self.assertFalse(align.strict_tone_pass)
        self.assertFalse(align.lax_tone_pass)

        # 6. 上下文轻声(如“春天来了”中的“了”应识别为 le0 而非单字 liao3)与 yv/yu 写法兼容
        matched_le = evaluate_pinyin_alignment("春天来了", ["chun1", "tian1", "lai2", "le5"])
        self.assertTrue(matched_le.strict_tone_pass)
        self.assertEqual([], matched_le.omitted_function_chars)

        matched_yv = evaluate_pinyin_alignment("小猫吃鱼", ["xiao3", "mao1", "chi1", "yv2"])
        self.assertTrue(matched_yv.strict_tone_pass)

        # 7. 普通话固有变调：三声连读变调（你好 ni2 hao3）、一/不变调（一个 yi2 ge4、不对 bu2 dui4）
        self.assertTrue(evaluate_pinyin_alignment("你好", ["ni2", "hao3"]).strict_tone_pass)
        self.assertTrue(evaluate_pinyin_alignment("水果", ["shui2", "guo3"]).strict_tone_pass)
        self.assertTrue(evaluate_pinyin_alignment("一个", ["yi2", "ge4"]).strict_tone_pass)
        self.assertTrue(evaluate_pinyin_alignment("一个", ["yi1", "ge4"]).strict_tone_pass)
        self.assertTrue(evaluate_pinyin_alignment("不对", ["bu2", "dui4"]).strict_tone_pass)

        # 8. 优先级铁律 & 前后鼻音开关隔离：默认 strict_tone 严格拦截 pin2!=ping2，不因字形绕过
        nasal = evaluate_pinyin_alignment("红红的苹果", ["hong2", "hong2", "de5", "pin2", "guo3"])
        self.assertFalse(nasal.strict_tone_pass)
        self.assertTrue(nasal.lax_nasal_strict_tone_pass)

        # 9. 模型偶发将多个音节写在同一数组元素内（如 ["bu2 dui4"]）应正确拆词比对
        self.assertTrue(evaluate_pinyin_alignment("不对", ["bu2 dui4"]).strict_tone_pass)

    def test_erhua_rules_missing_tone_and_option_c_boundaries(self) -> None:
        # 1. 儿化音三种形态（r2 / er5 / 合并 huar1）：读对“花”时全部 strict PASS
        for heard in (
            ["hua1", "r2", "zhen1", "piao4", "liang4"],
            ["hua1", "er5", "zhen1", "piao4", "liang4"],
            ["huar1", "zhen1", "piao4", "liang4"],
        ):
            res = evaluate_pinyin_alignment("花儿真漂亮", heard)
            self.assertTrue(res.strict_tone_pass, f"expected strict pass for {heard}, got {res}")
            self.assertEqual("PASS", evaluate_option_c_decision("sentence", res).action)

        # 儿化音但“花”读成四声 hua4：三种形态均仅触发 tone_mismatch（不判漏实义字/异音节），选项 C 触发局部补读
        for heard in (
            ["hua4", "r2", "zhen1", "piao4", "liang4"],
            ["hua4", "er5", "zhen1", "piao4", "liang4"],
            ["huar4", "zhen1", "piao4", "liang4"],
        ):
            res = evaluate_pinyin_alignment("花儿真漂亮", heard)
            self.assertFalse(res.strict_tone_pass)
            self.assertTrue(res.lax_tone_pass)
            self.assertEqual(["花"], [m["char"] for m in res.tone_mismatch_chars])
            dec = evaluate_option_c_decision("sentence", res)
            self.assertEqual("TRIGGER_WORD_RECHECK", dec.action)

        # 2. 实义字无调（如 G1-22 实测出现过的 'qu'）绝不豁免，strict_tone 判存疑，选项 C 触发补读
        missing_tone = evaluate_pinyin_alignment(
            "妈妈带我去动物园看大象",
            ["ma1", "ma5", "dai4", "wo3", "qu", "dong4", "wu4", "yuan2", "kan4", "da4", "xiang4"],
        )
        self.assertFalse(missing_tone.strict_tone_pass)
        self.assertTrue(missing_tone.lax_tone_pass)
        self.assertIn("missing_heard_tone", missing_tone.failure_reasons)
        self.assertEqual(["去"], [m["char"] for m in missing_tone.tone_mismatch_chars])
        self.assertEqual("TRIGGER_WORD_RECHECK", evaluate_option_c_decision("sentence", missing_tone).action)

        # 3. 选项 C 边界：句子 2 处声调错配触发补读，3 处声调错配回落整句重读；词语 1 处直接拦截
        two_tone_err = evaluate_pinyin_alignment("小猫吃鱼", ["xiao3", "mao2", "chi2", "yu2"])
        self.assertEqual(2, len(two_tone_err.tone_mismatch_chars))
        self.assertEqual("TRIGGER_WORD_RECHECK", evaluate_option_c_decision("sentence", two_tone_err).action)

        three_tone_err = evaluate_pinyin_alignment("小猫吃鱼", ["xiao2", "mao2", "chi2", "yu2"])
        self.assertEqual(3, len(three_tone_err.tone_mismatch_chars))
        self.assertEqual("FAIL_RETRY_FULL", evaluate_option_c_decision("sentence", three_tone_err).action)

        word_tone_err = evaluate_pinyin_alignment("买菜", ["mai4", "cai4"])
        self.assertEqual("FAIL_RETRY_FULL", evaluate_option_c_decision("word", word_tone_err).action)

    def test_end_to_end_dry_run_with_synthetic_audio(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            audio_dir = tmp_dir / "audio"
            results_dir = tmp_dir / "results"
            audio_dir.mkdir()
            write_wav_samples(audio_dir / "G1-01.wav", [5] * 4000 + _sine_wave(350.0, 350, 10000) + [5] * 4000)
            write_wav_samples(audio_dir / "G5-01.wav", [4] * 16000)

            proc = subprocess.run(
                [
                    sys.executable,
                    str(SUITE_DIR / "run_benchmark.py"),
                    "--audio-dir",
                    str(audio_dir),
                    "--results-dir",
                    str(results_dir),
                    "--case",
                    "G1-01,G5-01",
                    "--groups",
                    "S0,S1,S2,S3,A,B-Blind",
                    "--dry-run",
                ],
                capture_output=True,
                text=True,
                check=True,
            )
            self.assertIn("完成！", proc.stdout)
            reports = list(results_dir.glob("benchmark_report_*.md"))
            self.assertEqual(1, len(reports))
            report_text = reports[0].read_text(encoding="utf-8")
            self.assertIn("G1-01", report_text)
            self.assertIn("G5-01", report_text)

    def test_record_server_upload_list_playback_delete(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            audio_dir = tmp_dir / "audio"
            cache_dir = tmp_dir / "cache"
            audio_dir.mkdir()
            cases_copy = tmp_dir / "cases.json"
            cases_copy.write_text((SUITE_DIR / "cases.json").read_text(encoding="utf-8"), encoding="utf-8")
            handler_cls = make_handler(cases_copy, audio_dir, cache_dir)
            server = ThreadingHTTPServer(("127.0.0.1", 0), handler_cls)
            port = server.server_address[1]
            t = threading.Thread(target=server.serve_forever, daemon=True)
            t.start()
            try:
                base = f"http://127.0.0.1:{port}"
                html = urllib.request.urlopen(f"{base}/").read().decode("utf-8")
                self.assertIn("平板提词录音板", html)

                cases_resp = json.loads(urllib.request.urlopen(f"{base}/api/cases").read().decode("utf-8"))
                self.assertEqual(CORE_CASE_IDS, cases_resp["core_ids"])
                self.assertEqual(ROUND2_CASE_IDS, cases_resp["round2_ids"])
                self.assertEqual(ROUND3_CASE_IDS, cases_resp["round3_ids"])
                self.assertEqual(ROUND4_CASE_IDS, cases_resp["round4_ids"])
                self.assertEqual(ROUND5_CASE_IDS, cases_resp["round5_ids"])
                self.assertEqual(66, len(cases_resp["cases"]))

                custom_req = urllib.request.Request(
                    f"{base}/api/custom_cases",
                    data=json.dumps({"targetType": "character", "targetText": "桂"}).encode("utf-8"),
                    headers={"Content-Type": "application/json"},
                    method="POST",
                )
                custom_resp = json.loads(urllib.request.urlopen(custom_req).read().decode("utf-8"))
                self.assertEqual("CUSTOM-01", custom_resp["case"]["id"])
                self.assertEqual("CUSTOM", custom_resp["case"]["group"])

                wav_src = tmp_dir / "upload.wav"
                write_wav_samples(wav_src, _sine_wave(350.0, 300, 12000))
                req = urllib.request.Request(
                    f"{base}/api/upload?id=G1-01",
                    data=wav_src.read_bytes(),
                    headers={"Content-Type": "audio/wav"},
                    method="POST",
                )
                up_resp = json.loads(urllib.request.urlopen(req).read().decode("utf-8"))
                self.assertEqual("G1-01", up_resp["id"])
                self.assertTrue(up_resp["is_valid_speech"])
                self.assertTrue((audio_dir / "G1-01.wav").exists())

                audio_back = urllib.request.urlopen(f"{base}/api/audio?id=G1-01").read()
                self.assertTrue(audio_back.startswith(b"RIFF"))

                del_req = urllib.request.Request(f"{base}/api/audio?id=G1-01", method="DELETE")
                del_resp = json.loads(urllib.request.urlopen(del_req).read().decode("utf-8"))
                self.assertEqual("G1-01", del_resp["deleted"])
                self.assertFalse((audio_dir / "G1-01.wav").exists())
            finally:
                server.shutdown()
                server.server_close()


if __name__ == "__main__":
    unittest.main()
