package com.heybroy0.movableblockentities.core;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Deterministic property-style checks against an independent exact-rational
 * oracle. This exercises the public calculator without changing runtime code.
 */
class PushCostCalculatorPropertyTest {
    @Test
    void randomizedInputsMatchIndependentExactRationalOracle() {
        Random random = new Random(0x5EED_C0DEL);

        for (int sample = 0; sample < 2_500; sample++) {
            int capacity = random.nextInt(21);
            int count = random.nextInt(65);
            List<Integer> denominators = new ArrayList<>(count);

            for (int i = 0; i < count; i++) {
                int selector = random.nextInt(12);
                int denominator = switch (selector) {
                    case 0 -> Integer.MIN_VALUE;
                    case 1 -> -1;
                    case 2 -> 0;
                    case 3 -> 1;
                    case 4 -> 2;
                    case 5 -> 3;
                    case 6 -> 5;
                    default -> random.nextInt(100_000) + 1;
                };
                denominators.add(denominator);
            }

            assertEquals(oracleWithinCapacity(denominators, capacity),
                    PushCostCalculator.isWithinCapacity(denominators, capacity),
                    "Mismatch for sample " + sample + ", capacity=" + capacity
                            + ", denominators=" + denominators);
        }
    }

    @Test
    void incrementalAccumulatorMatchesOracleAtEveryPrefix() {
        Random random = new Random(0xA11CE5L);

        for (int sample = 0; sample < 500; sample++) {
            int capacity = random.nextInt(16);
            PushCostCalculator.Accumulator accumulator =
                    new PushCostCalculator.Accumulator(capacity);
            List<Integer> prefix = new ArrayList<>();

            for (int i = 0; i < 80; i++) {
                int denominator = random.nextInt(2_000) - 20;
                prefix.add(denominator);

                boolean expected = oracleWithinCapacity(prefix, capacity);
                boolean actual = accumulator.add(denominator);
                assertEquals(expected, actual,
                        "Prefix mismatch at sample " + sample + ", index " + i);
                assertEquals(expected, accumulator.isWithinCapacity(),
                        "Accumulator state mismatch at sample " + sample + ", index " + i);
            }
        }
    }

    private static boolean oracleWithinCapacity(List<Integer> denominators, int capacity) {
        BigInteger numerator = BigInteger.ZERO;
        BigInteger commonDenominator = BigInteger.ONE;

        for (int rawDenominator : denominators) {
            BigInteger denominator = BigInteger.valueOf(Math.max(rawDenominator, 1));
            numerator = numerator.multiply(denominator).add(commonDenominator);
            commonDenominator = commonDenominator.multiply(denominator);

            BigInteger gcd = numerator.gcd(commonDenominator);
            numerator = numerator.divide(gcd);
            commonDenominator = commonDenominator.divide(gcd);
        }

        return numerator.compareTo(
                commonDenominator.multiply(BigInteger.valueOf(capacity))
        ) <= 0;
    }
}
