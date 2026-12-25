package com.heybroy0.movableblockentities.test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Map;

import net.fabricmc.fabric.api.gametest.v1.CustomTestMethodInvoker;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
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
        configureShapeSensitiveBlocks();
        context.setBlock(new BlockPos(1, 0, 2), Blocks.STONE);
            context.setBlock(new BlockPos(1, 0, 1), Blocks.STONE);
            context.setBlock(new BlockPos(1, 0, 0), Blocks.STONE);
            context.setBlock(PISTON_POS, Blocks.PISTON);
            context.setBlock(SOURCE_POS, Blocks.REDSTONE_WIRE);
            context.setBlock(NEIGHBOR_POS, Blocks.REDSTONE_WIRE);
            context.setBlock(new BlockPos(1, 2, 3), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(6, () -> {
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
        });
    }

    @GameTest(maxTicks = 50)
    public void configuredMovableRailRecalculatesItsConnection(GameTestHelper context) {
        configureShapeSensitiveBlocks();
        context.setBlock(new BlockPos(1, 0, 2), Blocks.STONE);
            context.setBlock(new BlockPos(1, 0, 1), Blocks.STONE);
            context.setBlock(new BlockPos(1, 0, 0), Blocks.STONE);
            context.setBlock(PISTON_POS, Blocks.PISTON);
            context.setBlock(SOURCE_POS, Blocks.RAIL);
            context.setBlock(NEIGHBOR_POS, Blocks.RAIL);
            context.setBlock(new BlockPos(1, 2, 3), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(6, () -> {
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
        });
    }

    @GameTest(maxTicks = 60)
    public void adjacentPistonGroupsDoNotDropRailsBeforeSlimeSupportLands(GameTestHelper context) {
        configureShapeSensitiveBlocks();

        // First move the rail north. Its destination has no support yet.
        // One tick later, move a slime block east into the position directly
        // below that rail. These are separate piston transactions which meet
        // only at their destination.
        BlockPos railPiston = new BlockPos(3, 2, 3);
        BlockPos railSource = new BlockPos(3, 2, 2);
        BlockPos railDestination = new BlockPos(3, 2, 1);
        BlockPos railSourceSupport = new BlockPos(3, 1, 2);

        BlockPos supportPiston = new BlockPos(1, 1, 1);
        BlockPos slimeSource = new BlockPos(2, 1, 1);
        BlockPos slimeDestination = new BlockPos(3, 1, 1);

        context.setBlock(new BlockPos(1, 0, 1), Blocks.STONE);
        context.setBlock(new BlockPos(3, 1, 3), Blocks.STONE);
        context.setBlock(railSourceSupport, Blocks.STONE);
        context.setBlock(supportPiston,
                Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST));
        context.setBlock(railPiston, Blocks.PISTON);
        context.setBlock(slimeSource, Blocks.SLIME_BLOCK);
        context.setBlock(railSource, Blocks.RAIL);
        context.setBlock(new BlockPos(3, 3, 3), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(1, () ->
                context.setBlock(new BlockPos(1, 2, 1), Blocks.REDSTONE_BLOCK));

        context.runAtTickTime(12, () -> {
            var actualRailDestination = context.getBlockState(railDestination);
            context.assertTrue(actualRailDestination.is(Blocks.RAIL),
                    "Rail destination=" + actualRailDestination
                            + ", rail source=" + context.getBlockState(railSource)
                            + ", slime source=" + context.getBlockState(slimeSource)
                            + ", slime destination=" + context.getBlockState(slimeDestination)
                            + ", rail piston=" + context.getBlockState(railPiston)
                            + ", support piston=" + context.getBlockState(supportPiston));
                context.assertTrue(context.getBlockState(slimeDestination).is(Blocks.SLIME_BLOCK),
                        "The separately moved slime support must reach the rail destination.");
                context.assertTrue(!context.getBlockState(railSource).is(Blocks.RAIL),
                        "The rail source must not retain a duplicate.");

                BlockPos worldOrigin = context.absolutePos(BlockPos.ZERO);
                AABB testBounds = new AABB(worldOrigin).inflate(8.0);
                boolean railDropExists = context.getLevel()
                        .getEntitiesOfClass(ItemEntity.class, testBounds)
                        .stream()
                        .anyMatch(item -> item.getItem().is(Items.RAIL));
                context.assertTrue(!railDropExists,
                        "The temporarily unsupported rail must not be dropped as an item.");
                context.succeed();
        });
    }


    @GameTest(maxTicks = 70)
    public void twoShapeSensitiveBlocksSurviveOppositeSameTickUpdateOrders(GameTestHelper context) {
        configureShapeSensitiveBlocks();

        // Two independent rail/support pairs. In lane A, the rail piston is
        // powered before the slime-support piston. In lane B, the support
        // piston is powered first. All four activations happen back-to-back
        // in the same tick so the result exercises callback/update ordering.
        BlockPos railPistonA = new BlockPos(3, 2, 3);
        BlockPos railSourceA = new BlockPos(3, 2, 2);
        BlockPos railDestinationA = new BlockPos(3, 2, 1);
        BlockPos supportPistonA = new BlockPos(1, 1, 1);
        BlockPos slimeSourceA = new BlockPos(2, 1, 1);
        BlockPos slimeDestinationA = new BlockPos(3, 1, 1);

        BlockPos railPistonB = new BlockPos(8, 2, 3);
        BlockPos railSourceB = new BlockPos(8, 2, 2);
        BlockPos railDestinationB = new BlockPos(8, 2, 1);
        BlockPos supportPistonB = new BlockPos(6, 1, 1);
        BlockPos slimeSourceB = new BlockPos(7, 1, 1);
        BlockPos slimeDestinationB = new BlockPos(8, 1, 1);

        // Piston bases and source rails have ordinary stable support. Each
        // destination receives a slime block from a separate piston group.
        for (int x : new int[]{1, 3, 6, 8}) {
            context.setBlock(new BlockPos(x, 0, 1), Blocks.STONE);
            context.setBlock(new BlockPos(x, 1, 3), Blocks.STONE);
        }
        context.setBlock(new BlockPos(3, 1, 2), Blocks.STONE);
        context.setBlock(new BlockPos(8, 1, 2), Blocks.STONE);

        context.setBlock(railPistonA, Blocks.PISTON);
        context.setBlock(railPistonB, Blocks.PISTON);
        context.setBlock(supportPistonA,
                Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST));
        context.setBlock(supportPistonB,
                Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST));
        context.setBlock(slimeSourceA, Blocks.SLIME_BLOCK);
        context.setBlock(slimeSourceB, Blocks.SLIME_BLOCK);
        context.setBlock(railSourceA, Blocks.RAIL);
        context.setBlock(railSourceB, Blocks.RAIL);

        context.runAtTickTime(1, () -> {
            // Lane A: rail movement starts first, then its destination support.
            context.setBlock(new BlockPos(3, 3, 3), Blocks.REDSTONE_BLOCK);
            context.setBlock(new BlockPos(1, 2, 1), Blocks.REDSTONE_BLOCK);

            // Lane B: destination support movement starts first, then the rail.
            context.setBlock(new BlockPos(6, 2, 1), Blocks.REDSTONE_BLOCK);
            context.setBlock(new BlockPos(8, 3, 3), Blocks.REDSTONE_BLOCK);
        });

        context.runAtTickTime(16, () -> {
            var railAtDestinationA = context.getBlockState(railDestinationA);
            var railAtDestinationB = context.getBlockState(railDestinationB);
            context.assertTrue(railAtDestinationA.is(Blocks.RAIL),
                    "Rail-first lane failed: destination=" + railAtDestinationA
                            + ", source=" + context.getBlockState(railSourceA)
                            + ", support=" + context.getBlockState(slimeDestinationA)
                            + ", rail piston=" + context.getBlockState(railPistonA)
                            + ", support piston=" + context.getBlockState(supportPistonA));
            context.assertTrue(railAtDestinationB.is(Blocks.RAIL),
                    "Support-first lane failed: destination=" + railAtDestinationB
                            + ", source=" + context.getBlockState(railSourceB)
                            + ", support=" + context.getBlockState(slimeDestinationB)
                            + ", rail piston=" + context.getBlockState(railPistonB)
                            + ", support piston=" + context.getBlockState(supportPistonB));
            context.assertTrue(context.getBlockState(slimeDestinationA).is(Blocks.SLIME_BLOCK),
                    "Rail-first lane must deliver its slime support.");
            context.assertTrue(context.getBlockState(slimeDestinationB).is(Blocks.SLIME_BLOCK),
                    "Support-first lane must deliver its slime support.");
            context.assertTrue(!context.getBlockState(railSourceA).is(Blocks.RAIL)
                            && !context.getBlockState(railSourceB).is(Blocks.RAIL),
                    "Neither source may retain a second rail.");

            BlockPos worldOrigin = context.absolutePos(BlockPos.ZERO);
            AABB testBounds = new AABB(worldOrigin).inflate(12.0);
            long railDropCount = context.getLevel()
                    .getEntitiesOfClass(ItemEntity.class, testBounds)
                    .stream()
                    .filter(item -> item.getItem().is(Items.RAIL))
                    .count();
            context.assertTrue(railDropCount == 0,
                    "Rail item drops=" + railDropCount
                            + " after back-to-back opposite-order rail/support updates; "
                            + "destinations=" + railAtDestinationA + "/" + railAtDestinationB);
            context.succeed();
        });
    }

    private static void configureShapeSensitiveBlocks() {
        RuntimeConfigCache.BlockSettings wireSettings = new RuntimeConfigCache.BlockSettings(
                REDSTONE_WIRE_ID, "MOVABLE", "VANILLA", 1, "VANILLA", "OUTLINE",
                3, 2, "AUTO", "AUTO", Map.of(), null);
        RuntimeConfigCache.BlockSettings railSettings = new RuntimeConfigCache.BlockSettings(
                RAIL_ID, "MOVABLE", "VANILLA", 1, "VANILLA", "OUTLINE",
                3, 2, "AUTO", "AUTO", Map.of(), null);
        // GameTests in the same batch share one server config directory. Keep
        // both entries enabled and do not clear the file from individual tests.
        writeRuntimeConfig(Map.of(
                REDSTONE_WIRE_ID, wireSettings,
                RAIL_ID, railSettings
        ));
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
