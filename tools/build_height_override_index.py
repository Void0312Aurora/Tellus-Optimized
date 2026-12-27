#!/usr/bin/env python3
"""Merge prepared CNBH and BHDSI building aggregates for Tellus.

The generated JSON is keyed by Overture ``building_id`` (or ``feature:<id>``).
CNBH is selected whenever its aggregate is finite and positive; BHDSI is
consulted only when the CNBH aggregate is absent or empty. A partially covered
CNBH aggregate remains selected and is carried with its coverage for
traceability. Rows with neither value are retained in the decision report but
omitted from runtime ``entries`` so the existing Overture path remains intact.

Input CSV columns: key,cnbh_m,cnbh_coverage,bhdsi_m
Only ``key`` is required. Empty, zero, NaN, and non-finite values are missing.
"""

from __future__ import annotations

import argparse
import csv
import json
import math
from pathlib import Path
from typing import Any


def positive(value: str | None) -> float | None:
    if value is None or not value.strip():
        return None
    try:
        number = float(value)
    except ValueError:
        return None
    return number if math.isfinite(number) and number > 0.0 else None


def fraction(value: str | None) -> float | None:
    if value is None or not value.strip():
        return None
    try:
        number = float(value)
    except ValueError:
        return None
    return number if math.isfinite(number) and 0.0 <= number <= 1.0 else None


def build(rows: list[dict[str, str]]) -> tuple[dict[str, dict[str, float]], list[dict[str, Any]]]:
    entries: dict[str, dict[str, float]] = {}
    decisions: list[dict[str, Any]] = []
    for row_number, row in enumerate(rows, start=2):
        key = row.get("key", "").strip()
        if not key:
            raise ValueError(f"row {row_number}: missing key")
        cnbh = positive(row.get("cnbh_m"))
        coverage = fraction(row.get("cnbh_coverage"))
        bhdsi = positive(row.get("bhdsi_m"))
        if cnbh is not None:
            selected = {"heightMeters": cnbh, "heightSource": "CNBH"}
            entry: dict[str, float] = {"cnbhMeters": cnbh}
            if coverage is not None:
                entry["cnbhCoverage"] = coverage
            if bhdsi is not None:
                entry["bhdsiMeters"] = bhdsi
            entries[key] = entry
        elif bhdsi is not None:
            selected = {"heightMeters": bhdsi, "heightSource": "BHDSI_fallback"}
            entries[key] = {"bhdsiMeters": bhdsi}
        else:
            selected = {"heightMeters": None, "heightSource": None}
        decisions.append({"key": key, "row": row_number, **selected})
    return entries, decisions


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input-csv", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--decision-report", type=Path)
    args = parser.parse_args()

    with args.input_csv.open(newline="", encoding="utf-8") as stream:
        entries, decisions = build(list(csv.DictReader(stream)))
    document = {
        "schemaVersion": 1,
        "primarySource": "CNBH-10m",
        "fallbackSource": "BHDSI",
        "selectionPolicy": "CNBH finite positive aggregate first; BHDSI only when CNBH aggregate is empty; never blend partial CNBH with BHDSI",
        "entries": entries,
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(document, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if args.decision_report:
        args.decision_report.parent.mkdir(parents=True, exist_ok=True)
        args.decision_report.write_text(json.dumps({"decisions": decisions}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
