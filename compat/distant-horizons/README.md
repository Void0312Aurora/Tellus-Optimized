# Distant Horizons compatibility and source patches

## Current Tellus checkout

Tellus builds for Fabric 1.20.1, compiles against DH API 7.1.0, and requires
API 7.1 or newer to register its DH generation integration. The current release
reference is `distant-horizons-3.3.4-tellus.1` (see the
[build workflow](../../.github/workflows/gradle.yml)). Install only the DH
jar for this Minecraft/loader combination. A stock DH build without the
Tellus availability extension falls back to legacy downloads; it is not a
substitute for the extended-height fork.

Cube-Net currently uses the native-chunk LOD path to preserve generated
features, not the experimental direct terrain-only path. See the
[current development status](../../docs/cube-net-integration-status.md).

The DH fork is maintained separately. Its source checkout and built jars are
not included in the active Tellus source tree. The scripts below are pinned to
**3.3.1-tellus.1**: they are not a 3.3.4 build/qualification procedure. This
repository retains the 3.3.4 packaging patch separately, but does not contain
the complete pinned 3.3.4 source/build inputs and a matching verification
recipe. Publication requires the prepared DH release assets, as explained in
the [main README](../../README.md); no new 3.3.4 acceptance follows from
building Tellus against its API.

## Reproducing the historical 3.3.1 fork

This directory keeps the fork changes reviewable and reproducible even though
`third_party/` is excluded from the Tellus repository. For 3.3.1 the loader
patch and two core patches contain the loader/rendering changes and the separate core/API
changes, including tests.
Their code is covered by Distant Horizons' LGPL-3.0 license.

Pinned upstream sources:

- [Distant Horizons 3.3.1](https://gitlab.com/distant-horizons-team/distant-horizons/-/tree/3.3.1), commit `f0cefb7a994a670ca653e3dd52ff345275018724`.
- [Distant Horizons core](https://gitlab.com/distant-horizons-team/distant-horizons-core/-/tree/b0a5f3506364485eb9e4cd94b5343304adb6c88c), commit `b0a5f3506364485eb9e4cd94b5343304adb6c88c`.
- Release version `3.3.1-tellus.1`; official API `7.1.0` plus the optional Tellus generation-availability method.

Use a fresh upstream checkout at the pinned revision, initialize its submodules,
then apply `patches/loader.patch` at the loader repository root and
`patches/core.patch` followed by `patches/core-render-order.patch` inside
`coreSubProjects`. Use absolute patch paths when invoking `git apply` from those
directories. The historical local fork had these changes already; do not
apply them twice or assume that they apply unchanged to 3.3.4.

`core-render-order.patch` fixes the Iris/DH first-frame ordering bug. DH first
fills `DhApiRenderParam` so its normal event handlers receive a valid client
level, lets Iris update `deferTransparentRendering`, then recomputes the render
pass before calling the LOD renderer. This removes the stale
`OPAQUE_AND_TRANSPARENT` pass without moving the event before DH's parameter
initialization.

To rebuild the pinned **3.3.1** fork, from the Tellus root with `JAVA_HOME`
pointing to JDK 25 and its patched source available at the default
`third_party/distant-horizons-tellus` path (or pass `--fork`):

```sh
python3 compat/distant-horizons/build.py
python3 compat/distant-horizons/verify_jars.py output/dh-3.3 \
  --api /path/to/DistantHorizonsApi-7.1.0.jar \
  --iris /path/to/iris-fabric-1.11.4+mc26.2.jar \
  --iris /path/to/iris-1.11.6+26.3-fabric.jar
```

The DH build script runs all five historical DH Minecraft targets sequentially,
stages ten loader-specific jars, and preserves the core/API test reports. This
does not restore any other Tellus build target. The fork's Gradle build also uses
JDK 17 and 21 toolchains for older Minecraft versions. Add `--offline` when the
required dependencies are already cached. Validation emits `manifest.json` and
`SHA256SUMS.txt`; it checks archive integrity, loader versions, Java versions,
official API member preservation, shared translations/core bytecode, the Tellus
availability extension, and compiled Iris references.

See [the historical integration notes](../../docs/distant-horizons-3.3.1.md)
for behavior, compatibility, and the original runtime validation. Runtime
probe sources and logs were written under the original local
`output/dh-3.3/`; that directory is not included in this checkout.

## Forge 1.20.1 packaging fix for the 3.3.4 fork

`patches/multi-release.patch` records the fix applied to the historical 3.3.4
loader checkout. The patch was recorded in
[Tellus commit `54fb3eb`](https://github.com/Void0312Aurora/Tellus-Optimized/commit/54fb3eb05ea04704e2314b2d3fe8a569fca61b05),
not a pinned revision of the DH loader checkout. It normalizes the final `shadeDowngradedApi` jar:
when JVMDowngrader has flattened `META-INF/versions`, the stale `Multi-Release`
manifest flag is removed. Real multi-release jars keep their flag and entries.
This prevents Forge 1.20.1's SecureJarHandler from failing before mod startup.
The retained 3.3.1 verifier also checks for this metadata mismatch, but still
expects 3.3.1 filenames and metadata. It cannot qualify a 3.3.4 release as-is.
