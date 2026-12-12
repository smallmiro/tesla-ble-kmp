"""Count Roadmo schema-2 outcomes and reply observations in a half-open time window."""

import argparse
from datetime import datetime, timedelta
import json
from pathlib import Path

CATEGORIES = ("DRIVE", "CHARGE", "LOCATION")
OUTCOMES = ("success", "uncertain", "failure", "other")
ONE_MS = timedelta(milliseconds=1)


def timestamp(value):
    instant = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if instant.tzinfo is None:
        raise ValueError("An explicit UTC offset is required")
    return instant


def summarize(paths, start, end):
    if start.tzinfo is None or end.tzinfo is None or end <= start:
        raise ValueError("Use an increasing interval with UTC offsets")
    schemas = set()
    completions = []
    queries = {key: dict.fromkeys(OUTCOMES, 0) for key in CATEGORIES}
    unverified = links = 0
    for path in dict.fromkeys(Path(path).resolve() for path in paths):
        with path.open(encoding="utf-8") as source:
            for line_number, line in enumerate(source, 1):
                try:
                    row = json.loads(line)
                    event, fields = row["event"], row["fields"]
                    at = timestamp(row["timestamp"])
                    if not isinstance(fields, dict):
                        raise ValueError()
                except (ValueError, AttributeError, TypeError, KeyError):
                    raise ValueError(f"Invalid Roadmo record on line {line_number}") from None
                if event == "ble.bootstrap" and "diagnostics_schema" in fields:
                    schemas.add(str(fields["diagnostics_schema"]))
                if not start <= at < end:
                    continue
                if event == "query.finished" and fields.get("category") in CATEGORIES:
                    category = fields["category"]
                    outcome = fields.get("outcome")
                    queries[category][outcome if outcome in OUTCOMES else "other"] += 1
                    if category == "DRIVE" and outcome == "success":
                        completions.append(at)
                elif event == "ble.link_lost":
                    links += 1
                elif (event == "infotainment_reply" and fields.get("authentication") == "gcm-failed"
                      and fields.get("fault_verification") == "unverified"
                      and fields.get("reported_fault") == "MESSAGEFAULT_ERROR_RESPONSE_MTU_EXCEEDED"):
                    unverified += 1
    if schemas != {"2"}:
        raise ValueError("Supply schema-2 files from one export, including its bootstrap record")
    completions.sort()
    gaps = ((right - left) // ONE_MS for left, right in zip(completions, completions[1:]))
    return {
        "queries": queries,
        "unverified_size_frames": unverified,
        "link_losses": links,
        "longest_drive_success_gap_ms": max(gaps, default=None),
        "leading_ms": (completions[0] - start) // ONE_MS if completions else None,
        "trailing_ms": (end - completions[-1]) // ONE_MS if completions else None,
        "window_without_drive_success_ms": None if completions else (end - start) // ONE_MS,
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("start", type=timestamp, help="Inclusive ISO time with offset")
    parser.add_argument("end", type=timestamp, help="Exclusive ISO time with offset")
    parser.add_argument("files", type=Path, nargs="+", help="All JSONL segments from a single export")
    args = parser.parse_args()
    try:
        print(json.dumps(summarize(args.files, args.start, args.end), indent=2))
    except ValueError as error:
        parser.exit(1, f"{error}\n")
