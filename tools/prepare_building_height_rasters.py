#!/usr/bin/env python3
"""Package complete native CNBH/BHDSI rasters without resampling or building IDs.

Requires locally installed numpy/rasterio. Repeat --python-libs to use existing
vendored dependencies; this tool never downloads packages. Existing output and
failed staging directories are always preserved. Every output block is checked
against its entire normalized source window before publication, then all hashes,
edge padding and deterministic independent source-pixel samples are verified.
"""
from __future__ import annotations

import argparse
import ctypes
import gzip
import hashlib
import json
import math
import os
from pathlib import Path
import random
import re
import stat
import sys
import tempfile
import time

BLOCK_SIZE = 256
ENCODING = "float32-le-gzip"
SUPPORTED_CRS = {"EPSG:32648", "EPSG:4326"}


def fsync_directory(path):
    fd = os.open(path, os.O_RDONLY | os.O_DIRECTORY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def write_bytes(path, payload):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("xb") as stream:
        stream.write(payload)
        stream.flush()
        os.fsync(stream.fileno())


def json_bytes(value):
    return (json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + "\n").encode("utf-8")


def durable_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, prefix=path.name + ".", suffix=".tmp", delete=False) as stream:
        stream.write(json_bytes(value))
        stream.flush()
        os.fsync(stream.fileno())
        temporary = Path(stream.name)
    os.replace(temporary, path)
    fsync_directory(path.parent)


def signature(path):
    value = path.stat()
    if not stat.S_ISREG(value.st_mode):
        raise ValueError(f"Input must be a regular file: {path}")
    return (value.st_dev, value.st_ino, value.st_size, value.st_mtime_ns, value.st_ctime_ns)


def file_hash(path):
    before = signature(path)
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for data in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(data)
    if signature(path) != before:
        raise ValueError(f"Input changed while hashing: {path}")
    return digest.hexdigest()


def normalized_window(source, by, bx, np, Window):
    row, col = by * BLOCK_SIZE, bx * BLOCK_SIZE
    height = min(BLOCK_SIZE, source.height - row)
    width = min(BLOCK_SIZE, source.width - col)
    values = source.read(1, window=Window(col, row, width, height), masked=True)
    mask = np.ma.getmaskarray(values)
    with np.errstate(over="ignore", under="ignore", invalid="ignore"):
        converted = np.asarray(values.data, dtype="<f4")
    valid = ~mask & np.isfinite(converted) & (converted > 0)
    if source.nodata is not None:
        valid &= values.data != source.nodata
    result = np.full((BLOCK_SIZE, BLOCK_SIZE), np.nan, dtype="<f4")
    inner = result[:height, :width]
    inner[valid] = converted[valid]
    return result, int(np.count_nonzero(valid)), width, height


def dataset_metadata(source, kind, input_path, input_hash):
    from rasterio.warp import transform_bounds
    affine = source.transform
    transform = [affine.a, affine.b, affine.c, affine.d, affine.e, affine.f]
    if not all(math.isfinite(number) for number in transform):
        raise ValueError(f"Non-finite affine: {input_path}")
    if affine.b != 0 or affine.d != 0 or affine.a <= 0 or affine.e >= 0:
        raise ValueError(f"Only north-up, unrotated native grids are supported: {input_path}")
    crs = source.crs.to_string() if source.crs else None
    if crs not in SUPPORTED_CRS:
        raise ValueError(f"Unsupported native CRS {crs}: {input_path}")
    if source.count != 1 or source.width <= 0 or source.height <= 0:
        raise ValueError(f"Expected one nonempty height band: {input_path}")
    if source.scales != (1.0,) or source.offsets != (0.0,):
        raise ValueError(f"Nonidentity scale/offset requires explicit upstream interpretation: {input_path}")
    stem = re.sub(r"[^a-zA-Z0-9_-]", "_", input_path.stem).strip("_") or "raster"
    identifier = f"{kind.lower()}-{stem}-{input_hash[:12]}"
    nodata = source.nodata
    if nodata is not None and not math.isfinite(float(nodata)):
        nodata = str(nodata)
    return {
        "id": identifier, "source": kind, "crs": crs,
        "width": source.width, "height": source.height, "transform": transform,
        "bounds": list(source.bounds), "boundsCrs": crs,
        "geographicBounds": list(transform_bounds(source.crs, "EPSG:4326", *source.bounds, densify_pts=101)),
        "geographicBoundsCrs": "EPSG:4326",
        "input": {"path": str(input_path), "sha256": input_hash, "bytes": input_path.stat().st_size,
                  "dtype": source.dtypes[0], "nodata": nodata, "band": 1, "scale": 1.0, "offset": 0.0},
        "scientificProvenance": {"sourceDataset": kind, "resampled": False,
                                 "spatialExtent": "complete input raster, not a campus crop",
                                 "heightUnit": "metre", "nativePixelGeometryPreserved": True,
                                 "valueConversion": "IEEE-754 float32; invalid mask/nonfinite/nonpositive become NaN",
                                 "buildingIdsRequired": False},
        "blocks": {},
    }


def convert_dataset(kind, path, staging, np, rasterio, progress):
    before = signature(path)
    input_hash = file_hash(path)
    with rasterio.open(path) as source:
        dataset = dataset_metadata(source, kind, path, input_hash)
        columns = (source.width + BLOCK_SIZE - 1) // BLOCK_SIZE
        rows = (source.height + BLOCK_SIZE - 1) // BLOCK_SIZE
        valid_pixels = total_bytes = emitted = omitted = 0
        minimum, maximum = math.inf, -math.inf
        for by in range(rows):
            for bx in range(columns):
                block, count, _, _ = normalized_window(source, by, bx, np, rasterio.windows.Window)
                if count == 0:
                    omitted += 1
                else:
                    valid_pixels += count
                    minimum = min(minimum, float(np.nanmin(block)))
                    maximum = max(maximum, float(np.nanmax(block)))
                    raw = block.tobytes(order="C")
                    compressed = gzip.compress(raw, compresslevel=6, mtime=0)
                    relative = Path("datasets") / dataset["id"] / str(by) / f"{bx}.f32.gz"
                    output = staging / relative
                    write_bytes(output, compressed)
                    # Entire source-window equivalence, including canonical NaN bits.
                    saved = output.read_bytes()
                    if saved != compressed or gzip.decompress(saved) != raw:
                        raise ValueError(f"Full source-window roundtrip mismatch: {output}")
                    dataset["blocks"][f"{by}/{bx}"] = {
                        "path": relative.as_posix(), "sha256": hashlib.sha256(saved).hexdigest()}
                    emitted += 1
                    total_bytes += len(compressed)
                if (by * columns + bx + 1) % 256 == 0:
                    progress(dataset["id"], by * columns + bx + 1, rows * columns, emitted)
        dataset["statistics"] = {
            "candidateBlocks": rows * columns, "retainedBlocks": emitted, "omittedEmptyBlocks": omitted,
            "validPixels": valid_pixels, "invalidPixels": source.width * source.height - valid_pixels,
            "compressedBytes": total_bytes, "rawBytesPerBlock": BLOCK_SIZE * BLOCK_SIZE * 4,
            "minimumHeight": minimum if valid_pixels else None, "maximumHeight": maximum if valid_pixels else None,
            "entireSourceWindowsRoundtripped": emitted,
        }
    if signature(path) != before or file_hash(path) != input_hash:
        raise ValueError(f"Source changed during conversion; staging preserved: {path}")
    return dataset


def verify_assets(staging, datasets, np, rasterio):
    reports = []
    for dataset in datasets:
        width, height = dataset["width"], dataset["height"]
        checked_bytes = checked_pixels = edge_blocks = 0
        valid_count = 0
        points = {(0, 0), (height - 1, width - 1), (0, width - 1), (height - 1, 0), (height // 2, width // 2)}
        randomizer = random.Random(dataset["input"]["sha256"])
        points.update((randomizer.randrange(height), randomizer.randrange(width)) for _ in range(512))
        for key, item in dataset["blocks"].items():
            by, bx = map(int, key.split("/"))
            relative = Path(item["path"])
            if relative.is_absolute() or ".." in relative.parts:
                raise ValueError("Unconfined block path in manifest")
            compressed = (staging / relative).read_bytes()
            if hashlib.sha256(compressed).hexdigest() != item["sha256"]:
                raise ValueError(f"Compressed block hash mismatch: {relative}")
            raw = gzip.decompress(compressed)
            if len(raw) != BLOCK_SIZE * BLOCK_SIZE * 4:
                raise ValueError(f"Wrong fixed block size: {relative}")
            values = np.frombuffer(raw, dtype="<f4").reshape(BLOCK_SIZE, BLOCK_SIZE)
            valid = np.isfinite(values) & (values > 0)
            if not np.all(valid | np.isnan(values)) or not np.any(valid):
                raise ValueError(f"Noncanonical invalid value or stored empty block: {relative}")
            h, w = min(BLOCK_SIZE, height - by * BLOCK_SIZE), min(BLOCK_SIZE, width - bx * BLOCK_SIZE)
            if h <= 0 or w <= 0 or not np.all(np.isnan(values[h:, :])) or not np.all(np.isnan(values[:, w:])):
                raise ValueError(f"Invalid edge padding: {relative}")
            if h < BLOCK_SIZE or w < BLOCK_SIZE:
                edge_blocks += 1
            first = np.argwhere(valid)[0]
            points.add((by * BLOCK_SIZE + int(first[0]), bx * BLOCK_SIZE + int(first[1])))
            checked_bytes += len(compressed)
            valid_count += int(np.count_nonzero(valid))
        examples = []
        with rasterio.open(dataset["input"]["path"]) as source:
            for row, col in sorted(points):
                by, bx = row // BLOCK_SIZE, col // BLOCK_SIZE
                original, _, _, _ = normalized_window(source, by, bx, np, rasterio.windows.Window)
                expected = original[row % BLOCK_SIZE, col % BLOCK_SIZE]
                item = dataset["blocks"].get(f"{by}/{bx}")
                if item:
                    values = np.frombuffer(gzip.decompress((staging / item["path"]).read_bytes()), dtype="<f4")
                    actual = values[(row % BLOCK_SIZE) * BLOCK_SIZE + col % BLOCK_SIZE]
                else:
                    actual = np.float32(np.nan)
                if not ((np.isnan(expected) and np.isnan(actual)) or expected == actual):
                    raise ValueError(f"Independent native source pixel mismatch: {dataset['id']} {row},{col}")
                checked_pixels += 1
                if len(examples) < 12:
                    examples.append({"row": row, "col": col, "height": float(actual) if np.isfinite(actual) else None})
        if valid_count != dataset["statistics"]["validPixels"]:
            raise ValueError("Verified valid-pixel count differs from conversion")
        reports.append({"id": dataset["id"], "status": "PASS", "allCompressedBlockHashesVerified": len(dataset["blocks"]),
                        "verifiedCompressedBytes": checked_bytes, "verifiedValidPixels": valid_count,
                        "edgeBlocksChecked": edge_blocks, "independentSourcePixelChecks": checked_pixels,
                        "sourcePixelExamples": examples, "allEmittedWindowsRoundtripped": True})
    return reports


def publish(staging, output):
    staging, output = Path(staging), Path(output)
    if (not staging.is_absolute() or not output.is_absolute() or staging.resolve() != staging
            or output.parent.resolve() != output.parent or staging.is_symlink()
            or not staging.name.startswith(".height-rasters-")
            or staging.stat().st_dev != output.parent.stat().st_dev):
        raise ValueError("Unexpected atomic publication paths or different filesystems; staging preserved")
    if output.exists() or output.is_symlink():
        raise FileExistsError(f"Output exists; preserved: {output}")
    libc = ctypes.CDLL(None, use_errno=True)
    rename = libc.renameat2
    rename.argtypes = [ctypes.c_int, ctypes.c_char_p, ctypes.c_int, ctypes.c_char_p, ctypes.c_uint]
    rename.restype = ctypes.c_int
    if rename(-100, os.fsencode(staging), -100, os.fsencode(output), 1) != 0:
        error = ctypes.get_errno()
        raise OSError(error, os.strerror(error), str(output))
    fsync_directory(output.parent)
    fsync_directory(staging.parent)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cnbh", type=Path, action="append", default=[])
    parser.add_argument("--bhdsi", type=Path, action="append", default=[])
    parser.add_argument("--output", type=Path, required=True, help="New output directory; any existing path is preserved")
    parser.add_argument("--python-libs", type=Path, action="append", default=[], help="Existing local dependency directory; repeatable")
    parser.add_argument("--staging-parent", type=Path, help="Existing or new staging parent on the output filesystem")
    parser.add_argument("--receipt", type=Path, help="Optional durable machine-readable preparation/conversion receipt")
    args = parser.parse_args(argv)
    if not args.cnbh and not args.bhdsi:
        parser.error("At least one --cnbh or --bhdsi input is required")
    for library in reversed(args.python_libs):
        sys.path.insert(0, str(library.resolve(strict=True)))
    import numpy as np
    import rasterio
    inputs = [(kind, path.resolve(strict=True)) for kind, paths in (("CNBH", args.cnbh), ("BHDSI", args.bhdsi)) for path in paths]
    if len(set(path for _, path in inputs)) != len(inputs):
        parser.error("Duplicate input paths are not accepted")
    output = args.output.absolute()
    if output.is_symlink() or output.exists() or output.parent.resolve() != output.parent:
        parser.error(f"Output must be a new non-symlink path under a real parent: {output}")
    output.parent.mkdir(parents=True, exist_ok=True)
    staging_parent = (args.staging_parent or output.parent).absolute()
    if staging_parent.is_symlink() or staging_parent.resolve() != staging_parent:
        parser.error("Staging parent must not traverse a symlink")
    staging_parent.mkdir(parents=True, exist_ok=True)
    if staging_parent.stat().st_dev != output.parent.stat().st_dev:
        parser.error("Staging and output must share the same filesystem")
    staging = Path(tempfile.mkdtemp(prefix=".height-rasters-", dir=staging_parent))
    fsync_directory(staging_parent)
    receipt = {"status": "PREPARING", "schemaVersion": 1, "output": str(output), "staging": str(staging),
               "startedUnix": time.time(), "inputs": [{"source": kind, "path": str(path)} for kind, path in inputs],
               "blockSize": BLOCK_SIZE, "encoding": ENCODING, "wholeNativeRasters": True,
               "dependencies": {"numpy": np.__version__, "rasterio": rasterio.__version__},
               "memoryPolicy": "one 256x256 float32 output window; GDAL cache bounded to 64 MiB; no full-raster read"}
    def progress(identifier, done, total, retained):
        receipt["progress"] = {"dataset": identifier, "windowsRead": done, "candidateBlocks": total, "retainedBlocks": retained}
        if args.receipt:
            durable_json(args.receipt.absolute(), receipt)
        print(json.dumps(receipt.get("progress", {})), flush=True)
    try:
        if args.receipt:
            durable_json(args.receipt.absolute(), receipt)
        with rasterio.Env(GDAL_CACHEMAX=64 * 1024 * 1024, GDAL_NUM_THREADS="1"):
            datasets = []
            for kind, path in inputs:
                dataset = convert_dataset(kind, path, staging, np, rasterio, progress)
                if dataset["id"] in {item["id"] for item in datasets}:
                    raise ValueError("Dataset ID collision")
                datasets.append(dataset)
                progress(dataset["id"], dataset["statistics"]["candidateBlocks"], dataset["statistics"]["candidateBlocks"], len(dataset["blocks"]))
            manifest = {"schemaVersion": 1, "blockSize": BLOCK_SIZE, "encoding": ENCODING, "datasets": datasets}
            manifest_payload = json_bytes(manifest)
            write_bytes(staging / "manifest.json", manifest_payload)
            verification = verify_assets(staging, datasets, np, rasterio)
            for dataset in datasets:
                if file_hash(Path(dataset["input"]["path"])) != dataset["input"]["sha256"]:
                    raise ValueError("Source changed during independent verification; staging preserved")
        import resource
        receipt["peakResidentBytes"] = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss * 1024
        receipt.update(status="PASS", manifestSha256=hashlib.sha256(manifest_payload).hexdigest(),
                       datasetCount=len(datasets), retainedBlocks=sum(len(item["blocks"]) for item in datasets),
                       compressedBlockBytes=sum(item["statistics"]["compressedBytes"] for item in datasets),
                       verification=verification, datasets=[{key: value for key, value in dataset.items() if key != "blocks"} for dataset in datasets],
                       completedUnix=time.time())
        write_bytes(staging / "conversion-receipt.json", json_bytes(receipt))
        for directory in sorted((path for path in staging.rglob("*") if path.is_dir()), key=lambda path: len(path.parts), reverse=True):
            fsync_directory(directory)
        fsync_directory(staging)
        publish(staging, output)
        if args.receipt:
            durable_json(args.receipt.absolute(), receipt)
        print(json.dumps({key: receipt[key] for key in ("status", "output", "datasetCount", "retainedBlocks", "compressedBlockBytes", "manifestSha256")}), flush=True)
        return 0
    except Exception as exc:
        receipt.update(status="FAILED", error=repr(exc), stagingPreserved=staging.exists(), failedUnix=time.time())
        if args.receipt:
            durable_json(args.receipt.absolute(), receipt)
        raise


if __name__ == "__main__":
    raise SystemExit(main())
