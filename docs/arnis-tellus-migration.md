# Arnis 3.x migration audit

This records the original source audit and reuse decisions. The external
`earth_compare/arnis-src` checkout was its local audit input, not a dependency
or a directory in the active Tellus tree. The current target is Fabric
1.20.1; see the [generator reference](cube-net-generator.md) for actual
road/building behavior, and [site reuse](arnis-site-reuse.md) for the separate
site-layout adaptation and source attribution.

The local Arnis source audit is against tag `v3.3.0` (`c96872e`) in
`earth_compare/arnis-src`. Tellus already carried a Java port of the older
Arnis facade and road rules, so the useful 3.x work was selected by comparing
source behavior rather than copying files wholesale.

The first migrated piece, retained in the current
[`ArnisBuildingVariants`](../mc1201/src/main/java/com/yucareux/tellus/worldgen/arnis/ArnisBuildingVariants.java),
is deterministic high-rise
style selection based on material hints, building proportions, and a stable
blueprint seed. It covers glass, glass-corner, grid, contemporary, modern,
and masonry treatments while preserving Tellus' existing `BuildingStyle` and
material palette. All chunks of one blueprint receive the same result.

Arnis' photograph manifest and Mapillary facade pipeline are intentionally not
copied into Tellus' procedural block generator. They require external image
assets, loading and scaling rules, and a separate data/licensing path. Arnis'
bridge modules likewise depend on bundled schematic assets. Tellus' native
Cube-Net bridge/tunnel profile and overlay remain procedural, with
whole-feature height planning and separate ground/deck elevations; these
are not an import of the bundled Arnis schematics.

The migration is therefore incremental: portable deterministic building
selection is in the Java generator; asset-backed facades and modular bridge
schematics are outside the implemented adaptation. The audit does not
establish real-world visual equivalence to Arnis exports.
