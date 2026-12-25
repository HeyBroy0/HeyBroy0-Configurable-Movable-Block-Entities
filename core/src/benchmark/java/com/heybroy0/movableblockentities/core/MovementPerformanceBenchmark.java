package com.heybroy0.movableblockentities.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Small dependency-free microbenchmark for the push-cost decision hot path.
 *
 * The vanilla reference counts moved blocks and rejects counts above twelve.
 * The modded path uses the production exact-rational accumulator with every
 * block configured at vanilla-equivalent 1/1 cost. Both receive the same
 * candidate sizes (11, 12, and 13 blocks).
 *
 * This intentionally does not claim to benchmark full Minecraft world ticks,
 * piston animation, block entities, or neighbor updates.
 */
public final class MovementPerformanceBenchmark {
    private static final int[] CANDIDATE_SIZES = {11, 12, 13};
    private static final int WARMUP_ROUNDS = 3;
    private static final int MEASUREMENT_ROUNDS = 8;
    private static final int OPERATIONS_PER_ROUND = 40_000;
    private static volatile long blackhole;

    private MovementPerformanceBenchmark() {
    }

    public static void main(String[] args) throws IOException {
        StringBuilder csv = new StringBuilder(
                "implementation,round,operations,ns_per_operation,operations_per_second\n"
        );

        for (int round = 0; round < WARMUP_ROUNDS; round++) {
            runVanilla(OPERATIONS_PER_ROUND);
            runModded(OPERATIONS_PER_ROUND);
        }

        for (int round = 1; round <= MEASUREMENT_ROUNDS; round++) {
            append(csv, "vanilla_block_count", round, timeVanilla(OPERATIONS_PER_ROUND));
            append(csv, "modded_exact_rational_cost", round, timeModded(OPERATIONS_PER_ROUND));
        }

        Path report = Path.of("build", "reports", "benchmarks", "movement-performance.csv");
        Files.createDirectories(report.getParent());
        Files.writeString(report, csv);
        System.out.println("Benchmark results written to " + report);
        System.out.println(csv);
    }

    private static long timeVanilla(int operations) {
        long start = System.nanoTime();
        runVanilla(operations);
        return System.nanoTime() - start;
    }

    private static long timeModded(int operations) {
        long start = System.nanoTime();
        runModded(operations);
        return System.nanoTime() - start;
    }

    private static void runVanilla(int operations) {
        long accepted = 0;
        for (int i = 0; i < operations; i++) {
            if (vanillaCanMove(CANDIDATE_SIZES[i % CANDIDATE_SIZES.length])) {
                accepted++;
            }
        }
        blackhole = accepted;
    }

    private static void runModded(int operations) {
        long accepted = 0;
        for (int i = 0; i < operations; i++) {
            if (moddedCanMove(CANDIDATE_SIZES[i % CANDIDATE_SIZES.length])) {
                accepted++;
            }
        }
        blackhole = accepted;
    }

    /** Vanilla-equivalent resolver limit: count moved blocks and cap at twelve. */
    private static boolean vanillaCanMove(int blockCount) {
        int moved = 0;
        for (int i = 0; i < blockCount; i++) {
            if (++moved > 12) {
                return false;
            }
        }
        return true;
    }

    /** Production modded accumulator, with each block configured at cost 1/1. */
    private static boolean moddedCanMove(int blockCount) {
        PushCostCalculator.Accumulator costs = new PushCostCalculator.Accumulator(12);
        for (int i = 0; i < blockCount; i++) {
            if (!costs.add(1)) {
                return false;
            }
        }
        return true;
    }

    private static void append(StringBuilder csv, String implementation, int round, long elapsedNanos) {
        double nanosPerOperation = (double) elapsedNanos / OPERATIONS_PER_ROUND;
        double operationsPerSecond = 1_000_000_000.0 / nanosPerOperation;
        csv.append(String.format(
                Locale.ROOT, "%s,%d,%d,%.3f,%.3f%n",
                implementation, round, OPERATIONS_PER_ROUND,
                nanosPerOperation, operationsPerSecond
        ));
    }
}
