package com.heybroy0.movableblockentities.mixin;

import com.heybroy0.movableblockentities.MovementGroups;
import com.heybroy0.movableblockentities.PistonBehavior;
import com.heybroy0.movableblockentities.api.PistonMultiblockHandlers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Enforces configured adhesion at the resolver decision points and expands
 * survival-dependent multiblock companions through vanilla resolver routines.
 */
@Mixin(PistonStructureResolver.class)
abstract class PistonStructureResolverMixin {
    @Shadow @Final private Level level;
    @Shadow @Final private List<BlockPos> toPush;
    @Shadow @Final private Direction pushDirection;
    @Shadow @Final private boolean extending;
    @Shadow @Final private BlockPos pistonPos;
    @Shadow @Final private BlockPos startPos;

    @Invoker("addBlockLine")
    protected abstract boolean movableblockentities$invokeAddBlockLine(BlockPos position, Direction direction);

    @Invoker("addBranchingBlocks")
    protected abstract boolean movableblockentities$invokeAddBranchingBlocks(BlockPos position);

    /**
     * A sticky piston retracts its front block directly; that path does not
     * depend on the moved block being sticky. Treat configured glazed blocks
     * as non-pullable there, without changing their ordinary push reaction.
     */
    @Inject(method = "resolve", at = @At("HEAD"), cancellable = true)
    private void movableblockentities$rejectDirectGlazedPull(
            CallbackInfoReturnable<Boolean> callback
    ) {
        if (!this.extending
                && this.level.getBlockState(this.pistonPos).is(Blocks.STICKY_PISTON)
                && PistonBehavior.adhesion(this.level.getBlockState(this.startPos))
                == PistonBehavior.Adhesion.GLAZED) {
            callback.setReturnValue(false);
        }
    }

    @Inject(method = "isSticky", at = @At("HEAD"), cancellable = true)
    private static void movableblockentities$overrideConfiguredStickiness(
            BlockState state,
            CallbackInfoReturnable<Boolean> callback
    ) {
        Boolean override = PistonBehavior.resolverStickyOverride(state);
        if (override != null) {
            callback.setReturnValue(override);
        }
    }

    @Inject(method = "canStickToEachOther", at = @At("HEAD"), cancellable = true)
    private static void movableblockentities$overrideConfiguredStickyPairs(
            BlockState first,
            BlockState second,
            CallbackInfoReturnable<Boolean> callback
    ) {
        Boolean override = PistonBehavior.resolverPairOverride(first, second);
        if (override != null) {
            callback.setReturnValue(override);
        }
    }

    @ModifyConstant(
            method = {"resolve", "addBlockLine", "addBranchingBlocks"},
            constant = @Constant(intValue = 12),
            require = 0
    )
    private int movableblockentities$extendResolverWalk(int vanillaLimit) {
        return Math.max(vanillaLimit, PistonBehavior.resolverLimit());
    }

    @Inject(method = "resolve", at = @At("RETURN"), cancellable = true)
    private void movableblockentities$checkExpandedPush(CallbackInfoReturnable<Boolean> callback) {
        if (!callback.getReturnValueZ()) {
            return;
        }

        if (!movableblockentities$expandMultiblockCompanions()) {
            callback.setReturnValue(false);
            return;
        }

        if (!PistonBehavior.withinPushCapacity(this.level, this.toPush)) {
            callback.setReturnValue(false);
            return;
        }
        MovementGroups.captureResolved(this.level, this.toPush, this.pushDirection);
    }

    private boolean movableblockentities$expandMultiblockCompanions() {
        Set<BlockPos> originallyResolved = new HashSet<>(this.toPush);
        Set<BlockPos> queued = new HashSet<>(this.toPush);
        List<BlockPos> pending = new ArrayList<>(this.toPush);

        for (int index = 0; index < pending.size(); index++) {
            BlockPos position = pending.get(index);
            BlockState state = this.level.getBlockState(position);

            if (!originallyResolved.contains(position) && PistonBehavior.shouldExpandBranching(state)) {
                if (!this.movableblockentities$invokeAddBranchingBlocks(position)) {
                    return false;
                }
                movableblockentities$appendNewEntries(pending, queued);
            }

            for (BlockPos companion : PistonMultiblockHandlers.findCompanions(
                    this.level, position, state
            )) {
                if (queued.contains(companion)) {
                    continue;
                }

                if (!this.movableblockentities$invokeAddBlockLine(companion, this.pushDirection)
                        || !this.toPush.contains(companion)) {
                    return false;
                }
                movableblockentities$appendNewEntries(pending, queued);
            }
        }
        return true;
    }

    private void movableblockentities$appendNewEntries(
            List<BlockPos> pending, Set<BlockPos> queued
    ) {
        for (BlockPos position : this.toPush) {
            BlockPos immutable = position.immutable();
            if (queued.add(immutable)) {
                pending.add(immutable);
            }
        }
    }
}
