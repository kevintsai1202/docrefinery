# -*- coding: utf-8 -*-
"""
宣傳影片旁白：Fish Audio「凱文大叔快板」＋ drama-3 語氣描述，每句多取樣、Whisper 聽寫比對、輸出試聽頁。

原則（過去的經驗）：
- 整句一次生成、自然語速，不拆句拼接、不用 atempo 硬壓。
- 給 TTS 的文字把 AI 寫成「A I」（凱文大叔快板句首 AI 會唸怪）；字幕仍顯示原文。
- 每次生成都不同：多取樣，用 Whisper 相似度排序；聽寫不準時以人耳為準。

用法（PowerShell 7，在 docs/video/promo 目錄）：
  python scripts/tts.py                 # 每句生成（已有的不重做）→ 聽寫 → 寫 voice/takes.json 與 voice/audition.html
  python scripts/tts.py --takes 3       # 每句取樣數（預設 3）
  python scripts/tts.py --only s1-01    # 只做某幾句（逗號分隔）
  python scripts/tts.py --plan          # 只估字數秒數，不呼叫 API
金鑰：FISH_API_KEY，或 D:/GitHub/yt任務/chatart/.env（其次 fish-audio-test/.env）（只在記憶體中使用，不印出）。
"""
import argparse
import difflib
import hashlib
import html
import io
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")

ROOT = Path(__file__).resolve().parent.parent
ENV_FILES = [Path("D:/GitHub/yt任務/chatart/.env"), Path("D:/GitHub/fish-audio-test/.env")]
VOICE_ID = os.environ.get("FISH_VOICE_ID", "54e274adf1ee45b9adf7ad2c5c33aee1")  # 凱文大叔快板
MODEL = os.environ.get("FISH_MODEL", "s2.1-pro-free")  # 免費模型；設 FISH_MODEL=drama-3 可改用語氣描述
VOICE_DIR = ROOT / "voice" / MODEL  # 依模型分資料夾
CHARS_PER_SEC = 4.7  # 凱文大叔快板實測（含停頓）
# 情緒 → drama-3 語氣描述（方括號內的自然語言，只影響唸法不會唸出來）；整支片要輕快活潑
# 基底描述每句相同（保持凱文大叔音色一致）；情緒只加輕微差異。
# 2026-11-09：「dramatic emphasis, punchy」會讓整個聲音跑掉，強烈字眼不要用。
BASE = "same natural male voice, friendly lively YouTube host, upbeat, clear articulation"
TONE = {
    "surprised": BASE + ", a little surprised",
    "curious": BASE + ", curious",
    "serious": BASE + ", explaining clearly",
    "emphatic": BASE + ", slightly stronger emphasis",
    "happy": BASE + ", smiling",
    "confident": BASE + ", confident",
    "excited": BASE + ", a bit excited",
    "satisfied": BASE + ", pleased",
    "proud": BASE + ", proud",
    "enthusiastic": BASE + ", enthusiastic finish",
}


def api_key() -> str:
    """讀 Fish Audio 金鑰：環境變數優先，其次 fish-audio-test 的 .env。"""
    key = os.environ.get("FISH_API_KEY")
    if key:
        return key
    for env in ENV_FILES:
        if not env.exists():
            continue
        for line in env.read_text(encoding="utf-8").splitlines():
            name, _, value = line.partition("=")
            if name.strip() in ("FISH_API_KEY", "API_KEY"):
                return value.strip().strip('"').strip("'")
    raise SystemExit("找不到 Fish Audio 金鑰")


def synthesize(path: Path, text: str) -> None:
    """呼叫 /v1/tts 整句生成 mp3。"""
    body = {"text": text, "reference_id": VOICE_ID, "format": "mp3", "mp3_bitrate": 192,
            "normalize": True, "latency": "normal"}
    req = urllib.request.Request("https://api.fish.audio/v1/tts", data=json.dumps(body).encode("utf-8"),
                                 headers={"Authorization": f"Bearer {api_key()}", "Content-Type": "application/json",
                                          "model": MODEL}, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=180) as resp:
            path.write_bytes(resp.read())
    except urllib.error.HTTPError as e:
        raise SystemExit(f"Fish Audio 回應 {e.code}：{e.read()[:400].decode('utf-8', 'replace')}")


def to_wav(mp3: Path, wav: Path) -> float:
    """轉 48 kHz 立體聲 wav、去頭尾靜音；回傳秒數。"""
    subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", str(mp3), "-af",
                    "silenceremove=start_periods=1:start_threshold=-45dB,areverse,"
                    "silenceremove=start_periods=1:start_threshold=-45dB,areverse,"
                    "aresample=48000,aformat=channel_layouts=stereo", "-c:a", "pcm_s16le", str(wav)], check=True)
    out = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(wav)],
                         capture_output=True, text=True, check=True).stdout
    return float(out.strip())


_model = None


def transcribe(wav: Path) -> tuple[str, list[dict]]:
    """faster-whisper 逐字聽寫，回傳 (全文, 逐字時間)。"""
    global _model
    if _model is None:
        from faster_whisper import WhisperModel
        _model = WhisperModel("medium", device="cpu", compute_type="int8")
    segs, _ = _model.transcribe(str(wav), language="zh", word_timestamps=True,
                                initial_prompt="以下是繁體中文的句子，談 RAG、AI、向量與資料庫。")
    words = [{"w": w.word, "start": round(w.start, 3), "end": round(w.end, 3)} for s in segs for w in (s.words or [])]
    return "".join(w["w"] for w in words), words


def norm(s: str) -> str:
    """比對用：去標點空白、英文大寫、數字讀法統一。"""
    s = s.replace("一一二", "112").replace("一一三", "113")
    return re.sub(r"[\s，。、！？：；,.!?:;「」『』（）()\-—…]", "", s).upper()


def similarity(a: str, b: str) -> float:
    return round(difflib.SequenceMatcher(None, norm(a), norm(b)).ratio(), 3)


def audition(lines: list[dict], takes: dict) -> None:
    """試聽頁：每句列出各取樣（相似度、秒數、聽寫），可直接播放。"""
    rows = []
    for ln in lines:
        cells = []
        for t in takes.get(ln["id"], []):
            cells.append(
                f'<div class="take"><b>#{t["n"]}</b> {t["sim"]:.2f}・{t["dur"]:.1f}s'
                f'<audio controls preload="none" src="{html.escape(Path(t["wav"]).name)}"></audio>'
                f'<small>{html.escape(t["heard"])}</small></div>')
        rows.append(f'<section><h3>{ln["id"]}（{ln["emotion"]}）</h3><p>{html.escape(ln["display"])}</p>{"".join(cells)}</section>')
    page = ("<!doctype html><meta charset='utf-8'><title>旁白試聽</title><style>body{font:15px system-ui;max-width:1100px;"
            "margin:24px auto;padding:0 16px}section{border-bottom:1px solid #ddd;padding:10px 0}.take{display:inline-flex;"
            "flex-direction:column;gap:4px;margin:6px 12px 6px 0;width:330px}small{color:#666}audio{width:320px}</style>"
            "<h1>宣傳影片旁白試聽</h1><p>相似度＝Whisper 聽寫與稿子的相符程度（不準時以人耳為準）。選好後告訴我「句子 id 用第幾個」。</p>"
            + "".join(rows))
    (VOICE_DIR / "audition.html").write_text(page, encoding="utf-8")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--takes", type=int, default=3)
    ap.add_argument("--only", default="")
    ap.add_argument("--plan", action="store_true")
    args = ap.parse_args()
    lines = json.loads((ROOT / "narration.json").read_text(encoding="utf-8"))["lines"]
    if args.only:
        keep = set(args.only.split(","))
        lines = [ln for ln in lines if ln["id"] in keep]
    if args.plan:
        total = sum(len(norm(ln["display"])) for ln in lines)
        print(f"{len(lines)} 句、{total} 字，估計 {total / CHARS_PER_SEC:.0f} 秒")
        return
    VOICE_DIR.mkdir(parents=True, exist_ok=True)
    takes_file = VOICE_DIR / "takes.json"
    takes = json.loads(takes_file.read_text(encoding="utf-8")) if takes_file.exists() else {}
    for ln in lines:
        # 2026-11-09 使用者決定：免費模型、不加語氣標籤（drama-3 各句聲音差異太大）
        text = f"[{TONE[ln['emotion']]}] {ln['speak']}" if MODEL == "drama-3" else ln["speak"]
        out = []
        for n in range(1, args.takes + 1):
            # 檔名含文字雜湊：改稿或改語氣描述就會重新生成，不會沿用舊取樣
            tag = hashlib.sha1(text.encode("utf-8")).hexdigest()[:8]
            mp3 = VOICE_DIR / f"{ln['id']}-{tag}-{n}.mp3"
            wav = mp3.with_suffix(".wav")
            if not mp3.exists():
                synthesize(mp3, text)
            dur = to_wav(mp3, wav)
            heard, words = transcribe(wav)
            out.append({"n": n, "wav": str(wav), "dur": round(dur, 2), "heard": heard,
                        "sim": similarity(heard, ln["display"]), "words": words})
            print(f"{ln['id']} #{n}  {dur:5.1f}s  相似度 {out[-1]['sim']:.2f}  {heard}")
        takes[ln["id"]] = out
        takes_file.write_text(json.dumps(takes, ensure_ascii=False, indent=1), encoding="utf-8")
    all_lines = json.loads((ROOT / "narration.json").read_text(encoding="utf-8"))["lines"]
    audition(all_lines, takes)
    print(f"試聽頁：{VOICE_DIR / 'audition.html'}")


if __name__ == "__main__":
    main()
