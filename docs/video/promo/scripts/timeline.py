# -*- coding: utf-8 -*-
"""
依選定的旁白取樣排出時間軸：同一幕句間留 GAP 秒、換幕留 SCENE_GAP 秒，開頭留 LEAD 秒給畫面先進場。
選擇：voice/picks.json（{句子 id: 取樣編號}）；沒指定的用 Whisper 相似度最高的取樣。
跳過 narration.json 中 "alt": true 的替代句，除非 picks.json 的 "replace" 指定用它取代原句。

輸出：
  timeline.json   每句 {id, scene, display, wav, start, dur, words}（words 已換成影片絕對時間）
  voice/narration.wav  串好的整條旁白（48 kHz 立體聲）

用法（PowerShell 7，在 docs/video/promo 目錄）：python scripts/timeline.py
"""
import io
import json
import subprocess
import sys
from pathlib import Path

sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")

ROOT = Path(__file__).resolve().parent.parent
VOICE = ROOT / "voice" / "s2.1-pro-free"
LEAD = 1.2        # 片頭先給畫面 1.2 秒
GAP = 0.35        # 同一幕句間
SCENE_GAP = 0.9   # 換幕
TAIL = 2.5        # 結尾留白


def main() -> None:
    lines = json.loads((ROOT / "narration.json").read_text(encoding="utf-8"))["lines"]
    takes = json.loads((VOICE / "takes.json").read_text(encoding="utf-8"))
    picks_file = ROOT / "voice" / "picks.json"
    picks = json.loads(picks_file.read_text(encoding="utf-8")) if picks_file.exists() else {}
    replace = picks.get("replace", {})  # 原句 id → 替代句 id
    t = LEAD
    out, files, prev_scene = [], [], None
    for ln in lines:
        if ln.get("alt"):
            continue
        use = replace.get(ln["id"], ln["id"])
        src = next(x for x in lines if x["id"] == use)
        cands = takes[use]
        n = picks.get("takes", {}).get(use)
        take = next(c for c in cands if c["n"] == n) if n else max(cands, key=lambda c: c["sim"])
        if prev_scene is not None:
            t += SCENE_GAP if ln["scene"] != prev_scene else GAP
        words = [{"w": w["w"], "start": round(t + w["start"], 3), "end": round(t + w["end"], 3)} for w in take["words"]]
        out.append({"id": ln["id"], "scene": ln["scene"], "display": src["display"], "wav": take["wav"],
                    "take": take["n"], "start": round(t, 3), "dur": take["dur"], "words": words})
        files.append((t, take["wav"]))
        t += take["dur"]
        prev_scene = ln["scene"]
    total = round(t + TAIL, 2)
    (ROOT / "timeline.json").write_text(json.dumps({"total": total, "lines": out}, ensure_ascii=False, indent=1),
                                        encoding="utf-8")
    # 串成一條旁白：每段以 adelay 放到絕對時間後混合
    inputs, filters = [], []
    for i, (start, wav) in enumerate(files):
        inputs += ["-i", wav]
        ms = int(start * 1000)
        filters.append(f"[{i}]adelay={ms}|{ms}[a{i}]")
    mix = "".join(f"[a{i}]" for i in range(len(files)))
    filters.append(f"{mix}amix=inputs={len(files)}:normalize=0,apad=whole_dur={total}[out]")
    subprocess.run(["ffmpeg", "-y", "-v", "error", *inputs, "-filter_complex", ";".join(filters), "-map", "[out]",
                    "-ar", "48000", "-ac", "2", str(ROOT / "voice" / "narration.wav")], check=True)
    for x in out:
        print(f"{x['start']:7.2f}s  {x['id']:7} #{x['take']}  {x['display']}")
    print(f"總長 {total} 秒 → timeline.json、voice/narration.wav")


if __name__ == "__main__":
    main()
