package com.heybroy0.movableblockentities;

import net.frozenblock.lib.block.api.piston.PistonEvents;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Adapts the per-block configuration to FrozenLib's supported piston extension
 * points. Resolver mixins enforce the same pair rules at the vanilla decision
 * boundary so a later stickiness callback cannot re-enable glazed adhesion.
 */
public final class FrozenLibPistonIntegration {
    private FrozenLibPistonIntegration() {
    }

    public static void register() {
        PistonEvents.DETERMINE_BLOCK_ENTITY_PUSH_RESULT.register((state, direction) -> {
            return switch (PistonBehavior.movement(state)) {
                case MOVABLE -> PistonEvents.PushResult.SUCCESS;
                case VANILLA, BREAKABLE, IMMOVABLE -> PistonEvents.PushResult.PASS;
            };
        });

        PistonEvents.DETERMINE_BLOCK_STICKINESS.register((state, direction) -> {
            return switch (PistonBehavior.adhesion(state)) {
                case ADHESIVE -> PistonEvents.StickyResult.SUCCESS;
                case GLAZED -> PistonEvents.StickyResult.FAIL;
                case VANILLA, HITBOX, ADVANCED -> PistonEvents.StickyResult.PASS;
            };
        });

        // Keep the post-placement hook for compatibility with FrozenLib's
        // block-entity restoration order. finalTick TAIL also calls finish as
        // an idempotent fallback if this event is unavailable or reordered.
        PistonEvents.ON_MOVING_BLOCK_SET.register((level, position, state, movingEntity) ->
                MovementGroups.finish(level, position, movingEntity));

        PistonEvents.TRY_STICK_BLOCKS_TOGETHER.register((first, second, direction) -> {
            Boolean override = PistonBehavior.resolverPairOverride(first, second);
            if (override == null) {
                return PistonEvents.StickTogetherResult.PASS;
            }
            return override
                    ? PistonEvents.StickTogetherResult.SUCCESS
                    : PistonEvents.StickTogetherResult.FAIL;
        });
    }
}
