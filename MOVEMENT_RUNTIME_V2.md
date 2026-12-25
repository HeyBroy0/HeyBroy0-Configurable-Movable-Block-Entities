# Movement Runtime v2 — Follow-up fixes

This update addresses the latest `Test logs.txt` observations on `main`.

## Behavior changes

- Configured `GLAZED` blocks use the 26.3 `PUSH` reaction: pistons can push them but sticky pistons cannot pull them. The resolver and FrozenLib pair checks also keep them non-sticky to slime/honey.
- Scheduled tick snapshots store the remaining delay at movement start. At landing, ticks are scheduled through the level's active block-tick scheduler with that remaining delay added to the arrival game time. `TRANSFER` clears the source position through both the chunk container and owning level scheduler; `DUPLICATE` leaves the source schedule intact.
- Survival protection is installed for both source and destination positions as soon as the resolver has captured the push list. It remains until every member in that saved group has landed, then neighbor updates run against the completed arrangement.
- The group manifest is serialized into each moving-piston block entity. It contains every member's stable sequence, source/destination positions, block-state registry ID, and landed status. A reloaded entity can reconstruct protection for companions that landed before the save, rather than losing their membership when their moving-piston entity no longer exists.
- Push-group membership no longer causes every block in a piston operation to fast-land. Normal blocks, storage connections, and slime/honey-adjacent members retain independent vanilla final-tick timing.
- Doors, beds, and tall double plants are registered as survival companions. When one member reaches its normal finalTick and its companion is still moving in the same group, only those two members are split into a new two-member group and fast-landed together. The original group continues with its remaining members and timing.

## Regression matrix

| Scenario | Expected result |
|---|---|
| Glazed block directly in front of a sticky piston on retract | The piston retracts normally without pulling the block. The block remains pushable when pushed. |
| TRANSFER with a future scheduled tick | No source tick remains after movement starts. The destination tick is created on landing with the same remaining delay it had at movement start. |
| DUPLICATE with a future scheduled tick | The source tick remains. A destination copy is created on landing with the frozen remaining delay. |
| Door/bed/tall plant in a larger push | Only the dependent pair fast-lands; other blocks retain their own timing. |
| Shelf/chest near slime or honey | Storage block and its connected storage partner move as before; slime/honey is not pulled into their push group. |
| Consecutively pushed ordinary blocks | No group-wide 0-tick fast landing. |
| Wire/support blocks in one push group | Both source and destination survival checks are held until the group is delivered. |
| Save after one member has landed but another is still moving | The remaining moving entity's group manifest restores the landed member's protection after reload. |

## Verification

The Fabric build workflow validates compilation. The matrix still requires an in-game Minecraft 26.3 regression run; source edits cannot establish block-tick ordering or piston animation behavior by themselves.
