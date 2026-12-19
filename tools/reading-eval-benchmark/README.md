# 柠檬认字评分系统离线盲测工具

独立于生产代码与 Android 构建的离线实验套件，用于使用**同一批真实录音**横向对比：
- **S0**：现网基线（未裁剪流式 + `EVAL_MODE=1` + 主字连读拼接）
- **S1 / S2 / S3**：SOE 廉价优化对照（静音裁剪 + 本地音量拦截 + 单字不拼接 + `WorkMode=1` + `EVAL_MODE=1 / 0 / 8`）
- **A**：腾讯云一句话语音识别（ASR）+ 确定性拼音对齐
- **B-Blind**：无锚定原生音频大模型盲听 + 确定性拼音对齐（可选开启 `B-Anchored` 测锚定放水率）

详细 66 条用例清单与录音指引见 [TEST-CASES.md](TEST-CASES.md)，五轮离线选型与回归结论归档见 [BENCHMARK-SUMMARY.md](BENCHMARK-SUMMARY.md)。

> **生产回归门禁**：线上 `BLIND_SYSTEM_PROMPT` 与音频模型版本（当前选定 `qwen3.5-omni-flash`）必须版本化冻结。任何 Prompt 或模型版本变更上线前，须先用本套件重跑全量已录样本（`--only-recorded --groups B-Blind --model <新模型> --repeat 5`），确认无示例锚定污染与拦截率回退。

## 1. 环境准备

1. **运行时要求**：
   - `python3`（3.10+，仅使用标准库，无需 `pip install`）
   - `node`（用于复用仓库 `cloud-functions/evaluate-reading/node_modules/pinyin-pro`）
   - macOS 自带 `/usr/bin/afconvert`（或跨平台 `ffmpeg`）用于自动把 `.m4a` / `.mp3` / `.aac` 转为 16kHz 16bit 单声道 WAV。
2. **配置密钥**：
   ```bash
   cp tools/reading-eval-benchmark/.env.example tools/reading-eval-benchmark/.env
   ```
   按需填写：
   - 跑 `S0~S3` 和 `A`：填入 `TENCENT_SECRET_ID` / `TENCENT_SECRET_KEY`（同云函数 `evaluate-reading` 所用密钥）。
   - 跑 `B-Blind`：填入支持音频输入的 OpenAI 兼容接口（如阿里百炼 `AUDIO_LLM_BASE_URL`、`AUDIO_LLM_API_KEY`、`AUDIO_LLM_MODEL`）。
   - 未填写某平台密钥时，对应对照组会自动跳过，不影响其它组执行。

## 2. 准备录音文件（推荐直接使用「平板网页提词录音板」）

### 方式一：平板网页提词录音板（免改名、免倒腾文件，强烈推荐）

电脑终端启动提词录音板服务（二选一）：

```bash
# 做法 A（最稳）：平板用 USB 线连电脑后启动（会自动配置 adb reverse）
python3 tools/reading-eval-benchmark/record_server.py
# 然后在平板浏览器打开：http://localhost:8765

# 做法 B（无线）：不插线，启用临时自签名 HTTPS
python3 tools/reading-eval-benchmark/record_server.py --https
# 然后在平板浏览器打开终端打印的 https://<电脑局域网IP>:8765（首次点“高级 -> 继续前往”授权麦克风）
```

打开网页后：
- 支持按轮次页签（核心 8 条 / 第二~五轮 / 自选难字）或【全部 66+】切换录入；
- 屏幕上会大字显示目标内容、朗读指引与实时麦克风音量条；
- 点【开始录音】→【结束并保存】后，自动转成 16kHz 16bit 单声道 WAV 并存为 `audio/<用例ID>.wav`，还支持当场回放和重录。

### 方式二：平板自带录音机导入

按 [TEST-CASES.md](TEST-CASES.md) 录制测试音频放入 `tools/reading-eval-benchmark/audio/`，文件名匹配用例 ID（支持 `.wav` / `.m4a` / `.mp3` / `.aac`，例如 `G1-01.m4a`、`G1-01b.m4a`）。
- 不需要一次录全 66 条：程序会自动跳过缺失音频的用例。

## 3. 运行命令

```bash
# 1. 先做干跑自检（仅检查音频转码、音量与静音裁剪效果、参数构造，不调用付费 API）
python3 tools/reading-eval-benchmark/run_benchmark.py --dry-run

# 2. 先只跑 SOE 廉价调优对照组（S0~S3）看廉价修改能否解决问题
python3 tools/reading-eval-benchmark/run_benchmark.py --groups S0,S1,S2,S3

# 3. 跑全量对照组（S0~S3 + ASR + 无锚定盲听）
python3 tools/reading-eval-benchmark/run_benchmark.py --groups S0,S1,S2,S3,A,B-Blind

# 4. 仅调试特定几条用例，并同时对照 B-Anchored 锚定放水率
python3 tools/reading-eval-benchmark/run_benchmark.py --case G1-01,G3-01,G3-08 --groups S1,S3,A,B-Blind,B-Anchored
```

运行完成后，查看 `tools/reading-eval-benchmark/results/` 下生成的：
- `benchmark_report_*.md`：核心指标汇总表（TPR、TNR、声调区分、延迟、逐条详情）
- `benchmark_details_*.csv`：可直接用 Excel / Numbers 打开分析明细
- `benchmark_raw_*.json`：完整原始返回与逐字打分记录

## 4. 自带单元测试

```bash
python3 -m unittest discover -s tools/reading-eval-benchmark -p "test_*.py" -v
```
