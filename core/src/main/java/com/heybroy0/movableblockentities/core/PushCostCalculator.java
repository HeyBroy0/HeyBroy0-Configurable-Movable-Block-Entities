package com.heybroy0.movableblockentities.core;

import java.math.BigInteger;
import java.util.Objects;

/**
 * Exact rational accumulator for configured piston push costs expressed as 1/n.
 *
 * <p>The common path uses primitive longs to avoid allocating arbitrary-precision
 * values for ordinary piston movements. Arithmetic promotes to BigInteger before
 * an overflow can affect a capacity decision, so mixed denominators remain exact.</p>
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
        private final long capacity;
        private long numerator;
        private long denominator = 1L;
        private BigInteger bigNumerator;
        private BigInteger bigDenominator;

        public Accumulator(int capacity) {
            if (capacity < 0) {
                throw new IllegalArgumentException("Capacity cannot be negative");
            }
            this.capacity = capacity;
        }

        /**
         * Adds one block at cost 1/n. Values below one are treated as one,
         * matching the runtime configuration contract.
         *
         * @return true when the accumulated cost is still within capacity
         */
        public boolean add(int costDenominator) {
            long blockDenominator = Math.max(1, costDenominator);
            if (bigNumerator != null) {
                return addBig(blockDenominator);
            }

            try {
                // Unit-cost blocks dominate normal vanilla-equivalent movement.
                // Keeping the existing denominator is exact; reduction is optional.
                if (blockDenominator == 1L) {
                    numerator = Math.addExact(numerator, denominator);
                } else {
                    long nextNumerator = Math.addExact(
                            Math.multiplyExact(numerator, blockDenominator), denominator
                    );
                    long nextDenominator = Math.multiplyExact(denominator, blockDenominator);
                    long gcd = gcd(nextNumerator, nextDenominator);
                    numerator = nextNumerator / gcd;
                    denominator = nextDenominator / gcd;
                }
                return isWithinCapacity();
            } catch (ArithmeticException overflow) {
                promoteToBigInteger();
                return addBig(blockDenominator);
            }
        }

        public boolean isWithinCapacity() {
            if (bigNumerator != null) {
                return bigNumerator.compareTo(
                        bigDenominator.multiply(BigInteger.valueOf(capacity))
                ) <= 0;
            }

            try {
                return numerator <= Math.multiplyExact(denominator, capacity);
            } catch (ArithmeticException overflow) {
                promoteToBigInteger();
                return isWithinCapacity();
            }
        }

        private boolean addBig(long blockDenominator) {
            BigInteger block = BigInteger.valueOf(blockDenominator);
            bigNumerator = bigNumerator.multiply(block).add(bigDenominator);
            bigDenominator = bigDenominator.multiply(block);
            BigInteger gcd = bigNumerator.gcd(bigDenominator);
            bigNumerator = bigNumerator.divide(gcd);
            bigDenominator = bigDenominator.divide(gcd);
            return isWithinCapacity();
        }

        private void promoteToBigInteger() {
            if (bigNumerator != null) {
                return;
            }
            bigNumerator = BigInteger.valueOf(numerator);
            bigDenominator = BigInteger.valueOf(denominator);
        }

        private static long gcd(long first, long second) {
            while (second != 0L) {
                long remainder = first % second;
                first = second;
                second = remainder;
            }
            return first;
        }
    }
}
