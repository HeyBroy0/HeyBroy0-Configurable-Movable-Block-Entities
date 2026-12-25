# Movement Runtime v2 — In-World Regression Test Plan

Use a **copy of a test world**, not the only copy of a survival world. Keep Minecraft, Fabric Loader, Fabric API, and FrozenLib versions aligned with the mod build. Run the vanilla-parity tests with all relevant blocks set to **VANILLA** before testing configured behavior.

For each test, record the test ID, block settings, direction (push or pull), result, and any unexpected block/tick state. A short recording is useful for timing and save/reload cases.

## 1. Vanilla parity baseline

| ID | Setup and action | Expected result |
|---|---|---|
| VAN-01 | Push one ordinary stone block with a normal piston, then retract. Repeat with a sticky piston. | Normal piston pushes; sticky piston pulls the block on retraction. No duplicate or missing blocks. |
| VAN-02 | With all blocks set to VANILLA, push a straight line of 12 ordinary movable blocks. Repeat with 13. | 12 can move; 13 is rejected as one failed piston movement. No partial movement. |
| VAN-03 | Place slime next to honey and activate a piston; repeat with slime next to stone. | Slime and honey do not adhere to each other; slime can still adhere to ordinary movable neighbors. |
| VAN-04 | Try the usual vanilla immovable blocks and piston parts in front of a piston. | Their normal vanilla push restrictions remain in effect. |
| VAN-05 | Push and pull ordinary blocks from both normal and sticky pistons. | Push/pull direction and retraction behavior match vanilla. |

## 2. Configured movement and adhesion

| ID | Setup and action | Expected result |
|---|---|---|
| MOV-01 | Set a block entity block (for example, a chest with test items) to MOVABLE and push it. | The block entity and its contents arrive intact; no data is lost or duplicated. |
| MOV-02 | Set an ordinary block to BREAKABLE and push it. | The configured block is destroyed according to the configured reaction; blocks behind it are not reordered or duplicated. |
| MOV-03 | Set a movable block to IMMOVABLE and push it from each direction. | The piston cannot move it. |
| ADH-01 | Set a block to GLAZED. Push it with a normal piston, then try to pull it with a sticky piston and place slime/honey beside it. | It can be pushed, cannot be pulled, and does not adhere to slime or honey. |
| ADH-02 | Set a block to ADHESIVE and test contact on several faces with a movable neighbor. | The configured all-face adhesion is applied consistently. |
| ADH-03 | Push a shelf/chest structure next to slime and honey. | The structure moves as intended without making the slime/honey pull the storage structure along. |

## 3. Push-cost boundaries

The GUI describes this as **Push cost (1 / n)**. Keep all blocks in each line configured consistently.

| ID | Setup and action | Expected result |
|---|---|---|
| COST-01 | Configure a movable block type to 1/2 cost. Push a straight line of 24 such blocks. | The line is exactly at the weighted capacity of 12 and can move. |
| COST-02 | Repeat COST-01 with 25 blocks. | The movement is rejected; the extra block takes the weighted total above 12. |
| COST-03 | Mix vanilla-cost blocks (1/1) with 1/2-cost blocks so the exact total is 12, then increase it slightly above 12. | The exact-boundary case passes; the over-capacity case fails. |

## 4. Group survival and neighbor updates

| ID | Setup and action | Expected result |
|---|---|---|
| GRP-01 | Move a door, bed, or tall double plant as part of a larger push group. | Its survival companion arrives with it; unrelated blocks in the same group keep normal piston timing. |
| GRP-02 | Move support-dependent redstone wire with the support block in the same push. | The wire survives the transition and exists only at the destination. |
| GRP-03 | Retract or move an observer while its surrounding blocks are changing. | Observer state/neighbor updates are not suppressed by group survival protection. |
| GRP-04 | Repeat the door/bed same-tick and zero-tick cases many times, including a run of 100 repetitions. | No missing halves, duplicates, or blocks stranded at the source. |
| GRP-05 | Move carpet from a supported platform so it lands without support. Test both piston push and sticky-piston pull. | Once the entire movement group has landed, the unsupported carpet is removed; it is not kept alive by stale movement protection. |
| GRP-06 | Move a door with both halves supported at the destination, then repeat with the destination support removed. Test push and pull. | A supported door remains intact with both halves. An unsupported door is removed through normal block-shape updates, with no orphaned half. |
| GRP-08 | Place three rails in an L/corner arrangement, each supported by a slime block, with an observer directly underneath the middle slime/rail position. Push the connected slime-supported assembly so the rails and observer move together. Repeat from a clean snapshot with mirrored push direction and with observer update order varied within the same tick. | All three rails and the observer arrive exactly once. No rail item drops; no rail remains at a source position. Record the observer's detected block-state transition and every resulting rail shape update in exact intra-tick order. Fail if an observer-triggered shape update creates a dropped rail while the moved rail also exists. |
| GRP-07 | Place two support-dependent blocks (for example, rails), each on top of its own slime block. Use separate pistons to move both slime-supported assemblies in quick succession within the same tick. Repeat from a clean snapshot with piston A activated before B, then B before A; run 100 repetitions per order. | Both support blocks and both carried blocks reach their destinations exactly once. No dropped-item entity is created. Explicitly fail if a carried block appears as an item drop while its physical block also exists at the destination. Record the first divergent shape/update callback and its order. |

## 5. Scheduled ticks

Use an observer or another block that has a pending scheduled block tick and is valid for piston movement. Trigger its scheduled update, then move it before the scheduled tick fires. Configure the block's scheduled-tick mode separately for each case.

| ID | Setup and action | Expected result |
|---|---|---|
| TICK-01 | Set the block to TRANSFER and push it while a scheduled tick is pending. | The source entry is removed and the destination receives one tick after landing, with the captured remaining delay. |
| TICK-02 | Set the block to DUPLICATE and repeat. | The destination receives a copy; the source scheduler entry is not removed by the move. |
| TICK-03 | Push a line of two or more blocks that each have pending ticks, with TRANSFER enabled. | A tick restored for a leading member is not accidentally cleared while a following member is processed. |
| TICK-04 | Repeat with a tick close to due and with a longer remaining delay. | The tick does not count down during the moving animation; it resumes from the captured remaining delay after landing. |
| TICK-05 | Compare scheduled-tick modes VANILLA, TRANSFER, and DUPLICATE on the same block type. | Each mode follows its documented semantics; no duplicate destination tick in TRANSFER mode. |

## 6. Save, reload, chunk boundaries, and stress

| ID | Setup and action | Expected result |
|---|---|---|
| SAVE-01 | Save and quit while a piston group is visibly moving; rejoin the world. | World loads normally; no indefinite “Loading terrain…” screen; the movement finishes or restores safely. |
| SAVE-02 | Repeat SAVE-01 with the moving blocks crossing a chunk boundary. | Chunks load without recursive-load stalls; group protection resumes as members load. |
| SAVE-03 | Save after one member has landed while another member in the same group is still moving. | The landed member's survival state and the remaining member's movement state are both recovered. |
| PERF-01 | Test a long line at the maximum allowed weighted cost, then repeat with a branching sticky structure. | No partial movement, duplication, or unusual frame/tick stalls. |
| PERF-02 | Repeat a representative piston sequence many times with observers, storage blocks, and multiblocks nearby. | No progressive slowdown, stale group protection, or lingering moving-piston entities. |
| PERF-03 | Run the automated core benchmark on the same Java runtime used for the build. Compare the vanilla-equivalent 12-block counter with the modded exact-rational 1/1 cost accumulator. | The CSV records warmup-free measurement rounds, nanoseconds per operation, and operations per second. Treat results as a microbenchmark, not a full-world or end-to-end piston tick measurement. |

## 7. Features intentionally not covered as passing runtime behavior

Hitbox and Advanced adhesion analysis are not implemented in this runtime yet. Their GUI settings may persist, but they should not be treated as passing movement behaviors in this test plan.

## Test report template

- **Test ID:**
- **Minecraft / loader / mod build:**
- **Block settings:**
- **Expected:**
- **Actual:**
- **Pass / fail:**
- **Reproduction notes:**
