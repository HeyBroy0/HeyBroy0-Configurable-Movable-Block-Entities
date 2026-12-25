package com.heybroy0.movableblockentities.api;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SmallDripleafBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registry for blocks that must be resolved and moved as a multi-block unit.
 * Built-in handlers use each block's encoded structure, never a generic
 * adjacent-block scan.
 */
public final class PistonMultiblockHandlers {
    private static final CopyOnWriteArrayList<PistonMultiblockHandler> HANDLERS =
            new CopyOnWriteArrayList<>();

    static {
        register(PistonMultiblockHandlers::findDoorCompanion);
        register(PistonMultiblockHandlers::findBedCompanion);
        register(PistonMultiblockHandlers::findTallPlantCompanion);
    }

    private PistonMultiblockHandlers() {
    }

    /** Register a handler for a custom multi-block structure. */
    public static void register(PistonMultiblockHandler handler) {
        HANDLERS.addIfAbsent(Objects.requireNonNull(handler, "handler"));
    }

    /** Returns the union of companion positions reported by registered handlers. */
    public static List<BlockPos> findCompanions(
            LevelReader level, BlockPos position, BlockState state
    ) {
        List<BlockPos> result = null;
        for (PistonMultiblockHandler handler : HANDLERS) {
            Collection<BlockPos> companions = handler.findCompanions(level, position, state);
            if (companions == null) {
                continue;
            }
            for (BlockPos companion : companions) {
                if (companion == null || companion.equals(position)) {
                    continue;
                }
                BlockPos immutable = companion.immutable();
                if (result == null) {
                    result = new ArrayList<>();
                }
                if (!result.contains(immutable)) {
                    result.add(immutable);
                }
            }
        }
        return result == null ? List.of() : List.copyOf(result);
    }

    /**
     * Returns the encoded source position of a block's survival companion,
     * or null when the block is not one of the supported two-part structures.
     * This calculation depends only on the block state, so it remains valid
     * after both source positions have been replaced by moving-piston blocks.
     */
    public static BlockPos fastLandingCompanionPosition(BlockPos position, BlockState state) {
        Block block = state.getBlock();
        if (block instanceof DoorBlock) {
            return (state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                    ? position.below() : position.above()).immutable();
        }

        if (block instanceof AbstractBedBlock) {
            Direction facing = state.getValue(HorizontalDirectionalBlock.FACING);
            return (state.getValue(AbstractBedBlock.PART) == BedPart.HEAD
                    ? position.relative(facing.getOpposite())
                    : position.relative(facing)).immutable();
        }

        if (isTallPlant(state)) {
            return (state.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER
                    ? position.below() : position.above()).immutable();
        }

        return null;
    }

    /**
     * True only for structure pairs that need synchronized survival landing.
     * FrozenLib storage connections and ordinary slime/honey neighbors are
     * intentionally excluded.
     */
    public static boolean isFastLandingCompanionPair(
            BlockPos firstPosition,
            BlockState first,
            BlockPos secondPosition,
            BlockState second
    ) {
        if (first.getBlock() != second.getBlock()) {
            return false;
        }

        Block block = first.getBlock();
        if (block instanceof DoorBlock) {
            DoubleBlockHalf firstHalf = first.getValue(DoorBlock.HALF);
            BlockPos expected = firstHalf == DoubleBlockHalf.UPPER
                    ? firstPosition.below() : firstPosition.above();
            return expected.equals(secondPosition)
                    && second.getValue(DoorBlock.HALF) != firstHalf
                    && sameExcept(first, second, DoorBlock.HALF);
        }

        if (block instanceof AbstractBedBlock) {
            BedPart firstPart = first.getValue(AbstractBedBlock.PART);
            Direction facing = first.getValue(HorizontalDirectionalBlock.FACING);
            BlockPos expected = firstPart == BedPart.HEAD
                    ? firstPosition.relative(facing.getOpposite())
                    : firstPosition.relative(facing);
            return expected.equals(secondPosition)
                    && second.getValue(AbstractBedBlock.PART) != firstPart
                    && sameExcept(first, second, AbstractBedBlock.PART);
        }

        if (isTallPlant(first)) {
            DoubleBlockHalf firstHalf = first.getValue(DoublePlantBlock.HALF);
            BlockPos expected = firstHalf == DoubleBlockHalf.UPPER
                    ? firstPosition.below() : firstPosition.above();
            return expected.equals(secondPosition)
                    && second.getValue(DoublePlantBlock.HALF) != firstHalf;
        }

        return false;
    }

    private static Collection<BlockPos> findDoorCompanion(
            LevelReader level, BlockPos position, BlockState state
    ) {
        if (!(state.getBlock() instanceof DoorBlock)) {
            return List.of();
        }

        DoubleBlockHalf half = state.getValue(DoorBlock.HALF);
        BlockPos candidatePosition = half == DoubleBlockHalf.UPPER
                ? position.below() : position.above();
        BlockState candidate = level.getBlockState(candidatePosition);
        return isFastLandingCompanionPair(position, state, candidatePosition, candidate)
                ? List.of(candidatePosition.immutable())
                : List.of();
    }

    private static Collection<BlockPos> findBedCompanion(
            LevelReader level, BlockPos position, BlockState state
    ) {
        if (!(state.getBlock() instanceof AbstractBedBlock)) {
            return List.of();
        }

        BedPart part = state.getValue(AbstractBedBlock.PART);
        Direction facing = state.getValue(HorizontalDirectionalBlock.FACING);
        BlockPos candidatePosition = part == BedPart.HEAD
                ? position.relative(facing.getOpposite())
                : position.relative(facing);
        BlockState candidate = level.getBlockState(candidatePosition);
        return isFastLandingCompanionPair(position, state, candidatePosition, candidate)
                ? List.of(candidatePosition.immutable())
                : List.of();
    }

    private static Collection<BlockPos> findTallPlantCompanion(
            LevelReader level, BlockPos position, BlockState state
    ) {
        if (!isTallPlant(state)) {
            return List.of();
        }

        DoubleBlockHalf half = state.getValue(DoublePlantBlock.HALF);
        BlockPos candidatePosition = half == DoubleBlockHalf.UPPER
                ? position.below() : position.above();
        BlockState candidate = level.getBlockState(candidatePosition);
        return isFastLandingCompanionPair(position, state, candidatePosition, candidate)
                ? List.of(candidatePosition.immutable())
                : List.of();
    }

    private static boolean isTallPlant(BlockState state) {
        // Small dripleaf uses the same base class but is intentionally not
        // included in the tall-plant fast-landing exception.
        return state.getBlock() instanceof DoublePlantBlock
                && !(state.getBlock() instanceof SmallDripleafBlock);
    }

    private static boolean sameExcept(BlockState first, BlockState second, Property<?> ignored) {
        if (first.getBlock() != second.getBlock()) {
            return false;
        }
        for (Property<?> property : first.getProperties()) {
            if (property != ignored && !samePropertyValue(first, second, property)) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean samePropertyValue(BlockState first, BlockState second, Property property) {
        return Objects.equals(first.getValue(property), second.getValue(property));
    }
}
