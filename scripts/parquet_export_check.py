# /// script
# requires-python = ">=3.11"
# dependencies = ["pyarrow>=18", "duckdb>=1.1", "polars>=1.10"]
# ///
"""Read the store's Parquet export back with three independent Parquet readers and compare every value.

    ./gradlew :core:test --tests '*TrackExportTest*'
    uv run --script scripts/parquet_export_check.py core/build/parquet-export-check

The test writes the export twice (GZIP pages in `gzip/`, uncompressed in `plain/`) and, under `expected/`, a
tab-separated copy of what the store held for each file. pyarrow (Arrow's C++ reader), DuckDB (its own reader)
and polars (its own reader, in Rust) each read every file; a value that differs, a missing column, a wrong type
or a file a reader refuses fails the check. Exit 0 when all agree.
"""
from __future__ import annotations

import math
import struct
import sys
from pathlib import Path

import duckdb
import polars as pl
import pyarrow.parquet as pq

TIMESTAMPS = {"time", "end", "arrived", "from", "until"}
STRINGS = {"label", "source", "record_id", "kind"}
METADATA = {"signal", "unit", "shape", "from", "until", "store_commit"}


def parse(column: str, text: str, dense_type: str | None):
    if text == "":
        return None
    if column in TIMESTAMPS or column == "offset_minutes":
        return int(text)
    if column in STRINGS:
        return text
    if column == "confidence" or dense_type == "float":
        return struct.unpack("f", struct.pack("f", float(text)))[0]
    if dense_type == "int":
        return int(text)
    return float(text)


def epoch_ms(value):
    if value is None:
        return None
    if isinstance(value, int):
        return value
    return int(round(value.timestamp() * 1000))


def same(a, b) -> bool:
    if a is None or b is None:
        return a is None and b is None
    if isinstance(a, float) or isinstance(b, float):
        return math.isclose(float(a), float(b), rel_tol=0, abs_tol=0) or float(a) == float(b)
    return a == b


def readers(path: Path) -> dict[str, dict[str, list]]:
    out = {}
    table = pq.read_table(path)
    out["pyarrow"] = {name: table.column(name).to_pylist() for name in table.column_names}
    con = duckdb.connect()
    rel = con.execute(f"select * from read_parquet('{path.as_posix()}')")
    names = [d[0] for d in rel.description]
    rows = rel.fetchall()
    out["duckdb"] = {name: [row[i] for row in rows] for i, name in enumerate(names)}
    frame = pl.read_parquet(path)
    out["polars"] = {name: frame[name].to_list() for name in frame.columns}
    return out


def check_file(path: Path, expected: Path, problems: list[str]) -> int:
    lines = expected.read_text(encoding="utf-8").split("\n")
    header = lines[0].split("\t")
    rows = [line.split("\t") for line in lines[1:] if line != ""]
    meta = pq.read_metadata(path)
    keys = {k.decode(): v.decode() for k, v in (meta.metadata or {}).items()}
    missing = METADATA - keys.keys()
    if missing:
        problems.append(f"{path}: metadata lacks {sorted(missing)}")
    schema = pq.read_schema(path)
    for name in header:
        if name in TIMESTAMPS and str(schema.field(name).type) != "timestamp[ms, tz=UTC]":
            problems.append(f"{path}: {name} is {schema.field(name).type}, not a UTC timestamp")
    dense_type = None
    if header == ["time", "value"]:
        dense_type = "int" if str(schema.field("value").type) == "int32" else "float"
    want = {name: [parse(name, row[i], dense_type) for row in rows] for i, name in enumerate(header)}
    for reader, columns in readers(path).items():
        if list(columns) != header:
            problems.append(f"{path} [{reader}]: columns {list(columns)}, expected {header}")
            continue
        for name in header:
            got = columns[name]
            if name in TIMESTAMPS:
                got = [epoch_ms(v) for v in got]
            if len(got) != len(want[name]):
                problems.append(f"{path} [{reader}] {name}: {len(got)} values, expected {len(want[name])}")
                continue
            wrong = [i for i, (g, w) in enumerate(zip(got, want[name])) if not same(g, w)]
            if wrong:
                i = wrong[0]
                problems.append(f"{path} [{reader}] {name}: {len(wrong)} differ, first at row {i}: {got[i]!r} != {want[name][i]!r}")
    return len(rows)


def main():
    root = Path(sys.argv[1] if len(sys.argv) > 1 else "core/build/parquet-export-check")
    problems: list[str] = []
    files = 0
    for variant in ("gzip", "plain"):
        folder = root / variant
        parquet = sorted(folder.rglob("*.parquet"))
        if not parquet:
            problems.append(f"{folder}: no Parquet files")
        for path in parquet:
            relative = path.relative_to(folder)
            expected = root / "expected" / variant / relative.with_suffix(".tsv")
            if not expected.exists():
                problems.append(f"{path}: no expected copy at {expected}")
                continue
            rows = check_file(path, expected, problems)
            files += 1
            print(f"{variant}/{relative}: {rows} rows, {path.stat().st_size} bytes, {pq.read_metadata(path).num_row_groups} row groups")
    for problem in problems:
        print("FAIL", problem)
    print(f"{files} files read by pyarrow {pq.__name__ and __import__('pyarrow').__version__}, duckdb {duckdb.__version__}, "
          f"polars {pl.__version__}: {'all values agree' if not problems else f'{len(problems)} problems'}")
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
