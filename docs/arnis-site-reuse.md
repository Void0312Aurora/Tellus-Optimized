# Arnis site reuse: native-face planar layouts

> The dated phase results include historical 1.21.1 checks; the active Tellus
> target is Fabric 1.20.1. This page records the reuse contract and license
> provenance. For current source packages, runtime enablement, vegetation
> guards and automatic elevation anchors, see
> [the site integration reference](site-integration-plan.md). The results
> below are not a new run.

## Phase-one correction (2026-11-17)

The Java adaptation now admits track earthworks only for explicit area geometry
whose every raster component borders a real source infield hole. Ambiguous closed
OSM track ways are source omissions; single outer polygons without an infield are
`AMBIGUOUS_TRACK_AREA`, not inferred stadiums. Indoor sites are deferred before
terrain sampling. Exact track masks receive cover and boundary strokes only;
requested lane counts are retained in diagnostics, with lane layout explicitly
deferred rather than silently limited to four.

The compositor now has independent earthwork, surface and fixture ownership.
Outside grading does not suppress lower green cover; null layout contributions
leave lower surfaces visible. Fixtures are selected from the final surface owner.
Content-based arbitration excludes source IDs and names. Every raster cell of a
candidate court including its line-width margin must fit the usable mask, otherwise
its lines and fixtures are omitted while valid base cover remains. This is a
conservative admission change, not a full internal rectangle-fitting algorithm.

Shared source registration and complete-neighborhood **input preparation** are
implemented. The historical phase two added an opt-in native
terrain/surface/fixture path for 1.20.1 and then-supported 1.21.1, including
integer final-ground queries and rotated apron mapping. The active 1.20.1
path subsequently gained hard-site vegetation write guards and approximate
automatic anchors from adjoining natural road/building heights. Deployment,
real-DEM/world-save and DH visual acceptance remain separate;
see [phase-two implementation and limits](site-native-phase2.md) and
[the integration plan](site-integration-plan.md).

## Audited upstream and attribution

This is a **modified Java adaptation**, not a Rust WorldEditor integration and not
an unmodified Arnis feature set. Source checked locally at
`earth_compare/arnis-src`, origin <https://github.com/louis-e/arnis>, commit
`c96872e0fa21573402d1b731ea87f796e8caa1d2` (2026-10-05,
“Merge pull request #1384 from louis-e/prepare-3.3.0-release”).

The upstream LICENSE is **Apache License 2.0**; the upstream NOTICE attributes
Arnis to **Copyright (c) 2022-2026 Louis Erbkamm (louis-e)**. The modified Java
file preserves that attribution, identifies the pinned revision and labels
Tellus modifications. Complete upstream NOTICE and LICENSE are reproduced below
for distribution with this source documentation. Tellus's root LGPL-3.0 text is
not replaced, and this adaptation does not import Arnis's third-party map assets,
bundled cars/playground models, or their data licenses.

Audited reused code paths:

- [`sport_pitches.rs:13–189`](https://github.com/louis-e/arnis/blob/c96872e0fa21573402d1b731ea87f796e8caa1d2/src/element_processing/sport_pitches.rs#L13-L189): first recognized semicolon-separated sport; longest-edge local U/V frame;
  minimum dimensions; soccer centre circle/halfway/penalty boxes; basketball
  centre/key/free-throw arcs; tennis singles/service boxes; clipped simple goals
  and tennis nets. Soccer, basketball, tennis line formula proportions and
  original `abs(distance) <= 0.6` raster stroke are retained.
- [`leisure.rs:26–50,95–183`](https://github.com/louis-e/arnis/blob/c96872e0fa21573402d1b731ea87f796e8caa1d2/src/element_processing/leisure.rs#L26-L183): category cover, explicit `surface=*` priority, green-space plants, protected
  water/other-area exclusions, and actual call to `draw_pitch_markings`.
- [`landuse.rs:31–60`](https://github.com/louis-e/arnis/blob/c96872e0fa21573402d1b731ea87f796e8caa1d2/src/element_processing/landuse.rs#L31-L60): grass-family cover only. **The upstream `education => POLISHED_ANDESITE`
  blanket campus paving is intentionally excluded.**
- [`amenities.rs:284–417`](https://github.com/louis-e/arnis/blob/c96872e0fa21573402d1b731ea87f796e8caa1d2/src/element_processing/amenities.rs#L284-L417): parking surface priority, 4-block-wide / 8-block-deep bays and 5-block
  unmarked driving aisles. Cars, lamp posts and their WorldEditor operations are
  outside this first adaptation.
- [`surfaces.rs`](https://github.com/louis-e/arnis/blob/c96872e0fa21573402d1b731ea87f796e8caa1d2/src/element_processing/surfaces.rs): known surface tag families, reduced to concrete version-neutral materials
  rather than copying a randomized block palette.

## Layout API and coordinates

`ArnisSiteLayout.create(SitePlan plan, long seed)` returns an immutable layout:

- `surfaceAt(int x, int z) -> Material`, nullable outside the actual footprint,
  on protected cells, inside a track's explicit source infield hole, or for unsupported plans.
- `markedAt(int x, int z) -> boolean` identifies white planar line cells.
- `placements() -> List<Placement>`; `Placement(int x,int z,int dy,Material material)`.
  Coordinates are **canonical native-face U/V**, not planar net or chunk-relative.
  `dy` is relative to the Plan's ground-top solid Y and is 1 or 2. A renderer
  uses the same whole-plan platform reference (`surfaceY(x,z) + dy`) and retains
  its usual above-ground clearance checks; this class never samples DEM or
  computes another height average.
- `statistics()`, `reasons()`, `supported()` report actual surface/mark/prop counts,
  requested/drawn/omitted courts, protected cells and track lanes.

All marks and facilities obey `plan.contains(x,z) && !plan.protectedAt(x,z)`.
There are **no horizontal out-of-footprint exceptions**, including goal bars and
net tops. A prop's target being protected simply omits that prop. Immutable plans
and coordinate hashes make layout independent of chunk visitation/query order;
seed only changes sparse green-space plant selection, not surveyed geometry.
The decoration salt uses an order-independent complete native-mask hash and kind,
not a source ID: an arbitrary feature ID rename leaves all layout output intact.

## Tellus adaptations, inferences and explicit omissions

The Plan exposes a raster mask, not projected raw ring vertices. Therefore the
orientation is the longest edge of the **whole-mask boundary convex hull** (with
canonical direction and local extent recentering), an explicit Tellus adaptation
of Arnis's longest source-way edge. It is computed once for the whole feature,
never from a clipped chunk. The final rectangular court markings are inset and
clipped to the real mask/holes/protection; a concave indentation is not itself
painted as a new court boundary.

| Use | Implemented | Inference / omission |
|---|---|---|
| Soccer / football | Arnis proportions, halfway/circle/boxes, simple iron-bar goals | Rectangular local frame, not surveyed FIFA dimensions |
| Basketball | Arnis halfway/circle/key/free-throw arc rules | **No basketball hoops/backboards in this first version**; reason `BASKETBALL_MARKINGS_ONLY_NO_HOOPS` |
| Tennis | Arnis singles/service lines and clipped net | `padel`/`paddle_tennis` use simplified tennis-family layout, not regulation padel walls |
| Quantity > 1 | Deterministic grid subdivision with gaps and per-court size admission | Grid position is inferred, not newly surveyed courts; reasons `QUANTITY_GRID_INFERRED:*`; courts with any unusable required raster cells omitted |
| Missing quantity | One inferred court, if sport and size permit | `QUANTITY_UNSPECIFIED_INFERRED_ONE` |
| Too small / quantity cannot fit / quantity > 64 | Category/surface cover only, zero invented giant court | Explicit `PITCH_TOO_SMALL_*`, `QUANTITY_NO_FIT_*`, `QUANTITY_LIMIT_*` reasons |
| Unknown / missing / `multi` sport | Cover only, **no specialized lines or props** | Explicit `*_NO_INVENTED_MARKINGS` |
| Badminton | **Tellus addition:** rectangular doubles/singles and short/long service lines, net | Upstream classified badminton as generic centre-circle sport; that incorrect appearance is not reused |
| Table tennis | **Tellus addition:** small blue table tops and clipped above-table iron-bar net | Quantity splits tables; not a rebranded upstream generic court |
| Track | **Tellus correction:** exact admitted area mask, explicit infield hole and boundary strokes | No inferred annulus or lane layout. Every component requires a real hole; source and plan admission explicitly downgrade ambiguous inputs |
| Parking | Bay/aisle proportions reused in the rotated local frame | No bundled cars or lamps; note contains `NO_CARS`; aisles retain base material |
| Park / garden / grass / recreation | Explicit surface override or grass cover and sparse plants | No copied trees/bush models; existing Tellus vegetation owns trees. At most 128 seeded plants, with interior/protection clearance |
| Playground | Category/surface cover | No bundled playground structures, reason `PLAYGROUND_COVER_ONLY_NO_BUNDLED_STRUCTURES` |
| Pedestrian | Category/surface cover | No invented pedestrian routing; eligible hard-surface earthwork is owned by SitePlan, not this layout |
| Venue / education boundary | No blanket surface | `VENUE_BOUNDARY_ONLY_NO_BLANKET_PAVING` |
| Swimming pool | **Deferred by current SitePlan UNSUPPORTED** | No excavation, water or pool rendering is claimed. `WATER` is a future semantic enum value; reason `POOL_DEFERRED_BY_PLAN_NO_EXCAVATION_OR_WATER` |

Recognized `surface=*` overrides category defaults. Unknown surface strings retain
category cover with an observable reason, rather than pretending the surface was
recognized. A plan fallback other than NONE produces no surfaces, lines or props.
Nested track/pitch ordering and shared elevation are owned by SitePlan/Overlay;
this class neither sorts separate sites nor raises one platform above another.

## Validation

The current `ArnisSiteLayoutTest` has 12 pure JUnit tests: all-six-face rotated orientation,
concave geometry plus holes, tiny/unknown/untagged sports, quantity-four and
no-fit degradation, explicit/unknown surfaces, protected roads/buildings/water
mask, exact track infield and deferred lanes, added badminton/table tables, seeded sparse plants
and query order, parking aisles, venue and unavailable-elevation fallback.

Historical prototype validation: an isolated `javac --release 17` run against the then-current `SitePlan` and
`OsmSiteFeature`, cached pure geometry classes, JUnit 5.10.2 and fastutil 8.5.9
passed **11/11** (including arbitrary source-ID alias invariance). Initial runner execution lacked fastutil; adding the cached
scanline dependency resolved the classpath failure. No Gradle invocation, client
startup, world generation, deployment or visual acceptance was performed by this
layout task. At that stage the full Gradle and native source/ProtoChunk
checks had not yet been performed.

The historical phase-one validation is separate from the isolated runner:
the targeted mc1201 and mc1211 Gradle tasks each ran 110 cases (108 passed,
2 expected skips, zero failures), and the opt-in regional source/pure-planning
task passed independently. Native terrain/block writers were pending at that
stage, not in the current implementation: phase two exercised native
ProtoChunks and rotated apron writes, and later tests cover vegetation guards
and automatic anchor inputs. None of these bounded tests implies complete
natural-DEM, persisted-world or client/DH visual acceptance. See the dated
[phase-two evidence](site-native-phase2.md) and the current
[integration plan's test entry and limits](site-integration-plan.md#验收与证据).

## Upstream NOTICE (verbatim)

```text
Arnis
Copyright (c) 2022-2026 Louis Erbkamm (louis-e)

This product is developed and maintained by Louis Erbkamm (louis-e).
It is free and open source software, licensed under the Apache License,
Version 2.0. See the LICENSE file for the full terms.

The only official sources for Arnis are:
  https://github.com/louis-e/arnis
  https://arnismc.com

If you redistribute this software, keep the attribution notices in this file
intact. This is required by section 4 of the Apache License, Version 2.0.


Third-party data and assets
---------------------------

Worlds generated by Arnis are built from third-party data, and Arnis bundles
map assets and 3D models made by their authors. Each keeps its own license and
its attribution must be preserved.

The full list of sources, authors and licenses is kept in one place, so it does
not drift: open "License and Credits" in the app, or read src/gui/js/license.js.
```

## Upstream Apache License 2.0 (verbatim)

```text
                                 Apache License
                           Version 2.0, January 2004
                        http://www.apache.org/licenses/

   TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

   1. Definitions.

      "License" shall mean the terms and conditions for use, reproduction,
      and distribution as defined by Sections 1 through 9 of this document.

      "Licensor" shall mean the copyright owner or entity authorized by
      the copyright owner that is granting the License.

      "Legal Entity" shall mean the union of the acting entity and all
      other entities that control, are controlled by, or are under common
      control with that entity. For the purposes of this definition,
      "control" means (i) the power, direct or indirect, to cause the
      direction or management of such entity, whether by contract or
      otherwise, or (ii) ownership of fifty percent (50%) or more of the
      outstanding shares, or (iii) beneficial ownership of such entity.

      "You" (or "Your") shall mean an individual or Legal Entity
      exercising permissions granted by this License.

      "Source" form shall mean the preferred form for making modifications,
      including but not limited to software source code, documentation
      source, and configuration files.

      "Object" form shall mean any form resulting from mechanical
      transformation or translation of a Source form, including but
      not limited to compiled object code, generated documentation,
      and conversions to other media types.

      "Work" shall mean the work of authorship, whether in Source or
      Object form, made available under the License, as indicated by a
      copyright notice that is included in or attached to the work
      (an example is provided in the Appendix below).

      "Derivative Works" shall mean any work, whether in Source or Object
      form, that is based on (or derived from) the Work and for which the
      editorial revisions, annotations, elaborations, or other modifications
      represent, as a whole, an original work of authorship. For the purposes
      of this License, Derivative Works shall not include works that remain
      separable from, or merely link (or bind by name) to the interfaces of,
      the Work and Derivative Works thereof.

      "Contribution" shall mean any work of authorship, including
      the original version of the Work and any modifications or additions
      to that Work or Derivative Works thereof, that is intentionally
      submitted to Licensor for inclusion in the Work by the copyright owner
      or by an individual or Legal Entity authorized to submit on behalf of
      the copyright owner. For the purposes of this definition, "submitted"
      means any form of electronic, verbal, or written communication sent
      to the Licensor or its representatives, including but not limited to
      communication on electronic mailing lists, source code control systems,
      and issue tracking systems that are managed by, or on behalf of, the
      Licensor for the purpose of discussing and improving the Work, but
      excluding communication that is conspicuously marked or otherwise
      designated in writing by the copyright owner as "Not a Contribution."

      "Contributor" shall mean Licensor and any individual or Legal Entity
      on behalf of whom a Contribution has been received by Licensor and
      subsequently incorporated within the Work.

   2. Grant of Copyright License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      copyright license to reproduce, prepare Derivative Works of,
      publicly display, publicly perform, sublicense, and distribute the
      Work and such Derivative Works in Source or Object form.

   3. Grant of Patent License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      (except as stated in this section) patent license to make, have made,
      use, offer to sell, sell, import, and otherwise transfer the Work,
      where such license applies only to those patent claims licensable
      by such Contributor that are necessarily infringed by their
      Contribution(s) alone or by combination of their Contribution(s)
      with the Work to which such Contribution(s) was submitted. If You
      institute patent litigation against any entity (including a
      cross-claim or counterclaim in a lawsuit) alleging that the Work
      or a Contribution incorporated within the Work constitutes direct
      or contributory patent infringement, then any patent licenses
      granted to You under this License for that Work shall terminate
      as of the date such litigation is filed.

   4. Redistribution. You may reproduce and distribute copies of the
      Work or Derivative Works thereof in any medium, with or without
      modifications, and in Source or Object form, provided that You
      meet the following conditions:

      (a) You must give any other recipients of the Work or
          Derivative Works a copy of this License; and

      (b) You must cause any modified files to carry prominent notices
          stating that You changed the files; and

      (c) You must retain, in the Source form of any Derivative Works
          that You distribute, all copyright, patent, trademark, and
          attribution notices from the Source form of the Work,
          excluding those notices that do not pertain to any part of
          the Derivative Works; and

      (d) If the Work includes a "NOTICE" text file as part of its
          distribution, then any Derivative Works that You distribute must
          include a readable copy of the attribution notices contained
          within such NOTICE file, excluding those notices that do not
          pertain to any part of the Derivative Works, in at least one
          of the following places: within a NOTICE text file distributed
          as part of the Derivative Works; within the Source form or
          documentation, if provided along with the Derivative Works; or,
          within a display generated by the Derivative Works, if and
          wherever such third-party notices normally appear. The contents
          of the NOTICE file are for informational purposes only and
          do not modify the License. You may add Your own attribution
          notices within Derivative Works that You distribute, alongside
          or as an addendum to the NOTICE text from the Work, provided
          that such additional attribution notices cannot be construed
          as modifying the License.

      You may add Your own copyright statement to Your modifications and
      may provide additional or different license terms and conditions
      for use, reproduction, or distribution of Your modifications, or
      for any such Derivative Works as a whole, provided Your use,
      reproduction, and distribution of the Work otherwise complies with
      the conditions stated in this License.

   5. Submission of Contributions. Unless You explicitly state otherwise,
      any Contribution intentionally submitted for inclusion in the Work
      by You to the Licensor shall be under the terms and conditions of
      this License, without any additional terms or conditions.
      Notwithstanding the above, nothing herein shall supersede or modify
      the terms of any separate license agreement you may have executed
      with Licensor regarding such Contributions.

   6. Trademarks. This License does not grant permission to use the trade
      names, trademarks, service marks, or product names of the Licensor,
      except as required for reasonable and customary use in describing the
      origin of the Work and reproducing the content of the NOTICE file.

   7. Disclaimer of Warranty. Unless required by applicable law or
      agreed to in writing, Licensor provides the Work (and each
      Contributor provides its Contributions) on an "AS IS" BASIS,
      WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
      implied, including, without limitation, any warranties or conditions
      of TITLE, NON-INFRINGEMENT, MERCHANTABILITY, or FITNESS FOR A
      PARTICULAR PURPOSE. You are solely responsible for determining the
      appropriateness of using or redistributing the Work and assume any
      risks associated with Your exercise of permissions under this License.

   8. Limitation of Liability. In no event and under no legal theory,
      whether in tort (including negligence), contract, or otherwise,
      unless required by applicable law (such as deliberate and grossly
      negligent acts) or agreed to in writing, shall any Contributor be
      liable to You for damages, including any direct, indirect, special,
      incidental, or consequential damages of any character arising as a
      result of this License or out of the use or inability to use the
      Work (including but not limited to damages for loss of goodwill,
      work stoppage, computer failure or malfunction, or any and all
      other commercial damages or losses), even if such Contributor
      has been advised of the possibility of such damages.

   9. Accepting Warranty or Additional Liability. While redistributing
      the Work or Derivative Works thereof, You may choose to offer,
      and charge a fee for, acceptance of support, warranty, indemnity,
      or other liability obligations and/or rights consistent with this
      License. However, in accepting such obligations, You may act only
      on Your own behalf and on Your sole responsibility, not on behalf
      of any other Contributor, and only if You agree to indemnify,
      defend, and hold each Contributor harmless for any liability
      incurred by, or claims asserted against, such Contributor by reason
      of your accepting any such warranty or additional liability.

   END OF TERMS AND CONDITIONS

   APPENDIX: How to apply the Apache License to your work.

      To apply the Apache License to your work, attach the following
      boilerplate notice, with the fields enclosed by brackets "[]"
      replaced with your own identifying information. (Don't include
      the brackets!)  The text should be enclosed in the appropriate
      comment syntax for the file format. We also recommend that a
      file or class name and description of purpose be included on the
      same "printed page" as the copyright notice for easier
      identification within third-party archives.

   Copyright [yyyy] [name of copyright owner]

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.
   You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
```
