#!/usr/bin/env python3
"""Read native mc1201 road-test cells and independently check block invariants.

Run the Java test centrally, then provide its JUnit XML or optional JSON export::

    python3 -B scripts/validate_cube_net_roads.py \
      mc1201/build/test-results/test/TEST-com.yucareux.tellus.worldgen.CubeNetRoadGenerationTest.xml

This command never launches Java, Gradle or Minecraft and never edits a world.
The input must be the native ProtoChunk export from CubeNetRoadGenerationTest;
this checker is not a GIS, rendered-image, FULL-chunk or saved-world validator.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import sys
from typing import Any
import xml.etree.ElementTree as ET

MARKER = "CUBE_NET_ROAD_NATIVE_V1 "
TEST_CLASS = "com.yucareux.tellus.worldgen.CubeNetRoadGenerationTest"
AIR = "minecraft:air"
STONE = "minecraft:stone"
GRAY = "minecraft:gray_concrete"
LIGHT_GRAY = "minecraft:light_gray_concrete"
WHITE = "minecraft:white_concrete"
WOOD = "minecraft:oak_planks"
SUPPORT = "minecraft:quartz_pillar"
GOLD = "minecraft:gold_block"
EXPECTED_SCENES = {
    "crossing-forward", "order-reference", "order-reversed-roads",
    "order-reversed-chunks", "order-reversed-both", "production-clean",
    "production-building", "short-bridge", "bridge-chain",
    "normal-bridge-approach", "tunnel-entry", "tunnel-interior",
    "cold-before", "cold-miss-unchanged", "cold-ready-retry", "cold-ready-reference",
}


class InvalidEvidence(ValueError):
    """Malformed or incomplete native cell evidence, or a violated invariant."""


def require(condition: bool, message: str) -> None:
    if not condition:
        raise InvalidEvidence(message)


def integer(value: Any, label: str) -> int:
    require(type(value) is int, f"{label} must be an integer")
    return value


def load_report(path: Path) -> tuple[dict[str, Any], str]:
    require(path.is_file(), f"input is not a regular file: {path}")
    require(path.stat().st_size <= 32 * 1024 * 1024, "input exceeds 32 MiB")
    text = path.read_text(encoding="utf-8")
    if path.suffix.lower() == ".xml":
        suite = ET.fromstring(text)
        require(suite.tag == "testsuite", "expected one JUnit testsuite")
        require(suite.get("name") == TEST_CLASS, "unexpected JUnit test class")
        require(int(suite.get("failures", "0")) == 0 and int(suite.get("errors", "0")) == 0,
                "JUnit contains failing or errored native tests")
        cases = suite.findall("testcase")
        require(len(cases) >= 10, "missing native regression test methods")
        names = {case.get("name", "").removesuffix("()") for case in cases}
        require({"coldNeighborMissLeavesEveryNativeCellUntouchedAndReadyRetryMatchesCompleteReference",
                 "sourceOnlyRoadSamplingCanReadExcludedCapWithoutAdmittingTerrainMaterialization",
                 "rootRoadAndAreaCoverageMissesLeaveNativeChunksUntouchedAndCompleteRootsDrawCorrectly"} <= names,
                "root-coverage, cold-cache or source-only cap native host regression was not executed")
        require(not suite.findall(".//skipped"), "native regression tests were skipped")
        text = "\n".join(node.text or "" for node in suite.findall("system-out"))
        lines = [line.split(MARKER, 1)[1] for line in text.splitlines() if MARKER in line]
        require(len(lines) == 1, "expected exactly one native-block export marker in JUnit system-out")
        return json.loads(lines[0]), "junit-native-tests-and-block-export"
    if text.lstrip().startswith("{"):
        return json.loads(text), "standalone-block-export; JUnit outcome not supplied"
    lines = [line.split(MARKER, 1)[1] for line in text.splitlines() if MARKER in line]
    require(len(lines) == 1, "expected JSON or one native-block export marker")
    return json.loads(lines[0]), "captured-block-export; JUnit outcome not supplied"


def decode_columns(scene: dict[str, Any], width: int, depth: int, min_y: int,
                   max_y: int) -> dict[tuple[int, int], tuple[str, ...]]:
    require(type(scene) is dict, "scene must be an object")
    require(scene.get("entry") in {"CubeNetChunkGenerator.drawCubeNetRoads", "CubeNetChunkGenerator.placeCubeNetRoads"},
            "scene does not identify the production generator road entry")
    origin_x = integer(scene.get("originX"), "originX")
    origin_z = integer(scene.get("originZ"), "originZ")
    require(origin_x % 16 == 0 and origin_z % 16 == 0, "native origin must align to chunks")
    require(scene.get("chunks") == [[origin_x // 16, origin_z // 16], [origin_x // 16 + 1, origin_z // 16]],
            "scene must contain the two declared adjacent native chunks")
    columns = scene.get("columns")
    require(type(columns) is list and len(columns) == width * depth, "native column coverage is incomplete")
    result = {}
    for column in columns:
        require(type(column) is dict, "column must be an object")
        x = integer(column.get("x"), "column x")
        z = integer(column.get("z"), "column z")
        require(0 <= x < width and 0 <= z < depth, "native column outside declared bounds")
        require((x, z) not in result, "duplicate native column")
        runs = column.get("runs")
        require(type(runs) is list and runs, "column has no native state runs")
        values = []
        cursor = min_y
        for run in runs:
            require(type(run) is list and len(run) == 3, "invalid native state run")
            start = integer(run[0], "run start")
            end = integer(run[1], "run end")
            state = run[2]
            require(start == cursor and start < end <= max_y, "run gap, overlap, or invalid height")
            require(type(state) is str and state.startswith("minecraft:"), "missing native registry block identity")
            values.extend([state] * (end - start))
            cursor = end
        require(cursor == max_y, "native column does not cover the full declared height")
        result[x, z] = tuple(values)
    return result


def cell(scene: dict, x: int, y: int, z: int) -> str:
    return scene[x, z][y]


def route(scene: dict, first: int = 2, last: int = 29) -> list[int]:
    heights = []
    for x in range(first, last + 1):
        found = [y for y, block in enumerate(scene[x, 8]) if block in {GRAY, WHITE}]
        require(len(found) == 1, f"route x={x}: expected exactly one native pavement, got {found}")
        heights.append(found[0])
    require(all(abs(b - a) <= 1 for a, b in zip(heights, heights[1:])), "route has an abrupt native deck step")
    return heights


def crossing(scene: dict, width: int, depth: int) -> dict[str, int]:
    count = 0
    for height, pavement in [(81, GRAY), (87, LIGHT_GRAY), (93, WOOD)]:
        require(cell(scene, 16, height, 8) in {pavement, WHITE}, f"crossing loses native deck Y={height}")
        if height < 93:
            require(all(cell(scene, 16, y, 8) == AIR for y in range(height + 1, height + 6)),
                    f"bridge support obstructs lower road Y={height}")
        markings = [(x, z) for (x, z), states in scene.items() if states[height] == WHITE]
        require(bool(markings), f"crossing fixture has no real marking at Y={height}")
        for x, z in markings:
            require(any(0 <= nx < width and 0 <= nz < depth and cell(scene, nx, height, nz) in {pavement, WHITE}
                        for nx, nz in [(x - 1, z), (x + 1, z), (x, z - 1), (x, z + 1)]),
                    "marking is detached from its same-height deck")
        count += len(markings)
    supports = sum(state == SUPPORT for states in scene.values() for state in states)
    require(supports > 0, "fixture never exercised native bridge supports")
    for states in scene.values():
        require(all(y in {81, 87, 93} for y, state in enumerate(states) if state == WHITE), "orphan native marking at wrong Y")
    # At every lower pavement cell, inspect actual five-block native headroom.
    for (x, z), states in scene.items():
        for height, pavement in [(81, GRAY), (87, LIGHT_GRAY)]:
            if states[height] in {pavement, WHITE}:
                require(all(states[y] != SUPPORT for y in range(height + 1, height + 6)),
                        f"native support blocks lower carriageway at {x},{height},{z}")
    return {"nativeMarkings": count, "nativeSupportCells": supports}


def cold_retry(before: dict, failed: dict, ready: dict, ready_reference: dict,
               complete_reference: dict) -> None:
    require(before == failed, "cold neighbor miss partially changed native chunk cells")
    pristine_column = (STONE,) * 81 + (AIR,) * 79
    require(bool(before) and all(states == pristine_column for states in before.values()),
            "cold miss fixture was not pristine native terrain")
    require(ready == ready_reference == complete_reference,
            "ready retry on the same native chunks differs from complete-data generation")
    require(ready != failed, "cold-to-ready native retry did not actually place any road blocks")


def validate(report: dict[str, Any]) -> dict[str, Any]:
    require(type(report) is dict and report.get("schemaVersion") == 1, "unsupported road evidence schema")
    require(report.get("evidence") == "mc1201-native-protochunk-blockstates", "expected native ProtoChunk evidence")
    require([report.get(key) for key in ("terrainY", "minY", "maxYExclusive", "width", "depth")] == [80, 0, 160, 32, 16],
            "unexpected native scenario geometry; update checker and fixture together")
    raw = report.get("scenes")
    require(type(raw) is dict and set(raw) == EXPECTED_SCENES, "required native scenarios missing or unexpected")
    decoded = {name: decode_columns(scene, 32, 16, 0, 160) for name, scene in raw.items()}
    for name in ["production-clean", "production-building"]:
        require(raw[name]["entry"] == "CubeNetChunkGenerator.placeCubeNetRoads", "production entrypoint evidence missing")
    reference = decoded["order-reference"]
    for name in ["crossing-forward", "order-reversed-roads", "order-reversed-chunks", "order-reversed-both"]:
        require(reference == decoded[name], f"native cell mismatch after order change: {name}")
    stats = crossing(reference, 32, 16)
    before, failed = decoded["cold-before"], decoded["cold-miss-unchanged"]
    ready, ready_reference = decoded["cold-ready-retry"], decoded["cold-ready-reference"]
    cold_retry(before, failed, ready, ready_reference, reference)
    crossing(ready, 32, 16)
    clean, building = decoded["production-clean"], decoded["production-building"]
    require(all(clean[key][81] == building[key][81] for key in clean), "native building height changed road deck")
    require(cell(building, 8, 81, 8) in {GRAY, WHITE}, "production NORMAL deck missing at original terrain+1")
    require(cell(building, 8, 115, 8) == GOLD, "native heightmap pollution fixture or preserved building is missing")
    short = route(decoded["short-bridge"])
    require(short[10] == short[18] == 81 and all(81 <= y <= 82 for y in short), "short bridge drops or jumps at normal approaches")
    require(all(y == 87 for y in route(decoded["bridge-chain"])), "connected bridges fall to terrain at a shared endpoint")
    approach = route(decoded["normal-bridge-approach"])
    require(approach[2] == 81 and approach[-1] > 81 and all(b >= a for a, b in zip(approach, approach[1:])),
            "normal/bridge native approach is missing or reverses grade")
    portal_scene = decoded["tunnel-entry"]
    portal = route(portal_scene)
    require(portal[2] == 81 and portal[-1] < 81 and all(b <= a for a, b in zip(portal, portal[1:])),
            "tunnel native portal is missing or reverses grade")
    for x in range(6, 30):
        y = portal[x - 2]
        require(all(cell(portal_scene, x, y + dy, 8) == AIR for dy in range(1, 6)), "tunnel portal has blocked native headroom")
    inside = decoded["tunnel-interior"]
    require(route(inside)[14] == 73, "native tunnel interior depth differs")
    require(all(cell(inside, 16, y, 8) == AIR for y in range(74, 80)), "native tunnel interior is not excavated")
    require(cell(inside, 16, 80, 8) == STONE, "native tunnel interior has no retained terrain roof")
    return {"status": "PASS", "scope": report["evidence"], "scenes": len(decoded),
            "nativeCellsDecoded": len(decoded) * 32 * 16 * 160,
            "orderVariantsCompared": 4, "coldMissCellsUnchanged": True,
            "readyRetryMatchesCompleteData": True, **stats,
            "limitations": "synthetic geographic inputs; no FULL chunk, saved-world, real-GIS, apron/seam or graphical acceptance; source-only cap guard requires JUnit input"}


def self_test() -> None:
    """Exercise admission failures and native-state decoding using tiny parser fixtures only."""
    valid = {"entry": "CubeNetChunkGenerator.drawCubeNetRoads", "originX": 0, "originZ": 0,
             "chunks": [[0, 0], [1, 0]], "columns": [{"x": 0, "z": 0, "runs": [[0, 1, STONE], [1, 2, AIR]]}]}
    require(decode_columns(valid, 1, 1, 0, 2)[0, 0] == (STONE, AIR), "decoder self-test failed")
    for mutate in (lambda d: d["columns"].append(d["columns"][0]),
                   lambda d: d["columns"][0]["runs"].__setitem__(1, [0, 2, AIR]),
                   lambda d: d["columns"][0]["runs"].pop(),
                   lambda d: d.__setitem__("entry", "helper-only")):
        bad = json.loads(json.dumps(valid))
        mutate(bad)
        try:
            decode_columns(bad, 1, 1, 0, 2)
        except InvalidEvidence:
            pass
        else:
            raise AssertionError("malformed evidence was accepted")
    try:
        validate({"schemaVersion": 1, "evidence": "mc1201-native-protochunk-blockstates"})
    except InvalidEvidence:
        pass
    else:
        raise AssertionError("incomplete scenario evidence was accepted")
    pristine = {(0, 0): (STONE,) * 81 + (AIR,) * 79}
    paved = {(0, 0): (STONE,) * 81 + (GRAY,) + (AIR,) * 78}
    cold_retry(pristine, pristine, paved, paved, paved)
    for args in ((pristine, paved, paved, paved, paved),
                 (pristine, pristine, paved, pristine, paved),
                 (pristine, pristine, pristine, pristine, pristine)):
        try:
            cold_retry(*args)
        except InvalidEvidence:
            pass
        else:
            raise AssertionError("partial cold write, inconsistent retry or empty retry was accepted")
    print("checker self-test PASS (synthetic parser/checker fixtures; not generator evidence)")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("input", type=Path, nargs="?", help="JUnit XML, standalone native JSON, or captured test output")
    parser.add_argument("--self-test", action="store_true", help="test checker admission and RLE parsing only")
    args = parser.parse_args(argv)
    if args.self_test:
        require(args.input is None, "--self-test takes no native evidence file")
        self_test()
        return 0
    require(args.input is not None, "supply the native Java test export or --self-test")
    report, admission = load_report(args.input)
    result = validate(report)
    result["inputAdmission"] = admission
    print(json.dumps(result, ensure_ascii=False, sort_keys=True))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (InvalidEvidence, OSError, ValueError, ET.ParseError, KeyError, TypeError) as error:
        print(f"cube-net native road validation FAILED: {error}", file=sys.stderr)
        raise SystemExit(2)
