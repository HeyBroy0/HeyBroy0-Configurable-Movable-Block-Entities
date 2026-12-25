package com.heybroy0.movableblockentities.core;

import java.math.BigInteger;
import java.util.Objects;

/**
 * Exact rational accumulator for configured piston push costs expressed as 1/n.
 *
 * <p>Using {@link BigInteger} keeps capacity decisions exact even when a push
 * contains several different denominators. Vanilla entries use denominator 1.</p>
 */
public final class PushCostCalculator {
    private PushCostCalculator() {
    }

    public static boolean isWithinCapacity(Iterable<Integer> costDenominators, int capacity) {
        Objects.requireNonNull(costDenominators, "costDenominators");
        Accumulator accumulator = new Accumulator(capacity);
        for (int denominator : costDenominators) {
            if (!accumulator.add(denominator)) {
                return false;
            }
        }
        return true;
    }

    /** Incrementally accumulates costs and can stop as soon as the limit is exceeded. */
    public static final class Accumulator {
        private final BigInteger capacity;
        private BigInteger numerator = BigInteger.ZERO;
        private BigInteger denominator = BigInteger.ONE;

        public Accumulator(int capacity) {
            if (capacity < 0) {
                throw new IllegalArgumentException("Capacity cannot be negative");
            }
            this.capacity = BigInteger.valueOf(capacity);
        }

        /**
         * Adds one block at cost 1/n. Values below one are treated as one,
         * matching the runtime configuration contract.
         *
         * @return true when the accumulated cost is still within capacity
         */
        public boolean add(int costDenominator) {
            BigInteger blockDenominator = BigInteger.valueOf(Math.max(1, costDenominator));
            numerator = numerator.multiply(blockDenominator).add(denominator);
            denominator = denominator.multiply(blockDenominator);

            BigInteger gcd = numerator.gcd(denominator);
            numerator = numerator.divide(gcd);
            denominator = denominator.divide(gcd);
            return isWithinCapacity();
        }

        public boolean isWithinCapacity() {
            return numerator.compareTo(denominator.multiply(capacity)) <= 0;
        }
    }
}
