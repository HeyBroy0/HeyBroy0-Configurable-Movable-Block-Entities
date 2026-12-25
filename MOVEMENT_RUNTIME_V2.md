# Movement Runtime v2 — Follow-up fixes

This branch contains the runtime fixes based on the latest `Test logs.txt` report on `main`.

## Current runtime behavior

- Configured `GLAZED` blocks use the push-only piston reaction. They remain pushable, cannot be pulled by sticky pistons, and do not adhere to slime/honey.
- Tick snapshots preserve the delay remaining at movement start. `TRANSFER` removes matching source entries from the source chunk's pending-tick container; `DUPLICATE` leaves the source entries intact. Destination ticks are scheduled through the level scheduler after arrival, and landing is validated by block identity rather than the exact old block-state properties.
- Source tick removal no longer calls `LevelTicks.clearArea`, which would delete unrelated block ticks at the same coordinate. In particular, a tick restored by the previous member of a push chain is no longer cleared when the next member transfers its source ticks.
- Survival protection remains active for both source and destination positions until the group is delivered. `updateShape` is no longer short-circuited for every neighbor update: it preserves the old state only when the update would remove the protected block. Observer and other legitimate state updates can continue.
- Saved-group restoration uses the per-entity manifest only. It does not synchronously inspect other chunks or fetch other block entities from `BlockEntity.setLevel`; each moving-piston entity attaches itself as its own chunk loads.
- Push groups do not cause group-wide fast landing. Only doors, beds, and tall double plants are split into a temporary pair group and fast-landed together. Other members retain independent vanilla timing.

## Latest regression matrix

| Scenario | Expected result |
|---|---|
| Glazed block in front of a sticky piston on retract | Sticky piston does not pull it; ordinary piston push still works. |
| TRANSFER with future tick | Source pending tick is removed; destination gets one scheduled tick after landing, with remaining delay/priority/order preserved. |
| DUPLICATE with future tick | Source tick stays; destination receives a copy after landing. |
| Two adjacent pushed blocks with scheduled ticks | Removing the front member's source ticks does not clear the rear member's newly restored destination tick. |
| Observer retracted or moved during a push | Neighbor/update-shape state changes continue; they are not suppressed by group survival protection. |
| Door/bed/tall plant in a larger push | Only the survival-dependent pair fast-lands; other blocks retain vanilla timing. |
| Redstone wire/support-dependent blocks | They remain present during the transition and do not duplicate at source/destination. |
| Save while group is moving, then join world | Chunk attachment reconstructs the group without loading neighboring chunks recursively; each moving entity attaches when its own chunk loads. |
| Previously fixed adhesion and multiblock cases | Shelves/chests stay connected without dragging slime/honey; doors/beds move with companions. |

## Verification status

GitHub Actions compiles the Java 25 Fabric project. The matrix still requires an in-game Minecraft 26.3 + FrozenLib regression run. In particular, inspect scheduled ticks in both chunk-pending and level-scheduler views, verify observer behavior, and load a save made during a piston animation.


## Automated tests

The `core` module includes JUnit tests for runtime-cache loading, immutable snapshots, push-cost arithmetic, and the cached resolver limit. These run in the existing GitHub Actions `:core:build` step. The Minecraft-dependent movement behavior still needs the in-world cases in [`MOVEMENT_RUNTIME_V2_TEST_PLAN.md`](MOVEMENT_RUNTIME_V2_TEST_PLAN.md).
