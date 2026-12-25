package com.heybroy0.movableblockentities.mixin;

import com.heybroy0.movableblockentities.MovementGroups;
import com.heybroy0.movableblockentities.api.PistonMovingBlockEntityInvoker;
import com.heybroy0.movableblockentities.api.PistonMovementMemberHolder;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Carries the persistent push-group identity and tick snapshot through the
 * moving-piston entity's save/load lifecycle.
 */
@Mixin(PistonMovingBlockEntity.class)
abstract class PistonMovingBlockEntityMixin
        implements PistonMovingBlockEntityInvoker, PistonMovementMemberHolder {

    @Unique
    private MovementGroups.PushMember movableblockentities$movementMember;

    @Unique
    private MovementGroups.PersistentMovementData movableblockentities$persistedMovementData;

    @org.spongepowered.asm.mixin.gen.Invoker("finalTick")
    @Override
    public abstract void movableblockentities$invokeFinalTick();

    @Unique
    @Override
    public void movableblockentities$setMovementMember(MovementGroups.PushMember member) {
        this.movableblockentities$movementMember = member;
    }

    @Unique
    @Override
    public MovementGroups.PushMember movableblockentities$getMovementMember() {
        return this.movableblockentities$movementMember;
    }

    @Unique
    @Override
    public void movableblockentities$setPersistedMovementData(
            MovementGroups.PersistentMovementData data
    ) {
        this.movableblockentities$persistedMovementData = data;
    }

    @Unique
    @Override
    public MovementGroups.PersistentMovementData movableblockentities$getPersistedMovementData() {
        return this.movableblockentities$persistedMovementData;
    }

    @Inject(method = "saveAdditional", at = @At("TAIL"))
    private void movableblockentities$saveMovementGroup(ValueOutput output, CallbackInfo callback) {
        MovementGroups.savePersistentData(
                (PistonMovingBlockEntity) (Object) this,
                output
        );
    }

    @Inject(method = "loadAdditional", at = @At("TAIL"))
    private void movableblockentities$loadMovementGroup(ValueInput input, CallbackInfo callback) {
        MovementGroups.loadPersistentData(
                (PistonMovingBlockEntity) (Object) this,
                input
        );
    }

    @Inject(method = "finalTick", at = @At("HEAD"), cancellable = true)
    private void movableblockentities$finalizeWholePushGroup(CallbackInfo callback) {
        if (MovementGroups.beforeFinalTick((PistonMovingBlockEntity) (Object) this)) {
            callback.cancel();
        }
    }

    @Inject(method = "finalTick", at = @At("TAIL"))
    private void movableblockentities$finishMovementGroup(CallbackInfo callback) {
        PistonMovingBlockEntity entity = (PistonMovingBlockEntity) (Object) this;
        MovementGroups.finish(entity.getLevel(), entity.getBlockPos(), entity);
    }
}
