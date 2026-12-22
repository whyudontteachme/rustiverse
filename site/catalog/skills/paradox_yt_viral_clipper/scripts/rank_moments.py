import json, re, sys
from collections import defaultdict

info = json.load(open(sys.argv[1], encoding="utf-8"))
TOP = int(sys.argv[2]) if len(sys.argv) > 2 else 8
WIN = 20
score = defaultdict(float)
why = defaultdict(list)

for h in info.get("heatmap") or []:
    if h["value"] >= 0.6:
        b = int(h["start_time"]) // WIN
        score[b] += h["value"] * 3
        why[b].append(f"replay {h['value']:.2f}")

ts = re.compile(r"(?<!\d)(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?!\d)")
for c in info.get("comments") or []:
    for m in ts.finditer(c.get("text", "")):
        t = int(m.group(1) or 0) * 3600 + int(m.group(2)) * 60 + int(m.group(3))
        b = t // WIN
        score[b] += 1 + min(c.get("like_count") or 0, 500) ** 0.5
        why[b].append("komentar")

picked = []
for b, s in sorted(score.items(), key=lambda kv: -kv[1]):
    if all(abs(b - p) > 1 for p, _ in picked):
        picked.append((b, s))
    if len(picked) == TOP:
        break

for b, s in picked:
    print(f"start={max(0, b * WIN - 4)}s score={s:.1f} sinyal={sorted(set(why[b]))}")
