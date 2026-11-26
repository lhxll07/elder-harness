#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""t1-parse.py — 解析 AIC 算法创新赛总决赛预选赛拟获奖名单（pdftotext -layout 抽取文本）

输入（默认）: /tmp/aic-final/01-拟获奖名单通知.txt
输出（默认）: /tmp/aic-final/scripts/t1-summary.json  机器可读统计
             stdout                                 人读摘要 + Markdown 表格

用法:
  python3 /tmp/aic-final/scripts/t1-parse.py [--input TXT] [--json OUT]

判定规则（可复现）:
  * 小节标题 = 去掉首尾空白后匹配 ^算法创新赛-\S+$ 的行；同标题在每页页眉重复，
    记录归属"该记录之前最近一次出现的标题"。
  * 页码 = 形如 "—N—" 的行；按出现顺序即 PDF 页序号（第 1 个是通知正文第 1 页，
    后续为附件第 1..158 页，故 附件页码 = PDF 页序号 - 1）。
  * 记录行 = 以 序号 + AIC-2026-######## 开头、含 获奖等级 + 是否晋级 两列的行；
    列之间至少 2 个空格，用 r'\s{2,}' 切列。
  * 少数超长姓名在 PDF 中换行，pdftotext -layout 把姓名片段排到记录行的上一行/下一行；
    脚本按"片段紧邻的记录行"规则拼回（见 merge_wrapped_names），只影响 7 条
    三等奖/优秀奖记录的成员展示，不影响任何计数。
"""
import argparse, json, re
from collections import OrderedDict, Counter

DEFAULT_IN = "/tmp/aic-final/01-拟获奖名单通知.txt"
DEFAULT_OUT = "/tmp/aic-final/scripts/t1-summary.json"

TITLE_RE = re.compile(r"^\s*(算法创新赛-\S+)\s*$")
PAGE_RE = re.compile(r"^\s*—(\d+)—\s*$")
REC_PREFIX_RE = re.compile(r"^\s*(\d+)\s+(AIC-2026-\d{8})\s*")
HEADER_RE = re.compile(r"^序号\s+参赛编号\s+团队成员\s+获奖等级\s+是否晋级$")
NOTE_RE = re.compile(r"^注：.*$")
NAME_FRAG_RE = re.compile(r"^[\u4e00-\u9fff\u00b7、]+$")
CJK_RE = re.compile(r"^[\u4e00-\u9fff\u00b7]+$")


def load_lines(path):
    raw = open(path, encoding="utf-8", newline="").read()
    assert raw.count("\r") == 0, "unexpected CR"
    form_feed = raw.count("\x0c")
    lines = [ln.replace("\x0c", "") for ln in raw.split("\n")]
    if lines and lines[-1] == "":
        lines.pop()
    return raw, lines, form_feed


def parse_record(line):
    m = REC_PREFIX_RE.match(line)
    if not m:
        return None
    serial, sid = int(m.group(1)), m.group(2)
    tokens = [t for t in re.split(r"\s{2,}", line[m.end():].strip()) if t]
    if len(tokens) < 2:
        return None
    award, promote = tokens[-2], tokens[-1]
    if promote not in ("晋级总决赛", "/"):
        return None
    return serial, sid, " ".join(tokens[:-2]), award, promote


def is_structural(line):
    s = line.strip()
    if not s:
        return True
    return bool(TITLE_RE.match(line) or PAGE_RE.match(line) or NOTE_RE.match(s)
                or HEADER_RE.match(s))


def merge_wrapped_names(lines, records):
    """把跨行姓名片段拼回对应记录（仅 7 条记录受影响）。

    片段判定：位于附件正文区（首个记录行之后）、无序号/编号、只含汉字与“·、”、
    且缩进 >= 10 个空格（即姓名列位置）。通知正文的整行标题缩进不足会被排除。
    """
    rec_lines = {r["line"] for r in records}
    first_rec_line = min(rec_lines)
    orig_empty = {r["line"]: (r["name"].strip() == "") for r in records}
    frags = []
    for i, ln in enumerate(lines, 1):
        if i <= first_rec_line or i in rec_lines or is_structural(ln):
            continue
        s = ln.strip()
        indent = len(ln) - len(ln.lstrip())
        if indent >= 10 and NAME_FRAG_RE.match(s):
            frags.append((i, s))
    prev_rec, next_rec = {}, {}
    rec_list = records  # 已按行号升序
    j = 0
    for i, _ in frags:
        while j < len(rec_list) and rec_list[j]["line"] < i:
            j += 1
        prev_rec[i] = rec_list[j - 1] if j > 0 else None
        next_rec[i] = rec_list[j] if j < len(rec_list) else None
    merged = []
    for i, s in frags:
        P, N = prev_rec[i], next_rec[i]
        if N is not None and orig_empty[N["line"]] and i < N["line"]:
            N["name"] = s + N["name"]; target = N       # 记录行上方的姓名第一段
        elif P is not None and orig_empty[P["line"]]:
            P["name"] = P["name"] + s; target = P       # 记录行下方的姓名第二段
        elif P is not None and (N is None or not orig_empty[N["line"]]) and CJK_RE.match(s):
            P["name"] = P["name"] + s; target = P       # 姓名列仅局部截断（如“罗洪”+“炯”）
        else:
            raise AssertionError("无法归属姓名片段: 行%d %r" % (i, s))
        merged.append({"fragment_line": i, "fragment": s, "record_line": target["line"],
                       "record_id": target["id"]})
    affected = sorted({m["record_line"] for m in merged})
    return merged, affected


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--input", default=DEFAULT_IN)
    ap.add_argument("--json", default=DEFAULT_OUT)
    args = ap.parse_args()
    raw, lines, form_feed = load_lines(args.input)

    page_markers = []
    for i, ln in enumerate(lines, 1):
        m = PAGE_RE.match(ln)
        if m:
            page_markers.append((i, int(m.group(1)), len(page_markers) + 1))

    first_title_line, sections, current = OrderedDict(), OrderedDict(), None
    records = []
    for i, ln in enumerate(lines, 1):
        tm = TITLE_RE.match(ln)
        if tm:
            current = tm.group(1)
            first_title_line.setdefault(current, i)
            sections.setdefault(current, [])
            continue
        rec = parse_record(ln)
        if rec and current:
            r = {"line": i, "section": current, "serial": rec[0], "id": rec[1],
                 "name": rec[2], "award": rec[3], "promote": rec[4]}
            records.append(r)
            sections[current].append(r)
    assert records, "no records parsed"

    wrapped, affected_lines = merge_wrapped_names(lines, records)
    for r in records:
        nxt = next((pm for pm in page_markers if pm[0] > r["line"]), None)
        r["printed_page"] = nxt[1] if nxt else None
        r["pdf_page"] = nxt[2] if nxt else None

    sec_rows, totals = [], Counter()
    for title, recs in sections.items():
        n = len(recs)
        promotes = [r for r in recs if r["promote"] == "晋级总决赛"]
        others = [r for r in recs if r["promote"] == "/"]
        award_c = Counter(r["award"] for r in recs)
        serials = [r["serial"] for r in recs]
        ser_set = set(serials)
        pserials = [r["serial"] for r in promotes]
        sec_rows.append({
            "title": title, "first_title_line": first_title_line[title],
            "first_line": recs[0]["line"], "last_line": recs[-1]["line"],
            "first_printed_page": recs[0]["printed_page"],
            "last_printed_page": recs[-1]["printed_page"],
            "count": n, "promoted": len(promotes), "other": len(others),
            "promote_ratio_pct": round(100.0 * len(promotes) / n, 2),
            "award_counts": {k: award_c.get(k, 0) for k in ["待总决赛评定", "国赛三等奖", "国赛优秀奖", "/"]},
            "serial_min": min(serials), "serial_max": max(serials),
            "serial_missing": [s for s in range(1, max(serials) + 1) if s not in ser_set],
            "serial_order_monotonic": all(b == a + 1 for a, b in zip(serials, serials[1:])),
            "promoted_serial_min": min(pserials) if pserials else None,
            "promoted_serial_max": max(pserials) if pserials else None,
        })
        totals["count"] += n; totals["promoted"] += len(promotes); totals["other"] += len(others)

    violations = [(r["line"], r["id"]) for r in records
                  if (r["award"] == "待总决赛评定") != (r["promote"] == "晋级总决赛")]
    ids = [r["id"] for r in records]
    dup_ids = sorted(s for s, c in Counter(ids).items() if c > 1)
    aic_line_count = sum(1 for ln in lines if "AIC-2026-" in ln)

    TEAM_ID, TEAM_NAMES = "AIC-2026-86471901", ["刘昊鑫", "李昱均", "许宇杰"]
    TEAM_NAME_STR = "、".join(TEAM_NAMES)
    id_hits = [r for r in records if r["id"] == TEAM_ID]
    raw_occ = raw.count(TEAM_ID)
    team = id_hits[0] if id_hits else None
    team_check = {"id_occurrences_in_raw": raw_occ, "occurrences_in_records": len(id_hits)}
    group = None
    if team:
        sec_recs = sections[team["section"]]
        promoted_in_sec = [r for r in sec_recs if r["promote"] == "晋级总决赛"]
        rank = next(k + 1 for k, r in enumerate(promoted_in_sec) if r["line"] == team["line"])
        team_check.update({
            "found": True, "line": team["line"],
            "printed_page": team["printed_page"], "pdf_page": team["pdf_page"],
            "section": team["section"], "serial": team["serial"], "id": team["id"],
            "name": team["name"], "name_matches_expected": team["name"] == TEAM_NAME_STR,
            "members": team["name"].split("、"), "member_count": len(team["name"].split("、")),
            "name_all_cjk_or_sep": all(("\u4e00" <= c <= "\u9fff") or c == "、" for c in team["name"]),
            "name_anomaly_chars": [hex(ord(c)) for c in team["name"]
                                   if c in ("\u3000", "\u00a0", "\u200b", "\ufeff", "\uff0c", " ", "\t")],
            "award": team["award"], "promote": team["promote"],
            "promoted_position_in_section": rank,
            "section_promoted_count": len(promoted_in_sec),
            "id_in_section_unique": sum(1 for r in sec_recs if r["id"] == TEAM_ID) == 1,
        })
        group = {
            "section": team["section"], "promoted_count": len(promoted_in_sec),
            "promoted_serial_min": min(r["serial"] for r in promoted_in_sec),
            "promoted_serial_max": max(r["serial"] for r in promoted_in_sec),
            "promoted_id_min": min(r["id"] for r in promoted_in_sec),
            "promoted_id_max": max(r["id"] for r in promoted_in_sec),
            "team_promoted_position": rank,
        }
        group["promoted_list"] = [{"serial": r["serial"], "id": r["id"], "name": r["name"]}
                                  for r in promoted_in_sec]  # >40 时正文不展开，JSON 保留全量以便复核
    else:
        team_check["found"] = False

    summary = {
        "input": args.input,
        "file_stat": {"lines": len(lines), "bytes": len(raw.encode("utf-8")),
                      "form_feeds": form_feed, "pdf_pages": len(page_markers),
                      "attachment_pages": len(page_markers) - 1, "aic_line_count": aic_line_count},
        "sections_count": len(sections),
        "totals": {"count": totals["count"], "promoted": totals["promoted"],
                   "other": totals["other"],
                   "promote_ratio_pct": round(100.0 * totals["promoted"] / totals["count"], 2)},
        "sections": sec_rows,
        "checks": {"award_promote_violations": violations, "duplicate_ids": dup_ids,
                   "wrapped_name_fragments": wrapped,
                   "wrapped_name_fragment_count": len(wrapped),
                   "wrapped_name_records": affected_lines,
                   "wrapped_name_record_count": len(affected_lines)},
        "team_check": team_check, "same_group": group,
    }
    with open(args.json, "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=2)

    print("== 文件 ==")
    print(json.dumps(summary["file_stat"], ensure_ascii=False))
    print(f"小节数 {summary['sections_count']}；记录总数 {totals['count']}；晋级 {totals['promoted']}；其他 {totals['other']}")
    print("\n== 逐节统计 ==")
    print("| # | 小节标题 | 团队总数 | 晋级总决赛 | 其他(/) | 待总决赛评定 | 国赛三等奖 | 国赛优秀奖 | 等级(/) | 晋级率 |")
    print("|---|---|---:|---:|---:|---:|---:|---:|---:|---:|")
    for k, s in enumerate(sec_rows, 1):
        a = s["award_counts"]
        print(f"| {k} | {s['title']} | {s['count']} | {s['promoted']} | {s['other']} | "
              f"{a['待总决赛评定']} | {a['国赛三等奖']} | {a['国赛优秀奖']} | {a['/']} | {s['promote_ratio_pct']}% |")
    print(f"| — | 合计 | {totals['count']} | {totals['promoted']} | {totals['other']} | "
          f"{sum(s['award_counts']['待总决赛评定'] for s in sec_rows)} | "
          f"{sum(s['award_counts']['国赛三等奖'] for s in sec_rows)} | "
          f"{sum(s['award_counts']['国赛优秀奖'] for s in sec_rows)} | "
          f"{sum(s['award_counts']['/'] for s in sec_rows)} | {summary['totals']['promote_ratio_pct']}% |")
    print("\n== 小节序号连续性 ==")
    for s in sec_rows:
        print(f"{s['title']}: 序号 {s['serial_min']}-{s['serial_max']} 缺号={s['serial_missing'] or '无'} "
              f"阅读顺序序号严格递增={s['serial_order_monotonic']} 行 {s['first_line']}-{s['last_line']} "
              f"页 {s['first_printed_page']}-{s['last_printed_page']}")
    print("\n== 校验 ==")
    print("award/promote 不一致:", violations or "无")
    print("重复参赛编号:", dup_ids or "无")
    print(f"姓名跨行片段 {len(wrapped)} 个，涉及 {len(affected_lines)} 条记录（行号 {affected_lines}）")
    print("\n== 本队核验 ==")
    print(json.dumps(team_check, ensure_ascii=False, indent=2))
    print("\n== 同组 ==")
    g_view = dict(group)
    if g_view and len(g_view.get("promoted_list", [])) > 40:
        g_view["promoted_list"] = f"({len(group['promoted_list'])} 条，完整清单见 t1-summary.json)"
    print(json.dumps(g_view, ensure_ascii=False, indent=2))

    assert totals["count"] == len(records) == aic_line_count
    assert not violations and not dup_ids
    assert raw_occ == 1
    print(f"\n断言通过：总记录 {len(records)} = AIC 行数 {aic_line_count}；条目唯一；本队编号全文出现 {raw_occ} 次。")


if __name__ == "__main__":
    main()
