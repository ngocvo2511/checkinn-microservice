# Phase 10 step 1: merges regex-inventory-v1.tsv with the opt-in count (ai-agent-eval/target/phase10/regex-counts.tsv)
# into regex-inventory-v1.md (one row per site) and prints per-group / per-batch aggregates for the audit report.
# Usage (from checkinn/): python Docs/ai-agent/phase10-nlu-audit/render_inventory.py <inventory.tsv> <counts.tsv> <out.md>
import sys, csv
from collections import Counter, defaultdict

inv_path, counts_path, out_path = sys.argv[1:4]
def rows(path):
    with open(path, encoding="utf-8") as f:
        return list(csv.DictReader((l for l in f if not l.startswith("#")), delimiter="\t", quoting=csv.QUOTE_NONE))
inventory = rows(inv_path)
counts = {r["id"]: r for r in rows(counts_path)}
with open(counts_path, encoding="utf-8") as f:
    sentences = next(l for l in f if l.startswith("#sentences")).rstrip("\n").split("\t")
old_n, new_n = sentences[3], sentences[4]

GROUPS = {"A": "định dạng", "B": "an toàn", "C": "cách nói / ý định / ngữ cảnh", "D": "từ vựng", "E": "vá validator theo ca", "I": "hạ tầng regex"}
def cell(text): return text.replace("|", "\\|").replace("\n", " ")
def count_text(r):
    c = counts.get(r["id"])
    if not c: return "-", "-"
    if c["measured"] in ("YES", "APPROXIMATE"):
        mark = "≈" if c["measured"] == "APPROXIMATE" else ""
        return mark + c["old"], mark + c["phase10"]
    return {"NOT_MEASURABLE_SPAN": "span", "NOT_MEASURABLE_NONUSER": "n/a", "NOT_RESOLVED": "động", "NOT_COMPILABLE": "lỗi"}.get(c["measured"], c["measured"]), ""

out = [f"# Kiểm kê regex `ai-agent-service/src/main` — phase 10 bước 1\n",
       f"Sinh bởi `render_inventory.py` từ `regex-inventory-v1.tsv` (quét tĩnh, `regex_inventory.py`) và số khớp đo offline "
       f"(`Phase10RegexCountTest`): cột **cũ** = số câu người dùng (trên {old_n} câu khác nhau của mọi dataset harness trước phase 10) "
       f"mà regex khớp; cột **P10** = trên {new_n} câu của hai dataset phase 10. `≈` = regex đọc một chuỗi trung gian, đếm xấp xỉ trên "
       f"câu đã chuẩn hoá; `span` = đọc span do model trả, không đo bằng câu; `n/a` = không đọc câu người dùng (id, khóa, cấu hình); "
       f"`động` = regex dựng lúc chạy.\n",
       "| id | file:line | thành phần | loại | nhóm | đầu vào | chế độ | đề xuất | đợt | mục đích | cũ | P10 |",
       "|---|---|---|---|---|---|---|---|---|---|---:|---:|"]
agg = defaultdict(Counter)
zero = []
for r in inventory:
    old, new = count_text(r)
    out.append(f"| {r['id']} | `{r['file']}:{r['line']}` | `{cell(r['member'])}` | {cell(r['kind'])} | {r['group']} | {r['input']} | {r['modes']} | "
               f"{r['proposal']} | {r['batch']} | {cell(r['purpose'])} | {old} | {new} |")
    agg[r["group"]][r["proposal"]] += 1
    c = counts.get(r["id"])
    if c and c["measured"] == "YES" and c["old"] == "0" and c["phase10"] == "0": zero.append(r["id"])
with open(out_path, "w", encoding="utf-8", newline="\n") as f: f.write("\n".join(out) + "\n")
for g in sorted(agg): print(g, GROUPS.get(g, g), dict(agg[g]), sum(agg[g].values()))
print("measured with 0 matches in every dataset:", len(zero), " ".join(zero))
by_batch = defaultdict(lambda: [0, 0, 0])
for r in inventory:
    c = counts.get(r["id"])
    by_batch[r["batch"]][0] += 1
    if c and c["measured"] in ("YES", "APPROXIMATE"):
        by_batch[r["batch"]][1] += int(c["old"]); by_batch[r["batch"]][2] += int(c["phase10"])
for b, v in sorted(by_batch.items()): print("batch", b, "sites", v[0], "sum old matches", v[1], "sum P10 matches", v[2])
