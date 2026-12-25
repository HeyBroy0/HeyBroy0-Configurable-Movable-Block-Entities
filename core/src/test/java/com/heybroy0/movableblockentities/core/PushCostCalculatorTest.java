package com.heybroy0.movableblockentities.core;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PushCostCalculatorTest {
    @Test
    void vanillaBlocksRetainTheExactTwelveBlockBoundary() {
        PushCostCalculator.Accumulator costs = new PushCostCalculator.Accumulator(12);

        for (int i = 0; i < 12; i++) {
            assertTrue(costs.add(1), "The first twelve vanilla-cost blocks should fit");
        }

        assertTrue(costs.isWithinCapacity());
        assertFalse(costs.add(1), "The thirteenth vanilla-cost block should exceed capacity");
    }

    @Test
    void vanillaUnitCostsMatchTheVanillaTwelveBlockLimitAcrossBoundaryRange() {
        for (int blockCount = 0; blockCount <= 32; blockCount++) {
            assertEquals(blockCount <= 12,
                    PushCostCalculator.isWithinCapacity(
                            Collections.nCopies(blockCount, 1), 12
                    ),
                    "Unit-cost movement should match the vanilla limit for " + blockCount + " blocks");
        }
    }

    @Test
    void oneOverNTwentyFourBlocksFitAtOneHalfCost() {
        assertTrue(PushCostCalculator.isWithinCapacity(Collections.nCopies(24, 2), 12));
        assertFalse(PushCostCalculator.isWithinCapacity(Collections.nCopies(25, 2), 12));
    }

    @Test
    void mixedDenominatorsAreComparedAsExactRationals() {
        assertTrue(PushCostCalculator.isWithinCapacity(List.of(2, 3, 6), 1));
        assertFalse(PushCostCalculator.isWithinCapacity(List.of(1, 2), 1));
    }

    @Test
    void denominatorsBelowOneMatchRuntimeClamping() {
        assertTrue(PushCostCalculator.isWithinCapacity(List.of(0, -4), 2));
        assertFalse(PushCostCalculator.isWithinCapacity(List.of(0, -4, 1), 2));
    }

    @Test
    void veryLargeDenominatorsDoNotOverflowIntegerArithmetic() {
        assertTrue(PushCostCalculator.isWithinCapacity(
                List.of(Integer.MAX_VALUE, Integer.MAX_VALUE), 1
        ));
    }

    @Test
    void longOverflowPromotesToBigIntegerWithoutChangingExactResult() {
        PushCostCalculator.Accumulator costs = new PushCostCalculator.Accumulator(1);

        assertTrue(costs.add(Integer.MAX_VALUE));
        assertTrue(costs.add(Integer.MAX_VALUE));
        assertTrue(costs.add(Integer.MAX_VALUE));
        assertFalse(costs.add(1));
        assertFalse(costs.isWithinCapacity());
    }

    @Test
    void emptyPushFitsAndNegativeCapacityIsRejected() {
        assertTrue(PushCostCalculator.isWithinCapacity(List.of(), 0));
        assertThrows(IllegalArgumentException.class,
                () -> new PushCostCalculator.Accumulator(-1));
    }
}
