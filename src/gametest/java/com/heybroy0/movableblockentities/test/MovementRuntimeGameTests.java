package com.heybroy0.movableblockentities.test;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Map;

import net.fabricmc.fabric.api.gametest.v1.CustomTestMethodInvoker;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PistonBaseBlock;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.state.properties.RedstoneSide;

import com.heybroy0.movableblockentities.core.RuntimeConfigCache;

/**
 * Server-side integration tests. These run inside a real Minecraft server with
 * the mod and its mixins loaded; they are not mocks of the piston update path.
 */
public final class MovementRuntimeGameTests implements CustomTestMethodInvoker {
    private static final String REDSTONE_WIRE_ID = "minecraft:redstone_wire";

    @GameTest(maxTicks = 40)
    public void pistonMovesOneBlockWithoutLeavingASecondCopy(GameTestHelper context) {
        context.setBlock(0, 1, 0, Blocks.PISTON.defaultBlockState()
                .setValue(PistonBaseBlock.FACING, Direction.EAST));
        context.setBlock(1, 1, 0, Blocks.STONE);
        context.setBlock(0, 2, 0, Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(5, () -> {
            context.assertTrue(context.getBlockState(2, 1, 0).is(Blocks.STONE),
                    "The pushed block must occupy the destination.");
            context.assertTrue(!context.getBlockState(1, 1, 0).is(Blocks.STONE),
                    "The source position must not retain a second copy.");
            context.assertTrue(!context.getBlockState(3, 1, 0).is(Blocks.STONE),
                    "The piston must not create an extra block beyond the destination.");
            context.succeed();
        });
    }

    @GameTest(maxTicks = 50)
    public void configuredMovableWireIsPushedAndReconnects(GameTestHelper context) {
        configureMovableWire();

        // The wire has valid support at its source and destination. A second
        // wire at x=3 provides a deterministic connection target after motion.
        context.setBlock(1, 0, 0, Blocks.STONE);
        context.setBlock(2, 0, 0, Blocks.STONE);
        context.setBlock(3, 0, 0, Blocks.STONE);
        context.setBlock(0, 1, 0, Blocks.PISTON.defaultBlockState()
                .setValue(PistonBaseBlock.FACING, Direction.EAST));
        context.setBlock(1, 1, 0, Blocks.REDSTONE_WIRE);
        context.setBlock(3, 1, 0, Blocks.REDSTONE_WIRE);
        context.setBlock(0, 2, 0, Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(6, () -> {
            try {
                var destination = context.getBlockState(2, 1, 0);
                context.assertTrue(destination.is(Blocks.REDSTONE_WIRE),
                        "Configured movable redstone wire must reach the destination.");
                context.assertTrue(!context.getBlockState(1, 1, 0).is(Blocks.REDSTONE_WIRE),
                        "The source must not retain a duplicate wire.");
                context.assertTrue(context.getBlockState(3, 1, 0).is(Blocks.REDSTONE_WIRE),
                        "The neighboring wire used as the connection target must remain present.");
                context.assertTrue(destination.getValue(RedStoneWireBlock.EAST) != RedstoneSide.NONE,
                        "The moved wire must recalculate its east connection at the destination.");
                context.succeed();
            } finally {
                clearRuntimeConfig();
            }
        });
    }

    private static void configureMovableWire() {
        RuntimeConfigCache.BlockSettings settings = new RuntimeConfigCache.BlockSettings(
                REDSTONE_WIRE_ID,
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
        writeRuntimeConfig(Map.of(REDSTONE_WIRE_ID, settings));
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
