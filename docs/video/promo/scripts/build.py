# -*- coding: utf-8 -*-
"""
產生 HyperFrames 合成檔與音訊：
  1. template.html（放在 hf 外，避免被當成第二個入口）→ hf/index.html（填入時間軸常數、字幕、總長）
  2. 中文字型子集化 → hf/assets/fonts/NotoSansTC-subset.woff2（只收畫面用到的字）
  3. 混音 → hf/assets/audio/mix.wav：旁白＋配樂（旁白時自動壓低 sidechain）＋轉場音效，最後 −16 LUFS

用法（PowerShell 7，在 docs/video/promo 目錄）：
  python scripts/timeline.py          # 先排旁白時間軸
  python scripts/build.py --music sports-highlights   # 配樂：sports-highlights｜kodama-night-town｜digital-clouds
"""
import argparse
import html
import io
import json
import re
import subprocess
import sys
from pathlib import Path

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")

ROOT = Path(__file__).resolve().parent.parent
HF = ROOT / "hf"
FONT_SRC = Path("D:/GitHub/yt任務/片頭片尾/brand-v2/fonts-src/NotoSansTC-VF.ttf")
BASE_CHARS = "".join(chr(c) for c in range(0x20, 0x7F)) + "，。、・：；！？「」『』（）…—～＋〔〕★✓✕←→−％‰"
MUSIC_VOL = 0.30        # 配樂底音量
# 轉場音效：(檔名, 句子 id, 相對句首秒數, 音量)；只在換幕與重點加，不要每句都有
SFX = [
    ("whoosh", "s1-01", -0.6, 0.5), ("impact-bass-1", "s1-01", 4.0, 0.5),
    ("whoosh", "s1-03", -0.2, 0.35), ("whoosh", "s1-07", -0.2, 0.4),
    ("chime", "s2-01", -0.1, 0.45), ("pop", "s2-02", -0.15, 0.4), ("pop", "s2-03", -0.15, 0.4),
    ("pop", "s2-04", -0.15, 0.4), ("pop", "s2-05", -0.15, 0.4),
    ("whoosh", "s3-01", -0.3, 0.45), ("whoosh", "s4-01", -0.3, 0.45),
    ("sparkle", "s5-01", 0.0, 0.4), ("riser", "s6-01", -1.2, 0.35), ("chime", "s6-02", 0.0, 0.5),
]


def subs_html(lines: list[dict]) -> str:
    """每句一個字幕元素，data-a／data-b 是出現與消失秒數。"""
    return "\n".join(
        f'<div class="sub" data-a="{x["start"]:.2f}" data-b="{x["start"] + x["dur"] + 0.15:.2f}">{html.escape(x["display"])}</div>'
        for x in lines)


def build_index(tl: dict) -> str:
    """填範本並寫出 index.html；回傳內容（給字型收字）。"""
    tpl = (ROOT / "template.html").read_text(encoding="utf-8")
    slim = {"total": tl["total"], "lines": [{k: x[k] for k in ("id", "start", "dur", "words")} for x in tl["lines"]]}
    out = (tpl.replace("__TIMELINE__", json.dumps(slim, ensure_ascii=False))
           .replace("__SUBS__", subs_html(tl["lines"]))
           .replace("__TOTAL__", f'{tl["total"]}'))
    out = out.replace("window.__timelines[\"main\"] = tl;",
                      "window.__timelines = window.__timelines || {};\n      window.__timelines[\"main\"] = tl;")
    (HF / "index.html").write_text(out, encoding="utf-8")
    return out


def build_font(text: str) -> None:
    """Noto Sans TC 子集化成 woff2（算圖環境沒有中文字型）。"""
    from fontTools import subset
    from fontTools.ttLib import TTFont
    chars = set(BASE_CHARS) | {ch for ch in text if ch.isprintable()}
    opts = subset.Options()
    opts.layout_features = ["*"]
    opts.notdef_outline = True
    font = TTFont(FONT_SRC)
    sub = subset.Subsetter(options=opts)
    sub.populate(text="".join(sorted(chars)))
    sub.subset(font)
    font.flavor = "woff2"
    dst = HF / "assets" / "fonts" / "NotoSansTC-subset.woff2"
    dst.parent.mkdir(parents=True, exist_ok=True)
    font.save(dst)
    print(f"字型：{len(chars)} 字，{dst.stat().st_size / 1024:.0f} KB")


def build_audio(tl: dict, music: str) -> None:
    """旁白＋配樂（sidechain 壓低）＋音效，輸出 −16 LUFS 的 mix.wav。"""
    starts = {x["id"]: x["start"] for x in tl["lines"]}
    total = tl["total"]
    narr = ROOT / "voice" / "narration.wav"
    bgm = HF / "assets" / "music" / f"{music}.mp3"
    inputs = ["-i", str(narr), "-stream_loop", "-1", "-i", str(bgm)]
    fl = [f"[1]atrim=0:{total},volume={MUSIC_VOL},afade=t=in:d=1.5,afade=t=out:st={total - 3}:d=3[bg]",
          "[0]asplit=2[v][key]",
          "[bg][key]sidechaincompress=threshold=0.03:ratio=6:attack=40:release=500[duck]"]
    mixes = ["[v]", "[duck]"]
    for i, (name, lid, off, vol) in enumerate(SFX):
        t = max(0.0, starts[lid] + off)
        inputs += ["-i", str(HF / "assets" / "sfx" / f"{name}.mp3")]
        ms = int(t * 1000)
        fl.append(f"[{i + 2}]volume={vol},adelay={ms}|{ms}[s{i}]")
        mixes.append(f"[s{i}]")
    fl.append(f"{''.join(mixes)}amix=inputs={len(mixes)}:normalize=0,atrim=0:{total},loudnorm=I=-16:TP=-1.5:LRA=11[out]")
    dst = HF / "assets" / "audio" / "mix.wav"
    dst.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(["ffmpeg", "-y", "-v", "error", *inputs, "-filter_complex", ";".join(fl), "-map", "[out]",
                    "-ar", "48000", "-ac", "2", str(dst)], check=True)
    print(f"混音：{dst}（配樂 {music}）")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--music", default="sports-highlights")
    ap.add_argument("--no-audio", action="store_true")
    args = ap.parse_args()
    tl = json.loads((ROOT / "timeline.json").read_text(encoding="utf-8"))
    text = build_index(tl)
    build_font(re.sub(r"\s+", " ", text))
    if not args.no_audio:
        build_audio(tl, args.music)
    print(f"index.html 完成，總長 {tl['total']} 秒")


if __name__ == "__main__":
    main()
