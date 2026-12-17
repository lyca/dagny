#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# https://www.apache.org/licenses/LICENSE-2.0
"""
Generate compact Markdown comparison tables from JMH JSON results.

Usage:
    python3 -u scripts/jmh_summary.py <results.json> [baseline.json]

Features:
- Compares Dagný vs. Saxon-HE vs. JDK Xalan / JDK DOM with speedup ratios (>1.0x = faster)
- Reports primary latency/throughput score, 99.9% CI percentage, and gc.alloc.rate.norm (KiB/op)
- Highlights noisy measurements with a warning flag when CI > 25%
- Optionally computes before/after deltas against a baseline JMH JSON file
"""

from __future__ import annotations

import json
import math
import re
import sys
from collections import OrderedDict
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Tuple

CI_WARNING_THRESHOLD_PCT = 25.0


@dataclass(frozen=True)
class Entry:
    benchmark: str
    class_name: str
    method_name: str
    mode: str
    params: Tuple[Tuple[str, str], ...]
    score: float
    score_error: float
    score_unit: str
    alloc_kib: Optional[float]
    forks: int
    threads: int

    @property
    def key(self) -> Tuple[str, str, Tuple[Tuple[str, str], ...]]:
        return (self.benchmark, self.mode, self.params)

    @property
    def params_str(self) -> str:
        if not self.params:
            return "-"
        return ", ".join(f"{k}={v}" for k, v in self.params)

    @property
    def higher_is_better(self) -> bool:
        return self.mode == "thrpt"

    @property
    def ci_pct(self) -> Optional[float]:
        if math.isnan(self.score_error) or self.score == 0.0:
            return None
        return abs(self.score_error / self.score) * 100.0


def parse_float(value: object) -> float:
    if value is None:
        return float("nan")
    try:
        return float(value)
    except (TypeError, ValueError):
        return float("nan")


def extract_alloc_kib(secondary: Dict[str, dict]) -> Optional[float]:
    metric = secondary.get("gc.alloc.rate.norm")
    if not isinstance(metric, dict):
        return None
    raw = parse_float(metric.get("score"))
    if math.isnan(raw):
        return None
    unit = str(metric.get("scoreUnit", "B/op")).strip()
    if unit.startswith("B/"):
        return raw / 1024.0
    if unit.startswith("KB/") or unit.startswith("KiB/"):
        return raw
    if unit.startswith("MB/") or unit.startswith("MiB/"):
        return raw * 1024.0
    return raw / 1024.0


def load_jmh_json(path: Path) -> List[Entry]:
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, list):
        raise ValueError(f"Expected JSON array in {path}")
    entries: List[Entry] = []
    for item in data:
        fqn = str(item["benchmark"])
        parts = fqn.rsplit(".", 2)
        if len(parts) >= 2:
            class_name, method_name = parts[-2], parts[-1]
        else:
            class_name, method_name = "", fqn
        raw_params = item.get("params") or {}
        params = tuple(sorted((str(k), str(v)) for k, v in raw_params.items()))
        primary = item.get("primaryMetric") or {}
        secondary = item.get("secondaryMetrics") or {}
        entries.append(
            Entry(
                benchmark=fqn,
                class_name=class_name,
                method_name=method_name,
                mode=str(item.get("mode", "avgt")),
                params=params,
                score=parse_float(primary.get("score")),
                score_error=parse_float(primary.get("scoreError")),
                score_unit=str(primary.get("scoreUnit", "")),
                alloc_kib=extract_alloc_kib(secondary),
                forks=int(item.get("forks", 0) or 0),
                threads=int(item.get("threads", 1) or 1),
            )
        )
    return entries


def classify_engine(class_name: str, method_name: str) -> str:
    lower = method_name.lower()
    if "saxon" in lower:
        return "Saxon-HE"
    if "xalan" in lower or (class_name == "TransformationBenchmark" and lower.startswith("jdk")):
        return "JDK Xalan"
    if lower.startswith("dom") or "standarddom" in lower or lower.startswith("jdk"):
        return "JDK DOM"
    if lower.startswith("legacy"):
        return "Legacy"
    return "Dagný"


def scenario_group(class_name: str, method_name: str) -> str:
    """Map benchmark methods to a comparable cross-engine scenario name."""
    if class_name == "TransformationBenchmark":
        if "InMemory" in method_name:
            return "In-Memory"
        return "End-to-End"
    if class_name == "StreamingThroughputBenchmark":
        return "Catalog Stream vs In-Memory"
    if class_name == "LargeDocumentOffHeapBenchmark":
        return "Ingestion" if method_name.startswith("ingest") else "Transform"
    if class_name == "ConcurrentTransformationBenchmark":
        return "Dynamic QNames" if "DynamicQNames" in method_name else "Catalog"
    if class_name == "VirtualThreadFanOutBenchmark":
        return "Regex Fan-Out" if "Regex" in method_name else "Order Fan-Out"
    if class_name == "CompilerLoadingBenchmark":
        if "Compile" in method_name or "NewTemplates" in method_name:
            return "Full Compile"
        return "Ingestion / Loader"
    if class_name == "XmlIngestionBenchmark":
        return "XML Ingestion"
    if class_name == "AxisNavigationBenchmark":
        for axis in ("Descendant", "Child", "FollowingSibling", "Attribute", "TextExtraction"):
            if axis in method_name:
                return axis
    # Generic prefix stripping for Xslt30FeatureBenchmark, PatternAndKeyDispatchBenchmark, etc.
    stripped = re.sub(r"^(dagny|saxon|jdkXalan|jdk|dom)", "", method_name)
    return stripped if stripped else method_name


def speedup_ratio(entry: Entry, reference: Optional[Entry]) -> Optional[float]:
    """Return >1.0 when `entry` is faster than `reference`."""
    if reference is None or reference.score == 0.0 or entry.score == 0.0:
        return None
    if math.isnan(entry.score) or math.isnan(reference.score):
        return None
    if entry.mode != reference.mode or entry.score_unit != reference.score_unit:
        return None
    if entry.higher_is_better:
        return entry.score / reference.score
    return reference.score / entry.score


def format_number(value: float) -> str:
    if math.isnan(value):
        return "NaN"
    abs_v = abs(value)
    if abs_v >= 1000.0:
        return f"{value:,.1f}"
    if abs_v >= 10.0:
        return f"{value:.2f}"
    return f"{value:.3f}"


def format_score(entry: Entry) -> str:
    score_str = format_number(entry.score)
    if math.isnan(entry.score_error):
        return f"{score_str} {entry.score_unit}"
    err_str = format_number(entry.score_error)
    return f"{score_str} ± {err_str} {entry.score_unit}"


def format_ci(entry: Entry) -> str:
    pct = entry.ci_pct
    if pct is None:
        return "n/a"
    if pct > CI_WARNING_THRESHOLD_PCT:
        return f"⚠ {pct:.1f}%"
    return f"{pct:.1f}%"


def format_ratio(ratio: Optional[float]) -> str:
    if ratio is None:
        return "-"
    return f"{ratio:.2f}x"


def format_alloc(alloc_kib: Optional[float]) -> str:
    if alloc_kib is None:
        return "-"
    if alloc_kib >= 1024.0:
        return f"{alloc_kib:,.1f}"
    if alloc_kib >= 10.0:
        return f"{alloc_kib:.1f}"
    return f"{alloc_kib:.2f}"


def format_baseline_delta(entry: Entry, base: Optional[Entry]) -> str:
    if base is None or base.score == 0.0 or math.isnan(entry.score) or math.isnan(base.score):
        return "-"
    if entry.mode != base.mode or entry.score_unit != base.score_unit:
        return "unit-mismatch"
    pct = ((entry.score - base.score) / base.score) * 100.0
    if abs(pct) < 0.05:
        return "0.0%"
    improved = pct > 0 if entry.higher_is_better else pct < 0
    marker = "faster" if improved else "slower"
    return f"{pct:+.1f}% ({marker})"


def pick_primary_engine_entry(entries: List[Entry], engine: str) -> Optional[Entry]:
    """Select the representative entry for an engine within a scenario group (best score if multiple)."""
    matches = [e for e in entries if classify_engine(e.class_name, e.method_name) == engine]
    if not matches:
        return None
    if len(matches) == 1:
        return matches[0]
    # Prefer the fastest variant for the executive summary table
    if matches[0].higher_is_better:
        return max(matches, key=lambda e: e.score)
    return min(matches, key=lambda e: e.score)


def render_markdown(
    entries: List[Entry],
    results_path: Path,
    baseline_map: Dict[Tuple[str, str, Tuple[Tuple[str, str], ...]], Entry],
    baseline_path: Optional[Path],
) -> str:
    lines: List[str] = []
    has_baseline = baseline_path is not None

    lines.append("# JMH Benchmark Summary")
    lines.append("")
    lines.append(f"- **Results:** `{results_path}` ({len(entries)} benchmarks)")
    if baseline_path is not None:
        lines.append(f"- **Baseline:** `{baseline_path}` ({len(baseline_map)} benchmarks)")
    lines.append("- **Ratio convention:** `> 1.00x` means faster than the referenced engine.")
    lines.append(f"- **Noise threshold:** CI warning (`⚠`) when `scoreError / score > {CI_WARNING_THRESHOLD_PCT:.0f}%`.")
    lines.append("")

    # Group by (class_name, params, mode, scenario)
    scenario_buckets: OrderedDict[Tuple[str, Tuple[Tuple[str, str], ...], str, str], List[Entry]] = OrderedDict()
    for entry in entries:
        grp = scenario_group(entry.class_name, entry.method_name)
        bucket_key = (entry.class_name, entry.params, entry.mode, grp)
        scenario_buckets.setdefault(bucket_key, []).append(entry)

    # 1. Cross-Engine Comparison Summary (only scenarios with Dagný + at least one external engine)
    summary_rows: List[List[str]] = []
    for (cls, params, _mode, grp), bucket in scenario_buckets.items():
        dagny = pick_primary_engine_entry(bucket, "Dagný")
        saxon = pick_primary_engine_entry(bucket, "Saxon-HE")
        xalan = pick_primary_engine_entry(bucket, "JDK Xalan") or pick_primary_engine_entry(bucket, "JDK DOM")
        if dagny is None or (saxon is None and xalan is None):
            continue
        label = f"{cls.removesuffix('Benchmark')} · {grp}"
        if params:
            label += f" ({dagny.params_str})"
        row = [
            label,
            format_score(dagny),
            format_score(saxon) if saxon else "-",
            format_score(xalan) if xalan else "-",
            format_ratio(speedup_ratio(dagny, saxon)),
            format_ratio(speedup_ratio(dagny, xalan)),
            format_alloc(dagny.alloc_kib),
            format_alloc(saxon.alloc_kib) if saxon else "-",
            format_ci(dagny),
        ]
        if has_baseline:
            row.append(format_baseline_delta(dagny, baseline_map.get(dagny.key)))
        summary_rows.append(row)

    if summary_rows:
        lines.append("## Cross-Engine Comparison (Best Dagný Variant vs. Saxon-HE & JDK Xalan/DOM)")
        lines.append("")
        headers = [
            "Scenario",
            "Dagný",
            "Saxon-HE",
            "JDK Xalan / DOM",
            "vs Saxon",
            "vs Xalan/DOM",
            "Dagný KiB/op",
            "Saxon KiB/op",
            "Dagný CI",
        ]
        if has_baseline:
            headers.append("Δ Baseline")
        lines.append("| " + " | ".join(headers) + " |")
        lines.append("| " + " | ".join(["---"] + ["---:"] * (len(headers) - 1)) + " |")
        for row in summary_rows:
            lines.append("| " + " | ".join(row) + " |")
        lines.append("")

    # 2. Detailed Per-Class Breakdown
    by_class: OrderedDict[str, List[Entry]] = OrderedDict()
    for entry in entries:
        by_class.setdefault(entry.class_name, []).append(entry)

    lines.append("## Detailed Results by Benchmark Class")
    lines.append("")
    for cls, cls_entries in by_class.items():
        lines.append(f"### `{cls}`")
        lines.append("")
        headers = ["Method", "Engine", "Params", "Score", "CI %", "vs Saxon", "vs Xalan/DOM", "Alloc (KiB/op)"]
        if has_baseline:
            headers.append("Δ Baseline")
        lines.append("| " + " | ".join(headers) + " |")
        lines.append("| " + " | ".join(["---", "---", "---", "---:", "---:", "---:", "---:", "---:"] + (["---:"] if has_baseline else [])) + " |")
        for entry in cls_entries:
            grp = scenario_group(entry.class_name, entry.method_name)
            bucket = scenario_buckets[(entry.class_name, entry.params, entry.mode, grp)]
            saxon_ref = pick_primary_engine_entry(bucket, "Saxon-HE")
            xalan_ref = pick_primary_engine_entry(bucket, "JDK Xalan") or pick_primary_engine_entry(bucket, "JDK DOM")
            engine = classify_engine(entry.class_name, entry.method_name)
            vs_saxon = "-" if engine == "Saxon-HE" else format_ratio(speedup_ratio(entry, saxon_ref))
            vs_xalan = "-" if engine in ("JDK Xalan", "JDK DOM") else format_ratio(speedup_ratio(entry, xalan_ref))
            row = [
                f"`{entry.method_name}`",
                engine,
                entry.params_str,
                format_score(entry),
                format_ci(entry),
                vs_saxon,
                vs_xalan,
                format_alloc(entry.alloc_kib),
            ]
            if has_baseline:
                row.append(format_baseline_delta(entry, baseline_map.get(entry.key)))
            lines.append("| " + " | ".join(row) + " |")
        lines.append("")

    # 3. CI Warnings Section
    noisy = [e for e in entries if e.ci_pct is not None and e.ci_pct > CI_WARNING_THRESHOLD_PCT]
    if noisy:
        lines.append(f"## ⚠ High-Variance Benchmarks (CI > {CI_WARNING_THRESHOLD_PCT:.0f}%)")
        lines.append("")
        for e in sorted(noisy, key=lambda x: x.ci_pct or 0.0, reverse=True):
            param_tag = f" [{e.params_str}]" if e.params else ""
            lines.append(
                f"- `{e.class_name}.{e.method_name}`{param_tag}: "
                f"{format_score(e)} (CI **{e.ci_pct:.1f}%**, forks={e.forks}, threads={e.threads})"
            )
        lines.append("")

    return "\n".join(lines)


def main(argv: List[str]) -> int:
    if len(argv) not in (2, 3):
        print("Usage: python3 -u scripts/jmh_summary.py <results.json> [baseline.json]", file=sys.stderr)
        return 1

    results_path = Path(argv[1])
    if not results_path.is_file():
        print(f"Error: results file not found: {results_path}", file=sys.stderr)
        return 1

    baseline_path: Optional[Path] = None
    baseline_map: Dict[Tuple[str, str, Tuple[Tuple[str, str], ...]], Entry] = {}
    if len(argv) == 3:
        baseline_path = Path(argv[2])
        if not baseline_path.is_file():
            print(f"Error: baseline file not found: {baseline_path}", file=sys.stderr)
            return 1
        for entry in load_jmh_json(baseline_path):
            baseline_map[entry.key] = entry

    entries = load_jmh_json(results_path)
    print(render_markdown(entries, results_path, baseline_map, baseline_path))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
