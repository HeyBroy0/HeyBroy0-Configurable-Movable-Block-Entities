# Movement Runtime v2

This branch is based on `feature/movement-runtime` at commit `c21732d`. The original branch is intentionally unchanged.

## Runtime changes

- Configured `GLAZED` and `ADHESIVE` modes are enforced directly at the piston resolver's `isSticky` and `canStickToEachOther` decisions, in addition to the FrozenLib events.
- A pair containing a glazed block is rejected before other adhesion rules. A FrozenLib block entity does not join a vanilla slime/honey block unless one side is explicitly configured as `ADHESIVE`.
- Every resolver result is represented as one UUID push group. Each moving-piston block entity stores the group UUID, member sequence, expected member count, source position, tick mode, and pending scheduled-tick metadata in its normal save data.
- A group waits at `finalTick` until all members are registered. It then finalizes every member under one re-entrancy guard. Moving and already-landed members keep the survival exemption until the whole group has landed.
- `TRANSFER` ticks are removed from the source when the corresponding moving-piston entity is attached. Tick snapshots are carried in the entity save data and restored at the destination after landing. `DUPLICATE` leaves the source schedule in place and adds the copied schedule at the destination.
- The `finalTick` tail calls the idempotent finish path as a fallback to FrozenLib's post-placement event.

## In-game regression matrix

Run these in a disposable world with the indicated settings. Verify block states, block entities, scheduled tick times/order, and behavior after saving/reloading mid-animation.

| Area | Scenario | Expected result |
|---|---|---|
| Glazed adhesion | Set a block to `GLAZED`; push/pull it beside slime and honey | The configured glazed block does not join the slime/honey branch in either direction. |
| Adhesion override | Set a block to `ADHESIVE`; move it against slime/honey | The explicit adhesive override allows the configured connection. |
| Storage adhesion | Push a chest and a shelf beside slime and honey | The chest/shelf connection moves, but the slime/honey block is not added to the push list. |
| Scheduled tick transfer | Queue multiple block ticks with different trigger times/priorities, then move a `TRANSFER` block | Each pending tick appears once at the destination with its original trigger time, priority, and sub-tick order; the source has none. |
| Scheduled tick duplication | Repeat with `DUPLICATE` | The destination gets a copy, and the source schedule remains unchanged. |
| Push-group survival | Move a door, bed, and support-dependent blocks together | No member is removed while another group member is still landing; support checks settle after all members arrive. |
| Save/reload | Save and quit while a large push group is moving, then reload | Every moving piston retains its group UUID/member metadata; the group finishes once all members are loaded. |

## Verification status

A successful Java compile only verifies API compatibility. The regression matrix above still requires a Minecraft 26.3 + Fabric + FrozenLib runtime session; no in-game simulation is performed by the GitHub source editor.
