# Tellus generator architecture

The active checkout targets Fabric 1.20.1 and keeps all game source sets under `mc1201/src`. Earth, Cube-Net, and Sphere-Face remain distinct generation paths with shared geometry, data and production rules; the actual source/tests specify the current interfaces.

## Design and historical findings

- [Coordinate and ownership context](tellus-coordinate-context.md): geodetic identity, Earth compatibility, spherical noise, face ownership and apron semantics.
- [Settings/runtime design](tellus-generator-settings-runtime.md) and [decision-kernel design](tellus-decision-kernel.md): original migration design, not a requirement to retain proposed or obsolete interfaces.
- [Generator parity audit](generator-parity-audit-20261110.md) and [deferred implementation status](deferred-workstreams-status.md): dated findings, scope, and remaining limitations, not fresh acceptance claims.
- [Cube-Net generator](../cube-net-generator.md), [site integration](../site-integration-plan.md) and [validation](../validation/README.md): current entry points and compact historical evidence.

The old staged review series and migration plan can be read exactly at [5abcc47](https://github.com/Void0312Aurora/Tellus-Optimized/tree/5abcc4733debe8ba4a7286aada2ff6fae7161d88/docs/architecture); their evidence is retained in Git rather than duplicated as active project documentation. In particular, historical 1.21.1 results do not imply that target is built in this focused checkout.
