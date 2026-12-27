#!/usr/bin/env python3
"""Generate the same absent chunk through old/new real native servers and compare full payloads.

Requires two explicit source checkouts with the observation-only `generate` probe.
The source world/cache are read-only; each lane gets an independent fresh copy.
Uses the existing bounded process owner and report admission, never region writes.
"""
from __future__ import annotations
import argparse
import json
import os
from pathlib import Path
import sys
import uuid
import run_native_persistence_roundtrip as native


def code_manifest(root: Path) -> dict:
    # Baseline checkouts may still have the historical shared-source layout.
    return {str(path.relative_to(root)).replace('\\', '/'): native.sha256(path)
            for base in ('src', 'shared', 'mc1201/src', 'mc1211/src')
            for path in sorted((root / base).rglob('*.java')) if path.is_file()}


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(add_help=False)
    parser.add_argument('--baseline-root', type=Path, required=True)
    parser.add_argument('--baseline-ref', required=True)
    parser.add_argument('--target-x', type=int, required=True)
    parser.add_argument('--target-z', type=int, required=True)
    parser.add_argument('--candidate-pipeline', choices=('legacy', 'unified', 'default'), default='legacy')
    parser.add_argument('--require-runtime', action='store_true')
    parser.add_argument('--runtime-family-levels', action='store_true')
    parser.add_argument('--settle-native-details', action='store_true')
    extra, remaining = parser.parse_known_args(argv)
    args = native.parse_args(remaining)
    if not args.execute or args.populate_lifecycle:
        raise ValueError('generation A/B requires --execute without lifecycle mutation')
    baseline = extra.baseline_root.resolve(strict=True)
    candidate = args.project_root.resolve(strict=True)
    pair = args.run_dir.resolve()
    if pair.exists():
        raise ValueError('fresh pair directory required; no reset or deletion')
    world = args.world_template.resolve(strict=True)
    cache = args.cache_template.resolve(strict=True)
    for source in (baseline, candidate, world, cache):
        native.assert_separate(pair, source)
    native.assert_separate(baseline, candidate)
    # Existing anchor proves admitted historical world/native version provenance.
    native.inspect_world(world, args.dimension, args.chunk_x, args.chunk_z)
    for port in (args.port, args.port + 1):
        if not 1024 <= port <= 65535:
            raise ValueError('port outside admitted range')
        native.port_free(port)
    original_world, original_cache = native.file_manifest(world), native.file_manifest(cache)
    code = {label: code_manifest(root) for label, root in [('baseline', baseline), ('candidate', candidate)]}
    pair.mkdir(parents=True, exist_ok=False)
    report = {'status': 'RUNNING', 'module': args.module, 'baselineRef': extra.baseline_ref,
              'world': str(world), 'cache': str(cache), 'sourceOrigin': args.source_origin,
              'target': [extra.target_x, extra.target_z], 'syntheticSampler': False,
              'code': code, 'lanes': [], 'scope': 'new native FULL generation and save, not a world transaction/restart'}
    native.write_json(pair / 'source-world-manifest.json', original_world)
    native.write_json(pair / 'source-cache-manifest.json', original_cache)
    probe_id = str(uuid.UUID(args.probe_id)) if args.probe_id else str(uuid.uuid4())
    try:
        for ordinal, (label, project) in enumerate([('baseline', baseline), ('candidate', candidate)]):
            run = pair / label
            prepare = list(remaining)
            prepare.remove('--execute')
            prepare += ['--prepare-only', '--project-root', str(project), '--run-dir', str(run), '--probe-id', probe_id]
            if native.main(prepare) != 0:
                raise ValueError('copied world/cache preparation failed')
            lane_args = native.parse_args(prepare)
            lane_args.project_root = project
            lane_args.chunk_x, lane_args.chunk_z = extra.target_x, extra.target_z
            lane_args.port = args.port + ordinal
            lane_args.require_native_runtime = label == 'candidate' and extra.require_runtime and extra.candidate_pipeline != 'legacy'
            properties = run / 'server.properties'
            properties.write_text(properties.read_text(encoding='utf-8').replace(
                f'server-port={args.port}', f'server-port={lane_args.port}'), encoding='utf-8')
            if label == 'candidate' and extra.runtime_family_levels:
                if not extra.require_runtime or extra.candidate_pipeline == 'legacy':
                    raise ValueError('explicit native runtime-family acceptance requires unified lifecycle')
                pack = run / 'world/datapacks/native-runtime-families'
                pack.mkdir()
                native.write_json(pack / 'pack.mcmeta', {'pack': {'pack_format': 15 if args.module == 'mc1201' else 48, 'description': 'Native runtime family lifecycle fixture; no new generated terrain'}})
                definitions = pack / 'data/tellus/dimension'; definitions.mkdir(parents=True)
                preset_path = project / args.module / 'src/main/resources/data/tellus/worldgen/world_preset/earth.json'
                if not preset_path.is_file():
                    # Explicit historical candidate checkout, before source consolidation.
                    preset_path = project / 'src/main/resources/data/tellus/worldgen/world_preset/earth.json'
                preset = json.loads(preset_path.read_text(encoding='utf-8'))
                native.write_json(definitions / 'native_runtime_earth.json', preset['dimensions']['minecraft:overworld'])
                native.write_json(definitions / 'native_runtime_sphere.json', {'type': 'tellus:earth_surface', 'generator': {
                    'type': 'tellus:sphere_face', 'geometry_version': 2, 'mapping': 'rancic-ccam30-double-v1',
                    'biome_source': {'biome': 'minecraft:plains'}, 'face': 0, 'world_scale': 1.0, 'sea_level': 64,
                    'min_y': -2032, 'height': 4064}})
            env = os.environ.copy()
            for name in ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS'):
                if 'tellus.' in env.get(name, ''):
                    raise ValueError('ambient Tellus JVM options require a clean environment')
            options = ['tellus.persistence.probe=true', f'tellus.persistence.probe.id={probe_id}',
                       f'tellus.persistence.probeRoot={run / "world"}', 'tellus.sphere.syntheticSampler=false',
                       f'tellus.gameDir={run}', f'tellus.configDir={run / "config"}', 'tellus.chunkgen.threads.max=1']
            if label == 'candidate' and extra.candidate_pipeline != 'default':
                options.append(f'tellus.worldgen.pipeline={extra.candidate_pipeline}')
            if extra.settle_native_details:
                options.append('tellus.persistence.probe.awaitDetails=true')
            if label == 'candidate' and extra.runtime_family_levels:
                options.append('tellus.persistence.probe.runtimeFamilies=true')
            env['JAVA_TOOL_OPTIONS'] = ' '.join(filter(None, [env.get('JAVA_TOOL_OPTIONS', ''),
                *(f'"-D{option}"' for option in options)]))
            command = [str(project / ('gradlew.bat' if os.name == 'nt' else 'gradlew')),
                       f'-PtellusTargets={args.module}', f'-PtellusRunDir={run}', f'-PtellusBenchmarkHeap={args.heap}',
                       f':{args.module}:runServer', '--args=--nogui', '--offline', '--no-daemon',
                       '--no-parallel', '--max-workers=1', '--console=plain']
            phase = native.run_phase(lane_args, run, run / 'evidence', command, env, 'generate', probe_id)
            report['lanes'].append({'label': label, 'project': str(project), 'command': command,
                                    'jvmProperties': options, **phase})
            if label == 'candidate' and extra.candidate_pipeline in ('unified', 'default'):
                observation = phase['native'].get('nativeProductionObservation', {})
                if phase['native'].get('nativeProductionMode') != 'UNIFIED' or observation.get('stages') != ['BIOMES', 'TERRAIN', 'CARVERS', 'DECORATION'] or observation.get('failures'):
                    raise ValueError('candidate did not run the complete actual unified native production chain')
                if not any('shared chunk writer' in backend for backend in observation.get('backends', [])):
                    raise ValueError('candidate did not use the existing provider/kernel/shared writer backend')
                if extra.require_runtime:
                    runtime = phase['native'].get('runtimeLifecycle', {})
                    if runtime.get('bootstrapInstalled') is not True or runtime.get('configuredMode') != 'UNIFIED' or runtime.get('targetAttached') is not True or runtime.get('targetAdapter') != 'CubeNetGeneratorRuntimeAdapter':
                        raise ValueError('actual target native lifecycle adapter was not attached')
                    if runtime.get('tickCallbacks', 0) < 1 or runtime.get('attached', 0) != runtime.get('registrations') or runtime.get('registrations', 0) < 1:
                        raise ValueError('native registry tick/unique attachment evidence missing')
                    if extra.runtime_family_levels:
                        adapters = runtime.get('adapters', [])
                        if {a.get('adapter') for a in adapters} != {'EarthGeneratorRuntimeAdapter', 'CubeNetGeneratorRuntimeAdapter', 'SphereFaceGeneratorRuntimeAdapter'} or runtime['registrations'] != 3:
                            raise ValueError('three actual typed native family adapters required')
                        earth = next(a for a in adapters if a['adapter'] == 'EarthGeneratorRuntimeAdapter')
                        if earth.get('nativeDeferredTickCallbacks') != runtime['tickCallbacks'] or earth.get('nativeUnloadCallbacks') != 1 or phase['native'].get('explicitOwnedEarthUnloadDispatchWithoutDemandLoad') is not True:
                            raise ValueError('actual Earth single tick/unload dispatch evidence differs')
            native.write_json(pair / 'generation-parity.json', report)
        old, new = [lane['native'] for lane in report['lanes']]
        fields = ('generatedBlockDigest', 'generatedBiomeDigest', 'generatedNativeNBTDigest', 'generatedLifecycleCounts',
                  'generatedNativeStatus', 'generatedDataVersion')
        if extra.settle_native_details:
            if not old.get('settledNativeDetailInputs') or not new.get('settledNativeDetailInputs'):
                raise ValueError('both real native detail inputs must be settled explicitly')
            fields += ('settledNativeDetailInputs',)
        report['differences'] = {field: {'baseline': old.get(field), 'candidate': new.get(field)}
                                 for field in fields if old.get(field) != new.get(field)}
        if report['differences']:
            raise ValueError('new native FULL generation parity differs; retain raw SNBT and logs')
        report['status'] = 'PASS'
        return 0
    except BaseException as error:
        report['status'] = 'FAILED'
        report['error'] = f'{type(error).__name__}: {error}'
        raise
    finally:
        intact = native.file_manifest(world) == original_world and native.file_manifest(cache) == original_cache
        source_intact = code['baseline'] == code_manifest(baseline) and code['candidate'] == code_manifest(candidate)
        report['sourceWorldAndCacheUnchanged'] = intact
        report['sourceCodeUnchangedDuringRun'] = source_intact
        if not intact or not source_intact:
            report['status'] = 'FAILED'
        native.write_json(pair / 'generation-parity.json', report)
        if not intact or not source_intact:
            raise ValueError('source world/cache/code changed during native A/B run')


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except Exception as error:
        print(f'native generation parity: {type(error).__name__}: {error}', file=sys.stderr)
        raise SystemExit(2)
