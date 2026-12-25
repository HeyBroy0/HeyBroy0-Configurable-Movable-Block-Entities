package com.heybroy0.movableblockentities.test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Map;

import net.fabricmc.fabric.api.gametest.v1.CustomTestMethodInvoker;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.Items;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;

import com.heybroy0.movableblockentities.core.RuntimeConfigCache;

/** Server-side integration tests for the piston movement path. */
public final class MovementRuntimeGameTests implements CustomTestMethodInvoker {
    private static final String REDSTONE_WIRE_ID = "minecraft:redstone_wire";
    private static final String RAIL_ID = "minecraft:rail";

    private static final BlockPos PISTON_POS = new BlockPos(1, 1, 3);
    private static final BlockPos SOURCE_POS = new BlockPos(1, 1, 2);
    private static final BlockPos DESTINATION_POS = new BlockPos(1, 1, 1);
    private static final BlockPos NEIGHBOR_POS = new BlockPos(1, 1, 0);

    @GameTest(maxTicks = 40)
    public void pistonMovesOneBlockWithoutLeavingASecondCopy(GameTestHelper context) {
        context.setBlock(PISTON_POS, Blocks.PISTON);
        context.setBlock(SOURCE_POS, Blocks.STONE);
        context.setBlock(new BlockPos(1, 2, 3), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(5, () -> {
            context.assertTrue(context.getBlockState(DESTINATION_POS).is(Blocks.STONE),
                    "The pushed block must occupy the destination.");
            context.assertTrue(!context.getBlockState(SOURCE_POS).is(Blocks.STONE),
                    "The source position must not retain a second copy.");
            context.assertTrue(!context.getBlockState(new BlockPos(1, 1, 0)).is(Blocks.STONE),
                    "The piston must not create an extra block beyond the destination.");
            context.succeed();
        });
    }

    @GameTest(maxTicks = 50)
    public void configuredMovableWireIsPushedAndReconnects(GameTestHelper context) {
        configureMovableBlock(REDSTONE_WIRE_ID);
        context.setBlock(new BlockPos(1, 0, 2), Blocks.STONE);
            context.setBlock(new BlockPos(1, 0, 1), Blocks.STONE);
            context.setBlock(new BlockPos(1, 0, 0), Blocks.STONE);
            context.setBlock(PISTON_POS, Blocks.PISTON);
            context.setBlock(SOURCE_POS, Blocks.REDSTONE_WIRE);
            context.setBlock(NEIGHBOR_POS, Blocks.REDSTONE_WIRE);
            context.setBlock(new BlockPos(1, 2, 3), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(6, () -> {
            try {
                var destination = context.getBlockState(DESTINATION_POS);
                context.assertTrue(destination.is(Blocks.REDSTONE_WIRE),
                        "Configured movable redstone wire must reach the destination.");
                context.assertTrue(!context.getBlockState(SOURCE_POS).is(Blocks.REDSTONE_WIRE),
                        "The source must not retain a duplicate wire.");
                context.assertTrue(context.getBlockState(NEIGHBOR_POS).is(Blocks.REDSTONE_WIRE),
                        "The neighboring wire must remain present.");
                context.assertTrue(destination.toString().contains("north=side"),
                        "The moved wire must recalculate its north connection at the destination.");
                context.succeed();
            } finally {
                clearRuntimeConfig();
            }
        });
    }

    @GameTest(maxTicks = 50)
    public void configuredMovableRailRecalculatesItsConnection(GameTestHelper context) {
        configureMovableBlock(RAIL_ID);
        context.setBlock(new BlockPos(1, 0, 2), Blocks.STONE);
            context.setBlock(new BlockPos(1, 0, 1), Blocks.STONE);
            context.setBlock(new BlockPos(1, 0, 0), Blocks.STONE);
            context.setBlock(PISTON_POS, Blocks.PISTON);
            context.setBlock(SOURCE_POS, Blocks.RAIL);
            context.setBlock(NEIGHBOR_POS, Blocks.RAIL);
            context.setBlock(new BlockPos(1, 2, 3), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(6, () -> {
            try {
                var movedRail = context.getBlockState(DESTINATION_POS);
                context.assertTrue(movedRail.is(Blocks.RAIL),
                        "Configured movable rail must reach the destination.");
                context.assertTrue(!context.getBlockState(SOURCE_POS).is(Blocks.RAIL),
                        "The rail source must not retain a duplicate.");
                context.assertTrue(context.getBlockState(NEIGHBOR_POS).is(Blocks.RAIL),
                        "The neighboring rail must remain present.");
                context.assertTrue(movedRail.getValue(RailBlock.SHAPE) == RailShape.NORTH_SOUTH,
                        "The moved rail must recalculate its north-south connection.");
                context.succeed();
            } finally {
                clearRuntimeConfig();
            }
        });
    }

    @GameTest(maxTicks = 60)
    public void adjacentPistonGroupsDoNotDropRailsBeforeSlimeSupportLands(GameTestHelper context) {
        configureMovableBlock(RAIL_ID);

        BlockPos firstPiston = new BlockPos(1, 1, 3);
        BlockPos secondPiston = new BlockPos(4, 1, 3);
        BlockPos firstSlimeSource = new BlockPos(1, 1, 2);
        BlockPos secondSlimeSource = new BlockPos(4, 1, 2);
        BlockPos firstRailSource = new BlockPos(1, 2, 2);
        BlockPos secondRailSource = new BlockPos(4, 2, 2);
        BlockPos firstSlimeDestination = new BlockPos(1, 1, 1);
        BlockPos secondSlimeDestination = new BlockPos(4, 1, 1);
        BlockPos firstRailDestination = new BlockPos(1, 2, 1);
        BlockPos secondRailDestination = new BlockPos(4, 2, 1);

        for (int x : new int[]{1, 4}) {
            context.setBlock(new BlockPos(x, 0, 1), Blocks.STONE);
            context.setBlock(new BlockPos(x, 0, 2), Blocks.STONE);
            context.setBlock(new BlockPos(x, 0, 3), Blocks.STONE);
        }
        context.setBlock(firstPiston, Blocks.PISTON);
        context.setBlock(secondPiston, Blocks.PISTON);
        context.setBlock(firstSlimeSource, Blocks.SLIME_BLOCK);
        context.setBlock(secondSlimeSource, Blocks.SLIME_BLOCK);
        context.setBlock(firstRailSource, Blocks.RAIL);
        context.setBlock(secondRailSource, Blocks.RAIL);
        context.setBlock(new BlockPos(1, 2, 3), Blocks.REDSTONE_BLOCK);

        // Trigger the second, spatially separate piston one tick later so the
        // two movement groups overlap while their support-dependent rails land.
        context.runAtTickTime(1, () ->
                context.setBlock(new BlockPos(4, 2, 3), Blocks.REDSTONE_BLOCK));

        context.runAtTickTime(12, () -> {
            try {
                context.assertTrue(context.getBlockState(firstSlimeDestination).is(Blocks.SLIME_BLOCK),
                        "The first slime support must reach its destination.");
                context.assertTrue(context.getBlockState(secondSlimeDestination).is(Blocks.SLIME_BLOCK),
                        "The second slime support must reach its destination.");
                context.assertTrue(context.getBlockState(firstRailDestination).is(Blocks.RAIL),
                        "The first rail must remain at its destination.");
                context.assertTrue(context.getBlockState(secondRailDestination).is(Blocks.RAIL),
                        "The second rail must remain at its destination.");
                context.assertTrue(!context.getBlockState(firstRailSource).is(Blocks.RAIL)
                                && !context.getBlockState(secondRailSource).is(Blocks.RAIL),
                        "Neither source may retain a duplicate rail.");

                BlockPos worldOrigin = context.absolutePos(BlockPos.ZERO);
                AABB testBounds = new AABB(worldOrigin).inflate(8.0);
                boolean railDropExists = context.getLevel()
                        .getEntitiesOfClass(ItemEntity.class, testBounds)
                        .stream()
                        .anyMatch(item -> item.getItem().is(Items.RAIL));
                context.assertTrue(!railDropExists,
                        "Moving the support blocks must not drop duplicate rail items.");
                context.succeed();
            } finally {
                clearRuntimeConfig();
            }
        });
    }

    private static void configureMovableBlock(String blockId) {
        RuntimeConfigCache.BlockSettings settings = new RuntimeConfigCache.BlockSettings(
                blockId, "MOVABLE", "VANILLA", 1, "VANILLA", "OUTLINE",
                3, 2, "AUTO", "AUTO", Map.of(), null);
        writeRuntimeConfig(Map.of(blockId, settings));
    }

    private static void clearRuntimeConfig() {
        writeRuntimeConfig(Map.of());
    }

    private static void writeRuntimeConfig(Map<String, RuntimeConfigCache.BlockSettings> settings) {
        Path cache = FabricLoader.getInstance().getConfigDir()
                .resolve("movable-block-entities")
                .resolve("cache")
                .resolve("runtime-config.properties");
        try {
            RuntimeConfigCache.write(cache, settings);
        } catch (IOException exception) {
            throw new AssertionError("Could not write temporary GameTest runtime settings", exception);
        }
    }

    @Override
    public void invokeTestMethod(GameTestHelper context, Method method) throws ReflectiveOperationException {
        method.invoke(this, context);
    }
}
