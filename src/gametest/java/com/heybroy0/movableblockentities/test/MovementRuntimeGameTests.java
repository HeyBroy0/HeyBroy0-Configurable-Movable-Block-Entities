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
    public void twoSlimeSupportedRailsSurviveIntraTickLeftToRightUpdateOrder(GameTestHelper context) {
        runBackToBackSlimeRailTest(context, false);
    }

    @GameTest(maxTicks = 60)
    public void twoSlimeSupportedRailsSurviveIntraTickRightToLeftUpdateOrder(GameTestHelper context) {
        runBackToBackSlimeRailTest(context, true);
    }

    private static void runBackToBackSlimeRailTest(GameTestHelper context, boolean reverseOrder) {
        configureShapeSensitiveBlocks();

        // Each piston moves a slime block with a rail directly on top of it.
        // The rail is therefore a member of the same movement group as its
        // moving support, rather than being tested as an unrelated block.
        int firstX = 1;
        int secondX = 3;
        for (int x : new int[]{firstX, secondX}) {
            context.setBlock(new BlockPos(x, 0, 3), Blocks.STONE);
            context.setBlock(new BlockPos(x, 0, 2), Blocks.STONE);
            context.setBlock(new BlockPos(x, 0, 1), Blocks.STONE);
            context.setBlock(new BlockPos(x, 1, 3),
                    Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.NORTH));
            context.setBlock(new BlockPos(x, 1, 2), Blocks.SLIME_BLOCK);
            context.setBlock(new BlockPos(x, 2, 2), Blocks.RAIL);
        }

        // Both redstone writes and their synchronous neighbor/shape updates
        // happen inside one scheduled callback and therefore one game tick.
        // The paired test swaps only this intra-tick callback order; it does
        // not move either activation to a different tick.
        long[] activationTicks = new long[2];
        context.runAtTickTime(1, () -> {
            int first = reverseOrder ? secondX : firstX;
            int second = reverseOrder ? firstX : secondX;
            context.setBlock(new BlockPos(first == firstX ? first - 1 : first + 1, 1, 3),
                    Blocks.REDSTONE_BLOCK);
            activationTicks[0] = context.getLevel().getGameTime();
            context.setBlock(new BlockPos(second == firstX ? second - 1 : second + 1, 1, 3),
                    Blocks.REDSTONE_BLOCK);
            activationTicks[1] = context.getLevel().getGameTime();
        });

        context.runAtTickTime(12, () -> {
            context.assertTrue(activationTicks[0] == activationTicks[1],
                    "The two piston activations must be processed in the same game tick; "
                            + "activation ticks=" + activationTicks[0] + "/" + activationTicks[1]);
            for (int x : new int[]{firstX, secondX}) {
                var movedSlime = context.getBlockState(new BlockPos(x, 1, 1));
                var movedRail = context.getBlockState(new BlockPos(x, 2, 1));
                context.assertTrue(movedSlime.is(Blocks.SLIME_BLOCK),
                        "Slime support did not land at x=" + x + ": " + movedSlime);
                context.assertTrue(movedRail.is(Blocks.RAIL),
                        "Rail did not travel with its slime support at x=" + x
                                + ": destination=" + movedRail
                                + ", source=" + context.getBlockState(new BlockPos(x, 2, 2))
                                + ", support destination=" + movedSlime
                                + ", activation order=" + (reverseOrder ? "right-to-left" : "left-to-right"));
                context.assertTrue(!context.getBlockState(new BlockPos(x, 2, 2)).is(Blocks.RAIL),
                        "Rail source retained a duplicate at x=" + x);
            }

            BlockPos worldOrigin = context.absolutePos(BlockPos.ZERO);
            AABB testBounds = new AABB(worldOrigin).inflate(10.0);
            long railDropCount = context.getLevel()
                    .getEntitiesOfClass(ItemEntity.class, testBounds)
                    .stream()
                    .filter(item -> item.getItem().is(Items.RAIL))
                    .count();
            context.assertTrue(railDropCount == 0,
                    "Rail item drops=" + railDropCount
                            + " while moving two rails on slime supports in "
                            + (reverseOrder ? "right-to-left" : "left-to-right") + " update order.");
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
