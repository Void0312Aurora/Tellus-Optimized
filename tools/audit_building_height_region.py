#!/usr/bin/env python3
"""Independent whole-footprint regional height reference from ORIGINAL GeoTIFFs.

Reads cached Overture MVTs, not a building-ID override table or runtime raster blocks.
Only writes a fresh verification/height-raster-regional-audit output subtree.
Default Java tests consume no external assets; see BuildingHeightRegionalRuntimeAuditTest.
"""
from __future__ import annotations

import argparse
import collections
import contextlib
import datetime
import gzip
import hashlib
import importlib.util
import json
import math
from pathlib import Path
import sys

DEFAULT_ROOT = Path('/home/void0312/Workshop/output/tellus-wangjiang-campus-radius1km-20261115')
CENTER = (104.0815556, 30.6335392)
STADIUM = '62ffb211-17b5-4efb-9d05-b7d508ed3db9'


def libraries(root):
    for sub in ('cmab-campus-check', '3d-globfp-check', 'cnbh-campus-check'):
        sys.path.insert(0, str(root / 'verification' / sub / 'python-libs'))
    global np, pyproj, rasterio, shapely, Polygon, Point, box, mapping, shape, unary_union, Window
    import numpy as np
    import pyproj
    import rasterio
    import shapely
    from shapely.geometry import Polygon, Point, box, mapping, shape
    from shapely.ops import unary_union
    from rasterio.windows import Window


def identity(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for data in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(data)
    return {'path': str(path), 'bytes': path.stat().st_size, 'sha256': digest.hexdigest()}


def transform(g, converter):
    return shapely.transform(g, converter.transform, interleaved=False)


def polygons_only(g):
    if g.geom_type == 'Polygon':
        return g
    if g.geom_type == 'MultiPolygon':
        return g
    return unary_union([polygons_only(part) for part in getattr(g, 'geoms', ()) if part.area > 0])


def clean(g):
    return polygons_only(g if g.is_valid else shapely.make_valid(g))


def geometry_rings(commands, tx, ty, extent):
    p = 0
    x = y = 0
    rings, ring = [], []
    while p < len(commands):
        command = commands[p]
        p += 1
        kind, count = command & 7, command >> 3
        if kind in (1, 2):
            for _ in range(count):
                if kind == 1 and ring:
                    rings.append(ring)
                    ring = []
                dx, dy = commands[p:p + 2]
                p += 2
                x += (dx >> 1) ^ -(dx & 1)
                y += (dy >> 1) ^ -(dy & 1)
                lon = (tx + x / extent) / 16384 * 360 - 180
                lat = math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (ty + y / extent) / 16384))))
                ring.append((lon, lat))
        elif kind == 7:
            if ring and ring[0] != ring[-1]:
                ring.append(ring[0])
        else:
            raise ValueError('invalid MVT geometry command')
    if ring:
        if ring[0] != ring[-1]:
            ring.append(ring[0])
        rings.append(ring)
    return rings


def numeric(value):
    try:
        value = float(value)
        return value if math.isfinite(value) else 0.0
    except (TypeError, ValueError):
        return 0.0


def overture_height(tags, layer):
    height, levels = numeric(tags.get('height')), numeric(tags.get('num_floors'))
    if height > 0:
        return height, 'height'
    if levels > 0:
        return levels * 3.2, 'num_floors'
    return (4.0 if layer == 'building_part' else 6.0), 'default'


def read_mvt(root):
    parser_path = root / 'scripts/audit_building_heights.py'
    spec = importlib.util.spec_from_file_location('readonly_mvt_wire_parser', parser_path)
    parser = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(parser)
    cache = root / 'runs/shard-02/tellus/cache/map/buildings/o2nsji/raw/14'
    inputs, groups = [], {}
    raw_records = duplicate_records = repaired = 0
    for path in sorted(cache.glob('*/*.mvt.gz')):
        tx, ty = int(path.parent.name), int(path.name.split('.')[0])
        inputs.append(identity(path))
        for field, _, layer in parser.fields(gzip.decompress(path.read_bytes())):
            if field != 3:
                continue
            fields = list(parser.fields(layer))
            layer_name = next(v.decode() for n, _, v in fields if n == 1)
            if layer_name not in ('building', 'building_part'):
                continue
            extent = next((v for n, _, v in fields if n == 5), 4096)
            keys = [v.decode() for n, _, v in fields if n == 3]
            values = [parser.val(v) for n, _, v in fields if n == 4]
            for ordinal, (n, _, data) in enumerate(fields):
                if n != 2:
                    continue
                feature = list(parser.fields(data))
                tags_array = parser.packed(next((v for n, _, v in feature if n == 2), b''))
                tags = {keys[tags_array[i]]: values[tags_array[i + 1]] for i in range(0, len(tags_array), 2)}
                if tags.get('is_underground') in (True, 1, 'true') or layer_name == 'building' and tags.get('has_parts') in (True, 1, 'true'):
                    continue
                mvt_id = next((v for n, _, v in feature if n == 1), None)
                ident = str(tags.get('id') or mvt_id or f'fallback:{tx}:{ty}:{ordinal}')
                geom = None
                commands = parser.packed(next((v for n, _, v in feature if n == 4), b''))
                for ring in geometry_rings(commands, tx, ty, extent):
                    if len(ring) < 4:
                        continue
                    part = Polygon(ring)
                    if not part.is_valid:
                        repaired += 1
                    part = clean(part)
                    geom = part if geom is None else clean(geom.symmetric_difference(part))
                if geom is None or geom.is_empty or geom.area <= 0:
                    continue
                raw_records += 1
                key = (layer_name, ident)
                record = groups.setdefault(key, {'id': ident, 'layer': layer_name, 'pieces': [], 'tags': [], 'tiles': [], 'mvtIds': []})
                if any(geom.equals(old) for old in record['pieces']):
                    duplicate_records += 1
                record['pieces'].append(geom)
                record['tags'].append(tags)
                record['tiles'].append([14, tx, ty])
                record['mvtIds'].append(mvt_id)
    for record in groups.values():
        record['geometry'] = clean(unary_union(record['pieces']))
        record['rawOccurrenceCount'] = len(record.pop('pieces'))
        record['tags'] = max(record['tags'], key=lambda t: (len(t), json.dumps(t, sort_keys=True)))
        record['mvtId'] = record.pop('mvtIds')[0]
        record['tiles'] = sorted({tuple(tile) for tile in record['tiles']})
    return groups, {'inputs': inputs, 'rawAcceptedPolygonRecords': raw_records, 'uniqueLayerIdGroupsAllCachedTiles': len(groups),
                    'rawGeometricallyDuplicateSameIdRecords': duplicate_records, 'invalidRingsRepaired': repaired,
                    'parser': identity(parser_path)}


class OriginalRaster:
    def __init__(self, path, stack):
        self.path = path
        self.ds = stack.enter_context(rasterio.open(path))
        assert self.ds.transform.b == 0 and self.ds.transform.d == 0, 'north-up original raster expected'
        self.converter = pyproj.Transformer.from_crs(4326, self.ds.crs, always_xy=True)
        self.metadata = {**identity(path), 'crs': self.ds.crs.to_string(), 'shape': [self.ds.height, self.ds.width],
                         'transform': list(self.ds.transform)[:6], 'dataType': self.ds.dtypes[0], 'noData': self.ds.nodata,
                         'maskFlags': [flag.name for flag in self.ds.mask_flag_enums[0]], 'resampled': False}

    def sample(self, geographic):
        geom = transform(geographic, self.converter)
        bounds = geom.bounds
        points = [(~self.ds.transform) * (x, y) for x in (bounds[0], bounds[2]) for y in (bounds[1], bounds[3])]
        c0 = max(0, math.floor(min(p[0] for p in points)))
        c1 = min(self.ds.width, math.ceil(max(p[0] for p in points)))
        r0 = max(0, math.floor(min(p[1] for p in points)))
        r1 = min(self.ds.height, math.ceil(max(p[1] for p in points)))
        result = {'footprintAreaNative': geom.area, 'overlapAreaNative': 0.0, 'validAreaNative': 0.0,
                  'coverage': 0.0, 'overlappingPixels': 0, 'validPixels': 0, 'weights': [], 'validGeometry': Polygon()}
        if c1 <= c0 or r1 <= r0:
            return result
        win = Window(c0, r0, c1 - c0, r1 - r0)
        values = self.ds.read(1, window=win)
        masks = self.ds.read_masks(1, window=win)
        cols, rows = np.meshgrid(np.arange(c0, c1), np.arange(r0, r1))
        x0 = self.ds.transform.c + self.ds.transform.a * cols.ravel()
        y0 = self.ds.transform.f + self.ds.transform.e * rows.ravel()
        pixels = shapely.box(np.minimum(x0, x0 + self.ds.transform.a), np.minimum(y0, y0 + self.ds.transform.e),
                             np.maximum(x0, x0 + self.ds.transform.a), np.maximum(y0, y0 + self.ds.transform.e))
        overlap = shapely.intersection(pixels, geom)
        areas = shapely.area(overlap)
        intersecting = areas > 0
        # Match asset representation only, not its runtime aggregation implementation:
        # BHDSI original float64 labels are rounded once to native Java float32.
        with np.errstate(over='ignore', invalid='ignore'):
            values32 = values.astype(np.float32).ravel()
        valid = intersecting & (masks.ravel() > 0) & np.isfinite(values.ravel()) & (values.ravel() > 0) & np.isfinite(values32) & (values32 > 0)
        result.update(overlapAreaNative=float(areas[intersecting].sum()), validAreaNative=float(areas[valid].sum()),
                      coverage=float(areas[valid].sum() / geom.area), overlappingPixels=int(intersecting.sum()), validPixels=int(valid.sum()),
                      weights=[(float(h), float(a)) for h, a in zip(values32[valid], areas[valid])])
        if valid.any():
            result['validGeometry'] = unary_union(overlap[valid])
        return result


def aggregate(weights, mode=False):
    if not weights:
        return None
    totals = collections.defaultdict(float)
    for height, area in weights:
        totals[height] += area
    if mode:
        return min(totals, key=lambda height: (-totals[height], height))
    half = math.fsum(totals.values()) / 2
    cumulative = 0.0
    for height, area in sorted(totals.items()):
        cumulative += area
        if cumulative >= half:
            return height
    raise AssertionError('positive-area median not selected')


def public_sample(sample):
    return {k: v for k, v in sample.items() if k not in ('weights', 'validGeometry')}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root', type=Path, default=DEFAULT_ROOT)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    root = args.root.resolve()
    output = (args.output or root / 'verification/height-raster-regional-audit').resolve()
    allowed = root / 'verification/height-raster-regional-audit'
    if output != allowed and not output.is_relative_to(allowed):
        raise ValueError('output must stay inside assigned regional audit subtree')
    libraries(root)
    footprint_path = root / 'verification/3d-globfp-check/local-building-footprints.geojson'
    original_geojson = json.loads(footprint_path.read_text())
    originals = [f for f in original_geojson['features'] if f.get('properties', {}).get('source') == 'Overture']
    originals_by_key = collections.defaultdict(list)
    for feature in originals:
        originals_by_key[(feature['properties'].get('layer', 'building'), str(feature['properties']['id']))].append(shape(feature['geometry']))
    local_crs = pyproj.CRS.from_proj4(f'+proj=aeqd +lat_0={CENTER[1]} +lon_0={CENTER[0]} +datum=WGS84 +units=m')
    local = pyproj.Transformer.from_crs(4326, local_crs, always_xy=True)
    circle = Point(0, 0).buffer(1000, quad_segs=1024)
    groups, wire_report = read_mvt(root)
    selected = []
    for key, record in groups.items():
        g = transform(record['geometry'], local)
        if g.intersects(circle):
            record['localGeometry'] = g
            record['key'] = key
            selected.append(record)
    selected.sort(key=lambda row: (row['layer'], row['id']))
    selected_keys = {row['key'] for row in selected}
    missing_raw = sorted(set(originals_by_key) - set(groups))
    if missing_raw:
        raise ValueError(f'GeoJSON identities absent from raw MVT: {missing_raw}')
    restored = []
    geometry_groups = collections.defaultdict(list)
    label_metadata = root / 'verification/alternative-height-sources/bhdsi-campus-labels.json'
    labels = json.loads(label_metadata.read_text())['campusHits']
    rows = []
    with contextlib.ExitStack() as stack:
        cnbh = OriginalRaster(root / 'verification/cnbh-campus-check/CNBH10m_X105Y31.tif', stack)
        bhdsi = [OriginalRaster(Path(row['file']), stack) for row in labels]
        for number, record in enumerate(selected):
            key, g, geom = record['key'], record['localGeometry'], record['geometry']
            old_geoms = originals_by_key.get(key, [])
            old = unary_union([transform(part, local) for part in old_geoms]) if old_geoms else Polygon()
            outside = g.difference(circle).area
            lost = g.difference(old).area if old_geoms else g.area
            if lost > 0.001 and old_geoms:
                restored.append({'buildingId': record['id'], 'layer': record['layer'], 'fullAreaM2': g.area,
                                 'geojsonClippedAreaM2': old.area, 'restoredAreaM2': lost})
            digest = hashlib.sha256(shapely.to_wkb(shapely.normalize(shapely.set_precision(geom, 1e-12)))).hexdigest()
            geometry_groups[digest].append(record['id'])
            tags = record['tags']
            old_height, old_height_source = overture_height(tags, record['layer'])
            first = cnbh.sample(geom)
            fallback_rows, second_weights = [], []
            if first['weights']:
                height, source = aggregate(first['weights']), 'CNBH'
            else:
                # Native4326 labels are nonoverlapping in this three-tile inventory.
                # Explicitly subtract any earlier valid footprint before sampling a later label.
                uncovered = geom
                for raster in bhdsi:
                    if uncovered.is_empty or uncovered.area <= 0:
                        break
                    sampled = raster.sample(uncovered)
                    fallback_rows.append({'file': str(raster.path), **public_sample(sampled)})
                    second_weights.extend(sampled['weights'])
                    if not sampled['validGeometry'].is_empty:
                        assert raster.ds.crs.to_epsg() == 4326
                        uncovered = clean(uncovered.difference(sampled['validGeometry']))
                candidate = aggregate(second_weights, mode=True)
                height, source = (candidate, 'BHDSI_fallback') if candidate is not None else (old_height, 'OVERTURE')
            rows.append({'buildingId': record['id'], 'layer': record['layer'], 'name': tags.get('@name') or tags.get('name'),
                         'footprint': mapping(geom), 'source': source, 'heightMeters': height, 'cnbhCoverage': first['coverage'],
                         'cnbhOverlap': public_sample(first), 'bhdsiOverlap': fallback_rows, 'originalOvertureHeightMeters': old_height,
                         'originalOvertureHeightSource': old_height_source, 'originalHeightTag': tags.get('height'),
                         'originalNumFloorsTag': tags.get('num_floors'), 'originalMinHeightMeters': numeric(tags.get('min_height')),
                         'rawMvtId': record['mvtId'], 'sourceTiles': record['tiles'], 'rawOccurrenceCount': record['rawOccurrenceCount'],
                         'fullFootprintAreaM2Aeqd': g.area, 'footprintAreaOutsideCircleM2': outside,
                         'wasInClippedGeojson': bool(old_geoms), 'geojsonClippedAreaM2Aeqd': old.area if old_geoms else None})
            if (number + 1) % 200 == 0:
                print(f'SAMPLED {number + 1}/{len(selected)}', flush=True)
        raster_metadata = {'cnbh': cnbh.metadata, 'bhdsi': [r.metadata for r in bhdsi]}
    counts = dict(collections.Counter(row['source'] for row in rows))
    duplicates = [ids for ids in geometry_groups.values() if len(ids) > 1]
    plan_path = root / 'plans/radius-plan.json'
    plan = json.loads(plan_path.read_text())
    b = plan['bounds']
    block_bounds = {'minX': b['minX'] * 16, 'maxXExclusive': (b['maxX'] + 1) * 16,
                    'minZ': b['minZ'] * 16, 'maxZExclusive': (b['maxZ'] + 1) * 16}
    cx, cz = plan['centerBlock']
    bounds_note = {'path': str(plan_path), 'radiusMetersDeclaredByGenerationPlan': plan['radiusMeters'],
                   'chunkCount': plan['chunkCount'], 'planarBlockBounds': block_bounds,
                   'axisHalfExtentsFromPlanCenterBlocks': [cx - block_bounds['minX'], block_bounds['maxXExclusive'] - cx,
                                                         cz - block_bounds['minZ'], block_bounds['maxZExclusive'] - cz],
                   'distinction': 'Generation plan includes chunk squares intersecting its planar radius disk and has a rectangular bounds envelope. This audit selects whole footprints intersecting the WGS84 AEQD ground-distance circle; generation bounding rectangle/margin is not this population and is not a height clip.'}
    summary = {'allGeojsonFeatures': len(original_geojson['features']), 'geojsonOvertureRecords': len(originals),
               'geojsonUniqueLayerIds': len(originals_by_key), 'regionalWholeFootprintRecords': len(rows),
               'regionalUniqueBuildingIds': len({row['buildingId'] for row in rows}),
               'rawRegionalOccurrencesBeforeIdUnion': sum(row['rawOccurrenceCount'] for row in rows),
               'sourceCounts': counts, 'partialPositiveCnbhRetainedCount': sum(0 < row['cnbhCoverage'] < 1 - 1e-8 for row in rows),
               'cnbhWholeEmptyCount': sum(row['cnbhCoverage'] == 0 for row in rows),
               'bothEmptyRetainOvertureCount': counts.get('OVERTURE', 0),
               'geojsonBoundaryFootprintsRestoredCount': len(restored),
               'geojsonSelectedKeysNotInGroundCircle': [list(key) for key in sorted(set(originals_by_key) - selected_keys)],
               'wholeFootprintGroundCircleKeysAbsentFromGeojson': [list(key) for key in sorted(selected_keys - set(originals_by_key))],
               'sameGeometryDistinctIdGroups': duplicates}
    stadium = next((row for row in rows if row['buildingId'] == STADIUM), None)
    if stadium is None:
        raise AssertionError('stadium regression identity missing from whole-region population')
    assert stadium['source'] == 'CNBH'
    assert abs(stadium['heightMeters'] - 12.555804) < 0.000001, stadium
    assert abs(stadium['cnbhCoverage'] - 0.992138) < 0.00002, stadium['cnbhCoverage']
    result = {'schemaVersion': 1, 'status': 'INDEPENDENT_ORIGINAL_RASTER_REFERENCE_COMPLETE',
              'createdAt': datetime.datetime.now().astimezone().isoformat(),
              'method': {'centerWgs84': CENTER, 'groundRadiusMeters': 1000, 'population': 'ALL Overture footprints intersecting WGS84 AEQD ground circle, reconstructed from all nine cached raw MVTs, never eight named IDs',
                         'geometry': 'Whole same-(layer,id) raw MVT geometry union. GeoJSON is ROI-clipped and used for population reconciliation only. No circle clipping before any raster sampling.',
                         'cnbh': 'Original EPSG32648 pixel/whole-footprint intersection areas; finite positive values with valid GDAL mask; weighted median, first cumulative >= half; any positive area retains CNBH.',
                         'bhdsi': 'Only CNBH wholly empty: original EPSG4326 pixel intersection area weighted mode; float64 labels rounded to float32 once; invalid/nonpositive empty; equal mode weights choose lower height; earlier valid label coverage takes precedence.',
                         'bothEmpty': 'Retain original Overture height/floors/default, runtime resolve expected null.',
                         'coverage': '0..1 positive CNBH native overlap area / complete footprint area, excluding holes.',
                         'javaComparison': 'Java UTM formula may differ sub-millimetre and weights use local ellipsoidal tangent metres. Height should select identical float32; coverage absolute tolerance 1e-5.',
                         'circleAreaM2': circle.area, 'circleSegments': 4096, 'nativeRasterResampling': False,
                         'externalProcessesStarted': False},
              'summary': summary, 'inputFootprints': identity(footprint_path), 'rawMvt': wire_report,
              'rasters': raster_metadata, 'generationBounds': bounds_note, 'boundaryRestoration': restored,
              'stadium': stadium, 'buildings': rows,
              'runtimeManifestExpected': str(root / 'client/game/tellus/data/building-heights/rasters/manifest.json')}
    output.mkdir(parents=True, exist_ok=True)
    with (output / 'reference.json').open('x') as stream:
        json.dump(result, stream, ensure_ascii=False, indent=2, allow_nan=False)
        stream.write('\n')
    features = [{'type': 'Feature', 'geometry': row['footprint'], 'properties': {k: v for k, v in row.items() if k not in ('footprint', 'bhdsiOverlap')}} for row in rows]
    with (output / 'whole-region-reference.geojson').open('x') as stream:
        json.dump({'type': 'FeatureCollection', 'features': features}, stream, ensure_ascii=False, allow_nan=False)
        stream.write('\n')
    print(json.dumps({'output': str(output), 'summary': summary, 'stadium': {k: stadium[k] for k in ('buildingId', 'name', 'heightMeters', 'source', 'cnbhCoverage')}}, ensure_ascii=False, indent=2), flush=True)


if __name__ == '__main__':
    main()
