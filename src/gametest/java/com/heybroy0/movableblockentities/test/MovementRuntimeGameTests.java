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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.Items;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.item.Item;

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


    @GameTest(maxTicks = 50)
    public void configuredMovableDoorPairMovesTogetherWhenDestinationIsSupported(GameTestHelper context) {
        runDoorMovementTest(context, true);
    }

    @GameTest(maxTicks = 50)
    public void configuredMovableDoorPairIsRemovedWhenDestinationIsUnsupported(GameTestHelper context) {
        runDoorMovementTest(context, false);
    }

    private static void runDoorMovementTest(GameTestHelper context, boolean destinationSupported) {
        configureShapeSensitiveBlocks();

        BlockPos piston = new BlockPos(3, 2, 4);
        BlockPos sourceLower = new BlockPos(3, 2, 3);
        BlockPos sourceUpper = new BlockPos(3, 3, 3);
        BlockPos destinationLower = new BlockPos(3, 2, 2);
        BlockPos destinationUpper = new BlockPos(3, 3, 2);

        context.setBlock(new BlockPos(3, 1, 4), Blocks.STONE);
        context.setBlock(new BlockPos(3, 1, 3), Blocks.STONE);
        if (destinationSupported) {
            context.setBlock(new BlockPos(3, 1, 2), Blocks.STONE);
        }
        context.setBlock(piston,
                Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.NORTH));

        BlockState lower = Blocks.OAK_DOOR.defaultBlockState()
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
        BlockState upper = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        context.setBlock(sourceLower, lower);
        context.setBlock(sourceUpper, upper);
        context.setBlock(new BlockPos(3, 3, 4), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(10, () -> {
            context.assertTrue(!context.getBlockState(sourceLower).is(Blocks.OAK_DOOR)
                            && !context.getBlockState(sourceUpper).is(Blocks.OAK_DOOR),
                    "The door source halves must not remain after movement.");

            if (destinationSupported) {
                BlockState actualLower = context.getBlockState(destinationLower);
                BlockState actualUpper = context.getBlockState(destinationUpper);
                context.assertTrue(actualLower.is(Blocks.OAK_DOOR)
                                && actualLower.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER,
                        "The lower door half must land at the supported destination: " + actualLower);
                context.assertTrue(actualUpper.is(Blocks.OAK_DOOR)
                                && actualUpper.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER,
                        "The upper door half must land with its companion: " + actualUpper);
                context.assertTrue(countBlocks(context, Blocks.OAK_DOOR) == 2,
                        "A supported door must exist as exactly two physical halves.");
                context.assertTrue(countItemDrops(context, Items.OAK_DOOR) == 0,
                        "A supported door pair must not produce a door item drop.");
            } else {
                context.assertTrue(!context.getBlockState(destinationLower).is(Blocks.OAK_DOOR)
                                && !context.getBlockState(destinationUpper).is(Blocks.OAK_DOOR),
                        "An unsupported landed door must be removed as a complete pair, not left orphaned.");
                context.assertTrue(countBlocks(context, Blocks.OAK_DOOR) == 0,
                        "An unsupported door must not leave a physical half behind.");
                context.assertTrue(countItemDrops(context, Items.OAK_DOOR) == 1,
                        "An unsupported door pair should produce exactly one door item.");
            }
            context.succeed();
        });
    }

    @GameTest(maxTicks = 50)
    public void configuredMovableCarpetSurvivesWhenDestinationIsSupported(GameTestHelper context) {
        runCarpetMovementTest(context, true);
    }

    @GameTest(maxTicks = 50)
    public void configuredMovableCarpetDropsWhenDestinationIsUnsupported(GameTestHelper context) {
        runCarpetMovementTest(context, false);
    }

    private static void runCarpetMovementTest(GameTestHelper context, boolean destinationSupported) {
        configureShapeSensitiveBlocks();

        BlockPos piston = new BlockPos(3, 2, 4);
        BlockPos source = new BlockPos(3, 2, 3);
        BlockPos destination = new BlockPos(3, 2, 2);
        context.setBlock(new BlockPos(3, 1, 4), Blocks.STONE);
        context.setBlock(new BlockPos(3, 1, 3), Blocks.STONE);
        if (destinationSupported) {
            context.setBlock(new BlockPos(3, 1, 2), Blocks.STONE);
        }
        context.setBlock(piston,
                Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.NORTH));
        context.setBlock(source, whiteCarpetBlock());
        context.setBlock(new BlockPos(3, 3, 4), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(10, () -> {
            context.assertTrue(!context.getBlockState(source).is(whiteCarpetBlock()),
                    "The carpet source must not retain a second copy.");
            if (destinationSupported) {
                context.assertTrue(context.getBlockState(destination).is(whiteCarpetBlock()),
                        "Configured movable carpet must survive on destination support.");
                context.assertTrue(countBlocks(context, whiteCarpetBlock()) == 1,
                        "Supported carpet must exist as exactly one physical block.");
                context.assertTrue(countItemDrops(context, whiteCarpetBlock().asItem()) == 0,
                        "Supported carpet must not drop as an item.");
            } else {
                context.assertTrue(!context.getBlockState(destination).is(whiteCarpetBlock()),
                        "Carpet at an unsupported destination must be removed after landing.");
                context.assertTrue(countBlocks(context, whiteCarpetBlock()) == 0,
                        "Unsupported carpet must not leave a physical block behind.");
                context.assertTrue(countItemDrops(context, whiteCarpetBlock().asItem()) == 1,
                        "Unsupported carpet must produce exactly one carpet item.");
            }
            context.succeed();
        });
    }

    @GameTest(maxTicks = 60)
    public void configuredMovableRailCornerWithObserverSurvivesEastBranchUpdates(GameTestHelper context) {
        runObserverCornerShapeTest(context, Blocks.RAIL, Items.RAIL, false);
    }

    @GameTest(maxTicks = 60)
    public void configuredMovableRailCornerWithObserverSurvivesWestBranchUpdates(GameTestHelper context) {
        runObserverCornerShapeTest(context, Blocks.RAIL, Items.RAIL, true);
    }

    @GameTest(maxTicks = 60)
    public void configuredMovableWireCornerWithObserverSurvivesEastBranchUpdates(GameTestHelper context) {
        runObserverCornerShapeTest(context, Blocks.REDSTONE_WIRE, Items.REDSTONE, false);
    }

    @GameTest(maxTicks = 60)
    public void configuredMovableWireCornerWithObserverSurvivesWestBranchUpdates(GameTestHelper context) {
        runObserverCornerShapeTest(context, Blocks.REDSTONE_WIRE, Items.REDSTONE, true);
    }

    /**
     * Reproduces the rail/wire corner on a three-slime L. The observer sits
     * directly below the middle slime block, facing upward at that block.
     * Moving the slime L must carry all three shape-sensitive blocks and the
     * observer. The post-landing shape recomputations are deliberately issued
     * in opposite orders by the mirrored test variants, within one game tick.
     */
    private static void runObserverCornerShapeTest(
            GameTestHelper context, Block carriedBlock, Item droppedItem, boolean mirror
    ) {
        configureShapeSensitiveBlocks();

        BlockPos piston = new BlockPos(3, 2, 4);
        BlockPos middleSlime = new BlockPos(3, 2, 3);
        BlockPos forwardSlime = middleSlime.relative(Direction.NORTH);
        Direction branchDirection = mirror ? Direction.WEST : Direction.EAST;
        BlockPos branchSlime = middleSlime.relative(branchDirection);

        BlockPos middleShape = middleSlime.above();
        BlockPos forwardShape = forwardSlime.above();
        BlockPos branchShape = branchSlime.above();

        BlockPos observerSource = middleSlime.below();
        BlockPos observerDestination = observerSource.relative(Direction.NORTH);

        context.setBlock(new BlockPos(3, 1, 4), Blocks.STONE);
        context.setBlock(piston,
                Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.NORTH));

        // Slime blocks form an L. One branch extends in the piston direction;
        // the other branch is mirrored between the two test variants.
        context.setBlock(middleSlime, Blocks.SLIME_BLOCK);
        context.setBlock(forwardSlime, Blocks.SLIME_BLOCK);
        context.setBlock(branchSlime, Blocks.SLIME_BLOCK);
        context.setBlock(observerSource,
                Blocks.OBSERVER.defaultBlockState().setValue(ObserverBlock.FACING, Direction.UP));

        if (carriedBlock == Blocks.RAIL) {
            RailShape corner = mirror ? RailShape.NORTH_WEST : RailShape.NORTH_EAST;
            context.setBlock(middleShape,
                    Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, corner));
            context.setBlock(forwardShape,
                    Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH));
            context.setBlock(branchShape,
                    Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST));
        } else {
            context.setBlock(middleShape, Blocks.REDSTONE_WIRE);
            context.setBlock(forwardShape, Blocks.REDSTONE_WIRE);
            context.setBlock(branchShape, Blocks.REDSTONE_WIRE);
        }

        context.setBlock(new BlockPos(3, 3, 4), Blocks.REDSTONE_BLOCK);

        context.runAtTickTime(9, () -> {
            // Recalculate the moved shape-sensitive blocks in a deterministic
            // order. The mirrored case reverses the branch/forward order but
            // all callbacks are still executed in this same game tick.
            if (mirror) {
                recalculateShape(context, branchShape.relative(Direction.NORTH));
                recalculateShape(context, forwardShape.relative(Direction.NORTH));
                recalculateShape(context, middleShape.relative(Direction.NORTH));
            } else {
                recalculateShape(context, middleShape.relative(Direction.NORTH));
                recalculateShape(context, forwardShape.relative(Direction.NORTH));
                recalculateShape(context, branchShape.relative(Direction.NORTH));
            }
            context.getLevel().updateNeighborsAt(
                    middleSlime.relative(Direction.NORTH), Blocks.SLIME_BLOCK
            );
        });

        context.runAtTickTime(12, () -> {
            BlockPos movedMiddleSlime = middleSlime.relative(Direction.NORTH);
            BlockPos movedForwardSlime = forwardSlime.relative(Direction.NORTH);
            BlockPos movedBranchSlime = branchSlime.relative(Direction.NORTH);

            BlockPos movedMiddleShape = middleShape.relative(Direction.NORTH);
            BlockPos movedForwardShape = forwardShape.relative(Direction.NORTH);
            BlockPos movedBranchShape = branchShape.relative(Direction.NORTH);

            context.assertTrue(context.getBlockState(movedMiddleSlime).is(Blocks.SLIME_BLOCK)
                            && context.getBlockState(movedForwardSlime).is(Blocks.SLIME_BLOCK)
                            && context.getBlockState(movedBranchSlime).is(Blocks.SLIME_BLOCK),
                    "All three slime blocks must reach the L-shaped destination.");
            context.assertTrue(context.getBlockState(movedMiddleShape).is(carriedBlock)
                            && context.getBlockState(movedForwardShape).is(carriedBlock)
                            && context.getBlockState(movedBranchShape).is(carriedBlock),
                    "All three shape-sensitive blocks must reach the destination; actual="
                            + context.getBlockState(movedMiddleShape) + ", "
                            + context.getBlockState(movedForwardShape) + ", "
                            + context.getBlockState(movedBranchShape));
            context.assertTrue(context.getBlockState(observerDestination).is(Blocks.OBSERVER),
                    "The observer underneath the middle slime block must move with the assembly.");
            context.assertTrue(context.getBlockState(observerSource).isAir(),
                    "The observer source must not retain a second copy.");

            // These two positions are source-only; the forward source overlaps
            // the middle block's destination after the one-block translation.
            context.assertTrue(context.getBlockState(middleShape).isAir()
                            && context.getBlockState(branchShape).isAir(),
                    "The original middle and branch shape positions must be empty.");

            if (carriedBlock == Blocks.RAIL) {
                RailShape expected = mirror ? RailShape.NORTH_WEST : RailShape.NORTH_EAST;
                RailShape actual = context.getBlockState(movedMiddleShape).getValue(RailBlock.SHAPE);
                context.assertTrue(actual == expected,
                        "The middle rail must retain the expected corner connection; expected="
                                + expected + ", actual=" + actual);
            } else {
                String wireState = context.getBlockState(movedMiddleShape).toString();
                String branchProperty = mirror ? "west=side" : "east=side";
                context.assertTrue(wireState.contains("north=side") && wireState.contains(branchProperty),
                        "The moved middle wire must reconnect to both corner branches: " + wireState);
            }

            context.assertTrue(countBlocks(context, carriedBlock) == 3,
                    "The corner must contain exactly three physical shape-sensitive blocks after movement.");
            context.assertTrue(countBlocks(context, Blocks.SLIME_BLOCK) == 3,
                    "The L-shaped support must contain exactly three slime blocks after movement.");
            context.assertTrue(countBlocks(context, Blocks.OBSERVER) == 1,
                    "The moving assembly must contain exactly one observer.");
            context.assertTrue(countItemDrops(context, droppedItem) == 0,
                    "The observer-triggered corner update must not create a duplicate item drop for "
                            + carriedBlock + "; mirror=" + mirror);
            context.assertTrue(countItemDrops(context, Items.OBSERVER) == 0,
                    "The observer must not be dropped while its slime-supported assembly moves.");
            context.succeed();
        });
    }

    private static void recalculateShape(GameTestHelper context, BlockPos position) {
        BlockState state = context.getBlockState(position);
        if (state.isAir()) {
            return;
        }
        BlockState updated = Block.updateFromNeighbourShapes(state, context.getLevel(), position);
        Block.updateOrDestroy(state, updated, context.getLevel(), position, Block.UPDATE_ALL);
    }

    private static Block whiteCarpetBlock() {
        return BuiltInRegistries.BLOCK.getValue(ResourceLocation.parse("minecraft:white_carpet"));
    }

    private static int countBlocks(GameTestHelper context, Block block) {
        int count = 0;
        for (int x = 0; x <= 6; x++) {
            for (int y = 0; y <= 5; y++) {
                for (int z = 0; z <= 6; z++) {
                    if (context.getBlockState(new BlockPos(x, y, z)).is(block)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static long countItemDrops(GameTestHelper context, Item item) {
        BlockPos center = context.absolutePos(new BlockPos(3, 2, 3));
        AABB bounds = new AABB(center).inflate(3.0);
        return context.getLevel().getEntitiesOfClass(ItemEntity.class, bounds).stream()
                .filter(entity -> entity.getItem().is(item))
                .count();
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
        RuntimeConfigCache.BlockSettings wireSettings = movableSettings(REDSTONE_WIRE_ID);
        RuntimeConfigCache.BlockSettings railSettings = movableSettings(RAIL_ID);
        RuntimeConfigCache.BlockSettings doorSettings = movableSettings("minecraft:oak_door");
        RuntimeConfigCache.BlockSettings carpetSettings = movableSettings("minecraft:white_carpet");
        // GameTests in the same batch share one server config directory. Keep
        // every setting used by the suite in the file; individual tests write
        // the same complete map rather than replacing one another's entries.
        writeRuntimeConfig(Map.of(
                REDSTONE_WIRE_ID, wireSettings,
                RAIL_ID, railSettings,
                "minecraft:oak_door", doorSettings,
                "minecraft:white_carpet", carpetSettings
        ));
    }

    private static RuntimeConfigCache.BlockSettings movableSettings(String blockId) {
        return new RuntimeConfigCache.BlockSettings(
                blockId, "MOVABLE", "VANILLA", 1, "VANILLA", "OUTLINE",
                3, 2, "AUTO", "AUTO", Map.of(), null
        );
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
