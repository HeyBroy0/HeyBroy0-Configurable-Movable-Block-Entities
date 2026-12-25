# Movement Runtime v2 — Expanded Parity and Performance Test Matrix

This document adds test cases and a measurement protocol. It is deliberately test-only: it does not prescribe or implement runtime behavior changes.

## Test environment and controls

- Record exact game, loader, Fabric API, FrozenLib, Java, mod commit, and configuration versions.
- Use a disposable copy of the same world for every run. Keep view distance, simulation distance, entity count, random tick speed, and server settings fixed.
- For parity, first run the same construction in an unmodified vanilla instance, then in the mod with every involved block configured as VANILLA.
- Repeat each deterministic scenario at least 20 times. For same-tick/zero-tick edge cases, use 100 repetitions and retain a recording or event trace.
- Reset the world to the same saved starting state between trials. Do not compare different construction states.
- Report failures with the first divergent block state/update, not only the final visual result.

## Expanded vanilla-parity scenarios

| ID | Scenario | Required assertion |
|---|---|---|
| PAR-01 | Straight push at 11, 12, and 13 blocks | Acceptance boundary and all-or-nothing behavior match vanilla. |
| PAR-02 | Same three lengths with a sticky piston and a pull | Retraction direction, moved set, and final states match vanilla. |
| PAR-03 | Slime/honey contact, each against ordinary blocks and each other | Adhesion graph matches vanilla for every tested face. |
| PAR-04 | Immovable blocks, piston heads, extended pistons, and push-limit obstructions | Same resolver outcome as vanilla; no partial movement. |
| PAR-05 | A branching slime structure with one immovable branch | The same branch is rejected and no unrelated member moves. |
| PAR-06 | Two disconnected slime structures that become connected by the first piston displacement | The connection itself must not cause an unrelated neighbor to activate early; compare each update and state transition with vanilla. |
| PAR-07 | Observer, repeater, comparator, and redstone wire adjacent to the moved structure | Same observable update order and final signal state as vanilla, except for explicitly documented mod features. |
| PAR-08 | Door, bed, tall plant, and double-block support changes | Companion-block survival and removal match vanilla when all involved blocks use VANILLA behavior. |
| PAR-09 | Piston movement interrupted by chunk boundary and save/reload | No duplicated, missing, or permanently stranded blocks; compare recovery state against the documented baseline. |
| PAR-10 | Repeat identical push/pull sequence 100 times | No state drift, stale movement member, duplicate block entity, or accumulating scheduled tick. |

## TNT-duper setup regression (critical)

The expected behavior is **no TNT duplication**: the coral fan is intentionally not broken/updated in the tested setup. The regression under investigation is that the TNT activates immediately during setup, when the first piston displacement connects two slime structures that were initially disconnected.

| ID | Setup/action | Required assertion |
|---|---|---|
| TNT-01 | Reproduce the exact supplied design from a clean saved starting state. Record coral fan and TNT states before activation. | Setup does not prime TNT earlier than the vanilla reference. |
| TNT-02 | Trigger only the first piston movement that joins the initially disconnected slime structures. | Neither coral fan nor TNT is moved; TNT does not activate merely because the slime structures become connected. |
| TNT-03 | Capture block updates and state transitions around the coral fan, TNT, piston, and newly connected slime positions. | Identify the first update whose target, order, or resulting state diverges from vanilla. |
| TNT-04 | Complete the full setup cycle without changing the coral-fan condition. | No TNT duplication is expected. A no-duplication result is a pass; premature TNT activation is a failure. |
| TNT-05 | Repeat with all involved blocks set to VANILLA and then with only the intended movement settings changed. | Isolate whether divergence is caused by movement grouping, neighbor updates, or configuration. |

**Important classification:** a test that expects TNT duplication is incorrect for this design. The parity failure is premature TNT activation during setup, not the absence of duplication.

## Expanded performance scenarios

### Workloads

Run each workload with (a) vanilla, (b) the mod installed with all involved blocks set to VANILLA, and (c) configured movement enabled where applicable.

| ID | Workload | Purpose |
|---|---|---|
| PERF-04 | Idle world, no active piston groups, with a fixed background redstone clock | Detect baseline overhead unrelated to active movement groups. |
| PERF-05 | Large vanilla redstone machine, no pistons firing | Measure global hook/update overhead under redstone load. |
| PERF-06 | Same machine while ordinary pistons repeatedly extend/retract | Isolate cost around active piston and neighbor-update paths. |
| PERF-07 | Same machine while a movement group exists elsewhere in the same dimension | Detect cross-position/global synchronization overhead. |
| PERF-08 | Same workload with a movement group in another dimension | Detect cross-dimension interference. |
| PERF-09 | Small and large pushes: straight line, branching slime, block entities, and multiblocks | Separate resolver, movement-group, block-entity, and landing costs. |
| PERF-10 | Scheduled-tick transfer/duplicate cases at low and high pending-tick counts | Measure tick capture/restore overhead and detect scaling with pending entries. |
| PERF-11 | Repeated push/land cycles for 10 minutes | Detect retained groups, stale index entries, or progressive degradation. |
| PERF-12 | Concurrent observation from a second server thread only if the runtime legitimately invokes these paths there | Detect contention without introducing unsupported concurrent world mutation. |

### Measurement protocol

1. Warm each scenario for at least 2 minutes before collecting data.
2. Collect at least 5 independent 3-minute samples per configuration; alternate configuration order to reduce thermal/order bias.
3. Record MSPT distribution (p50, p95, p99), TPS, total ticks, CPU utilization, and GC pause time. Preserve raw per-tick samples if available.
4. Keep the same machine, JVM flags, world seed/snapshot, loaded chunks, and redstone clock schedule.
5. Report absolute MSPT and the ratio to the vanilla control. Treat 50 MSPT as the tick-budget boundary, not as a linear measure of CPU work.
6. A 2–3x MSPT increase is a signal to profile; it does not by itself identify a 2–3x increase in instruction count.
7. Use a sampling profiler or Java Flight Recorder during PERF-05 through PERF-08. Attribute CPU and lock-wait time to concrete methods before proposing a runtime optimization.
8. Keep the existing core microbenchmark result separate. It measures only the push-cost calculation hot path and is not evidence of full-world piston or redstone performance.

### Suggested acceptance gates

- Vanilla-configured parity: zero unexpected state divergence across all deterministic parity cases.
- TNT setup: zero premature activations across 100 repeated clean-state runs; no-duplication remains the expected result.
- Performance: report medians and tail percentiles; do not claim a regression fixed from a single run. A candidate optimization should improve the target workload without worsening idle-world or unrelated-dimension controls beyond measurement noise.
- Stability: no monotonic increase in MSPT, retained movement groups, or scheduled tick counts over the 10-minute repetition test.

## Result record

For every run, save:

- Test ID and trial number
- Git commit and exact environment versions
- World snapshot identifier and configuration export
- Vanilla/modded setting and workload parameters
- Raw MSPT samples, p50/p95/p99, TPS, CPU, and GC data
- Expected and actual block/tick states
- First divergent update/state transition, if any
- Profiler/JFR recording path and a concise hotspot summary


## Support-dependent shape-update and redstone-wire regressions

These cases cover update paths that recalculate how neighboring blocks connect or whether a block remains supported. The key invariant is that an update may change a block's shape/state or remove an unsupported block, but it must never create a second copy. Test with a clean world snapshot and compare the modded run to vanilla.

| ID | Scenario | Required assertion |
|---|---|---|
| DOOR-01 | Move a two-block door with both halves included in the same piston group; test push and pull, both facing orientations. | Both halves arrive with correct HALF/FACING/HINGE/OPEN properties; no item drop, orphaned half, or duplicate. |
| DOOR-02 | Repeat with destination support absent for one or both halves. | Door is removed by normal survival/shape rules after landing; no stale movement protection or orphaned half remains. |
| CARPET-01 | Move carpet with its support block in the same group so it lands supported; test push and pull. | Carpet survives exactly once at destination and retains correct state. |
| CARPET-02 | Move carpet so it lands without support; test push and pull, including rapid same-tick neighbor changes. | Carpet drops/removes according to vanilla after the group lands; it must not remain unsupported or be duplicated as both item and block. |
| SHAPE-01 | Move rails through a piston movement, then trigger neighbor shape updates on both sides of the destination | Each rail position contains at most one rail; connection shape matches vanilla placement/update behavior; no source or destination duplicate remains. |
| SHAPE-02 | Move redstone wire beside a changing set of neighboring blocks so its connection shape recalculates | Wire connection properties and final neighboring states match the vanilla reference; no duplicate wire or support-dependent block appears. |
| SHAPE-03 | Move a support-dependent block while its support is removed or changed during the same movement/update cycle | The block either remains exactly once when supported or is removed according to vanilla; it must not be recreated by a later shape update. |
| SHAPE-04 | Trigger repeated shape-change updates from multiple adjacent neighbors in the same tick | Repeated updates are idempotent with respect to block identity/count: no duplicate block, item, block entity, or scheduled tick. |
| SHAPE-05 | Repeat SHAPE-01 through SHAPE-04 with a flickering redstone power source | Power transitions must not cause duplication, stale shape state, or an extra placement/removal cycle. Compare each transition, not only the stable powered/unpowered endpoints. |
| SHAPE-06 | Exercise rails and redstone wire with power toggled immediately before, during, and after piston movement | Update ordering and final states match vanilla where vanilla behavior is expected; record the first divergent shape update and its source position. |
| SHAPE-07 | Save/reload after a shape update has occurred during movement | Reload must preserve exactly one valid instance of each block and the correct support/connection state. |
| SHAPE-09 | Reproduce the pictured corner: three rails form an L/corner over slime blocks, with an observer directly below the middle position. Push the slime-supported assembly so rails and observer move together. Repeat from a clean snapshot while varying which same-tick neighbor/observer callback runs first (including mirrored push direction where applicable). | Each rail and the observer exists exactly once at its destination; no rail item drop and no source copy. Capture observer output/state transition and every rail shape callback in exact intra-tick order. Explicitly fail on drop-plus-destination coexistence. |
| SHAPE-08 | Place two support-dependent blocks (for example, rails), each on top of its own slime block. Use separate pistons to move both slime-supported assemblies in quick succession within the same tick. Run once with piston A activated before B, then repeat from a clean snapshot with B before A; perform 100 repetitions per order. | Both slime blocks and both carried blocks arrive exactly once. No dropped-item entity is created. Fail explicitly if a carried block drops as an item while its physical block also exists at the destination. Capture the first update that causes a drop, including source/target positions, old/new states, and update order. |

### Redstone wire movement must use placement-equivalent neighbor updates

| ID | Scenario | Required assertion |
|---|---|---|
| WIRE-01 | Move a redstone-wire block to a destination where it would normally be placed | Its normal placement/update procedure runs at the destination, rather than only applying a single horizontal-neighbor update. |
| WIRE-02 | Instrument the affected positions for a wire placement and for a wire movement to the same destination | The movement path reaches the same two-block update footprint described by the vanilla placement behavior, not merely one horizontal neighbor. Record the exact positions and update causes in the test output. |
| WIRE-03 | Place/move wire next to supported and unsupported neighbors, including rails and other shape-sensitive blocks | All expected shape/support recalculations occur once; no duplicate or missing neighbor update. |
| WIRE-04 | Move wire while its power input flickers across consecutive ticks | Power propagation and shape updates match the placement-equivalent reference; no duplicate blocks or missed update caused by a collapsed/omitted neighbor notification. |
| WIRE-05 | Move a wire segment in a line, corner, and junction | The complete connection topology and downstream power state match the vanilla reference after settling. |

**Instrumentation requirement:** capture, per update, the source position, target position, update type (shape/state/neighbor), old and new block state, and tick/order index. For duplication failures, also count block instances at source and destination after every individual update. For wire tests, log the two expected affected positions separately; do not infer success solely from the final rendered connection shape.

**Failure classification:** distinguish (1) duplicate creation from a shape-update callback, (2) unsupported-block removal/recreation, and (3) a missing placement-equivalent redstone-wire neighbor update. These are related update-path defects but should remain separate assertions so a fix to one cannot mask another.
