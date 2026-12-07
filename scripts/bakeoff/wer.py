#!/usr/bin/env python3
"""Compute normalized word error rate against plain text or final-snapshot YouTube VTT."""
import argparse
import html
import re
from pathlib import Path


def words(text):
    return re.findall(r"[a-z0-9]+(?:'[a-z0-9]+)?", html.unescape(text).lower())


def vtt_reference(path, start, end):
    blocks = re.split(r"\n\s*\n", Path(path).read_text(encoding="utf-8"))
    selected = []
    for block in blocks:
        lines = block.strip().splitlines()
        if len(lines) < 2 or "-->" not in lines[0]:
            continue
        left, right = (x.strip().split()[0] for x in lines[0].split("-->"))
        def seconds(stamp):
            h, m, s = stamp.replace(",", ".").split(":")
            return int(h) * 3600 + int(m) * 60 + float(s)
        a, b = seconds(left), seconds(right)
        # YouTube's final snapshot cues are 10 ms long; rolling cues overlap.
        if start <= a < end and 0 < b - a <= 0.011:
            selected.extend(lines[1:])
    return " ".join(re.sub(r"<[^>]*>", "", line) for line in selected)


def distance(ref, hyp):
    prev = list(range(len(hyp) + 1))
    for i, a in enumerate(ref, 1):
        row = [i]
        for j, b in enumerate(hyp, 1):
            row.append(min(row[-1] + 1, prev[j] + 1, prev[j - 1] + (a != b)))
        prev = row
    return prev[-1]


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--hyp", required=True, help="hypothesis transcript text file")
    p.add_argument("--ref", help="plain-text reference file")
    p.add_argument("--vtt", help="YouTube VTT reference with final 10 ms snapshots")
    p.add_argument("--start", type=float, default=600)
    p.add_argument("--end", type=float, default=1200)
    a = p.parse_args()
    if bool(a.ref) == bool(a.vtt):
        p.error("provide exactly one of --ref or --vtt")
    reference = Path(a.ref).read_text() if a.ref else vtt_reference(a.vtt, a.start, a.end)
    r, h = words(reference), words(Path(a.hyp).read_text())
    if not r:
        p.error("reference contains no words in the selected interval")
    edits = distance(r, h)
    print(f"reference_words={len(r)} hypothesis_words={len(h)} edits={edits} WER={edits / len(r):.5f}")


if __name__ == "__main__":
    main()
