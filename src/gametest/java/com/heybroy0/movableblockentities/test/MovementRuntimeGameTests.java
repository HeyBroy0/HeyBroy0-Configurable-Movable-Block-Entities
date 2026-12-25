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
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.properties.RailShape;

import com.heybroy0.movableblockentities.core.RuntimeConfigCache;

/**
 * Server-side integration tests. These run inside a real Minecraft server with
 * the mod and its mixins loaded; they are not mocks of the piston update path.
 */
public final class MovementRuntimeGameTests implements CustomTestMethodInvoker {
    private static final String REDSTONE_WIRE_ID = "minecraft:redstone_wire";
    private static final String RAIL_ID = "minecraft:rail";

    @GameTest(maxTicks = 40)
    public void pistonMovesOneBlockWithoutLeavingASecondCopy(GameTestHelper context) {
        context.setBlock(new BlockPos(0, 1, 0), Blocks.PISTON.defaultBlockState()
                .setValue(PistonBaseBlock.FACING, Direction.EAST));
        context.setBlock(new BlockPos(1, 1, 0), Blocks.STONE);
        context.setBlock(new BlockPos(0, 2, 0), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(5, () -> {
            context.assertTrue(context.getBlockState(new BlockPos(2, 1, 0)).is(Blocks.STONE),
                    "The pushed block must occupy the destination.");
            context.assertTrue(!context.getBlockState(new BlockPos(1, 1, 0)).is(Blocks.STONE),
                    "The source position must not retain a second copy.");
            context.assertTrue(!context.getBlockState(new BlockPos(3, 1, 0)).is(Blocks.STONE),
                    "The piston must not create an extra block beyond the destination.");
            context.succeed();
        });
    }

    @GameTest(maxTicks = 50)
    public void configuredMovableWireIsPushedAndReconnects(GameTestHelper context) {
        configureMovableWire();

        // The wire has valid support at its source and destination. A second
        // wire at x=3 provides a deterministic connection target after motion.
        context.setBlock(new BlockPos(1, 0, 0), Blocks.STONE);
        context.setBlock(new BlockPos(2, 0, 0), Blocks.STONE);
        context.setBlock(new BlockPos(3, 0, 0), Blocks.STONE);
        context.setBlock(new BlockPos(0, 1, 0), Blocks.PISTON.defaultBlockState()
                .setValue(PistonBaseBlock.FACING, Direction.EAST));
        context.setBlock(new BlockPos(1, 1, 0), Blocks.REDSTONE_WIRE);
        context.setBlock(new BlockPos(3, 1, 0), Blocks.REDSTONE_WIRE);
        context.setBlock(new BlockPos(0, 2, 0), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(6, () -> {
            try {
                var destination = context.getBlockState(2, 1, 0);
                context.assertTrue(destination.is(Blocks.REDSTONE_WIRE),
                        "Configured movable redstone wire must reach the destination.");
                context.assertTrue(!context.getBlockState(1, 1, 0).is(Blocks.REDSTONE_WIRE),
                        "The source must not retain a duplicate wire.");
                context.assertTrue(context.getBlockState(3, 1, 0).is(Blocks.REDSTONE_WIRE),
                        "The neighboring wire used as the connection target must remain present.");
                context.assertTrue(destination.toString().contains("east=side"),
                        "The moved wire must recalculate its east connection at the destination.");
                context.succeed();
            } finally {
                clearRuntimeConfig();
            }
        });
    }

    @GameTest(maxTicks = 50)
    public void configuredMovableRailRecalculatesItsConnection(GameTestHelper context) {
        configureMovableBlock(RAIL_ID);

        context.setBlock(new BlockPos(1, 0, 0), Blocks.STONE);
        context.setBlock(new BlockPos(2, 0, 0), Blocks.STONE);
        context.setBlock(new BlockPos(3, 0, 0), Blocks.STONE);
        context.setBlock(new BlockPos(0, 1, 0), Blocks.PISTON.defaultBlockState()
                .setValue(PistonBaseBlock.FACING, Direction.EAST));
        context.setBlock(new BlockPos(1, 1, 0), Blocks.RAIL);
        context.setBlock(new BlockPos(3, 1, 0), Blocks.RAIL);
        context.setBlock(0, 2, 0, Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(6, () -> {
            try {
                var movedRail = context.getBlockState(2, 1, 0);
                context.assertTrue(movedRail.is(Blocks.RAIL),
                        "Configured movable rail must reach the destination.");
                context.assertTrue(!context.getBlockState(1, 1, 0).is(Blocks.RAIL),
                        "The rail source must not retain a duplicate.");
                context.assertTrue(context.getBlockState(3, 1, 0).is(Blocks.RAIL),
                        "The neighboring rail must remain present.");
                context.assertTrue(movedRail.getValue(RailBlock.SHAPE) == RailShape.EAST_WEST,
                        "The moved rail must recalculate its east-west connection.");
                context.succeed();
            } finally {
                clearRuntimeConfig();
            }
        });
    }

    private static void configureMovableWire() {
        configureMovableBlock(REDSTONE_WIRE_ID);
    }

    private static void configureMovableBlock(String blockId) {
        RuntimeConfigCache.BlockSettings settings = new RuntimeConfigCache.BlockSettings(
                blockId,
                "MOVABLE",
                "VANILLA",
                1,
                "VANILLA",
                "OUTLINE",
                3,
                2,
                "AUTO",
                "AUTO",
                Map.of(),
                null
        );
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
