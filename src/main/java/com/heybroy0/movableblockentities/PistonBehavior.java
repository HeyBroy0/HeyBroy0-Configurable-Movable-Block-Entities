package com.heybroy0.movableblockentities;

import com.heybroy0.movableblockentities.core.RuntimeConfigCache;
import com.heybroy0.movableblockentities.api.PistonMultiblockHandlers;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.math.BigInteger;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/** Runtime interpretation of the GUI-independent cache schema. */
public final class PistonBehavior {
    private static final BigInteger PUSH_CAPACITY = BigInteger.valueOf(12);
    private static final int MAX_RESOLVER_BLOCKS = 4092;

    private PistonBehavior() {
    }

    public static String blockId(BlockState state) {
        return BuiltInRegistries.BLOCK.getResourceKey(state.getBlock())
                .map(key -> key.identifier().toString())
                .orElse("");
    }

    public static RuntimeConfigCache.BlockSettings settings(BlockState state) {
        return RuntimeConfigCache.get(blockId(state));
    }

    public static Movement movement(BlockState state) {
        try {
            return Movement.valueOf(settings(state).movement());
        } catch (IllegalArgumentException exception) {
            return Movement.VANILLA;
        }
    }

    public static Adhesion adhesion(BlockState state) {
        try {
            return Adhesion.valueOf(settings(state).adhesion());
        } catch (IllegalArgumentException exception) {
            return Adhesion.VANILLA;
        }
    }

    /** Vanilla-compatible reaction values used by the piston resolver. */
    public static net.minecraft.world.level.material.PushReaction pushReaction(
            BlockState state, net.minecraft.world.level.material.PushReaction vanilla
    ) {
        return switch (movement(state)) {
            case MOVABLE -> adhesion(state) == Adhesion.GLAZED
                    ? net.minecraft.world.level.material.PushReaction.PUSH
                    : net.minecraft.world.level.material.PushReaction.PUSH_PULL;
            case BREAKABLE -> net.minecraft.world.level.material.PushReaction.POPPED;
            case IMMOVABLE -> net.minecraft.world.level.material.PushReaction.IMMOVEABLE;
            case VANILLA -> adhesion(state) == Adhesion.GLAZED
                    ? net.minecraft.world.level.material.PushReaction.PUSH
                    : vanilla;
        };
    }

    /**
     * Explicit adhesion modes must be decided before FrozenLib/vanilla sticky
     * callbacks. Returning null means that the caller should preserve the
     * normal behavior for this block.
     */
    public static Boolean resolverStickyOverride(BlockState state) {
        return switch (adhesion(state)) {
            case ADHESIVE -> Boolean.TRUE;
            case GLAZED -> Boolean.FALSE;
            case VANILLA, HITBOX, ADVANCED -> null;
        };
    }

    /**
     * Pair-level rules are deliberately separate from the sticky flag. This is
     * required because FrozenLib storage connections can otherwise make a
     * chest/shelf stick to a vanilla slime or honey block.
     */
    public static Boolean resolverPairOverride(BlockState first, BlockState second) {
        Adhesion firstMode = adhesion(first);
        Adhesion secondMode = adhesion(second);

        // Glazed behavior has priority over every other sticky implementation.
        if (firstMode == Adhesion.GLAZED || secondMode == Adhesion.GLAZED) {
            return Boolean.FALSE;
        }

        // Explicit adhesive configuration intentionally opts into all-face adhesion.
        if (firstMode == Adhesion.ADHESIVE || secondMode == Adhesion.ADHESIVE) {
            return Boolean.TRUE;
        }

        boolean firstSlimeOrHoney = isVanillaSlimeOrHoney(first);
        boolean secondSlimeOrHoney = isVanillaSlimeOrHoney(second);

        // Preserve vanilla's slime/honey incompatibility.
        if ((first.is(Blocks.SLIME_BLOCK) && second.is(Blocks.HONEY_BLOCK))
                || (first.is(Blocks.HONEY_BLOCK) && second.is(Blocks.SLIME_BLOCK))) {
            return Boolean.FALSE;
        }

        // FrozenLib makes selected block entities participate in piston
        // connections. Do not let that connection drag vanilla slime/honey.
        if ((first.hasBlockEntity() && secondSlimeOrHoney)
                || (second.hasBlockEntity() && firstSlimeOrHoney)) {
            return Boolean.FALSE;
        }

        return null;
    }

    public static boolean isSticky(BlockState state) {
        Boolean override = resolverStickyOverride(state);
        if (override != null) {
            return override;
        }
        return isVanillaSlimeOrHoney(state);
    }

    public static boolean shouldExpandBranching(BlockState state) {
        if (adhesion(state) == Adhesion.GLAZED) {
            return false;
        }
        // Block-entity connections supplied by FrozenLib need the resolver's
        // normal branch checks too; pair-level overrides prevent slime/honey
        // from joining those structures.
        return isSticky(state) || state.hasBlockEntity();
    }

    private static boolean isVanillaSlimeOrHoney(BlockState state) {
        return state.is(Blocks.SLIME_BLOCK) || state.is(Blocks.HONEY_BLOCK);
    }

    /**
     * The resolver's vanilla list bound is a physical-block guard, not the
     * weighted capacity itself. Allow enough physical entries for the largest
     * configured denominator, capped to avoid pathological resolver walks.
     */
    public static int resolverLimit() {
        int largestDenominator = 1;
        for (RuntimeConfigCache.BlockSettings entry : RuntimeConfigCache.snapshot().values()) {
            if (!"VANILLA".equals(entry.movement())) {
                largestDenominator = Math.max(largestDenominator, Math.max(1, entry.pushCost()));
            }
        }
        return 12 * Math.min(largestDenominator, Math.max(1, MAX_RESOLVER_BLOCKS / 12));
    }

    /**
     * Push cost is the rational sum of 1/denominator per physical block.
     * Door/bed companions count once even when the resolver lists both halves.
     */
    public static boolean withinPushCapacity(Level level, Collection<BlockPos> positions) {
        if (positions == null || positions.isEmpty()) {
            return true;
        }

        Set<BlockPos> physicalBlocks = new LinkedHashSet<>();
        for (BlockPos position : positions) {
            BlockPos immutable = position.immutable();
            physicalBlocks.add(immutable);
            BlockState state = level.getBlockState(immutable);
            physicalBlocks.addAll(PistonMultiblockHandlers.findCompanions(level, immutable, state));
        }

        BigInteger numerator = BigInteger.ZERO;
        BigInteger denominator = BigInteger.ONE;
        for (BlockPos position : physicalBlocks) {
            int divisor = pushCostDenominator(level.getBlockState(position));
            BigInteger blockDenominator = BigInteger.valueOf(divisor);
            numerator = numerator.multiply(blockDenominator).add(denominator);
            denominator = denominator.multiply(blockDenominator);

            BigInteger gcd = numerator.gcd(denominator);
            numerator = numerator.divide(gcd);
            denominator = denominator.divide(gcd);

            if (numerator.compareTo(denominator.multiply(PUSH_CAPACITY)) > 0) {
                return false;
            }
        }
        return true;
    }

    private static int pushCostDenominator(BlockState state) {
        RuntimeConfigCache.BlockSettings entry = settings(state);
        // Vanilla movement keeps the exact vanilla 12-block capacity rules.
        return "VANILLA".equals(entry.movement()) ? 1 : Math.max(1, entry.pushCost());
    }

    public static boolean isInsidePistonMovementBounds(Level level, BlockPos source, BlockPos destination) {
        return source.getY() >= level.getMinY() && source.getY() < level.getMaxY()
                && destination.getY() >= level.getMinY() && destination.getY() < level.getMaxY()
                && level.getWorldBorder().isWithinBounds(source)
                && level.getWorldBorder().isWithinBounds(destination);
    }

    public enum Movement {
        VANILLA,
        MOVABLE,
        BREAKABLE,
        IMMOVABLE
    }

    public enum Adhesion {
        VANILLA,
        ADHESIVE,
        GLAZED,
        HITBOX,
        ADVANCED
    }
}
