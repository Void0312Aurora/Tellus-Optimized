#!/usr/bin/env python3
"""Prepare complete regional site packages, never per-chunk Overpass calls.

Examples:
  prepare_site_source.py --input query.json --bbox S W N E --output assets
  prepare_site_source.py --overpass-url https://overpass-api.de/api/interpreter \
      --bbox S W N E --output assets
  prepare_site_source.py --probe-overture URL --output verification

The original full input is copied verbatim; no named-building/site-ID filter,
1km-circle clipping, material guessing or education-to-pavement inference.
"""
import argparse
import bisect
import collections
import datetime
import gzip
import hashlib
import json
import math
import struct
import urllib.parse
import urllib.request
from pathlib import Path

TAG_QUERY = '''[out:json][timeout:90];(
 nwr({bbox})["leisure"~"^(pitch|track|sports_centre|stadium|park|garden|playground|fitness_station|swimming_pool)$"];
 nwr({bbox})["landuse"~"^(grass|recreation_ground|forest|meadow|village_green|flowerbed)$"];
 nwr({bbox})["landcover"="grass"];
 nwr({bbox})["amenity"="parking"];
 nwr({bbox})["highway"="pedestrian"]["area"="yes"];
 nwr({bbox})["area:highway"];
 nwr({bbox})["place"="square"];
);out body geom;'''


def sha(data):
    return hashlib.sha256(data).hexdigest()


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + '\n')


def classify(tags):
    t = {k: str(v).strip().lower() for k, v in tags.items() if v is not None}
    leisure = {'pitch': 'PITCH', 'track': 'TRACK', 'park': 'PARK', 'garden': 'GARDEN',
               'playground': 'PLAYGROUND', 'swimming_pool': 'SWIMMING_POOL',
               'stadium': 'VENUE', 'sports_centre': 'VENUE',
               'recreation_ground': 'RECREATION', 'fitness_station': 'RECREATION'}
    if t.get('leisure') in leisure:
        return leisure[t['leisure']]
    if t.get('amenity') == 'parking':
        return 'PARKING'
    if t.get('landcover') == 'grass' or t.get('natural') == 'grassland' or t.get('landuse') in ('grass', 'meadow', 'village_green'):
        return 'GRASS'
    if t.get('landuse') == 'recreation_ground':
        return 'RECREATION'
    if t.get('landuse') == 'flowerbed':
        return 'GARDEN'
    if (t.get('highway') == 'pedestrian' and t.get('area') == 'yes') or t.get('area:highway') in ('pedestrian', 'footway', 'path') or t.get('place') == 'square':
        return 'PEDESTRIAN'
    return None


def summary(payload):
    reasons = collections.Counter()
    kinds = collections.Counter()
    tag_keys = collections.Counter()
    objects = payload.get('elements', payload.get('features', []))
    for obj in objects:
        props = obj.get('properties') or {}
        tags = obj.get('tags', props.get('source_tags', props.get('tags', props)))
        if isinstance(tags, str):
            tags = json.loads(tags)
        if not isinstance(tags, dict):
            tags = {}
        tag_keys.update(tags.keys())
        normalized_tags = {k: str(v).strip().lower() for k, v in tags.items() if v is not None}
        if 'elements' in payload:
            if obj['type'] == 'node':
                reasons['non_area_node'] += 1
                continue
            if normalized_tags.get('area') == 'no':
                reasons['explicit_area_no'] += 1
                continue
            if obj['type'] == 'way':
                points = obj.get('geometry', [])
                if len(points) < 4 or points[0] != points[-1]:
                    reasons['non_area_open_way'] += 1
                    continue
                if classify(tags) == 'TRACK' and normalized_tags.get('area') != 'yes':
                    reasons['ambiguous_track_line'] += 1
                    continue
            elif obj['type'] == 'relation':
                if normalized_tags.get('type') != 'multipolygon':
                    reasons['non_multipolygon_relation'] += 1
                    continue
                # Raw relations are kept. JVM joins full member geometries and
                # decides completeness rather than accepting partial polygons.
                reasons['relation_requires_runtime_polygonization'] += 1
                continue
            else:
                reasons['non_area_geometry'] += 1
                continue
        elif (obj.get('geometry') or {}).get('type') not in ('Polygon', 'MultiPolygon'):
            reasons['non_area_geometry'] += 1
            continue
        if normalized_tags.get('area') == 'no':
            reasons['explicit_area_no'] += 1
        elif (kind := classify(tags)):
            kinds[kind] += 1
        elif props.get('kind') in {'PITCH', 'TRACK', 'PARK', 'GARDEN', 'GRASS', 'RECREATION', 'PLAYGROUND', 'PARKING', 'PEDESTRIAN', 'SWIMMING_POOL', 'VENUE'}:
            kinds[props['kind']] += 1
        else:
            reasons['unknown_use'] += 1
    return {'rawObjects': len(objects), 'classifiedPolygonObjects': sum(kinds.values()),
            'kindCounts': dict(kinds), 'skipReasonCounts': dict(reasons), 'originalTagKeyCounts': dict(tag_keys)}


def fetch_range(url, offset, size):
    if size < 0 or size > 32 * 1024 * 1024:
        raise ValueError('PMTiles range exceeds 32MiB probe budget')
    separator = '&' if '?' in url else '?'
    request = urllib.request.Request(url + separator + f'tellus_site_range={offset}-{size}',
                                     headers={'Range': f'bytes={offset}-{offset + size - 1}'})
    with urllib.request.urlopen(request, timeout=45) as response:
        data = response.read(size + 1)
        if response.status != 206 or len(data) != size or not response.headers.get('Content-Range', '').startswith(f'bytes {offset}-'):
            raise ValueError(f'Invalid range response: {response.status}, {len(data)}, {response.headers}')
        return data


def varint(data, position):
    value = shift = 0
    while True:
        byte = data[position]
        position += 1
        value |= (byte & 127) << shift
        if not byte & 128:
            return value, position
        shift += 7
        if shift > 63:
            raise ValueError('Oversized PMTiles/protobuf varint')


def directory(data):
    count, p = varint(data, 0)
    if count > 2_000_000:
        raise ValueError('PMTiles directory entry budget exceeded')
    ids, runs, lengths, offsets = [], [], [], []
    value = 0
    for _ in range(count):
        delta, p = varint(data, p)
        value += delta
        ids.append(value)
    for _ in range(count):
        value, p = varint(data, p)
        runs.append(value)
    for _ in range(count):
        value, p = varint(data, p)
        lengths.append(value)
    for i in range(count):
        value, p = varint(data, p)
        offsets.append(offsets[-1] + lengths[i - 1] if value == 0 and i else value - 1)
    return list(zip(ids, runs, lengths, offsets))


def tile_id(z, x, y):
    total = ((1 << (2 * z)) - 1) // 3
    for level in range(z - 1, -1, -1):
        scale = 1 << level
        rx, ry = scale & x, scale & y
        total += (3 * rx ^ ry) << level
        if ry == 0:
            if rx:
                x, y = scale - 1 - x, scale - 1 - y
            x, y = y, x
    return total


def fields(data):
    p = 0
    while p < len(data):
        key, p = varint(data, p)
        n, wire = key >> 3, key & 7
        if wire == 0:
            value, p = varint(data, p)
        elif wire in (1, 5):
            width = 8 if wire == 1 else 4
            value = data[p:p + width]
            p += width
        elif wire == 2:
            length, p = varint(data, p)
            value = data[p:p + length]
            p += length
        else:
            raise ValueError(f'Unsupported protobuf wire={wire}')
        yield n, wire, value


def probe(url, output, center):
    header = fetch_range(url, 0, 127)
    assert header[:8] == b'PMTiles\x03'
    ro, rl, jo, jl, lo, ll, to, tl = struct.unpack_from('<8Q', header, 8)
    internal, tile_compression, min_zoom, max_zoom = header[97], header[98], header[100], header[101]
    def decode(data, compression):
        if compression == 2:
            return gzip.decompress(data)
        if compression == 1:
            return data
        raise ValueError(f'Unsupported PMTiles compression={compression}')
    metadata = json.loads(decode(fetch_range(url, jo, jl), internal))
    z = min(14, max_zoom)
    lon, lat = center
    x = math.floor((lon + 180) / 360 * (1 << z))
    y = math.floor((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * (1 << z))
    target = tile_id(z, x, y)
    entries = directory(decode(fetch_range(url, ro, rl), internal))
    tile = None
    for _ in range(6):
        i = bisect.bisect_right([entry[0] for entry in entries], target) - 1
        if i < 0:
            break
        tid, run, size, offset = entries[i]
        if run:
            if target < tid + run:
                tile = decode(fetch_range(url, to + offset, size), tile_compression)
            break
        entries = directory(decode(fetch_range(url, lo + offset, size), internal))
    layers = []
    actual_land_use = []
    if tile is not None:
        (output / 'overture-base-sample.mvt').parent.mkdir(parents=True, exist_ok=True)
        (output / 'overture-base-sample.mvt').write_bytes(tile)
        for number, wire, data in fields(tile):
            if number != 3:
                continue
            fs = list(fields(data))
            keys = [v.decode() for n, w, v in fs if n == 3]
            name = next(v.decode() for n, w, v in fs if n == 1)
            layers.append({'layer': name, 'featureCount': sum(n == 2 for n, w, v in fs), 'allActualKeys': keys,
                           'hasSport': 'sport' in keys, 'hasSurface': 'surface' in keys, 'hasLeisure': 'leisure' in keys})
            if name == 'land_use':
                values = []
                for n, w, encoded in fs:
                    if n != 4:
                        continue
                    value = None
                    for vn, vw, raw in fields(encoded):
                        if vn == 1:
                            value = raw.decode()
                        elif vn == 2:
                            value = struct.unpack('<f', raw)[0]
                        elif vn == 3:
                            value = struct.unpack('<d', raw)[0]
                        elif vn in (4, 5, 7):
                            value = raw
                        elif vn == 6:
                            value = (raw >> 1) ^ -(raw & 1)
                    values.append(value)
                for n, w, encoded in fs:
                    if n != 2:
                        continue
                    feature_fields = list(fields(encoded))
                    encoded_tags = next((v for fn, fw, v in feature_fields if fn == 2), b'')
                    indices, position = [], 0
                    while position < len(encoded_tags):
                        index, position = varint(encoded_tags, position)
                        indices.append(index)
                    tags = {keys[indices[i]]: values[indices[i + 1]] for i in range(0, len(indices), 2)}
                    if isinstance(tags.get('source_tags'), str):
                        try:
                            tags['decodedSourceTags'] = json.loads(tags['source_tags'])
                        except ValueError:
                            tags['decodedSourceTags'] = None
                    actual_land_use.append(tags)
    report = {'status': 'ACTUAL_OVERTURE_BASE_PROBED', 'url': url,
              'probedAt': datetime.datetime.now().astimezone().isoformat(), 'headerSha256': sha(header),
              'minZoom': min_zoom, 'maxZoom': max_zoom, 'metadata': metadata,
              'sample': {'centerWgs84': list(center), 'z': z, 'x': x, 'y': y, 'found': tile is not None,
                         'bytes': len(tile) if tile is not None else 0, 'sha256': sha(tile) if tile is not None else None, 'layers': layers},
              'actualLandUseProperties': actual_land_use,
              'landUseSubtypeCounts': dict(collections.Counter(str(f.get('subtype')) for f in actual_land_use)),
              'landUseClassCounts': dict(collections.Counter(str(f.get('class')) for f in actual_land_use)),
              'decodedSourceTagKeys': dict(collections.Counter(k for f in actual_land_use if isinstance(f.get('decodedSourceTags'), dict) for k in f['decodedSourceTags'])),
              'scope': 'One actual archive metadata and actual geographic tile, including embedded source_tags; absence here does not establish absence in other distributions/releases.'}
    write_json(output / 'overture-base-probe.json', report)
    print(json.dumps(report, ensure_ascii=False, indent=2))


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--input', type=Path)
    p.add_argument('--output', type=Path, required=True)
    p.add_argument('--bbox', nargs=4, type=float, metavar=('SOUTH', 'WEST', 'NORTH', 'EAST'))
    p.add_argument('--id', default='regional-sites')
    p.add_argument('--overpass-url')
    p.add_argument('--query-file', type=Path)
    p.add_argument('--incomplete', action='store_true')
    p.add_argument('--probe-overture')
    p.add_argument('--center', nargs=2, type=float, default=[104.0815556, 30.6335392])
    args = p.parse_args()
    if args.probe_overture:
        probe(args.probe_overture, args.output, args.center)
        return
    if args.bbox is None:
        p.error('--bbox must declare the actual complete query region (not a circular filtered subset)')
    south, west, north, east = args.bbox
    if not (-90 <= south < north <= 90 and -180 <= west < east <= 180):
        p.error('bbox requires south<north and west<east in finite WGS84 coordinates')
    if not args.input and not args.overpass_url:
        p.error('--input or --overpass-url is required')
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    query = args.query_file.read_text() if args.query_file else TAG_QUERY.format(bbox=','.join(map(str, args.bbox)))
    if args.input:
        raw = args.input.read_bytes()
        provenance = {'inputPath': str(args.input.resolve())}
    else:
        req = urllib.request.Request(args.overpass_url, data=urllib.parse.urlencode({'data': query}).encode(),
                                     headers={'Content-Type': 'application/x-www-form-urlencoded'})
        with urllib.request.urlopen(req, timeout=120) as response:
            raw = response.read(256 * 1024 * 1024 + 1)
        provenance = {'endpoint': args.overpass_url}
    if len(raw) > 256 * 1024 * 1024:
        raise ValueError('Input exceeds 256MiB; split into explicitly covered packages')
    data = json.loads(raw)
    if not (isinstance(data, dict) and ('elements' in data or data.get('type') == 'FeatureCollection')):
        raise ValueError('Expected original Overpass JSON or GeoJSON FeatureCollection')
    input_summary = summary(data)
    complete = not args.incomplete and not data.get('remark') and not input_summary['skipReasonCounts'].get('non_multipolygon_relation')
    identity = sha(raw)
    package_name = f'query-{identity[:16]}.json'
    (output / package_name).write_bytes(raw)
    (output / 'query.overpassql').write_text(query)
    package = {'id': args.id, 'path': package_name, 'sha256': identity, 'coverage': args.bbox,
               'complete': complete, 'status': 'available', 'format': 'OverpassJSON' if 'elements' in data else 'GeoJSON',
               'inputBytes': len(raw), 'originalTimestamp': data.get('osm3s', {}).get('timestamp_osm_base'), **provenance}
    report = {'status': 'COMPLETE_SPATIAL_PACKAGE_PREPARED' if complete else 'INCOMPLETE_SPATIAL_PACKAGE_PREPARED',
              'createdAt': datetime.datetime.now().astimezone().isoformat(), 'package': package, 'inputSummary': input_summary,
              'fullInputPreservedByteForByte': True, 'featureIdOrNameWhitelist': False, 'circleFilterApplied': False,
              'coverageMeaning': 'Complete response to the declared selected-tag query within bbox; not complete land cover or a global dataset.',
              'materialInference': False, 'venueHandling': 'stadium/sports_centre are VENUE, not automatically pitches or solid surfacing.',
              'areaAdmission': 'Closed Overpass track ways require area=yes; area=no is skipped. GeoJSON polygons and multipolygon relations are explicit areas; JVM validates and assembles relation rings before claiming coverage.'}
    write_json(output / 'manifest.json', {'schemaVersion': 1, 'packages': [package], 'metadata': {'coverageMeaning': report['coverageMeaning'], 'query': query}})
    write_json(output / 'preparation-receipt.json', report)
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
