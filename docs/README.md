# Tellus documentation and development

The current project builds **Minecraft 1.20.1 Fabric** (`mc1201`) only. The
[root README](../README.md) is the installation and usage entry point. This
index separates current implementation guides from research and historical
evidence; a historical success or design proposal is not a current feature
guarantee.

## Development

- Game sources and resources: [main](../mc1201/src/main/),
  [client](../mc1201/src/client/) and [test](../mc1201/src/test/). The
  [module build](../mc1201/build.gradle) defines dependencies, Java toolchains,
  packaging and run/test tasks; [settings.gradle](../settings.gradle) selects
  the sole target. There is no active multi-version shared-source layer.
- [Tellus GPS](../addons/tellus-gps/README.md) is a separate client add-on
  built on request with its own Gradle init script.
- [tools](../tools/) contains repeatable data preparation, research and
  acceptance utilities, not game source sets. The Distant Horizons fork is
  maintained separately; see the [current compatibility and fork tooling](../compat/distant-horizons/README.md).

Use the checked-in Gradle wrapper with JDK 25, matching CI. The game, mod
bytecode and configured Java toolchain target Java 17. Gradle can provision
the toolchain; an offline build still requires the wrapper, toolchain and
all dependencies to be cached. From the repository root:

```sh
./gradlew build                    # compile, package, and run verification
./gradlew :mc1201:test             # ordinary unit/regression suite
./gradlew :mc1201:testParallelChunkgen  # opt-in parallel generation suite
./gradlew :mc1201:runClient
./gradlew :mc1201:runServer
```

On Windows, use `gradlew.bat`. `:mc1201:check` includes the ordinary and
parallel-generation tests; use `build` when validating the actual mod JAR
under `mc1201/build/libs/`. The legacy selector `-PtellusTargets=mc1201`
is accepted but unnecessary. Use an isolated run directory for experiments;
see the [headless benchmark](headless-benchmark.md) and
[client acceptance instructions](cube-net-client-acceptance.md).

The [CI workflow](../.github/workflows/gradle.yml) builds on pushes, pull requests
and manual runs; it publishes `dev-build` only when manually dispatched on
`main`. See the root [publication instructions](../README.md#development-builds-and-publication)
for DH artifacts and distribution prerequisites. A successful build is not
stable-release or gameplay acceptance.

## Current implementation and verification

- [Generator architecture](architecture/README.md),
  [deferred work and limitations](architecture/deferred-workstreams-status.md).
- [Cube-Net setup and behavior](cube-net-generator.md),
  [integration status](cube-net-integration-status.md),
  [world settings](cube-net-deferred-settings.md), and
  [structure parity](cube-net-structure-parity.md).
- [Sphere-Face setup and limits](sphere-face-generator.md),
  [spherical geometry](sphere-world-geometry.md),
  [projected Earth compatibility geometry](global-map-geometry.md), and
  [geodetic data sampling](geodetic-data-path.md).
- [Site-generation implementation notes](site-integration-plan.md) and
  [native site integration](site-native-phase2.md).
- [Headless generation and runtime probes](headless-benchmark.md),
  [interactive client acceptance](cube-net-client-acceptance.md), and the
  [validation index](validation/README.md) for replay commands and dated results.

## Research (not runtime acceptance)

Preserve the recorded methods, limitations and compact outputs alongside
these reports. Reproduction tools are separate from the normal Gradle build.

- [Mapping decision baseline](research/mapping-decision-baseline.md) and
  [singular-cap baseline](research/spherical-incision-baseline.md).
- [Conformal cube validation](research/conformal-cube-validation.md) and its
  [numerical tools](../tools/conformal/README.md).
- [Eight-vertex geographic validation](research/eight-vertex-geographic-validation.md),
  [mapping geographic comparison](research/mapping-geographic-comparison.md),
  [high-value place coverage](research/geography/poi-coverage-validation.md), and
  [geographic reproduction tools](../tools/geography/README.md).
- [Spherical lattice RFC experiment](spherical-lattice-rfc-validation.md) and
  [world feasibility/design plan](spherical-world-feasibility-plan.md).

## Historical design and migration records

The original [architecture designs](architecture/README.md#design-and-historical-findings)
and [historical validation](validation/README.md) remain useful as reasoning
and evidence, not as a requirement to restore every proposed abstraction.

- [Cube-Net seam continuity](cube-net-seam-continuity.md),
  [DH seam design](design/cube-net-dh-seam-rendering-20261028.md), and
  [Sodium staging](sodium-native-seam-rendering.md).
- [Upstream integration](upstream-0.8.4-integration.md),
  [Cube-Net 1.21.1 port](cube-net-mc1211-port.md),
  [Minecraft 26.3 port](minecraft-26.3.md), and
  [DH 3.3.1 integration](distant-horizons-3.3.1.md).
- [Arnis migration audit](arnis-tellus-migration.md),
  [Arnis site reuse](arnis-site-reuse.md),
  [Cube-Net reuse audit](cube-net-reuse-audit.md), and
  [physical-core generation experiment](physical-core-optimization.md).

## Maintenance conventions

- Prefer the existing Minecraft 1.20.1 source sets and concrete code paths.
  Reuse proven shared rules; do not restore a multi-version directory,
  speculative interface or test-only helper as production infrastructure.
  Preserve upstream behavior and existing world/save contracts unless a
  deliberate, tested change requires otherwise.
- When behavior, configuration, commands or support changes, update the
  corresponding current guide/status in the same change. Keep closed work
  and remaining limitations distinct. Do not duplicate long reports into the
  README or build a separate process framework around a small change.
- Choose verification appropriate to the change. State the tested commit,
  target, command, relevant runtime/data versions and observed result; distinguish
  compilation, unit/regression tests, synthetic smoke runs, real-data runtime
  checks and connected-client acceptance. Identify unavailable external inputs
  and checks not run instead of treating them as passes.
- Keep research provenance, source/license information and useful compact
  fixtures/results. Store regenerable classes, datasets, saves, caches, logs
  and screenshots in ignored local output directories. Use fixed Git commits
  for old evidence, and avoid silently overwriting or relabelling old results
  with current claims.
