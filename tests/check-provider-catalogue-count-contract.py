#!/usr/bin/env python3
"""Regression baseline from the user's redacted provider-reference capture.

It checks observed first-page discovery/count semantics using a sanitized CSV
fixture only. It is not a packet capture and is never consumed by app runtime code.
"""
import csv
from pathlib import Path

root = Path(__file__).resolve().parents[1]
path = root / "tests" / "fixtures_provider_catalogue_counts_redacted.csv"
with path.open(newline="", encoding="utf-8-sig") as handle:
    rows = list(csv.DictReader(handle))

real = [r for r in rows if r["category_id"] not in {"0", "*"}]
assert len(rows) == 157, len(rows)
assert len(real) == 155, len(real)
assert len({r["category_id"] for r in real}) == 155
assert all(int(r["page"]) == 1 for r in real)
assert all(int(r["status"]) == 200 for r in rows)
assert sum(int(r["provider_total"]) for r in real) == 122_019
assert sum(int(r["items_returned"]) for r in real) == 2_039
assert sum(int(r["secondary_memberships"]) for r in real) == 651
assert sum(int(r["series_on_page"]) > 0 and int(r["movies_on_page"]) > 0 for r in real) == 12

movie_memberships = 0
series_memberships = 0
for row in real:
    movie_samples = int(row["movies_on_page"])
    series_samples = int(row["series_on_page"])
    total = int(row["provider_total"])
    # Dominant first-page class is only an estimate for mixed categories.
    if movie_samples > series_samples:
        movie_memberships += total
    elif series_samples > movie_samples:
        series_memberships += total
    else:
        raise AssertionError(f"No dominant first-page class for route {row['category_id']}")
assert movie_memberships == 95_695, movie_memberships
assert series_memberships == 26_324, series_memberships
# All endpoints are mixed module totals and are deliberately excluded from
# category membership arithmetic; they are a separate count namespace.
all_rows = [r for r in rows if r["category_id"] in {"0", "*"}]
assert len(all_rows) == 2
assert all(int(r["provider_total"]) == 101_400 for r in all_rows)

print("PASS: provider catalogue fixture — 155 page-1 routes, 2,039 previews, 651 secondary memberships, 122,019 category memberships, 95,695/26,324 estimated Movie/Series memberships, separate 101,400 mixed VOD total")
