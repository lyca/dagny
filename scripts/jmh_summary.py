#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# https://www.apache.org/licenses/LICENSE-2.0
"""
Generate compact Markdown comparison tables from JMH JSON results.

Usage:
    python3 -u scripts/jmh_summary.py [--show-median] [--median-ratios] [--fail-on-alloc-regression PCT] <results.json> [baseline.json]

Features:
- Compares Dagný vs. Saxon-HE vs. JDK Xalan / JDK DOM with speedup ratios (>1.0x = faster), optionally based on medians (--median-ratios)
- Reports primary latency/throughput score, symmetric Dagný/Saxon flattened rawData medians (--show-median), 99.9% CI percentage, and gc.alloc.rate.norm (KiB/op)
- Highlights noisy measurements with a warning flag when CI > 25%
- Optionally computes before/after time and allocation deltas (Δ Baseline, Δ Alloc) against a baseline JMH JSON file,
  with scenario-level fallback (~) when a new Dagný variant wins a scenario
- Optionally enforces a deterministic allocation regression gate (--fail-on-alloc-regression)
"""

from __future__ import annotations

import argparse
import json
import math
import re
import statistics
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
    median: Optional[float]
    alloc_bytes: Optional[float]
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

    @property
    def alloc_kib(self) -> Optional[float]:
        if self.alloc_bytes is None:
            return None
        return self.alloc_bytes / 1024.0


def parse_float(value: object) -> float:
    if value is None:
        return float("nan")
    try:
        return float(value)
    except (TypeError, ValueError):
        return float("nan")


def extract_median(primary: Dict[str, object]) -> Optional[float]:
    raw_data = primary.get("rawData")
    if not isinstance(raw_data, list):
        return None
    samples: List[float] = []
    for item in raw_data:
        if isinstance(item, list):
            for val in item:
                parsed = parse_float(val)
                if math.isfinite(parsed):
                    samples.append(parsed)
        else:
            parsed = parse_float(item)
            if math.isfinite(parsed):
                samples.append(parsed)
    if not samples:
        return None
    return statistics.median(samples)


def extract_alloc_bytes(secondary: Dict[str, dict]) -> Optional[float]:
    metric = secondary.get("gc.alloc.rate.norm")
    if not isinstance(metric, dict):
        return None
    raw = parse_float(metric.get("score"))
    if not math.isfinite(raw):
        return None
    unit = str(metric.get("scoreUnit", "B/op")).strip()
    if unit.startswith("B/"):
        return raw
    if unit.startswith("KB/") or unit.startswith("KiB/"):
        return raw * 1024.0
    if unit.startswith("MB/") or unit.startswith("MiB/"):
        return raw * 1024.0 * 1024.0
    if unit.startswith("GB/") or unit.startswith("GiB/"):
        return raw * 1024.0 * 1024.0 * 1024.0
    return raw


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
                median=extract_median(primary),
                alloc_bytes=extract_alloc_bytes(secondary),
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


def effective_score(entry: Entry, use_median: bool = False) -> float:
    if use_median and entry.median is not None and not math.isnan(entry.median):
        return entry.median
    return entry.score


def speedup_ratio(entry: Entry, reference: Optional[Entry], use_median: bool = False) -> Optional[float]:
    """Return >1.0 when `entry` is faster than `reference`."""
    if reference is None:
        return None
    if entry.mode != reference.mode or entry.score_unit != reference.score_unit:
        return None
    if (
        use_median
        and entry.median is not None
        and reference.median is not None
        and not math.isnan(entry.median)
        and not math.isnan(reference.median)
    ):
        lhs, rhs = entry.median, reference.median
    else:
        lhs, rhs = entry.score, reference.score
    if lhs == 0.0 or rhs == 0.0 or math.isnan(lhs) or math.isnan(rhs):
        return None
    if entry.higher_is_better:
        return lhs / rhs
    return rhs / lhs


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


def format_median(entry: Entry, include_unit: bool = False) -> str:
    if entry.median is None or math.isnan(entry.median):
        return "-"
    med_str = format_number(entry.median)
    if include_unit and entry.score_unit:
        return f"{med_str} {entry.score_unit}"
    return med_str


def format_baseline_delta(entry: Entry, base: Optional[Entry], fallback: bool = False) -> str:
    if base is None or base.score == 0.0 or math.isnan(entry.score) or math.isnan(base.score):
        return "-"
    if entry.mode != base.mode or entry.score_unit != base.score_unit:
        return "unit-mismatch"
    pct = ((entry.score - base.score) / base.score) * 100.0
    suffix = "~" if fallback else ""
    if abs(pct) < 0.05:
        return f"0.0%{suffix}"
    improved = pct > 0 if entry.higher_is_better else pct < 0
    marker = "faster" if improved else "slower"
    return f"{pct:+.1f}% ({marker}){suffix}"


def format_alloc_delta(entry: Entry, base: Optional[Entry], fallback: bool = False) -> str:
    if (
        base is None
        or entry.alloc_bytes is None
        or base.alloc_bytes is None
        or base.alloc_bytes <= 0.0
        or math.isnan(entry.alloc_bytes)
        or math.isnan(base.alloc_bytes)
    ):
        return "-"
    pct = ((entry.alloc_bytes - base.alloc_bytes) / base.alloc_bytes) * 100.0
    suffix = "~" if fallback else ""
    if abs(pct) < 0.05:
        return f"0.0%{suffix}"
    marker = "less" if pct < 0 else "more"
    return f"{pct:+.1f}% ({marker}){suffix}"


def find_alloc_regressions(
    entries: List[Entry],
    baseline_map: Dict[Tuple[str, str, Tuple[Tuple[str, str], ...]], Entry],
    threshold_pct: float,
) -> List[Tuple[Entry, Entry, float]]:
    """Return Dagný entries whose gc.alloc.rate.norm increased by more than threshold_pct%."""
    regressions: List[Tuple[Entry, Entry, float]] = []
    for entry in entries:
        if classify_engine(entry.class_name, entry.method_name) != "Dagný":
            continue
        base = baseline_map.get(entry.key)
        if base is None or entry.alloc_bytes is None or base.alloc_bytes is None or base.alloc_bytes <= 0.0:
            continue
        pct = ((entry.alloc_bytes - base.alloc_bytes) / base.alloc_bytes) * 100.0
        if pct > threshold_pct:
            regressions.append((entry, base, pct))
    return regressions


def pick_primary_engine_entry(entries: List[Entry], engine: str, use_median: bool = False) -> Optional[Entry]:
    """Select the representative entry for an engine within a scenario group (best score if multiple)."""
    matches = [e for e in entries if classify_engine(e.class_name, e.method_name) == engine]
    if not matches:
        return None
    if len(matches) == 1:
        return matches[0]
    # Prefer the fastest variant for the executive summary table
    if matches[0].higher_is_better:
        return max(matches, key=lambda e: effective_score(e, use_median))
    return min(matches, key=lambda e: effective_score(e, use_median))


def build_scenario_buckets(
    entries: List[Entry],
) -> OrderedDict[Tuple[str, Tuple[Tuple[str, str], ...], str, str], List[Entry]]:
    buckets: OrderedDict[Tuple[str, Tuple[Tuple[str, str], ...], str, str], List[Entry]] = OrderedDict()
    for entry in entries:
        grp = scenario_group(entry.class_name, entry.method_name)
        bucket_key = (entry.class_name, entry.params, entry.mode, grp)
        buckets.setdefault(bucket_key, []).append(entry)
    return buckets


def render_markdown(
    entries: List[Entry],
    results_path: Path,
    baseline_entries: List[Entry],
    baseline_map: Dict[Tuple[str, str, Tuple[Tuple[str, str], ...]], Entry],
    baseline_path: Optional[Path],
    show_median: bool = False,
    median_ratios: bool = False,
) -> str:
    lines: List[str] = []
    has_baseline = baseline_path is not None

    lines.append("# JMH Benchmark Summary")
    lines.append("")
    lines.append(f"- **Results:** `{results_path}` ({len(entries)} benchmarks)")
    if baseline_path is not None:
        lines.append(f"- **Baseline:** `{baseline_path}` ({len(baseline_map)} benchmarks)")
        lines.append(
            "- **Baseline fallback:** `~` marks deltas compared against the best Dagný variant "
            "for the same scenario in the baseline when the winning method has no 1:1 baseline entry."
        )
    if median_ratios:
        lines.append("- **Ratio convention:** `> 1.00x` means faster than the referenced engine (computed from `rawData` medians via `--median-ratios`).")
    else:
        lines.append("- **Ratio convention:** `> 1.00x` means faster than the referenced engine.")
    lines.append(f"- **Noise threshold:** CI warning (`⚠`) when `scoreError / score > {CI_WARNING_THRESHOLD_PCT:.0f}%`.")
    lines.append("")

    # Group by (class_name, params, mode, scenario)
    scenario_buckets = build_scenario_buckets(entries)
    baseline_scenario_buckets = build_scenario_buckets(baseline_entries) if has_baseline else OrderedDict()

    vs_saxon_header = "vs Saxon (med)" if median_ratios else "vs Saxon"
    vs_xalan_header = "vs Xalan/DOM (med)" if median_ratios else "vs Xalan/DOM"

    # 1. Cross-Engine Comparison Summary (only scenarios with Dagný + at least one external engine)
    summary_rows: List[List[str]] = []
    for bucket_key, bucket in scenario_buckets.items():
        cls, params, _mode, grp = bucket_key
        dagny = pick_primary_engine_entry(bucket, "Dagný", use_median=median_ratios)
        saxon = pick_primary_engine_entry(bucket, "Saxon-HE", use_median=median_ratios)
        xalan = pick_primary_engine_entry(bucket, "JDK Xalan", use_median=median_ratios) or pick_primary_engine_entry(
            bucket, "JDK DOM", use_median=median_ratios
        )
        if dagny is None or (saxon is None and xalan is None):
            continue
        label = f"{cls.removesuffix('Benchmark')} · {grp}"
        if params:
            label += f" ({dagny.params_str})"
        row = [
            label,
            format_score(dagny),
        ]
        if show_median:
            row.append(format_median(dagny))
        row.append(format_score(saxon) if saxon else "-")
        if show_median:
            row.append(format_median(saxon) if saxon else "-")
        row.extend(
            [
                format_score(xalan) if xalan else "-",
                format_ratio(speedup_ratio(dagny, saxon, use_median=median_ratios)),
                format_ratio(speedup_ratio(dagny, xalan, use_median=median_ratios)),
                format_alloc(dagny.alloc_kib),
                format_alloc(saxon.alloc_kib) if saxon else "-",
                format_ci(dagny),
            ]
        )
        if has_baseline:
            base_entry = baseline_map.get(dagny.key)
            is_fallback = False
            if base_entry is None:
                base_bucket = baseline_scenario_buckets.get(bucket_key, [])
                base_entry = pick_primary_engine_entry(base_bucket, "Dagný", use_median=median_ratios)
                is_fallback = base_entry is not None
            row.append(format_baseline_delta(dagny, base_entry, fallback=is_fallback))
            row.append(format_alloc_delta(dagny, base_entry, fallback=is_fallback))
        summary_rows.append(row)

    if summary_rows:
        lines.append("## Cross-Engine Comparison (Best Dagný Variant vs. Saxon-HE & JDK Xalan/DOM)")
        lines.append("")
        headers = [
            "Scenario",
            "Dagný",
        ]
        if show_median:
            headers.append("Dagný Median")
        headers.append("Saxon-HE")
        if show_median:
            headers.append("Saxon Median")
        headers.extend(
            [
                "JDK Xalan / DOM",
                vs_saxon_header,
                vs_xalan_header,
                "Dagný KiB/op",
                "Saxon KiB/op",
                "Dagný CI",
            ]
        )
        if has_baseline:
            headers.extend(["Δ Baseline", "Δ Alloc"])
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
        headers = ["Method", "Engine", "Params", "Score", "Median", "CI %", vs_saxon_header, vs_xalan_header, "Alloc (KiB/op)"]
        if has_baseline:
            headers.extend(["Δ Baseline", "Δ Alloc"])
        aligns = ["---", "---", "---", "---:", "---:", "---:", "---:", "---:", "---:"]
        if has_baseline:
            aligns.extend(["---:", "---:"])
        lines.append("| " + " | ".join(headers) + " |")
        lines.append("| " + " | ".join(aligns) + " |")
        for entry in cls_entries:
            grp = scenario_group(entry.class_name, entry.method_name)
            bucket = scenario_buckets[(entry.class_name, entry.params, entry.mode, grp)]
            saxon_ref = pick_primary_engine_entry(bucket, "Saxon-HE", use_median=median_ratios)
            xalan_ref = pick_primary_engine_entry(bucket, "JDK Xalan", use_median=median_ratios) or pick_primary_engine_entry(
                bucket, "JDK DOM", use_median=median_ratios
            )
            engine = classify_engine(entry.class_name, entry.method_name)
            vs_saxon = "-" if engine == "Saxon-HE" else format_ratio(speedup_ratio(entry, saxon_ref, use_median=median_ratios))
            vs_xalan = "-" if engine in ("JDK Xalan", "JDK DOM") else format_ratio(speedup_ratio(entry, xalan_ref, use_median=median_ratios))
            row = [
                f"`{entry.method_name}`",
                engine,
                entry.params_str,
                format_score(entry),
                format_median(entry),
                format_ci(entry),
                vs_saxon,
                vs_xalan,
                format_alloc(entry.alloc_kib),
            ]
            if has_baseline:
                base_entry = baseline_map.get(entry.key)
                row.append(format_baseline_delta(entry, base_entry))
                row.append(format_alloc_delta(entry, base_entry))
            lines.append("| " + " | ".join(row) + " |")
        lines.append("")

    # 3. CI Warnings Section
    noisy = [e for e in entries if e.ci_pct is not None and e.ci_pct > CI_WARNING_THRESHOLD_PCT]
    if noisy:
        lines.append(f"## ⚠ High-Variance Benchmarks (CI > {CI_WARNING_THRESHOLD_PCT:.0f}%)")
        lines.append("")
        for e in sorted(noisy, key=lambda x: x.ci_pct or 0.0, reverse=True):
            param_tag = f" [{e.params_str}]" if e.params else ""
            median_tag = f", median {format_median(e, include_unit=True)}" if e.median is not None else ""
            lines.append(
                f"- `{e.class_name}.{e.method_name}`{param_tag}: "
                f"{format_score(e)}{median_tag} (CI **{e.ci_pct:.1f}%**, forks={e.forks}, threads={e.threads})"
            )
        lines.append("")

    return "\n".join(lines)


def parse_args(argv: List[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        prog="jmh_summary.py",
        description="Generate compact Markdown comparison tables from JMH JSON results.",
    )
    parser.add_argument(
        "results",
        type=Path,
        help="Path to the JMH JSON results file.",
    )
    parser.add_argument(
        "baseline",
        nargs="?",
        type=Path,
        default=None,
        help="Optional path to a baseline JMH JSON file for before/after delta reporting.",
    )
    parser.add_argument(
        "--show-median",
        action="store_true",
        help="Also display symmetric Dagný Median and Saxon Median columns in the Cross-Engine Comparison summary table.",
    )
    parser.add_argument(
        "--median-ratios",
        action="store_true",
        help=(
            "Compute vs Saxon and vs Xalan/DOM speedup ratios (and best-variant selection) from rawData medians "
            "instead of arithmetic means (falls back to mean when rawData is unavailable)."
        ),
    )
    parser.add_argument(
        "--fail-on-alloc-regression",
        type=float,
        default=None,
        metavar="PCT",
        help=(
            "Exit with code 1 if any Dagný benchmark allocates more than PCT%% more B/op "
            "(gc.alloc.rate.norm) than in the baseline."
        ),
    )
    return parser.parse_args(argv)


def main(argv: List[str]) -> int:
    args = parse_args(argv[1:])

    results_path: Path = args.results
    if not results_path.is_file():
        print(f"Error: results file not found: {results_path}", file=sys.stderr)
        return 1

    baseline_path: Optional[Path] = args.baseline
    baseline_entries: List[Entry] = []
    baseline_map: Dict[Tuple[str, str, Tuple[Tuple[str, str], ...]], Entry] = {}
    if baseline_path is not None:
        if not baseline_path.is_file():
            print(f"Error: baseline file not found: {baseline_path}", file=sys.stderr)
            return 1
        baseline_entries = load_jmh_json(baseline_path)
        for entry in baseline_entries:
            baseline_map[entry.key] = entry

    if args.fail_on_alloc_regression is not None:
        if baseline_path is None:
            print("Error: --fail-on-alloc-regression requires a baseline JSON file.", file=sys.stderr)
            return 1
        if not math.isfinite(args.fail_on_alloc_regression) or args.fail_on_alloc_regression < 0.0:
            print("Error: --fail-on-alloc-regression must be a non-negative number.", file=sys.stderr)
            return 1

    entries = load_jmh_json(results_path)
    print(
        render_markdown(
            entries,
            results_path,
            baseline_entries,
            baseline_map,
            baseline_path,
            show_median=args.show_median,
            median_ratios=args.median_ratios,
        )
    )

    if args.fail_on_alloc_regression is not None:
        regressions = find_alloc_regressions(entries, baseline_map, args.fail_on_alloc_regression)
        if regressions:
            print(
                f"\nALLOCATION REGRESSION DETECTED (> {args.fail_on_alloc_regression:.1f}% increase in gc.alloc.rate.norm):",
                file=sys.stderr,
            )
            for entry, base, pct in sorted(regressions, key=lambda r: r[2], reverse=True):
                param_tag = f" [{entry.params_str}]" if entry.params else ""
                print(
                    f"- {entry.class_name}.{entry.method_name}{param_tag}: "
                    f"{format_alloc(base.alloc_kib)} KiB/op -> {format_alloc(entry.alloc_kib)} KiB/op ({pct:+.1f}%)",
                    file=sys.stderr,
                )
            return 1

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
